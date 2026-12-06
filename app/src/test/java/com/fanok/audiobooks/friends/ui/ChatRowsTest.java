package com.fanok.audiobooks.friends.ui;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Calendar;
import java.util.TimeZone;
import org.junit.Test;

/** How a chat is laid out and read: the days' headings, the groups, the older page, what counts as read. */
public class ChatRowsTest {

    private static final TimeZone ZONE = TimeZone.getTimeZone("Europe/Moscow");
    private static final long MINUTE = 60_000;
    private static final int DAY = ChatRows.DAY, HEAD = ChatRows.HEAD;

    private static long at(int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance(ZONE);
        c.clear();
        c.set(year, month - 1, day, hour, minute);
        return c.getTimeInMillis();
    }

    @Test
    public void aHeadingForEachDayInMyZone() {
        long[] at = {at(2026, 12, 4, 23, 56), at(2026, 12, 4, 23, 58), at(2026, 12, 5, 0, 1), at(2026, 12, 6, 9, 0)};
        boolean[] mine = {false, false, false, false};
        assertArrayEquals(new int[] {DAY | HEAD, 0, DAY | HEAD, DAY | HEAD}, ChatRows.layout(at, mine, ZONE));
        // the same moments are one day in a zone three hours behind: 20:56, 20:58, 21:01 of the fourth
        TimeZone utc = TimeZone.getTimeZone("UTC");
        assertArrayEquals(new int[] {DAY | HEAD, 0, 0, DAY | HEAD}, ChatRows.layout(at, mine, utc));
    }

    @Test
    public void aGroupIsOneSideWithinFiveMinutes() {
        long t = at(2026, 12, 6, 12, 0);
        long[] at = {t, t + MINUTE, t + 2 * MINUTE, t + 3 * MINUTE, t + 3 * MINUTE + ChatRows.GROUP_MS, t + 20 * MINUTE};
        boolean[] mine = {false, false, true, true, true, false};
        assertArrayEquals(new int[] {DAY | HEAD, 0, HEAD, 0, HEAD, HEAD}, ChatRows.layout(at, mine, ZONE));
    }

    @Test
    public void aClockSetBackOpensAGroupButNoSecondHeading() {
        long t = at(2026, 12, 6, 12, 0);
        long[] at = {t, t - 30 * MINUTE, t - 29 * MINUTE};
        boolean[] mine = {true, true, true};
        assertArrayEquals(new int[] {DAY | HEAD, HEAD, 0}, ChatRows.layout(at, mine, ZONE));
        assertArrayEquals(new int[0], ChatRows.layout(new long[0], new boolean[0], ZONE));
    }

    @Test
    public void aLateMessageHasItsOwnDayAndTheDayAfterItReturns() {
        // in the order they came: two of today, one written yesterday that came only now, one more of today
        long[] at = {at(2026, 12, 6, 10, 0), at(2026, 12, 6, 10, 1), at(2026, 12, 5, 23, 0), at(2026, 12, 6, 10, 2)};
        boolean[] mine = {false, false, false, false};
        assertArrayEquals(new int[] {DAY | HEAD, 0, DAY | HEAD, DAY | HEAD}, ChatRows.layout(at, mine, ZONE));
        // one of long ago between two of mine: each under its own heading
        long[] other = {at(2026, 12, 6, 10, 0), at(2026, 11, 1, 9, 0), at(2026, 12, 6, 10, 1)};
        assertArrayEquals(new int[] {DAY | HEAD, DAY | HEAD, DAY | HEAD},
                ChatRows.layout(other, new boolean[] {true, false, true}, ZONE));
    }

    @Test
    public void inTheOrderOfArrivalNothingBelowTheScreenIsReadWithWhatIsOnIt() {
        // as the facade gives them: by their newest rows; the third was written first and came last
        long[] last = {21, 22, 25, 26, 30};
        boolean[] mine = {false, false, true, false, false};
        boolean[] unread = {true, true, false, true, true};
        for (int visible = 0; visible < last.length; visible++) {
            long upTo = ChatRows.readUpTo(last, mine, unread, visible);
            for (int below = visible + 1; below < last.length; below++) {
                assertTrue("row " + last[below] + " is below the screen", last[below] > upTo);
            }
        }
        assertEquals(22, ChatRows.readUpTo(last, mine, unread, 2)); // mine on screen last: theirs above it are read
    }

