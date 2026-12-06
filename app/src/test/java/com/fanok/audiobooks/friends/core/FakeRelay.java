package com.fanok.audiobooks.friends.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * A store that keeps the node's rules (relay/ref_relay.py) for SYNC, CARDS and FIND, in memory: identities first, the
 * newer object per stream, a seq per stored object, subscriptions read from one snapshot, the sender's IDENTITY before
 * each inbox object, {@code more} when the answer is full. No proof of work, no rate limits.
 */
final class FakeRelay implements Sync.Transport {

    /** The JVM tests' bytes: a fixed seed, so a run's keys and ids are the same every time (the live tests have their own). */
    private static final Random RANDOM = new Random(20261202);

    byte[] id = random(8);
    /** Bytes of objects an answer may carry. */
    int room = 8192 - 24;
    /** Objects to refuse, as a full stream quota would. */
    Predicate<TrObject> refuse = o -> false;
    /** Streams an owner may hold, as the node's quota: only live ones count (8.7), a stream replaced always goes. */
    int quota = Integer.MAX_VALUE;
    /** How far this store's clock runs ahead (ms). */
    long skew;
    /** Every object the phones sent, in order; the subscriptions of every SYNC. */
    final List<TrObject> received = new ArrayList<>();
    final List<List<Wire.Sub>> asked = new ArrayList<>();
    /** Every card put, and how many CARDS requests came; while set, CARDS requests fail as a broken route would. */
    final List<byte[]> puts = new ArrayList<>();
    int cardCalls;
    int putCalls;
    boolean failCards;
    /** In order: "put" for a request that stored cards, "page" for a SYNC that carried a LIST page. */
    final List<String> log = new ArrayList<>();
    int calls;

    private long seq;
    private final Map<String, byte[]> pks = new LinkedHashMap<>(); // pk hex → pk
    private final Map<String, Row> streams = new LinkedHashMap<>();
    final Map<String, byte[]> cards = new LinkedHashMap<>();

    private static final class Row {
        final long seq;
        final byte[] pk;
        final TrObject o;

        Row(long seq, byte[] pk, TrObject o) {
            this.seq = seq;
            this.pk = pk;
            this.o = o;
        }
    }

