package com.fanok.audiobooks.model;

import android.content.Context;
import androidx.annotation.NonNull;
import com.fanok.audiobooks.BookRemovedException;
import com.fanok.audiobooks.BookUnavailableException;
import com.fanok.audiobooks.Url;
import com.fanok.audiobooks.interface_pacatge.book_content.AudioModelInterfece;
import com.fanok.audiobooks.net.SiteHttp;
import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.source.SourceParser;
import com.google.gson.JsonParseException;
import io.reactivex.Observable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.ArrayList;
import org.jetbrains.annotations.NotNull;
import org.jsoup.HttpStatusException;
import org.jsoup.nodes.Document;

/**
 * Chapter lists for all sources. Fetching ({@link SiteHttp}) is kept apart from parsing: every
 * {@code parseXxx} takes already-fetched content, calls no Android API and runs in JVM tests.
 * Failures are errors, never fake chapters: an unknown host, a page without the player or a page
 * that yields no playable chapter make {@link #getAudio} emit {@code onError}, so the caller can
 * fall back to offline chapters. One malformed chapter is skipped and counted, not fatal. A load the network broke,
 * or whose page proved unusable, is repeated once ({@link #loadRetrying}).
 */
public class AudioModel implements AudioModelInterfece {

    /** Fetches a provider page: the site's {@code fetch} in production, fixtures in tests. */
    interface PageSource {
        Document get(String url) throws IOException;
    }

    /** The pause before the one repeat of a load the network broke; tests set 0 (as ProxyFinder.retryDelayMs). */
    static long retryPauseMs = 1_500;

    Context mContext;

    public AudioModel(@NotNull final Context context) {
        mContext = context;
    }

    @Override
    public Observable<ArrayList<AudioPOJO>> getAudio(@NonNull String url) {
        SourceParser parser = Provider.parserOf(url);
        // the page the description of this opening fetched too (BookPages); an unknown host fails before fetching
        return audio(url, parser != null ? page -> BookPages.get(page, parser::fetch) : SiteHttp::get);
    }

    /**
     * The chapters at {@code url} from one try, on the caller's thread: never repeated ({@link #loadRetrying}), and a
     * shared fetch that failed is not followed by one of its own ({@link BookPages#get(String, BookPages.Fetch,
     * boolean)}), so one call is one request (audioboo's resend after it refused the stored clearance aside). For a
     * caller that paces the site's pages itself.
     */
    public static ArrayList<AudioPOJO> loadOnce(@NonNull String url) throws IOException {
        SourceParser parser = Provider.parserOf(url);
        return load(url, parser != null ? page -> BookPages.get(page, parser::fetch, false) : SiteHttp::get);
    }

    static Observable<ArrayList<AudioPOJO>> audio(String url, PageSource pages) {
        return Observable.create(emitter -> {
            ArrayList<AudioPOJO> chapters;
            try {
                chapters = loadRetrying(url, pages);
            } catch (Exception e) { // InterruptedException on dispose included: tryOnError is safe then
                emitter.tryOnError(e);
                return;
            }
            if (!emitter.isDisposed()) {
                emitter.onNext(chapters);
                emitter.onComplete();
            }
        });
    }

    /**
     * {@link #load}, once more: after {@link #retryPauseMs} when the network broke it (no answer in time, a reset, a cut
     * body) or the site could not answer for now (a 503, {@link SiteHttp#isUnavailable}); at once, from a fresh page
     * ({@link BookPages#forget}), when what came was not usable — a copy of the page with the key of a session the site
     * no longer holds, a player token the site refused (akniga), an answer that is no JSON. Any other HTTP status, a rate
     * limit, a challenge, a book taken down or one the site says it will not play now ({@link #declared}) is the site's
     * answer: a repeat gets the same.
     */
    static ArrayList<AudioPOJO> loadRetrying(String url, PageSource pages) throws IOException, InterruptedException {
        try {
            return load(url, pages);
        } catch (IllegalStateException | JsonParseException e) {
            if (declared(e)) {
                throw e;
            }
            BookPages.forget(Url.canonical(url));
        } catch (IOException | UncheckedIOException e) {
            if (!isTransient(e)) {
                throw e;
            }
            Thread.sleep(retryPauseMs);
        }
        return load(url, pages);
    }

    /**
     * Pure: the network failed, or the site could not answer for now ({@link SiteHttp#isUnavailable}); not the site's
     * answer (any other HTTP status, a rate limit, an unknown host never is).
     */
    static boolean isTransient(Throwable e) {
        Throwable t = e instanceof UncheckedIOException ? e.getCause() : e; // jsoup wraps body-read failures
        return t instanceof SocketTimeoutException || t instanceof SocketException || t instanceof ProtocolException
                || t instanceof HttpStatusException && SiteHttp.isUnavailable(((HttpStatusException) t).getStatusCode());
    }

    /**
     * Pure: {@code e} is what the site itself says of the book — taken down ({@link BookRemovedException}, a video in
     * its place included) or not played now ({@link BookUnavailableException}) — not a page the parser could not read.
     */
    static boolean declared(Throwable e) {
        return e instanceof BookRemovedException || e instanceof BookUnavailableException;
    }

    /** A provider's parser: {@code base} is the page's final URL, which relative media URLs resolve against. */
    private interface PageParser {
        ArrayList<AudioPOJO> parse(Document doc, String base) throws IOException;
    }

    /** Selects the parser by host (moved hosts are rewritten first); never returns an empty list. */
    static ArrayList<AudioPOJO> load(String rawUrl, PageSource pages) throws IOException {
        String url = Url.canonical(rawUrl);
        PageParser parser = parser(url);
        if (parser == null) {
            throw new IllegalArgumentException("unsupported host: " + Url.hostOf(rawUrl));
        }
        Document doc = pages.get(url);
        try {
            return parser.parse(doc, location(doc, url));
        } catch (IllegalStateException e) {
            if (!declared(e) && BookRemovedException.isNotice(doc.text())) {
                throw new BookRemovedException(url);
            }
            throw e;
        }
    }

    private static PageParser parser(String url) {
        SourceParser parser = Provider.parserOf(url);
        if (parser != null) {
            // with the requested URL: what it selects (a voice) holds even when a redirect drops its query
            return (doc, base) -> parser.tracks(doc, base, url);
        }
        return null;
    }

    /** Where {@code doc} was served from after redirects ({@code fallback} when unknown). */
    private static String location(Document doc, String fallback) {
        String location = doc.location();
        return location == null || location.isEmpty() ? fallback : location;
    }

}
