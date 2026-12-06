package com.fanok.audiobooks.model;

import androidx.annotation.NonNull;

import com.fanok.audiobooks.CookesExeption;

import org.jsoup.HttpStatusException;
import org.jsoup.nodes.Document;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * The book page shared by one opening of a book: the description (with its other books) and the chapter list are
 * loaded side by side and need the same page, which is fetched once. A fetch in flight is joined; a page that arrived is
 * reused for {@link #TTL_MS}; a failed fetch is never kept, and a joiner tries itself only when it broke, not when the
 * site answered it. Every caller gets its own copy, as parsers may change it. A chapter refresh after a refused media
 * address {@link #forget}s the page first, so it always reads a fresh one.
 */
public final class BookPages {

    /** Long enough for the screens of one opening, short enough for any signed media address in the page. */
    static final long TTL_MS = 60_000;
    private static final int MAX_PAGES = 4;

    /** Fetches a page: the site's own {@code fetch}. */
    public interface Fetch {
        Document get(String url) throws IOException;
    }

    private static final class Page {
        final FutureTask<Document> task;
        final long at;

        Page(FutureTask<Document> task, long at) {
            this.task = task;
            this.at = at;
        }
    }

    private static final Map<String, Page> PAGES = new LinkedHashMap<String, Page>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Page> eldest) {
            return size() > MAX_PAGES;
        }
    };

    private BookPages() {
    }

    /** A copy of the page at {@code url}: joined, reused or fetched with {@code fetch}. */
    @NonNull
    public static Document get(@NonNull String url, @NonNull Fetch fetch) throws IOException {
        return get(url, fetch, true);
    }

    /** As {@link #get(String, Fetch)}; {@code again} false: a joined fetch that failed fails this call too. */
    @NonNull
    public static Document get(@NonNull String url, @NonNull Fetch fetch, boolean again) throws IOException {
        return get(url, fetch, System.currentTimeMillis(), again);
    }

    @NonNull
    static Document get(@NonNull String url, @NonNull Fetch fetch, long now) throws IOException {
        return get(url, fetch, now, true);
    }

    @NonNull
    private static Document get(String url, Fetch fetch, long now, boolean again) throws IOException {
        FutureTask<Document> task;
        boolean mine = false;
        synchronized (PAGES) {
            Page entry = PAGES.get(url);
            if (entry == null || now - entry.at >= TTL_MS || now < entry.at) {
                task = new FutureTask<>(() -> fetch.get(url));
                PAGES.put(url, new Page(task, now));
                mine = true;
            } else {
                task = entry.task;
            }
        }
        if (mine) {
            task.run();
        }
        try {
            return task.get().clone();
        } catch (ExecutionException e) {
            drop(url, task);
            Throwable cause = e.getCause();
            if (!mine && again && !answered(cause)) {
                return fetch.get(url); // another caller's fetch broke (or was cancelled): this one tries itself
            }
            if (cause instanceof IOException) {
                throw (IOException) cause;
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new IOException(cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted waiting for " + url);
        }
    }

    /**
     * {@code page} as the page at {@code url} for the next {@link #TTL_MS}: the copy the browser check got when the site
     * still refused the app's own request (ActivityCookies), so the book screen it reopens reads that.
     */
    public static void offer(@NonNull String url, @NonNull Document page) {
        FutureTask<Document> task = new FutureTask<>(() -> page);
        task.run();
        synchronized (PAGES) {
            PAGES.put(url, new Page(task, System.currentTimeMillis()));
        }
    }

    /** The next {@link #get} of {@code url} fetches it again. */
    public static void forget(@NonNull String url) {
        synchronized (PAGES) {
            PAGES.remove(url);
        }
    }

    /**
     * The site answered the shared fetch (an HTTP status, a rate limit, a challenge): a joiner asking again at once gets
     * the same and only adds to a burst an overloaded host refuses (nginx's own limit answers 503); its caller decides
     * whether to ask later ({@code AudioModel.loadRetrying}).
     */
    private static boolean answered(Throwable cause) {
        return cause instanceof HttpStatusException || cause instanceof CookesExeption;
    }

    private static void drop(String url, FutureTask<Document> task) {
        synchronized (PAGES) {
            Page entry = PAGES.get(url);
            if (entry != null && entry.task == task) {
                PAGES.remove(url);
            }
        }
    }
}
