package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Requests to a TR/1 node and its answers (ANDROID.md 5): a request is {@code 'T' ‖ 0x01 ‖ op ‖ "TRP1" ‖ …}. Builders
 * refuse what the node would refuse, a request over 4096 bytes included (the caller splits it); parsers take an
 * answer of at most 8192 bytes apart to its last byte and refuse anything else.
 */
public final class Wire {

    public static final int MAX_REQUEST = 4096;
    public static final int MAX_ANSWER = 8192;
    public static final int MAX_OBJECTS = 16;
    public static final int MAX_SUBS = 256;
    public static final int MAX_REFS = 1024;
    public static final int MAX_CARDS = 64;
    /** The most a deflated CARDS body may inflate to, either way. */
    public static final int MAX_INFLATED = 32768;
    /** INFO caps: the node serves SYNC, CARDS and FIND, and counts who is online. */
    public static final int CAPS_EXT = 0x08;
    /** CARDS mode: the body is deflated; return the cards found; the answer may be deflated. */
    public static final int DEFLATED = 1;
    public static final int BODIES = 2;
    public static final int MAY_DEFLATE = 4;
    /** FIND modes: by a ShortID's start (2…6 bytes); by a nickname's start (1…24 bytes of UTF-8, any case). */
    public static final int BY_ID = 0;
    public static final int BY_NICK = 1;
    /** The longest start of a nickname a node takes; a longer name is found by its first bytes. */
    public static final int NICK_START = 24;

    private static final int INFO = 2;
    private static final int SYNC = 4;
    private static final int CARDS = 5;
    private static final int FIND = 6;

    private Wire() {
    }

    /** INFO carries the empty tail of FEED. */
    public static byte[] info() {
        return new byte[] {'T', 1, INFO, 'T', 'R', 'P', '1', 0, 0};
    }

    /** SYNC: up to 16 objects to store, then the subscriptions to read, at most one of kind {@link Sub#ALL}. */
    public static byte[] sync(List<TrObject> objects, List<Sub> subs) throws TrException {
        if (objects.size() > MAX_OBJECTS || subs.size() > MAX_SUBS) {
            throw new TrException("too many objects or subscriptions");
        }
        Bytes.Writer w = new Bytes.Writer().varint(objects.size());
        for (TrObject o : objects) {
            w.put(o.raw);
        }
        w.varint(subs.size());
        boolean all = false;
        for (Sub s : subs) {
            if (s.kind == Sub.ALL && all) {
                throw new TrException("second subscription to all");
            }
            all |= s.kind == Sub.ALL;
            w.u8(s.kind).put(s.sid).varint(s.cursor);
        }
        return request(SYNC, w);
    }

    public static byte[] find(int mode, byte[] prefix) throws TrException {
        int n = prefix.length;
        if (mode == BY_ID ? n < 2 || n > 6 : mode != BY_NICK || n < 1 || n > 24) {
            throw new TrException("bad query");
        }
        return request(FIND, new Bytes.Writer().u8(mode).chunk(prefix));
    }

    /**
     * CARDS: the cards to store and the refs (6 bytes each) to look up; deflated here under {@link #DEFLATED}. A card
     * that is not well framed is refused before it is copied: the node would refuse the whole request for it.
     */
    public static byte[] cards(int mode, List<byte[]> refs, List<byte[]> cards) throws TrException {
        if ((mode & ~7) != 0 || refs.size() > MAX_REFS || cards.size() > MAX_CARDS) {
            throw new TrException("bad cards request");
        }
        Bytes.Writer w = new Bytes.Writer().varint(refs.size());
        for (byte[] ref : refs) {
            if (ref.length != 6) {
                throw new IllegalArgumentException("ref of 6 bytes");
            }
            w.put(ref);
        }
        w.varint(cards.size());
        for (byte[] card : cards) {
            Card.check(card);
            w.chunk(card);
        }
        byte[] body = w.toByteArray();
        if ((mode & DEFLATED) != 0) {
            if (body.length > MAX_INFLATED) {
                throw new TrException("cards body too large");
            }
            body = deflate(body);
        }
        return request(CARDS, new Bytes.Writer().u8(mode).put(body));
    }

