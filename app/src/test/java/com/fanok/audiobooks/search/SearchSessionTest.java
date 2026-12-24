package com.fanok.audiobooks.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.CookesExeption;
import org.jsoup.HttpStatusException;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import io.reactivex.Single;
import io.reactivex.schedulers.TestScheduler;
import io.reactivex.subjects.SingleSubject;

public class SearchSessionTest {

    private TestScheduler scheduler;
    private final List<List<String>> published = new ArrayList<>();
    private final List<String> finished = new ArrayList<>();
    private int finishedFailures = -1;

    private final SearchSession.Listener<String> listener = new SearchSession.Listener<String>() {
        @Override
        public void onItems(List<String> items) {
            published.add(new ArrayList<>(items));
        }

        @Override
        public void onFinished(List<String> items, int failedSources) {
            finished.add(String.join(",", items));
            finishedFailures = failedSources;
        }
    };

    @Before
    public void setUp() {
        scheduler = new TestScheduler();
    }

    private SearchSession<String> session(List<SearchSession.Source<String>> sources) {
        return new SearchSession<>(sources, s -> s, scheduler, scheduler, 10, listener);
    }

    /** A source answering {@code items} after {@code delaySeconds}; a null page means "never answers". */
    private static SearchSession.Source<String> source(String name, long delaySeconds, ProviderPage<String> page,
            TestScheduler scheduler) {
        return new SearchSession.Source<String>() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                if (page == null) {
                    return Single.never();
                }
                return Single.timer(delaySeconds, TimeUnit.SECONDS, scheduler).map(t -> page);
            }
        };
    }

    private static ProviderPage<String> page(boolean hasMore, String... items) {
        return ProviderPage.of(Arrays.asList(items), hasMore);
    }

    @Test
    public void atMostMaxParallelSourcesLoadAtOnceAndAQueuedOneIsNotTimedOutWhileWaiting() {
        int count = SearchSession.MAX_PARALLEL + 2;
        List<SearchSession.Source<String>> sources = new ArrayList<>();
        int[] running = {0};
        int[] peak = {0};
        for (int i = 0; i < count; i++) {
            String name = "S" + i;
            sources.add(new SearchSession.Source<String>() {
                @Override
                public String name() {
                    return name;
                }

                @Override
                public Single<ProviderPage<String>> load(String query, int pageNo) {
                    return Single.timer(8, TimeUnit.SECONDS, scheduler)
                            .map(t -> page(false, name))
                            .doOnSubscribe(d -> peak[0] = Math.max(peak[0], ++running[0]))
                            .doFinally(() -> running[0]--);
                }
            });
        }
        SearchSession<String> s = session(sources);
        s.search("x");
        scheduler.advanceTimeBy(8, TimeUnit.SECONDS);
        assertEquals(SearchSession.MAX_PARALLEL, peak[0]);
        // the last two start at 8 s and answer at 16 s, inside their own 10 s
        scheduler.advanceTimeBy(8, TimeUnit.SECONDS);
        assertEquals(1, finished.size());
        assertEquals(0, finishedFailures);
        assertEquals(count, finished.get(0).split(",").length);
    }

    @Test
    public void resultsMergeInOrderOfArrivalAndRenderProgressively() {
        SearchSession<String> s = session(Arrays.asList(
                source("A", 5, page(false, "a1", "a2"), scheduler),
                source("B", 1, page(false, "b1"), scheduler)));
        s.search("1984");
        scheduler.advanceTimeBy(1, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList(Arrays.asList("b1")), published);
        assertTrue(finished.isEmpty());
        scheduler.advanceTimeBy(4, TimeUnit.SECONDS);
        assertEquals(Arrays.asList("b1", "a1", "a2"), published.get(1));
        assertEquals(Collections.singletonList("b1,a1,a2"), finished);
        assertEquals(0, finishedFailures);
        assertFalse(s.isRunning());
    }

    @Test
    public void allSourcesDisabledFinishesImmediatelyEmpty() {
        SearchSession<String> s = session(Collections.emptyList());
        s.search("1984");
        assertEquals(Collections.singletonList(""), finished);
        assertEquals(0, finishedFailures);
        assertTrue(published.isEmpty());
        assertFalse(s.hasMore());
    }

    @Test
    public void forbiddenSourceIsBlockedAndOthersStillShow() {
        SearchSession.Source<String> blocked = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "B";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                return Single.error(new HttpStatusException("forbidden", 403, "https://x/"));
            }
        };
        SearchSession<String> s = session(Arrays.asList(source("A", 1, page(false, "a1"), scheduler), blocked));
        s.search("1984");
        scheduler.advanceTimeBy(1, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList("a1"), finished);
        assertEquals(1, finishedFailures);
        assertEquals(ProviderPage.Status.BLOCKED, s.statuses().get("B"));
        assertEquals(ProviderPage.Status.OK, s.statuses().get("A"));
        assertEquals(1, s.failedCount());
    }

    @Test
    public void silentSourceTimesOutAtTenSecondsAndTheSessionCompletes() {
        SearchSession<String> s = session(Arrays.asList(
                source("A", 1, page(false, "a1"), scheduler),
                source("Z", 0, null, scheduler)));
        s.search("1984");
        scheduler.advanceTimeBy(9, TimeUnit.SECONDS);
        assertTrue(finished.isEmpty());
        assertTrue(s.isRunning());
        scheduler.advanceTimeBy(1, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList("a1"), finished);
        assertEquals(ProviderPage.Status.TIMEOUT, s.statuses().get("Z"));
        assertEquals(1, finishedFailures);
    }

    /** A slow site's own limit (its declared page timeout) replaces the session's shorter one. */
    @Test
    public void slowSourceGetsItsOwnLongerLimit() {
        SearchSession.Source<String> late = source("S", 15, page(false, "s1"), scheduler);
        SearchSession.Source<String> slow = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return late.name();
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                return late.load(query, pageNo);
            }

            @Override
            public long timeoutSeconds() {
                return 35;
            }
        };
        SearchSession<String> s = session(Arrays.asList(source("A", 1, page(false, "a1"), scheduler), slow));
        s.search("маг поневоле");
        scheduler.advanceTimeBy(14, TimeUnit.SECONDS);
        assertTrue(s.isRunning());
        scheduler.advanceTimeBy(1, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList("a1,s1"), finished);
        assertEquals(ProviderPage.Status.OK, s.statuses().get("S"));
        assertEquals(0, finishedFailures);
    }

    @Test
    public void emptyEverywhereFinishesEmptyWithoutSentinelsAndRetriesOnlyOnce() {
        final int[] calls = {0};
        SearchSession.Source<String> empty = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "E";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                calls[0]++;
                return Single.just(ProviderPage.<String>empty());
            }
        };
        SearchSession<String> s = session(Collections.singletonList(empty));
        s.search("abc");
        scheduler.triggerActions();
        assertEquals(Collections.singletonList(""), finished);
        assertEquals(0, finishedFailures);
        assertTrue(published.isEmpty());
        assertEquals("one pass plus one case-variant retry", 2, calls[0]);
        assertFalse(s.hasMore());
        assertFalse(s.loadNext());
    }

    @Test
    public void lateResultsOfASupersededQueryAreIgnored() {
        SearchSession<String> s = session(Collections.singletonList(source("A", 5, page(false, "old"), scheduler)));
        s.search("first");
        scheduler.advanceTimeBy(2, TimeUnit.SECONDS);
        s.search("second");
        scheduler.advanceTimeBy(3, TimeUnit.SECONDS); // the first run would have answered now
        assertTrue(published.isEmpty());
        assertTrue(finished.isEmpty());
        scheduler.advanceTimeBy(2, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList(Arrays.asList("old")), published);
        assertEquals(1, finished.size());
    }

    @Test
    public void nextPageContinuesOnlySourcesWithMoreAndDeduplicates() {
        final List<String> requested = new ArrayList<>();
        SearchSession.Source<String> paged = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "P";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                requested.add("P" + pageNo);
                return Single.just(pageNo == 1 ? page(true, "x", "y") : page(false, "y", "z"));
            }
        };
        SearchSession.Source<String> single = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "S";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                requested.add("S" + pageNo);
                return Single.just(page(false, "s"));
            }
        };
        SearchSession<String> s = session(Arrays.asList(paged, single));
        s.search("1984");
        scheduler.triggerActions();
        assertTrue(s.hasMore());
        assertTrue(s.loadNext());
        scheduler.triggerActions();
        assertEquals(Arrays.asList("P1", "S1", "P2"), requested);
        assertEquals("x,y,s,z", finished.get(1));
        assertFalse(s.hasMore());
    }

    @Test
    public void cancelMidRunLeavesNothingPendingAndTheNextRequestStartsAgain() {
        SearchSession<String> s = session(Collections.singletonList(source("A", 5, page(true, "a1"), scheduler)));
        s.search("1984");
        scheduler.advanceTimeBy(2, TimeUnit.SECONDS);
        s.dispose();
        assertFalse(s.isRunning());
        scheduler.advanceTimeBy(5, TimeUnit.SECONDS);
        assertTrue(published.isEmpty());
        assertTrue(finished.isEmpty());
        assertTrue("the unanswered source keeps its cursor", s.hasMore());
        assertTrue(s.loadNext());
        scheduler.advanceTimeBy(5, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList(Arrays.asList("a1")), published);
        assertEquals(Collections.singletonList("a1"), finished);
    }

    @Test
    public void aLateAnswerOfTheSupersededRunAfterTheNewRunFinishedIsIgnored() {
        final SingleSubject<ProviderPage<String>> late = SingleSubject.create();
        SearchSession.Source<String> src = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "A";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                return query.equals("first") ? late
                        : Single.timer(1, TimeUnit.SECONDS, scheduler).map(t -> page(false, "new"));
            }
        };
        SearchSession<String> s = session(Collections.singletonList(src));
        s.search("first");
        scheduler.triggerActions();
        s.search("second");
        scheduler.advanceTimeBy(1, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList(Arrays.asList("new")), published);
        assertEquals(Collections.singletonList("new"), finished);
        late.onSuccess(page(false, "old"));
        scheduler.advanceTimeBy(10, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList(Arrays.asList("new")), published);
        assertEquals(Collections.singletonList("new"), finished);
        assertEquals(Arrays.asList("new"), s.items());
        assertFalse(s.isRunning());
    }

    @Test
    public void aSourceRepeatingItsPageIsRetiredAfterTheSecondFetch() {
        final int[] calls = {0};
        SearchSession.Source<String> repeating = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "R";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                calls[0]++;
                return Single.just(page(true, "a", "b"));
            }
        };
        SearchSession<String> s = session(Collections.singletonList(repeating));
        s.search("1984");
        scheduler.triggerActions();
        assertTrue(s.hasMore());
        assertTrue(s.loadNext());
        scheduler.triggerActions();
        assertEquals(2, calls[0]);
        assertFalse(s.hasMore());
        assertFalse(s.loadNext());
        assertEquals("a,b", finished.get(1));
    }

    /** W16: the other letter case goes out as soon as that site answered empty, not after the slowest site. */
    @Test
    public void theCaseVariantOfAnEmptySourceDoesNotWaitForTheOthers() {
        final List<String> asked = new ArrayList<>();
        SearchSession.Source<String> empty = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "E";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                asked.add(query);
                return query.equals("Кинг") ? Single.just(ProviderPage.<String>empty())
                        : Single.timer(1, TimeUnit.SECONDS, scheduler).map(t -> page(false, "e1"));
            }
        };
        SearchSession<String> s = session(Arrays.asList(empty, source("Slow", 8, page(false, "s1"), scheduler)));
        s.search("Кинг");
        scheduler.advanceTimeBy(1, TimeUnit.SECONDS);
        assertEquals(Arrays.asList("Кинг", "кинг"), asked);
        assertEquals(Collections.singletonList(Arrays.asList("e1")), published);
        assertTrue(finished.isEmpty());
        scheduler.advanceTimeBy(7, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList("e1,s1"), finished);
    }

    /** W13: every source reports that it started and how it answered. */
    @Test
    public void sourceStatesArePublishedAsTheyStartAndAnswer() {
        final List<String> states = new ArrayList<>();
        SearchSession<String> s = new SearchSession<>(Arrays.asList(
                source("A", 1, page(true, "a1", "a2"), scheduler),
                source("Z", 0, null, scheduler)), x -> x, scheduler, scheduler, 10,
                new SearchSession.Listener<String>() {
                    @Override
                    public void onItems(List<String> items) {
                    }

                    @Override
                    public void onFinished(List<String> items, int failedSources) {
                    }

                    @Override
                    public void onSourceState(SearchSession.State st) {
                        states.add(st.name + (st.running ? ":running" : ":" + st.status + "/" + st.count
                                + (st.hasMore ? "+" : "")));
                    }
                });
        s.search("x");
        assertEquals(Arrays.asList("A:running", "Z:running"), states);
        scheduler.advanceTimeBy(10, TimeUnit.SECONDS);
        assertEquals(Arrays.asList("A:running", "Z:running", "A:OK/2+", "Z:TIMEOUT/0"), states);
        assertEquals(2, s.states().size());
        assertTrue(s.states().get(1).isFailure());
    }

    /** W15: a site's next page and a retry of one site do not wait for, or touch, the other sites. */
    @Test
    public void oneSourceLoadsAndRetriesAlone() {
        final List<String> requested = new ArrayList<>();
        final boolean[] fail = {true};
        SearchSession.Source<String> paged = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "P";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                requested.add("P" + pageNo);
                return Single.just(page(pageNo < 3, "p" + pageNo));
            }
        };
        SearchSession.Source<String> flaky = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "F";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                requested.add("F" + pageNo);
                return fail[0] ? Single.<ProviderPage<String>>error(new java.io.IOException("down"))
                        : Single.just(page(false, "f" + pageNo));
            }
        };
        SearchSession<String> s = session(Arrays.asList(paged, flaky,
                source("Slow", 30, page(true, "s1"), scheduler)));
        s.search("x");
        scheduler.triggerActions();
        assertTrue("the slow site is still loading", s.isRunning());
        assertTrue(s.loadNext("P"));
        assertFalse("already loading", s.loadNext("Slow"));
        assertFalse("failed: retry, not next page", s.loadNext("F"));
        scheduler.triggerActions();
        assertEquals(Arrays.asList("P1", "F1", "P2"), requested);
        fail[0] = false;
        assertFalse(s.retry("P"));
        assertTrue(s.retry("F"));
        scheduler.triggerActions();
        assertEquals(Arrays.asList("P1", "F1", "P2", "F1"), requested);
        assertEquals(0, s.failedCount());
        assertTrue(s.hasMore("P"));
        assertFalse(s.hasMore("F"));
    }

    /** A saved search comes back without a request and goes on from its cursors. */
    @Test
    public void aRestoredSearchAsksNothingAndContinuesFromItsCursors() {
        final List<String> requested = new ArrayList<>();
        SearchSession.Source<String> paged = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "P";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                requested.add(query + pageNo);
                return Single.just(page(false, "p" + pageNo));
            }
        };
        SearchSession<String> s = session(Arrays.asList(paged, source("F", 1, page(false, "f"), scheduler)));
        java.util.Map<String, ProviderPage.Status> statuses = new java.util.HashMap<>();
        statuses.put("P", ProviderPage.Status.OK);
        statuses.put("F", ProviderPage.Status.TIMEOUT);
        java.util.Map<String, Integer> cursors = new java.util.HashMap<>();
        cursors.put("P", 3);
        cursors.put("F", 1);
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        counts.put("P", 2);
        s.restore("кинг", Arrays.asList("p1", "p2", "p1"), statuses, cursors, counts);
        scheduler.triggerActions();
        assertTrue(requested.isEmpty());
        assertEquals(Arrays.asList("p1", "p2"), s.items());
        assertEquals(1, s.failedCount());
        assertEquals(2, s.states().get(0).count);
        assertTrue(s.retry("F"));
        assertTrue(s.loadNext("P"));
        scheduler.advanceTimeBy(1, TimeUnit.SECONDS);
        assertEquals(Arrays.asList("кинг3"), requested);
        assertEquals("p1,p2,p3,f", finished.get(0));
        assertEquals(0, s.failedCount());
    }

    /** A restored source goes on with its own letter case, and one that never answered may still try the other one. */
    @Test
    public void aRestoredSourceKeepsItsOwnQueryAndItsCaseRetry() {
        final List<String> requested = new ArrayList<>();
        SearchSession.Source<String> x = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "X";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                requested.add("X:" + query + pageNo);
                return Single.just(page(false, "x" + pageNo));
            }
        };
        SearchSession.Source<String> y = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "Y";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                requested.add("Y:" + query + pageNo);
                return Single.just(query.equals("кинг") ? ProviderPage.<String>empty() : page(false, "y"));
            }
        };
        SearchSession<String> s = session(Arrays.asList(x, y));
        java.util.Map<String, ProviderPage.Status> statuses = new java.util.HashMap<>();
        statuses.put("X", ProviderPage.Status.OK);
        statuses.put("Y", ProviderPage.Status.TIMEOUT);
        java.util.Map<String, Integer> cursors = new java.util.HashMap<>();
        cursors.put("X", 2);
        cursors.put("Y", 1);
        java.util.Map<String, String> queries = new java.util.HashMap<>();
        queries.put("X", "Кинг");
        s.restore("кинг", Arrays.asList("x1"), statuses, cursors, new java.util.HashMap<String, Integer>(), queries,
                new java.util.HashSet<>(Arrays.asList("X")));
        assertTrue(s.loadNext("X"));
        assertTrue(s.retry("Y"));
        scheduler.triggerActions();
        assertEquals(Arrays.asList("X:Кинг2", "Y:кинг1", "Y:Кинг1"), requested);
        assertEquals("Кинг", s.queries().get("X"));
        assertTrue(s.caseRetried("Y"));
    }

    @Test
    public void aPageWhoseCardsWereAllFilteredKeepsItsSourceGoing() {
        SearchSession.Source<String> filtered = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "F";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                return Single.just(pageNo == 1 ? ProviderPage.<String>of(Collections.<String>emptyList(), true, 5)
                        : page(false, "f2"));
            }
        };
        SearchSession<String> s = session(Collections.singletonList(filtered));
        s.search("1984");
        scheduler.triggerActions();
        assertEquals("page 2 is asked at once, in the same pass", Collections.singletonList("f2"), finished);
        assertEquals(ProviderPage.Status.OK, s.statuses().get("F"));
        assertFalse(s.hasMore());
    }

    /** Pages of nothing but filtered cards are skipped at most {@link SearchSession#FILTERED_SKIPS} a load. */
    @Test
    public void filteredPagesAreSkippedOnlyUpToTheLimitALoad() {
        List<Integer> asked = new ArrayList<>();
        SearchSession.Source<String> filtered = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "F";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                asked.add(pageNo);
                return Single.just(ProviderPage.<String>of(Collections.<String>emptyList(), true, 5));
            }
        };
        SearchSession<String> s = session(Collections.singletonList(filtered));
        s.search("1984");
        scheduler.triggerActions();
        assertEquals(Arrays.asList(1, 2, 3), asked);
        assertEquals(Collections.singletonList(""), finished);
        assertTrue("the cursor stays for the next load", s.hasMore("F"));
        assertTrue(s.loadNext());
        scheduler.triggerActions();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), asked);
    }
    /** A source's wait starts when its page is asked for, and its retry in the other letter case goes on with it. */
    @Test
    public void aSourcesWaitStartsWithItsAskAndGoesOnThroughTheCaseRetry() {
        SearchSession.Source<String> empty = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "E";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                return query.equals("Кинг") ? Single.timer(2, TimeUnit.SECONDS, scheduler)
                        .map(t -> ProviderPage.<String>empty()) : Single.<ProviderPage<String>>never();
            }
        };
        scheduler.advanceTimeBy(5, TimeUnit.SECONDS);
        SearchSession<String> s = session(Arrays.asList(empty));
        s.search("Кинг");
        assertEquals(5_000, s.states().get(0).startedAt);
        scheduler.advanceTimeBy(3, TimeUnit.SECONDS); // empty after 2 s: "кинг" goes out
        assertTrue(s.states().get(0).running);
        assertEquals(5_000, s.states().get(0).startedAt);
    }

    /** Stopped during its retry in the other letter case, a site has not answered: it is asked again in that case. */
    @Test
    public void aSourceStoppedDuringItsCaseRetryCanBeAskedAgain() {
        final List<String> asked = new ArrayList<>();
        final boolean[] answers = {false};
        SearchSession.Source<String> empty = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "E";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                asked.add(query + pageNo);
                return query.equals("Кинг") ? Single.just(ProviderPage.<String>empty())
                        : answers[0] ? Single.just(page(false, "e1")) : Single.<ProviderPage<String>>never();
            }
        };
        SearchSession<String> s = session(Collections.singletonList(empty));
        s.search("Кинг");
        scheduler.triggerActions();
        assertTrue(s.states().get(0).running);
        s.dispose();
        assertFalse(s.states().get(0).running);
        assertNull("stopped, not \"found nothing\"", s.states().get(0).status);

        answers[0] = true;
        assertTrue(s.loadNext("E"));
        scheduler.triggerActions();
        assertEquals(Arrays.asList("Кинг1", "кинг1", "кинг1"), asked);
        assertEquals(Collections.singletonList("e1"), finished);
        assertTrue(s.caseRetried("E"));
    }
    /** A source that rate-limited for {@code wait} seconds once, then answers {@code after}. */
    private SearchSession.Source<String> limitedOnce(String name, int wait, ProviderPage<String> after,
            List<Integer> asked) {
        return new SearchSession.Source<String>() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                asked.add(pageNo);
                return asked.size() == 1 ? Single.just(ProviderPage.<String>failed(
                        new com.fanok.audiobooks.net.RateLimitedException("https://" + name, wait)))
                        : Single.just(after);
            }
        };
    }

    /** 429 with a short Retry-After: the same page, once, when the wait is over; the source searches meanwhile. */
    @Test
    public void aShortRateLimitIsWaitedOutOnce() {
        List<Integer> asked = new ArrayList<>();
        SearchSession<String> s = session(Arrays.asList(limitedOnce("L", 3, page(false, "l1"), asked)));
        s.search("q");
        scheduler.triggerActions();
        assertEquals(Arrays.asList(1), asked);
        assertTrue(s.states().get(0).running);
        assertTrue(finished.isEmpty());
        scheduler.advanceTimeBy(3, TimeUnit.SECONDS);
        assertEquals(Arrays.asList(1, 1), asked);
        assertEquals(Collections.singletonList("l1"), finished);
        assertEquals(ProviderPage.Status.OK, s.states().get(0).status);
    }

    /** A long wait, or a second 429, leaves the page failed for the listener's retry, which waits for it again. */
    @Test
    public void aLongRateLimitFailsAtOnceAndARetryMayWaitAgain() {
        List<Integer> asked = new ArrayList<>();
        SearchSession<String> s = session(Arrays.asList(limitedOnce("L", 60, page(false, "l1"), asked)));
        s.search("q");
        scheduler.triggerActions();
        assertEquals(ProviderPage.Status.RATE_LIMITED, s.states().get(0).status);
        assertFalse(s.states().get(0).running);
        assertEquals(1, finishedFailures);
        assertTrue(s.retry("L"));
        scheduler.triggerActions();
        assertEquals(Arrays.asList(1, 1), asked);
        assertEquals(ProviderPage.Status.OK, s.states().get(0).status);
    }

    // ---------------------------------------------------------------- a person's books (PersonSearch)

    /** The sites of a person's sources from memory: what was asked, a listing page of two cards, one people hit. */
    private static final class PersonNet implements PersonSearch.Net {
        final List<String> asked = new ArrayList<>();

        @Override
        public ProviderPage<com.fanok.audiobooks.pojo.BookPOJO> listing(Provider p, String url, int page) {
            asked.add("listing " + url + " " + page);
            if (url.contains("empty")) {
                return ProviderPage.empty();
            }
            List<com.fanok.audiobooks.pojo.BookPOJO> cards = new ArrayList<>();
            for (String letter : new String[]{"a", "b"}) {
                com.fanok.audiobooks.pojo.BookPOJO b = new com.fanok.audiobooks.pojo.BookPOJO();
                b.setName(page + letter);
                b.setUrl(p.server + "/" + page + letter);
                cards.add(b);
            }
            return ProviderPage.of(cards, true);
        }

        @Override
        public ProviderPage<com.fanok.audiobooks.pojo.GenrePOJO> people(Provider p, boolean reader, String name) {
            asked.add("people " + name);
            return ProviderPage.of(Collections.singletonList(
                    new com.fanok.audiobooks.pojo.GenrePOJO("Кинг Стивен", p.server + "/author/king/")), false);
        }

        @Override
        public ProviderPage<com.fanok.audiobooks.pojo.BookPOJO> books(Provider p, String query, int page) {
            asked.add("books " + query + " " + page);
            return ProviderPage.empty();
        }
    }

    private SearchSession<com.fanok.audiobooks.pojo.BookPOJO> personSession(List<PersonSearch.Source> sources,
            List<String> items) {
        return new SearchSession<>(new ArrayList<SearchSession.Source<com.fanok.audiobooks.pojo.BookPOJO>>(sources),
                com.fanok.audiobooks.pojo.BookPOJO::getUrl, scheduler, scheduler, 10,
                new SearchSession.Listener<com.fanok.audiobooks.pojo.BookPOJO>() {
                    @Override
                    public void onItems(List<com.fanok.audiobooks.pojo.BookPOJO> all) {
                        items.clear();
                        for (com.fanok.audiobooks.pojo.BookPOJO b : all) {
                            items.add(b.getName());
                        }
                    }

                    @Override
                    public void onFinished(List<com.fanok.audiobooks.pojo.BookPOJO> all, int failedSources) {
                        finished.add(String.valueOf(all.size()));
                    }
                });
    }

    /** Page 1 looks the person up once and lists the page found; page 2 comes from that page alone. */
    @Test
    public void aPersonsLookupResolvesOnceThenItsPageIsListed() {
        PersonNet net = new PersonNet();
        List<String> found = new ArrayList<>();
        List<PersonSearch.Source> plan = PersonSearch.plan("Стивен Кинг", false,
                Collections.<Provider, String>emptyMap(), Collections.singletonList(Provider.AKNIGA), net,
                (p, url) -> found.add(url));
        List<String> items = new ArrayList<>();
        SearchSession<com.fanok.audiobooks.pojo.BookPOJO> s = personSession(plan, items);
        s.search("Стивен Кинг");
        scheduler.triggerActions();
        String page = Provider.AKNIGA.server + "/author/king/";
        assertEquals(Arrays.asList("people Стивен Кинг", "listing " + page + " 1"), net.asked);
        assertEquals(Collections.singletonList(page), found);
        assertEquals(Arrays.asList("1a", "1b"), items);
        assertTrue(plan.get(0).listing());
        assertTrue(s.loadNext("AKNIGA"));
        scheduler.triggerActions();
        assertEquals("listing " + page + " 2", net.asked.get(2));
        assertEquals(3, net.asked.size());
        assertEquals(Arrays.asList("1a", "1b", "2a", "2b"), items);
    }

    /** A person's empty page is the same in any letter case: it is not asked again (no case retry). */
    @Test
    public void anEmptyListingIsNotAskedAgainInTheOtherCase() {
        PersonNet net = new PersonNet();
        String empty = Provider.IZIBUK.server + "/empty";
        List<PersonSearch.Source> plan = PersonSearch.plan("Кинг", false,
                Collections.singletonMap(Provider.IZIBUK, empty), Collections.singletonList(Provider.IZIBUK), net,
                null);
        SearchSession<com.fanok.audiobooks.pojo.BookPOJO> s = personSession(plan, new ArrayList<>());
        s.search("Кинг");
        scheduler.triggerActions();
        // the saved page that lists nothing gives way once to the site's lookup, then its book search; no case retry
        assertEquals(Arrays.asList("listing " + empty + " 1", "people Кинг", "books Кинг 1"), net.asked);
        assertEquals(Collections.singletonList("0"), finished);
        assertEquals(ProviderPage.Status.EMPTY, s.states().get(0).status);
    }

    /** A site's browser check is known by the page it refused until the site is asked again; then it alone is. */
    @Test
    public void aChallengedSourceTellsItsPageUntilItIsAskedAgain() {
        final int[] asked = new int[2];
        final boolean[] passed = {false};
        SearchSession.Source<String> walled = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "W";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                asked[0]++;
                return Single.just(passed[0] ? page(false, "w")
                        : ProviderPage.<String>failed(new CookesExeption("https://w/search?q=" + query)));
            }
        };
        SearchSession.Source<String> open = new SearchSession.Source<String>() {
            @Override
            public String name() {
                return "O";
            }

            @Override
            public Single<ProviderPage<String>> load(String query, int pageNo) {
                asked[1]++;
                return Single.just(page(false, "o"));
            }
        };
        SearchSession<String> s = session(Arrays.asList(walled, open));
        s.search("x");
        scheduler.triggerActions();
        assertEquals("https://w/search?q=x", s.states().get(0).challengedUrl);
        assertNull(s.states().get(1).challengedUrl);
        passed[0] = true;
        assertTrue(s.retry("W"));
        assertNull("being asked", s.states().get(0).challengedUrl);
        scheduler.triggerActions();
        assertNull(s.states().get(0).challengedUrl);
        assertEquals(Arrays.asList("o", "w"), s.items());
        assertEquals(2, asked[0]);
        assertEquals("the others are left alone", 1, asked[1]);
        passed[0] = false;
        s.search("y");
        assertNull("a new search", s.states().get(0).challengedUrl);
    }
}
