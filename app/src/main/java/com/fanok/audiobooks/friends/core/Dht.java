package com.fanok.audiobooks.friends.core;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The BitTorrent DHT as one more store (ANDROID.md 9; BEP 5, 43, 44): the KRPC messages of a read-only node, the BEP
 * 44 mutable item (signed over its bencoded fragment with the identity's own Ed25519 key, not with the objects'
 * "TR1" prefix), and the owner's record in it: {@code 0x01 ‖ OBJECT…}, at most 990 bytes, under the salt "TRP1".
 */
public final class Dht {

    public static final byte[] SALT = {'T', 'R', 'P', '1'};
    /** The record's content at most, and a BEP 44 value's bencoded size at most. */
    public static final int RECORD = 990, ITEM = 1000;
    /** My record's seq and its content as last signed (ANDROID.md 9.2). */
    static final String SEQ = "dht_seq", V = "dht_v";
    private static final int FORMAT = 1, FRIENDS = 8;

    private Dht() {
    }

    /** A node: its id (20 bytes; null while only its address is known) and its IPv4 address and port (6 bytes). */
    public static final class Node {
        public final byte[] id;
        public final byte[] addr;

        public Node(byte[] id, byte[] addr) {
            this.id = id;
            this.addr = addr;
        }

        String key() {
            return Bytes.hex(addr);
        }

        /** The node as BEP 5's compact node info: id 20 ‖ IPv4 4 ‖ port 2. */
        public byte[] compact() {
            return Bytes.cat(id, addr);
        }

        /** The nodes of compact node infos, those of public IPv4 addresses with a port only. */
        public static List<Node> parse(byte[] compact) {
            List<Node> out = new ArrayList<>();
            for (int i = 0; i + 26 <= compact.length; i += 26) {
                byte[] addr = Arrays.copyOfRange(compact, i + 20, i + 26);
                if (routable(addr)) {
                    out.add(new Node(Arrays.copyOfRange(compact, i, i + 20), addr));
                }
            }
            return out;
        }

        /** Not "this network", private, loopback, link-local, multicast or reserved; and a port. */
        static boolean routable(byte[] addr) {
            int a = addr[0] & 0xff;
            int b = addr[1] & 0xff;
            boolean local = a == 0 || a == 10 || a == 127 || a >= 224 || a == 169 && b == 254
                    || a == 172 && b >= 16 && b < 32 || a == 192 && b == 168 || a == 100 && b >= 64 && b < 128;
            return !local && (addr[4] != 0 || addr[5] != 0);
        }
    }

    /** A BEP 44 mutable item: the signer's key, the salt, the sequence number, the value (a byte string), the signature. */
    public static final class Item {
        public final byte[] pk;
        public final byte[] salt;
        public final long seq;
        public final byte[] v;
        public final byte[] sig;

        public Item(byte[] pk, byte[] salt, long seq, byte[] v, byte[] sig) {
            this.pk = pk;
            this.salt = salt;
            this.seq = seq;
            this.v = v;
            this.sig = sig;
        }

        public static Item sign(Keys keys, byte[] salt, long seq, byte[] v) {
            return new Item(keys.pk, salt, seq, v, keys.sign(signed(salt, seq, v)));
        }

        /** Within BEP 44's size and signed by its key. */
        public boolean valid() {
            return seq >= 0 && Bencode.encode(v).length <= ITEM && Keys.verify(pk, sig, signed(salt, seq, v));
        }
    }

    /** What BEP 44 signs: {@code 4:salt<salt>3:seqi<seq>e1:v<v>}, the salt's part only when there is one. */
    static byte[] signed(byte[] salt, long seq, byte[] v) {
        Bytes.Writer w = new Bytes.Writer();
        if (salt.length > 0) {
            w.put(Bencode.latin1("4:salt")).put(Bencode.encode(salt));
        }
        return w.put(Bencode.latin1("3:seqi" + seq + "e1:v")).put(Bencode.encode(v)).toByteArray();
    }

    /** Where the item of {@code pk} and {@code salt} lives: SHA-1(pk ‖ salt). */
    public static byte[] target(byte[] pk, byte[] salt) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(pk);
            sha1.update(salt);
            return sha1.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- KRPC ----

