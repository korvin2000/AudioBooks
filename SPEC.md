# SPEC — what AudioBooks is and how it is built

State as of **8.7.1** (versionCode 124, 2026-12-24). Why: [INTENT.md](INTENT.md). Status: [PLAN.md](PLAN.md).
Details per area: [docs/index/README.md](docs/index/README.md). Authoritative values: `app/build.gradle`,
`build.gradle`, `gradle/wrapper/gradle-wrapper.properties`.

## Product

| Capability | Summary | Map |
|---|---|---|
| Catalogues | 44 site adapters (`search/Provider` rows; mirrors included); 13 are active at first, the user can enable more and picks one for browsing. Listings by genre, author, narrator, collections; sorts, periods, duration filters per site | [source-engine](docs/index/source-engine.md) |
| Search | One query across the active, search-enabled sites, up to 13 requests at a time; results normalised, scored, those unrelated to the query left out (counted, shown on request), grouped into works and narrations, sorted; the choice of a work's narration and site checks where the book still plays; partial failures shown per site; the last search is kept | [net-search](docs/index/net-search.md) |
| Book screen | Description, chapters, series, comments, other narrations, the same book on other sites, bookmarks, share and deep links | [ui](docs/index/ui.md) |
| Player | Background playback (Media3 ExoPlayer, MP3 and HLS), speed 0.25–2.5, seek buttons («Кнопки плеера»), sleep timer with fade and shake-to-continue, equalizer, skip silence, balance, cover player, car mode, Android Auto browse, launcher widgets | [playback-sync](docs/index/playback-sync.md) |
| Offline | Download chapters or whole books, export to a folder or SAF tree, renewal of expired links, «Загрузки» manager | [playback-sync](docs/index/playback-sync.md) |
| Library | Favourites (books, authors, narrators, genres), history with listened status, «Загруженные», backup and restore to JSON, import from knigavuhe and akniga | [core-data](docs/index/core-data.md) |
| Cloud sync | Library, history, people, positions and settings in one file on Google Drive (appData) or Yandex Disk; three-way merge | [playback-sync](docs/index/playback-sync.md) |
| Reachability | Proxy modes: off, the built-in proxy (or the user's own server, «Свой прокси»), or an automatically found public proxy; each site goes direct or through it; a region check sets the defaults; daily availability check of sources | [net-search](docs/index/net-search.md) |
| Friends network | Friends by name and code, online state, current book, lists, messages; relay, Yandex window and DHT transports. The relay and protocol guide are a separate project (`C:\work2000\p2p`) | [friends](docs/index/friends.md), [both projects](docs/friends-network.md) |
| Safety | Parental control (genre allow-list, PIN; a book of unknown genre passes), in-app updater that verifies package, version and signer (and the hash when one is published) | [net-search](docs/index/net-search.md), [playback-sync](docs/index/playback-sync.md) |
| Devices | Phone, tablet (sw600dp, sw720dp), Android TV (`layout-television`, D-pad), Android Auto; themes dark, light, black; font scale | [ui](docs/index/ui.md) |

## Tech stack

| Item | Value |
|---|---|
| Language | Java, source level 8 with core-library desugaring; XML layouts. No Kotlin |
| Build | Gradle wrapper 8.13, Android Gradle Plugin 8.13.2, JDK 17; single module `app` |
| SDK | min 24, target 34, compile 36; ABIs `arm64-v8a`, `armeabi-v7a`, `x86_64` |
| Ids | `applicationId com.fanok.books`, namespace `com.fanok.audiobooks` |
| Playback | Media3 ExoPlayer 1.9 (+ HLS, OkHttp data source), `androidx.media` for the session and browser service |
| Network | OkHttp 5.3, jsoup 1.21.2 (pages), Glide 5 (list covers), Picasso 2.7 (other images), WebView (browser checks, logins, site scripts) |
| Data | Room 2.8 (`audioBooksDB`, v21) with RxJava 2 bindings, Gson, SharedPreferences |
| UI | AppCompat, Material 1.13, Moxy-X 1.7 (MVP), view binding (most layouts opt out), Slidr, PhotoView |
| Async | RxJava 2 + RxAndroid; a few dedicated executors and worker threads |
| Crypto | BouncyCastle `bcprov-jdk18on` lightweight API (friends network) |
| Sign-in | Play Services Auth (Google Drive `drive.appdata`), Yandex LoginSDK (`YANDEX_CLIENT_ID` in `gradle.properties`) |
| Release | R8 minify + resource shrink; signing from the git-ignored `keystore.properties`; `resourceConfigurations ['ru']`; `noCompress 'bin'` |
| Debug | LeakCanary 2.14, StrictMode logging |
| Tests | JUnit 4 on the JVM (~2040 tests), okhttp-tls, sqlite-jdbc; AndroidX Test + Room testing on device |
| CI | GitHub Actions: `build.yml` (tests, lint, debug APK; skipped for docs-only changes), `release.yml` (tag `v<versionName>` → signed APK, AAB, checksums) |
| Dev tools | Python scripts in `tools/` (`people`, `region`, `docmap`) |

## Architecture

MVP with Moxy over a source-adapter engine, one process, one module.

```
View (Activity/Fragment, Moxy MvpView) → Presenter (RxJava: io → main) → Model
   Model → search/Provider (enum registry) → source/<Site> implements SourceParser
              fetch: net/SiteHttp (jsoup; BrowserHeaders; AppProxy route)   parse: pure static, fixture-tested
   Model → room/AppDatabase (DAOs) · pojo/StorageUtil (STORAGE prefs)
Playback: BookPresenter → service/MediaPlayerService (one ExoPlayer) → util/DownloadUtil → Media3 cache / network
Followers of the player's checkpoints: sync/CloudSync, friends/Engine
```

| Layer | Packages | Rule |
|---|---|---|
| UI | `activity`, `fragment`, `adapter`, `widgets`, `android_equalizer`, `friends/ui` | Layout variants share ids; logic goes into pure helpers |
| Presentation | `presenter`, `interface_pacatge` | Presenters outlive views; every view method has a state strategy |
| Domain | `model`, `search`, `policy`, `region`, `download`, `util` | Pure where possible; seams for network and storage |
| Sources | `source`, `search/Provider`, `assets/sources` | One adapter per site; defaults mean "feature absent"; no site branch outside the adapter |
| Network | `net`, `App` (shared OkHttp), `org/jsoup/helper` | One fingerprint, one routing policy, separate special-purpose clients |
| Playback | `service`, `broadcasts` | Commands change intent; adapters stay thin |
| Self-contained modules | `sync`, `friends` (+ `core`, `ui`), `update` | Narrow entry points, enforced by boundary tests |
| Data | `room`, `pojo`, `app/schemas` | Migrations for every schema change; exported schema JSON committed |

Patterns in use: registry enum (`Provider`), strategy with default methods (`SourceParser`), shared engines configured
by a `Site` object, pure reducer (`SearchUi.reduce`), generation counters against stale async results, facade + single
worker thread (`Friends`/`Engine`, `CloudSync`), SPI (`Cloud`, `Sync.Local`, `Sync.Transport`), three-way merge
(`Snapshot`), package-private seams for tests.

## Invariants (break none without the owner's decision)

1. **Persisted names never change**: pref keys (`sorce_books`, `pref_sources`, …), `BookPOJO` Gson fields (`autor`,
   `reting`, `coments`), DB columns, intent-extra string values, `Provider` `sourceId`/`folder`/`prefValue`/`prefKey`,
   `Genre.name()`, `Region` ordinals, download ids, checkpoint format, sync file fields, friends wire formats
   (`docs/friends-network.md`). Misspelled Java symbols are not stored data, but are not renamed in passing.
2. **Room**: a schema change = version bump + migration + committed `app/schemas/.../<N>.json` + `MigrationTest`
   case. `allowMainThreadQueries` stays.
3. **Sources**: a challenge or HTTP error throws; `tracks` is never empty; no added request per page; no **new** site
   branch in shared code (the existing exceptions are deliberate); `SourceContractTest` and `SourceInfoTest` pass
   for every row.
4. **Network**: fingerprint only in `net/BrowserHeaders` + `Consts.USER_AGENT`, UA and headers consistent; site
   cookies and UA only to the site's own host; no credentials or personal data in site requests;
   `AppProxy.install` before any OkHttp client. **Transport security is not an invariant**: by owner policy
   ([INTENT.md](INTENT.md), "Priority order") reaching a resource, stability and speed outrank certificate, hostname
   and protocol checks, and **no change may make a previously reachable site or resource less reachable** (security
   fixes included). Today catalogue and media clients still validate with the platform's rules plus ISRG anchors; the friends transport retries leniently; the cloud-sync client and the updater's signer check keep
   their validation.
5. **Privacy**: logs carry host and status, never a signed URL; sync and friends clients do not use the browser
   disguise; audioboo covers are never requested.
6. **Playback**: external commands reach `wantPlaying` only through the service's command methods (its own internal
   transitions stay); a place moved by the sync is never overwritten; the service is foreground only with a book.
