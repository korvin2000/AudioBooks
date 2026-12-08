package com.fanok.audiobooks.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.fanok.audiobooks.BookPageFixtures;
import com.fanok.audiobooks.BookRemovedException;
import com.fanok.audiobooks.net.JsonPage;
import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.ComentsPOJO;
import com.fanok.audiobooks.pojo.DescriptionPOJO;
import com.fanok.audiobooks.pojo.GenrePOJO;
import com.fanok.audiobooks.pojo.SeriesPOJO;
import com.fanok.audiobooks.search.ListingFilters;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.search.ProviderPage;
import com.fanok.audiobooks.search.SearchUrls;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.regex.Matcher;

/** audio-lib.club API answers saved on 2026-12-08 (see src/test/resources/fixtures/audio-lib). */
public class AudioLibTest {

    private static final AudioLib SITE = new AudioLib();
    private static final String S = AudioLib.SERVER;
    private static final String API = S + "/api/";
    private static final String GENRE = AudioLib.INDEX + "&genre=romany";
    private static final String AUTHOR = API + "authors/agata-kristi?audio=full";
    private static final String READER = API + "narrators/vyacheslav-gerasimov?audio=full";
    private static final String SLUG = "vojny-nachinayut-neudachniki-2";
    private static final String BOOK = S + "/book/" + SLUG + "/";
    /** The site's own covers, by slug. */
    private static final String COVERS = S + "/covers/";

    private static JsonPage json(String name, String url) throws IOException {
        return BookPageFixtures.json("audio-lib/" + name, url);
    }

    private static ProviderPage<BookPOJO> listing(String name, String url) throws IOException {
        return SITE.parseListing(json(name, url));
    }

    private static JsonPage book(String name, String slug) throws IOException {
        return json(name, API + "books/" + slug);
    }

    // ---------------------------------------------------------------- listings

    @Test
    public void indexCardsWithCoverAndDurationAndPages() throws IOException {
        ProviderPage<BookPOJO> page = listing("listing-index-p1.json", AudioLib.INDEX);
        assertEquals(ProviderPage.Status.OK, page.status);
        assertEquals(24, page.items.size());
        assertTrue("5333 pages", page.hasMore);
        BookPOJO first = page.items.get(0);
        assertEquals(S + "/book/per-i-lyus-3/", first.getUrl());
        assertEquals("Пьер и Люс", first.getName());
        assertEquals("its own cover by slug", COVERS + "per-i-lyus-3/thumb.webp?v=2", first.getPhoto());
        assertEquals("Ромен Роллан", first.getAutor());
        assertEquals(API + "authors/romen-rollan?audio=full", first.getUrlAutor());
        assertNull("the cards name no reader", first.getArtist());
        assertNull(first.getUrlArtist());
        assertEquals("10260 s", "2 ч. 51 мин.", first.getTime());
        assertEquals("no uknigRating on the cards", "0", first.getReting());
        assertEquals(S + "/book/skazaniya-o-pastuhe-bogov-26/", page.items.get(23).getUrl());

        assertEquals(AudioLib.INDEX + "&page=2", SITE.pageUrl(AudioLib.INDEX, 2));
        ProviderPage<BookPOJO> second = listing("listing-index-p2.json", SITE.pageUrl(AudioLib.INDEX, 2));
        assertEquals(24, second.items.size());
        assertTrue(second.hasMore);
        assertEquals("Путешествие седьмое, или Как Трурля собственное совершенство к беде привело",
                second.items.get(0).getName());
        BookPOJO last = second.items.get(23);
        assertEquals(S + "/book/potop-4/", last.getUrl());
        assertEquals("Константин Груздев", last.getAutor());
        assertEquals("1380 s", "23 мин.", last.getTime());
        assertEquals(COVERS + "potop-4/thumb.webp?v=2", last.getPhoto());
    }

    @Test
    public void sortedListings() throws IOException {
        ProviderPage<BookPOJO> popular = listing("listing-popular-p1.json", AudioLib.INDEX + "&sort=popular");
        assertEquals(24, popular.items.size());
        assertTrue(popular.hasMore);
        assertEquals(S + "/book/sumerki-3/", popular.items.get(0).getUrl());
        assertEquals("39425 s", "10 ч. 57 мин.", popular.items.get(0).getTime());
        assertEquals(S + "/book/otrok-1-vnuk-sotnika/", popular.items.get(1).getUrl());

        ProviderPage<BookPOJO> longest = listing("listing-duration-p1.json", AudioLib.INDEX + "&sort=duration");
        assertEquals(S + "/book/serebryanye-niti-cikl-radioperedach/", longest.items.get(0).getUrl());
        assertEquals("3065742 s", "851 ч. 35 мин.", longest.items.get(0).getTime());
        assertEquals("961278 s", "267 ч. 1 мин.", longest.items.get(1).getTime());
        assertEquals(S + "/book/vals-na-proschanie/", longest.items.get(23).getUrl());
    }

