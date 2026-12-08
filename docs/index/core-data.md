# Map: app core, MVP layer, models, data

Root package, `interface_pacatge/**`, `presenter/`, `model/`, `pojo/`, `room/`, `util/` under
`app/src/main/java/com/fanok/audiobooks/` (paths below are relative to it; `:N` is a line as of 8.6.5 — re-grep
before relying on it). Class one-liners: [classes.md](classes.md). Hub: [README.md](README.md).

## What lives where

| Package | Holds |
|---|---|
| root | `App` (process bootstrap, shared OkHttp/Picasso, crash file, Rx error handler, pref migrations, Media3 `DownloadManager`), `Consts` (ids `MODEL_*`/`TABLE_*`/`FRAGMENT_*`/`SOURCE_*`, `USER_AGENT`, built-in proxy, mutable current source), `Url` (site base URLs, `canonical`/`hostOf`/`samePage`), `AppThemes`, `FontScale`, `Hourglass` (sleep-timer countdown), custom views, the exceptions adapters throw (`CookesExeption` = challenge page, `BookRemovedException` ← `VideoOnlyException`, `FragmentOnlyException` (a sold book's trial fragment), `NoAudioException` (a text book), `BookUnavailableException`) |
| `interface_pacatge/**` | Moxy contracts per feature: `XView extends MvpView` (every method has a `@StateStrategyType`), presenter and model interfaces. `books/BooksDBAbstract` is the base of every Room-backed model. The misspelled package name is real |
| `presenter/` | Moxy presenters (`@InjectViewState … extends MvpPresenter<View>`): screen state, models run with RxJava 2 |
| `model/` | Network models (delegate to `search.Provider` → `source.SourceParser`), DB models (DAO wrappers), pure rules (`ListeningProgress`, `HistoryFilter`, `BookmarkRules`), `BookPages` (shared page cache) |
| `pojo/` | Gson data carriers (`BookPOJO`, `AudioPOJO`, `BackupPOJO`, …) and `StorageUtil` (facade over the `STORAGE` prefs file) |
| `room/` | `AppDatabase` (v21, singleton), entities, one DAO per entity |
| `util/` | Download/export/storage machinery (`DownloadUtil`, `DownloadStorageHelper`, `DeletionPlanner`, `ChapterExtractor`, `FullBodyDataSource`), pure text/time helpers (`ChapterText`, `RemainingTime`, `RussianDates`, `RussianResources`, …) |

**Layering.** Activity/Fragment (`@InjectPresenter` + `@ProvidePresenter`; the book travels as JSON,
`BookPOJO.parceJsonToBookPojo`) → presenter → model interface (`interface_pacatge`) → `model/` implementation, which
routes by host: `Provider.ofUrl` / `Provider.parserOf(url)` → `SourceParser.loadListing/description/tracks` through
`net.SiteHttp`. Results return as `Single`/`Observable`; the presenter pushes them into `getViewState()`. Persistence:
model → `BooksDBAbstract.getDatabase()` → DAO.

## Flows

1. **Start-up** (`App.onCreate`): `Sources.load` → `AppProxy.install` → `Friends.install` → `CloudSync.install` →
   crash handler (`filesDir/crash.txt`) and `RxJavaPlugins.setErrorHandler` → shared OkHttp client and Picasso →
   one-time pref migrations → `AppThemes.applyNightMode` → cookies → speed → `Consts.setSOURCE(pref "sorce_books")` →
   `getDownloadManager()` → `DownloadMonitor.get()` → `DownloadStorageHelper.exportPending`; on a network change
   `retryFailedDownloads` re-queues failed downloads with their stop reason (a paused one stays paused). `AppDatabase` and
   `FavoritePeople` are created lazily.
2. **Book list.** `MainPresenter.onItemSelected` → `BooksFragment.newInstance(url, title, MODEL_*)` →
   `BooksPresenter` → `onFirstViewAttach` → `loadBoks` → `getData` → `model.BooksModel.getBooks` →
   `Provider.ofUrl(url).parser.loadListing` → `onPage` → `ListingCursor.apply` → `BooksView.showDataBooks`.
3. **Open a book.** `BookActivity` → `BookPresenter` (writes `addHistory`) → `getAudio` (the held chapters listed and
   playable at once at their recorded ordinals, `loadOfflineLocalAudioSync`, rows kept only for an export left out
   online; then `fetchAudio`, whose list replaces them, in the player too via `MediaPlayerService.offerList`, unless
   the player has them and it does not fit them (`keepsHeld`), and whose failure leaves them; a place in a chapter
   not held waits for it) →
   `AudioModel.getAudio` → `BookPages.get(page, parser::fetch)` → `SourceParser.tracks` →
   `AudioListDBModel.syncChapters`. After the site's list came or failed, `findOnOtherSites` →
   `OtherSourceModel.getOtherArtist` (6 sites at once, each with its timeout; every site found re-emits the list in
   provider order, and the «На других сайтах» tab shows at the first). In parallel `BookDescriptionPresenter.getData` →
   `BookDescriptionModel.getDescription` (the same cached page) → `parser.description`; on error the saved copy
   (`BooksDBModel.getSomewhere`: saved → favorite → history). Chapters that do not load and are not held →
   `BookActivity.showLoadError` (retry unless taken down, the report, «Найти в других источниках» = the app's search
   by the title; a sold book's trial → «Слушать фрагмент» = `BookPresenter.playFragment`, never stored as its list, played as a
   `Request.sample` that stores no place, and not downloadable).
4. **Favourites and history.** Write: `activity/BookFavorites.toggleBook` → `BooksDBModel.addFavorite` (keeps the
   existing id). Read: `FavoritePresenter` → `FavoriteModel.getBooks/getHistory` → `ListeningProgress.of` +
   `HistoryFilter.shows`. The cloud sync broadcasts `BooksDBModel.ACTION_CHANGED`; `FavoriteFragment` reloads.
5. **Backup and restore.** `fragment/SettingsFragment.performBackupToStream` → `createBackup` → Gson →
   `AudioBook_backup_<date>.json`. It exports six collections (favourites, history, saved, legacy audio positions,
   chapter rows, favourite people) and reports skipped unreadable rows. **It omits bookmarks and the `STORAGE`
   checkpoints** (the exact place in a book) — never promise that a restore brings those back. `restore` →
   `BackupPOJO.parse` validates everything first → one `runInTransaction` → `FavoritePeople.reload()`. A collection
   that is absent or null leaves its table alone; an empty array clears it; unversioned v1 input needs a recognised
   collection.
6. **Settings.** No central wrapper: each class reads `PreferenceManager.getDefaultSharedPreferences` with its own key
   constants. `StorageUtil` owns the `STORAGE` file. Keys that sync are whitelisted in `sync/SyncedSettings`.

## Persistence

**Room `audioBooksDB`, version 21** (schemas `app/schemas/com.fanok.audiobooks.room.AppDatabase/17..21.json`).

| Table | Content |
|---|---|
| `favorite`, `history`, `saved` | Shared `BookBaseEntity` columns (name, `url_book` UNIQUE, photo, genre/author/artist/series + urls, time, `reting`, `coments`, description); `history` also `opened_at` |
| `audio` | Per-book position (`url_book` UNIQUE, name, time) |
| `books_audio` | Chapters (`url_book`, name, url, time, `time_start`, `time_end`, `local_uri`, `ordinal`) |
| `favorite_person` | kind, name, `person_key`, urls, `added_at`; UNIQUE(kind, person_key) |
| `bookmark` | `url_book`, chapter index/name, `position_ms`, note, `created_at` |

Migrations: 15→16 `saved`; 16→17 rebuilt every table (newest row per URL); 17→18 `books_audio.local_uri`, `ordinal`;
18→19 `favorite_person`; 19→20 `history.opened_at`; 20→21 `bookmark`. Versions 1–14 and downgrades are destructive.
Every insert is `REPLACE`. `AudioDao.UNREFERENCED` deletes positions of books no longer in any list.

**SharedPreferences.** Default file: `sorce_books`, `pref_theme`, `pref_font_scale`, `bufferSize`, `seekButtonsPref`,
`chapterButtonsPref`, `listing_duration_filter`, `*_sort`, `history_status`/`history_period`, `sleep_timer_*`,
`search_*`, `pref_download_path`/`pref_download_uri`/`auto_export`/`folder_layout`, `media3_*`. `STORAGE`
(`StorageUtil`): per-book checkpoint, `checkpoint_last_played`, `played_at:<url>`, `speed`, `equalizer`. Others:
`FIRST`, parental control, genre picks, `external_widgets*`, `sync_*`, `friends_section`.

**Files.** `filesDir/crash.txt`; Media3 store `<externalFilesDir>/media3_downloads`; exported chapters under the
download folder or a SAF tree; backup JSON; kept covers.

## Invariants and traps

- `allowMainThreadQueries` is on and relied on (`MainPresenter`, dialog clicks in `BooksPresenter`, `BookPresenter`).
  Removing it breaks them.
- Moxy is `tech.schoolhelper:moxy-x` with `com.arellomobile.mvp` packages. Strategies: AddToEndSingle for state,
  OneExecution for toasts and offers, Skip for navigation and recreate.
- Presenters outlive views: `attachView` restarts loads that `onDestroy` cancelled (it also runs from the fragment's
  `onDestroyView`); `FavoritePresenter.onCreate` runs once; swipe-undo is committed in `detachView`.
- Rx: `subscribeOn(io)` + `observeOn(mainThread)`, `CompositeDisposable` disposed in `onDestroy`, request ids guard
  stale results. Undeliverable IO errors are only logged (`App.handleRxError`).
- Static mutable globals: `Consts.SOURCE`, `Consts.bazaKnigCookies`, `BookPresenter.speed`,
  `SleepTimerPresenter.timerStarted`, `App.okHttpClientInstance`.
- The Media3 `DownloadManager` is created on the main thread; other threads post to main and wait up to 10 s.
- `syncChapters` matches rows by URL, then download id + name, then position + name. A row kept only for its
  exported copy has ordinal `-id-1`; `-1` means "not recorded".
- **Stored names keep their spelling, typos included:** `BookPOJO` Gson fields (`autor`, `reting`, `coments`; no
  `@SerializedName`; used in backups and intent extras), DB columns `reting`/`coments`, pref keys (`sorce_books`),
  intent-extra string values. Misspelled **Java symbols** (`interface_pacatge`, `CookesExeption`, `…Addapter`,
  `EXSTRA_FRAGMENT`) are not stored data: do not rename them in passing, and before a deliberate rename check
  callers, XML, generated Moxy code and the R8 rules.
- R8: `app/proguard-rules.pro` keeps the packages `pojo`, `room`, `model`, `presenter`, `interface_pacatge` whole
  and has explicit rules for Gson snapshots outside them. A reflectively serialised class needs a keep rule;
  moving one out of a kept package breaks release builds only.
- `STORAGE` keeps two different "lasts": every accepted checkpoint write updates `checkpoint_last`; only real
  playback updates `checkpoint_last_played` and `played_at:<url>`. A book loaded paused must not touch the latter.
- `toPojos` reverses DB order to newest-first; restore re-inserts in reverse.
- `BooksDBAbstract.closeDB()` is a no-op kept for symmetry.
- Legacy kept on purpose or by inertia: empty `ABMP3HttpClient`, unused `EncodingExeption`, `BookPresenter.last`,
  `StorageUtil.LEGACY_PLAYBACK_KEYS`.

## To change X, touch

| Change | Files |
|---|---|
| New MVP screen | `interface_pacatge/<feature>/` (view with a strategy on every method, presenter, model) → `presenter/XPresenter` → `model/` → Activity/Fragment with `@InjectPresenter`/`@ProvidePresenter`; from the drawer also `MainPresenter.onItemSelected`/`startFragment`, `Consts.FRAGMENT_*` |
| New Room column | entity field with `@ColumnInfo(defaultValue)`; `AppDatabase`: `version`, `MIGRATION_N_N+1`, `MIGRATIONS`; commit the new `app/schemas/.../N+1.json`; case in `androidTest/.../room/MigrationTest`. A book column also: `BookBaseEntity.toPojo/fromPojo`, `BookPOJO` (changes the backup format), `BackupPOJO` validation, possibly `sync/DeviceState`, `friends/Library` |
| New preference | `res/xml/preferences.xml` + `SettingsFragment`; key constant in the reading class; a one-time migration in `App.onCreate` if an old default changes; `sync/SyncedSettings` if it syncs; playback state goes to `STORAGE` via `StorageUtil` |

## Tests

JVM (JUnit 4, no Robolectric, no Mockito): presenters are covered only through package-private static functions.
Reusable: `BookPageFixtures` (`load`/`empty`/`json`/`text` over `src/test/resources/fixtures/<site>/`, `BOOK_PAGES`),
seams `PageSource` / `BookPages.Fetch`, `AudioModel.retryPauseMs = 0`, `net/FakePrefs`, injected clock in
`HourglassTest`. Instrumented (`app/src/androidTest`): `room/MigrationTest` (schema assets), `SyncChaptersRetainedTest`,
`DownloadManagerSingletonTest`, `util/*` export and deletion tests — need a device and the owner's permission. Gaps:
DAOs (only through migrations), `BooksDBModel`, backup/restore end to end. See [tests.md](tests.md).