    /** A BEP 44 {@code get} of {@code target} from node {@code id}, read-only (BEP 43). */
    public static byte[] get(byte[] tid, byte[] id, byte[] target) {
        Map<String, Object> a = new TreeMap<>();
        a.put("id", id);
        a.put("target", target);
        return query(tid, "get", a);
    }

    /** A BEP 44 {@code put} of {@code item} with the write {@code token} the node gave, read-only (BEP 43). */
    public static byte[] put(byte[] tid, byte[] id, Item item, byte[] token) {
        Map<String, Object> a = new TreeMap<>();
        a.put("id", id);
        a.put("k", item.pk);
        if (item.salt.length > 0) {
            a.put("salt", item.salt);
        }
        a.put("seq", item.seq);
        a.put("sig", item.sig);
        a.put("token", token);
        a.put("v", item.v);
        return query(tid, "put", a);
    }

    private static byte[] query(byte[] tid, String q, Map<String, Object> a) {
        Map<String, Object> m = new TreeMap<>();
        m.put("a", a);
        m.put("q", q);
        m.put("ro", 1L);
        m.put("t", tid);
        m.put("y", "q");
        return Bencode.encode(m);
    }

    /**
     * An answer: its transaction; an error's code (0 for none); else the node's id, the nodes it named, its write
     * token, and an item's fields when it holds one (not checked here).
     */
    public static final class Reply {
        /** The address the answer came from, once matched to a query. */
        public byte[] from;
        public byte[] tid;
        public long error;
        public byte[] id;
        public List<Node> nodes = Collections.emptyList();
        public byte[] token;
        public byte[] k;
        public long seq = -1;
        public byte[] v;
        public byte[] sig;

        /** The item it holds as signed by {@code salt}'s owner, or null when it holds none. */
        public Item item(byte[] salt) {
            return k == null || v == null || sig == null || seq < 0 ? null : new Item(k, salt, seq, v, sig);
        }
    }

    public static Reply reply(byte[] packet) throws TrException {
        Map<String, Object> m = Bencode.dict(Bencode.decode(packet));
        Reply r = new Reply();
        r.tid = Bencode.bytes(m, "t");
        byte[] y = Bencode.bytes(m, "y");
        if (r.tid == null || y == null || y.length != 1) {
            throw new TrException("not a KRPC answer");
        }
        if (y[0] == 'e') {
            Object e = m.get("e");
            Object code = e instanceof List && !((List<?>) e).isEmpty() ? ((List<?>) e).get(0) : null;
            r.error = code instanceof Long && (Long) code != 0 ? (Long) code : 201;
            return r;
        }
        Map<String, Object> a = y[0] == 'r' ? Bencode.dict(m.get("r")) : null;
        r.id = Bencode.bytes(a, "id");
        if (r.id == null || r.id.length != 20) {
            throw new TrException("not a KRPC answer");
        }
        byte[] nodes = Bencode.bytes(a, "nodes");
        r.nodes = nodes == null ? Collections.<Node>emptyList() : Node.parse(nodes);
        r.token = Bencode.bytes(a, "token");
        byte[] k = Bencode.bytes(a, "k");
        byte[] sig = Bencode.bytes(a, "sig");
        Object seq = a.get("seq");
        if (k != null && k.length == 32 && sig != null && sig.length == 64 && seq instanceof Long) {
            r.k = k;
            r.sig = sig;
            r.seq = (Long) seq;
            r.v = Bencode.bytes(a, "v"); // a value of another type is no record of ours
        }
        return r;
    }

    // ---- the owner's record ----