    private static byte[] request(int op, Bytes.Writer tail) throws TrException {
        byte[] out = Bytes.cat(new byte[] {'T', 1, (byte) op, 'T', 'R', 'P', '1'}, tail.toByteArray());
        if (out.length > MAX_REQUEST) {
            throw new TrException("request too large");
        }
        return out;
    }

    public static Info parseInfo(byte[] answer) throws TrException {
        return new Info(reader(answer));
    }

    /** The answer to a SYNC of {@code subs} subscriptions. */
    public static Synced parseSync(byte[] answer, int subs) throws TrException {
        return new Synced(reader(answer), subs);
    }

    public static Found parseFind(byte[] answer) throws TrException {
        return new Found(reader(answer));
    }

    /** The answer to a CARDS that asked for {@code asked} refs. */
    public static Cards parseCards(byte[] answer, int asked) throws TrException {
        return new Cards(reader(answer), asked);
    }

    /**
     * Whether {@code answer} is a well-formed answer to {@code request}, one of this app's: what a route has to
     * return to count as working (a captive portal's page with status 200 does not).
     */
    public static void check(byte[] request, byte[] answer) throws TrException {
        Bytes.Reader r = new Bytes.Reader(request);
        int op = r.take(7)[2];
        if (op == INFO) {
            parseInfo(answer);
        } else if (op == SYNC) {
            for (long p = r.varint(); p > 0; p--) {
                TrObject.read(r);
            }
            parseSync(answer, (int) r.varint());
        } else if (op == CARDS) {
            int mode = r.u8();
            byte[] body = r.rest();
            parseCards(answer, (int) new Bytes.Reader((mode & DEFLATED) != 0 ? inflate(body) : body).varint());
        } else if (op == FIND) {
            parseFind(answer);
        } else {
            throw new TrException("unknown operation");
        }
    }

    private static Bytes.Reader reader(byte[] answer) throws TrException {
        if (answer.length > MAX_ANSWER) {
            throw new TrException("answer too large");
        }
        return new Bytes.Reader(answer);
    }

    private static List<TrObject> objects(Bytes.Reader r) throws TrException {
        List<TrObject> out = new ArrayList<>();
        for (long n = r.varint(); n > 0; n--) {
            out.add(TrObject.read(r));
        }
        return Collections.unmodifiableList(out);
    }

    /** A count, then that many items of {@code size} bytes, or of a length varint each when {@code size} is 0. */
    private static List<byte[]> items(Bytes.Reader r, int size) throws TrException {
        List<byte[]> out = new ArrayList<>();
        for (long n = r.varint(); n > 0; n--) {
            out.add(r.take(size > 0 ? size : r.varint()));
        }
        return Collections.unmodifiableList(out);
    }

