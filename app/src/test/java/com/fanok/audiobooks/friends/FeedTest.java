package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.friends.core.Peer;
import com.fanok.audiobooks.friends.core.Shelf;
import com.fanok.audiobooks.friends.core.Status;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/** The feed from the friends' statuses and lists, what of it is unread, and «Сейчас в сети»: the pure rules. */
public class FeedTest {

    private static final long HOUR = 3_600_000;
    private static final int TODAY = 330;
    private final long wall = Friends.day(TODAY) + 15 * HOUR; // today, 15:00

    private static byte[] ref(int i) {
        return new byte[] {0, 0, 0, 0, 0, (byte) i};
    }

    private static Db.Row row(int friend, int list, int ref, int pct, int day) {
        return new Db.Row(new byte[] {(byte) friend}, list, new Shelf.Entry(ref(ref), pct, day));
    }

    private Peer status(int friend, int state, int ref, int pct, long agoMs) {
        Peer p = new Peer(new byte[] {(byte) friend});
        p.statusVer = 1;
        p.state = state;
        p.book = ref(ref);
        p.pos = pct * 65535 / 100;
        p.at = (wall - agoMs) / 1000;
        return p;
    }

    private static List<String> told(List<Friends.Event> events) {
        List<String> out = new ArrayList<>();
        for (Friends.Event e : events) {
            out.add(e.person.substring(1) + " " + e.happened + " " + e.ref.substring(10) + (e.shared ? " shared" : ""));
        }
        return out;
    }

    @Test
    public void theFeedTellsWhatEachFriendDid() {
        Map<String, Long> met = new HashMap<>();
        met.put("03 " + Books.hex(ref(3)), wall - 72 * HOUR); // seen here three days ago
        met.put("06 " + Books.hex(ref(22)), wall - 72 * HOUR);
        List<Peer> friends = Arrays.asList(status(1, Status.PLAYING, 1, 30, 60_000), // listening now
                status(2, Status.PAUSED, 2, 5, 2 * HOUR), // paused, first seen now: started
                status(3, Status.PAUSED, 3, 50, HOUR), // paused, seen long ago: listened
                status(4, Status.PLAYING, 4, 100, 3 * HOUR), // at 100 %: finished
                status(5, Status.FINISHED, 5, 90, 4 * HOUR));
        List<Db.Row> rows = new ArrayList<>(); // newest first, as the database gives them
        rows.add(row(6, Shelf.HISTORY, 20, 100, TODAY)); // finished
        rows.add(row(6, Shelf.HISTORY, 21, 40, TODAY)); // first seen now, today: started
        rows.add(row(6, Shelf.HISTORY, 22, 40, TODAY)); // seen long ago: listened
        for (int i = 0; i < 3; i++) {
            rows.add(row(6, Shelf.FAVORITES, 30 + i, Shelf.UNKNOWN, TODAY));
        }
        rows.add(row(6, Shelf.AUTHORS, 40, Shelf.UNKNOWN, TODAY)); // a fourth of the day: over the cap
        rows.add(row(6, Shelf.NARRATORS, 41, Shelf.UNKNOWN, TODAY - 1)); // the day before: followed
        rows.add(row(6, Shelf.FAVORITES, 42, Shelf.UNKNOWN, 0)); // there before joining: no news
        rows.add(row(6, Shelf.HISTORY, 43, 40, 0));
        Set<String> mine = Collections.singleton(Books.hex(ref(30)));
        List<Friends.Event> events = Feed.events(friends, capped(rows, 300), new HashMap<String, String>(), met,
                mine, wall);
        assertEquals(Arrays.asList("1 LISTENING 01", "2 STARTED 02", "3 LISTENED 03", "4 FINISHED 04", "5 FINISHED 05",
                "6 FINISHED 14", "6 STARTED 15", "6 LISTENED 16", "6 FAVORITE 1e shared", "6 FAVORITE 1f",
                "6 FAVORITE 20", "6 FOLLOWED 29"), sortedByFriend(events));
        assertEquals(Shelf.NARRATORS, events.get(events.size() - 1).list); // the oldest: the narrator of yesterday
        assertTrue(Feed.events(Collections.<Peer>emptyList(), Collections.<Db.Row>emptyList(),
                new HashMap<String, String>(), met, mine, wall).isEmpty());
    }

    /** The rows as the database hands them to the feed: through {@link Feed#caps}, up to {@code limit}. */
    private static List<Db.Row> capped(List<Db.Row> rows, int limit) {
        java.util.function.Predicate<Db.Row> keep = Feed.caps();
        List<Db.Row> out = new ArrayList<>();
        for (Db.Row r : rows) {
            if (out.size() < limit && keep.test(r)) {
                out.add(r);
            }
        }
        return out;
    }

    @Test
    public void aBusyFriendCrowdsNobodyOutAndOnlyAFreshStatusIsListening() {
        List<Db.Row> rows = new ArrayList<>();
        for (int i = 0; i < 400; i++) { // one friend's 400 favourites of today, newest first
            rows.add(row(1, Shelf.FAVORITES, i % 250, Shelf.UNKNOWN, TODAY));
        }
        rows.add(row(2, Shelf.FAVORITES, 1, Shelf.UNKNOWN, TODAY - 1)); // another friend's, older
        List<Db.Row> read = capped(rows, 4);
        assertEquals(4, read.size());
        assertEquals(2, read.get(3).pk[0]); // the caps came before the limit: the other friend is there

        Peer stale = status(7, Status.PLAYING, 7, 30, 40 * 60_000); // its last word 40 minutes old
        Peer left = status(8, Status.PLAYING, 8, 30, 60_000);
        left.left = true;
        Peer ahead = status(9, Status.PLAYING, 9, 30, -HOUR); // a clock an hour ahead
        Map<String, Long> met = new HashMap<>();
        met.put("07 " + Books.hex(ref(7)), wall - 72 * HOUR);
        met.put("08 " + Books.hex(ref(8)), wall - 72 * HOUR);
        List<String> got = told(Feed.events(Arrays.asList(stale, left, ahead), Collections.<Db.Row>emptyList(),
                new HashMap<String, String>(), met, Collections.<String>emptySet(), wall));
        assertTrue(got.toString(), got.contains("7 LISTENED 07") && got.contains("8 LISTENED 08"));
        List<Friends.Event> one = Feed.events(Collections.singletonList(ahead), Collections.<Db.Row>emptyList(),
                new HashMap<String, String>(), new HashMap<String, Long>(), Collections.<String>emptySet(), wall);
        assertEquals(wall, one.get(0).at); // no future: now
        assertEquals(Friends.Happened.LISTENING, one.get(0).happened);
    }

