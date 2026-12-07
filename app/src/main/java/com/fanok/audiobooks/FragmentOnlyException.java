package com.fanok.audiobooks;

import androidx.annotation.Nullable;
import com.fanok.audiobooks.pojo.AudioPOJO;
import java.util.ArrayList;

/**
 * The source sells the book (LitRes and the like) and plays only its trial fragment: its page is there, the whole book
 * is not, and asking again gets the same page. Handled as a {@link BookRemovedException} (not repeated, downloaded
 * chapters still play), told apart by its message; the trial itself, when the page gives it, can be listened to.
 */
public class FragmentOnlyException extends BookRemovedException {

    /** The trial as chapters («Слушать фрагмент»); null when the page does not give it. */
    @Nullable
    public final transient ArrayList<AudioPOJO> fragment;

    public FragmentOnlyException(String url) {
        this(url, null);
    }

    public FragmentOnlyException(String url, @Nullable ArrayList<AudioPOJO> fragment) {
        super(url + " (only a fragment)");
        this.fragment = fragment;
    }
}
