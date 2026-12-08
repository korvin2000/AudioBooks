# Friends network («Сеть друзей») — two projects, one protocol

The feature is built from two code bases that must stay in step:

| Part | Where | Holds |
|---|---|---|
| Client | this repository: `app/src/main/java/com/fanok/audiobooks/friends/` (+ `core/`, `ui/`) | Everything that ships in the APK. Map: [docs/index/friends.md](index/friends.md) |
| «Тропа» (Trail) | `C:\work2000\p2p` — a separate folder, **not part of this repository** | Concept, the byte-level client guide, the PHP relay, the Cloudflare "door", the Yandex Disk "window", MANIFEST tooling, Python reference and test code, simulations. Nothing from it ships in the APK |

**Risk to know:** `C:\work2000\p2p` is a git repository with **no commits and no remote** — every file is untracked
and exists only on this machine, including the project's private signing key. Losing the folder loses the relay
source and the ability to sign a new MANIFEST. Backing it up is the owner's decision.

State as of app 8.6.5 (2026-12-07). The p2p documents date themselves 02.12.2026 and lag in places (see "Known drift").

## What it is

A user joins with a name only and gets a code `XXXX-XXXX`. Friends see each other's online state, current book and
percent, history, favourites, authors and narrators, and exchange messages (text, book advice, reactions). No
account, e-mail or phone. Identity is an Ed25519 key derived from a 32-byte master secret; data travels as signed
TR/1 objects (≤600 B) through whichever store is reachable:

| Store | Role | Written by |
|---|---|---|
| Relay `t.php` (one PHP 7.2+ file on SQLite, ordinary shared hosting) | The origin: ops INFO, SYNC, CARDS, FIND | Phones |
| Door `door.js` (Cloudflare Pages worker) | Forwards to the relay for users who cannot reach the hoster; passes a salted subnet hash, never the client IP | — |
| Window (public Yandex Disk folder: `base.bin`, `now.bin`, `l*.bin`, `p*.bin`, `c*.bin`) | Read-only copy for phones on networks that reach only Russian services | The relay itself, with an OAuth token limited to its app folder; only owners whose IDENTITY caps include `0x8000` are copied |
| BitTorrent DHT (BEP 44) | Fallback: my record, friends' records, bridging to the relay | Phones |
| MANIFEST (type 7, identity `tropa`, signed with the project key) | The list of entry points: kind 1 = relay or door, kind 2 = window link | The owner, with `manifest.py` |

The relay purges expired objects and refreshes the window on `GET ?tick`; after answering a phone it calls its own
`?tick`, so a cron job is optional.

Simulations (`p2p/sim`, CONCEPT §3) set the design: direct friend-to-friend exchange loses about half of the updates;
a mailbox reaches the practical limit (p90 about 1 h with 20-minute wake-ups); one origin reaches about two thirds
of country pairs, free doors add 9–12 points, and the Yandex window is the only read path for Russian phones in
white-list mode.

## The p2p project

| Path | Role |
|---|---|
| `CONCEPT.md` (230 KB, RU) | Rationale and architecture. §3 simulations, §4 architecture, §5 identity, §6 data model, §12 sync, §21 "one server, free doors, phones as bridges" (§21.5 relay, §21.6 doors, §21.8 DHT). Not normative |
| `ANDROID.md` (141 KB, RU) | Client implementation guide; **[норма]** marks byte-level rules. §3 data format (§3.5 types, §3.11 test vectors), §4 crypto and keys, §5 relay protocol TR/1 (§5.6 SYNC/CARDS/FIND), §6 sync, §7 route choice, §8 window, §9 DHT, §10 identity, §13 pitfalls, §17 constants |
| `relay/t.php` | The relay (template; real secrets only in `relay/deploy/`) |
| `relay/door.js`, `door_setup.py` | The door and its build script |
| `relay/tr1.py` | TR/1 format + pure-Python Ed25519; shared by the tests and the reference relay |
| `relay/ref_relay.py` | Reference relay mirroring `t.php` function by function; for local tests, not production |
| `relay/test_client.py` | Acceptance test for `t.php`, the door or `ref_relay.py` (55 checks; `--ref` runs store-level checks in process) |
| `relay/manifest.py`, `publish-entries.cmd` | Create, sign, publish and read the MANIFEST |
| `relay/window_setup.py`, `window_client.py`, `mock_ydisk.py` | Window wizard (`--publish`, `--update`), a reader that behaves like a phone, a fake Yandex Disk for local tests |
| `relay/README.md`, `relay/DEPLOYED.md` | How to deploy and operate; live addresses and the maintenance table |
| `relay/deploy/` | Built `t.php`, the door bundle, `project.key`. **Secrets — never open, print or copy** |
| `sim/` | `presence_sim.py`, `bridge_sim.py`, `dht_probe.py` (the DHT reference), `algo_check.py`, results |

