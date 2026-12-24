package com.fanok.audiobooks.search;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.fanok.audiobooks.BookRemovedException;
import com.fanok.audiobooks.BookUnavailableException;
import com.fanok.audiobooks.CookesExeption;
import com.fanok.audiobooks.FragmentOnlyException;
import com.fanok.audiobooks.NoAudioException;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.Url;
import com.fanok.audiobooks.VideoOnlyException;
import com.fanok.audiobooks.model.AudioModel;
import com.fanok.audiobooks.model.BookPages;
import com.fanok.audiobooks.net.RateLimitedException;
import com.fanok.audiobooks.net.SiteHttp;
import com.fanok.audiobooks.search.SearchGrouper.Narration;
import com.fanok.audiobooks.search.SearchGrouper.Offer;

import io.reactivex.Flowable;
import io.reactivex.Scheduler;
import io.reactivex.schedulers.Schedulers;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jsoup.HttpStatusException;

/**
 * Whether a found book can be listened to on its site: its chapters are read as the book's screen reads them, without
 * playing. Only what the site itself says of the book makes it {@link State#UNAVAILABLE}; a site that did not answer,
 * refused the app or showed something unreadable leaves it {@link State#UNKNOWN}. What was learnt, here or by opening
 * the book, is kept for {@link #KEPT_MS} in memory.
 */
public final class BookAvailability {

    /** Sites asked at once; the cards of one site one after another. */
    static final int PARALLEL = 6;
    /** A card is given up after this (a load is several requests), or after a slow site's own request budget. */
    static final long TIMEOUT_SECONDS = 30;
    /** The pause between two cards of one site. */
    static final long SITE_PAUSE_MS = 250;
    static final long KEPT_MS = TimeUnit.HOURS.toMillis(1);
    private static final int MAX_KEPT = 500;

    /** In the order in which a site's cards tell of the site: one that plays outweighs the others. */
    public enum State { AVAILABLE, CHECKING, UNKNOWN, UNAVAILABLE }

    /** What is known of one card. */
    public static final class Result {
        static final Result CHECKING = new Result(State.CHECKING, 0, 0, false);

        public final State state;
        /** The chapters of an available book; 0 otherwise. */
        public final int chapters;
        /** Why the book is not available, or not known to be; 0 otherwise. */
        @StringRes
        public final int why;
        /** The failure is the whole site's: its other cards would get the same. */
        final boolean siteWide;

        private Result(State state, int chapters, int why, boolean siteWide) {
            this.state = state;
            this.chapters = chapters;
            this.why = why;
            this.siteWide = siteWide;
        }
    }

    /** The outcome for the card at {@link #url}. */
    public static final class Checked {
        final String url;
        final Result result;

        Checked(String url, Result result) {
            this.url = url;
            this.result = result;
        }
    }

    /** Reads a book's chapters and tells how many: {@link AudioModel#loadOnce} in production, a fake in tests. */
    interface Loader {
        int chapters(String url) throws Exception;
    }

    private static final class Kept {
        final Result result;
        final long at;

        Kept(Result result, long at) {
            this.result = result;
            this.at = at;
        }
    }

