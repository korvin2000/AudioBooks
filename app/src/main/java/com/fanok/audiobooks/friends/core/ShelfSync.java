package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * My lists and my friends' (friends-network.md 4.4): what my pages should hold until a batch seals the fewest that
 * change, my published pages read back from my own LIST objects (the only record of which entry is where), and a
 * friend's pages read with their key. Part of {@link Sync}, on its thread.
 */
final class ShelfSync {

    /** A pct change of the book playing re-seals its page at most this often: STATUS says it meanwhile. */
    private static final long PCT_MS = 10 * 60_000;

    private final Sync.Local local;
    private final Keys keys;
    private final LongSupplier clock;
    /** The entries my lists should hold, by list, until the next batch seals them; the book playing and when a pct
     *  change of it last re-sealed a page (Unix ms). */
    private final Map<Integer, List<Shelf.Entry>> lists = new HashMap<>();
    private byte[] playing;
    private long pctAt;
    /** My pages to seal again as they are (a clock rebase), by list and page. */
    private final Map<Integer, Map<Integer, List<Shelf.Entry>>> reseal = new HashMap<>();
    /** An own page came from the store: the lists are to be planned again whatever the app's library says. */
    private boolean replan;

    ShelfSync(Sync.Local local, Keys keys, LongSupplier clock) {
        this.local = local;
        this.keys = keys;
        this.clock = clock;
    }

    void lists(Map<Integer, List<Shelf.Entry>> want, byte[] playing) {
        for (Map.Entry<Integer, List<Shelf.Entry>> e : want.entrySet()) {
            lists.put(e.getKey(), Shelf.cap(e.getKey(), e.getValue()));
        }
        this.playing = playing;
    }

    /** Whether pages wait to be planned or sealed again. */
    boolean pending() {
        return !lists.isEmpty() || !reseal.isEmpty();
    }

    /**
     * My published pages of {@code list}, read from my own LIST objects: page number → entries; null for a page that
     * does not open, which keeps its number and is sealed again in place.
     */
    Map<Integer, List<Shelf.Entry>> pages(int list) {
        Map<Integer, List<Shelf.Entry>> pages = new HashMap<>();
        for (TrObject o : local.objects(keys.pk, Shelf.TYPE).values()) {
            if (o.key.length == 2 && o.key[0] == list) {
                try {
                    pages.put(o.key[1] & 0xff, Shelf.open(o, Keys.GROUP_EPOCH, keys.group(Keys.GROUP_EPOCH)));
                } catch (TrException e) {
                    pages.put(o.key[1] & 0xff, null);
                }
            }
        }
        return pages;
    }

    /** Whether an own page came from the store since the last call: the app's lists are to be planned again. */
    boolean replan() {
        boolean was = replan;
        replan = false;
        return was;
    }

    /** My page as the store has it: what the app wants is compared with it again. */
    void adopted() {
        replan = true;
    }

    /** The refs of the entries of my pages. */
    List<byte[]> refs() {
        List<byte[]> refs = new ArrayList<>();
        for (int list = 0; list < Shelf.LISTS; list++) {
            for (List<Shelf.Entry> page : pages(list).values()) {
                for (Shelf.Entry e : page == null ? Collections.<Shelf.Entry>emptyList() : page) {
                    refs.add(e.ref);
                }
            }
        }
        return refs;
    }

    /** My page {@code o}, refused for its version: sealed again as it is, under its own page number. */
    void reseal(TrObject o) throws TrException {
        if (o.key.length != 2) {
            return;
        }
        Map<Integer, List<Shelf.Entry>> list = reseal.get(o.key[0] & 0xff);
        if (list == null) {
            list = new HashMap<>();
            reseal.put(o.key[0] & 0xff, list);
        }
        list.put(o.key[1] & 0xff, Shelf.open(o, Keys.GROUP_EPOCH, keys.group(Keys.GROUP_EPOCH)));
    }

    /**
     * The pages to seal now, by list and page: those a rebase gives back as they were, then the fewest that make my
     * lists what the app wants. Nothing waits after it.
     */
    Map<Integer, Map<Integer, List<Shelf.Entry>>> take() {
        long wall = clock.getAsLong();
        byte[] hold = wall - pctAt < PCT_MS ? playing : null;
        Map<Integer, Map<Integer, List<Shelf.Entry>>> seal = new HashMap<>(reseal);
        for (Map.Entry<Integer, List<Shelf.Entry>> want : lists.entrySet()) {
            Map<Integer, List<Shelf.Entry>> pages = pages(want.getKey());
            Map<Integer, List<Shelf.Entry>> planned = Shelf.plan(pages, want.getValue(), hold);
            for (Map.Entry<Integer, List<Shelf.Entry>> page : planned.entrySet()) {
                if (playing != null && changed(pages.get(page.getKey()), page.getValue(), playing)) {
                    pctAt = wall; // the book playing moved its page: not again for 10 min
                }
            }
            Map<Integer, List<Shelf.Entry>> all = seal.containsKey(want.getKey())
                    ? new HashMap<>(seal.get(want.getKey())) : new HashMap<Integer, List<Shelf.Entry>>();
            all.putAll(planned);
            seal.put(want.getKey(), all);
        }
        lists.clear();
        reseal.clear();
        return seal;
    }

    /** Whether the entry of {@code ref} differs between a page as it was and as it is sealed now. */
    private static boolean changed(List<Shelf.Entry> was, List<Shelf.Entry> now, byte[] ref) {
        Shelf.Entry before = null;
        Shelf.Entry after = null;
        for (Shelf.Entry e : was == null ? Collections.<Shelf.Entry>emptyList() : was) {
            before = Arrays.equals(e.ref, ref) ? e : before;
        }
        for (Shelf.Entry e : now) {
            after = Arrays.equals(e.ref, ref) ? e : after;
        }
        return before != null && after != null && !before.equals(after);
    }

    /**
     * A friend's list page, opened with their key, in place of what that page held; a list unknown here, or a page
     * number no publisher within the caps reaches, is left.
     */
    void read(Peer p, TrObject o) {
        if (p.group == null || o.key.length != 2 || (o.key[0] & 0xff) >= Shelf.LISTS
                || (o.key[1] & 0xff) >= Shelf.PAGES) {
            return;
        }
        try {
            local.entries(p.pk, o.key[0], o.key[1] & 0xff, Shelf.open(o, p.epoch, p.group));
        } catch (TrException e) {
            // not a page that opens: stored and passed on
        }
    }

    /** Every stored page of {@code p}'s: what came before their key. */
    void readAll(Peer p) {
        for (TrObject page : local.objects(p.pk, Shelf.TYPE).values()) {
            read(p, page);
        }
    }
}
