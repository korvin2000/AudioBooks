package com.fanok.audiobooks.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.fanok.audiobooks.BookPageFixtures;
import com.fanok.audiobooks.BookUnavailableException;
import com.fanok.audiobooks.model.OtherSourceModel;
import com.fanok.audiobooks.net.JsonPage;
import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.DescriptionPOJO;
import com.fanok.audiobooks.pojo.GenrePOJO;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.search.ProviderPage;
import com.fanok.audiobooks.search.SearchUrls;
import com.google.gson.JsonObject;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * aiaudiobooks.org pages saved on 2026-12-08 (see src/test/resources/fixtures/aiaudiobooks), styles, scripts and
 * icons cut; {@code search-index.json} is the site's index cut to the books of the queries below and their authors.
 */
public class AiaudiobooksTest {

    private static final Aiaudiobooks SITE = new Aiaudiobooks();
    private static final String S = Aiaudiobooks.SERVER;
    private static final String BOOK = S + "/book/tri-grustnyh-tigra/";

    private static Document page(String name, String url) throws IOException {
        return BookPageFixtures.load("aiaudiobooks/" + name, url);
    }

    private static ProviderPage<BookPOJO> listing(String name, String url) throws IOException {
        return SITE.listing(page(name, url), url, 1);
    }

    private static JsonObject index() throws IOException {
        return JsonPage.of(BookPageFixtures.json("aiaudiobooks/search-index.json", Aiaudiobooks.SEARCH_INDEX))
                .getAsJsonObject();
    }

    /** The page {@code fetch} answers for a search URL, from the fixture index instead of the held one. */
    private static Document search(String url) throws IOException {
        return JsonPage.parse(url, Aiaudiobooks.find(index(), url).toString());
    }

    @Test
    public void registered() {
        assertSame(Provider.AIAUDIOBOOKS, Provider.ofUrl(BOOK));
        assertSame(Provider.AIAUDIOBOOKS, Provider.ofUrl("https://www.aiaudiobooks.org/book/x/"));
        assertTrue(Provider.AIAUDIOBOOKS.parser instanceof Aiaudiobooks);
        assertEquals(42, Provider.AIAUDIOBOOKS.sourceId);
        assertNull(Provider.AIAUDIOBOOKS.performers);
    }

    @Test
    public void catalogCards() throws IOException {
        ProviderPage<BookPOJO> page = listing("listing-index-p1.html", Aiaudiobooks.INDEX);
        assertEquals(60, page.items.size());
        assertTrue("126 pages", page.hasMore);
        BookPOJO first = page.items.get(0);
        assertEquals(S + "/book/akademiya-shekli/", first.getUrl());
        assertEquals("Академия Шекли", first.getName());
        assertEquals(S + "/covers/akademiya-shekli/cover-240.webp?v=9c49cac61275d9e2", first.getPhoto());
        assertTrue("the link's title names all 25 authors, its text two",
                first.getAutor().startsWith("Ирина Бахтина, Леонид Каганов, Павел Васильевич Кузьменко"));
        assertTrue(first.getAutor().endsWith("Игорь Александрович Алимов"));
        assertEquals(S + "/authors/irina-bahtina/", first.getUrlAutor());
        assertEquals("20 ч. 11 мин.", first.getTime());
        BookPOJO last = page.items.get(59);
        assertEquals("Адам Смит", last.getAutor());
        assertEquals("53 ч. 35 мин.", last.getTime());

        ProviderPage<BookPOJO> end = listing("listing-index-p126.html", SITE.pageUrl(Aiaudiobooks.INDEX, 126));
        assertEquals(42, end.items.size());
        assertFalse("the last page", end.hasMore);
        assertEquals("Утопия для реалистов", end.items.get(0).getName());
    }

