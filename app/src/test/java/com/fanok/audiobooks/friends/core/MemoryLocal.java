package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@link Sync.Local} in memory, for the JVM tests. Peers go in and out as copies, as rows of a database would. */
final class MemoryLocal implements Sync.Local {

    final Map<String, byte[]> values = new HashMap<>();
    final Map<String, TrObject> objects = new LinkedHashMap<>();
    final Map<String, byte[]> signers = new HashMap<>();
    final Map<String, Long> known = new HashMap<>();
    final Map<String, Identity> identities = new LinkedHashMap<>();
    final Map<String, Peer> peers = new LinkedHashMap<>();
    final Map<String, Long> cursors = new HashMap<>();
    final Map<String, byte[]> cards = new HashMap<>();
    final Set<String> knownCards = new HashSet<>();
    final List<TrObject> orphans = new ArrayList<>();

    private int depth;

    /** All of {@code body}'s writes or none, as the database's transaction: a failure puts back what was before. */
    @Override
    public void atomically(Runnable body) {
        MemoryLocal before = depth == 0 ? copy() : null;
        depth++;
        try {
            body.run();
        } catch (RuntimeException | Error e) {
            if (before != null) {
                restore(before);
            }
            throw e;
        } finally {
            depth--;
        }
    }

    private void restore(MemoryLocal b) {
        values.clear();
        values.putAll(b.values);
        objects.clear();
        objects.putAll(b.objects);
        signers.clear();
        signers.putAll(b.signers);
        known.clear();
        known.putAll(b.known);
        identities.clear();
        identities.putAll(b.identities);
        peers.clear();
        peers.putAll(b.peers);
        cursors.clear();
        cursors.putAll(b.cursors);
        cards.clear();
        cards.putAll(b.cards);
        knownCards.clear();
        knownCards.addAll(b.knownCards);
        orphans.clear();
        orphans.addAll(b.orphans);
        pages.clear();
        pages.putAll(b.pages);
        counters.clear();
        counters.putAll(b.counters);
        rows.clear();
        rows.addAll(b.rows);
        rowId = b.rowId;
    }

    /**
     * Called with the name of each chat write ("message", "counters"): a test may make the storage fail; whatever
     * the hook throws comes out as the storage's failure ({@link StorageException}), as a database's would.
     */
    java.util.function.Consumer<String> onWrite = what -> {
    };

    private void write(String what) {
        try {
            onWrite.accept(what);
        } catch (StorageException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new StorageException(e);
        }
    }

    @Override
    public byte[] value(String key) {
        return values.get(key);
    }

    @Override
    public void value(String key, byte[] value) {
        if (value == null) {
            values.remove(key);
        } else {
            values.put(key, value);
        }
    }

    @Override
    public TrObject object(String stream) {
        return objects.get(stream);
    }

    @Override
    public void object(String stream, byte[] pk, TrObject o, boolean isKnown) {
        objects.put(stream, o);
        signers.put(stream, pk);
        known.put(stream, isKnown ? o.ver : -1);
    }

    @Override
    public void known(String stream, long ver) {
        if (known.containsKey(stream)) {
            known.put(stream, Math.max(known.get(stream), ver));
        }
    }

