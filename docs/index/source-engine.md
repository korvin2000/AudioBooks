# Map: source engine (site adapters)

Package `source/` under `app/src/main/java/com/fanok/audiobooks/` (`M/` below), the registry `search/Provider`, the
site cards `app/src/main/assets/sources/<id>/`, `org/jsoup/helper/OkHttpExecutor`. `:N` is a line as of 8.6.5 —
re-grep before relying on it. Class one-liners: [classes.md](classes.md). Hub: [README.md](README.md). The how-to with
the full contract is [docs/howto.md](../howto.md) § "Adding an audiobook site" — read it before adding a site.

## Shape

There is **no data-driven engine**: every site is a hand-written Java adapter (`SourceParser`), 44 of them, each a row
of the enum `search/Provider`. `assets/sources/<id>/` holds only the site's card for the UI. Models fetch a page
through the adapter's `fetch`, pass the `Document` (HTML, or `net/JsonPage` for JSON sites) to the adapter's pure
parse methods and get a `ProviderPage` or POJOs back. Everything that differs between sites is a `SourceParser`
method — check each method's default before overriding: most mean "the site lacks this feature", some do real work
(`fetch` = GET, `loadListing` = fetch + parse, `searchResults` = parse as a listing, `loadSeries` = fetch through
`BookPages`). **New site behaviour goes into the adapter; do not add a site branch to shared code.** The few
existing shared exceptions are deliberate (`policy/DefaultCover` for audioboo covers, the screens listed in
`tasks/open-issues.md`).

| Piece | Role |
|---|---|
| `SourceParser` | The contract: 6 abstract methods (`listing`, `pageUrl`, `genres`, `searchUrl`, `description`, `tracks`) + ~45 defaults (network hooks `cookies`/`userAgent`/`postsPages`/`http2`/`hosts`/`referer`/`refererHosts`/`timeoutMs`, sorts and periods, people, search, series, comments, other narrations, other sites, `downloadsSharedFiles`, `mediaFileName`, `webUrl`) |
| `Sort` | Enum of every Order-menu sort (menu id, title, label, back-stack tag) |
| `Html` | `each`/`cards`/`rows` skip a broken item and keep the page; `lastPage`, `text`, `href`, `imgSrc`, `labelled`, `paragraphs` |
| `Json` | Lenient Gson reads (missing = `""`/0); a wrong shape is `IllegalStateException` |
| `Players` | Player-script JSON, XSPlayer (shared rule: a first `litres.ru` track → `FragmentOnlyException`, nothing to play with `blocked` → `BookRemovedException`; `mp3_url_prefix` needed only for relative files), Playerjs (inline, by URL, keyed `#2`; an encoded `#2`/`go.php` file decoded first; a single media file = one chapter, not fetched; DLE «audiobook-player» `[data-tracks]` read as its inline list), the `Chapters` builder |
| `Dle` | DataLife Engine sites: sorts as POST forms, `/page/N/` paging, search URL, news id, `videoOnly` |
| `CryptoJs`, `PageScripts` | CryptoJS-compatible AES (akniga, golosknig); runs a site's own scripts in a hidden WebView (akniga's passphrase) |
| Shared engines | Configured by a `Site` object, never by host checks: `Abmp3Engine` (`Abmp3`, `AudioKnigaBiz`, `BazaKnigInfo`), `Lis10book` (`Knizhin`, `AudioLib`), `Yakniga` (`TwoKnigi`; GraphQL), `Aukniga` (`Aubook`) |
| Adapters | DLE single-site (`AknigXyz`, `Audioboo`, `Audiokniga*`, `Audioknigi*`, `Audiomir`, `BazaKnig`, `Bookish`, `FourRead`, `SlushatKnigi`, `Slushkin`, …), other HTML (`Akniga`, `Knigavuhe`, `Izibuk`/`Biblus`/`Otrub`, `Knigoblud`, `Golosom`, `Uknig`, `Poleknig`, `Golosknig`, `Aknigi24`, `Audiobook24`, `Staroeradio`, `Mds`, `Aiaudiobooks`), JSON APIs (`AknigaMe`, `Bookinfo`) |
| `org.jsoup.helper.OkHttpExecutor` | Sends a site's pages over HTTP/2 through the app's OkHttp when `http2()` is true (today only `SlushatKnigi`). Lives in jsoup's package because the contract is package-private; tied to jsoup 1.21.2 |

## Flows

1. **Listing.** `BooksPresenter` → `parser.pageUrl` → `BooksModel.getBooks` → `Provider.ofUrl(url).parser.loadListing`
   → default `listing(fetch(url), …)` → `SiteHttp.get` → the site's static `parseListing` → `Html.cards` →
   `ProviderPage.of(items, hasMore[, rawCards])`. The Order menu is `parser.sorts(url)`; a pick goes through
   `search/ListingFilters` to `sortUrl`, `genreOf`, `inGenre`, `withPeriod`, `withDuration`.
