package com.fanok.audiobooks.search;

import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.SearcheblPOJO;
import com.fanok.audiobooks.search.SearchGrouper.Group;
import com.fanok.audiobooks.search.SearchGrouper.Offer;
import com.fanok.audiobooks.search.SearchOrder.Sort;
import com.fanok.audiobooks.search.SearchRequest.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the search screen shows, as a pure function of what the session knows (search-refactoring.md §9): one chip
 * per source with its state and count, the state of the pass, the rows of the list and why it is empty when it is.
 * No Android here: texts are chosen by the screen from the kinds and numbers below.
 * <p>
 * Under "All" a row is a work (cards of the same book from several sites grouped) or, ungrouped, a card; under a
 * site's tab, that site's cards. A scope keeps the cards whose words lie in the chosen fields; a card that lacks
 * those fields altogether is kept too, after the others ({@link Row#unknown}), and only the rest is hidden.
 * <p>
 * Many sites answer a query they cannot match with something else: popular books, any book with one of the words, a
 * word that looks alike. With {@link Input#relatedOnly} a search anywhere leaves such cards out ({@link #unrelated})
 * and out of their site's count, so that a site which found nothing says so.
 */
public final class SearchUi {

    /**
     * A source chip: searching, found (with a count), found nothing, did not answer in time, failed, blocked, asked to
     * be asked less often (429), or stopped before it answered (by the listener, or a search restored after its process
     * died).
     */
    public enum ChipKind { RUNNING, FOUND, EMPTY, TIMEOUT, ERROR, BLOCKED, RATE_LIMITED, STOPPED }

    /** The pass as a whole: before any search, under way, every source answered, some failed, all failed, no source. */
    public enum Pass { IDLE, RUNNING, DONE, PARTIAL, FAILED, NO_SOURCES }

    /** Why the list is empty; NONE when it is not. */
    public enum Empty { NONE, START, NO_SOURCES, SEARCHING, WAITING, NOTHING, NOTHING_SOME_FAILED, ALL_FAILED,
        SCOPE_HID_ALL, TAB_SEARCHING, TAB_NOTHING, TAB_FAILED }

    /** A source still searching after this long is marked "долго отвечает". */
    public static final long SLOW_MS = 8_000;
    /**
     * The pass waits this long for a source, then counts as done: the source goes on in the background, up to its own
     * limit, and its cards join when they come ({@link State#waiting}).
     */
    public static final long WAIT_MS = 20_000;

    /** So many unrelated cards in a row, about a page of them, end a site's results ({@link Input#relatedOnly}). */
    static final int UNRELATED_RUN = 10;

    public static final class Chip {
        public final Provider source;
        public final ChipKind kind;
        /** The cards it brought. */
        public final int count;
        public final boolean hasMore;
        public final boolean selected;
        /** Still searching, and slow: for {@link #SLOW_MS} or more, or slow by nature, or silent the last time. */
        public final boolean slow;
        /** The page the site refused with its browser check ({@link SearchSession.State#challengedUrl}); else null. */
        public final String challengedUrl;

        Chip(Provider source, ChipKind kind, int count, boolean hasMore, boolean selected, boolean slow,
                String challengedUrl) {
            this.source = source;
            this.kind = kind;
            this.count = count;
            this.hasMore = hasMore;
            this.selected = selected;
            this.slow = slow;
            this.challengedUrl = challengedUrl;
        }
    }

    /**
     * One row: a work (with its {@link #group}) or a single card. {@link #key} identifies it while it is shown: the
     * group's stable id, or the card's URL.
     */
    public static final class Row {
        public final String key;
        /** The card shown: the group's representative, or the card itself. */
        public final Offer offer;
        /** Null for a row of a single card shown ungrouped (a site's tab, the "cards" view). */
        public final Group group;
        /** The card lacks every field of the scope: kept, after the others, as "no data". */
        public final boolean unknown;
        /** The shown card's verdict as computed for this state (the offer's own may already be another request's). */
        public final SearchMatcher.Match match;

        Row(Offer offer, Group group, boolean unknown) {
            this.key = group != null ? group.id : offer.url();
            this.offer = offer;
            this.group = group;
            this.unknown = unknown;
            this.match = offer.match();
        }
    }

    /** The facts the screen is computed from. */
    public static final class Input {
        public SearchRequest request = SearchRequest.anywhere("");
        /** The genres to keep; empty: every genre. A card whose genre is unknown is kept as "no data". */
        public Set<Genre> genres = Collections.emptySet();
        /** Every card of the pass, in order of arrival. */
        public List<Offer> offers = Collections.emptyList();
        /** The planned sources, in the listener's order: the order of the chips among equals (see {@link #CHIPS}). */
        public List<Provider> sources = Collections.emptyList();
        /** By source name; a source without one has not started. */
        public Map<String, SearchSession.State> states = Collections.emptyMap();
        /** The selected tab; null for "All". */
        public Provider tab;
        public Sort sort = Sort.RELEVANCE;
        public boolean grouped = true;
        public boolean seriesOnly;
        public boolean fuzzy = true;
        /** Leave out the cards that have nothing to do with the query ({@link #unrelated}). */
        public boolean relatedOnly;
        /** A search has been asked for (or restored). */
        public boolean searched;
        /** Ids of the groups on screen now, so that they keep them. */
        public Set<String> shownIds = Collections.emptySet();
        /** When the results were saved, for a search shown from its snapshot; 0 for live results. */
        public long restoredAt;
        /** Tells a late result of a superseded search from the current one. */
        public int generation;
        /** The sites' own author and series lists for the query (Книга в ухе, ABMP3), of every site. */
        public SearcheblPOJO people = new SearcheblPOJO();
        /** Now, on the clock of {@link SearchSession.State#startedAt}. */
        public long nowMs;
        /** Sources slow by nature: "долго отвечает" from the start (the pass still waits for them). */
        public Set<Provider> slow = Collections.emptySet();
        /** Sources silent the last time: asked, marked slow, never waited for. */
        public Set<Provider> silent = Collections.emptySet();
        /**
         * The books of one person ({@link PersonSearch}): the kind of the person, {@code FavoritePeople.AUTHOR} or
         * {@code READER}, for the screen; -1 for a text search.
         */
        public int personKind = -1;
    }

    public static final class State {
        public final List<Chip> chips;
        /** The "All" chip's count: the rows of "All". */
        public final int allCount;
        public final Pass pass;
        public final int answered;
        public final int planned;
        /** Sources whose last answer was a failure, in the listener's order of sources. */
        public final List<Provider> failed;
        /** Sites with at least one shown card, each mirror counted. */
        public final int sites;
        public final List<Row> rows;
        /**
         * Cards the scope or the genres hid (the ones whose fields they check and that do not match) from the list
         * shown: on a site's tab, that site's.
         */
        public final int hiddenByScope;
        /** Cards left out as unrelated to the query ({@link Input#relatedOnly}): on a site's tab, that site's. */
        public final int unrelated;
        /** Rows kept although they lack the scope's fields or a genre. */
        public final int unknown;
        public final Empty empty;
        /** The selected tab's chip; null for "All". */
        public final Chip tab;
        /** An idle source that found something has a next page: "Искать дальше" can load it. */
        public final boolean hasMore;
        /** What this state was computed from. */
        public final Input input;
        /** The author and series plates of the selected tab ({@link SearchPlates}). */
        public final SearcheblPOJO plates;
        /** Sources still searching that the pass no longer waits for, in the listener's order of sources. */
        public final List<Provider> waiting;
        /** When this state changes by the clock alone (a mark, the end of a wait), on the input's clock; 0: never. */
        public final long nextChangeAt;

        State(List<Chip> chips, int allCount, Pass pass, int answered, int planned, List<Provider> failed, int sites,
                List<Row> rows, int hiddenByScope, int unrelated, int unknown, Empty empty, Chip tab, boolean hasMore,
                Input input, SearcheblPOJO plates, List<Provider> waiting, long nextChangeAt) {
            this.chips = chips;
            this.allCount = allCount;
            this.pass = pass;
            this.answered = answered;
            this.planned = planned;
            this.failed = failed;
            this.sites = sites;
            this.rows = rows;
            this.hiddenByScope = hiddenByScope;
            this.unrelated = unrelated;
            this.unknown = unknown;
            this.empty = empty;
            this.tab = tab;
            this.hasMore = hasMore;
            this.input = input;
            this.plates = plates;
            this.waiting = waiting;
            this.nextChangeAt = nextChangeAt;
        }

        /** The row opened with {@code key}, or null. */
        public Row row(String key) {
            for (Row r : rows) {
                if (r.key.equals(key)) {
                    return r;
                }
            }
            return null;
        }
    }

    /**
     * The chips after "All": the sources that found the most first, then those still searching, those that found
     * nothing, and last those that did not answer (timeout, error, blocked, stopped). Stable: equals keep the
     * listener's order of sources.
     */
    static final Comparator<Chip> CHIPS = (a, b) -> rank(a.kind) != rank(b.kind)
            ? Integer.compare(rank(a.kind), rank(b.kind))
            : a.kind == ChipKind.FOUND ? Integer.compare(b.count, a.count) : 0;

    private static int rank(ChipKind kind) {
        switch (kind) {
            case FOUND:
                return 0;
            case RUNNING:
                return 1;
            case EMPTY:
                return 2;
            default:
                return 3;
        }
    }

    private SearchUi() {
    }

    public static State reduce(Input in) {
        // the scope sorts every card into shown, kept as "no data", or hidden; the genres then judge each row
        List<Offer> main = new ArrayList<>();
        List<Offer> unknown = new ArrayList<>();
        int hidden = 0;
        int hiddenOnTab = 0;
        for (Offer o : in.offers) {
            o.score(in.request);
        }
        Set<Offer> unrelated = in.relatedOnly && in.request.isAnywhere() ? unrelated(in)
                : Collections.<Offer>emptySet();
        Map<Provider, Integer> left = new HashMap<>();
        Map<Provider, Integer> last = new HashMap<>(); // of these, the ones after the site's last related card
        for (Offer o : in.offers) {
            Integer run = last.get(o.source);
            last.put(o.source, !unrelated.contains(o) ? 0 : run == null ? 1 : run + 1);
            if (unrelated.contains(o)) {
                Integer n = left.get(o.source);
                left.put(o.source, n == null ? 1 : n + 1);
            } else if (in.request.isAnywhere() || o.match().covered) {
                main.add(o);
            } else if (lacksScope(o, in.request.scope)) {
                unknown.add(o);
            } else {
                hidden++;
                hiddenOnTab += in.tab != null && o.source == in.tab ? 1 : 0;
            }
        }
        int[] hiddenByGenre = new int[1];
        // the works of "All", grouped once: they decide whether the request names an author, anew from every set of
        // cards, for "All" and the tabs alike
        List<Group> works = authorWord(in.request) != null || in.grouped
                ? SearchGrouper.group(main, in.shownIds, in.fuzzy) : null;
        String author = works != null && namesAuthor(works, in.request) ? authorWord(in.request) : null;
        List<Row> allRows = rows(main, unknown, in, null, hiddenByGenre, author, in.grouped ? works : null);
        int[] tabHiddenByGenre = new int[1];
        List<Row> rows = in.tab == null ? allRows : rows(main, unknown, in, in.tab, tabHiddenByGenre, author, null);
        // the cards hidden from the list shown: on a site's tab, that site's own
        hidden = in.tab == null ? hidden + hiddenByGenre[0] : hiddenOnTab + tabHiddenByGenre[0];

        List<Chip> chips = new ArrayList<>();
        List<Provider> failed = new ArrayList<>();
        int answered = 0;
        boolean running = false;
        boolean more = false;
        Chip tab = null;
        List<Provider> waiting = new ArrayList<>();
        long next = Long.MAX_VALUE;
        for (Provider p : in.sources) {
            SearchSession.State s = without(in.states.get(p.name()), left.get(p), last.get(p));
            ChipKind kind = kind(s);
            boolean slow = false;
            if (kind == ChipKind.RUNNING) {
                // the pass waits for a source up to WAIT_MS, not for a silent one; slow ones are marked
                long elapsed = s.startedAt > 0 ? Math.max(0, in.nowMs - s.startedAt) : 0;
                boolean silent = in.silent.contains(p);
                slow = silent || in.slow.contains(p) || elapsed >= SLOW_MS;
                if (!silent && elapsed < WAIT_MS) {
                    running = true;
                    if (s.startedAt > 0) {
                        next = Math.min(next, s.startedAt + (slow ? WAIT_MS : SLOW_MS));
                    }
                } else {
                    waiting.add(p);
                }
            }
            if (s != null && s.status != null && !s.running) {
                answered++;
            }
            if (kind == ChipKind.TIMEOUT || kind == ChipKind.ERROR || kind == ChipKind.BLOCKED
                    || kind == ChipKind.RATE_LIMITED || kind == ChipKind.STOPPED) {
                failed.add(p);
            }
            Chip chip = new Chip(p, kind, s == null ? 0 : s.count, s != null && s.hasMore, p == in.tab, slow,
                    s == null ? null : s.challengedUrl);
            more |= chip.hasMore && kind == ChipKind.FOUND; // a busy one is still on its page
            if (p == in.tab) {
                tab = chip;
            }
            chips.add(chip);
        }
        Collections.sort(chips, CHIPS);
        Pass pass = !in.searched ? Pass.IDLE
                : in.sources.isEmpty() ? Pass.NO_SOURCES
                : running ? Pass.RUNNING
                : failed.size() == in.sources.size() ? Pass.FAILED
                : failed.isEmpty() ? Pass.DONE
                : Pass.PARTIAL;
        int unknownRows = 0;
        List<Offer> shown = new ArrayList<>();
        for (Row r : rows) {
            unknownRows += r.unknown ? 1 : 0;
            shown.addAll(r.group != null ? r.group.offers : Collections.singletonList(r.offer));
        }
        return new State(Collections.unmodifiableList(chips), allRows.size(), pass, answered, in.sources.size(),
                Collections.unmodifiableList(failed), SearchGrouper.sites(shown), Collections.unmodifiableList(rows), hidden,
                in.tab == null ? unrelated.size() : left.get(in.tab) == null ? 0 : left.get(in.tab), unknownRows,
                empty(in, rows, pass, tab, hidden, !waiting.isEmpty()), tab, more, in,
                SearchPlates.of(in.offers, in.request, in.people, in.tab, in.relatedOnly),
                Collections.unmodifiableList(waiting),
                next == Long.MAX_VALUE ? 0 : next);
    }

    /**
     * The cards that have nothing to do with the query: too few of its words in their fields ({@link
     * SearchMatcher.Match#related}), not all of them in the site's text of the card ({@link BookPOJO#getFound}), and no
     * other site's card of the same work that has ("Пикник на обочине" without an author, for "Стругацкие").
     */
    static Set<Offer> unrelated(Input in) {
        Set<Offer> out = new HashSet<>();
        for (Offer o : in.offers) {
            if (!isRelated(o)) {
                out.add(o);
            }
        }
        if (!out.isEmpty() && out.size() < in.offers.size()) {
            for (Group g : SearchGrouper.group(in.offers, in.shownIds, in.fuzzy)) {
                for (Offer o : g.offers) {
                    if (isRelated(o)) {
                        out.removeAll(g.offers);
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static boolean isRelated(Offer o) {
        return o.match().related || o.book.getFound() != null;
    }

    /**
     * The state of a source, {@code left} of whose cards are left out, the last {@code run} of them in a row: after
     * {@link #UNRELATED_RUN} it has no more to offer. A list that grows by nothing would ask for page after page.
     */
    private static SearchSession.State without(SearchSession.State s, Integer left, Integer run) {
        return s == null || left == null ? s : new SearchSession.State(s.name, s.running, s.status,
                Math.max(0, s.count - left), s.hasMore && run < UNRELATED_RUN, s.startedAt, s.challengedUrl);
    }

    /** Fewest works of the author for a request to name one; and from this many catalogs at least. */
    static final int AUTHOR_WORKS = 3;
    static final int AUTHOR_CATALOGS = 2;

    /** The one significant word of a request anywhere, a word and not a number; null for any other request. */
    static String authorWord(SearchRequest request) {
        if (!request.isAnywhere()) {
            return null;
        }
        String word = null;
        for (String t : TextNorm.tokens(request.text)) {
            if (TextNorm.isSignificant(t)) {
                if (word != null) {
                    return null; // two words: a whole author name already matches as one (tier A)
                }
                word = t;
            }
        }
        return word == null || TextNorm.isNumber(word) ? null : word;
    }

    /**
     * The request names an author ("кинг", "булгаков"): its one word ({@link #authorWord}) is a word of the author
     * itself in most of what was found that covers it — the works counted by the catalogs that carry them, so a
     * popular title outweighs a name ("гарри": the Harry Potter books before Гарри Гаррисон's) — in at least
     * {@link #AUTHOR_WORKS} works, from {@link #AUTHOR_CATALOGS} catalogs or more. The works are the groups of
     * {@code works} ({@link SearchGrouper#group}): spellings, mirrors and recordings of one book count once.
     */
    static boolean namesAuthor(List<Group> works, SearchRequest request) {
        String word = authorWord(request);
        if (word == null) {
            return false;
        }
        int found = 0;
        int all = 0;
        int author = 0;
        Set<Object> catalogs = new HashSet<>();
        for (Group g : works) {
            List<Offer> covered = new ArrayList<>();
            boolean authors = false;
            for (Offer o : g.offers) {
                if (o.match().covered) {
                    covered.add(o);
                    authors |= o.authorHas(word);
                }
            }
            if (covered.isEmpty()) {
                continue;
            }
            int sites = SearchGrouper.catalogs(covered);
            all += sites;
            if (authors) {
                found++;
                author += sites;
                for (Offer o : covered) {
                    if (o.authorHas(word)) {
                        catalogs.add(o.source == null ? o.url() : o.source.original());
                    }
                }
            }
        }
        return found >= AUTHOR_WORKS && author * 2 > all && catalogs.size() >= AUTHOR_CATALOGS;
    }

    private static boolean lacksScope(Offer o, Set<Field> scope) {
        for (Field f : scope) {
            if (o.card.has(f)) {
                return false;
            }
        }
        return true;
    }

    /** The rows in order: the shown ones, those without a genre for the genre filter, those without the scope's data. */
    /** {@code works}: the groups of {@code main} for "All" when already made, else null. */
    private static List<Row> rows(List<Offer> main, List<Offer> unknown, Input in, Provider tab, int[] hidden,
            String author, List<Group> works) {
        List<Row> out = new ArrayList<>();
        List<Row> noGenre = new ArrayList<>();
        List<Row> noScope = new ArrayList<>();
        addRows(out, noGenre, only(main, tab), in, tab, false, hidden, author, works);
        addRows(noScope, noScope, only(unknown, tab), in, tab, true, hidden, author, null);
        out.addAll(noGenre);
        out.addAll(noScope);
        return out;
    }

    private static void addRows(List<Row> out, List<Row> noGenre, List<Offer> offers, Input in, Provider tab,
            boolean unknown, int[] hidden, String author, List<Group> works) {
        if (tab == null && in.grouped) {
            List<Group> groups = works != null ? new ArrayList<>(works)
                    : SearchGrouper.group(offers, in.shownIds, in.fuzzy);
            Collections.sort(groups, SearchOrder.groups(in.sort, author));
            for (Group g : groups) {
                addRow(out, noGenre, g.representative, g, g.offers, in, unknown, hidden);
            }
        } else {
            List<Offer> sorted = new ArrayList<>(offers);
            Collections.sort(sorted, SearchOrder.offers(in.sort, author, tab != null));
            for (Offer o : sorted) {
                addRow(out, noGenre, o, null, Collections.singletonList(o), in, unknown, hidden);
            }
        }
    }

    /**
     * A work passes the genres when one of its cards has a chosen genre, whatever the sites without a genre say;
     * a work none of whose cards has a genre is kept as "no data"; a work whose genres are all others is hidden.
     */
    private static void addRow(List<Row> out, List<Row> noGenre, Offer shown, Group g, List<Offer> cards,
            Input in, boolean unknown, int[] hidden) {
        if (in.seriesOnly && !hasSeries(cards)) {
            hidden[0] += cards.size();
            return;
        }
        Set<Genre> genres = in.genres;
        boolean known = false;
        boolean pass = genres.isEmpty();
        for (int i = 0; !pass && i < cards.size(); i++) {
            Set<Genre> own = cards.get(i).genres;
            known |= !own.isEmpty();
            pass = !Collections.disjoint(own, genres);
        }
        if (pass) {
            out.add(new Row(shown, g, unknown));
        } else if (known) {
            hidden[0] += cards.size();
        } else {
            noGenre.add(new Row(shown, g, true));
        }
    }

    private static boolean hasSeries(List<Offer> cards) {
        for (Offer card : cards) {
            if (!card.listing && card.book.hasSeries()) {
                return true;
            }
        }
        return false;
    }

    private static List<Offer> only(List<Offer> offers, Provider tab) {
        if (tab == null) {
            return offers;
        }
        List<Offer> out = new ArrayList<>();
        for (Offer o : offers) {
            if (o.source == tab) {
                out.add(o);
            }
        }
        return out;
    }

    static ChipKind kind(SearchSession.State s) {
        if (s != null && s.running) {
            return ChipKind.RUNNING;
        }
        if (s == null || s.status == null) {
            return ChipKind.STOPPED;
        }
        if (s.count > 0) {
            // the status is its last page's: an empty or failed next page leaves what it found (a failed one can
            // still be retried on its own)
            return ChipKind.FOUND;
        }
        switch (s.status) {
            case OK:
                return s.count > 0 ? ChipKind.FOUND : ChipKind.EMPTY;
            case TIMEOUT:
                return ChipKind.TIMEOUT;
            case BLOCKED:
                return ChipKind.BLOCKED;
            case RATE_LIMITED:
                return ChipKind.RATE_LIMITED;
            case ERROR:
                return ChipKind.ERROR;
            default:
                return ChipKind.EMPTY;
        }
    }

    private static Empty empty(Input in, List<Row> rows, Pass pass, Chip tab, int hidden, boolean waiting) {
        if (!rows.isEmpty()) {
            return Empty.NONE;
        }
        if (!in.searched) {
            return Empty.START;
        }
        if (in.sources.isEmpty()) {
            return Empty.NO_SOURCES;
        }
        if (tab != null && tab.kind == ChipKind.FOUND && hidden > 0) {
            return Empty.SCOPE_HID_ALL; // the site found cards, the scope or the genres hide them all
        }
        if (tab != null) {
            switch (tab.kind) {
                case RUNNING:
                    return Empty.TAB_SEARCHING;
                case TIMEOUT:
                case ERROR:
                case BLOCKED:
                case RATE_LIMITED:
                case STOPPED:
                    return Empty.TAB_FAILED;
                default:
                    return Empty.TAB_NOTHING;
            }
        }
        if (hidden > 0 && pass != Pass.RUNNING) {
            return Empty.SCOPE_HID_ALL;
        }
        if (waiting && pass != Pass.RUNNING) {
            return Empty.WAITING; // nothing yet, but the slow ones may still bring something
        }
        switch (pass) {
            case RUNNING:
                return Empty.SEARCHING;
            case FAILED:
                return Empty.ALL_FAILED;
            case PARTIAL:
                return Empty.NOTHING_SOME_FAILED;
            default:
                return Empty.NOTHING;
        }
    }
}
