package com.fanok.audiobooks.source;

import static com.fanok.audiobooks.source.Json.arrayOf;
import static com.fanok.audiobooks.source.Json.string;

import com.fanok.audiobooks.BookRemovedException;
import com.fanok.audiobooks.FragmentOnlyException;
import com.fanok.audiobooks.model.OtherSourceModel;
import com.fanok.audiobooks.net.JsonPage;
import com.fanok.audiobooks.net.SiteHttp;
import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.ComentsPOJO;
import com.fanok.audiobooks.pojo.ContentParentPOJO;
import com.fanok.audiobooks.pojo.DescriptionPOJO;
import com.fanok.audiobooks.pojo.GenrePOJO;
import com.fanok.audiobooks.pojo.OtherArtistPOJO;
import com.fanok.audiobooks.pojo.SeriesPOJO;
import com.fanok.audiobooks.pojo.SubComentsPOJO;
import com.fanok.audiobooks.search.ListingFilters;
import com.fanok.audiobooks.search.ProviderPage;
import com.fanok.audiobooks.search.SearchUrls;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import io.reactivex.functions.BooleanSupplier;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;

import org.jsoup.nodes.Document;

/**
 * lis10book.com (probed live, 2026-10-31): every HTML page answers 200 with a Turnstile guard, so the app reads only
 * the site's open JSON API (no cookies, no Referer) and an HTML answer is an error. The API URLs are the app's listing
 * URLs; a book is its public page {@code /audio/<slug>/}, which {@link #fetch} reads as {@code /api/books/<slug>}.
 * <ul>
 * <li>books {@code /api/books?audio=full} ({@code audio=full} leaves out the books only premium donors hear),
 * {@code &genre=<slug>}, {@code &q=<words>} (a substring of the title only): {@code {items, total, page, limit}},
 * paged with {@code page=N}, 24 cards ({@code limit} takes up to 48).</li>
 * <li>the header's suggestions {@code /api/search?q=<words>&limit=L} match any author and title words, best first:
 * {@code {query, items, total}}, a card being {@code slug, title, authorName, hasCover, coverPath}; at most 24 in one
 * page ({@code page} ignored, {@code total} a fake 1000), premium-only books among them ({@code audio} ignored).</li>
 * <li>sorts {@code sort=popular} (views), {@code rating} (livelib), {@code duration} (longest first), else newest; the
 * same on an author {@code /api/authors/<slug>} and a reader {@code /api/narrators/<slug>} (cards under
 * {@code books}). No periods. {@code dur=short|medium|long}: under 3 h, 3 to 10 h, 10 h and more.</li>
 * <li>a series {@code /api/series/<slug>} is one page, by position ({@code sort} and {@code audio} ignored).</li>
 * <li>genres {@code /api/genres} (a list); authors {@code /api/authors} and readers {@code /api/narrators} by book
 * count, 60 a page ({@code totalPages} says 1: the pages follow from {@code total}); their search {@code ?q=}.</li>
 * <li>book {@code /api/books/<slug>}: people, genres, series with their books, other narrations; similar books
 * {@code /similar}; comments {@code /comments?limit=L&offset=O}, newest first, replies nested. Chapters
 * {@code /api/p/<slug>}: an MP3 each on s1.fantbox.net or s2.knizhin.net, which answer 403 unless the Referer is on
 * the site: the default one, the book page, is (both hosts belong to other sites too, so they are no {@link #hosts}).
 * A book whose {@code donorTier} is "fragment" has a blocked playlist.</li>
 * </ul>
 * The engine of knizhin.net and audio-lib.club too ({@link Knizhin}, {@link AudioLib}): what a site differs in is
 * data, its {@link Site}.
 */
public class Lis10book implements SourceParser {

    public static final String SERVER = "https://lis10book.com";
    public static final String INDEX = SERVER + "/api/books?audio=full";
    public static final String GENRES = SERVER + "/api/genres";
    public static final String AUTHORS = SERVER + "/api/authors";
    public static final String READERS = SERVER + "/api/narrators";
    /** The header's suggestions: what a book search that finds nothing shows ({@link #fetch}). */
    public static final String SUGGESTIONS = SERVER + "/api/search?q=";

