---
paths:
  - "app/src/main/java/com/fanok/audiobooks/source/**"
  - "app/src/main/java/com/fanok/audiobooks/search/Provider.java"
  - "app/src/main/assets/sources/**"
  - "app/src/test/java/com/fanok/audiobooks/source/**"
  - "app/src/test/resources/fixtures/**"
---

# Site adapters

Map: `docs/index/source-engine.md`. Contract and checklist: `docs/howto.md` § "Adding an audiobook site".

- Everything site-specific is a `SourceParser` method. Read the default before overriding: most mean "the site
  lacks this", some do real work (`fetch`, `loadListing`, `searchResults`, `loadSeries`). Never add a host or site
  check to shared code (presenters, models, search, player, downloader); the few existing ones are deliberate.
- Parse methods are pure and static; all I/O goes through the adapter's `fetch` / `SiteHttp`. No I/O inside
  `Html.each` item parsers or in URL and capability hooks (`pageUrl`, `sorts`, `searchUrl`: called on the main
  thread). Loaders block and run off the main thread. Log with `java.util.logging`, not `android.util.Log`.
- A challenge page or HTTP error throws; an empty page is `EMPTY`; `tracks` never returns an empty list.
- No added request per page. Description, chapters and series share one fetch through `model/BookPages`.
- `Provider`: never reuse a `sourceId`, never rename `folder`, `prefValue` or `prefKey`; a mirror row points to a row above it;
  an adapter's constructor must not touch `Provider`.
- A new row needs: the deep-link host in `AndroidManifest.xml`, `assets/sources/<row lower case>/info.json` +
  `icon.webp` (size limits in `SourceInfoTest`), fixtures, an **appended** `BookPageFixtures.BOOK_PAGES` entry,
  `source/<Site>Test`, genre names in `app/src/test/resources/genres/names.tsv`.
- Fixtures: `fixtures/<site-kebab-case>/<kind>[-<detail>]-p<N>.html|json`. Tests never contact a site.
- A site's own `userAgent()`/`cookies()` are fine; the shared browser fingerprint is not yours to change.
- Access first (CLAUDE.md "Priorities"): the sites are hobbyist projects with certificates and servers that are
  often out of date. Never make a site that opens today harder to reach; a security or transport "fix" that could
  do that is not made.