**What is normative for what.** Code first: `tr1.py` for the object format, `t.php` for relay behaviour,
`manifest.py` + `friends/core/Manifest.java` for the MANIFEST. `ANDROID.md` governs the base object, versions,
IDENTITY, crypto and relay ops. This repository's `tasks/friends-network.md` §13 governs the app-level types (LINK,
STATUS fields, LIST and cards, PUBLIC, MSG, Text8, the DHT record). `CONCEPT.md` explains why.

**Secrets** live in `relay/deploy/t.php` (relay secret, door secret, Yandex OAuth token), `relay/deploy/project.key`
(the only MANIFEST signing key; it cannot be rotated without an app release, because its public half is pinned in
`friends/Project.java`) and the door bundle. An agent never reads `relay/deploy/`.

**Operations** (procedures in `relay/DEPLOYED.md`): check the relay or a door with `test_client.py <url>`; after a
`t.php` change run `window_setup.py --update`, then the owner uploads the file; rebuild the door with
`door_setup.py`; republish entry points with `publish-entries.cmd`. Deploying, uploading and touching the live
database are the owner's actions.

## The contract between the projects

| App (`friends/…`) | p2p |
|---|---|
| `core/TrObject`, `core/Bytes` | `tr1.py` (`parse_object`, `make_object`), `t.php` `parseObject` |
| `core/Wire` | `t.php` ops 2/4/5/6; `tr1.py` `make_sync`/`make_cards`/`make_find`/`parse_*` |
| `core/Window`, `DiskWindow` | `t.php` `windowFiles`/`windowShard`, `window_client.py` |
| `core/Manifest`, `Project` | `manifest.py`, `publish-entries.cmd`, `deploy/project.key` |
| `Routes`, `DiskWindow.SEED` | Addresses in `DEPLOYED.md`; `DOORS` in the deployed `t.php` |
| `core/Dht`, `core/Lookup`, `core/Udp` | `ANDROID.md` §9, `sim/dht_probe.py` |
| test `FakeRelay` | The rules of `ref_relay.py` |
| tests `VectorsTest`, `CrossTest`, `WindowTest`, `ManifestTest`, `EdgesTest` | Vectors produced by `tr1.py`, `ref_relay.py`, `manifest.py`; `ANDROID.md` §3.11, §5.6 |

**Constants that must be equal on both sides** (app class → p2p file):

| Constant | App | p2p |
|---|---|---|
| Request header `'T' 0x01 op "TRP1"`; ops INFO 2, SYNC 4, CARDS 5, FIND 6 | `core/Wire` | `t.php`, `tr1.py` |
| Signing prefix `"TR1"`; epoch 1767225600 (versions are minutes since 2026-01-01) | `core/TrObject` | `t.php`, `tr1.py` |
| Object ≤600 B, key ≤16 B | `core/TrObject` | `t.php` |
| Request/answer 4096/8192 B, 16 objects, 256 subscriptions; refs 1024, cards 64, inflate 32768, card 512 | `core/Wire`, `core/Card` | `t.php`, `tr1.py` |
| Card ref = SHA-256(kind‖key)[:6] | `core/Card`, `Books` | `t.php` |
| FIND: ShortID 2..6, nick ≤24 B; SYNC kinds 0/1/2; CARDS bits 1/2/4; INFO caps 0x08 | `core/Wire` | `t.php`, `tr1.py` |
| Proof of work 22 bits (TLV 0x05); IDENTITY flags 0x3C, caps 0x8000 | `core/Identity` | `t.php`, `tr1.py`, `manifest.py --pow-bits` |
| STATUS flags 0x7C; "online" = 25 min | `core/Status` | `tr1.py`, `t.php` |
| MSG type 131, flags 0xB9, key 6 B — the relay rejects any other shape and skips MSG in FEED and SYNC kind 2 | `core/Msg` | `t.php`, `tr1.py`, `ref_relay.py` |
| MANIFEST type 7, kinds 1/2 | `core/Manifest` | `manifest.py` |
| Window magic `'W'` 1/2 and file names | `core/Window`, `DiskWindow` | `t.php`, `tr1.py` |
| Future tolerance 60 min | `core/Sync` | `t.php` |
| ≤8 doors from INFO; UA `tropa/1` | `Routes`, `Relay`, `DiskWindow` | `ANDROID.md`, `DEPLOYED.md` |

Type numbers in use: IDENTITY 0, STATUS 1, LIST 2, MANIFEST 7, LINK 128, PUBLIC 129, MSG 131. DIRECT 4 is reserved
and unused; FEED (op 1) is legacy and the app does not use it.

