# Map: friends network («Сеть друзей»)

Packages `friends/`, `friends/core/`, `friends/ui/` under `app/src/main/java/com/fanok/audiobooks/` (paths below are
relative to it; `:N` is a line as of 8.6.5 — re-grep before relying on it). Class one-liners:
[classes.md](classes.md). Hub: [README.md](README.md).

## What it is

A drawer section (Друзья · Лента · В сети · Профиль). A user joins with a name only and gets a code `XXXX-XXXX`;
friends see each other's online state, current book and percent, history, favourites, authors and narrators, and
exchange messages (text, book advice, reactions) with notifications. No account, e-mail or phone. Chat history is
stored on the phones only; an encrypted message not yet acknowledged also sits in the relay (or in a fallback DHT
record) for delivery.

Each phone has an Ed25519 identity derived from a 32-byte master secret (HKDF-SHA256), an X25519 exchange key, a group
key (shared by a LINK, for friends' objects) and pair keys (LINK, MSG). Encryption is ChaCha20 **without a MAC**: the
Ed25519 signature covers the ciphertext. Library: BouncyCastle lightweight API (`bcprov-jdk18on`), no JCA provider.

Data travels as signed TR/1 objects (≤600 B) through any reachable store: the PHP relay (ops INFO, SYNC, CARDS, FIND),
its Cloudflare door, the app's proxy in use (`AppProxy.inUse`: built-in or the automatic mode's; in the automatic mode also its
verified spares, `AppProxy.spares`, tried last and never moving the app's proxy; the map shows them as one "через прокси"
line, `Routes.better`; a 429 through a proxy rests that route only, `Routes.rest`, one on the device's route all), the relay's read-only public Yandex Disk "window", and the BitTorrent DHT
(BEP 44). A project key pinned in `friends/Project.java` signs the MANIFEST of entry points.

**The relay, the door, the window tooling, the protocol guide and the reference code live in a separate project,
`C:\work2000\p2p` (no commits, no remote, secrets in `relay/deploy/`).** Read
[docs/friends-network.md](../friends-network.md) before changing a format, a shared constant, a route or a test that
talks to a relay: it lists what must stay equal on both sides.

Privacy model: IDENTITY (name, keys) is public; STATUS and lists are readable by friends only; LINK and MSG by the
pair only; PUBLIC (open status) is a switch the user controls — it is pre-checked on the join screen (owner
decision). The owner's stated priority is delivery over security; the relay sees who reads whose lists (spec §10).

`assets/people/people.bin` is **not** part of this module: it is the built-in authors/narrators index of
`search/PeopleIndex` (see [net-search.md](net-search.md), `tools/people/README.md`).

## Layers (direction: ui → friends → core)

| Layer | Rule | Enforced by |
|---|---|---|
| `friends/core` | Plain Java: codecs, crypto, round logic (`Sync` with `Sync.Local`, `Sync.Transport`), DHT and window formats. No Android, OkHttp, app imports or reflection (R8 renames it; no keep rules) | `core/FriendsCoreBoundaryTest` |
| `friends/` | Android side: facade `Friends`, the one worker thread `Engine`, `Db` (= `Sync.Local`), `Relay` (= `Sync.Transport`), `DiskWindow`, `DhtClient`, `Alerts`, `Library`, pure rules (`Feed`, `Chats`, `Notices`, `Beat`, `Rhythm`) | `FriendsBoundaryTest` |
| `friends/ui` | Fragments and adapters; use only `Friends` and `Alerts`, never core | no `friends.core` import |

App → module entry points (the only ones allowed): `App.onCreate` → `Friends.install`; `MainPresenter` →
`FriendsSection.open`; `MainActivity` (badge, notification routing, permission); `BookActivity` → `RecommendSheet`.
The module uses of the app (among others): `MediaPlayerService` checkpoints, `BookPresenter.getSpeed`, Room models,
`ListeningProgress`, `ParentalControl`, `Provider`, `AppProxy.deviceClient`, `AppRegion`, `BooksListAddapter`,
`FavoritesSwitcher`, `Url.canonical`. It must not use `sync.*`, `BrowserHeaders`, `USER_AGENT`, the app's
`getOkHttpClient` or `ProxySelector.getDefault` (`FriendsBoundaryTest`).

## Flows

1. **Join.** `ui/JoinFragment` → `Friends.join` → `Engine.join` → `Me.open`/`commit` (install number) →
   `Me.create` → `Sync.create` (master, nick, code in kv) → `Engine.start` (builds `Sync`, `Relay`, `DiskWindow`,
   `DhtClient`) → `tick`: `Me.prove` (22-bit proof of work) → `Sync.seal` signs IDENTITY.
2. **Add a friend by name and code.** `ui/AddFragment` → `Engine.add` → `Sync.add` (`AddCode.parse`, FIND by tag, nick
   must match) → `Friendships.ask` → next `seal` sends a LINK under the pair key → the peer's `interpret` →
   `Friendships.incoming` (matching code secret auto-accepts) → both LINKs say yes = FRIEND (`Peer.relation`). Offline
   adds queue in kv `adds`.
3. **Round.** `Engine.tick` → `Sync.round` (`chats.reconcile`, `statusCard`, `seal`) → `exchange` (SYNC loop, ≤8
   calls, subscriptions OWNER/INBOX/peers/ALL) → `pick` → `applying(absorb)` in one transaction → cards, `sealPages`,
   `cards.friends`. Relay down → `Engine.fallback`: window (`DiskWindow.read`), then DHT (`DhtClient.readDue`: every
   5 min, every 30 while the window helps and no chat or unacked message waits; 3 lookups, open chats first but the
   last slot to another friend). Then `record` (my DHT record; my MSG in it while the store is out of reach, or for a
   chat whose message of mine has waited 30 min for its acknowledgement, or whose friend still carries a message I
   acknowledged written 30 min ago, `ChatSync.WAITS_MS`; its window then cut to 320 B on the store too), `probe`,
   `queued`, INFO, `notices`, `changed`, `plan`.
   kv `reached` = the relay or a door answered this round; `synced` = something was read this round (store, window or
   DHT). A DHT "closed" mark (a day) is ignored once Android joins a new network (`DhtClient.networkChanged`); a window
   file whose body differs from the listed MD5 is read again next run, refused only when it matches and does not parse.
4. **Status.** The player's checkpoint listener → `Engine.saw` → `Beat` → `publish` → `Sync.status` → `seal` makes
   STATUS under the group key. The open PUBLIC copy joins that batch **only when the user switched open sharing
   on**; switching it off publishes one open "left" status and then nothing.
5. **Lists.** `Engine.collect` → `Library.read` → `Sync.lists` → `ShelfSync` (fewest pages to change; pages go only
   after their cards). Readers: `interpret` LIST → `ShelfSync.read` → the `entry` table; screens call
   `Friends.resolve` (`CardSync`).
6. **Messages.** `ui/ChatFragment` → `Friends.send` → `Sync.send` → `ChatSync.queue` → `ChatSync.seal` inside the
   `Sync.seal` batch (key `Keys.msgTo`). Receiving: `interpret` → `ChatSync.receive` → `Notices` decides, `Alerts`
   posts; `FriendsReceiver` handles reply and read.

## State and formats

- `friends.db` (version 2, WAL, in Android backup): `kv`, `obj`, `ident`, `peer`, `sub`, `card`, `orphan`, `route`,
  `entry`, `seen`, `met`; chat tables `msg`, `chat` are created in `onOpen` (IF NOT EXISTS). The version stays 2 on
  purpose so 8.6 can open the file after a downgrade.
- Files in `noBackupFilesDir`: `friends.install` (install number, deliberately outside the backup), `friends.off`.
  Pref `friends_section`.
- Signing prefix `TR1`; requests `'T' 0x01 op "TRP1"`; window files `'W' 0x01/0x02 "TRP1"`; DHT salt `TRP1`, record
  ≤990 B. Versions are minutes since 2026-01-01. Types: IDENTITY 0, STATUS 1, LIST 2, MANIFEST 7, LINK 128,
  PUBLIC 129, MSG 131 (DIRECT 4 reserved, unused). Formats are frozen after release (spec §13).
- The relay enforces part of this: a MSG must have flags `0xB9` and a 6-byte key or it is rejected; limits, op codes
  and magic strings are duplicated in the relay's code. The full table of shared constants is in
  [docs/friends-network.md](../friends-network.md).

## Invariants and traps

- No MAC: open a body only after its signature verifies (`core/Cipher`).
- MSG has its own HKDF label (`"TR1 msg"` vs `"TR1 pair"`): LINK and MSG never share a nonce space. A code secret of
  0 means "no code".
- One version per publication batch with distinct salts; `ver = max(prev+1, minute)`; sealing is refused when the
  counter is over 30 min ahead and rebased over 60 min.
- A LINK missing on the relay does **not** end a friendship; only an explicit "no" does.
- Two writer protections: a newer own STATUS from another install sets the persistent PASSIVE; a recent event of
  another install also sets a separate temporary chat hold (`chat_held`). «Использовать здесь» (take over) clears
  both and gates messages on re-reading the owner stream. A change that checks only PASSIVE misses the chat hold.
- Quarantine: an object that cannot be understood rolls back the whole answer, which is re-applied without it.
  Storage failures (`StorageException`) are never quarantined.
- The first SYNC request of each round never carries my MSG (a store reset is only visible in an answer).
- Unknown fields, types and kinds are kept and passed on unchanged. The card key is frozen: `Url.canonical`, no
  fragment, no trailing slash, ref = SHA-256(kind‖key)[:6] (`Books`, `BooksTest`).
- Transport is deliberately **not** the browser disguise: UA `tropa/1`, `Accept-Encoding: identity`, clients built
  explicitly, the app-wide `ProxySelector` never used. The retry with lenient TLS (ignores cert and host name) is an
  owner decision for this anonymous transport only (`Relay`, spec §14.1, `docs/http-clients.md`).
- Yandex is never used for Ukraine or an unknown region, nor with a Ukrainian SIM or network country
  (`DiskWindow`, `Engine`).
- Threading: one MIN_PRIORITY worker owns the DB and the logic; the snapshot is volatile and replaced whole;
  listeners are coalesced on the main thread; DHT router DNS has its own thread.
- kv key `reread2` was renamed on purpose (forces one full re-read after the update).

## Status (8.6.5)

Merged and released: relay, LINK, STATUS, lists and cards, feed, window read, DHT, MANIFEST, «Сейчас в сети»
(8.6.3); members limited to those the relay still holds (8.6.4); messages, notifications, tabs (in the `v8.6.5` tag;
the log and some code comments call this work «8.7»). No unmerged friends branches. Not implemented: a personal box
on the user's own Yandex Disk, friends of friends, a delete operation on the relay, a separate test network.
**None of the 8.6.5 features was checked on a real device**; the window and the DHT were not either. Full list:
[docs/friends-network.md](../friends-network.md) "Status".

## Tests

`app/src/test/java/com/fanok/audiobooks/friends/**` (42 files). Core: `SyncTest`, `ChatTest`, `SyncFixesTest`,
`PublicTest`; vectors `CrossTest` (against the RFCs and `tr1.py`), `VectorsTest`, `EdgesTest`, `MsgTest`, `DhtTest`
(BEP 44), `LookupTest`, `WindowTest`, `ManifestTest`. Reusable: `FakeRelay` (in-memory relay with the node's rules),
`MemoryLocal` (`Sync.Local`), `SyncTest.Phone`/`ChatTest.Phone`, `Fixtures`, `Hex`. `DbChatsTest` runs the chat SQL
against `jdbc:sqlite::memory:` (sqlite-jdbc), not `Db` itself. Opt-in live tests, switched on by environment
variable: `RelayLiveTest` (`FRIENDS_RELAY`, `FRIENDS_POW`, `FRIENDS_PROJECT_PK`), `DhtLiveTest` (`FRIENDS_DHT=1`),
`PeerBotTest` (`FRIENDS_BOT_*`). They create identities on the target relay: point them at the local reference relay
(`p2p/relay/ref_relay.py`), never at the live one (owner decision).

## Docs

- [docs/friends-network.md](../friends-network.md) — both projects: the p2p project's files, the cross-project
  contract and constants, what to update on the other side, testing against a relay, status.
- [tasks/friends-network.md](../../tasks/friends-network.md) (88 KB, RU) — the spec. §13 (app-level formats) is
  authoritative and frozen; the base object, crypto and relay ops are in `C:\work2000\p2p\ANDROID.md`; the MANIFEST
  format is normative only in `manifest.py` and `core/Manifest`. For structure, tables and schedule trust the code.
- [tasks/friends-network-progress.md](../../tasks/friends-network-progress.md) (68 KB) — dated log; «Решения
  владельца» lists decisions that must not be reopened.
- [tasks/friends-network-open-problems.md](../../tasks/friends-network-open-problems.md) — П1–П4 solved, П5 partly
  (the module is ≈20k lines), П6 done except friends of friends.

Grep headings (`^#`) in these files and read one section; never read them whole.
