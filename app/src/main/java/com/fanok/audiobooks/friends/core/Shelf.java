package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A list page (friends-network.md 4.4): LIST, type 2, flags 0xFD (scope 3, everlasting, with a key), its stream key
 * {@code list 1 ‖ page 1}, its plaintext {@code entry × n} (n ≤ 53, 0 included), {@code entry = ref 6 ‖ pct 1 ‖ day 2},
 * sealed with the owner's group key like STATUS. Pages are stable: the published pages are the only record of
 * which entry is on which page, and {@link #plan} changes as few as it can.
 */
public final class Shelf {

    public static final int TYPE = 2;
    public static final int FLAGS = 0xFD;
    public static final int ENTRIES = 53;
    /** Pages of a list a reader takes: the largest cap fills 10; more is not a publisher of this format. */
    public static final int PAGES = 16;
    public static final int FAVORITES = 0, HISTORY = 1, AUTHORS = 2, NARRATORS = 3, LISTS = 4;
    /** How many entries a list publishes at most: the oldest by day beyond it are left out. */
    private static final int[] CAPS = {500, 200, 100, 100};
    /** pct for "unknown". */
    public static final int UNKNOWN = 255;

    private Shelf() {
    }

    /** One entry: the card's ref, the percent listened (0…100, {@link #UNKNOWN}), the day (days since EPOCH). */
    public static final class Entry {
        public final byte[] ref;
        public final int pct;
        public final int day;

        public Entry(byte[] ref, int pct, int day) {
            if (ref.length != 6 || pct < 0 || pct > 100 && pct != UNKNOWN || day >>> 16 != 0) {
                throw new IllegalArgumentException("entry out of range");
            }
            this.ref = ref;
            this.pct = pct;
            this.day = day;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Entry && Arrays.equals(ref, ((Entry) o).ref) && pct == ((Entry) o).pct
                    && day == ((Entry) o).day;
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(ref) * 31 + pct * 65537 + day;
        }
    }

    public static byte[] encode(List<Entry> entries) {
        if (entries.size() > ENTRIES) {
            throw new IllegalArgumentException("a page holds " + ENTRIES + " entries");
        }
        Bytes.Writer w = new Bytes.Writer();
        for (Entry e : entries) {
            w.put(e.ref).u8(e.pct).uint(e.day, 2);
        }
        return w.toByteArray();
    }

    /** Read strictly: a multiple of 9 bytes, at most 53 entries, each pct in range. */
    public static List<Entry> decode(byte[] plain) throws TrException {
        return TrException.reading(() -> decodeStrictly(plain));
    }

    private static List<Entry> decodeStrictly(byte[] plain) throws TrException {
        if (plain.length % 9 != 0 || plain.length > 9 * ENTRIES) {
            throw new TrException("bad page");
        }
        Bytes.Reader r = new Bytes.Reader(plain);
        List<Entry> out = new ArrayList<>();
        while (!r.done()) {
            byte[] ref = r.take(6);
            int pct = r.u8();
            int day = (int) r.uint(2);
            if (pct > 100 && pct != UNKNOWN) {
                throw new TrException("bad page");
            }
            out.add(new Entry(ref, pct, day));
        }
        return Collections.unmodifiableList(out);
    }

    /** Page {@code page} of list {@code list} of {@code keys}' owner, sealed for his friends. */
    public static TrObject seal(Keys keys, int list, int page, List<Entry> entries, long ver, byte[] salt)
            throws TrException {
        byte[] body = Cipher.seal(keys.group(Keys.GROUP_EPOCH), Keys.GROUP_EPOCH, salt, ver, encode(entries));
        return TrObject.sign(keys, TYPE, FLAGS, key(list, page), ver, body);
    }

    /** The entries of {@code o}, a verified LIST whose owner's group key of {@code epoch} is {@code group}. */
    public static List<Entry> open(TrObject o, int epoch, byte[] group) throws TrException {
        if (o.type != TYPE || o.key.length != 2) {
            throw new TrException("not a page");
        }
        return decode(Cipher.open(group, epoch, o.ver, o.body));
    }

    public static byte[] key(int list, int page) {
        return new byte[] {(byte) list, (byte) page};
    }

    /** The day of {@code unixSeconds}: whole days since {@link TrObject#EPOCH}, 0 before it. */
    public static int day(long unixSeconds) {
        return (int) Math.max(0, Math.min(0xFFFF, Math.floorDiv(unixSeconds - TrObject.EPOCH, 86400L)));
    }

    /** How many entries list {@code list} publishes, and a reader shows, at most. */
    public static int cap(int list) {
        return list < CAPS.length ? CAPS[list] : ENTRIES;
    }

    /**
     * A friend's list as a reader shows it, from its entries in the publisher's page order: the dated ones newest
     * first, then those of day 0 (not known: there before the publisher joined) in that order; {@code cap} at most.
     */
    public static List<Entry> shown(List<Entry> pageOrder, int cap) {
        List<Entry> sorted = new ArrayList<>(pageOrder);
        Collections.sort(sorted, (a, b) -> Integer.compare(b.day, a.day)); // stable; day 0 is the least of all
        return sorted.size() > cap ? new ArrayList<>(sorted.subList(0, cap)) : sorted;
    }

    /** {@code want} within the cap of {@code list}: the newest by day, the given order among equal days. */
    public static List<Entry> cap(int list, List<Entry> want) {
        return want.size() <= cap(list) ? want : shown(want, cap(list));
    }

    /**
     * The pages to seal so that a list's pages hold exactly {@code want} (distinct refs): an entry stays on the page
     * it is on (a changed pct or day changes that page alone), a removed one leaves its page, a new one goes to the
     * first page with room, else to a new page after the last; a page left empty is published empty, never dropped.
     * The entry of {@code hold} (the book playing) keeps its published pct when nothing else of it changed.
     *
     * @param pages the published pages: page number → entries; null for one that does not open, sealed again
     * @return the pages that change: page number → what they now hold
     */
    public static Map<Integer, List<Entry>> plan(Map<Integer, List<Entry>> pages, List<Entry> want, byte[] hold) {
        Map<String, Entry> wanted = new LinkedHashMap<>();
        for (Entry e : want) {
            wanted.put(Bytes.hex(e.ref), e);
        }
        Map<Integer, List<Entry>> next = new TreeMap<>();
        for (Map.Entry<Integer, List<Entry>> p : new TreeMap<>(pages).entrySet()) {
            List<Entry> kept = new ArrayList<>();
            for (Entry e : p.getValue() == null ? Collections.<Entry>emptyList() : p.getValue()) {
                Entry w = wanted.remove(Bytes.hex(e.ref));
                if (w != null) {
                    boolean held = hold != null && Arrays.equals(hold, e.ref) && w.day == e.day;
                    kept.add(held ? e : w);
                }
            }
            next.put(p.getKey(), kept);
        }
        int last = next.isEmpty() ? -1 : Collections.max(next.keySet());
        for (Entry e : wanted.values()) { // the new ones
            Integer room = null;
            for (Map.Entry<Integer, List<Entry>> p : next.entrySet()) {
                if (p.getValue().size() < ENTRIES) {
                    room = p.getKey();
                    break;
                }
            }
            if (room == null) {
                room = ++last;
                next.put(room, new ArrayList<Entry>());
            }
            next.get(room).add(e);
        }
        Map<Integer, List<Entry>> changed = new TreeMap<>();
        for (Map.Entry<Integer, List<Entry>> p : next.entrySet()) {
            List<Entry> was = pages.get(p.getKey());
            if (was == null || !was.equals(p.getValue())) {
                changed.put(p.getKey(), Collections.unmodifiableList(p.getValue()));
            }
        }
        return changed;
    }
}