    @Test
    public void sortedGenreAndAuthorListings() throws IOException {
        ProviderPage<BookPOJO> longest = listing("listing-duration-p2.html",
                SITE.pageUrl(SITE.sortUrl(Sort.DURATION, Aiaudiobooks.INDEX), 2));
        assertEquals(60, longest.items.size());
        assertTrue(longest.hasMore);
        assertEquals("Жиль Делёз, Пьер-Феликс Гваттари", longest.items.get(0).getAutor());
        assertEquals("35 ч. 56 мин.", longest.items.get(0).getTime());

        ProviderPage<BookPOJO> genre = listing("listing-genre-p1.html", S + "/genres/classics/");
        assertEquals(60, genre.items.size());
        assertTrue("8 pages", genre.hasMore);
        assertEquals("Борис Борисович Божнев", genre.items.get(0).getAutor());

        ProviderPage<BookPOJO> author = listing("listing-author.html", S + "/authors/viktor-petrovich-astafev/");
        assertEquals("all on one page", 142, author.items.size());
        assertFalse(author.hasMore);
        assertEquals(S + "/book/yashka-los/", author.items.get(141).getUrl());
    }

    @Test
    public void aPageWithoutABookListIsNoEmptyListing() {
        try {
            Aiaudiobooks.parseListing(Jsoup.parse("<html><body><h1>Страница не найдена</h1></body></html>", S));
            fail("not a listing");
        } catch (IllegalStateException expected) {
            // a page of another kind (a 404 answered as 200) is an error, never "no books"
        }
    }

    @Test
    public void pagesAndSorts() {
        assertEquals(Aiaudiobooks.INDEX, SITE.pageUrl(Aiaudiobooks.INDEX, 1));
        assertEquals(S + "/catalog/page/2/", SITE.pageUrl(Aiaudiobooks.INDEX, 2));
        assertEquals(S + "/catalog/page/3/", SITE.pageUrl(S + "/catalog/page/2/", 3));
        assertEquals(Aiaudiobooks.INDEX, SITE.pageUrl(S + "/catalog/page/2/", 1));
        assertEquals(S + "/genres/classics/page/2/", SITE.pageUrl(S + "/genres/classics/", 2));
        assertEquals(S + "/authors/page/53/", SITE.pageUrl(Aiaudiobooks.AUTHORS, 53));

        List<Sort> menu = new ArrayList<>();
        for (Sort.Entry entry : SITE.sorts(Aiaudiobooks.INDEX)) {
            menu.add(entry.sort);
        }
        assertEquals(Arrays.asList(Sort.NEW, Sort.YEARS, Sort.DURATION, Sort.TITLE, Sort.AUTHOR), menu);
        assertEquals(Aiaudiobooks.INDEX, SITE.sortUrl(Sort.NEW, S + "/catalog/sort/title-asc/"));
        assertEquals(S + "/catalog/sort/year-desc/", SITE.sortUrl(Sort.YEARS, Aiaudiobooks.INDEX));
        assertEquals(S + "/catalog/sort/duration-desc/", SITE.sortUrl(Sort.DURATION, Aiaudiobooks.INDEX));
        assertEquals(S + "/catalog/sort/title-asc/", SITE.sortUrl(Sort.TITLE, Aiaudiobooks.INDEX));
        assertEquals(S + "/catalog/sort/author-asc/", SITE.sortUrl(Sort.AUTHOR, Aiaudiobooks.INDEX));
        assertEquals(S + "/catalog/sort/author-asc/page/4/", SITE.pageUrl(S + "/catalog/sort/author-asc/", 4));
        assertNull(SITE.sortUrl(Sort.POPULAR, Aiaudiobooks.INDEX));
        assertNull(SITE.sortUrl(Sort.RATING, Aiaudiobooks.INDEX));
        assertFalse("a genre has no sorts", SITE.hasSort(S + "/genres/classics/"));
        assertFalse(SITE.hasSort(S + "/authors/viktor-petrovich-astafev/"));
        assertTrue(SITE.listsDuration(Aiaudiobooks.INDEX));
        assertFalse("search cards carry no time",
                SITE.listsDuration(SITE.searchUrl(SearchUrls.Category.BOOKS, "война", 1)));
    }