    /** By canonical URL, the longest unused first. */
    private static final Map<String, Kept> KNOWN = new LinkedHashMap<String, Kept>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Kept> eldest) {
            return size() > MAX_KEPT;
        }
    };

    private BookAvailability() {
    }

    /** What is known of the book at {@code url} without asking its site; null when nothing. */
    @Nullable
    static Result known(@NonNull String url, long now) {
        synchronized (KNOWN) {
            Kept kept = KNOWN.get(Url.canonical(url));
            return kept == null || now < kept.at || now - kept.at >= KEPT_MS ? null : kept.result;
        }
    }

    /** Keeps what opening or checking the book at {@code url} showed; a site that did not tell ends what was known. */
    public static void learn(@NonNull String url, @NonNull Result result) {
        learn(url, result, System.currentTimeMillis());
    }

    static void learn(@NonNull String url, @NonNull Result result, long now) {
        synchronized (KNOWN) {
            if (result.state == State.UNKNOWN) {
                KNOWN.remove(Url.canonical(url));
            } else {
                KNOWN.put(Url.canonical(url), new Kept(result, now));
            }
        }
    }

    /** The outcome of a load that gave {@code chapters}. */
    @NonNull
    public static Result loaded(int chapters) {
        return new Result(State.AVAILABLE, chapters, 0, false);
    }

    /** The outcome of a load that failed with {@code error}. */
    @NonNull
    public static Result failed(@Nullable Throwable error) {
        Throwable e = error instanceof UncheckedIOException ? error.getCause() : error; // jsoup's body-read failures
        int status = e instanceof HttpStatusException ? ((HttpStatusException) e).getStatusCode() : 0;
        if (e instanceof BookRemovedException) {
            return new Result(State.UNAVAILABLE, 0, e instanceof FragmentOnlyException ? R.string.availability_fragment
                    : e instanceof VideoOnlyException ? R.string.availability_video
                    : e instanceof NoAudioException ? R.string.availability_no_audio
                    : R.string.availability_removed, false);
        }
        if (e instanceof BookUnavailableException) {
            return new Result(State.UNAVAILABLE, 0, R.string.availability_not_now, false);
        }
        if (status == 404 || status == 410) {
            return new Result(State.UNAVAILABLE, 0, R.string.availability_gone, false);
        }
        if (status == RateLimitedException.STATUS) {
            return new Result(State.UNKNOWN, 0, R.string.availability_limited, true);
        }
        if (e instanceof CookesExeption) {
            return new Result(State.UNKNOWN, 0, R.string.availability_challenge, true);
        }
        if (e instanceof TimeoutException || SiteHttp.isUnavailable(status) || e instanceof IOException && status == 0) {
            return new Result(State.UNKNOWN, 0, R.string.availability_silent, true);
        }
        return new Result(State.UNKNOWN, 0, R.string.availability_unknown, false);
    }

    /** Asks the sites of {@code offers}; each outcome is learnt and comes as it is ready, off the main thread. */
    @NonNull
    public static Flowable<Checked> check(@NonNull Collection<Offer> offers) {
        return check(offers, url -> SiteHttp.optional(() -> AudioModel.loadOnce(url)).size(), Schedulers.io(),
                Schedulers.computation()).doOnNext(c -> learn(c.url, c.result));
    }

    @NonNull
    static Flowable<Checked> check(@NonNull Collection<Offer> offers, @NonNull Loader loader, @NonNull Scheduler io,
            @NonNull Scheduler clock) {
        Map<Object, List<Offer>> sites = new LinkedHashMap<>();
        for (Offer o : offers) {
            sites.computeIfAbsent(o.site(), site -> new ArrayList<>()).add(o);
        }
        return Flowable.fromIterable(sites.values()).flatMap(cards -> site(cards, loader, io, clock), PARALLEL);
    }

    /** The cards of one site in turn; once the site itself fails, the rest get its outcome without being asked. */
    private static Flowable<Checked> site(List<Offer> cards, Loader loader, Scheduler io, Scheduler clock) {
        Result[] silent = new Result[1];
        return Flowable.fromIterable(cards).concatMap(o -> {
            if (silent[0] != null) {
                return Flowable.just(new Checked(o.url(), silent[0]));
            }
            Flowable<Checked> one = one(o, loader, io, clock).doOnNext(c -> silent[0] = c.result.siteWide ? c.result : null);
            return o == cards.get(0) ? one : one.delaySubscription(SITE_PAUSE_MS, TimeUnit.MILLISECONDS, clock);
        });
    }

    private static Flowable<Checked> one(Offer o, Loader loader, Scheduler io, Scheduler clock) {
        return Flowable.fromCallable(() -> {
            try {
                return loaded(loader.chapters(o.url()));
            } catch (Exception e) { // a value, not an error: after a timeout or a closed list nobody takes it
                return failed(e);
            }
        }).subscribeOn(io)
                .timeout(Math.max(TIMEOUT_SECONDS, o.source == null ? 0 : o.source.requestSeconds()),
                        TimeUnit.SECONDS, clock)
                .onErrorReturn(BookAvailability::failed)
                .map(result -> new Checked(o.url(), result));
    }

    /**
     * An open list of a work's recordings: what is known of each card, and the order of the rows. Those not available go
     * below the others — a recording's cards once all of them are answered, the recordings once every card is — so the
     * rows move at most once per recording, not one by one under the finger. A new check keeps the order until then.
     */
    public static final class Board {

        public final List<Offer> offers = new ArrayList<>();
        private final List<Narration> narrations;
        private final Map<String, Result> results = new HashMap<>();
        /** The cards and the recordings that stand below the others. */
        private final Set<Object> below = new HashSet<>();

        public Board(@NonNull List<Narration> narrations) {
            this.narrations = narrations;
            for (Narration n : narrations) {
                offers.addAll(n.offers);
            }
        }

        /**
         * Starts a check: the cards to ask, which are now being checked; {@code again}: also those known already, and
         * from their sites, not from a page read a moment ago ({@link BookPages}).
         */
        @NonNull
        public List<Offer> start(boolean again) {
            return start(again, System.currentTimeMillis());
        }

        @NonNull
        List<Offer> start(boolean again, long now) {
            List<Offer> asked = new ArrayList<>();
            for (Offer o : offers) {
                Result known = again ? null : known(o.url(), now);
                results.put(o.url(), known == null ? Result.CHECKING : known);
                if (again) {
                    BookPages.forget(Url.canonical(o.url()));
                }
                if (known == null) {
                    asked.add(o);
                }
            }
            settle();
            return asked;
        }

        public void put(@NonNull Checked checked) {
            results.put(checked.url, checked.result);
            settle();
        }

        /** Null before the first check. */
        @Nullable
        public Result of(@NonNull Offer o) {
            return results.get(o.url());
        }

        private void settle() {
            boolean all = true;
            for (Narration n : narrations) {
                boolean answered = true;
                for (Offer o : n.offers) {
                    answered &= of(o).state != State.CHECKING;
                }
                all &= answered;
                for (Offer o : answered ? n.offers : Collections.<Offer>emptyList()) {
                    place(o, of(o).state == State.UNAVAILABLE);
                }
            }
            for (Narration n : all ? narrations : Collections.<Narration>emptyList()) {
                place(n, below.containsAll(n.offers));
            }
        }

        private void place(Object row, boolean low) {
            if (low) {
                below.add(row);
            } else {
                below.remove(row);
            }
        }

        /** The recordings in the order they stand. */
        @NonNull
        public List<Narration> narrations() {
            return ordered(narrations);
        }

        /** The cards of {@code n} in the order they stand. */
        @NonNull
        public List<Offer> offers(@NonNull Narration n) {
            return ordered(n.offers);
        }

        private <T> List<T> ordered(List<T> rows) {
            List<T> out = new ArrayList<>(rows);
            Collections.sort(out, (a, b) -> Boolean.compare(below.contains(a), below.contains(b))); // stable
            return out;
        }

        /** How many sites are in each state, each mirror a site of its own ({@link SearchGrouper#sites}). */
        @NonNull
        public Map<State, Integer> sites() {
            Map<Object, State> best = new HashMap<>();
            for (Offer o : offers) {
                best.merge(o.site(), of(o).state, (a, b) -> a.compareTo(b) <= 0 ? a : b);
            }
            Map<State, Integer> count = new EnumMap<>(State.class);
            for (State s : State.values()) {
                count.put(s, Collections.frequency(best.values(), s));
            }
            return count;
        }
    }
}