    /** The most cards a page of the books API holds: the other-source lookup reads one page. */
    static final int MAX_LIMIT = 48;
    /** The most suggestions the site gives. */
    static final int SUGGESTIONS_LIMIT = 24;
    /** Comments asked for at once. */
    static final int COMMENTS_PAGE = 50;
    /** Bound of the comment pages read for one book. */
    static final int MAX_COMMENT_PAGES = 20;
    /** How long the book waits for its optional similar books. */
    private static final int SIMILAR_TIMEOUT_MS = 5_000;
    /** Where {@link #fetch} puts a book's similar books into its record. */
    static final String SIMILAR = "similar";
    /** Durations of the server's {@code dur} buckets, in minutes. */
    private static final int SHORT_BELOW = 180;
    private static final int LONG_FROM = 600;

    private static final List<Sort.Entry> MENU = Sort.menu(Sort.NEW, Sort.POPULAR, Sort.RATING, Sort.DURATION);
    private static final Pattern PERSON_BOOKS = Pattern.compile("^/api/(authors|narrators)/[^/]+$");
    private static final Pattern DATE = Pattern.compile("^(\\d{4})-(\\d{2})-(\\d{2})");

    /**
     * What a site on this engine differs in: its server, the path of its book pages, the folder of the covers its
     * records name ({@code coverPath}) or of its covers by slug ({@link #slugCovers}), and whether its books API
     * searches titles ({@code q}) or ignores it.
     */
    public static final class Site {
        final String server;
        final String index;
        final String suggestions;
        final String bookPath;
        final String covers;
        final Pattern book;
        boolean titleSearch = true;
        boolean slugCovers;

        /** {@code bookPath} is "/audio/" or the like; {@code covers} ends with a slash. */
        public Site(String server, String bookPath, String covers) {
            this.server = server;
            this.index = server + "/api/books?audio=full";
            this.suggestions = server + "/api/search?q=";
            this.bookPath = bookPath;
            this.covers = covers;
            book = Pattern.compile("^https?://(?:www\\.)?" + Pattern.quote(HttpUrl.get(server).host())
                    + Pattern.quote(bookPath) + "([^/?#]+)");
        }

        /** The books API ignores {@code q}: the book search is the suggestions ({@link Lis10book#suggested}). */
        public Site suggestionSearch() {
            titleSearch = false;
            return this;
        }

        /**
         * Every book with {@code hasCover} has its cover by its slug, {@code <covers><slug>/thumb.webp?v=2} on a card
         * and {@code full.webp?v=2} on its page, as the site's own pages build it; the records name none.
         */
        public Site slugCovers() {
            slugCovers = true;
            return this;
        }
    }

    protected final Site site;

    public Lis10book() {
        this(new Site(SERVER, "/audio/", SERVER + "/wp-content/uploads/"));
    }

    protected Lis10book(Site site) {
        this.site = site;
    }

    // ---------------------------------------------------------------- SourceParser

    /**
     * A book page is its record with its similar books added ({@link #withSimilar}), which the description shows
     * without them when that second request fails; any other URL is an API call. The first page of a book search
     * that finds nothing is the header's suggestions for its words instead ({@link #suggested}): the search takes
     * the words as one phrase of the title, so an author with the title finds nothing, the suggestions find the book.
     * A site whose books API ignores the words searches with the suggestions alone ({@link Site#suggestionSearch}).
     */
    @Override
    public Document fetch(String url) throws IOException {
        Matcher book = site.book.matcher(url);
        if (!book.find()) {
            JsonPage page = SiteHttp.getJson(url);
            if (url.startsWith(site.suggestions)) {
                return suggested(page);
            }
            String suggestions = suggestionsUrl(url, page);
            if (suggestions == null) {
                return page;
            }
            try {
                return suggested(SiteHttp.getJson(suggestions));
            } catch (IOException | RuntimeException noSuggestions) {
                return page;
            }
        }
        String record = site.server + "/api/books/" + book.group(1);
        JsonPage page = SiteHttp.getJson(record);
        // optional: a short wait; a failure of any kind (a challenge too) only drops the similar books, and a 429 of
        // theirs holds up no playlist (SiteHttp.optionalJson)
        try {
            withSimilar(page, SiteHttp.optionalJson(SiteHttp.connect(record + "/similar").timeout(SIMILAR_TIMEOUT_MS)));
        } catch (IOException | RuntimeException noSimilar) {
            // the book without its similar books
        }
        return page;
    }

