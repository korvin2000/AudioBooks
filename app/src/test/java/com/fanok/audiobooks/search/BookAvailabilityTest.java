package com.fanok.audiobooks.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.BookRemovedException;
import com.fanok.audiobooks.BookUnavailableException;
import com.fanok.audiobooks.CookesExeption;
import com.fanok.audiobooks.FragmentOnlyException;
import com.fanok.audiobooks.NoAudioException;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.VideoOnlyException;
import com.fanok.audiobooks.model.BookPages;
import com.fanok.audiobooks.net.RateLimitedException;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.search.BookAvailability.Board;
import com.fanok.audiobooks.search.BookAvailability.Checked;
import com.fanok.audiobooks.search.BookAvailability.Loader;
import com.fanok.audiobooks.search.BookAvailability.Result;
import com.fanok.audiobooks.search.BookAvailability.State;
import com.fanok.audiobooks.search.SearchGrouper.Narration;
import com.fanok.audiobooks.search.SearchGrouper.Offer;
import io.reactivex.schedulers.Schedulers;
import io.reactivex.schedulers.TestScheduler;
import io.reactivex.subscribers.TestSubscriber;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jsoup.HttpStatusException;
import org.jsoup.nodes.Document;
import org.junit.Test;

public class BookAvailabilityTest {

    private static final Result GONE = BookAvailability.failed(new BookRemovedException("u"));
    private static final Result SILENT = BookAvailability.failed(new SocketTimeoutException());
    private static int next;

    /** Of a URL no other test knows: what is learnt outlives a test. */
    private static Offer offer(Provider source) {
        BookPOJO b = new BookPOJO();
        b.setName("Книга");
        b.setUrl(source.server + "/availability-" + next++);
        return new Offer(b, source, source.ordinal(), 0);
    }

    private static Narration narration(Offer... offers) {
        return new Narration(new TreeSet<>(), "", Arrays.asList(offers));
    }

    private static Map<String, Result> check(List<Offer> offers, Loader loader) {
        Map<String, Result> by = new HashMap<>();
        for (Checked c : BookAvailability.check(offers, loader, Schedulers.io(), Schedulers.computation()).toList()
                .blockingGet()) {
            by.put(c.url, c.result);
        }
        return by;
    }

    private static void assertFailed(State state, int why, Throwable error) {
        Result r = BookAvailability.failed(error);
        assertEquals(String.valueOf(error), state, r.state);
        assertEquals(String.valueOf(error), why, r.why);
    }

    @Test
    public void onlyWhatTheSiteSaysOfTheBookMakesItUnavailableAndTheReasonIsTold() {
        assertFailed(State.UNAVAILABLE, R.string.availability_removed, new BookRemovedException("u"));
        assertFailed(State.UNAVAILABLE, R.string.availability_fragment, new FragmentOnlyException("u"));
        assertFailed(State.UNAVAILABLE, R.string.availability_video, new VideoOnlyException("u", "v"));
        assertFailed(State.UNAVAILABLE, R.string.availability_no_audio, new NoAudioException("u"));
        assertFailed(State.UNAVAILABLE, R.string.availability_not_now, new BookUnavailableException("u"));
        assertFailed(State.UNAVAILABLE, R.string.availability_gone, new HttpStatusException("", 404, "u"));
        assertFailed(State.UNKNOWN, R.string.availability_limited, new RateLimitedException("u", 60));
        assertFailed(State.UNKNOWN, R.string.availability_challenge, new CookesExeption("u"));
        assertFailed(State.UNKNOWN, R.string.availability_silent, new HttpStatusException("", 503, "u"));
        assertFailed(State.UNKNOWN, R.string.availability_silent, new UncheckedIOException(new IOException("reset")));
        assertFailed(State.UNKNOWN, R.string.availability_unknown, new HttpStatusException("", 403, "u"));
        assertFailed(State.UNKNOWN, R.string.availability_unknown, new IllegalStateException("no player"));
        assertFailed(State.UNKNOWN, R.string.availability_unknown, null);
    }

