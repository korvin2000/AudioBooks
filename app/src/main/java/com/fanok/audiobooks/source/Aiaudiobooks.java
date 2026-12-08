package com.fanok.audiobooks.source;

import static com.fanok.audiobooks.source.Json.arrayOf;
import static com.fanok.audiobooks.source.Json.string;

import com.fanok.audiobooks.BookRemovedException;
import com.fanok.audiobooks.BookUnavailableException;
import com.fanok.audiobooks.model.OtherSourceModel;
import com.fanok.audiobooks.net.JsonPage;
import com.fanok.audiobooks.net.SiteHttp;
import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.DescriptionPOJO;
import com.fanok.audiobooks.pojo.GenrePOJO;
import com.fanok.audiobooks.search.ProviderPage;
import com.fanok.audiobooks.search.SearchUrls;
import com.fanok.audiobooks.source.Players.Chapters;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * aiaudiobooks.org (probed live, 2026-12-08): ~7500 books voiced by a neural TTS («Озвучено нейросетью», F5-TTS),
 * mostly non-fiction, politics, philosophy, history and classics. A static Astro site on nginx: plain GETs, no wall,
 * cookies or Referer.
 * <ul>
 * <li>listings: the catalog {@link #INDEX} (newest first) and its sorts {@code /catalog/sort/<key>/}, a genre
 * {@code /genres/<slug>/} (no sorts: {@code /genres/x/sort/…} is a 404), 60 cards a page, {@code …/page/N/}; an author
 * {@code /authors/<slug>/} lists all their books on one page. No popularity, rating, comments, readers or series.</li>
 * <li>people: the authors index {@link #AUTHORS}, 120 a page, alphabetical.</li>
 * <li>search: the site searches on the client over {@code /search-index.json} (1.7 MB, {@code max-age=3600}):
 * {@code {"authors":[{slug,name,count}], "books":[{id,title,author,coauthors}]}}, the numbers indexes into
 * {@code authors}. {@link #searchUrl} is a synthetic URL on the site ({@code /search-index.json?q=…&page=N}, for
 * authors {@code ?in=authors&q=…&page=N}); {@link #fetch} of it reads the index at most once an hour ({@link #held})
 * and answers the page's slice ({@link #find}) as a JSON page.</li>
 * <li>book {@code /book/<id>/} (an unknown id is a 404): chapters are {@code button.chapter-item[data-audio-url]},
 * MP3s {@code /media/books/<id>/NN.mp3} with ranges and no Referer check.</li>
 * </ul>
 */
public final class Aiaudiobooks implements SourceParser {

    public static final String SERVER = "https://aiaudiobooks.org";
    public static final String INDEX = SERVER + "/catalog/";
    public static final String GENRES = SERVER + "/genres/";
    public static final String AUTHORS = SERVER + "/authors/";
    /** No readers: every book has the same AI voice. */
    public static final String READERS = null;
    /** The site's own search data; the search URLs carry the query on it. */
    static final String SEARCH_INDEX = SERVER + "/search-index.json";
    /** What marks an author search among the search URLs. */
    private static final String AUTHORS_FOUND = "?in=authors";

    /** Hits on one page of a search. */
    static final int PAGE_SIZE = 60;
    /** How long a read index is used: the site's {@code Cache-Control: max-age}. */
    static final long INDEX_MAX_AGE_MS = 3_600_000L;
    /** After a failed refresh the held index serves this long before the next try. */
    static final long RETRY_MS = 300_000L;

    private static final Logger LOG = Logger.getLogger("parsers");
    private static final List<Sort.Entry> MENU =
            Sort.menu(Sort.NEW, Sort.YEARS, Sort.DURATION, Sort.TITLE, Sort.AUTHOR);
    private static final Pattern PAGE = Pattern.compile("page/\\d+/$");
    private static final Pattern QUERY = Pattern.compile("[?&]q=([^&]*)");
    private static final Pattern SEARCH_PAGE = Pattern.compile("[?&]page=(\\d+)");
    private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{Nd}]+");
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    /** Facts of the book page shown elsewhere on the screen (author, genre, time, voice) or saying nothing. */
    private static final List<String> SHOWN_FACTS =
            Arrays.asList("Автор", "Авторы", "Жанр", "Жанры", "Длительность", "Части", "Голос", "Форматы");

    /** The search index read last and when; replaced once it is an hour old. */
    private volatile Held held;

    // ---------------------------------------------------------------- SourceParser

    /** A page of the site, or a search answered from the held search index. */
    @Override
    public Document fetch(String url) throws IOException {
        if (!url.startsWith(SEARCH_INDEX + "?")) {
            return SiteHttp.get(url);
        }
        return JsonPage.parse(url, find(index(), url).toString());
    }

    /**
     * The search index: the held one while it is younger than an hour, else read afresh; a held one that is older
     * still serves when the site does not answer.
     */
    synchronized JsonObject index() throws IOException {
        Held h = held;
        long now = System.currentTimeMillis();
        if (h != null && now - h.at < INDEX_MAX_AGE_MS) {
            return h.index;
        }
        try {
            JsonElement json = JsonPage.of(SiteHttp.getJson(SEARCH_INDEX));
            if (!json.isJsonObject()) {
                throw new IOException("aiaudiobooks: the search index is no object");
            }
            held = new Held(now, json.getAsJsonObject());
            return held.index;
        } catch (IOException e) {
            if (h == null) {
                throw e;
            }
            LOG.warning("aiaudiobooks: an old search index serves, the new one failed: " + e);
            held = new Held(now - INDEX_MAX_AGE_MS + RETRY_MS, h.index); // the next searches do not wait on it again
            return h.index;
        }
    }

    @Override
    public ProviderPage<BookPOJO> listing(Document page, String url, int pageNo) {
        return parseListing(page);
    }

    /** {@code …/page/N/} in place of the one there; page 1 is the listing itself. */
    @Override
    public String pageUrl(String url, int page) {
        String base = PAGE.matcher(url).replaceFirst("");
        if (!base.endsWith("/")) {
            base += "/";
        }
        return page <= 1 ? base : base + "page/" + page + "/";
    }

    /** The catalog and its sorts; a genre or an author has one order, the site's. */
    @Override
    public List<Sort.Entry> sorts(String url) {
        return url.startsWith(INDEX) ? MENU : Collections.<Sort.Entry>emptyList();
    }

    @Override
    public String sortUrl(Sort sort, String listingUrl) {
        switch (sort) {
            case NEW: return INDEX;
            case YEARS: return sorted("year-desc");
            case DURATION: return sorted("duration-desc");
            case TITLE: return sorted("title-asc");
            case AUTHOR: return sorted("author-asc");
            default: return null;
        }
    }

    static String sorted(String key) {
        return INDEX + "sort/" + key + "/";
    }

    /** The search cards come from the index, which has no durations. */
    @Override
    public boolean listsDuration(String url) {
        return !url.startsWith(SEARCH_INDEX);
    }

    @Override
    public ProviderPage<GenrePOJO> genres(Document page, String url, int pageNo) {
        return ProviderPage.of(parseGenres(page), false);
    }

    @Override
    public ProviderPage<GenrePOJO> people(Document page, String url, int pageNo, boolean performers) {
        return performers ? ProviderPage.<GenrePOJO>empty() : parsePeople(page);
    }

    /** Books and authors, searched on the device over the site's index ({@link #fetch}); no readers. */
    @Override
    public String searchUrl(SearchUrls.Category category, String query, int page) {
        switch (category) {
            case BOOKS: return SEARCH_INDEX + "?q=" + SearchUrls.enc(query) + "&page=" + page;
            case AUTHORS: return SEARCH_INDEX + AUTHORS_FOUND + "&q=" + SearchUrls.enc(query) + "&page=" + page;
            default: return null;
        }
    }

    @Override
    public ProviderPage<BookPOJO> searchResults(Document page, int pageNo) {
        return parseSearch(page);
    }

    @Override
    public ProviderPage<GenrePOJO> searchPeople(Document page, int pageNo, boolean performers) {
        return performers ? ProviderPage.<GenrePOJO>empty() : parseAuthorsFound(page);
    }

    /** Title and author: the index knows no readers, and every word searched must be in a book. */
    @Override
    public String otherSourceTerms(BookPOJO book) {
        return OtherSourceModel.query(book.getName(), book.getAutor());
    }

    @Override
    public DescriptionPOJO description(Document page, String bookUrl) {
        return parseDescription(page);
    }

    @Override
    public ArrayList<BookPOJO> recommendations(Document page, String bookUrl) {
        return parseRecommendations(page);
    }

    @Override
    public ArrayList<AudioPOJO> tracks(Document page, String base) {
        return parseTracks(page, base);
    }

    // ---------------------------------------------------------------- pure parsers: pages

    /** The catalog, a sort, a genre or an author: its cards and whether a next page is linked. */
    public static ProviderPage<BookPOJO> parseListing(Document page) {
        if (page.selectFirst(".books-grid") == null) {
            throw new IllegalStateException("aiaudiobooks: no book list on " + page.location());
        }
        Elements cards = page.select(".books-grid > .book-card");
        ArrayList<BookPOJO> books = Html.cards(cards, card -> {
            BookPOJO book = new BookPOJO();
            Element title = card.selectFirst("a.book-card-title-link");
            book.setUrl(title == null ? "" : title.absUrl("href"));
            book.setName(Html.text(title));
            book.setPhoto(Html.imgSrc(card.selectFirst("img.book-card-cover-img")));
            book.setTime(Html.text(card, ".book-card-duration"));
            Element author = card.selectFirst("a.book-card-author");
            if (author != null) {
                book.setAutor(author.hasAttr("title") ? author.attr("title").trim() : Html.text(author));
                book.setUrlAutor(author.absUrl("href"));
            }
            return book;
        });
        return ProviderPage.of(books, hasNext(page), cards.size());
    }

    /** A "Вперёд" link in the pager; a last page shows it as a disabled span. */
    static boolean hasNext(Document page) {
        for (Element a : page.select("nav.pagination a.pagination-link-nav[href]")) {
            if (a.text().contains("Вперёд")) {
                return true;
            }
        }
        return false;
    }

    /** {@code /genres/}: name, listing, the site's line on it, the number of books. */
    public static ArrayList<GenrePOJO> parseGenres(Document page) {
        return Html.rows(page.select("a.genre-card[href]"), a -> {
            String name = a.attr("data-genre-name").trim();
            GenrePOJO genre = new GenrePOJO(name.isEmpty() ? Html.text(a, ".genre-card-title") : name, a.absUrl("href"));
            String desc = Html.text(a, ".genre-card-desc");
            if (!desc.isEmpty()) {
                genre.setDescription(desc);
            }
            genre.setReting(number(a.attr("data-genre-count")));
            return genre;
        });
    }

    /** A page of the authors index: name, page, number of books. */
    public static ProviderPage<GenrePOJO> parsePeople(Document page) {
        Elements rows = page.select("a.author-card[href]");
        ArrayList<GenrePOJO> people = Html.rows(rows, a -> {
            GenrePOJO person = new GenrePOJO(Html.text(a, ".author-card-name"), a.absUrl("href"));
            person.setReting(number(Html.text(a, ".author-card-count")));
            return person;
        });
        return ProviderPage.of(people, hasNext(page), rows.size());
    }

    /**
     * The book page. Author and genre are the hero's links (all of them), the artist the «Голос» fact (the AI voice,
     * no page of its own); the description is the hero's annotation, then the other facts (year, translator, original
     * language, length of the text, date added) and the site's «Краткое содержание» unless it only repeats it.
     */
    public static DescriptionPOJO parseDescription(Document page) {
        DescriptionPOJO d = new DescriptionPOJO();
        Element h1 = page.selectFirst("h1.book-hero-title");
        d.setTitle(h1 == null ? "" : h1.ownText().trim());
        d.setPoster(Html.imgSrc(page.selectFirst("img.book-hero-cover-img")));
        d.setAutor(joined(page, "a.book-hero-author"));
        d.setAutorUrl(Html.href(page, "a.book-hero-author"));
        d.setGenre(joined(page, "a.book-hero-genre-link"));
        d.setGenreUrl(Html.href(page, "a.book-hero-genre-link"));
        StringBuilder facts = new StringBuilder();
        for (Element row : page.select("dl.book-facts-list > .book-facts-row")) {
            String name = Html.text(row, "dt");
            String value = Html.text(row, "dd");
            if (name.equals("Голос")) {
                d.setArtist(value);
            } else if (name.equals("Длительность")) {
                d.setTime(value);
            } else if (!value.isEmpty() && !SHOWN_FACTS.contains(name)) {
                facts.append(facts.length() == 0 ? "" : "\n").append(name).append(": ").append(value);
            }
        }
        String annotation = Html.ownParagraphs(page.selectFirst("p.book-hero-desc"));
        String summary = Html.paragraphs(page.selectFirst("#book-summary .summary-text"));
        StringBuilder notes = new StringBuilder(facts);
        if (!summary.isEmpty() && !summary.contains(annotation)) {
            notes.append(notes.length() == 0 ? "" : "\n\n").append("Краткое содержание\n").append(summary);
        }
        d.setNotes(notes.toString());
        d.setDescription(annotation + (annotation.isEmpty() || notes.length() == 0 ? "" : "\n\n") + notes);
        return d;
    }

    /** «Похожие аудиокниги»: title, author, cover and duration. */
    public static ArrayList<BookPOJO> parseRecommendations(Document page) {
        return Html.cards(page.select("a.book-mobile-recommendation[href]"), a -> {
            BookPOJO book = new BookPOJO();
            book.setUrl(a.absUrl("href"));
            book.setName(Html.text(a, ".book-mobile-recommendation-title"));
            book.setAutor(Html.text(a, ".book-mobile-recommendation-author"));
            book.setPhoto(Html.imgSrc(a.selectFirst("img")));
            book.setTime(Html.text(a, ".book-mobile-recommendation-duration"));
            return book;
        });
    }

    /**
     * The parts of the book, each an MP3 with its duration (none on a few books). A page without them that names a
     * takedown is a {@link BookRemovedException}; one that still offers the book in the site's Telegram bot a
     * {@link BookUnavailableException}: the site has the book, not its MP3 for now.
     */
    public static ArrayList<AudioPOJO> parseTracks(Document page, String base) {
        Element h1 = page.selectFirst("h1.book-hero-title");
        Chapters chapters = new Chapters(h1 == null ? "" : h1.ownText().trim(), base);
        for (Element item : page.select("button.chapter-item[data-audio-url]")) {
            chapters.add(chapters.chapter(item.attr("data-title").trim(), item.attr("data-audio-url"),
                    seconds(Html.text(item, ".chapter-duration"))));
        }
        if (chapters.isEmpty()) {
            if (BookRemovedException.isNotice(page.text())) {
                throw new BookRemovedException(base);
            }
            if (page.selectFirst("a[href*=/bot?start=]") != null && page.selectFirst("h1.book-hero-title") != null) {
                throw new BookUnavailableException(base);
            }
        }
        return chapters.done("aiaudiobooks " + base);
    }

    // ---------------------------------------------------------------- pure parsers: the search index

    /**
     * Page N of the search {@code searchUrl} carries ({@link #searchUrl}) over {@code index}: {@code {"found":[…],
     * "more":bool}}, a found book {@code {id,title,authors,slug}} (the names joined, the first author's slug), a found
     * author the index's own {@code {slug,name,count}}. A book is found when every word of the query starts a word of
     * its title or of its authors' names ({@link #normalize}; "тигр" finds «тигра», "кинг" not «Хокинг»): the exact
     * title first, then the titles holding all words, then the rest, each in the index's order (by title); an author
     * when every word starts a word of the name: the exact name first, then by their number of books.
     */
    public static JsonObject find(JsonObject index, String searchUrl) {
        Matcher q = QUERY.matcher(searchUrl);
        Matcher p = SEARCH_PAGE.matcher(searchUrl);
        boolean authorsWanted = searchUrl.startsWith(SEARCH_INDEX + AUTHORS_FOUND + "&");
        String query = q.find() ? normalize(decode(q.group(1))) : "";
        int page = p.find() ? Math.max(1, number(p.group(1))) : 1;
        String[] words = query.isEmpty() ? new String[0] : query.split(" ");
        JsonArray authors = arrayOf(index, "authors");
        List<List<JsonObject>> ranks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            ranks.add(new ArrayList<JsonObject>());
        }
        if (words.length > 0 && authorsWanted) {
            for (JsonElement e : authors) {
                String name = normalize(string(e.getAsJsonObject(), "name"));
                if (hasAll(name, words)) {
                    ranks.get(name.equals(query) ? 0 : 1).add(e.getAsJsonObject());
                }
            }
            Collections.sort(ranks.get(1), (a, b) -> Json.seconds(b.get("count")) - Json.seconds(a.get("count")));
        } else if (words.length > 0) {
            for (JsonElement e : arrayOf(index, "books")) {
                JsonObject book = e.getAsJsonObject();
                List<JsonObject> by = new ArrayList<>();
                addAuthor(by, authors, book.get("author"));
                JsonElement co = book.get("coauthors");
                if (co != null && co.isJsonArray()) {
                    for (JsonElement i : co.getAsJsonArray()) {
                        addAuthor(by, authors, i);
                    }
                }
                StringBuilder names = new StringBuilder();
                for (JsonObject a : by) {
                    names.append(names.length() == 0 ? "" : ", ").append(string(a, "name"));
                }
                String title = normalize(string(book, "title"));
                if (!hasAll(title + " " + normalize(names.toString()), words)) {
                    continue;
                }
                JsonObject hit = new JsonObject();
                hit.addProperty("id", string(book, "id"));
                hit.addProperty("title", string(book, "title"));
                hit.addProperty("authors", names.toString());
                hit.addProperty("slug", by.isEmpty() ? "" : string(by.get(0), "slug"));
                ranks.get(title.equals(query) ? 0 : hasAll(title, words) ? 1 : 2).add(hit);
            }
        }
        List<JsonObject> all = new ArrayList<>();
        for (List<JsonObject> rank : ranks) {
            all.addAll(rank);
        }
        JsonArray found = new JsonArray();
        int from = (page - 1) * PAGE_SIZE;
        for (int i = from; i < Math.min(all.size(), from + PAGE_SIZE); i++) {
            found.add(all.get(i));
        }
        JsonObject slice = new JsonObject();
        slice.add("found", found);
        slice.addProperty("more", from + PAGE_SIZE < all.size());
        return slice;
    }

    /** A {@link #find} page of books: link, title, authors (the first one's page), the 240 px cover. */
    public static ProviderPage<BookPOJO> parseSearch(Document slice) {
        JsonObject o = JsonPage.of(slice).getAsJsonObject();
        ArrayList<BookPOJO> books = new ArrayList<>();
        for (JsonElement e : arrayOf(o, "found")) {
            JsonObject hit = e.getAsJsonObject();
            String id = string(hit, "id");
            if (id.isEmpty()) {
                continue;
            }
            BookPOJO book = new BookPOJO();
            book.setUrl(SERVER + "/book/" + id + "/");
            book.setName(string(hit, "title"));
            book.setAutor(string(hit, "authors"));
            if (!string(hit, "slug").isEmpty()) {
                book.setUrlAutor(authorUrl(string(hit, "slug")));
            }
            book.setPhoto(SERVER + "/covers/" + id + "/cover-240.webp");
            if (!book.isNull()) {
                books.add(book);
            }
        }
        return ProviderPage.of(books, o.get("more").getAsBoolean());
    }

    /** A {@link #find} page of authors: name, page, number of books. */
    public static ProviderPage<GenrePOJO> parseAuthorsFound(Document slice) {
        JsonObject o = JsonPage.of(slice).getAsJsonObject();
        ArrayList<GenrePOJO> people = new ArrayList<>();
        for (JsonElement e : arrayOf(o, "found")) {
            JsonObject a = e.getAsJsonObject();
            GenrePOJO person = new GenrePOJO(string(a, "name"), authorUrl(string(a, "slug")));
            person.setReting(Json.seconds(a.get("count")));
            if (!person.isNull() && !string(a, "slug").isEmpty()) {
                people.add(person);
            }
        }
        return ProviderPage.of(people, o.get("more").getAsBoolean());
    }

    /** Lower case, ё as е, every run of what is no letter or digit one space: what the search compares. */
    static String normalize(String text) {
        return NOT_A_WORD.matcher(text.toLowerCase(Locale.ROOT).replace('ё', 'е')).replaceAll(" ").trim();
    }

    /** Whether every one of {@code words} starts a word of the normalized {@code text}. */
    private static boolean hasAll(String text, String[] words) {
        String spaced = " " + text;
        for (String word : words) {
            if (!spaced.contains(" " + word)) {
                return false;
            }
        }
        return true;
    }

    private static void addAuthor(List<JsonObject> into, JsonArray authors, JsonElement index) {
        if (index == null || !index.isJsonPrimitive()) {
            return;
        }
        int i = Json.seconds(index);
        if (i < authors.size() && authors.get(i).isJsonObject()) {
            into.add(authors.get(i).getAsJsonObject());
        }
    }

    // ---------------------------------------------------------------- helpers

    private static String authorUrl(String slug) {
        return SERVER + "/authors/" + slug + "/";
    }

    /** The texts of every {@code css} match, joined by ", ". */
    private static String joined(Document page, String css) {
        StringBuilder out = new StringBuilder();
        for (Element e : page.select(css)) {
            String text = e.text().trim();
            if (!text.isEmpty()) {
                out.append(out.length() == 0 ? "" : ", ").append(text);
            }
        }
        return out.toString();
    }

    /** Seconds of "H:MM:SS" or "M:SS"; 0 for anything else. */
    static int seconds(String hms) {
        int total = 0;
        String[] parts = hms.trim().split(":");
        if (parts.length < 2) {
            return 0;
        }
        for (String part : parts) {
            if (!DIGITS.matcher(part).matches()) {
                return 0;
            }
            total = total * 60 + Integer.parseInt(part);
        }
        return total;
    }

    /** The first number in {@code text} ("2146", "5 книг"); 0 without one. */
    private static int number(String text) {
        Matcher m = DIGITS.matcher(text);
        try {
            return m.find() ? Integer.parseInt(m.group()) : 0;
        } catch (NumberFormatException tooLong) {
            return 0;
        }
    }

    private static String decode(String encoded) {
        try {
            return URLDecoder.decode(encoded, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return encoded;
        }
    }

    /** A search index and when it was read. */
    private static final class Held {
        final long at;
        final JsonObject index;

        Held(long at, JsonObject index) {
            this.at = at;
            this.index = index;
        }
    }
}