    @Override
    public Map<String, TrObject> unknown(Collection<byte[]> pks) {
        Set<String> owners = new HashSet<>();
        for (byte[] pk : pks) {
            owners.add(Bytes.hex(pk));
        }
        Map<String, TrObject> out = new LinkedHashMap<>();
        for (Map.Entry<String, TrObject> e : objects.entrySet()) {
            if (owners.contains(Bytes.hex(signers.get(e.getKey()))) && known.get(e.getKey()) < e.getValue().ver) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    @Override
    public Map<String, TrObject> objects(byte[] pk, long type) {
        Map<String, TrObject> out = new LinkedHashMap<>();
        for (Map.Entry<String, TrObject> e : objects.entrySet()) {
            if (java.util.Arrays.equals(signers.get(e.getKey()), pk) && e.getValue().type == type) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** Friends' list pages: by "pk list page". */
    final Map<String, List<Shelf.Entry>> pages = new java.util.TreeMap<>();

    @Override
    public void entries(byte[] pk, int list, int page, List<Shelf.Entry> entries) {
        pages.put(Bytes.hex(pk) + ' ' + list + ' ' + String.format("%03d", page), entries);
    }

    @Override
    public void forgetEntries(byte[] pk) {
        pages.keySet().removeIf(k -> k.startsWith(Bytes.hex(pk)));
    }

    /** The entries of a friend's list, page by page. */
    List<Shelf.Entry> list(byte[] pk, int list) {
        List<Shelf.Entry> out = new ArrayList<>();
        for (Map.Entry<String, List<Shelf.Entry>> e : pages.entrySet()) {
            if (e.getKey().startsWith(Bytes.hex(pk) + ' ' + list + ' ')) {
                out.addAll(e.getValue());
            }
        }
        return out;
    }

    @Override
    public void forgetKnown() {
        for (String s : known.keySet()) {
            known.put(s, -1L);
        }
    }

    @Override
    public Identity identity(byte[] pk) {
        return identities.get(Bytes.hex(pk));
    }

    @Override
    public List<Identity> identities(byte[] shortId) {
        List<Identity> out = new ArrayList<>();
        for (Identity id : identities.values()) {
            if (java.util.Arrays.equals(TrObject.shortId(id.pk), shortId)) {
                out.add(id);
            }
        }
        return out;
    }

    @Override
    public void identity(Identity id) {
        identities.put(Bytes.hex(id.pk), id);
    }

    /** Called with every peer read by key: a test may make it throw. */
    java.util.function.Consumer<byte[]> onPeer = pk -> {
    };

    @Override
    public Peer peer(byte[] pk) {
        onPeer.accept(pk);
        Peer p = peers.get(Bytes.hex(pk));
        return p == null ? null : copy(p);
    }

    @Override
    public List<Peer> peers() {
        List<Peer> out = new ArrayList<>();
        for (Peer p : peers.values()) {
            out.add(copy(p));
        }
        return out;
    }

    @Override
    public void peer(Peer p) {
        peers.put(Bytes.hex(p.pk), copy(p));
    }

    static Peer copy(Peer p) {
        Peer c = new Peer(p.pk);
        c.out = p.out;
        c.outVer = p.outVer;
        c.code = p.code;
        c.dirty = p.dirty;
        c.in = p.in;
        c.inVer = p.inVer;
        c.declined = p.declined;
        c.epoch = p.epoch;
        c.group = p.group;
        c.statusVer = p.statusVer;
        c.state = p.state;
        c.book = p.book;
        c.pos = p.pos;
        c.at = p.at;
        c.left = p.left;
        c.alias = p.alias;
        return c;
    }

    @Override
    public long cursor(int kind, byte[] shortId) {
        Long c = cursors.get(kind + Bytes.hex(shortId));
        return c == null ? 0 : c;
    }

    @Override
    public void cursor(int kind, byte[] shortId, long cursor) {
        cursors.put(kind + Bytes.hex(shortId), cursor);
    }

    @Override
    public void forgetCursors() {
        cursors.clear();
    }

    @Override
    public byte[] card(byte[] ref) {
        return cards.get(Bytes.hex(ref));
    }

    @Override
    public void card(byte[] ref, byte[] card, boolean isKnown) {
        cards.put(Bytes.hex(ref), card);
        if (isKnown) {
            knownCards.add(Bytes.hex(ref));
        } else {
            knownCards.remove(Bytes.hex(ref));
        }
    }

    @Override
    public List<byte[]> unknownCards() {
        List<byte[]> out = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : cards.entrySet()) {
            if (!knownCards.contains(e.getKey())) {
                out.add(e.getValue());
            }
        }
        return out;
    }

    /** How many orphans are kept. */
    int room = 200;

    @Override
    public boolean orphan(TrObject o) {
        orphans.add(o);
        if (orphans.size() > room) {
            orphans.remove(0);
            return true;
        }
        return false;
    }

    @Override
    public List<TrObject> orphans(byte[] shortId) {
        List<TrObject> out = new ArrayList<>();
        for (TrObject o : new ArrayList<>(orphans)) {
            if (java.util.Arrays.equals(o.owner, shortId)) {
                out.add(o);
                orphans.remove(o);
            }
        }
        return out;
    }

    /** A backup of this state as it is now: every table copied. */
    MemoryLocal copy() {
        MemoryLocal c = new MemoryLocal();
        c.values.putAll(values);
        c.objects.putAll(objects);
        c.signers.putAll(signers);
        c.known.putAll(known);
        c.identities.putAll(identities);
        for (Map.Entry<String, Peer> e : peers.entrySet()) {
            c.peers.put(e.getKey(), copy(e.getValue()));
        }
        c.cursors.putAll(cursors);
        c.cards.putAll(cards);
        c.knownCards.addAll(knownCards);
        c.orphans.addAll(orphans);
        c.pages.putAll(pages);
        for (Map.Entry<String, Msg.Counters> e : counters.entrySet()) {
            c.counters.put(e.getKey(), copy(e.getValue()));
        }
        for (Msg.Row r : rows) {
            c.rows.add(copy(r));
        }
        c.rowId = rowId;
        return c;
    }

    // ---- chats, as the tables msg and chat keep them ----

    final Map<String, Msg.Counters> counters = new LinkedHashMap<>();
    final List<Msg.Row> rows = new ArrayList<>();
    private long rowId;

    @Override
    public Msg.Counters counters(byte[] pk) {
        Msg.Counters c = counters.get(Bytes.hex(pk));
        return c == null ? null : copy(c);
    }

    @Override
    public void counters(byte[] pk, Msg.Counters c) {
        write("counters");
        counters.put(Bytes.hex(pk), copy(c));
    }

    private static Msg.Counters copy(Msg.Counters c) {
        Msg.Counters k = new Msg.Counters();
        k.ackIn = c.ackIn;
        k.ackOut = c.ackOut;
        k.lastN = c.lastN;
        k.feat = c.feat;
        return k;
    }

    @Override
    public List<byte[]> chats() {
        List<byte[]> out = new ArrayList<>();
        for (String pk : counters.keySet()) {
            out.add(Hex.bytes(pk));
        }
        return out;
    }

    @Override
    public List<Msg.Row> outbox(byte[] pk) {
        List<Msg.Row> out = new ArrayList<>();
        for (Msg.Row r : rows) {
            if (r.mine && java.util.Arrays.equals(r.pk, pk) && r.state < Msg.DELIVERED) {
                out.add(copy(r));
            }
        }
        out.sort(java.util.Comparator.comparingLong((Msg.Row r) -> r.n == 0 ? Long.MAX_VALUE : r.n)
                .thenComparingLong(r -> r.id));
        return out;
    }

    /** The messages of one side of the chat with {@code pk}, as kept: by number, the unnumbered last. */
    List<Msg.Row> rows(byte[] pk, boolean mine) {
        List<Msg.Row> out = new ArrayList<>();
        for (Msg.Row r : rows) {
            if (r.mine == mine && java.util.Arrays.equals(r.pk, pk)) {
                out.add(copy(r));
            }
        }
        out.sort(java.util.Comparator.comparingLong((Msg.Row r) -> r.n == 0 ? Long.MAX_VALUE : r.n)
                .thenComparingLong(r -> r.id));
        return out;
    }

    private static Msg.Row copy(Msg.Row r) {
        return new Msg.Row(r.id, r.pk, r.mine, r.n, r.kind, r.body, r.at, r.state, r.ver);
    }

    @Override
    public Msg.Row message(byte[] pk, boolean mine, long n) {
        for (Msg.Row r : rows) {
            if (n > 0 && r.mine == mine && r.n == n && java.util.Arrays.equals(r.pk, pk)) {
                return copy(r);
            }
        }
        return null;
    }

    @Override
    public boolean message(Msg.Row r) {
        write("message");
        for (Msg.Row h : rows) {
            if (r.n != 0 && h.n == r.n && h.mine == r.mine && java.util.Arrays.equals(h.pk, r.pk)) {
                r.id = -1;
                return false;
            }
        }
        r.id = ++rowId;
        rows.add(copy(r));
        return true;
    }

    private Msg.Row row(long id) {
        for (Msg.Row r : rows) {
            if (r.id == id) {
                return r;
            }
        }
        return null;
    }

    @Override
    public void update(Msg.Row u) {
        Msg.Row r = row(u.id);
        for (Msg.Row h : rows) { // UNIQUE(pk, mine, n) as the table has it; unnumbered (NULL there) never clashes
            if (u.n > 0 && h != r && h.n == u.n && r != null && h.mine == r.mine && java.util.Arrays.equals(h.pk, r.pk)) {
                throw new StorageException("UNIQUE constraint failed: msg.pk, msg.mine, msg.n");
            }
        }
        if (r != null) {
            r.n = u.n;
            r.state = u.state;
            r.ver = u.ver;
        }
    }

    @Override
    public void accepted(byte[] pk, long ver) {
        for (Msg.Row r : rows) {
            if (r.mine && java.util.Arrays.equals(r.pk, pk) && r.ver == ver && r.state == Msg.QUEUED) {
                r.state = Msg.SENT;
            }
        }
    }

    @Override
    public void delivered(byte[] pk, long n) {
        for (Msg.Row r : rows) {
            if (r.mine && java.util.Arrays.equals(r.pk, pk) && r.n > 0 && r.n <= n && r.state < Msg.DELIVERED) {
                r.state = Msg.DELIVERED;
            }
        }
    }

    @Override
    public void forget(byte[] pk, long id) {
        for (Msg.Row r : rows) {
            if (r.mine && java.util.Arrays.equals(r.pk, pk) && (id < 0 || r.id == id) && r.state != Msg.RETIRED) {
                r.state = Msg.WITHDRAWN;
            }
        }
        rows.removeIf(r -> java.util.Arrays.equals(r.pk, pk) && (id < 0 || r.id == id) && !r.mine);
    }
}
