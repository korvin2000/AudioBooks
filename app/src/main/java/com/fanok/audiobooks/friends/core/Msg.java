package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * MSG (friends-network.md 13): type 131, flags 0xB9 (pair scope, lifetime class 14 ≈ 11.4 days, with a key), its
 * stream key the addressee's ShortID: one stream per pair, me → friend, holding the oldest of my messages they have
 * not acknowledged. Body {@code Cipher.seal(message key, 0, salt, ver, plaintext)}, the message key A→B
 * {@code HKDF(X25519(dh_A, xpk_B), "TR1 msg" ‖ pk_A ‖ pk_B)}. Plaintext:
 * <pre>
 * fmt 1 (= 1) ‖ ack varint ‖ count 1 (≤ 8) ‖ count × (id varint ‖ kind 1 ‖ len varint ‖ data)    trailing bytes ignored
 * id      the first whole, the rest as the rise from the one before (≥ 1); ids rise per direction
 * ack     the highest id of the reader's own received (0 none): everything up to it
 * kind 0  text: enc 1 ‖ bytes (enc 0 UTF-8, 1 Text8, 2 raw deflate of Text8)
 *      1  a part of a text, continued by the next item
 *      3  a book: ref 6 ‖ note (enc 1 ‖ bytes)
 *      4  a reaction: target 1 (0 your message, 1 mine, 2 your book from the feed) ‖ (id varint | ref 6) ‖ emoji
 *         UTF-8 ≤ 8 bytes, empty to take it back; the latest per target counts
 *      other kinds are kept and acknowledged; bit 7 set: hidden, else shown as "update the app"
 * </pre>
 * Read strictly: a known shape that does not parse (a length past the end, bad UTF-8, a rise of 0) is a
 * {@link TrException}, and nothing of the object counts. An enc or a target this app does not know is kept as it came.
 */
public final class Msg {

    public static final int TYPE = 131;
    public static final int FLAGS = 0xB9;
    public static final int FMT = 1;
    /** Items in one object at most, and bytes of plaintext a window may take (the object stays within 600). */
    public static final int ITEMS = 8, WINDOW = 480;
    public static final int TEXT = 0, PART = 1, BOOK = 3, REACTION = 4, HIDDEN = 0x80;
    public static final int UTF8 = 0, TEXT8 = 1, DEFLATED = 2;
    /** Reaction targets, from the reactor's side. */
    public static final int YOURS = 0, MINE = 1, YOUR_BOOK = 2;
    /**
     * My rows: not in a version the store took yet (⏱); taken (✓); MIRRORED, taken as another install of mine sealed it
     * (✓); acknowledged (✓✓); WITHDRAWN, taken back before it was acknowledged (kept, unseen, so an older window never
     * brings it back); RETIRED, MIRRORED and left out by a newer window of that install (acknowledged there, or taken
     * back: unseen, and DELIVERED once an acknowledgement covers it). Every state below DELIVERED is still to be
     * acknowledged. Theirs: unread, read.
     */
    public static final int QUEUED = 0, SENT = 1, MIRRORED = 2, DELIVERED = 3, WITHDRAWN = 4, RETIRED = 5,
            UNREAD = 0, READ = 1;
    /** An emoji's bytes at most. */
    public static final int EMOJI = 8;
    /**
     * An item's data at most: one item alone, signed, always fits a DHT record's 320 bytes, by the framing at its
     * worst: the object's own 92 (type 2, flags 1, owner 6, key 1 + 6, version 5, body length 2, epoch 1, salt 4,
     * signature 64), the plaintext's 7 (fmt 1, ack 5, count 1) and the item's 8 (id 5, kind 1, length 2): 320 − 107 =
     * 213. A text's parts at most (about 1000 Russian letters as Text8), a text item's Text8 at most once inflated.
     */
    public static final int ITEM = 213, PARTS = 5, TEXT_MAX = 2048;
    /** STATUS field 0x02 bit: this app reads MSG v1. */
    public static final int FEATURE = 1;

    private Msg() {
    }

    /** One message of an object. */
    public static final class Item {
        public final long id;
        public final int kind;
        public final byte[] data;

        public Item(long id, int kind, byte[] data) {
            this.id = id;
            this.kind = kind;
            this.data = data;
        }
    }

    /** A plaintext read: the acknowledgement and the items, ids rising. */
    public static final class Body {
        public final long ack;
        public final List<Item> items;

        Body(long ack, List<Item> items) {
            this.ack = ack;
            this.items = Collections.unmodifiableList(items);
        }
    }

    /**
     * A message as kept here: {@code n} 0 for one of mine not numbered yet (written behind the closed writer fence, or
     * unnumbered again by a collision); {@code at} epoch ms.
     */
    public static final class Row {
        public long id;
        public final byte[] pk;
        public final boolean mine;
        public long n;
        public final int kind;
        public final byte[] body;
        public final long at;
        public int state;
        /** Mine: the version that last carried it (0 never); theirs: the version it came in. */
        public long ver;