    static byte[] random(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    /** The store lost everything and came back under a new id. */
    void wipe() {
        id = random(8);
        seq = 0;
        pks.clear();
        streams.clear();
        cards.clear();
    }

    /** What the store holds now, for {@link #restore}. */
    Object[] save() {
        return new Object[] {seq, new LinkedHashMap<>(pks), new LinkedHashMap<>(streams)};
    }

    /** The store went back to what {@link #save} gave, under the same id: what came after is lost. */
    @SuppressWarnings("unchecked")
    void restore(Object[] state) {
        seq = (Long) state[0];
        pks.clear();
        pks.putAll((Map<String, byte[]>) state[1]);
        streams.clear();
        streams.putAll((Map<String, Row>) state[2]);
    }

    /** The store lost a stream. */
    void forget(String stream) {
        streams.remove(stream);
    }

    /** The store lost one owner's IDENTITY (a rollback under the same id), keeping the rest. */
    void forgetIdentity(byte[] pk) {
        pks.remove(Bytes.hex(pk));
        streams.remove(TrObject.stream(pk, Identity.TYPE, Bytes.NONE));
    }

    /** Stores an object as it is, unchecked: what a broken or hostile store could hand out. */
    void inject(TrObject o, byte[] pk) {
        streams.put(o.stream(pk), new Row(++seq, pk, o));
    }

    TrObject object(byte[] pk, long type, byte[] key) {
        Row r = streams.get(TrObject.stream(pk, type, key));
        return r == null ? null : r.o;
    }

    @Override
    public byte[] call(byte[] request) throws IOException {
        calls++;
        try {
            Bytes.Reader r = new Bytes.Reader(request);
            int op = r.take(7)[2];
            if (op == 5 && failCards) {
                throw new IOException("no route answered");
            }
            byte[] answer = op == 4 ? sync(r) : op == 5 ? cards(r) : op == 6 ? find(r) : null;
            Wire.check(request, answer);
            return answer;
        } catch (TrException e) {
            throw new IOException(e);
        }
    }

    private Bytes.Writer head() {
        return new Bytes.Writer().put(id).uint((System.currentTimeMillis() + skew) / 1000, 4);
    }

    private long now() {
        return TrObject.minute((System.currentTimeMillis() + skew) / 1000);
    }

    /** The live streams of {@code pk} held, IDENTITY aside. */
    private int live(byte[] pk) {
        int n = 0;
        for (Row r : streams.values()) {
            n += Arrays.equals(r.pk, pk) && r.o.type != Identity.TYPE && !r.o.expired(now()) ? 1 : 0;
        }
        return n;
    }

    private boolean accept(TrObject o, Set<String> want, Set<Long> fresh) throws TrException {
        if (refuse.test(o) || o.ver > now() + 60
                || o.type == Msg.TYPE && (o.flags != Msg.FLAGS || o.key.length != 6)) { // a message's frame is fixed
            return false;
        }
        if (o.expired(now())) {
            return true;
        }
        byte[] pk = null;
        if (o.type == Identity.TYPE && o.key.length == 0) {
            try {
                pk = Identity.of(o).pk;
            } catch (TrException e) {
                return false;
            }
            pks.put(Bytes.hex(pk), pk);
        } else {
            boolean any = false;
            for (byte[] candidate : pks.values()) {
                if (Arrays.equals(TrObject.shortId(candidate), o.owner)) {
                    any = true;
                    pk = o.signedBy(candidate) ? candidate : pk;
                }
            }
            if (!any) {
                want.add(Bytes.hex(o.owner));
            }
            if (pk == null) {
                return false;
            }
        }
        Row have = streams.get(o.stream(pk));
        if (have != null && !o.newerThan(have.o)) {
            return true;
        }
        if (have == null && o.type != Identity.TYPE && live(pk) >= quota) {
            return false;
        }
        streams.remove(o.stream(pk));
        streams.put(o.stream(pk), new Row(++seq, pk, o));
        fresh.add(seq);
        return true;
    }

    private byte[] sync(Bytes.Reader r) throws TrException {
        List<TrObject> objects = new ArrayList<>();
        for (long p = r.varint(); p > 0; p--) {
            objects.add(TrObject.read(r));
        }
        received.addAll(objects);
        for (TrObject o : objects) {
            if (o.type == Shelf.TYPE) {
                log.add("page");
                break;
            }
        }
        List<Wire.Sub> subs = new ArrayList<>();
        for (long s = r.varint(); s > 0; s--) {
            subs.add(new Wire.Sub(r.u8(), r.take(6), r.varint()));
        }
        r.end();
        asked.add(subs);
        Set<String> want = new LinkedHashSet<>();
        Set<Long> fresh = new HashSet<>();
        int mask = 0;
        for (boolean identities : new boolean[] {true, false}) {
            for (int i = 0; i < objects.size(); i++) {
                if ((objects.get(i).type == Identity.TYPE) == identities && accept(objects.get(i), want, fresh)) {
                    mask |= 1 << i;
                }
            }
        }
        long top = seq;
        TreeMap<Long, Row> bySeq = new TreeMap<>();
        for (Row row : streams.values()) {
            bySeq.put(row.seq, row);
        }
        Bytes.Writer out = new Bytes.Writer();
        Bytes.Writer cursors = new Bytes.Writer();
        Set<Long> sent = new HashSet<>();
        int count = 0;
        boolean more = false;
        for (Wire.Sub sub : subs) {
            long cursor = sub.cursor > top ? 0 : sub.cursor;
            if (more) {
                cursors.varint(cursor);
                continue;
            }
            long next = cursor;
            for (Row row : bySeq.tailMap(cursor, false).values()) {
                TrObject o = row.o;
                boolean match = sub.kind == Wire.Sub.OWNER ? Arrays.equals(o.owner, sub.sid)
                        : sub.kind == Wire.Sub.INBOX ? o.scope() == 2 && Arrays.equals(o.key, sub.sid)
                        : o.scope() != 3 && o.type != Msg.TYPE; // the open feed carries no one's messages
                if (!match) {
                    continue;
                }
                if (fresh.contains(row.seq)) {
                    next = row.seq;
                    continue;
                }
                boolean dup = sent.contains(row.seq);
                byte[] add = dup ? Bytes.NONE : o.raw;
                long dep = 0;
                Row ident = streams.get(TrObject.stream(row.pk, Identity.TYPE, Bytes.NONE));
                if (sub.kind == Wire.Sub.INBOX && ident != null && !fresh.contains(ident.seq)
                        && !sent.contains(ident.seq)) {
                    dep = ident.seq;
                    add = Bytes.cat(ident.o.raw, add);
                }
                if (out.size() + add.length > room) {
                    more = true;
                    break;
                }
                out.put(add);
                if (dep != 0) {
                    sent.add(dep);
                    count++;
                }
                if (!dup) {
                    sent.add(row.seq);
                    count++;
                }
                next = row.seq;
            }
            cursors.varint(more ? next : top);
        }
        Bytes.Writer answer = head().uint(mask, 2).u8(more ? 1 : 0).put(cursors.toByteArray()).varint(count)
                .put(out.toByteArray()).varint(want.size());
        for (String sid : want) {
            answer.put(Hex.bytes(sid));
        }
        return answer.toByteArray();
    }

    private byte[] cards(Bytes.Reader r) throws TrException {
        int mode = r.u8();
        byte[] body = r.rest();
        Bytes.Reader b = new Bytes.Reader((mode & Wire.DEFLATED) != 0 ? Wire.inflate(body) : body);
        List<byte[]> refs = new ArrayList<>();
        for (long w = b.varint(); w > 0; w--) {
            refs.add(b.take(6));
        }
        cardCalls++;
        long count = b.varint();
        if (count > 0) {
            putCalls++;
            log.add("put");
        }
        for (long p = count; p > 0; p--) {
            byte[] card = b.take(b.varint());
            puts.add(card);
            String ref = Bytes.hex(Card.parse(card).ref());
            byte[] have = cards.get(ref);
            if (have == null || filled(card) > filled(have)) {
                cards.put(ref, card);
            }
        }
        b.end();
        Bytes.Writer found = new Bytes.Writer();
        Bytes.Writer missing = new Bytes.Writer();
        int done = 0;
        int c = 0;
        int x = 0;
        for (byte[] ref : refs) {
            byte[] card = cards.get(Bytes.hex(ref));
            int size = card == null ? 6 : card.length + 2;
            if (found.size() + missing.size() + size > room) {
                break;
            }
            if (card == null) {
                missing.put(ref);
                x++;
            } else if ((mode & Wire.BODIES) != 0) {
                found.chunk(card);
                c++;
            }
            done++;
        }
        return head().u8(0).varint(done).varint(c).put(found.toByteArray()).varint(x).put(missing.toByteArray())
                .toByteArray();
    }

    private static int filled(byte[] card) throws TrException {
        int n = 0;
        for (byte[] f : Card.check(card)) {
            n += f.length > 0 ? 1 : 0;
        }
        return n;
    }

    private byte[] find(Bytes.Reader r) throws TrException {
        int mode = r.u8();
        byte[] q = r.take(r.varint());
        r.end();
        List<TrObject> out = new ArrayList<>();
        for (byte[] pk : pks.values()) {
            TrObject o = object(pk, Identity.TYPE, Bytes.NONE);
            boolean match = mode == Wire.BY_ID ? Arrays.equals(Arrays.copyOf(TrObject.shortId(pk), q.length), q)
                    : Identity.of(o).nick.toLowerCase(Locale.ROOT).startsWith(Bytes.text(q).toLowerCase(Locale.ROOT));
            if (match && out.size() < 20) {
                out.add(o);
            }
        }
        Bytes.Writer w = head().varint(out.size());
        for (TrObject o : out) {
            w.put(o.raw);
        }
        return w.toByteArray();
    }
}