    @Test
    public void theDayIsTheCalendarDayOfTheZone() {
        assertEquals(ChatRows.day(at(2026, 12, 6, 0, 0), ZONE), ChatRows.day(at(2026, 12, 6, 23, 59), ZONE));
        assertEquals(ChatRows.day(at(2026, 12, 6, 12, 0), ZONE) + 1, ChatRows.day(at(2026, 12, 7, 0, 0), ZONE));
        assertEquals(-1, ChatRows.day(-1, TimeZone.getTimeZone("UTC"))); // before 1970: floored, not truncated
    }

    /**
     * An older page is asked for near the top while the pages asked for are in and came full ({@code more}): the rule
     * changed in round 3, so that a page of rows adding no message to show (reactions only) does not stop paging.
     */
    @Test
    public void anOlderPageIsAskedNearTheTopWhileThereIsMore() {
        assertTrue(ChatRows.older(0, 50, true, 0));
        assertTrue(ChatRows.older(ChatRows.NEAR_TOP, 50, true, 0));
        assertFalse(ChatRows.older(ChatRows.NEAR_TOP + 1, 50, true, 0)); // not near the top yet
        assertFalse(ChatRows.older(-1, 50, true, 0)); // not laid out
        assertFalse(ChatRows.older(0, 50, false, 0)); // on its way, or nothing older: the pages read did not come full
        assertTrue(ChatRows.older(0, 3, true, 0)); // 50 rows folded into 3 messages: the next page all the same
    }

    /**
     * A full page that adds no message to show (reactions only; the newest page too, with nothing on screen to
     * scroll) asks for the next one at once, wherever the screen is; a bounded run of such pages, never forever.
     */
    @Test
    public void aPageOfReactionsOnlyAsksForTheNextAtOnceBounded() {
        assertTrue(ChatRows.older(-1, 0, true, 1)); // the newest page holds only reactions: nothing laid out
        assertTrue(ChatRows.older(ChatRows.NEAR_TOP + 10, 40, true, 1)); // an older one added none: far from the top
        assertTrue(ChatRows.older(-1, 0, true, ChatRows.EMPTY_PAGES));
        assertFalse(ChatRows.older(-1, 0, true, ChatRows.EMPTY_PAGES + 1)); // enough in a row: no loop
        assertFalse(ChatRows.older(-1, 0, false, 1)); // not full: nothing older, or on its way
        assertFalse(ChatRows.older(0, 0, true, 0)); // nothing asked yet that came back empty
        int pages = 1;
        int empties = 0;
        for (int redraw = 0; redraw < 100; redraw++) { // ChatFragment.seen on a chat of reactions only, every page full
            if (!ChatRows.older(-1, 0, true, empties + 1)) {
                break;
            }
            empties++;
            pages++;
        }
        assertEquals(1 + ChatRows.EMPTY_PAGES, pages);
    }

    @Test
    public void readUpToTheNewestUnreadOfTheirsOnScreen() {
        long[] last = {10, 11, 14, 15, 18};
        boolean[] mine = {false, true, false, false, false};
        boolean[] unread = {false, false, true, true, true};
        assertEquals(0, ChatRows.readUpTo(last, mine, unread, 1)); // nothing unread in sight
        assertEquals(14, ChatRows.readUpTo(last, mine, unread, 2));
        assertEquals(15, ChatRows.readUpTo(last, mine, unread, 3)); // the one below the screen stays unread
        assertEquals(18, ChatRows.readUpTo(last, mine, unread, 4));
        assertEquals(18, ChatRows.readUpTo(last, mine, unread, 99));
        assertEquals(0, ChatRows.readUpTo(last, mine, unread, -1)); // not laid out
        // a long text is read up to its last part; mine are never "unread"
        assertEquals(0, ChatRows.readUpTo(new long[] {7}, new boolean[] {true}, new boolean[] {true}, 0));
    }
}
