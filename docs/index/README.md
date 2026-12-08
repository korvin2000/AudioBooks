# AudioBooks — navigation hub for agents

Start here instead of searching the repository. Pick the row that matches the task, read that one map, then open only
the files it names. Code root: `app/src/main/java/com/fanok/audiobooks/` (431 main Java files including one in
`org/jsoup/helper`, ~120k lines; application id `com.fanok.books`, Java package `com.fanok.audiobooks`).

## Top level

| Doc | Answers |
|---|---|
| [INTENT.md](../../INTENT.md) | Why the app exists, goals, non-goals, principles, risks the owner accepted |
| [SPEC.md](../../SPEC.md) | What it does, architecture, tech stack, invariants |
| [PLAN.md](../../PLAN.md) | Status, what is open, where the detailed plans are |
| [CLAUDE.md](../../CLAUDE.md) | Mandatory rules: build commands, emulator safety, git, browser disguise |

## Route by task

| Task touches | Read | Code |
|---|---|---|
| A site adapter, a new site, parsing, site cards | [source-engine.md](source-engine.md) | `source/`, `search/Provider`, `assets/sources/` |
| HTTP, headers, cookies, proxy, TLS | [net-search.md](net-search.md) → `docs/http-clients.md` | `net/`, `App`, `Consts` |
| Search, ranking, genres, source list and health | [net-search.md](net-search.md) | `search/` |
| Parental control, covers, region | [net-search.md](net-search.md) | `policy/`, `region/` |
| Player, sleep timer, Android Auto, effects | [playback-sync.md](playback-sync.md) | `service/` |
| Downloads, export, offline | [playback-sync.md](playback-sync.md) | `download/`, `util/Download*` |
| Cloud sync (Google Drive, Yandex Disk) | [playback-sync.md](playback-sync.md) → `docs/cloud-sync.md` | `sync/` |
| In-app updater | [playback-sync.md](playback-sync.md) | `update/` |
| «Сеть друзей», messages | [friends.md](friends.md); formats, relay, the `C:\work2000\p2p` project → `docs/friends-network.md` | `friends/**` |
| A screen, layout, menu, setting, theme, TV | [ui.md](ui.md) | `activity/`, `fragment/`, `adapter/`, `res/` |
| Presenter, model, Room, backup, prefs, app start | [core-data.md](core-data.md) | `presenter/`, `model/`, `pojo/`, `room/`, `util/`, `App` |
| Tests, fixtures, a single test run | [tests.md](tests.md) | `app/src/test`, `app/src/androidTest` |
| Build, signing, CI, release, device debugging | `docs/howto.md` (by section) | `app/build.gradle`, `.github/workflows/` |
| "Which doc covers X?", old analyses | [docs-map.md](docs-map.md) | — |
| "Where is class X?", "what does X do?" | Grep [classes.md](classes.md) (generated) | — |

## Dependency sketch

```
activity/ fragment/ adapter/ ──► presenter/ ──► model/ ──► search/Provider ──► source/<Site> ──► net/SiteHttp
        │                            │             └────► room/ (AppDatabase)        (pure parse)    BrowserHeaders
        │                            └──► service/MediaPlayerService ──► util/DownloadUtil ──► Media3   AppProxy
        └──► friends/ui ──► friends/ ──► friends/core (plain Java)
sync/ (own HTTP client) ◄── checkpoints ── service/ ── checkpoints ──► friends/Engine
App.onCreate: Sources.load → AppProxy.install → Friends.install → CloudSync.install → OkHttp → DownloadManager
```

## Working cheaply

- `classes.md` is for Grep, or one package section (`## com/fanok/audiobooks/<pkg>`); do not read it whole.
- Big files — read by section, never whole: `MediaPlayerService` (3.7k lines), `BookActivity` (2.6k),
  `tasks/plan.md`, `tasks/friends-network*.md`, `search-refactoring.md`. Grep headings (`^#`) or the symbol first.
- Line numbers in the maps date from 8.6.5; confirm with Grep before quoting them.
- Names that look like typos (`interface_pacatge`, `sorce_books`, `CookesExeption`, `…Addapter`, `reting`,
  `SearchbalePresenter`) are real and often persisted. Search for the spelling as written; never "fix" them.
- The maps are kept current by rule and hook: [.claude/rules/docs-sync.md](../../.claude/rules/docs-sync.md).
