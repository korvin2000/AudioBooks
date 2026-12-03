package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** When the status goes out: the player's repeats do not postpone it, and presence is never held back. */
public class BeatTest {

    /** The presence heartbeat ({@link Rhythm#beat} in the app). */
    private static final long S = 1000, MIN = 60 * S, EVERY = 20 * MIN;

    @Test
    public void repeatsDoNotPostponeTheSettledChange() {
        Beat beat = new Beat();
        beat.quiet("left x"); // started in the background: nothing to say
        assertFalse(beat.due(0, false));
        assertEquals(Long.MAX_VALUE, beat.next(0, false));
        beat.saw("playing x", 1000 * S);
        for (long t = 1010 * S; t < 1030 * S; t += 10 * S) {
            beat.saw("playing x", t); // a checkpoint every 10 s
        }
        assertFalse(beat.due(1029 * S, false));
        assertTrue(beat.due(1030 * S, false));
        assertEquals(5 * S, beat.next(1025 * S, false));
    }

    @Test
    public void onlyTheLastChangeIsSaidAndNoneWhenItCameBack() {
        Beat beat = new Beat();
        beat.published("paused x", -1, 0, EVERY);
        beat.saw("playing x", 1 * S);
        beat.saw("playing y", 20 * S); // another book: 30 s from here
        assertFalse(beat.due(49 * S, false));
        assertTrue(beat.due(50 * S, false));
        beat.saw("paused x", 51 * S); // back to what was said
        assertFalse(beat.due(5 * MIN, false));
    }

    @Test
    public void presenceIsNeverHeldBackByAChangeStillSettling() {
        Beat beat = new Beat();
        assertTrue(beat.due(0, true)); // present and nothing said yet: at once
        beat.published("playing x", -1, 0, EVERY);
        assertFalse(beat.due(19 * MIN, true));
        beat.saw("paused x", 20 * MIN - 10 * S); // settles 20 s after the heartbeat is due
        assertTrue(beat.due(20 * MIN, true));
        assertFalse(beat.due(20 * MIN, false)); // gone: only the settled change
        assertEquals(0, beat.next(20 * MIN, true));
        beat.published("paused x", -1, 20 * MIN, EVERY);
        assertEquals(20 * MIN, beat.next(20 * MIN, true));
        assertEquals(Long.MAX_VALUE, beat.next(20 * MIN, false));
    }

    @Test
    public void switchedOnAgainTheStatusGoesAtOnce() {
        Beat beat = new Beat();
        beat.published("left x", -1, 0, EVERY); // switched off: "left" went out
        beat.quiet("left x"); // on again in the background: as at a start
        assertFalse(beat.due(5 * S, false));
        beat.soon("left x", 5 * S); // what the engine does when the module is switched on again
        assertTrue(beat.due(5 * S, false)); // friends do not see "left" until the next heartbeat
        beat.published("left x", -1, 5 * S, EVERY);
        assertFalse(beat.due(6 * S, false));
    }

    @Test
    public void aMovedPercentIsSaidAMinuteAfterTheLastStatusAndTheSameOneNever() {
        Beat beat = new Beat();
        beat.published("playing x", 37, 0, EVERY);
        beat.at(37, 10 * S, MIN); // the same percent: nothing to say, present or not
        assertFalse(beat.due(5 * MIN, false));
        assertEquals(Long.MAX_VALUE, beat.next(5 * MIN, false));
        beat.at(38, 20 * S, MIN); // moved: a minute after the last status, in the background and under a saver too
        assertFalse(beat.due(59 * S, false));
        assertEquals(40 * S, beat.next(20 * S, false));
        assertTrue(beat.due(MIN, false));
        beat.published("playing x", 38, MIN, EVERY);
        assertFalse(beat.due(2 * MIN, false));
        beat.at(39, 10 * MIN, MIN); // long after the last status: at once
        assertTrue(beat.due(10 * MIN, false));
        beat.at(38, 10 * MIN + S, MIN); // back where the status said (a rewind): nothing again
        assertFalse(beat.due(11 * MIN, false));
    }

    @Test
    public void aMovedPercentNeverSaysAStateBeforeItHasSettled() {
        Beat beat = new Beat();
        beat.published("paused x", 37, 0, EVERY);
        beat.saw("playing y", 2 * MIN); // another book: its 30 s
        beat.at(5, 2 * MIN, MIN); // its percent is news as well, long after the last status
        assertFalse(beat.due(2 * MIN + 29 * S, false));
        assertTrue(beat.due(2 * MIN + 30 * S, false));
        beat.published("playing y", 5, 2 * MIN + 30 * S, EVERY);
        beat.at(6, 3 * MIN, MIN); // due at 3 min 30 s
        beat.saw("paused y", 3 * MIN + 20 * S); // a pause meanwhile: the moved percent does not say it early
        assertFalse(beat.due(3 * MIN + 40 * S, false));
        assertTrue(beat.due(3 * MIN + 50 * S, false));
    }

    @Test
    public void soonSaysItAgainAtOnce() {
        Beat beat = new Beat();
        beat.published("playing x", -1, 0, EVERY);
        beat.soon("playing x", 5 * S); // the user took over, or changed what is shown
        assertTrue(beat.due(5 * S, false));
    }
}
