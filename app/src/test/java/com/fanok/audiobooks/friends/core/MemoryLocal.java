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

    @Override
    public void atomically(Runnable body) {
        body.run();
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

    @Override
    public Peer peer(byte[] pk) {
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
}