    @Test
    public void genreAuthorReaderAndSeriesListings() throws IOException {
        ProviderPage<BookPOJO> genre = listing("genre-p1.json", GENRE);
        assertEquals(24, genre.items.size());
        assertTrue("628 pages", genre.hasMore);
        assertEquals("Вкус счастья в итальянской деревушке", genre.items.get(0).getName());
        assertEquals(S + "/book/dvorec-snovidenij/", genre.items.get(23).getUrl());

        ProviderPage<BookPOJO> author = listing("author.json", AUTHOR);
        assertEquals("the books under books", 24, author.items.size());
        assertTrue("431 books", author.hasMore);
        assertEquals(S + "/book/kritskij-byk/", author.items.get(0).getUrl());
        assertEquals("Агата Кристи", author.items.get(0).getAutor());
        assertEquals("129480 s", "35 ч. 58 мин.", author.items.get(0).getTime());
        assertEquals(S + "/book/tragediya-v-marsdon-menor/", author.items.get(1).getUrl());

        ProviderPage<BookPOJO> reader = listing("reader.json", READER);
        assertEquals(24, reader.items.size());
        assertTrue("1625 books", reader.hasMore);
        assertEquals(S + "/book/rasskazy-o-pilote-pirkse-sbornik/", reader.items.get(0).getUrl());
        assertEquals("Станислав Лем", reader.items.get(0).getAutor());

        ProviderPage<BookPOJO> series = listing("series.json", API + "series/tajnyj-gorod");
        assertEquals("all in one page", 35, series.items.size());
        assertFalse(series.hasMore);
        assertEquals(S + "/book/vojny-nachinayut-neudachniki/", series.items.get(0).getUrl());
        assertEquals("Вадим Панов", series.items.get(0).getAutor());
        assertEquals(S + "/book/tajnyj-gorod-bystrye-peremeny-sbornik/", series.items.get(34).getUrl());
    }

    @Test
    public void genres() throws IOException {
        ArrayList<GenrePOJO> genres = SITE.parseGenres(json("genres.json", AudioLib.GENRES));
        assertEquals(122, genres.size());
        assertEquals("Романы", genres.get(0).getName());
        assertEquals(GENRE, genres.get(0).getUrl());
        assertEquals(15057, genres.get(0).getReting());
        assertEquals("Фантастика", genres.get(1).getName());
        assertEquals(AudioLib.INDEX + "&genre=fantastika", genres.get(1).getUrl());
        assertEquals("Высокие технологии", genres.get(121).getName());
        assertEquals(4, genres.get(121).getReting());
        assertFalse(SITE.genres(json("genres.json", AudioLib.GENRES), AudioLib.GENRES, 1).hasMore);
    }

    // ---------------------------------------------------------------- search

    /** The books API ignores {@code q}: the search is the header's suggestions, one page without durations. */
    @Test
    public void searchIsTheSuggestions() throws IOException {
        String kristi = SITE.searchUrl(SearchUrls.Category.BOOKS, "кристи", 1);
        assertEquals(AudioLib.SUGGESTIONS + "%D0%BA%D1%80%D0%B8%D1%81%D1%82%D0%B8&limit=24&page=1", kristi);
        ProviderPage<BookPOJO> page = SITE.searchResults(Lis10book.suggested(json("search-kristi.json", kristi)), 1);
        assertEquals(ProviderPage.Status.OK, page.status);
        assertEquals(24, page.items.size());
        assertFalse("one page, whatever the total says", page.hasMore);
        BookPOJO first = page.items.get(0);
        assertEquals(S + "/book/kristina/", first.getUrl());
        assertEquals("Кристина", first.getName());
        assertEquals("Стивен Кинг", first.getAutor());
        assertNull("no author link", first.getUrlAutor());
        assertEquals(COVERS + "kristina/thumb.webp?v=2", first.getPhoto());
        assertEquals("", first.getTime());
        BookPOJO unnamed = page.items.get(23);
        assertEquals(S + "/book/ischeznovenie-agaty-kristi/", unnamed.getUrl());
        assertNull("authorName null: no author", unnamed.getAutor());
        assertFalse("no times on its cards", SITE.listsDuration(kristi));
        assertTrue(SITE.listsDuration(AudioLib.INDEX));
        assertTrue("a search is not re-sorted", SITE.sorts(kristi).isEmpty());
        assertEquals("nor bounded", kristi, SITE.withDuration(kristi, ListingFilters.Duration.UNDER_30M));

        String none = SITE.searchUrl(SearchUrls.Category.BOOKS, "zzzxqw", 1);
        ProviderPage<BookPOJO> empty = SITE.searchResults(Lis10book.suggested(json("search-none.json", none)), 1);
        assertEquals(ProviderPage.Status.EMPTY, empty.status);
        assertFalse(empty.hasMore);
        assertEquals("the lookup takes the suggestions as they are", none, SITE.otherSourceSearchUrl("zzzxqw", 1));
    }

