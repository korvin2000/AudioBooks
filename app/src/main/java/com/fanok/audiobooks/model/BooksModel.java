package com.fanok.audiobooks.model;

import com.fanok.audiobooks.net.SiteHttp;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.search.ProviderPage;
import com.fanok.audiobooks.search.SearchMatcher;
import com.fanok.audiobooks.search.SearchRequest;
import com.fanok.audiobooks.search.SearchUrls;
import io.reactivex.Single;

import java.io.IOException;

/**
 * Book listings and book search: one fetch per page through {@link SiteHttp}, one parser per provider.
 * Parsers are static and take a {@link Document}, so they are tested from saved pages.
 */
public class BooksModel implements com.fanok.audiobooks.interface_pacatge.books.BooksModel {

    @Override
    public Single<ProviderPage<BookPOJO>> getBooks(String url, int page) {
        return Single.fromCallable(() -> listing(url, page));
    }

    @Override
    public ProviderPage<BookPOJO> search(Provider provider, String query, int page) throws IOException {
        String url = SearchUrls.url(provider, SearchUrls.Category.BOOKS, query, page);
        if (url == null) {
            return ProviderPage.empty();
        }
        return explained(provider.parser.searchResults(provider.parser.fetch(url), page), query);
    }

    /**
     * Tells of every card that answers the query by none of its fields why the site found it, when its text on the
     * results page does ({@link BookPOJO#getFound}): an annotation, a second author. The texts are not kept.
     */
    public static ProviderPage<BookPOJO> explained(ProviderPage<BookPOJO> page, String query) {
        SearchRequest request = SearchRequest.anywhere(query);
        for (BookPOJO book : page.items) {
            String text = book.getCardText();
            book.setCardText(null);
            if (!SearchMatcher.score(SearchMatcher.Card.of(book), request).related) {
                // a JSON site's card has no text but its fields
                book.setFound(SearchMatcher.excerpt(query, text != null ? text
                        : book.getName() + " " + book.getAutor() + " " + book.getDesc()));
            }
        }
        return page;
    }

    ProviderPage<BookPOJO> listing(String url, int page) throws IOException {
        Provider provider = Provider.ofUrl(url);
        if (provider == null) {
            return ProviderPage.empty();
        }
        ProviderPage<BookPOJO> listed = provider.parser.loadListing(url, page);
        for (BookPOJO book : listed.items) {
            book.setCardText(null); // for a search only: a long list would hold every card's text
        }
        return listed;
    }
}