        public Row(long id, byte[] pk, boolean mine, long n, int kind, byte[] body, long at, int state, long ver) {
            this.id = id;
            this.pk = pk;
            this.mine = mine;
            this.n = n;
            this.kind = kind;
            this.body = body;
            this.at = at;
            this.state = state;
            this.ver = ver;
        }
    }

    /**
     * A chat's numbers: the highest id of theirs received ({@code ackIn}), the highest of mine they acknowledged
     * ({@code ackOut}), the last id of mine given ({@code lastN}), what their app is known to read ({@code feat}).
     */
    public static final class Counters {
        public long ackIn;
        public long ackOut;
        public long lastN;
        public int feat;
    }

    // ---- the plaintext ----

    public static byte[] encode(long ack, List<Item> items) {
        if (items.size() > ITEMS) {
            throw new IllegalArgumentException("too many items");
        }
        Bytes.Writer w = new Bytes.Writer().u8(FMT).varint(ack).u8(items.size());
        long prev = 0;
        for (Item i : items) {
            if (i.id <= prev) {
                throw new IllegalArgumentException("ids must rise");
            }
            w.varint(i.id - prev).u8(i.kind).chunk(i.data);
            prev = i.id;
        }
        return w.toByteArray();
    }

    /** The plaintext, every item checked before anything is returned. */
    public static Body decode(byte[] plain) throws TrException {
        return TrException.reading(() -> decodeStrictly(plain));
    }

    private static Body decodeStrictly(byte[] plain) throws TrException {
        Bytes.Reader r = new Bytes.Reader(plain);
        if (r.u8() != FMT) {
            throw new TrException("unknown format");
        }
        long ack = r.varint();
        int count = r.u8();
        if (count > ITEMS) {
            throw new TrException("too many items");
        }
        List<Item> items = new ArrayList<>();
        long id = 0;
        for (int i = 0; i < count; i++) {
            long rise = r.varint();
            if (rise < 1 || rise > Long.MAX_VALUE - id) {
                throw new TrException("ids must rise");
            }
            id += rise;
            Item item = new Item(id, r.u8(), r.take(r.varint()));
            check(item);
            items.add(item);
        }
        return new Body(ack, items); // what follows is for a later format
    }

    /** The plaintext of {@code o}, a MSG verified as its sender's, opened with the message key {@code key}. */
    public static Body open(TrObject o, byte[] key) throws TrException {
        if (o.type != TYPE) {
            throw new TrException("not a message");
        }
        return decode(Cipher.open(key, 0, o.ver, o.body));
    }

    /** The object of {@code keys}' owner to {@code to}'s ShortID, {@code key} the message key between them. */
    static TrObject seal(Keys keys, byte[] to, byte[] key, long ver, byte[] salt, byte[] plain) throws TrException {
        return TrObject.sign(keys, TYPE, FLAGS, to, ver, Cipher.seal(key, 0, salt, ver, plain));
    }

    private static void check(Item i) throws TrException {
        Bytes.Reader r = new Bytes.Reader(i.data);
        if (i.kind == TEXT || i.kind == PART) {
            text(r);
        } else if (i.kind == BOOK) {
            r.take(6);
            text(r);
        } else if (i.kind == REACTION) {
            int target = r.u8();
            if (target == YOURS || target == MINE) {
                if (r.varint() < 1) {
                    throw new TrException("no such message");
                }
            } else if (target == YOUR_BOOK) {
                r.take(6);
            } else {
                return; // a target of a later app
            }
            byte[] emoji = r.rest();
            if (emoji.length > EMOJI) {
                throw new TrException("emoji too long");
            }
            Text8.utf8(emoji);
        }
    }

    // ---- texts ----

    /**
     * {@code enc ‖ bytes} of {@code s}: the shortest of UTF-8, Text8 and deflated Text8, the lowest enc on a tie. A
     * lone surrogate is U+FFFD in every enc.
     */
    public static byte[] text(String s) {
        s = whole(s);
        byte[] utf8 = Bytes.utf8(s);
        byte[] t8 = Text8.encode(s);
        byte[] deflated = t8.length > 16 ? Wire.deflate(t8) : null;
        int enc = t8.length < utf8.length ? TEXT8 : UTF8;
        byte[] best = enc == TEXT8 ? t8 : utf8;
        if (deflated != null && deflated.length < best.length && t8.length <= TEXT_MAX) {
            enc = DEFLATED;
            best = deflated;
        }
        return Bytes.cat(new byte[] {(byte) enc}, best);
    }

