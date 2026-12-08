package com.fanok.audiobooks.presenter;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.service.PlaybackSettings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/**
 * The book screen's speed as text, on the slider (touch) and by minus / plus (TV), the chapter data fed to
 * BookProgress, and whether the downloaded chapters listed stay when the site's list comes.
 */
public class BookPresenterSpeedTest {

    @Test
    public void speedTextUsesACommaAndDropsTrailingZeros() {
        assertEquals("1×", BookPresenter.speedText(1f));
        assertEquals("1,5×", BookPresenter.speedText(1.5f));
        assertEquals("1,25×", BookPresenter.speedText(1.25f));
        assertEquals("1,05×", BookPresenter.speedText(1.05f));
        assertEquals("0,25×", BookPresenter.speedText(0.25f));
        assertEquals("2,5×", BookPresenter.speedText(2.5f));
    }

    @Test
    public void speedTextShowsTheSpeedPlayed() {
        assertEquals("2,5×", BookPresenter.speedText(10f));
        assertEquals("0,25×", BookPresenter.speedText(0.1f));
    }

    @Test
    public void theSliderReachesBothEndsOfThePlayersRange() {
        assertEquals(PlaybackSettings.MIN_SPEED, BookPresenter.speedAt(0), 0f);
        int last = BookPresenter.speedStep(PlaybackSettings.MAX_SPEED);
        assertEquals(225, last);
        assertEquals(PlaybackSettings.MAX_SPEED, BookPresenter.speedAt(last), 0f);
    }

    @Test
    public void everySliderStepIsAHundredthAndOneIsOnTheWay() {
        assertEquals(1f, BookPresenter.speedAt(BookPresenter.speedStep(1f)), 0f);
        assertEquals(0.26f, BookPresenter.speedAt(1), 0f);
        assertEquals(1.5f, BookPresenter.speedAt(BookPresenter.speedStep(1.5f)), 0f);
        assertEquals(1.37f, BookPresenter.speedAt(BookPresenter.speedStep(1.37f)), 0f);
        // a speed kept by the older dialogs (tenths, twentieths) is still a position of the slider
        assertEquals(1.1f, BookPresenter.speedAt(BookPresenter.speedStep(1.1f)), 0f);
        assertEquals(1.05f, BookPresenter.speedAt(BookPresenter.speedStep(1.05f)), 0f);
    }

    @Test
    public void aTouchScreensMinusAndPlusMoveByAHundredth() {
        assertEquals(1.01f, BookPresenter.speedStepped(1f, 1, 100), 0f);
        assertEquals(0.99f, BookPresenter.speedStepped(1f, -1, 100), 0f);
        assertEquals(1.38f, BookPresenter.speedStepped(1.37f, 1, 100), 0f);
        assertEquals(1.36f, BookPresenter.speedStepped(1.37f, -1, 100), 0f);
        assertEquals("1,01×", BookPresenter.speedText(BookPresenter.speedStepped(1f, 1, 100)));
        assertEquals(PlaybackSettings.MIN_SPEED, BookPresenter.speedStepped(PlaybackSettings.MIN_SPEED, -1, 100), 0f);
        assertEquals(PlaybackSettings.MAX_SPEED, BookPresenter.speedStepped(PlaybackSettings.MAX_SPEED, 1, 100), 0f);
    }

    @Test
    public void minusAndPlusMoveByTheSlidersStep() {
        assertEquals(1.05f, BookPresenter.speedStepped(1f, 1), 0f);
        assertEquals(0.95f, BookPresenter.speedStepped(1f, -1), 0f);
        assertEquals(1.55f, BookPresenter.speedStepped(1.5f, 1), 0f);
        assertEquals(1.3f, BookPresenter.speedStepped(1.25f, 1), 0f);
        assertEquals(1.2f, BookPresenter.speedStepped(1.25f, -1), 0f);
        // a speed kept by the old dialog (tenths) is on the grid too
        assertEquals(1.15f, BookPresenter.speedStepped(1.1f, 1), 0f);
        assertEquals("1,05×", BookPresenter.speedText(BookPresenter.speedStepped(1f, 1)));
    }

