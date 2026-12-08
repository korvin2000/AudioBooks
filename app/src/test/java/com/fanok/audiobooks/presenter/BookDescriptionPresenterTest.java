package com.fanok.audiobooks.presenter;

import static org.junit.Assert.assertEquals;

import com.fanok.audiobooks.BookRemovedException;
import com.fanok.audiobooks.BookUnavailableException;
import com.fanok.audiobooks.CookesExeption;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.VideoOnlyException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import org.jsoup.HttpStatusException;
import org.junit.Test;

public class BookDescriptionPresenterTest {

    @Test
    public void loadErrorsAreToldApart() {
        assertEquals(R.string.site_challenge,
                BookDescriptionPresenter.errorMessage(new CookesExeption("https://izib.uk/art1")));
        assertEquals(R.string.cookes_baza_knig_exeption,
                BookDescriptionPresenter.errorMessage(new CookesExeption("https://baza-knig.top/a/1.html")));
        // a site down for a while (trace 01: audioknigivse.ru's 503) is told apart from other HTTP errors
        for (int status : new int[]{502, 503, 504}) {
            assertEquals(R.string.error_site_unavailable,
                    BookDescriptionPresenter.errorMessage(new HttpStatusException("HTTP error", status, "https://izib.uk")));
        }
        // a book page that is no more (aknigi24 answers a deleted book with 404)
        assertEquals(R.string.error_book_gone,
                BookDescriptionPresenter.errorMessage(new HttpStatusException("HTTP error", 404, "https://izib.uk")));
        assertEquals(R.string.error_load_data,
                BookDescriptionPresenter.errorMessage(new HttpStatusException("HTTP error", 500, "https://izib.uk")));
        // no answer in time is told apart from an HTTP error (was error_load_data), also when jsoup wraps it
        assertEquals(R.string.error_site_no_answer,
                BookDescriptionPresenter.errorMessage(new SocketTimeoutException()));
        assertEquals(R.string.error_site_no_answer,
                BookDescriptionPresenter.errorMessage(new UncheckedIOException(new SocketException("reset"))));
        assertEquals(R.string.error_site_unreachable,
                BookDescriptionPresenter.errorMessage(new UnknownHostException("akniga.org")));
        assertEquals(R.string.error_site_unreachable,
                BookDescriptionPresenter.errorMessage(new java.net.ConnectException("refused")));
        assertEquals(R.string.error_load_data,
                BookDescriptionPresenter.errorMessage(new IOException("no book on page")));
        assertEquals(R.string.worong_data_sorce,
                BookDescriptionPresenter.errorMessage(new IllegalArgumentException("unsupported host: x")));
        assertEquals(R.string.error_site_changed, BookDescriptionPresenter.errorMessage(
                new IllegalStateException("no playable chapters in akniga book (0 skipped)")));
        assertEquals(R.string.error_site_changed,
                BookDescriptionPresenter.errorMessage(new IllegalStateException("malformed JSON")));
        assertEquals(R.string.book_taken_down,
                BookDescriptionPresenter.errorMessage(new BookRemovedException("https://poleknig.com/books/1")));
        assertEquals(R.string.book_fragment_only, BookDescriptionPresenter.errorMessage(
                new com.fanok.audiobooks.FragmentOnlyException("https://aubook.org/book/x")));
        // trace 02: a book the site tells only as a video; trace 03: one the site says it will not play now
        assertEquals(R.string.book_video_only, BookDescriptionPresenter.errorMessage(
                new VideoOnlyException("https://audioknigivse.ru/a/4007-b.html", "https://www.youtube.com/watch?v=x")));
        assertEquals(R.string.book_unavailable,
                BookDescriptionPresenter.errorMessage(new BookUnavailableException("https://akniga.org/b")));
        // F14(c): bookinfo's text book has no audio; nobody took it down
        assertEquals(R.string.book_no_audio, BookDescriptionPresenter.errorMessage(
                new com.fanok.audiobooks.NoAudioException("https://bookinfo.net/a/b/c")));
        assertEquals(R.string.error_load_data,
                BookDescriptionPresenter.errorMessage(new UncheckedIOException(new IOException("cut body"))));
        // nothing was asked: the device is offline
        assertEquals(R.string.error_no_network, BookDescriptionPresenter.errorMessage(null));
        assertEquals(R.string.error_display_data,
                BookDescriptionPresenter.errorMessage(new NullPointerException()));
    }
}
