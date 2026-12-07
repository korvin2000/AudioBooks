package com.fanok.audiobooks.source;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.FragmentOnlyException;
import com.fanok.audiobooks.search.Provider;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;

/**
 * A book the site only sells through LitRes plays a one-item {@code litres.ru/audiotrial} playlist: it is reported as
 * a fragment ({@link FragmentOnlyException}), as on golosom, not played as the book (pages saved with «Ночной Дозор»).
 */
public class LitresTrialTest {

    private static Document fixture(String name, String baseUri) throws IOException {
        try (InputStream in = LitresTrialTest.class.getResourceAsStream("/fixtures/" + name)) {
            assertNotNull("missing fixture " + name, in);
            return Jsoup.parse(in, "UTF-8", baseUri);
        }
    }

    @Test
    public void knigobludTrialIsARemovedBook() throws IOException {
        String url = "https://www.knigoblud.club/nochnoy-dozor";
        Document page = fixture("knigoblud/series.html", url);
        assertThrows(FragmentOnlyException.class, () -> Knigoblud.parseTracks(page, url));
    }

    @Test
    public void otrubTrialIsARemovedBook() throws IOException {
        String url = "https://otrub.in/nochnojj-dozor-2.html";
        Document page = fixture("otrub/series-book.html", url);
        assertThrows(FragmentOnlyException.class, () -> Otrub.parseTracks(page, url));
    }

    @Test
    public void izibukTrialIsARemovedBook() throws IOException {
        String url = "https://izib.uk/art1439";
        Document page = fixture("izibuk/series.html", url);
        FragmentOnlyException e = assertThrows(FragmentOnlyException.class, () -> Izibuk.parseTracks(page, url));
        assertTrue("its trial can be listened to", e.fragment.get(0).getUrl().contains("litres.ru/"));
        String several = "https://izib.uk/art20481";
        Document readers = fixture("izibuk/book-several-readers.html", several);
        assertThrows(FragmentOnlyException.class, () -> Izibuk.parseTracks(readers, several));
    }

    @Test
    public void knigavuheTrialIsAFragment() throws IOException {
        String url = "https://knigavuhe.org/book/nochnojj-dozor-1/";
        Document page = fixture("knigavuhe/series.html", url);
        FragmentOnlyException e = assertThrows(FragmentOnlyException.class, () -> Knigavuhe.parseTracks(page, url));
        assertTrue("its trial can be listened to", e.fragment.get(0).getUrl().contains("litres.ru/audiotrial"));
    }

    @Test
    public void aknigaShopInThePlayerIsAFragmentWithoutAskingThePlayer() throws IOException {
        String url = "https://akniga.org/sergey-lukyanenko-nochnoy-dozor-2011";
        Document page = fixture("akniga/series.html", url);
        // thrown before the token and book requests: no network here
        assertThrows(FragmentOnlyException.class, () -> Provider.AKNIGA.parser.tracks(page, url));
    }
}
