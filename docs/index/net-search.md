# Map: networking, search, policy, region

Packages `net/`, `search/`, `policy/`, `region/` under `app/src/main/java/com/fanok/audiobooks/` (paths below are
relative to it; `:N` is a line as of 8.6.5 — re-grep before relying on it). Class one-liners:
[classes.md](classes.md). Hub: [README.md](README.md). The full HTTP reference is
[docs/http-clients.md](../http-clients.md) — read it before touching `net/`.

## What lives where

| Package | Holds |
|---|---|
| `net/` | All HTTP plumbing. `SiteHttp` (jsoup page fetch, per-host cookie jar, challenge/429 classification), `BrowserHeaders` (the browser fingerprint, derived from the UA in use), `AppProxy` (process-wide routing, three modes: off, the built-in proxy whose server «Свой прокси» can replace, an automatically found public one; per-site direct set), `ProxyFinder` + `ProxySources` + `ProxyCandidate` (automatic mode), `ProxyConfig`, `RouteOffer`, `MemoryCookieJar`, `Covers` (Glide model with the site's Referer), `JsonPage`/`JsonSlice` (JSON shaped as a jsoup `Document`), `RateLimitedException` |
| `search/` | `Provider` (enum: the site registry), `Sources` (active set and order; the disabled sites, `PREF_DISABLED`, are in none of its lists), `SourceInfo` (`assets/sources/<id>/info.json`), `SourceProbe`/`SourceHealth` (availability of a site), `BookAvailability` (of a found book on its site), the multi-source engine (`SearchSession` → `ProviderPage` → `TextNorm`/`StringSim` → `SearchMatcher` → `SearchGrouper` → `SearchOrder` → `SearchUi.reduce`), `SearchSnapshot`, `SearchPlates`, `PersonSearch`, `PeopleIndex` (`assets/people/people.bin`), `Narrators` (fantlab), `Genre*`, `ListingCursor`/`ListingFilters`/`SearchUrls` |
| `policy/` | What a user may see: `ParentalControl` (genre allow-list, salted PIN, lockout), covers (`DefaultCover` gradient, `EmbeddedCover` ID3 cover from archive.org audio, `OwnCover`) |
| `region/` | One check per process of the connection's region (`Region`: OTHER, RUSSIA, UKRAINE, WEST) on the device's own route: `AppRegion`, `RegionCheck`, `IpRegions` (IPRT 2 table `assets/region/ip-regions.bin`), `Stun`, `DirectNet` |

TLS today: catalogue, media and app clients use the platform's validation plus the
`res/xml/network_security_config.xml` anchors (system + ISRG Root X1/X2, `res/raw/isrg_root_x*.txt`), cleartext off;
the anonymous friends transport ([friends.md](friends.md)) retries with lenient validation and has its own wire
headers. **This is the present state, not a rule to defend:** by owner policy (`INTENT.md`, "Priority order")
reaching a source, stability and speed outrank certificate, hostname and protocol checks — relax a check that
blocks access, and never ship a change (a security fix included) that makes a reachable site less reachable.
Exceptions that keep validation: the cloud-sync client and the updater's signer check. The three `assets/*.ovpn` files and the
`vpn_titles`/`vpn_values` arrays have no code reference (probably dead legacy; unverified).

## Flows

1. **Site page.** Adapter → `SiteHttp.get` → `connect` (`BrowserHeaders.asBrowser(userAgentOf)`, jar cookies,
   `parser.cookies()` for its own host only, `parser.timeoutMs()`) → `execute` (`executePosted` with manual redirects
   for `postsPages()` sites) → `executeOnce` (`limitedFor`, `asXhrIfAjax`, `routeOf`, `AppProxy.autoProxyFor`,
   `readFully`) → `parse`. `routeOf`: a request whose Referer is a direct site's page, to a host of no site (its
   playlist on a shared CDN), gets `AppProxy.deviceProxy` per request; then no proxy hint is reported. `/__bgate` →
   `CookesExeption`; 403/429 → `AppProxy.reportSuspect`. HTTP/2 sites go through
   `org.jsoup.helper.OkHttpExecutor`.
2. **Shared OkHttp client** (`App.onCreate`), in order: image guard (`DefaultCover.replaces` → synthetic 404),
   default headers (UA, `BrowserHeaders.resource`, `Provider.refererOf`), event listener →
   `AppProxy.reportConnectFailure`/`reportTransportFailure`, `fastFallback(false)`, proxy login kept on the proxy.
   Users: media (`AppProxy.mediaClient`), Picasso, `EmbeddedCover`, `Updater`. Glide gets `Covers.glide`.