    @Override
    public ProviderPage<BookPOJO> listing(Document page, String url, int pageNo) {
        return parseListing(page);
    }

    @Override
    public String pageUrl(String url, int page) {
        return ListingFilters.withParam(url, "page", String.valueOf(page));
    }

    /** The index, a genre, an author and a reader re-sort on the server; a series does not, and a search gets no menu. */
    @Override
    public List<Sort.Entry> sorts(String url) {
        return sortable(url) ? MENU : Collections.<Sort.Entry>emptyList();
    }

    @Override
    public String sortUrl(Sort sort, String listingUrl) {
        String value = sortValue(sort);
        return value == null ? null : withSort(site.index, value);
    }

    /** The books of a genre, an author or a reader without sort and page: the server ranks each of them itself. */
    @Override
    public String genreOf(String url) {
        return sortable(url) && !isIndex(url) ? withSort(url, "") : null;
    }

    @Override
    public String inGenre(String siteWide, String genre) {
        String sort = HttpUrl.get(siteWide).queryParameter("sort");
        return withSort(genre, sort == null ? "" : sort);
    }

    /**
     * The server's duration bucket that holds the whole range ({@code dur}), so its cards are only those that may
     * match; none for a range across buckets.
     */
    @Override
    public String withDuration(String url, ListingFilters.Duration duration) {
        if (!sortable(url)) {
            return url;
        }
        String bucket = bucket(duration);
        HttpUrl.Builder builder = HttpUrl.get(url).newBuilder();
        return (bucket == null ? builder.removeAllQueryParameters("dur") : builder.setQueryParameter("dur", bucket))
                .build().toString();
    }

    /** The suggestions that make a search of a {@link Site#suggestionSearch} site have no durations. */
    @Override
    public boolean listsDuration(String url) {
        return !url.startsWith(site.suggestions);
    }

    @Override
    public ProviderPage<GenrePOJO> genres(Document page, String url, int pageNo) {
        return ProviderPage.of(parseGenres(page), false);
    }

    @Override
    public ProviderPage<GenrePOJO> people(Document page, String url, int pageNo, boolean performers) {
        return parsePeople(page, performers);
    }

    @Override
    public String searchUrl(SearchUrls.Category category, String query, int page) {
        String base;
        switch (category) {
            case BOOKS:
                if (!site.titleSearch) {
                    return suggestionsUrl(query) + "&page=" + page;
                }
                base = site.index + "&q=";
                break;
            case AUTHORS: base = site.server + "/api/authors?q="; break;
            default: base = site.server + "/api/narrators?q="; break;
        }
        return base + SearchUrls.enc(query) + "&page=" + page;
    }

    @Override
    public ProviderPage<GenrePOJO> searchPeople(Document page, int pageNo, boolean performers) {
        return parsePeople(page, performers);
    }

    @Override
    public DescriptionPOJO description(Document page, String bookUrl) {
        return parseDescription(page);
    }

    @Override
    public ArrayList<BookPOJO> recommendations(Document page, String bookUrl) {
        return parseRecommendations(page);
    }

