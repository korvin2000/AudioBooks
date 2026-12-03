package com.fanok.audiobooks.friends;

import com.fanok.audiobooks.friends.core.AddCode;
import com.fanok.audiobooks.friends.core.Peer;
import com.fanok.audiobooks.friends.core.Shelf;
import com.fanok.audiobooks.friends.core.Status;
import com.fanok.audiobooks.friends.core.TrObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * «Что слушают друзья» and «Сейчас в сети» (friends-network.md 4.7, П5): what the screens are told of the friends'
 * statuses and lists and of the open statuses held. Pure; the engine reads the database and keeps what came of it.
 */
final class Feed {

    /** The feed's length, and «Сейчас в сети»'s. */
    static final int FEED = 300, AROUND = 200;
    /** A status this recent (s) says its owner is there now. */
    static final long ONLINE_S = 25 * 60;
    private static final long DAY_MS = 24 * 3600_000L;
    /** Favourites and persons told a friend a day; an item counts as unread when it happened within these days. */
    private static final int FAVORITES_A_DAY = 3, FRESH_DAYS = 3;

    private Feed() {
    }

    /**
     * What the feed is of: what the friends did, from their statuses ({@code friends}) and the dated entries of their
     * lists ({@code rows}, newest first; day 0, there before they joined, is no news): a book STARTED (first seen here
     * within the last day, and that recent), LISTENING now, LISTENED, FINISHED (finished or at 100 %), a FAVORITE, a
     * person FOLLOWED; at most 3 favourites and persons a friend a day, the newest. One item a friend and ref (its
     * newest), newest first, 300 at most; {@code shared} when it is in my library ({@code mine}, refs in hex).
     * {@code met}: when this phone first saw each "friend ref" (epoch ms), what it had not yet seen added as {@code wall}.
     */
    static List<Friends.Event> events(List<Peer> friends, List<Db.Row> rows, Map<String, String> names,
            Map<String, Long> met, Set<String> mine, long wall) {
        Map<String, Friends.Event> newest = new LinkedHashMap<>(); // by friend and ref
        for (Peer p : friends) {
            if (p.statusVer != 0 && p.state != Status.IDLE && !Arrays.equals(p.book, new byte[6])) {
                int pct = Books.percent(p.pos);
                long at = Math.min(p.at * 1000, wall); // a clock ahead tells no future
                boolean began = began(met, wall, p.pk, p.book, at);
                boolean now = p.state == Status.PLAYING && !p.left && wall - at < ONLINE_S * 1000; // the status fresh
                Friends.Happened h = p.state == Status.FINISHED || pct >= 100 ? Friends.Happened.FINISHED
                        : now ? Friends.Happened.LISTENING : began ? Friends.Happened.STARTED : Friends.Happened.LISTENED;
                keep(newest, event(p.pk, p.book, names, h, at, pct, -1, mine));
            }
        }
        for (Db.Row r : rows) { // capped as read (caps): dated, a few favourites a friend a day
            long at = Math.min(Friends.day(r.entry.day), wall);
            int pct = r.entry.pct == Shelf.UNKNOWN ? -1 : r.entry.pct;
            boolean history = r.list == Shelf.HISTORY;
            boolean began = began(met, wall, r.pk, r.entry.ref, at);
            Friends.Happened h = !history ? r.list == Shelf.FAVORITES ? Friends.Happened.FAVORITE
                    : Friends.Happened.FOLLOWED : pct >= 100 ? Friends.Happened.FINISHED
                    : began ? Friends.Happened.STARTED : Friends.Happened.LISTENED;
            keep(newest, event(r.pk, r.entry.ref, names, h, at, pct, r.list, mine));
        }
        List<Friends.Event> out = new ArrayList<>(newest.values());
        Collections.sort(out, (a, b) -> Long.compare(b.at, a.at));
        out = out.size() > FEED ? new ArrayList<>(out.subList(0, FEED)) : out;
        for (Friends.Event e : out) {
            if (!met.containsKey(identity(e))) { // first told now: a later finish or favourite is news again
                met.put(identity(e), wall);
            }
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * What the feed reads of the friends' list rows (newest first): only dated ones (day 0 is no news), and at most 3
     * favourites and persons a friend a day, the first (newest) of them; it decides as the rows are read, before the
     * feed's 300, so a busy friend crowds nobody out.
     */
    static Predicate<Db.Row> caps() {
        Map<String, Integer> told = new HashMap<>(); // by friend and day
        return r -> {
            String day = Books.hex(r.pk) + ' ' + r.entry.day;
            int n = told.containsKey(day) ? told.get(day) : 0;
            if (r.entry.day == 0 || r.list != Shelf.HISTORY && n >= FAVORITES_A_DAY) {
                return false;
            }
            told.put(day, r.list == Shelf.HISTORY ? n : n + 1);
            return true;
        };
    }

    /**
     * How many items of the feed this phone first saw after {@code seen} (epoch ms, 0: never shown) and that happened
     * lately themselves, within 3 days (within a day for a feed never shown): the unread ones, a friend's old history
     * arriving at once not among them.
     */
    static int fresh(List<Friends.Event> feed, Map<String, Long> met, long seen, long now) {
        long lately = seen == 0 ? DAY_MS : FRESH_DAYS * DAY_MS;
        int n = 0;
        for (Friends.Event e : feed) {
            Long first = met.get(identity(e));
            n += first != null && first > seen && now - e.at < lately ? 1 : 0;
        }
        return n;
    }

    /** An item's identity for what is unread: the friend, the ref and the kind (listening in any form is one). */
    private static String identity(Friends.Event e) {
        int kind = e.happened == Friends.Happened.FINISHED ? 1 : e.happened == Friends.Happened.FAVORITE ? 2
                : e.happened == Friends.Happened.FOLLOWED ? 3 : 0;
        return e.person + ' ' + e.ref + "0" + kind;
    }

    /** Whether a friend's ref was first seen here within the last day, and its event is that recent; seen now if new. */
    private static boolean began(Map<String, Long> met, long wall, byte[] pk, byte[] ref, long at) {
        String key = Books.hex(pk) + ' ' + Books.hex(ref);
        if (!met.containsKey(key)) {
            met.put(key, wall);
        }
        return wall - met.get(key) < DAY_MS && wall - at < DAY_MS;
    }

    private static Friends.Event event(byte[] pk, byte[] ref, Map<String, String> names, Friends.Happened h, long at,
            int pct, int list, Set<String> mine) {
        String id = Books.hex(pk);
        return new Friends.Event(id, names.get(id), h, at, pct, list, Books.hex(ref), mine.contains(Books.hex(ref)),
                null, null);
    }

    /** Keeps the newest event of a friend's book; at the same time, the one told first (now, then the lists). */
    private static void keep(Map<String, Friends.Event> newest, Friends.Event e) {
        String key = e.person + e.ref;
        Friends.Event had = newest.get(key);
        if (had == null || e.at > had.at) {
            newest.put(key, e);
        }
    }

    /**
     * «Сейчас в сети»: the participants listening openly now, from the open statuses held ({@code publics}, by owner):
     * what {@link Status#shown} shows at {@code wall}, never mine ({@code me}), the newest event first, 200 at most;
     * {@code names} and {@code relations} by owner, {@code mine} my library's refs.
     */
    static List<Friends.Around> around(Map<String, TrObject> publics, Map<String, String> names,
            Map<String, Friends.Relation> relations, String me, Set<String> mine, long wall) {
        List<Friends.Around> out = new ArrayList<>();
        for (Map.Entry<String, TrObject> e : shown(publics, me, wall).entrySet()) {
            Status s = Status.shown(e.getValue(), wall); // shown: never null here
            String ref = Books.hex(s.book);
            Friends.Relation relation = relations.get(e.getKey());
            out.add(new Friends.Around(e.getKey(), names.containsKey(e.getKey()) ? names.get(e.getKey()) : "",
                    tag(Books.bytes(e.getKey())), relation == null ? Friends.Relation.NONE : relation,
                    Friends.Listening.values()[s.state], Books.percent(s.pos), Status.at(e.getValue(), s), ref,
                    mine.contains(ref), null));
        }
        Collections.sort(out, (a, b) -> Long.compare(b.at, a.at));
        return out.size() > AROUND ? new ArrayList<>(out.subList(0, AROUND)) : out;
    }

    /**
     * The open statuses that show at {@code wall} (not expired, not "left", something playing, recent), mine
     * ({@code me}, by full key) left out: what names are then loaded for.
     */
    static Map<String, TrObject> shown(Map<String, TrObject> publics, String me, long wall) {
        Map<String, TrObject> out = new LinkedHashMap<>();
        for (Map.Entry<String, TrObject> e : publics.entrySet()) {
            if (!e.getKey().equals(me) && Status.shown(e.getValue(), wall) != null) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** The tag of {@code Name#K3F9}: the add code's first four characters. */
    static String tag(byte[] pk) {
        return AddCode.of(pk, 0).toString().substring(0, 4);
    }
}