**When you change one side:**

| Change | Also update |
|---|---|
| A relay limit, op or answer field | App: `core/Wire`/`TrObject`/`Identity`/`Sync`, test `FakeRelay`, vectors if bytes change, the numbers in `tasks/friends-network.md` §6/§13 |
| Anything in `t.php` | p2p: `ref_relay.py`, `tr1.py`, `test_client.py`, `README.md`/`DEPLOYED.md`/`ANDROID.md`; then `window_setup.py --update` and the owner's upload |
| A new app-level type that needs only generic carriage | Nothing on the relay |
| A new type that needs relay filtering or a canonical form (as MSG did) | The whole relay chain above |
| A new MANIFEST kind | `manifest.py` `KINDS`, `core/Manifest` |
| An endpoint moves | `Routes`, `DiskWindow.SEED`, `DOORS`, `publish-entries.cmd` |
| A released format | **Never changed** — add a new type or field instead; unknown fields, types and kinds must keep passing through |

## Testing

- **JVM, offline** (default): `app/src/test/java/com/fanok/audiobooks/friends/**` — `FakeRelay`, `MemoryLocal`,
  simulated phones, format vectors. See the map's "Tests".
- **Against a local reference relay:** start `ref_relay.py` (e.g. port 8911 with 16 proof-of-work bits) and point the
  live tests at it.
- **Live tests are opt-in by environment variable** (Gradle forwards no `-D` properties): `RelayLiveTest`
  (`FRIENDS_RELAY`, `FRIENDS_POW`, `FRIENDS_PROJECT_PK`), `PeerBotTest` (`FRIENDS_BOT_RELAY`, `_NICK`, `_CODE`, …),
  `DhtLiveTest` (`FRIENDS_DHT=1`). Each run **creates identities on the target relay**. Owner decisions: no bots on
  the live network, do not touch the live database — use `ref_relay.py`.
- The relay itself: `test_client.py` (55 checks). The 05.12.2026 relay changes (MSG, stream quota, purge, schema 2)
  were checked only against `ref_relay.py`, not on PHP. The 08.12.2026 window upload order in `t.php` `windowRun`
  (while shards wait, the first slot goes in turn to a shard, `now.bin`, `base.bin`; a forced publish re-queues every
  uploaded shard; names and contents unchanged) was checked only on a Python model of the loop; the previous file is in `p2p/backup/`.

## Status

Shipped: relay, LINK, STATUS, lists and cards, feed, window read, DHT, MANIFEST, «Сейчас в сети» (8.6.3); members
limited to those the relay still holds (8.6.4); messages, book advice, reactions, notifications, tabs (8.6.5 — the
progress log calls this work «8.7»).

Not implemented: a personal box on the user's own Yandex Disk (and the relay reading such boxes); friends of
friends; a delete operation on the relay; a separate test network; a second door; measuring whether Yandex Disk
opens on white-list mobile networks.

Not verified: none of the 8.6.5 features (chat, notifications, tabs) on a real device; the window and the DHT on a
device; whether the MSG-aware `t.php` of 05.12.2026 was uploaded to the hosting; whether a cron on `?tick` exists.

## Known drift in the documents

| Document | Stale statement | Actual |
|---|---|---|
| `p2p/ANDROID.md`, `p2p/relay/DEPLOYED.md` | "State on 02.12"; 52 checks | `test_client.py` has 55 |
| `p2p/ANDROID.md` §15.2 | MANIFEST "not implemented" | Implemented (`manifest.py`, `core/Manifest`, `Project`) |
| `p2p/ANDROID.md` §3.5 | Type table | Lacks LINK 128 and PUBLIC 129 |
| `p2p/relay/DEPLOYED.md` | DHT "not yet in the app" | In the app (`core/Dht`, `DhtClient`) |
| `tasks/friends-network.md` | Spec of this repository | Brought to the 8.6.5 state on 2026-12-07; §13 (formats) is authoritative, the personal-box design is kept as not implemented |

The p2p documents were not edited from this repository's sessions, except `ANDROID.md` §9.5 and §9.7 (when the
client uses the DHT) and `relay/README.md`'s window paragraph on 2026-12-08; correcting the rest is a task in that
project.

## Reading order for an agent

1. [docs/index/friends.md](index/friends.md) — the client's layers, flows, invariants.
2. This file — when a change touches a format, a constant, a route or a test against a relay.
3. `tasks/friends-network.md` §13 (app-level formats), then `p2p/ANDROID.md` by section (Grep `^#`; never whole).
4. `tasks/friends-network-progress.md` — only for the history of a decision; «Решения владельца» lists what must not
   be reopened.