    /** The playlist of the book; a book kept for premium donors (a fragment here) is a {@link FragmentOnlyException}. */
    @Override
    public ArrayList<AudioPOJO> tracks(Document page, String base) throws IOException {
        JsonObject book = object(page);
        String slug = string(book, "slug");
        if ("fragment".equals(string(book, "donorTier"))) {
            throw new FragmentOnlyException(bookUrl(slug));
        }
        return parseTracks(SiteHttp.getJson(site.server + "/api/p/" + slug), bookUrl(slug));
    }

    @Override
    public ArrayList<SeriesPOJO> series(Document page, String bookUrl) {
        return parseSeries(page);
    }

    /** All pages of the comments API, newest first as the site lists them. */
    @Override
    public ArrayList<ComentsPOJO> comments(String bookUrl, BooleanSupplier cancelled) throws Exception {
        ArrayList<ComentsPOJO> all = new ArrayList<>();
        Matcher book = site.book.matcher(bookUrl);
        if (!book.find()) {
            return all;
        }
        String comments = site.server + "/api/books/" + book.group(1) + "/comments?limit=" + COMMENTS_PAGE + "&offset=";
        int offset = 0;
        for (int no = 0; no < MAX_COMMENT_PAGES && !cancelled.getAsBoolean(); no++) {
            Document page = fetch(comments + offset);
            all.addAll(parseComments(page));
            JsonObject answer = object(page);
            int read = arrayOf(answer, "comments").size();
            if (read == 0 || !flag(answer, "hasMore")) {
                break;
            }
            offset += read;
        }
        return all;
    }

    @Override
    public boolean findsOtherReaders() {
        return true;
    }

    /** The book record lists its other narrations itself ({@link #parseDescription}): no search of its own. */
    @Override
    public boolean probesOtherReaders() {
        return false;
    }

    @Override
    public ArrayList<OtherArtistPOJO> otherReaders(String bookUrl, String title, String author, String reader)
            throws IOException {
        return parseOtherReaders(fetch(bookUrl));
    }

    /** The title alone: the site searches titles only, and a name added to them finds nothing. */
    @Override
    public String otherSourceTerms(BookPOJO book) {
        return OtherSourceModel.query(book.getName());
    }

    /** The search with the most cards a page holds: the lookup reads one page (the suggestions have their limit). */
    @Override
    public String otherSourceSearchUrl(String terms, int page) {
        String search = searchUrl(SearchUrls.Category.BOOKS, terms, page);
        return site.titleSearch ? search + "&limit=" + MAX_LIMIT : search;
    }

    // ---------------------------------------------------------------- URLs

    /** The public page of the book {@code slug}: what the app stores, shows and deep-links. */
    public String bookUrl(String slug) {
        return site.server + site.bookPath + slug + "/";
    }

    private String genreUrl(String slug) {
        return site.index + "&genre=" + slug;
    }

    /** The books of the author or reader {@code slug} ({@code kind} "authors" or "narrators"); "" without one. */
    private String personUrl(String kind, String slug) {
        return slug.isEmpty() ? "" : site.server + "/api/" + kind + "/" + slug + "?audio=full";
    }

    /** The header's suggestions for {@code words}, as many as the site gives. */
    private String suggestionsUrl(String words) {
        return site.suggestions + SearchUrls.enc(words) + "&limit=" + SUGGESTIONS_LIMIT;
    }

    /**
     * The header's suggestions for the words of {@code url}, the first page of the book search as {@link #searchUrl}
     * builds it, when its {@code page} found nothing; null for any other URL (a later page, the other-source lookup's
     * search, a listing) or a page with cards.
     */
    String suggestionsUrl(String url, Document page) {
        HttpUrl parsed = HttpUrl.parse(url);
        String words = parsed == null ? null : parsed.queryParameter("q");
        if (words == null || !url.equals(searchUrl(SearchUrls.Category.BOOKS, words, 1))
                || arrayOf(object(page), "items").size() > 0) {
            return null;
        }
        return suggestionsUrl(words);
    }