    /** {@code s} with each lone surrogate as U+FFFD. */
    static String whole(String s) {
        StringBuilder out = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean lone = Character.isHighSurrogate(c) ? i + 1 == s.length() || !Character.isLowSurrogate(
                    s.charAt(i + 1)) : Character.isLowSurrogate(c) && (i == 0 || !Character.isHighSurrogate(
                    s.charAt(i - 1)));
            if (lone && out == null) {
                out = new StringBuilder(s.substring(0, i));
            }
            if (out != null) {
                out.append(lone ? '�' : c);
            }
        }
        return out == null ? s : out.toString();
    }

    /** The text of {@code data} ({@code enc ‖ bytes}); null for an enc of a later app. */
    public static String text(byte[] data) throws TrException {
        return text(new Bytes.Reader(data));
    }

    private static String text(Bytes.Reader r) throws TrException {
        int enc = r.u8();
        byte[] b = r.rest();
        return enc == UTF8 ? Text8.utf8(b) : enc == TEXT8 ? Text8.decode(b)
                : enc == DEFLATED ? Text8.decode(Wire.inflate(b, TEXT_MAX)) : null;
    }

    /**
     * {@code s} as the parts of one message, {@code max} at most (the rest is left out): each item's data within
     * {@link #ITEM} bytes and {@link #TEXT_MAX} of Text8, cut after a space where one is within reach, never inside a
     * code point. Gluing them gives {@code s}, or its beginning.
     */
    public static List<String> split(String s, int max) {
        return split(s, max, ITEM);
    }

    /** The same, each part's data within {@code room} bytes (a book's note, its ref beside it in one item). */
    public static List<String> split(String s, int max, int room) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        while (start < s.length() && parts.size() < max) {
            int limit = Math.min(s.length(), start + 2 * TEXT_MAX); // no part reaches further
            List<Integer> cuts = new ArrayList<>(); // after each run of spaces, and the end
            for (int i = start; i < limit; ) {
                int c = s.codePointAt(i);
                i += Character.charCount(c);
                boolean space = Character.isWhitespace(c);
                if (space && (i == s.length() || !Character.isWhitespace(s.codePointAt(i))) || i == s.length()) {
                    cuts.add(i);
                }
            }
            int end = largest(s, start, cuts, room);
            if (end < 0) { // one word too long: cut between code points
                cuts.clear();
                for (int i = start; i < limit; ) {
                    i += Character.charCount(s.codePointAt(i));
                    cuts.add(i);
                }
                end = largest(s, start, cuts, room);
            }
            parts.add(s.substring(start, end));
            start = end;
        }
        return parts;
    }

    /** The furthest of {@code cuts} whose text from {@code start} fits one item (searched by halves); -1 none. */
    private static int largest(String s, int start, List<Integer> cuts, int room) {
        int lo = 0;
        int hi = cuts.size() - 1;
        int found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (fits(s.substring(start, cuts.get(mid)), room)) {
                found = cuts.get(mid);
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return found;
    }

    /** {@link #text} never takes more than its enc byte and Text8: only above that is it worked out. */
    private static boolean fits(String part, int room) {
        int t8 = Text8.encode(part).length;
        return t8 <= TEXT_MAX && (1 + t8 <= room || text(part).length <= room);
    }

    /** A book's data: its ref and a note. */
    public static byte[] book(byte[] ref, String note) {
        if (ref.length != 6) {
            throw new IllegalArgumentException("ref of 6 bytes");
        }
        return Bytes.cat(ref, text(note));
    }

    /** A reaction's data: to message {@code id} (YOURS, MINE) or to book {@code ref} (YOUR_BOOK). */
    public static byte[] reaction(int target, long id, byte[] ref, String emoji) {
        Bytes.Writer w = new Bytes.Writer().u8(target);
        if (target == YOUR_BOOK) {
            w.put(Arrays.copyOf(ref, 6));
        } else {
            w.varint(id);
        }
        return w.put(Bytes.utf8(Bytes.cut(emoji, EMOJI))).toByteArray();
    }

    /** A reaction read: its target, the message id or the book ref, the emoji ("" taken back); null when unknown. */
    public static final class Reaction {
        public final int target;
        public final long id;
        public final byte[] ref;
        public final String emoji;

        private Reaction(int target, long id, byte[] ref, String emoji) {
            this.target = target;
            this.id = id;
            this.ref = ref;
            this.emoji = emoji;
        }

        public static Reaction of(byte[] data) {
            try {
                Bytes.Reader r = new Bytes.Reader(data);
                int target = r.u8();
                if (target == YOUR_BOOK) {
                    return new Reaction(target, 0, r.take(6), Text8.utf8(r.rest()));
                }
                return target == YOURS || target == MINE ? new Reaction(target, r.varint(), null, Text8.utf8(r.rest()))
                        : null;
            } catch (TrException e) {
                return null;
            }
        }
    }

    /** A book read: its ref and the note (null in an enc of a later app); null when it does not read. */
    public static final class Book {
        public final byte[] ref;
        public final String note;

        private Book(byte[] ref, String note) {
            this.ref = ref;
            this.note = note;
        }

        public static Book of(byte[] data) {
            try {
                Bytes.Reader r = new Bytes.Reader(data);
                return new Book(r.take(6), text(r));
            } catch (TrException e) {
                return null;
            }
        }
    }
}