3. **Proxy.** `App.onCreate` → `Sources.load` → `AppProxy.install` (`ProxySelector.setDefault(new Selector)` +
   `Authenticator`). A change of `PREF_MODE`, `PREF_DIRECT`, the built-in server or the default network (`App`) →
   `AppProxy.routeChanged` (`App.evictConnections` + `installSelector` + `SiteHttp.clearLimits` of every host); the
   automatic proxy in use (the finder's switch) → `AppProxy.autoProxyChanged` (the same, but only the proxied hosts'
   429 waits go). `ProxyFinder.confirmSite` does not ask a host waiting out a 429 through the proxy in use, only the spare. `Selector.select` (`AppProxy.isProxied`): a web host follows the mode (the proxy route) **unless**
   `Provider.ofNetworkHost` maps it to a source in the direct set (`PREF_DIRECT`; covers the site's subdomains and
   `SourceParser.hosts()`); an unknown host, e.g. a shared CDN, follows the mode too. The mode's proxies are followed by the
   captured system selector's route (a dead proxy falls back to it); if the mode supplies no route, that route alone. A source's route is the user's (`PREF_MANUAL`) or
   else the region default. Media of a book follow the **book's** source (`AppProxy.mediaClient`), even when the
   audio host is a CDN shared with another site — do not reclassify media by CDN host. Auto mode: `ProxyFinder.proxiesForRequest` (current + 2 spares);
   a scan = `fetchAll` (direct) → `ProxySources.select` → `discover` (against `CONTROLS`) → `siteCheck`. No single
   site or control server decides: `siteCheck` ranks by the first of `targetsOf` (the selected site, then the next
   active ones on the proxy, 3 at most) that serves a shortlisted proxy; one with no answer below 500 is passed over
   for `SITE_DOWN_MS` (scans and comparisons), a 4xx wall only passes the ranking on. `discover` writes off a control
   server that failed `WRITE_OFF_AFTER` checks and passed none while another passed; confirmations ask the servers
   that answered through a proxy last first (`controlOkAt`), and a judging server that fails directly, or passes
   directly while no spare passes it, hands the last word to a third operator's (`confirmTransport`).
4. **Cross-source search.** Queries the active sites whose search checkbox (`Provider.prefKey`) is on, at most 13
   requests at a time. `presenter/SearchbalePresenter.startBooksSearch` → `SearchSession.search` → per source
   `BooksModel.search` → `SearchUrls.url` → `parser.fetch` → `searchResults` on io, timeout
   `max(20 s, requestSeconds())`, `onErrorReturn(ProviderPage::failed)`, `merge(MAX_PARALLEL=13)` → main. `apply`:
   drops old generations, auto-retries a 429 with a wait ≤ 10 s once, dedups by `Url.canonical`, retries an empty
   page 1 once in the other letter case, asks the next page at once after a page of only filtered cards (OK, 0
   kept, a next page; at most `FILTERED_SKIPS` = 2 a load). Then `SearchUi.Input` → `throttleLatest(300 ms)` → `SearchUi.reduce`
   (score, leave out the unrelated, group, chips, pass DONE/PARTIAL/FAILED, why empty) → `show`; `save` →
   `SearchSnapshot.Store`.
   **Unrelated cards.** Sites answer what they cannot match with other books: popular ones, any book with one word or
   a similar one, a match in a text the card does not show. `SearchMatcher.Match.related`: all significant words in
   the card's fields, or at least half of them for sure (a prefix shorter than 6 letters is not: "Дэви" is no
   "Дэвид"). Else `BooksModel.explained` looks for all the words in the site's own text of the card
   (`BookPOJO.getCardText`, set by `Html.cards`, dropped at once) and keeps the words around as `getFound`, shown on
   the row. `SearchUi.unrelated` leaves out the rest, but for cards grouped with a related card of the same work
   (`Input.relatedOnly`: a search anywhere, never a person's books; pref `search_related_only`, menu «Скрывать не по
   запросу»). A site's chip counts only what is left, so a site with nothing else says it found nothing, and it is
   not asked for more pages after `UNRELATED_RUN` such cards in a row (a short list loads pages by itself); the summary
   counts the hidden ones and «Всё равно показать» shows them. No request is added.
   **Browser checks.** A source answered with a challenge keeps the refused page (`SearchSession.State.challengedUrl`
   → `SearchUi.Chip`); for a site of `ActivityCookies.passes` the screen offers «Пройти» once a search (a snackbar, then
   the summary's button, always on the site's tab), and a passed check retries that source alone.
   **Does the book still play there.** The open list of a work's recordings (`activity/NarrationsDialog`) checks its
   cards at once, «Проверить снова» asks all of them again, past the `BookPages` copies: `BookAvailability.check` →
   `AudioModel.loadOnce` per card (6 sites at a time, one card of a site at a time, 30 s or the site's budget; closing
   the list ends it) → `Result` → `Board` (states, counts, the order: unavailable rows go below once their recording is answered). Only what
   the site says of the book (`BookRemovedException` and its kinds, `BookUnavailableException`, 404/410) is UNAVAILABLE;
   no answer, a 429, a challenge or an unreadable page is UNKNOWN, never "removed". Its requests are
   `SiteHttp.optional`: a 429 they get does not hold up the book the listener opens next. Results are kept an hour in
   memory; opening a book (`BookPresenter.fetchAudio`) teaches them too. Numbers shown count every site
   (`SearchGrouper.sites`), the order of results counts catalogs (mirrors once, `catalogs`).
   The search menu's series filter (`search_series_only`) keeps books whose cards carry a series name or link.
   Grouped results can use metadata from any offer in the group. Source tabs use only their own cards.
   The main book feed and source catalogs share `listing_series_only`. `BooksPresenter` refilters the loaded cards and
   uses the listing's bounded pagination to find more matches.