    @Test
    public void genres() throws IOException {
        ArrayList<GenrePOJO> genres = Aiaudiobooks.parseGenres(page("genres.html", Aiaudiobooks.GENRES));
        assertEquals(16, genres.size());
        assertEquals("Нон-фикшн", genres.get(0).getName());
        assertEquals(S + "/genres/nonfiction/", genres.get(0).getUrl());
        assertEquals("Документальная и научно-популярная литература", genres.get(0).getDescription());
        assertEquals(2146, genres.get(0).getReting());
        assertEquals("Романтика", genres.get(15).getName());
        assertEquals(14, genres.get(15).getReting());
    }

    @Test
    public void authorsIndex() throws IOException {
        ProviderPage<GenrePOJO> page = SITE.people(page("people-authors-p1.html", Aiaudiobooks.AUTHORS),
                Aiaudiobooks.AUTHORS, 1, false);
        assertEquals(120, page.items.size());
        assertTrue("53 pages", page.hasMore);
        assertEquals("\"митрополит Иерофей (Влахос)\"", page.items.get(0).getName());
        assertEquals(S + "/authors/3igmunt-bauman/", page.items.get(1).getUrl());
        assertEquals(5, page.items.get(1).getReting());
        assertTrue("no readers", SITE.people(page("people-authors-p1.html", Aiaudiobooks.AUTHORS),
                Aiaudiobooks.AUTHORS, 1, true).items.isEmpty());
    }

    @Test
    public void searchUrls() {
        assertEquals(S + "/search-index.json?q=%D1%82%D0%B8%D0%B3%D1%80&page=2",
                SITE.searchUrl(SearchUrls.Category.BOOKS, "тигр", 2));
        assertEquals(S + "/search-index.json?in=authors&q=%D0%A2%D0%BE%D0%BB%D1%81%D1%82%D0%BE%D0%B9&page=1",
                SITE.searchUrl(SearchUrls.Category.AUTHORS, "Толстой", 1));
        assertNull(SITE.searchUrl(SearchUrls.Category.PERFORMERS, "Толстой", 1));
    }

    @Test
    public void bookSearchIsPagedOnTheDevice() throws IOException {
        String first = SITE.searchUrl(SearchUrls.Category.BOOKS, "Война", 1);
        ProviderPage<BookPOJO> one = SITE.searchResults(search(first), 1);
        assertEquals(60, one.items.size());
        assertTrue("76 books name a war", one.hasMore);
        ProviderPage<BookPOJO> two = SITE.searchResults(search(SITE.searchUrl(SearchUrls.Category.BOOKS, "Война", 2)), 2);
        assertEquals(16, two.items.size());
        assertFalse(two.hasMore);
        assertTrue(SITE.searchResults(search(SITE.searchUrl(SearchUrls.Category.BOOKS, "Война", 3)), 3).items.isEmpty());

        assertEquals("the exact titles first", "Война", one.items.get(0).getName());
        assertEquals(S + "/book/vojna/", one.items.get(1).getUrl());
        BookPOJO hit = one.items.get(2);
        assertEquals("then the titles in the index's order", "1941. Совсем другая война", hit.getName());
        assertEquals(S + "/book/1941-sovsem-drugaya-vojna-375845/", hit.getUrl());
        assertTrue("all of its authors", hit.getAutor().startsWith("Виктор Суворов, Андрей Михайлович Буровский"));
        assertEquals(S + "/authors/viktor-suvorov/", hit.getUrlAutor());
        assertEquals(S + "/covers/1941-sovsem-drugaya-vojna-375845/cover-240.webp", hit.getPhoto());
    }

