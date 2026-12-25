# PLAN — status and what is open

A compact index over the detailed plans in `tasks/`; it does not replace them. Why: [INTENT.md](INTENT.md). What:
[SPEC.md](SPEC.md). Which document is which: [docs/index/docs-map.md](docs/index/docs-map.md). Update this file when
a workstream starts, ships or is dropped, and when the owner decides something about scope.

**Now:** `master` is at `v8.7.1` (versionCode 124, 2026-12-24), released through the Release workflow, with no
feature work in flight. 8.7.1: «Сейчас играет» shows a book played, not one only opened, and comes first in the menu,
«Поиск» after it; Back from «Настройки панели…» returns to the book; the start screen «Загруженные» opens; the
end-of-chapter timer stays on for the chapters after; a hard shake is heard by the sleep timer, on ±2 g sensors too;
and the fixes merged after 8.7: slushat-knigi's stutter, cards unrelated to the search, the check where a book plays.
8.7: two new sources, aiaudiobooks.org (AI-voiced; search over its downloaded index; a new
«По автору» sort) and audio-lib.club (the Lis10book engine), 44 in all; «Отключённые источники» in the settings (empty by
default); audioknizhka.org works again (its bare host answers 500, pages go to `www.`); downloads keep files whose name is
their signature (`SourceParser.mediaFileName`); the automatic proxy depends on no single site or control server (a
chain of sites with the dead ones passed over, control servers written off and asked by recency); and the fixes merged
after 8.6.6: the access review `findings-codex.md`, a 429 of Lis10book's optional «similar», the region re-checked on
another network, the battery question once a process, a book screen's own chapter, Bookinfo's text books (rest in
`tasks/open-issues.md`). patephone.com was rejected: a paid store, fragments only. Whether a release reached the mirror,
Yandex Disk and 4pda is not verifiable from the repository. Next release number and scope: the owner's call.

## Workstreams

| Workstream | State | Detail | Open |
|---|---|---|---|
| Source engine (adapters instead of site branches) | Done, accepted 30 Oct 2026 | `tasks/plan.md` §12, `tasks/todo.md` (status table) | T09 cancellable page transport; T11 remainder: a shared limit for search paging and retries ("on other sites" is now 6 sites at a time with partial results); T12 split of duration/metrics/cover; no re-check of region or site health on a network change |
| New sites | 44 rows: 13 original, +10 in 8.0, +6 (T23), +13 in 8.5 (T24), +2 in 8.7 (aiaudiobooks.org, audio-lib.club). patephone.com rejected: a paid store, fragments only. audioknizhka.org fixed (its bare host answers 500; pages go to www.); «Отключённые источники» in the settings | `tasks/plan.md` §12.13–12.14, `docs/howto.md` | Per-release limits and unverified items: `tasks/open-issues.md` |
| Search rework | Stages 0–3, the work/narration grouping of stage 4 and local scope 5a are implemented; slow-source handling and the short-429 retry are in code; cards unrelated to the query are left out, the list of recordings checks its sites (24 Dec 2026) | `tasks/search-plan.md` §3 | Device check (phone, TV, themes, big font); response cache + one-URL ABMP3; "В вашей библиотеке"; the "Озвучки и сайты" sheet; the site-error sheet |
| Cloud sync | Shipped (Google Drive, Yandex Disk) | `docs/cloud-sync.md` | `tasks/cloud-sync.md` is stale history |
| Friends network | Stages 1–4 (8.6.3–8.6.4) and messages, notifications, tabs (8.6.5) shipped. Relay, protocol guide and reference code are a separate project, `C:\work2000\p2p` | `docs/friends-network.md` (both projects, contract), `tasks/friends-network.md` (spec), `-progress.md` (log), `-open-problems.md` | Personal box on the user's Yandex Disk; friends of friends; relay delete operation; a test network; second door; Yandex Disk on white-list mobile networks; **no 8.6.5 feature checked on a real device**; unknown whether the MSG-aware relay build was uploaded; the p2p folder has no commits and no remote (backup is the owner's call); the p2p docs lag (listed in `docs/friends-network.md`) |
| Player and library UX | «Кнопки плеера», «Отметить прослушанной», «Просмотренные», TV sleep timer, finer speed steps shipped in 8.6.5; menu, sleep timer and start screen fixes in 8.7.1 | git log | The shake fix rests on a model of the motion (`ShakeDetectorTest`), not on the phone of the listener who reported it; friends see a book only opened as «на паузе» (`friends/Engine` reads `currentBookUrl`) |
| Offline import from other apps | Research only | `docs/other-apps-offline-downloads.md` | No design, no code |