    // ---------------------------------------------------------------- people

    @Test
    public void people() throws IOException {
        assertEquals(AudioLib.AUTHORS + "?page=2", SITE.pageUrl(AudioLib.AUTHORS, 2));
        ProviderPage<GenrePOJO> authors = SITE.people(json("people-authors-p1.json", AudioLib.AUTHORS),
                AudioLib.AUTHORS, 1, false);
        assertEquals(48, authors.items.size());
        assertTrue("608 pages", authors.hasMore);
        assertEquals("Антон Павлович Чехов", authors.items.get(0).getName());
        assertEquals(API + "authors/anton-chehov?audio=full", authors.items.get(0).getUrl());
        assertEquals(961, authors.items.get(0).getReting());

        ProviderPage<GenrePOJO> readers = SITE.people(json("people-readers-p1.json", AudioLib.READERS),
                AudioLib.READERS, 1, true);
        assertEquals(48, readers.items.size());
        assertTrue(readers.hasMore);
        assertEquals("Вячеслав Герасимов", readers.items.get(0).getName());
        assertEquals(READER, readers.items.get(0).getUrl());
        assertEquals(1625, readers.items.get(0).getReting());
        assertEquals(API + "narrators/vitalij-toropov?audio=full", readers.items.get(47).getUrl());

        String kristi = SITE.searchUrl(SearchUrls.Category.AUTHORS, "кристи", 1);
        assertEquals(AudioLib.AUTHORS + "?q=%D0%BA%D1%80%D0%B8%D1%81%D1%82%D0%B8&page=1", kristi);
        ProviderPage<GenrePOJO> found = SITE.searchPeople(json("people-authors-search.json", kristi), 1, false);
        assertEquals(48, found.items.size());
        assertTrue("118 found", found.hasMore);
        assertEquals("Агата Кристи", found.items.get(0).getName());
        assertEquals(AUTHOR, found.items.get(0).getUrl());
        assertEquals(431, found.items.get(0).getReting());
        assertEquals(AudioLib.READERS + "?q=%D0%BA%D1%80%D0%B8%D1%81%D1%82%D0%B8&page=1",
                SITE.searchUrl(SearchUrls.Category.PERFORMERS, "кристи", 1));
    }

    // ---------------------------------------------------------------- sorts

    /** As BooksPresenter does it ({@code ListingFilters.sorted}): the site-wide sort, then narrowed to the listing. */
    private static String sorted(Sort sort, String listing) {
        String url = SITE.sortUrl(sort, listing);
        String genre = SITE.genreOf(listing);
        return url.equals(listing) || genre == null ? url : SITE.inGenre(url, genre);
    }

    @Test
    public void sorts() {
        for (String listing : new String[]{AudioLib.INDEX, GENRE, AUTHOR, READER}) {
            assertEquals(listing, 4, SITE.sorts(listing).size());
            for (Sort sort : new Sort[]{Sort.NEW, Sort.POPULAR, Sort.RATING, Sort.DURATION}) {
                String url = sorted(sort, listing);
                assertTrue(url, url.startsWith(API));
                assertEquals(url + " keeps its menu", 4, SITE.sorts(url).size());
            }
        }
        assertEquals(AudioLib.INDEX, SITE.sortUrl(Sort.NEW, AudioLib.INDEX + "&sort=rating"));
        assertEquals(AudioLib.INDEX + "&sort=popular", SITE.sortUrl(Sort.POPULAR, AudioLib.INDEX));
        assertEquals(AudioLib.INDEX + "&sort=rating", SITE.sortUrl(Sort.RATING, AudioLib.INDEX));
        assertEquals(AudioLib.INDEX + "&sort=duration", SITE.sortUrl(Sort.DURATION, AudioLib.INDEX));
        assertEquals(GENRE + "&sort=popular", sorted(Sort.POPULAR, GENRE));
        assertEquals(AUTHOR + "&sort=duration", sorted(Sort.DURATION, AUTHOR));
        assertEquals(READER + "&sort=rating", sorted(Sort.RATING, READER));
        assertEquals(AudioLib.INDEX + "&dur=long", SITE.withDuration(AudioLib.INDEX,
                ListingFilters.Duration.of(600, ListingFilters.Duration.UNBOUNDED)));
        assertTrue("a series keeps its order", SITE.sorts(API + "series/tajnyj-gorod").isEmpty());
        assertTrue(SITE.sorts(AudioLib.AUTHORS).isEmpty());
        assertNull(SITE.sortUrl(Sort.POPULAR_WEEK, AudioLib.INDEX));
    }