    @Test
    public void bookSearchMatchesEveryWordInTitleOrAuthors() throws IOException {
        // case, ё and punctuation aside; the title first, then a book whose author only is named
        List<BookPOJO> tigers = SITE.searchResults(search(
                SITE.searchUrl(SearchUrls.Category.BOOKS, "три грустных ТИГРА", 1)), 1).items;
        assertEquals(1, tigers.size());
        assertEquals(BOOK, tigers.get(0).getUrl());
        assertEquals("Гильермо Кабрера Инфанте", tigers.get(0).getAutor());
        assertEquals(1, SITE.searchResults(search(
                SITE.searchUrl(SearchUrls.Category.BOOKS, "тигра Инфанте", 1)), 1).items.size());

        List<BookPOJO> hayek = SITE.searchResults(search(SITE.searchUrl(SearchUrls.Category.BOOKS, "Хайек", 1)), 1).items;
        assertEquals(10, hayek.size());
        assertEquals("the title that names him first",
                "Заблуждения капитализма или пагубная самонадеянность профессора Хайека", hayek.get(0).getName());

        assertTrue(SITE.searchResults(search(SITE.searchUrl(SearchUrls.Category.BOOKS, "тигра Суворов", 1)), 1)
                .items.isEmpty());
        assertTrue("a word's start, not its middle (двойная)", SITE.searchResults(search(
                SITE.searchUrl(SearchUrls.Category.BOOKS, "ойна", 1)), 1).items.isEmpty());
        ProviderPage<BookPOJO> none = SITE.searchResults(search(SITE.searchUrl(SearchUrls.Category.BOOKS, " ,. ", 1)), 1);
        assertEquals(ProviderPage.Status.EMPTY, none.status);
    }

    @Test
    public void otherSitesSearchTitleAndAuthor() throws IOException {
        BookPOJO elsewhere = new BookPOJO();
        elsewhere.setName("Три грустных тигра");
        elsewhere.setAutor("Кабрера Инфанте Гильермо");
        elsewhere.setArtist("Игорь Князев");
        String terms = SITE.otherSourceTerms(elsewhere);
        assertEquals("the reader is no word of the index", "Три грустных тигра Кабрера Инфанте Гильермо", terms);
        ArrayList<OtherSourceModel.Hit> hits = SITE.otherSourceHits(search(SITE.otherSourceSearchUrl(terms, 1)));
        assertEquals(1, hits.size());
        assertEquals(BOOK, hits.get(0).url);
    }

    @Test
    public void authorSearch() throws IOException {
        ProviderPage<GenrePOJO> found = SITE.searchPeople(search(
                SITE.searchUrl(SearchUrls.Category.AUTHORS, "суворов", 1)), 1, false);
        assertEquals(3, found.items.size());
        assertFalse(found.hasMore);
        assertEquals("Виктор Суворов", found.items.get(0).getName());
        assertEquals(S + "/authors/viktor-suvorov/", found.items.get(0).getUrl());
        assertEquals(44, found.items.get(0).getReting());

        List<GenrePOJO> leo = SITE.searchPeople(search(
                SITE.searchUrl(SearchUrls.Category.AUTHORS, "лев толстой", 1)), 1, false).items;
        assertEquals(1, leo.size());
        assertEquals("Лев Николаевич Толстой", leo.get(0).getName());
        assertTrue(SITE.searchPeople(search(SITE.searchUrl(SearchUrls.Category.AUTHORS, "Кафка", 1)), 1, false)
                .items.isEmpty());
    }