2. **Book page.** `BookDescriptionModel` → `BookPages.get(url, parser::fetch)` → `parser.description` (an empty title
   is an `IOException`) → `recommendations` → `probeOtherReaders` (only if `probesOtherReaders()`). A deep-linked
   book's card comes from `parser.book`.
3. **Chapters.** `AudioModel.getAudio` (same `BookPages` entry) → `loadRetrying` → `parser.tracks(doc, base,
   requestedUrl)` → `Players.*` or `SiteHttp.xhr` → `Chapters.done` (throws when nothing is playable). A parse failure
   that is not a takedown: the page is forgotten and loaded once more; a transient network error: one retry after
   1.5 s; takedown text → `BookRemovedException`.
4. **Search.** `BooksModel.search` → `SearchUrls.url` → `parser.searchUrl(BOOKS, q, page)` → `fetch` →
   `searchResults` (default: parse as a listing). Multi-site: one source per provider with timeout
   `Provider.requestSeconds()` ([net-search.md](net-search.md) flow 4). People: `AutorsModel` → `searchPeople`.
   "On other sites": `otherSourceTerms` → `otherSourceSearchUrl` → `otherSourceHits`.
5. **Registration and selection.** Each enum row builds `new <Site>()`. URL → site: `Provider.ofUrl` (host after
   `Url.canonical` applies `HOST_ALIASES`). Network policy: `ofNetworkHost`, `refererOf` from the adapter's `hosts`,
   `refererHosts`, `referer`. Enabled sites: pref `pref_sources` = `"a,b|c"` (active before `|`; a new site starts
   inactive at the end; 13 active by default). Catalogue source: pref `sorce_books` = the row's `prefValue` →
   `Consts.getSOURCE()` → `Provider.current()`.
6. **Site card.** `search/SourceInfo.of` reads `assets/sources/<row name lower case>/info.json` (Gson, cached per
   process; missing or broken → null + a log line). Keys: `tagline`, `about` (required), `updates`, `books`,
   `booksAt`, `country`, `cdn`, `since`, `blocked` (RU/UA/WEST/OTHER), `mirrors`, `fragments`, `takedowns`, `related`,
   `added`, `accent`, `pluses`, `minuses`. No version field. Pictures: `icon.webp`, optional `cover.webp`.
   `SourceInfoTest` enforces: `about` 150–400 chars, `info.json` ≤ 2 KB, icon ≤ 5 KB, cover ≤ 12 KB, every row has a
   folder and every folder a row.

## Invariants and traps