    /**
     * My record's content (ANDROID.md 9.2), in this order while it fits in 990 bytes: my STATUS, then {@code msg}
     * (my one MSG while the store is out of reach, null otherwise), my LINKs saying yes newest first (never one
     * saying no: what it ends is ended with the store too, and it would crowd out the friends' statuses), the
     * freshest STATUS of up to 8 friends, each object under its own signature, then the MANIFEST of {@code project}
     * (null for none), so the list of entries spreads through the DHT too. An object that does not fit is passed
     * over for the next. Never IDENTITY (the reader has the key), list pages or cards.
     */
    public static byte[] record(Sync.Local local, Keys keys, byte[] project, TrObject msg) {
        byte[] pk = keys.pk;
        List<TrObject> order = new ArrayList<>();
        TrObject status = local.object(TrObject.stream(pk, Status.TYPE, Bytes.NONE));
        if (status != null) {
            order.add(status);
        }
        if (msg != null) {
            order.add(msg);
        }
        List<TrObject> links = new ArrayList<>();
        for (TrObject o : local.objects(pk, Link.TYPE).values()) {
            if (!says(local, keys, o, false)) {
                links.add(o);
            }
        }
        order.addAll(newest(links, Integer.MAX_VALUE));
        List<TrObject> friends = new ArrayList<>();
        for (Peer p : local.peers()) {
            TrObject o = p.relation() == Peer.FRIEND ? local.object(TrObject.stream(p.pk, Status.TYPE, Bytes.NONE))
                    : null;
            if (o != null) {
                friends.add(o);
            }
        }
        order.addAll(newest(friends, FRIENDS));
        TrObject manifest = project == null ? null
                : local.object(TrObject.stream(project, Manifest.TYPE, Bytes.NONE));
        if (manifest != null) {
            order.add(manifest);
        }
        Bytes.Writer w = new Bytes.Writer().u8(FORMAT);
        for (TrObject o : order) {
            if (w.size() + o.raw.length <= RECORD) {
                w.put(o.raw);
            }
        }
        return w.toByteArray();
    }

    /** Whether my LINK {@code o} opens for its addressee and says {@code yes}; one that does not open says neither. */
    private static boolean says(Sync.Local local, Keys keys, TrObject o, boolean yes) {
        for (Identity to : local.identities(o.key)) {
            try {
                return Link.sent(o, keys, to).yes == yes;
            } catch (TrException e) {
                // another identity under the same ShortID
            }
        }
        return false;
    }

    private static List<TrObject> newest(List<TrObject> objects, int max) {
        Collections.sort(objects, (a, b) -> Long.compare(b.ver, a.ver));
        return objects.size() > max ? objects.subList(0, max) : objects;
    }

    /** The objects of a record's content, not yet verified; a {@link TrException} when it is not one. */
    public static List<TrObject> objects(byte[] v) throws TrException {
        if (v.length == 0 || v.length > RECORD || v[0] != FORMAT) {
            throw new TrException("not a record");
        }
        Bytes.Reader r = new Bytes.Reader(Arrays.copyOfRange(v, 1, v.length));
        List<TrObject> out = new ArrayList<>();
        while (!r.done()) {
            out.add(TrObject.read(r));
        }
        return out;
    }

    /**
     * The seq of my record (ANDROID.md 9.2): kept while its content is unchanged, else max(previous + 1, minute);
     * never below what the DHT already holds for me ({@code held}, -1 for nothing): that one again for the same
     * content (a restored install goes on from it), one more for other content, which the nodes would refuse at
     * an equal seq.
     */
    static long seq(long previous, boolean changed, long minute, long held, boolean heldSame) {
        long seq = changed ? Math.max(previous + 1, minute) : previous;
        return held < seq ? seq : heldSame ? held : held + 1;
    }

    /** My record as it now is, signed, its seq kept in {@code local}; {@code held}: the DHT's newest for me, or null. */
    public static Item mine(Sync.Local local, Keys keys, byte[] project, long minute, Item held) {
        return mine(local, keys, project, minute, held, null);
    }

    /** The same with {@code msg} in it ({@link #record}). */
    public static Item mine(Sync.Local local, Keys keys, byte[] project, long minute, Item held, TrObject msg) {
        byte[] v = record(local, keys, project, msg);
        byte[] had = local.value(V);
        long previous = Sync.number(local, SEQ, 0);
        long seq = seq(previous, !Arrays.equals(v, had), minute, held == null ? -1 : held.seq,
                held != null && Arrays.equals(held.v, v));
        if (seq != previous || !Arrays.equals(v, had)) {
            local.atomically(() -> {
                local.value(SEQ, ByteBuffer.allocate(8).putLong(seq).array());
                local.value(V, v);
            });
        }
        return Item.sign(keys, SALT, seq, v);
    }

    /** Whether my record's content differs from the one last signed. */
    public static boolean changed(Sync.Local local, Keys keys, byte[] project, TrObject msg) {
        return !Arrays.equals(record(local, keys, project, msg), local.value(V));
    }
}
