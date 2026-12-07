# Map: documents

Every document in the repository: what it is for, whether to trust it, how big it is. Hub: [README.md](README.md).
**Live** = kept in step with the code. **Log** = dated record of what was done; true for its date. **History** =
analysis or research that led to a decision; do not act on it without checking the code. Sizes are bytes on disk;
Russian text costs roughly one token per 2 bytes, so never read a file over ~30 KB whole: Grep its headings (`^#`)
and read one section.

## For agents (this set)

| File | Status | Purpose |
|---|---|---|
| `CLAUDE.md` | Live | Mandatory rules, commands, pointers |
| `INTENT.md`, `SPEC.md`, `PLAN.md` | Live | Why / what / status |
| `docs/index/README.md` | Live | Hub: route a task to a map |
| `docs/index/{source-engine,net-search,playback-sync,friends,ui,core-data}.md` | Live | Area maps: flows, invariants, extension points |
| `docs/index/tests.md` | Live | Test layout, commands, helpers, guard tests |
| `docs/index/classes.md` | Generated | One line per class; `python tools/docmap/gen_classes.py` |
| `.claude/rules/*.md` | Live | Path-scoped rules loaded when matching files are touched |

## Guides and references (`docs/`)

| File | Size | Lang | Status | Purpose |
|---|---|---|---|---|
| `docs/howto.md` | 43 KB | EN | Live | Developer guide: toolchain, build, tests, signing, CI and release, emulator, logs, proxy and playback diagnostics, troubleshooting; **"Adding an audiobook site"** (the adapter contract) |
| `docs/http-clients.md` | 31 KB | EN | Live | Every HTTP stack, the browser fingerprint and why (owner-accepted risk), routing, privacy invariants, where to change things |
| `docs/cloud-sync.md` | 15 KB | RU | Live | Cloud sync: one-time owner setup (Google, Yandex), what the user sees, design |
| `docs/friends-network.md` | 12 KB | EN | Live | Friends network across both projects: the external `C:\work2000\p2p` project (relay, door, window, MANIFEST, reference code), the cross-project contract and shared constants, testing against a relay, status, known drift |
| `docs/new-audiobook-sources.ru.md` | 135 KB | RU | History | Research of candidate sites (29 Oct 2026); outdated on the engine's abilities |
| `docs/other-apps-offline-downloads.md` | 21 KB | RU | History | Research: offline formats of five other apps, for a future import parser (untracked) |
| `docs/assets/` | — | — | — | Logo and README screenshots |
| `readme.md`, `readme.ru.md` | 10 / 15 KB | EN / RU | Live | User-facing README; the two must stay in sync |
| `tools/people/README.md` | 9 KB | EN | Live | Building `assets/people/people.bin` (crawl → lists → PPL1) |
| `tools/region/iprt.md` | 17 KB | EN | Live | IPRT 2 format of `assets/region/ip-regions.bin` |

## Plans and status (`tasks/`)

| File | Size | Lang | Status | Purpose |
|---|---|---|---|---|
| `tasks/plan.md` | 127 KB | RU | Log (§12 is the truth) | Source-engine analysis and plan. §1–11: the original analysis (29 Oct 2026). **§12: what was decided and done**, by release (12.5 contract, 12.13 release 8.0, 12.14 release 8.5); it overrides §4 and §8 |
| `tasks/todo.md` | 41 KB | RU | Log | Tasks T01–T24 with a current status table at the top; the task descriptions below are the record of acceptance criteria, checkboxes deliberately unticked |
| `tasks/open-issues.md` | 15 KB | RU | Live | State at 8.6.5, re-verified against the code on 2026-12-07: what was never checked on a device, open tasks, known problems, source limits, fragile spots, deliberate site branches in shared code |
| `tasks/search-plan.md` | 18 KB | RU | Log | Search rework: concept, decisions (still valid), status and what is left |
| `tasks/cloud-sync.md` | 17 KB | RU | History | Sync design v2/v3 with corrections to the shipped code; for how it works prefer `docs/cloud-sync.md` |
| `tasks/friends-network.md` | 88 KB | RU | Live spec | Friends network: concept and spec; §13 app-level formats (frozen, authoritative). The personal-box design in it is not implemented |
| `tasks/friends-network-progress.md` | 68 KB | RU | Log | Friends network: dated log, owner decisions that must not be reopened, what is left |
| `tasks/friends-network-open-problems.md` | 15 KB | RU | Live | Problems П1–П6 with their current state (open: friends of friends, module size) |

## Historical analyses (repository root)

| File | Size | Status | Purpose |
|---|---|---|---|
| `search-refactoring.md` | 200 KB | History, but normative for algorithms | Search redesign (1 Nov 2026). Javadoc in `search/` cites its §6.2, §6.4, §6.5, §8, §9, Appendix A |
| `search-optimization.md` | 190 KB | History | Search analysis and concept (1 Nov 2026) |
| `search_improvement_progress.md` | 27 KB | Log | Hand-over notes of the search rework session (2 Nov 2026) |
| `still_to_refine.md`, `what_remains_refine.md` | 41 / 42 KB | History | Reviews of the source engine before the new sites (31 Oct 2026) |
| `genres-info.md` | 64 KB | Reference | Genre lists of the first 13 sites (30 Oct 2026), input of the genre normalizer |
| `prepare_for_sources.md` | 4 KB | History | The owner's original brief for the source-engine preparation |
| `slushat-knigi-fix.md` | 14 KB | History | Investigation: slushat-knigi's empty catalogue (22 Nov 2026; untracked) |

## Outside the repository

| Path | Purpose |
|---|---|
| `C:\work\audiobook\readme.md` | The machine, the AVD, running and recovering the emulator |
| `C:\Users\user\AppData\Local\audiobook-audit-tools\` | `g.ps1` (Gradle wrapper), `environment.ps1`, `emu.ps1` |
| `C:\work2000\p2p\` | Friends network server side: `CONCEPT.md` (230 KB), `ANDROID.md` (141 KB; base object, crypto, relay ops), `relay/`, `sim/`. No commits, no remote; `relay/deploy/` holds secrets — never open it. Guide: `docs/friends-network.md` |

## Not documents (ignore when searching)

`build/`, `app/build/`, `.gradle/`, `tmp/`, `info/`, `test-apk/` (kept APKs), `others/` (other apps' APKs),
`example/`, `.claude/worktrees/` (git worktrees: copies of this tree — exclude them from Grep and Glob).
