package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** When the library is read again: the tables' signature first; listening moving on, held back while it plays. */
public class LibraryTest {

    private static final long MIN = 60_000;

    @Test
    public void nothingChangedNothingIsRead() {
        assertFalse(Library.due("15|3:9|2:7:100|0:0:0:0", "15|3:9|2:7:100|0:0:0:0", "p1", "p1", false, 99 * MIN, 0));
    }

    @Test
    public void aChangedTableOrShareIsReadAtOnce() {
        assertTrue(Library.due("15|4:10|2:7:100|0:0:0:0", "15|3:9|2:7:100|0:0:0:0", "p1", "p1", true, MIN, 0));
        assertTrue(Library.due("13|3:9|2:7:100|0:0:0:0", "15|3:9|2:7:100|0:0:0:0", "p1", "p1", true, MIN, 0));
    }

    @Test
    public void listeningIsReadEveryTenMinutesWhilePlayingAndAtOnceOtherwise() {
        String t = "15|3:9|2:7:100|0:0:0:0";
        assertFalse(Library.due(t, t, "p2", "p1", true, 9 * MIN, 0));
        assertTrue(Library.due(t, t, "p2", "p1", true, 10 * MIN, 0));
        assertTrue(Library.due(t, t, "p2", "p1", false, MIN, 0)); // paused: the last place counts now
    }
}