    /** {@code /api/books} (not a search), an author's or a reader's books. */
    private static boolean sortable(String url) {
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) {
            return false;
        }
        String path = parsed.encodedPath();
        return path.equals("/api/books") ? parsed.queryParameter("q") == null : PERSON_BOOKS.matcher(path).matches();
    }

    private static boolean isIndex(String url) {
        HttpUrl parsed = HttpUrl.get(url);
        return parsed.encodedPath().equals("/api/books") && parsed.queryParameter("genre") == null;
    }

    /** {@code url} from its first page in the sort {@code value} ("" for the newest first, the default). */
    private static String withSort(String url, String value) {
        HttpUrl.Builder builder = HttpUrl.get(url).newBuilder().removeAllQueryParameters("page");
        return (value.isEmpty() ? builder.removeAllQueryParameters("sort") : builder.setQueryParameter("sort", value))
                .build().toString();
    }

    private static String sortValue(Sort sort) {
        switch (sort) {
            case NEW: return "";
            case POPULAR: return "popular";
            case RATING: return "rating";
            case DURATION: return "duration";
            default: return null;
        }
    }

    /** The {@code dur} bucket holding all of {@code duration}; null when none does. */
    static String bucket(ListingFilters.Duration duration) {
        if (duration.isAny()) {
            return null;
        }
        boolean bounded = !duration.isUnbounded();
        if (bounded && duration.toMinutes <= SHORT_BELOW) {
            return "short";
        }
        if (bounded && duration.fromMinutes >= SHORT_BELOW && duration.toMinutes <= LONG_FROM) {
            return "medium";
        }
        return duration.fromMinutes >= LONG_FROM ? "long" : null;
    }

    // ---------------------------------------------------------------- listings

    /** Index, sorts, genre, search, an author's, a reader's or a series' books. */
    public ProviderPage<BookPOJO> parseListing(Document page) {
        JsonObject root = object(page);
        JsonElement books = root.get("books");
        JsonObject list = books != null && books.isJsonObject() ? books.getAsJsonObject() : root;
        return ProviderPage.of(cards(objects(list, "items")), hasMore(list), arrayOf(list, "items").size());
    }

    /**
     * The header's suggestions as the only page of a search: those whose title and author hold every word asked for
     * (the site fills its list with anything close), each card's {@code authorName} as its author (without a link),
     * the fake total replaced by the number of cards. Their cards have no readers and no durations.
     */
    static JsonPage suggested(JsonPage suggestions) {
        JsonObject root = object(suggestions);
        String asked = HttpUrl.get(suggestions.location()).queryParameter("q");
        JsonArray kept = new JsonArray();
        for (JsonObject item : objects(root, "items")) {
            String card = folded(string(item, "title") + " " + string(item, "authorName"));
            if (holdsAll(card, asked == null ? "" : asked)) {
                JsonObject author = new JsonObject();
                author.addProperty("name", string(item, "authorName"));
                JsonArray authors = new JsonArray();
                authors.add(author);
                item.add("authors", authors);
                kept.add(item);
            }
        }
        root.add("items", kept);
        root.addProperty("page", 1);
        root.addProperty("limit", kept.size());
        root.addProperty("total", kept.size());
        return suggestions;
    }

    /** True when {@code text} (folded) holds each word of {@code query}. */
    private static boolean holdsAll(String text, String query) {
        for (String word : folded(query).split("[^\\p{L}\\p{N}]+")) {
            if (!text.contains(word)) {
                return false;
            }
        }
        return true;
    }

    /** Lower case with ё as е: how the words asked for and those of a card compare. */
    private static String folded(String s) {
        return s.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    /** Page times page size below the total: the {@code totalPages} of the people indexes is wrong. */
    private static boolean hasMore(JsonObject list) {
        return (long) number(list, "page") * number(list, "limit") < number(list, "total");
    }

    private ArrayList<BookPOJO> cards(List<JsonObject> items) {
        ArrayList<BookPOJO> books = new ArrayList<>();
        for (JsonObject item : items) {
            BookPOJO book = card(item);
            if (!book.isNull()) {
                books.add(book);
            }
        }
        return books;
    }

    private BookPOJO card(JsonObject o) {
        BookPOJO book = new BookPOJO();
        String slug = string(o, "slug");
        if (!slug.isEmpty()) {
            book.setUrl(bookUrl(slug));
        }
        book.setName(string(o, "title"));
        book.setPhoto(cover(o));
        book.setAutor(names(o, "authors"));
        book.setUrlAutor(personUrl("authors", slugOf(first(o, "authors"))));
        book.setArtist(names(o, "narrators"));
        book.setUrlArtist(personUrl("narrators", slugOf(first(o, "narrators"))));
        book.setTime(time(o.get("totalDurationSec")));
        if (stars(o) > 0) {
            book.setReting(string(o, "uknigRating"));
        }
        return book;
    }

    /**
     * The list of {@code /api/genres}, with each genre's book count; a genre counted with no book at all lists
     * nothing (knizhin.net keeps such genres), so it is left out.
     */
    public ArrayList<GenrePOJO> parseGenres(Document page) {
        JsonElement root = JsonPage.of(page);
        if (!root.isJsonArray()) {
            throw new IllegalStateException("not a genre list: " + page.location());
        }
        ArrayList<GenrePOJO> genres = new ArrayList<>();
        for (JsonElement item : root.getAsJsonArray()) {
            JsonObject o = item.isJsonObject() ? item.getAsJsonObject() : new JsonObject();
            String name = string(o, "name");
            String slug = string(o, "slug");
            if (name.isEmpty() || slug.isEmpty()) {
                continue;
            }
            JsonElement count = o.get("_count");
            boolean counted = count != null && count.isJsonObject() && count.getAsJsonObject().has("books");
            int books = counted ? number(count.getAsJsonObject(), "books") : 0;
            if (counted && books == 0) {
                continue;
            }
            GenrePOJO genre = new GenrePOJO(name, genreUrl(slug));
            genre.setReting(books);
            genres.add(genre);
        }
        return genres;
    }

    /** A page of the authors or readers index or of their search: name, books and the book count. */
    public ProviderPage<GenrePOJO> parsePeople(Document page, boolean performers) {
        JsonObject root = object(page);
        ArrayList<GenrePOJO> people = new ArrayList<>();
        for (JsonObject o : objects(root, "items")) {
            String name = string(o, "name");
            String url = personUrl(performers ? "narrators" : "authors", string(o, "slug"));
            if (!name.isEmpty() && !url.isEmpty()) {
                GenrePOJO person = new GenrePOJO(name, url);
                person.setReting(number(o, "count"));
                people.add(person);
            }
        }
        return ProviderPage.of(people, hasMore(root), arrayOf(root, "items").size());
    }

    // ---------------------------------------------------------------- book

    /** The book record: the first genre and series, all authors and readers, the other narrations. */
    public DescriptionPOJO parseDescription(Document page) {
        JsonObject o = object(page);
        DescriptionPOJO d = new DescriptionPOJO();
        d.setTitle(string(o, "title"));
        d.setPoster(cover(o, "full"));
        d.setAutor(names(o, "authors"));
        d.setAutorUrl(personUrl("authors", slugOf(first(o, "authors"))));
        d.setArtist(names(o, "narrators"));
        d.setArtistUrl(personUrl("narrators", slugOf(first(o, "narrators"))));
        JsonObject genre = first(o, "genres");
        if (genre != null) {
            d.setGenre(string(genre, "name"));
            d.setGenreUrl(genreUrl(string(genre, "slug")));
        }
        JsonObject series = first(o, "series");
        if (series != null) {
            d.setSeries(string(series, "title"));
            d.setSeriesUrl(site.server + "/api/series/" + string(series, "slug"));
        }
        d.setTime(time(o.get("totalDurationSec")));
        double stars = stars(o);
        d.setReiting(stars > 0 ? BookPOJO.formatRating((float) stars, string(o, "uknigRatingsCount")) : "");
        d.setDescription(Html.paragraphs(string(o, "description")));
        ArrayList<OtherArtistPOJO> others = parseOtherReaders(page);
        d.setOtherReader(!others.isEmpty());
        if (!others.isEmpty()) {
            d.setOtherReaders(others);
        }
        return d;
    }

    /** {@code book} (a record) with the items of {@code similar} under {@link #SIMILAR}. */
    static JsonPage withSimilar(JsonPage book, Document similar) {
        object(book).add(SIMILAR, arrayOf(object(similar), "items"));
        return book;
    }

    /** The similar books {@link #fetch} added to the record; none when it could not. */
    public ArrayList<BookPOJO> parseRecommendations(Document page) {
        return cards(objects(object(page), SIMILAR));
    }

    /** The books of the book's first series, with their numbers, in the site's order. */
    public ArrayList<SeriesPOJO> parseSeries(Document page) {
        JsonObject o = object(page);
        String slug = slugOf(first(o, "series"));
        ArrayList<SeriesPOJO> out = new ArrayList<>();
        for (JsonObject group : objects(o, "seriesGroups")) {
            if (slug.isEmpty() || !slug.equals(string(group, "slug"))) {
                continue;
            }
            for (JsonObject b : objects(group, "books")) {
                if (string(b, "slug").isEmpty() || string(b, "title").isEmpty()) {
                    continue;
                }
                SeriesPOJO item = new SeriesPOJO();
                item.setUrl(bookUrl(string(b, "slug")));
                item.setName(string(b, "title"));
                item.setNumber(string(b, "seriesPosition"));
                item.setPhoto(cover(b));
                out.add(item);
            }
        }
        return out;
    }

    /** The other narrations of the record that play in full. */
    public ArrayList<OtherArtistPOJO> parseOtherReaders(Document page) {
        ArrayList<OtherArtistPOJO> out = new ArrayList<>();
        for (JsonObject alt : objects(object(page), "altNarrations")) {
            if (string(alt, "slug").isEmpty() || flag(alt, "fragment")) {
                continue;
            }
            OtherArtistPOJO pojo = new OtherArtistPOJO();
            pojo.setName("Исполнитель " + names(alt, "narrators"));
            pojo.setUrl(bookUrl(string(alt, "slug")));
            out.add(pojo);
        }
        return out;
    }

    /**
     * The playlist of {@code bookUrl}: an MP3 per chapter, without durations. A playlist the site blocks (premium
     * only) is a {@link BookRemovedException}, one it cuts to a fragment a {@link FragmentOnlyException} carrying it.
     */
    public static ArrayList<AudioPOJO> parseTracks(Document playlist, String bookUrl) {
        JsonObject o = object(playlist);
        if (flag(o, "blocked")) {
            throw new BookRemovedException(bookUrl);
        }
        Players.Chapters chapters = new Players.Chapters(string(o, "title"), bookUrl);
        boolean fragment = flag(o, "fragment");
        if (!fragment || o.has("chapters") && o.get("chapters").isJsonArray()) { // a fragment without its list is one
            chapters.each(arrayOf(o, "chapters"), item -> {
                JsonObject c = item.getAsJsonObject();
                return chapters.chapter(string(c, "title"), string(c, "src"), Json.seconds(c.get("durationSec")));
            });
        }
        if (fragment) {
            throw new FragmentOnlyException(bookUrl, chapters.isEmpty() ? null : chapters.done(bookUrl));
        }
        return chapters.done(bookUrl);
    }

    /** One page of the comments API; replies of any depth join their thread, naming whom they answer. */
    public static ArrayList<ComentsPOJO> parseComments(Document page) {
        ArrayList<ComentsPOJO> out = new ArrayList<>();
        for (JsonObject c : objects(object(page), "comments")) {
            ComentsPOJO comment = new ComentsPOJO();
            fill(comment, c);
            addReplies(comment, c, comment.getName());
            if (!comment.isEmty()) {
                out.add(comment);
            }
        }
        return out;
    }

    private static void addReplies(ComentsPOJO thread, JsonObject parent, String parentName) {
        for (JsonObject r : objects(parent, "replies")) {
            SubComentsPOJO reply = new SubComentsPOJO();
            fill(reply, r);
            reply.setParentName(parentName);
            if (!reply.isEmty()) {
                thread.setChildComents(reply);
            }
            addReplies(thread, r, reply.getName());
        }
    }

    private static void fill(ContentParentPOJO pojo, JsonObject c) {
        pojo.setName(string(c, "authorName"));
        Matcher date = DATE.matcher(string(c, "createdAt"));
        pojo.setDate(date.find() ? date.group(3) + "." + date.group(2) + "." + date.group(1) : "");
        pojo.setText(string(c, "body"));
        int votes = number(c, "upvotes") - number(c, "downvotes");
        pojo.setReting(votes == 0 ? "" : votes > 0 ? "+" + votes : String.valueOf(votes));
    }

    // ---------------------------------------------------------------- JSON fields

    private static JsonObject object(Document page) {
        JsonElement json = JsonPage.of(page);
        if (!json.isJsonObject()) {
            throw new IllegalStateException("JSON is not an object: " + page.location());
        }
        return json.getAsJsonObject();
    }

    /** The objects of the list under {@code key}; none when it is absent. */
    private static List<JsonObject> objects(JsonObject o, String key) {
        List<JsonObject> out = new ArrayList<>();
        JsonElement list = o.get(key);
        if (list != null && list.isJsonArray()) {
            for (JsonElement item : list.getAsJsonArray()) {
                if (item.isJsonObject()) {
                    out.add(item.getAsJsonObject());
                }
            }
        }
        return out;
    }

    private static JsonObject first(JsonObject o, String key) {
        List<JsonObject> all = objects(o, key);
        return all.isEmpty() ? null : all.get(0);
    }

    private static String slugOf(JsonObject o) {
        return o == null ? "" : string(o, "slug");
    }

    /** The names of the people under {@code key}, comma-separated. */
    private static String names(JsonObject o, String key) {
        StringBuilder out = new StringBuilder();
        for (JsonObject person : objects(o, key)) {
            String name = string(person, "name");
            if (!name.isEmpty()) {
                out.append(out.length() == 0 ? "" : ", ").append(name);
            }
        }
        return out.toString();
    }

    /**
     * The cover the record names ({@code coverPath}); a record without one whose cover has a {@code coverHash} has it
     * as {@code covers/<playlistId>.jpg}, where lis10book.com keeps the covers of its recent books (knizhin.net's own
     * copies answer 410). Cards name neither on knizhin.net, so they have none. A {@link Site#slugCovers} site has the
     * cover of its slug in {@code size} ("thumb" or "full") instead.
     */
    private String cover(JsonObject o) {
        return cover(o, "thumb");
    }

    private String cover(JsonObject o, String size) {
        if (site.slugCovers) {
            String slug = string(o, "slug");
            return flag(o, "hasCover") && !slug.isEmpty() ? site.covers + slug + "/" + size + ".webp?v=2" : "";
        }
        String path = string(o, "coverPath");
        int playlist = number(o, "playlistId");
        if (path.isEmpty() && !string(o, "coverHash").isEmpty() && playlist > 0) {
            path = "covers/" + playlist + ".jpg";
        }
        return flag(o, "hasCover") && !path.isEmpty() ? site.covers + path : "";
    }

    /** H:MM:SS of a number of seconds; "" for none. */
    private static String time(JsonElement seconds) {
        int s = Json.seconds(seconds);
        return s == 0 ? "" : String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }

    /** The 5-star rating the site shows (imported from uknig); 0 when unrated. */
    private static double stars(JsonObject o) {
        JsonElement e = o.get("uknigRating");
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : 0;
    }

    private static int number(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsInt() : 0;
    }

    private static boolean flag(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsBoolean();
    }
}