5. **Region → routes.** `MainActivity` → `AppRegion.start` → after 5 s `RegionCheck.run` (country services → IP table
   by device address/STUN/IP echo → telephony/time zone) → region prefs → `AppProxy.applyRegionDefaults`
   (`SourceInfo.blockedIn(region)`; hand-set sites are skipped) → `PREF_DIRECT`. Checked again once when a VPN comes or goes,
   or when another default network is validated (`App`'s network callback → `AppRegion.networkMoved`/`networkChanged`;
   one check at a time, the start's included); a start that guessed (offline: SIM, time zone) checks again on the first
   validated network, a re-check that only guessed keeps the last result and routes. A failed listing →
   `BooksPresenter.offerRoute` → `RouteOffer`; a failed try restores the route and its hand-set flag (`AppProxy.setRoute`).
6. **Policy.** `ParentalControl.isAllowed`: `Genre.allOf(book.getGenre()) ⊆ allowedGenres`. Covers: `OwnCover` →
   `DefaultCover.replaces` → `EmbeddedCover.cached`, else the gradient.

## Invariants and traps

- `AppProxy.install` must run before any OkHttp client exists. Each route change installs a **new** `Selector`
  instance (HttpURLConnection would reuse a pooled old-route connection). The read of `listener` there is a deliberate
  workaround for R8 dropping the weakly held listener.
- **Fingerprint consistency:** every header is derived from the UA in use; a site's own UA and cookies go to its own
  host only; page vs XHR is decided per request by `X-Requested-With`; `Accept-Encoding` is never set. Change the
  fingerprint only in `Consts.USER_AGENT` and `net/BrowserHeaders`, and only when the owner asks (CLAUDE.md).
- Cookies: no jar write after a cross-host redirect; two separate jars (jsoup `JAR`, `MemoryCookieJar`); both are
  process-static, as are `LIMITED_UNTIL` (cleared on a route change, its own hosts only; never set by an optional
  request, `SiteHttp.optional`), `RouteOffer.offered`, the `DefaultCover` palette, `SourceHealth.CHECKS`, `BookAvailability.KNOWN`.
- No cut pages: an oversized body is refused, an interrupted thread raises `InterruptedIOException`, a 503
  `Retry-After` is not stored.
- Audioboo: pages are POST only (the finder's site check POSTs too); its images are never requested with GET
  (`DefaultCover` replaces them); `EmbeddedCover` reads only archive.org audio.
- Routes of the special clients differ on purpose — keep each as it is: `region/DirectNet` and the cloud-sync client
  are direct and cookie-free; `ProxyFinder` fetches its lists and the comparison probe directly, but a candidate's
  control check must cross the candidate proxy; the updater starts with the shared app client and can fall back to
  a configured proxy and a device route (its forum client uses WebView cookies); the friends network builds its own
  clients on `AppProxy.inUse` (the mode's proxy now: built-in, or the automatic mode's verified one) and, in the automatic
  mode, `AppProxy.spares` (its verified spares, read without starting a search: `ProxyFinder.proxiesNow`), never the selector.
- A site's `"blocked"` in `info.json` has three states: missing = unknown, `[]` = clear everywhere, a listed region =
  blocked there. Treating unknown as clear changes users' routes.
- `SearchSession` runs wholly on the main scheduler with a generation counter; `merge` subscribes lazily, so a
  source's timeout starts when it gets a slot. Ordering is deterministic (comparators end on the group id; grouping
  does not depend on arrival order).
- Persisted names and codes that must not change: `Genre.name()` values, the pref key `"sorce_books"`, `Provider`
  `prefValue`, `prefKey` (the per-site search checkbox, also synced), `sourceId` and `folder`, `Region` ordinals (the
  IP table's code). `Region.WEST_COUNTRIES` must stay
  in step with `tools/region/build_ip_regions.py`; `ip-regions.bin` must stay uncompressed in the APK
  (`noCompress 'bin'`).
- Parental control: every **recognised** genre of a book must be allowed; a book with an unknown or missing genre
  passes (documented in `ParentalControl.isAllowed`). `EROTICA` dominates genre matching. A migrated legacy
  allow-list is dropped until the user grants the genres again. No route offer on a 429.

## To change X, touch

| Change | Files |
|---|---|
| New site | see [source-engine.md](source-engine.md) |
| Fingerprint | `Consts.USER_AGENT`, `net/BrowserHeaders.java` (owner request only) |
| Proxy lists, controls, timeouts | `ProxySources.ALL`, `ProxyFinder.CONTROLS` and its constants |
| Region rules | `Region.WEST_COUNTRIES` + `tools/region/build_ip_regions.py` → regenerate the asset; geolocation services in `RegionCheck`; a site's default route = `"blocked"` in its `info.json` |
| Search status or chip | `ProviderPage.Status` + `failed`, `SearchUi.ChipKind` + `kind()`, `SourceHealth.encode` |
| What a row says of a book's availability | `BookAvailability.failed` (error → state and `availability_*` string), `NarrationsDialog.showState` |
| Ranking | `SearchMatcher`, `WordForms` (case endings, Latin ↔ Cyrillic names), `SearchGrouper` constants, `SearchOrder.Sort` |
| What counts as unrelated to the query | `SearchMatcher.Match.related`/`isSure`/`excerpt`, `SearchUi.unrelated`; a site that says "nothing found, but here is…" → `EMPTY` in its adapter (`Uknig.parseSearch`) |
| A site whose covers are never requested | `DefaultCover.replaces` |

## Tests

`app/src/test/java/com/fanok/audiobooks/{net,search,policy,region}/`. No MockWebServer: network code is tested
through package-private seams (`ProxyFinder.Network`, `RegionCheck.Net`, `PersonSearch.Net`, `SourceProbe.Loader`,
`ParentalControl.Store`, `IpRegions.Source`) and pure static helpers. Reusable: `net/FakePrefs` (in-memory
`SharedPreferences`), RxJava `TestScheduler` in `SearchSessionTest`. `SourceInfoTest`, `PeopleIndexTest`,
`NarratorsTest`, `IpRegionsTest` read the real assets. `IsrgRootTest` pins the anchor hashes. `source/LiveDumpTest`
and `source/LiveSearchTest` (what every site's search answers) are live and opt-in.

## Docs

- [docs/http-clients.md](../http-clients.md) — live: every stack, who uses it, invariants, where to change things.
  Note from it: playback, like downloads, uses the HTTP/1.1 copy of the shared client (`App.getDownloadHttpClient`).
- [tasks/search-plan.md](../../tasks/search-plan.md) — concept, decisions (§2 still hold), status and what is left.
- `search-refactoring.md` (repo root, 200 KB) — historical design, but still the normative reference for the search
  algorithms: Javadoc cites its §6.2, §6.4, §6.5, §8, §9 and Appendix A. Grep its headings, never read it whole.
- `search-optimization.md` (root, 190 KB) — historical background analysis.
- [tools/region/iprt.md](../../tools/region/iprt.md) — live format spec of IPRT 2.
