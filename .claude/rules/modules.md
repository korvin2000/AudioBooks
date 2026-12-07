---
paths:
  - "app/src/main/java/com/fanok/audiobooks/friends/**"
  - "app/src/main/java/com/fanok/audiobooks/sync/**"
  - "app/src/main/java/com/fanok/audiobooks/service/**"
  - "app/src/main/java/com/fanok/audiobooks/download/**"
---

# Self-contained modules and the player

Maps: `docs/index/friends.md`, `docs/index/playback-sync.md`.

- `friends/core` is plain Java: no Android, OkHttp, app imports or reflection. `friends/ui` uses only `Friends` and
  `Alerts`. The app enters the module only through the points `FriendsBoundaryTest` lists. `sync/` has its own
  boundary (`SyncBoundaryTest`). A failing boundary test means the design rule was broken — fix the code.
- Friends wire formats, constants and crypto labels are frozen after release and shared with the relay project
  `C:\work2000\p2p` — read `docs/friends-network.md` before touching `friends/core` codecs. Verify the signature
  before opening a body (no MAC). The lenient-TLS retry and the `tropa/1` UA are owner decisions.
- `friends.db`: the chat tables were added with IF NOT EXISTS in `onOpen` and the version left at 2 so that 8.6
  still opens the file after a downgrade. Keep that scheme working; choose the migration that fits a future change.
- `MediaPlayerService`: route external commands through the command methods and keep the service's own
  `wantPlaying` transitions; check `gen` after every async step; call `enterForeground()` first on a start command;
  never overwrite a place another writer moved; never log a media URL.
- The sync merge rules live in pure `Snapshot`. An ordinary synced string or boolean goes into the `SyncedSettings`
  allow-list; other types need their read/write, validation and post-apply handling there. Only unknown top-level
  members of the sync file survive an older client.
- Download ids, the checkpoint format and the sync file's field names are persisted formats.
