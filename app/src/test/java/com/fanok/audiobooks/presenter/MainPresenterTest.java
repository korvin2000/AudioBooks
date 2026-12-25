package com.fanok.audiobooks.presenter;

import static org.junit.Assert.assertEquals;

import com.fanok.audiobooks.Consts;
import org.junit.Test;

public class MainPresenterTest {

    /** The values of settings_start_screen_values in the order of settings_start_screen_titles. */
    @Test
    public void theStartScreenIsTheOneItsTitleNames() {
        int[] titled = {Consts.FRAGMENT_AUDIOBOOK, Consts.FRAGMENT_GENRE, Consts.FRAGMENT_AUTOR,
                Consts.FRAGMENT_ARTIST, Consts.FRAGMENT_FAVORITE, Consts.FRAGMENT_HISTORY, Consts.LAST_BOOK,
                Consts.FRAGMENT_SAVED};
        for (int value = 0; value < titled.length; value++) {
            assertEquals("value " + value, titled[value], MainPresenter.startScreen(String.valueOf(value)));
        }
    }
}