7. **Modules**: `sync`, `friends`, `friends/core` keep their import boundaries (boundary tests).
8. **R8**: Gson and Moxy classes stay in the kept packages (`pojo`, `room`, `model`, `presenter`,
   `interface_pacatge`); no reflection in `friends/core`.
9. **Release**: signed only with the owner's key; `versionName` equals the tag; the installed release build is never
   replaced by a debug build without permission.
10. **UI**: Russian only; every theme attr set in all three theme families; controls shared by layout variants keep
    their ids, and controls a variant omits on purpose stay omitted (code detects the variant by them).
11. **Backup** (manual JSON) does not contain bookmarks or exact playback checkpoints; cloud sync carries positions.

## Data at rest

| Store | Content |
|---|---|
| Room `audioBooksDB` v21 | `favorite`, `history`, `saved`, `audio`, `books_audio`, `favorite_person`, `bookmark` |
| `friends.db` v2 | Friends network objects, peers, cards, chats |
| Default SharedPreferences | Settings, source set and order, proxy, sort and filter choices |
| `STORAGE` prefs | Per-book checkpoints, last played, speed, equalizer |
| `<external files>/media3_downloads` | Media3 download store |
| Download folder or SAF tree | Exported chapters (`<source>/<book>/<reader>/` or flat) |
| `noBackupFilesDir` | Sync base, search snapshot, friends install number |
| Cloud | `audiobooks-sync.json.gz` on Google Drive appData or the Yandex Disk app folder |
| Assets | `sources/<id>/` cards, `people/people.bin` (authors and narrators), `region/ip-regions.bin` |
