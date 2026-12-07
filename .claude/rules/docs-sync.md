# Keep the docs in step with the code and the requirements

The agent-facing docs (`INTENT.md`, `SPEC.md`, `PLAN.md`, `docs/index/*.md`) are only worth their tokens while they
are true. A change is not finished until the docs it invalidates are updated, in the same piece of work.

| You changed | Update |
|---|---|
| `source/`, `search/Provider`, `assets/sources/` | `docs/index/source-engine.md`; `docs/howto.md` § "Adding an audiobook site" if the contract or registration points changed |
| `net/`, `network_security_config.xml`, `res/raw/isrg_root_*` | `docs/index/net-search.md`, `docs/http-clients.md` |
| `Consts.java` | `docs/index/core-data.md`, `docs/index/net-search.md`; `docs/http-clients.md` if `USER_AGENT` or the proxy changed |
| `search/` (except `Provider.java`), `policy/`, `region/` | `docs/index/net-search.md` |
| `service/`, `download/`, `update/`, `broadcasts/` | `docs/index/playback-sync.md` |
| `sync/` | `docs/index/playback-sync.md`, `docs/cloud-sync.md` |
| `friends/**` | `docs/index/friends.md`; `docs/friends-network.md` if a format, a shared constant or the relay contract changed (then the other repository, `C:\work2000\p2p`, changes too) |
| `activity/`, `fragment/`, `adapter/`, `widgets/`, `android_equalizer/`, `res/`, the manifest | `docs/index/ui.md` |
| root package, `presenter/`, `model/`, `pojo/`, `room/`, `util/`, `interface_pacatge/`, `app/schemas/`, `proguard-rules.pro` | `docs/index/core-data.md` |
| `app/src/test/`, `app/src/androidTest/` (tests, fixtures, test helpers) | `docs/index/tests.md` |
| `build.gradle`, `settings.gradle`, `gradle.properties`, the wrapper, CI workflows | `SPEC.md` (Tech stack), `CLAUDE.md` (commands), `docs/howto.md` |
| A requirement, scope decision or status (`tasks/**`, an owner decision in chat) | `PLAN.md`; `SPEC.md` if behaviour or an invariant changed; `INTENT.md` if a goal, non-goal or accepted risk changed |
| A doc added, removed, renamed or made obsolete | `docs/index/docs-map.md` |
| A class added, removed or its first Javadoc sentence changed | nothing by hand: `python tools/docmap/gen_classes.py` regenerates `docs/index/classes.md` (the Stop hook runs it) |

What counts as "invalidates": a class role, a flow, an invariant, an extension point ("to change X, touch"), a
command, a persisted name, a status. A bug fix inside a method that changes none of these needs no doc edit — say so
in one line instead of padding a doc.

How to edit: the smallest edit that makes the doc true again; keep the map's structure and density; no changelog
entries, no dates except in `PLAN.md` and `SPEC.md`'s header; line numbers only where they help and are re-checked.

Enforcement: `.claude/hooks/docsync.py` (wired in `.claude/settings.json`) records the files that Edit/Write touch
and, when you stop, lists once per area the docs to check, leaving out a doc already edited in the session. Its
`AREAS` table must agree with the table above — change both together. It cannot see edits made through the shell,
decisions made in chat, or renamed and deleted files — apply this table yourself in those cases. Never edit
`docs/index/classes.md` by hand.