    static byte[] deflate(byte[] data) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(data);
            deflater.finish();
            Bytes.Writer w = new Bytes.Writer();
            byte[] buf = new byte[4096];
            while (!deflater.finished()) {
                w.write(buf, 0, deflater.deflate(buf));
            }
            return w.toByteArray();
        } finally {
            deflater.end();
        }
    }

    /** Raw DEFLATE (RFC 1951) of at most {@link #MAX_INFLATED} bytes, ending exactly where {@code data} ends. */
    static byte[] inflate(byte[] data) throws TrException {
        return inflate(data, MAX_INFLATED);
    }

    /**
     * Raw DEFLATE of at most {@code max} bytes, ending exactly where {@code data} ends; inflated piece by piece into a
     * buffer that grows with what comes, so a small payload never costs the cap's memory.
     */
    static byte[] inflate(byte[] data, int max) throws TrException {
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(data);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(Math.min(max, 4 * data.length + 64));
            byte[] piece = new byte[8192];
            while (!inflater.finished()) {
                int k = inflater.inflate(piece);
                if (k == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break;
                }
                if (out.size() + k > max) {
                    throw new TrException("inflates too large");
                }
                out.write(piece, 0, k);
            }
            if (!inflater.finished() || inflater.getRemaining() != 0) {
                throw new TrException("bad deflate");
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new TrException("bad deflate");
        } finally {
            inflater.end();
        }
    }

    /**
     * A SYNC subscription from {@code cursor} on: every object of the owners with ShortID {@code sid} ({@link #OWNER},
     * scope 3 included); scope 2 objects keyed to {@code sid}, each after its sender's IDENTITY ({@link #INBOX});
     * everything outside scope 3 ({@link #ALL}, sid ignored).
     */
    public static final class Sub {

        public static final int OWNER = 0;
        public static final int INBOX = 1;
        public static final int ALL = 2;

        public final int kind;
        public final byte[] sid;
        public final long cursor;

        public Sub(int kind, byte[] sid, long cursor) {
            if (kind < OWNER || kind > ALL || kind != ALL && sid.length != 6 || cursor < 0) {
                throw new IllegalArgumentException("subscription");
            }
            this.kind = kind;
            this.sid = kind == ALL ? new byte[6] : sid;
            this.cursor = cursor;
        }
    }

    /** How every answer starts: the store's id (another one means it lost its data) and its clock, Unix seconds. */
    public abstract static class Answer {

        public final byte[] relay;
        public final long time;

        Answer(Bytes.Reader r) throws TrException {
            relay = r.take(8);
            time = r.uint(4);
        }
    }

    /**
     * INFO. {@code online}, owners whose STATUS came in the last 25 minutes, is -1 from a node that does not count;
     * bytes after it are reserved for later fields and ignored.
     */
    public static final class Info extends Answer {

        public final int caps;
        public final long owners;
        public final long objects;
        public final long seq;
        /** Other ways in: {@code https://…} doors, {@code ydisk:…} windows; the caller skips kinds it does not know. */
        public final List<String> doors;
        public final String contact;
        public final long online;

        Info(Bytes.Reader r) throws TrException {
            super(r);
            caps = r.u8();
            owners = r.varint();
            objects = r.varint();
            seq = r.varint();
            List<String> d = new ArrayList<>();
            for (byte[] door : items(r, 0)) {
                d.add(Bytes.text(door));
            }
            doors = Collections.unmodifiableList(d);
            contact = Bytes.text(r.take(r.varint()));
            online = r.done() ? -1 : r.varint();
        }
    }

    /**
     * SYNC: bit i of {@code accepted} for the i-th object sent (1: stored, or the node has it or newer, or it
     * expired); a cursor per subscription; {@code more} when the answer was cut short and should be asked again.
     */
    public static final class Synced extends Answer {

        public final int accepted;
        public final boolean more;
        public final List<Long> cursors;
        public final List<TrObject> objects;
        /** ShortIDs of the owners whose IDENTITY the node lacks: send it along with their objects. */
        public final List<byte[]> wanted;

        Synced(Bytes.Reader r, int subs) throws TrException {
            super(r);
            accepted = (int) r.uint(2);
            more = r.u8() != 0;
            List<Long> c = new ArrayList<>();
            for (int i = 0; i < subs; i++) {
                c.add(r.varint());
            }
            cursors = Collections.unmodifiableList(c);
            objects = objects(r);
            wanted = items(r, 6);
            r.end();
        }
    }

    /** FIND: current IDENTITY objects, up to 20. */
    public static final class Found extends Answer {

        public final List<TrObject> objects;

        Found(Bytes.Reader r) throws TrException {
            super(r);
            objects = objects(r);
            r.end();
        }
    }

    /**
     * CARDS: of the refs asked, the node went through the first {@code done} (ask for the rest again), returning the
     * cards it has (under {@link #BODIES}) and the refs it has no card for. Refused unless every card is well framed
     * and {@code cards + missing ≤ done ≤ asked}, and when refs were asked and none was gone through: paging could
     * otherwise skip refs or never end.
     */
    public static final class Cards extends Answer {

        public final int mode;
        public final long done;
        public final List<byte[]> cards;
        public final List<byte[]> missing;

        Cards(Bytes.Reader r, int asked) throws TrException {
            super(r);
            mode = r.u8();
            byte[] body = r.rest();
            Bytes.Reader b = new Bytes.Reader((mode & DEFLATED) != 0 ? inflate(body) : body);
            done = b.varint();
            cards = items(b, 0);
            missing = items(b, 6);
            b.end();
            for (byte[] card : cards) {
                Card.check(card);
            }
            if (cards.size() + missing.size() > done || done > asked || asked > 0 && done == 0) {
                throw new TrException("cards answer out of step");
            }
        }
    }
}