## Standing maintenance

| Item | Why | Where |
|---|---|---|
| Raise `Consts.USER_AGENT` and the derived client hints with browser versions | The disguise is caught on a stale or inconsistent fingerprint | `net/BrowserHeaders`, `docs/http-clients.md` |
| Remove the disguise when audioboo relaxes its checks | It is temporary by intent | [INTENT.md](INTENT.md) |
| Refresh fixtures and parsers when a site changes its markup | Sites change without notice | [docs/index/tests.md](docs/index/tests.md) |
| Rebuild `assets/people/people.bin` and `assets/region/ip-regions.bin` | Lists and IP ranges age | `tools/people/README.md`, `tools/region/` |
| Emulator acceleration: AEHD support ends 31 Dec 2026; move to WHPX | Needs admin rights and a reboot — the owner's decision | [CLAUDE.md](CLAUDE.md) |
| Keep `readme.md` and `readme.ru.md` in sync with each other and with the app | User-facing accuracy | `readme*.md` |
| Back up `C:\work2000\p2p` (untracked, single copy, holds the project signing key) | Losing it loses the relay source and MANIFEST signing | `docs/friends-network.md` |

## Known problems and debts (not scheduled)

The current list is `tasks/open-issues.md` (re-verified against the code on 2026-12-07). In short:

- **Problems:** the battery-optimisation dialog is queued on every fresh `MainActivity` until "do not show again";
  the mini player shows the previous book's chapter after "book removed" (by the code); every unrecognised chapter
  failure is reported as "the site changed" (the dialog now offers «Найти в других источниках»); many books on some
  sites are LitRes fragments, told as such with «Слушать фрагмент» where the trial file is known; the build's
  built-in proxy server (left by the previous author) has not answered for a long time — known, kept as is by the
  owner until a sponsor pays for a replacement (2026-12-08); public automatic proxies often refuse the friends relay.
- **Never verified on a device:** the instrumented tests (they need a debug install), the automatic availability
  check, chapter-URL refresh and download renewal on a really expired signature, downloads on most sites, the six
  8.3 sites, region default routes, Android Auto, TV remote and themes for 8.6.x, the friends network's 8.6.5
  features.
- **Fragile:** player keys of Audiomir and Aukniga, selector-based parsers, akniga's passphrase from site scripts,
  `OkHttpExecutor`'s dependence on jsoup 1.21.2.
- **Site branches in shared code** that exist on purpose are listed there; none may be added.
- **Probably dead, removal undecided:** `res/raw/config.js`, `res/raw/decode.js`, `assets/*.ovpn` with
  `vpn_titles`/`vpn_values`, `adapter/ClearSavedAdapter`, `menu/confirm_options_menu`,
  `layout/player_android_auto.xml`, empty `ABMP3HttpClient`, unused `EncodingExeption`.

Fixed since the 7.8 list and removed from it: the rewind button's accessibility label, descriptions starting with
«Описание», the repeated notification prompt, the empty list without a message, Poleknig's authors and readers,
per-site proxy routes checked on the emulator.

## How work is run here

1. Read the area map, then the code it names. Plan briefly; for a risky or ambiguous change get a second opinion
   (Codex or another Claude model) before building on it.
2. Change the smallest coherent set of files; reuse the toolkit and the existing contract. A change must not make
   a reachable site or resource less reachable; security, transport and certificate "fixes" that could are not made
   ([INTENT.md](INTENT.md), "Priority order").
3. One Gradle run when a finished piece is ready: the targeted test class first, the full JVM suite before handing
   over. No emulator unless the owner asks.
4. Update the docs the change invalidates (the Stop hook lists them once per area).
5. Report what changed, what was verified and what was not. Commit only when the owner asks; merges are `--no-ff`.