    @Test
    public void description() throws IOException {
        DescriptionPOJO d = SITE.description(page("book.html", BOOK), BOOK);
        assertEquals("Три грустных тигра", d.getTitle());
        assertEquals(S + "/covers/tri-grustnyh-tigra/cover-320.webp?v=72ce61c429d99fe2", d.getPoster());
        assertEquals("Гильермо Кабрера Инфанте", d.getAutor());
        assertEquals(S + "/authors/gilermo-kabrera-infante/", d.getAutorUrl());
        assertEquals("the voice", "AI Голос (F5-TTS)", d.getArtist());
        assertEquals("", d.getArtistUrl());
        assertEquals("Классика", d.getGenre());
        assertEquals(S + "/genres/classics/", d.getGenreUrl());
        assertEquals("14 ч. 54 мин.", d.getTime());
        assertTrue(d.getNotes(), d.getNotes().startsWith("Год издания: 2014\nПереводчик: Дарья Игоревна Синицына\n"
                + "Язык оригинала: испанский\nОбъём текста: ≈ 429 стр.\nДобавлена: 29 августа 2026\n\n"
                + "Краткое содержание\nДействие романа начинается в Гаване"));
        assertTrue(d.getDescription().startsWith("Экспериментальный роман Гильермо Кабреры Инфанте"));
        assertTrue(d.getDescription().contains("латиноамериканского бума.\n\nГод издания: 2014"));
        assertFalse("the «more» link is no text", d.getDescription().contains("Подробнее"));

        DescriptionPOJO war = Aiaudiobooks.parseDescription(page("book-no-durations.html",
                S + "/book/1941-sovsem-drugaya-vojna/"));
        assertEquals("1941. Совсем другая война", war.getTitle());
        assertEquals("", war.getTime());
        assertFalse("its summary only repeats the annotation", war.getNotes().contains("Краткое содержание"));
        assertEquals("Год издания: 2011\nДобавлена: 5 мая 2026", war.getNotes());
    }

    @Test
    public void recommendations() throws IOException {
        ArrayList<BookPOJO> books = SITE.recommendations(page("book.html", BOOK), BOOK);
        assertEquals(6, books.size());
        assertEquals(S + "/book/poberezhe-sirta/", books.get(0).getUrl());
        assertEquals("Побережье Сирта", books.get(0).getName());
        assertEquals("Жюльен Грак", books.get(0).getAutor());
        assertEquals("11 ч. 59 мин.", books.get(0).getTime());
        assertTrue(books.get(0).getPhoto().startsWith(S + "/covers/poberezhe-sirta/cover-240.webp"));
        assertEquals("Джордж Оруэлл", books.get(5).getAutor());
    }

    @Test
    public void chapters() throws IOException {
        ArrayList<AudioPOJO> tracks = SITE.tracks(page("book.html", BOOK), BOOK);
        assertEquals(2, tracks.size());
        assertEquals("Часть 1", tracks.get(0).getName());
        assertEquals(S + "/media/books/tri-grustnyh-tigra/01.mp3", tracks.get(0).getUrl());
        assertEquals(7 * 3600 + 31 * 60 + 27, tracks.get(0).getTime());
        assertEquals(7 * 3600 + 22 * 60 + 55, tracks.get(1).getTime());
        assertEquals("Три грустных тигра", tracks.get(1).getBookName());

        String war = S + "/book/1941-sovsem-drugaya-vojna/";
        ArrayList<AudioPOJO> parts = Aiaudiobooks.parseTracks(page("book-no-durations.html", war), war);
        assertEquals(3, parts.size());
        assertEquals("no time on the page", 0, parts.get(2).getTime());
        assertEquals(S + "/media/books/1941-sovsem-drugaya-vojna/03.mp3", parts.get(2).getUrl());
    }

    @Test
    public void aBookWithoutItsMp3s() throws IOException {
        Document page = page("book.html", BOOK);
        page.select("ol.chapter-list").remove();
        try {
            Aiaudiobooks.parseTracks(page, BOOK);
            fail("the Telegram bot is no player");
        } catch (BookUnavailableException expected) {
            assertEquals(BOOK, expected.getMessage());
        }
        try {
            Aiaudiobooks.parseTracks(Jsoup.parse("<html><body></body></html>", BOOK), BOOK);
            fail("no chapters");
        } catch (IllegalStateException expected) {
            assertFalse(expected instanceof BookUnavailableException);
        }
    }

    @Test
    public void times() {
        assertEquals(53 * 3600 + 35 * 60 + 33, Aiaudiobooks.seconds("53:35:33"));
        assertEquals(12 * 60 + 24, Aiaudiobooks.seconds("12:24"));
        assertEquals(0, Aiaudiobooks.seconds(""));
        assertEquals(0, Aiaudiobooks.seconds("1 ч"));
        assertEquals("лев толстой еж", Aiaudiobooks.normalize("Лев  Толстой: ЁЖ!"));
    }
}
