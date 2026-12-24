package com.fanok.audiobooks.source;

import static org.junit.Assume.assumeTrue;

import com.fanok.audiobooks.model.BooksModel;
import com.fanok.audiobooks.net.JsonPage;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.search.ProviderPage;
import com.fanok.audiobooks.search.SearchMatcher;
import com.fanok.audiobooks.search.SearchRequest;
import com.fanok.audiobooks.search.SearchUrls;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Opt-in live check of what every site's book search answers, never in CI: {@code LIVE_SEARCH_DIR=<dir>} with
 * {@code <dir>/queries.txt} (one query a line, UTF-8) and optionally {@code LIVE_SEARCH_SITES=AKNIGA,UKNIG} and
 * {@code LIVE_SEARCH_PAGES=2}. Writes {@code <dir>/<SITE>.txt}: per query and page the status, whether the site
 * claims a next page, and its cards marked by how they answer the query ({@code +} every word, {@code ~} enough of
 * them, {@code ?} in the site's text of the card alone, {@code -} not at all: hidden), and the pages themselves to
 * {@code <dir>/pages/}. A page already there is parsed again instead of asked for, so a change of the code is checked
 * on the same answers without a request; delete it to ask anew. Sites run in parallel, a site's requests one after
 * another with a pause.
 */
public class LiveSearchTest {

    private static final long PAUSE_MS = 4_000;

    @Test
    public void search() throws Exception {
        String dir = System.getenv("LIVE_SEARCH_DIR");
        assumeTrue("set LIVE_SEARCH_DIR to run the live check", dir != null);
        String only = System.getenv("LIVE_SEARCH_SITES");
        String pages = System.getenv("LIVE_SEARCH_PAGES");
        int last = pages == null ? 1 : Integer.parseInt(pages);
        List<String> queries = Files.readAllLines(new File(dir, "queries.txt").toPath(), StandardCharsets.UTF_8);
        new File(dir, "pages").mkdirs();
        ExecutorService pool = Executors.newFixedThreadPool(12);
        for (Provider p : Provider.values()) {
            if (only == null || Arrays.asList(only.split(",")).contains(p.name())) {
                pool.execute(() -> site(p, queries, last, new File(dir)));
            }
        }
        pool.shutdown();
        pool.awaitTermination(1, TimeUnit.HOURS);
    }

    private static void site(Provider p, List<String> queries, int last, File dir) {
        StringBuilder out = new StringBuilder();
        for (int q = 0; q < queries.size(); q++) {
            String query = queries.get(q).trim();
            boolean more = !query.isEmpty();
            for (int page = 1; more && page <= last; page++) {
                boolean[] asked = new boolean[1];
                more = page(p, query, page, new File(dir, "pages/" + p.name() + "-q" + (q + 1) + "-p" + page), out,
                        asked);
                try {
                    Files.write(new File(dir, p.name() + ".txt").toPath(),
                            out.toString().getBytes(StandardCharsets.UTF_8));
                    if (asked[0]) {
                        Thread.sleep(PAUSE_MS);
                    }
                } catch (Exception e) {
                    return;
                }
            }
        }
    }

    /** Whether the site has the next page; {@code asked[0]}: the site was asked, not the saved page parsed. */
    private static boolean page(Provider p, String query, int page, File save, StringBuilder out, boolean[] asked) {
        String url = SearchUrls.url(p, SearchUrls.Category.BOOKS, query, page);
        long start = System.nanoTime();
        ProviderPage<BookPOJO> found;
        try {
            File savedJson = new File(save.getPath() + ".json");
            File savedHtml = new File(save.getPath() + ".html");
            Document doc;
            if (savedJson.exists()) {
                doc = JsonPage.parse(url, text(savedJson));
            } else if (savedHtml.exists()) {
                doc = Jsoup.parse(text(savedHtml), url);
            } else {
                asked[0] = true;
                doc = p.parser.fetch(url);
                boolean json = doc instanceof JsonPage;
                Files.write((json ? savedJson : savedHtml).toPath(),
                        (json ? JsonPage.of(doc).toString() : doc.outerHtml()).getBytes(StandardCharsets.UTF_8));
            }
            found = BooksModel.explained(p.parser.searchResults(doc, page), query);
        } catch (Throwable t) {
            found = ProviderPage.failed(t);
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        int[] n = new int[4];
        StringBuilder cards = new StringBuilder();
        for (BookPOJO b : found.items) {
            SearchMatcher.Match m = SearchMatcher.score(SearchMatcher.Card.of(b), SearchRequest.anywhere(query));
            int kind = m.covered ? 0 : m.related ? 1 : b.getFound() != null ? 2 : 3;
            n[kind]++;
            cards.append("  ").append("+~?-".charAt(kind)).append(' ').append(b.getName()).append(" | ")
                    .append(b.getAutor()).append(" | ").append(b.getSeries()).append(" | ").append(b.getArtist())
                    .append(" | ").append(b.getUrl()).append(b.getFound() == null ? "" : " | " + b.getFound())
                    .append('\n');
        }
        out.append(String.format(Locale.ROOT, "== [%s] p%d %s more=%s all=%d some=%d text=%d none=%d %dms %s%s%n", query, page,
                found.status, found.hasMore, n[0], n[1], n[2], n[3], ms, url,
                found.message == null ? "" : " ! " + found.message)).append(cards);
        return found.hasMore;
    }

    private static String text(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