    // ---------------------------------------------------------------- book

    @Test
    public void description() throws IOException {
        DescriptionPOJO d = SITE.description(book("book.json", SLUG), BOOK);
        assertEquals("Войны начинают неудачники", d.getTitle());
        assertEquals("the full cover on the book's page", COVERS + SLUG + "/full.webp?v=2", d.getPoster());
        assertEquals("Вадим Панов", d.getAutor());
        assertEquals(API + "authors/vadim-panov?audio=full", d.getAutorUrl());
        assertTrue("the record joins the readers of its narrations: " + d.getArtist(),
                d.getArtist().startsWith("Владимир Левашев, Дамир (Saturn78) Мударисов, Никита Петров (Петроник)"));
        assertEquals(API + "narrators/vladimir-levashev?audio=full", d.getArtistUrl());
        assertEquals("Романы", d.getGenre());
        assertEquals(GENRE, d.getGenreUrl());
        assertEquals("Тайный город", d.getSeries());
        assertEquals(API + "series/tajnyj-gorod", d.getSeriesUrl());
        assertEquals("43840 s", "12 ч. 10 мин.", d.getTime());
        assertEquals("uknigRating 0", "", d.getReiting());
        assertTrue(d.getDescription(), d.getDescription().contains("Длительность: 12:11:00."));
        assertTrue(d.getDescription().contains("Даже ветеранам Московского уголовного розыска"));
        assertTrue("another narration", d.isOtherReader());
        assertEquals(1, d.getOtherReaders().size());
        assertEquals(S + "/book/vojny-nachinayut-neudachniki/", d.getOtherReaders().get(0).getUrl());
        assertTrue(d.getOtherReaders().get(0).getName().startsWith("Исполнитель Владимир Левашев, Алексей Дубровский"));

        BookPOJO card = SITE.book(book("book.json", SLUG), BOOK);
        assertEquals(BOOK, card.getUrl());
        assertEquals("Войны начинают неудачники", card.getName());
        assertEquals("Романы", card.getGenre());
        assertEquals(COVERS + SLUG + "/full.webp?v=2", card.getPhoto());
    }

    @Test
    public void series() throws IOException {
        ArrayList<SeriesPOJO> city = SITE.series(book("book.json", SLUG), BOOK);
        assertEquals(35, city.size());
        assertEquals(S + "/book/vojny-nachinayut-neudachniki/", city.get(0).getUrl());
        assertEquals("Войны начинают неудачники", city.get(0).getName());
        assertEquals("1", city.get(0).getNumber());
        assertEquals(COVERS + "vojny-nachinayut-neudachniki/thumb.webp?v=2", city.get(0).getPhoto());
        assertEquals("the other narration has the same number", BOOK, city.get(1).getUrl());
        assertEquals("1", city.get(1).getNumber());
        assertEquals(S + "/book/komandor-vojny/", city.get(2).getUrl());
        assertEquals("2", city.get(2).getNumber());
        assertEquals(S + "/book/tajnyj-gorod-bystrye-peremeny-sbornik/", city.get(34).getUrl());
        assertEquals("39", city.get(34).getNumber());
    }

    @Test
    public void recommendations() throws IOException {
        JsonPage page = Lis10book.withSimilar(book("book.json", SLUG), json("similar.json", API + "books/" + SLUG
                + "/similar"));
        ArrayList<BookPOJO> similar = SITE.recommendations(page, BOOK);
        assertEquals(12, similar.size());
        String slug = "miry-uporyadochennogo-hroniki-hervarda-2-1-gibel-bogov";
        assertEquals(S + "/book/" + slug + "/", similar.get(0).getUrl());
        assertEquals("Миры Упорядоченного. Хроники Хьёрварда: 2.1. Гибель богов", similar.get(0).getName());
        assertEquals("Ник Перумов", similar.get(0).getAutor());
        assertEquals(COVERS + slug + "/thumb.webp?v=2", similar.get(0).getPhoto());
        assertEquals("Войны начинают неудачники", SITE.parseDescription(page).getTitle());
    }