    @Test
    public void aSpeedOffTheGridGoesToTheNextStep() {
        // as a media controller may set it
        assertEquals(1.25f, BookPresenter.speedStepped(1.23f, 1), 0f);
        assertEquals(1.2f, BookPresenter.speedStepped(1.23f, -1), 0f);
        assertEquals(1.25f, BookPresenter.speedStepped(1.249f, 1), 0f);
        assertEquals(1.2f, BookPresenter.speedStepped(1.249f, -1), 0f);
        assertEquals(1.3f, BookPresenter.speedStepped(1.251f, 1), 0f);
        assertEquals(1.25f, BookPresenter.speedStepped(1.251f, -1), 0f);
    }

    @Test
    public void bothEndsOfThePlayersRangeAreReachedAndKept() {
        assertEquals(PlaybackSettings.MIN_SPEED, BookPresenter.speedStepped(0.3f, -1), 0f);
        assertEquals(PlaybackSettings.MIN_SPEED, BookPresenter.speedStepped(PlaybackSettings.MIN_SPEED, -1), 0f);
        assertEquals(0.3f, BookPresenter.speedStepped(PlaybackSettings.MIN_SPEED, 1), 0f);
        assertEquals(PlaybackSettings.MAX_SPEED, BookPresenter.speedStepped(2.45f, 1), 0f);
        assertEquals(2.45f, BookPresenter.speedStepped(PlaybackSettings.MAX_SPEED, -1), 0f);
        assertEquals(PlaybackSettings.MAX_SPEED, BookPresenter.speedStepped(PlaybackSettings.MAX_SPEED, 1), 0f);
    }

    @Test
    public void pressesDoNotDrift() {
        float value = 1f;
        for (int i = 0; i < 20; i++) {
            value = BookPresenter.speedStepped(value, 1);
        }
        assertEquals(2f, value, 0f);
        value = PlaybackSettings.MAX_SPEED;
        for (int i = 0; i < 45; i++) {
            value = BookPresenter.speedStepped(value, -1);
        }
        assertEquals(PlaybackSettings.MIN_SPEED, value, 0f);
    }

    @Test
    public void aSubsetChapterIsCountedInTheFullList() {
        int[] held = {2, 5, 6};
        assertEquals(5, BookPresenter.ordinal(held, 1));
        assertEquals(1, BookPresenter.ordinal(null, 1));
    }

    @Test
    public void chapterSecondsKeepTheirOrderAndUnknownLengths() {
        AudioPOJO first = new AudioPOJO();
        first.setTime(600);
        AudioPOJO unknown = new AudioPOJO();
        assertArrayEquals(new int[]{600, 0}, BookPresenter.secondsOf(Arrays.asList(first, unknown)));
    }

    @Test
    public void aWholeDownloadedBookTakesTheSiteListOnlyWithChaptersAddedAtItsEnd() {
        List<AudioPOJO> held = chapters("1", "2");
        int[] all = {0, 1};
        assertTrue(BookPresenter.keepsHeld(held, all, chapters("1", "2"), true, true));
        assertTrue(BookPresenter.keepsHeld(held, all, chapters("1", "2 (new name)"), true, false));
        assertTrue(BookPresenter.keepsHeld(held, all, chapters("1"), true, false));
        assertFalse(BookPresenter.keepsHeld(held, all, chapters("1", "2", "3"), true, true));
    }

    @Test
    public void aPartlyDownloadedBookTakesTheSiteListUnlessItListsJustTheHeldChapters() {
        List<AudioPOJO> held = chapters("2", "4"); // two of five downloaded
        int[] at = {1, 3};
        assertFalse(BookPresenter.keepsHeld(held, at, chapters("1", "2", "3", "4", "5"), false, true));
        assertTrue(BookPresenter.keepsHeld(held, at, chapters("2", "4"), false, false));
        // the site changed the book: its list, unless the player has the held chapters, which it could not go on in
        assertFalse(BookPresenter.keepsHeld(held, at, chapters("1", "2"), false, false));
        assertTrue(BookPresenter.keepsHeld(held, at, chapters("1", "2"), false, true));
        assertTrue(BookPresenter.keepsHeld(held, at, chapters("1", "3", "2", "4", "5"), false, true));
    }

    private static List<AudioPOJO> chapters(String... names) {
        List<AudioPOJO> list = new ArrayList<>();
        for (String name : names) {
            AudioPOJO chapter = new AudioPOJO();
            chapter.setName(name);
            list.add(chapter);
        }
        return list;
    }
}
