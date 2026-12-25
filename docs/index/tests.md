# Map: tests

Hub: [README.md](README.md). Rules for running Gradle and the emulator are in [CLAUDE.md](../../CLAUDE.md) and are
mandatory (one build at a time, no `clean`, no emulator from subagents).

## Layout

| Where | What |
|---|---|
| `app/src/test/java/com/fanok/audiobooks/<package>/` | JVM tests, same package as the class under test: 229 files, ~2090 `@Test` (8.6.6). JUnit 4 only — no Robolectric, no Mockito, no MockWebServer |
| `app/src/test/resources/fixtures/<site-kebab-case>/` | Saved site pages, `<kind>[-<detail>]-p<N>.html\|json` (46 folders; `fantlab/` belongs to `search/Narrators`) |
| `app/src/test/resources/genres/names.tsv` | Every site's genre names, for `GenreMatcher` tests |
| `app/src/androidTest/java/...` | 8 instrumented classes, 44 tests: `room/MigrationTest`, `service/MediaPlayerServiceTest`, downloads/export/deletion. Need a device with a compatible debug install. The project's emulator carries the owner-signed release build, which a debug build cannot replace without uninstalling — owner's permission only |

Tests never contact real sites. The live ones are opt-in by environment variable and skip otherwise:
`source/LiveDumpTest` (`LIVE_DUMP_DIR`), `source/LiveSearchTest` (`LIVE_SEARCH_DIR`), `friends/core/RelayLiveTest` (`FRIENDS_RELAY`), `DhtLiveTest`
(`FRIENDS_DHT=1`), `PeerBotTest` (`FRIENDS_BOT_*`).

## Commands (PowerShell; see CLAUDE.md for the environment)

```powershell
# all JVM tests — prints only failures, the summary and the BUILD line; full log in build/g.log
powershell -NoProfile -File C:/Users/user/AppData/Local/audiobook-audit-tools/g.ps1 C:/work2000/AudioBooks :app:testDebugUnitTest
# one class / one method
powershell -NoProfile -File C:/Users/user/AppData/Local/audiobook-audit-tools/g.ps1 C:/work2000/AudioBooks :app:testDebugUnitTest --tests "com.fanok.audiobooks.net.AppProxyTest"
powershell -NoProfile -File C:/Users/user/AppData/Local/audiobook-audit-tools/g.ps1 C:/work2000/AudioBooks :app:testDebugUnitTest --tests "com.fanok.audiobooks.source.UknigTest.<method or pattern*>"
# what CI runs (.github/workflows/build.yml)
powershell -NoProfile -File C:/Users/user/AppData/Local/audiobook-audit-tools/g.ps1 C:/work2000/AudioBooks :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Reports: `app/build/reports/tests/testDebugUnitTest/index.html`, `app/build/reports/lint-results-debug.html`.

## How the code is made testable

Logic lives in pure static or package-private helpers that take their inputs as arguments; Android classes stay thin.
Network and storage are reached through small package-private seams, replaced by fakes in tests.

| Helper or seam | Use for |
|---|---|
| `BookPageFixtures` (test root) | `load`, `json` (→ `JsonPage`), `empty`, `response`; `BOOK_PAGES` URL table — **append only**, tests index it by position |
| `android/net/FakeUri` (test root) | A `Uri` the JVM can make, for tests that need a real Media3 `DataSpec` |
| `net/FakePrefs` | In-memory `SharedPreferences` (throws `ClassCastException` like the real one) |
| `source/PlaylistServer` | One-shot loopback HTTP server that records the Referer |
| `ProxyFinder.Network`, `RegionCheck.Net`, `PersonSearch.Net`, `SourceProbe.Loader`, `BookAvailability.Loader`, `ParentalControl.Store`, `IpRegions.Source`, `BookPages.Fetch`, `PageSource` | Seams to inject fakes |
| RxJava `TestScheduler` (`SearchSessionTest`), injected clock (`HourglassTest`), `AudioModel.retryPauseMs = 0` | Time without waiting |
| `friends/core`: `FakeRelay`, `MemoryLocal`, `SyncTest.Phone`, `ChatTest.Phone`, `Fixtures`, `Hex` | Whole friends rounds in memory |
| `sqlite-jdbc` (`friends/DbChatsTest`) | Real SQL on the JVM |
| `MediaPlayerService.setUpstreamFactoryForTest` (instrumented) | Player against a loopback HTTPS server |

## Guard tests — a failure here means a rule was broken, not that the test is stale

| Test | Guards |
|---|---|
| `source/SourceContractTest` | Every `Provider` row: its host occurs in the manifest (not that it sits in `LoadBook`'s filter), paging, sorts stay on host, network hosts, folder |
| `search/SourceInfoTest` | Every row has a card folder within the size limits, and the reverse |
| `sync/SyncBoundaryTest` | The sync module's import boundary |
| `friends/FriendsBoundaryTest`, `friends/core/FriendsCoreBoundaryTest` | App ↔ friends entry points; core stays plain Java without reflection |
| `UiModeBoundaryTest` | Only `ListFocus` and `AppThemes` name `UiModeManager` |
| `IsrgRootTest` | Hashes of the bundled ISRG trust anchors |
| `AppHeadersTest`, `net/BrowserHeadersTest` | UA and header consistency of the browser fingerprint |
| `source/<Site>MenuTest` | Order menus equal the pre-refactor menus |
| `friends/core/{CrossTest,VectorsTest,MsgTest,DhtTest}` | Frozen wire formats and crypto vectors |

## When a site changes its markup

Save the new page as a fixture in the site's folder, update the adapter's static parser, update or extend
`source/<Site>Test` (and `model/BooksModelParsersTest`, `BookDescriptionModelTest`, `AudioModelTest` where the site
is covered there).

Per-area test lists: the "Tests" section of each area map ([README.md](README.md)).
