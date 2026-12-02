package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** When the library is read again: the tables' signature first; listening moving on, held back while it plays. */
public class LibraryTest {

    private static final long MIN = 60_000;

    @Test
    public void nothingChangedNothingIsRead() {
        assertFalse(Library.due("15|3:9|2:7:100|0:0:0:0", "15|3:9|2:7:100|0:0:0:0", "p1", "p1", false, 99 * MIN, 0, 10 * MIN));
    }

    @Test
    public void aChangedTableOrShareIsReadAtOnce() {
        assertTrue(Library.due("15|4:10|2:7:100|0:0:0:0", "15|3:9|2:7:100|0:0:0:0", "p1", "p1", true, MIN, 0, 10 * MIN));
        assertTrue(Library.due("13|3:9|2:7:100|0:0:0:0", "15|3:9|2:7:100|0:0:0:0", "p1", "p1", true, MIN, 0, 10 * MIN));
    }

    @Test
    public void listeningIsReadEveryTenMinutesWhilePlayingAndAtOnceOtherwise() {
        String t = "15|3:9|2:7:100|0:0:0:0";
        assertFalse(Library.due(t, t, "p2", "p1", true, 9 * MIN, 0, 10 * MIN));
        assertTrue(Library.due(t, t, "p2", "p1", true, 10 * MIN, 0, 10 * MIN));
        assertTrue(Library.due(t, t, "p2", "p1", false, MIN, 0, 10 * MIN)); // paused: the last place counts now
    }

    @Test
    public void whatWasThereAtJoiningHasNoDateAndWhatCameLaterHasToday() {
        int today = 330;
        List<String> favorites = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            favorites.add(String.format("%012x", i));
        }
        Map<String, Integer> kept = new HashMap<>();
        Map<String, Integer> fresh = Library.firstSights(favorites, kept, false, today); // the first reading
        assertEquals(200, fresh.size());
        assertEquals(Collections.singleton(0), new HashSet<>(fresh.values())); // all "not known"
        kept.putAll(fresh);
        favorites.add("0000000000ff");
        assertEquals(Collections.singletonMap("0000000000ff", today),
                Library.firstSights(favorites, kept, true, today + 1 - 1)); // one added later: today

        Map<String, Integer> none = new HashMap<>();
        assertTrue(Library.firstSights(Collections.<String>emptyList(), none, false, today).isEmpty()); // empty
        assertEquals(Collections.singletonMap("0000000000aa", today + 3), // the baseline taken: later ones dated
                Library.firstSights(Collections.singletonList("0000000000aa"), none, true, today + 3));

        Map<String, Integer> upgraded = new HashMap<>(); // an install that kept first sights before the baseline
        upgraded.put("000000000001", 310);
        assertEquals(Collections.singletonMap("000000000002", today),
                Library.firstSights(Arrays.asList("000000000001", "000000000002"), upgraded, false, today));
    }
}