    @Test
    public void aFinishOrAFavouriteOfABookShownBeforeIsNewsAgain() {
        Map<String, Long> met = new HashMap<>();
        List<Friends.Event> before = Feed.events(Collections.<Peer>emptyList(),
                Collections.singletonList(row(2, Shelf.HISTORY, 5, 40, TODAY)), new HashMap<String, String>(), met,
                Collections.<String>emptySet(), wall - 2 * HOUR);
        assertEquals(1, Feed.fresh(before, met, wall - 3 * HOUR, wall - 2 * HOUR));
        long seen = wall - HOUR; // the feed shown after that
        List<Friends.Event> after = Feed.events(Collections.<Peer>emptyList(),
                Collections.singletonList(row(2, Shelf.HISTORY, 5, 100, TODAY)), new HashMap<String, String>(), met,
                Collections.<String>emptySet(), wall);
        assertEquals(Friends.Happened.FINISHED, after.get(0).happened);
        assertEquals(1, Feed.fresh(after, met, seen, wall)); // the same book, finished: unread again
        List<Friends.Event> again = Feed.events(Collections.<Peer>emptyList(),
                Collections.singletonList(row(2, Shelf.HISTORY, 5, 100, TODAY)), new HashMap<String, String>(), met,
                Collections.<String>emptySet(), wall + HOUR);
        assertEquals(0, Feed.fresh(again, met, wall + 30 * 60_000, wall + HOUR)); // told once
    }


    /** The events by friend, then in their order: the feed itself goes newest first across friends. */
    private static List<String> sortedByFriend(List<Friends.Event> events) {
        List<Friends.Event> byFriend = new ArrayList<>(events);
        Collections.sort(byFriend, (a, b) -> a.person.compareTo(b.person)); // stable
        return told(byFriend);
    }

    @Test
    public void whatCameSinceTheFeedWasShownIsFresh() {
        Map<String, Long> met = new HashMap<>();
        List<Friends.Event> feed = Feed.events(Collections.singletonList(status(1, Status.PLAYING, 1, 30, 0)),
                Arrays.asList(row(2, Shelf.FAVORITES, 9, Shelf.UNKNOWN, TODAY),
                        row(3, Shelf.FAVORITES, 10, Shelf.UNKNOWN, TODAY - 2),
                        row(4, Shelf.HISTORY, 11, 40, TODAY - 20)), // a friend's old history, arriving now
                new HashMap<String, String>(), met, Collections.<String>emptySet(), wall);
        assertEquals(4, feed.size());
        assertEquals(3, Feed.fresh(feed, met, wall - HOUR, wall)); // first seen now, within 3 days
        assertEquals(0, Feed.fresh(feed, met, wall, wall)); // the feed shown now
        assertEquals(2, Feed.fresh(feed, met, 0, wall)); // a feed never shown: the last day only
    }


    @Test
    public void whoListensOpenlyNowNewestFirstNeverMe() throws Exception {
        long now = System.currentTimeMillis();
        long ver = com.fanok.audiobooks.friends.core.TrObject.minute(now / 1000);
        Map<String, com.fanok.audiobooks.friends.core.TrObject> publics = new java.util.LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        Map<String, Friends.Relation> relations = new HashMap<>();
        String me = null;
        int[] dts = {5, 1, 3, 40, 2}; // minutes since each one's event; the fourth is stale
        for (int i = 0; i < 5; i++) {
            com.fanok.audiobooks.friends.core.Keys k = new com.fanok.audiobooks.friends.core.Keys(
                    new byte[] {(byte) i, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21,
                            22, 23, 24, 25, 26, 27, 28, 29, 30, 31});
            String pk = Books.hex(k.pk);
            publics.put(pk, new Status(i == 2 ? Status.PAUSED : i == 1 ? Status.FINISHED : Status.PLAYING, 5, false,
                    ref(i + 1), 0x8000,
                    dts[i], Collections.<com.fanok.audiobooks.friends.core.Field>emptyList()).open(k, ver));
            names.put(pk, i == 4 ? "p4" : "p" + i);
            me = i == 4 ? pk : me; // the last one is mine: left out by its key, a namesake would stay
        }
        relations.put(publics.keySet().iterator().next(), Friends.Relation.FRIEND);
        List<Friends.Around> around = Feed.around(publics, names, relations, me,
                Collections.singleton(Books.hex(ref(3))), now);
        List<String> got = new ArrayList<>();
        for (Friends.Around a : around) {
            got.add(a.name + " " + a.relation + " " + a.state + (a.shared ? " shared" : ""));
        }
        assertEquals(Arrays.asList("p1 NONE FINISHED", "p2 NONE PAUSED shared", "p0 FRIEND PLAYING"), got);
        assertEquals(3, Feed.shown(publics, me, now).size()); // the stale one and mine dropped before names load
        assertEquals(50, around.get(0).pct);
    }

}