    @Test
    public void comments() throws IOException {
        ArrayList<ComentsPOJO> comments = Lis10book.parseComments(
                json("comments.json", API + "books/sumerki-3/comments?limit=50&offset=0"));
        assertEquals(2, comments.size());
        assertEquals("Гость", comments.get(0).getName());
        assertEquals("09.10.2026", comments.get(0).getDate());
        assertEquals("+3", comments.get(0).getReting());
        assertEquals("очень круто", comments.get(1).getText());
        assertEquals("30.09.2026", comments.get(1).getDate());
        assertEquals("+2", comments.get(1).getReting());
        assertTrue(Lis10book.parseComments(json("comments-none.json",
                API + "books/" + SLUG + "/comments?limit=50&offset=0")).isEmpty());
    }

    // ---------------------------------------------------------------- chapters

    @Test
    public void tracksAreTheSitesRedirectsWithTheBookAsReferer() throws IOException {
        ArrayList<AudioPOJO> tracks = Lis10book.parseTracks(json("playlist.json", API + "p/" + SLUG), BOOK);
        assertEquals(3, tracks.size());
        AudioPOJO first = tracks.get(0);
        assertEquals("001 vstuplenie", first.getName());
        assertEquals("the relative src on the site's host, which redirects to s2.knizhin.net",
                S + "/api/s/Y211a3piNzVzMDAxN21pOW56ZjdmcjNydi4xNzk2NzYyMjQ5MjA4"
                        + ".SrTpfKy20k-rXLOMi8z-qTJu8jMu6hAJ96eTZMjmWzw", first.getUrl());
        assertEquals("Войны начинают неудачники", first.getBookName());
        assertEquals(78, first.getTime());
        AudioPOJO last = tracks.get(2);
        assertEquals("003 prolog 2", last.getName());
        assertEquals(S + "/api/s/Y211a3piNzVzMDAxOW1pOW5hdWI5aWY0dS4xNzk2NzYyMjQ5MjA4"
                + ".VeiTvOeO7olotMQhEwnDFgy18ay3kc7iK7iMhhha2ug", last.getUrl());
        assertEquals(1130, last.getTime());

        assertTrue(SITE.hosts().isEmpty());
        assertTrue("the redirect carries the book page as its Referer", SITE.refererHosts().isEmpty());
        assertEquals(S + "/", SITE.referer());
        assertNull("the media take the default Referer, the book page", SITE.mediaHeaders(BOOK));
    }

    @Test
    public void aBlockedPlaylistIsATakedown() throws IOException {
        String takedown = S + "/book/sumerki-3/";
        try {
            Lis10book.parseTracks(json("playlist-blocked.json", API + "p/sumerki-3"), takedown);
            fail("a blocked book has no chapters");
        } catch (BookRemovedException expected) {
            assertEquals(takedown, expected.getMessage());
        }
        DescriptionPOJO d = SITE.parseDescription(book("book-takedown.json", "sumerki-3"));
        assertEquals("Сумерки", d.getTitle());
        assertEquals("Мистика", d.getGenre());
        assertEquals("Сумеречная сага", d.getSeries());
    }

    // ---------------------------------------------------------------- links

    @Test
    public void deepLinksOpenTheBook() {
        assertSame(Provider.AUDIO_LIB, Provider.ofUrl("https://audio-lib.club/book/" + SLUG));
        assertSame(Provider.AUDIO_LIB, Provider.ofUrl("https://www.audio-lib.club/book/" + SLUG + "/"));
        assertSame(SITE.getClass(), Provider.parserOf(BOOK).getClass());
        for (String link : new String[]{"https://audio-lib.club/book/" + SLUG,
                "https://www.audio-lib.club/book/" + SLUG, BOOK, "http://audio-lib.club/book/" + SLUG + "?from=share#top"}) {
            Matcher book = SITE.site.book.matcher(link);
            assertTrue(link, book.find());
            assertEquals(link, SLUG, book.group(1));
        }
        assertFalse("not a book", SITE.site.book.matcher(S + "/author/agata-kristi").find());
        assertEquals(BOOK, SITE.bookUrl(SLUG));
    }
}