- **Errors:** a challenge or HTTP error must throw, never return an empty page. No cards = `EMPTY`; a page whose
  cards were all filtered keeps `rawCards` so paging continues. A search page that says nothing was found and lists
  other books (popular, recommended) is `EMPTY` too (`Uknig.parseSearch`). Build cards through `Html.cards`: it keeps
  each card's text, by which the search tells why a site found it. `tracks` is never empty. Item parsers inside
  `Html.each` do no I/O. Nothing to play, as the site says (all in the root package, none retried): taken down →
  `BookRemovedException`; sold, only a trial fragment (LitRes, subscription) → its subclass `FragmentOnlyException`
  (with the trial's chapters where they were parsed: XSPlayer, Golosom, Aukniga, Knigavuhe, Bookinfo, Lis10book/Knizhin playlist — «Слушать фрагмент»);
  only a video → `VideoOnlyException`; no audio at all (Bookinfo's text book) → `NoAudioException`; refused for now →
  `BookUnavailableException`.
- **"Not one extra request"**: a change must not add a request per page (owner rule, `tasks/plan.md` §12.2).
  `BookPages` gives description, chapters and the default `loadSeries` one fetch for 60 s (≤4 pages, each caller gets
  a copy).
- **Adapters are "stateless" but some hold process-wide state:** learned DLE category ids (`AknigXyz`,
  `AudioknigiCc`, `Bookish`, `BazaKnig`), audioboo's Cloudflare clearance, slushat-knigi's check cookie, akniga's
  passphrases (in prefs), aiaudiobooks' search index (re-read after an hour, its `max-age`). Request order matters there (`AknigXyz`: plain GET until the category id is known, then
  POST).
- **Enum rules:** an adapter's constructor must not touch `Provider`; a mirror row points to a row declared above it.
  Never reuse a `sourceId` or rename `folder`, `prefValue` or `prefKey` (all persisted; `prefKey` is the per-site
  search checkbox and is synced).
- **Threading:** loaders (`fetch`, `loadListing`, `description`, `tracks`, `loadSeries`, …) block and run off the
  main thread; `tracks` may fetch a playlist. URL and capability hooks (`pageUrl`, `sorts`, `searchUrl`, …) have
  synchronous callers on the main thread and must stay free of I/O, as must item parsers. `PageScripts` refuses the
  main thread and JVM tests, waits up to 20 s, and runs site scripts in an isolated WebView (network loads, file and
  content access off, no JavaScript interface) — keep it isolated.
- **Sort URLs are keys:** `Dle.fetch` POSTs any URL carrying `dlenewssortby`; the app URL stays the cache and
  back-stack key. API sites rewrite URLs in `fetch` (`Yakniga` → GraphQL POST, invented `AUTHORS`/`READERS` URLs;
  `Lis10book`, `Bookinfo` map public URLs to API URLs). A site that searches only in its own page script gets the
  search done on the device: `Aiaudiobooks.searchUrl` is a synthetic `/search-index.json?q=…&page=N` (authors
  `?in=authors&q=…`), whose `fetch` matches and slices the site's downloaded index (`find`) into a small JSON page.
- Parsers log through `java.util.logging` (unit-tested paths must not call `android.util.Log`).
- `Abmp3`'s static `parse*` methods are test seams over a private instance, not a second parser. Audioboo's drawer
  uses the index URL for all four sections on purpose.
- A site's `userAgent()` and `cookies()` go to its own host only; the fingerprint itself changes only in
  `net/BrowserHeaders` and `Consts.USER_AGENT`, on the owner's request.
- `res/raw/config.js` (CryptoJS) and `decode.js` have no code reference (their jobs are done in `CryptoJs` and
  `BazaKnig`); probably dead — unverified. `Sort.POPULAR_YEAR`/`RATING_YEAR` reuse the Month back-stack tags;
  intent unknown.

## To change X, touch

| Change | Files |
|---|---|
| Add a site | `source/<Site>.java implements SourceParser` (static pure parsers) → `search/Provider` row (new `sourceId`, folder, URLs, optional mirror) → deep-link host in `LoadBook`'s filter in `AndroidManifest.xml` (+ old hosts in `Url.HOST_ALIASES`) → `assets/sources/<row lower case>/` (`info.json`, `icon.webp`, opt. `cover.webp`) → fixtures + **append** to `BookPageFixtures.BOOK_PAGES` (tests index it by position) → `source/<Site>Test` → genre names in `app/src/test/resources/genres/names.tsv` |
| Site on an existing engine | a new `Site` configuration + a thin subclass |
| New capability | a default method on `SourceParser` (default = absent) + its consumer in model/search/presenter; never a site branch in shared code |
| New sort / player format | a `Sort` row + string + menu id / a helper in `Players` |

## Tests

`app/src/test/java/com/fanok/audiobooks/source/` (67 classes). Cross-site: `SourceContractTest` (every row, no
fixtures: deep-link host, page 2, sorts stay on host, period round trips, search paging, network hosts, timeout,
folder), `SourceParserDefaultsTest`, `SortTest`, `JsonTest`, `PlayerjsKeyedTest`. Per site: `<Site>Test` on fixtures;
older sites also `<Site>MenuTest` (pins the Order menu to the pre-refactor menus). Helpers: `BookPageFixtures`
(`load`, `json`, `empty`, `response`), `source/PlaylistServer` (one-shot loopback server recording the Referer),
`LiveDumpTest` (real sites; skipped unless `LIVE_DUMP_DIR` is set), `LiveSearchTest` (every site's answers to a list
of queries, marked by relevance; skipped unless `LIVE_SEARCH_DIR` is set, parses pages already saved without a request).

Fixtures: `app/src/test/resources/fixtures/<site-kebab-case>/<kind>[-<detail>]-p<N>.html|json`
(`listing-index-p1.html`, `search-1984-p1.html`, `book.html`, `playlist.json`). 46 folders: baza-knig.top has both
`bazaknig/` and `baza-knig/`; `fantlab/` belongs to `search/Narrators`.

One class: `.\gradlew.bat :app:testDebugUnitTest --tests "com.fanok.audiobooks.source.UknigTest"` (see CLAUDE.md for
the `g.ps1` wrapper).

## Docs

- [docs/howto.md](../howto.md) — "Adding an audiobook site" (contract, first-release scope, samples `Uknig`,
  `AknigXyz`, registration points), "How the app talks to sites".
- [docs/http-clients.md](../http-clients.md) — §1 `SiteHttp` and the site-specific rules.
- `tasks/plan.md` §12.5–12.14 — the contract as decided and what each release added.
- `tasks/open-issues.md` — current limits of the adapters, fragile spots, the deliberate site branches in shared
  code.
- `docs/new-audiobook-sources.ru.md` — older research (29 Oct 2026); out of date on sorts, periods, shared MP3, page
  JavaScript and the site count. History only.