    @Test
    public void eachCardGetsItsOwnOutcome() {
        List<Offer> offers = Arrays.asList(offer(Provider.AKNIGA), offer(Provider.KNIGAVUHE), offer(Provider.IZIBUK));
        Map<String, Result> got = check(offers, url -> {
            if (url.equals(offers.get(1).url())) {
                throw new BookRemovedException(url);
            }
            if (url.equals(offers.get(2).url())) {
                throw new IOException("reset");
            }
            return 17;
        });
        assertEquals(State.AVAILABLE, got.get(offers.get(0).url()).state);
        assertEquals(17, got.get(offers.get(0).url()).chapters);
        assertEquals(State.UNAVAILABLE, got.get(offers.get(1).url()).state);
        assertEquals(State.UNKNOWN, got.get(offers.get(2).url()).state);
    }

    @Test
    public void neverMoreSitesAtOnceThanTheLimitAndOneCardOfASite() {
        List<Offer> offers = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            offers.add(offer(Provider.values()[i]));
        }
        Offer second = offer(offers.get(0).source);
        offers.add(second);
        AtomicInteger now = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        AtomicInteger ofSite = new AtomicInteger();
        AtomicInteger mostOfSite = new AtomicInteger();
        check(offers, url -> {
            boolean site = url.equals(second.url()) || url.equals(offers.get(0).url());
            most.accumulateAndGet(now.incrementAndGet(), Math::max);
            if (site) {
                mostOfSite.accumulateAndGet(ofSite.incrementAndGet(), Math::max);
            }
            Thread.sleep(30);
            if (site) {
                ofSite.decrementAndGet();
            }
            now.decrementAndGet();
            return 1;
        });
        assertTrue("at once: " + most.get(), most.get() <= BookAvailability.PARALLEL);
        assertEquals(1, mostOfSite.get());
    }

    /** A page's own failure says nothing of the site's other pages; a site that did not answer is asked no more. */
    @Test
    public void aSiteThatFailsAsAWholeIsNotAskedForItsOtherCards() {
        List<Offer> offers = Arrays.asList(offer(Provider.AKNIGA), offer(Provider.AKNIGA), offer(Provider.AKNIGA));
        AtomicInteger asked = new AtomicInteger();
        Map<String, Result> got = check(offers, url -> {
            asked.incrementAndGet();
            throw new RateLimitedException(url, 60);
        });
        assertEquals(1, asked.get());
        assertEquals(R.string.availability_limited, got.get(offers.get(2).url()).why);

        asked.set(0);
        check(offers, url -> {
            asked.incrementAndGet();
            throw new BookRemovedException(url);
        });
        assertEquals(3, asked.get());
    }

    @Test
    public void aHangingSiteIsUnknownInTimeAndAClosedListStopsAsking() throws InterruptedException {
        TestScheduler clock = new TestScheduler();
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch stopped = new CountDownLatch(2);
        Loader hangs = url -> {
            started.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                stopped.countDown();
                throw e;
            }
            return 1;
        };
        TestSubscriber<Checked> open = BookAvailability.check(Collections.singletonList(offer(Provider.AKNIGA)), hangs,
                Schedulers.io(), clock).test();
        TestSubscriber<Checked> closed = BookAvailability.check(Collections.singletonList(offer(Provider.IZIBUK)), hangs,
                Schedulers.io(), clock).test();
        assertTrue(started.await(5, TimeUnit.SECONDS));
        closed.dispose();
        clock.advanceTimeBy(5, TimeUnit.MINUTES);
        open.awaitDone(5, TimeUnit.SECONDS).assertValueCount(1).assertComplete();
        assertEquals(R.string.availability_silent, open.values().get(0).result.why);
        assertTrue(stopped.await(5, TimeUnit.SECONDS));
        closed.assertNoValues();
    }

    @Test
    public void whatWasLearntIsKeptForAWhileAndASilentSiteEndsIt() {
        String url = offer(Provider.AKNIGA).url();
        long at = 1_000_000;
        BookAvailability.learn(url, GONE, at);
        assertEquals(GONE, BookAvailability.known(url, at + BookAvailability.KEPT_MS - 1));
        assertNull(BookAvailability.known(url, at + BookAvailability.KEPT_MS));
        assertNull("the clock went back", BookAvailability.known(url, at - 1));
        BookAvailability.learn(url, SILENT, at);
        assertNull(BookAvailability.known(url, at));
    }

    @Test
    public void theUnavailableGoBelowOnceTheirRecordingIsAnswered() {
        Offer a = offer(Provider.AKNIGA);
        Offer b = offer(Provider.KNIGAVUHE);
        Offer c = offer(Provider.IZIBUK);
        Narration first = narration(a);
        Narration second = narration(b, c);
        Offer top = second.offers.get(0);
        Offer low = second.offers.get(1);
        Board board = new Board(Arrays.asList(first, second));
        assertEquals("all are asked", 3, board.start(false, 0).size());

        board.put(new Checked(top.url(), GONE));
        assertEquals("its recording is still checked", Arrays.asList(top, low), board.offers(second));
        board.put(new Checked(low.url(), BookAvailability.loaded(17)));
        assertEquals(Arrays.asList(low, top), board.offers(second));
        assertEquals(Arrays.asList(first, second), board.narrations());
        board.put(new Checked(a.url(), GONE));
        assertEquals("available nowhere: last", Arrays.asList(second, first), board.narrations());

        board.start(true, 0);
        assertEquals("a new check moves nothing until it is answered", Arrays.asList(low, top), board.offers(second));
        assertEquals(Arrays.asList(second, first), board.narrations());
        board.put(new Checked(low.url(), SILENT));
        board.put(new Checked(top.url(), BookAvailability.loaded(17)));
        assertEquals("back in the listener's order", Arrays.asList(top, low), board.offers(second));
    }

    /** The page the first check read is shared for a minute: a check asked for again must not be answered from it. */
    @Test
    public void aNewCheckReadsTheSiteAnew() throws IOException {
        Offer a = offer(Provider.AKNIGA);
        AtomicInteger fetched = new AtomicInteger();
        BookPages.Fetch site = url -> {
            fetched.incrementAndGet();
            return new Document(url);
        };
        Board board = new Board(Collections.singletonList(narration(a)));
        board.start(false, 0);
        BookPages.get(a.url(), site);
        board.start(false, 0);
        BookPages.get(a.url(), site);
        assertEquals(1, fetched.get());
        board.start(true, 0);
        BookPages.get(a.url(), site);
        assertEquals(2, fetched.get());
    }

    @Test
    public void aSiteCountsOnceByItsBestCardAndAMirrorIsASiteOfItsOwn() {
        Offer a = offer(Provider.AKNIGA);
        Offer again = offer(Provider.AKNIGA);
        Offer izibuk = offer(Provider.IZIBUK);
        Offer mirror = offer(Provider.KNIGOBLUD);
        BookAvailability.learn(mirror.url(), GONE, 0);
        Board board = new Board(Collections.singletonList(narration(a, again, izibuk, mirror)));
        assertEquals("a known one is not asked", 3, board.start(false, 0).size());
        board.put(new Checked(a.url(), GONE));
        assertEquals("its other card may still play", 2, (int) board.sites().get(State.CHECKING));
        board.put(new Checked(again.url(), BookAvailability.loaded(3)));
        board.put(new Checked(izibuk.url(), SILENT));
        assertEquals(0, (int) board.sites().get(State.CHECKING));
        assertEquals(1, (int) board.sites().get(State.AVAILABLE));
        assertEquals(1, (int) board.sites().get(State.UNKNOWN));
        assertEquals(1, (int) board.sites().get(State.UNAVAILABLE));
    }
}
