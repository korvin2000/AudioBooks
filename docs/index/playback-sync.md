# Map: playback, downloads, cloud sync, updates

Packages `service/`, `download/`, `broadcasts/`, `sync/`, `update/` under `app/src/main/java/com/fanok/audiobooks/`
(paths below are relative to it; `:N` is a line as of 8.6.5 — re-grep before relying on it). Class one-liners:
[classes.md](classes.md). Hub: [README.md](README.md).

## What lives where

| Package | Holds |
|---|---|
| `service/` | `MediaPlayerService` (3.7k lines, a `MediaBrowserServiceCompat`): one book on one long-lived ExoPlayer; MediaSession, notification, sleep timer, face-down pause, effects, Android Auto browse tree. Pure policies (`Checkpoint`, `PlaybackErrorPolicy`, `PatientLoadErrorPolicy`, `SeekStep`, `SleepWarning`, `ShakeDetector`, `PlaybackSettings`, `BrowseTree`), PCM processors (`SkipSilenceProcessor`, `BalanceAudioProcessor`, `SpectrumMeter`, `EndAwareRenderersFactory`), `ExoDownloadService` |
| `download/` | Identity (`DownloadIds`), per-book status (`DownloadStatus*`), `DownloadMonitor`, `DownloadRenewal` (expired signed URLs), `BookDownloader` (whole book), `StoreLocation` (move the Media3 store). The heavy work is in `util/DownloadUtil` and `util/DownloadStorageHelper` |
| `broadcasts/` | `DownloadActionReceiver` (notification actions, `goAsync`), `OnCancelBroadcastReceiver` (dismissed notification → `ACTION_STOP`) |
| `sync/` | Self-contained module: library, history, people, positions, settings as one gzip JSON in Google Drive appData or the Yandex Disk app folder; three-way merge. Facade `CloudSync`, SPI `Cloud`/`CloudService`/`CloudAccount`, transports `GoogleDrive`/`YandexDisk`, `SyncRun`, pure `Snapshot`, `DeviceState`, `SyncedSettings`, `SyncSettingsFragment` |
| `update/` | Self-updater: `Updater` (check GitHub → mirror → Yandex Disk → 4pda; download, verify, install), pure `UpdateSources`, `UpdateFileProvider` (authority `${applicationId}.update`) |

## Flows

1. **Play a book.** `presenter/BookPresenter.playAudio` → `MediaPlayerService.start(Request)` (`pendingRequest`) →
   `onStartCommand` (`enterForeground` first) → `apply` → `loadChapter` (`++gen`) → on `dbExecutor`
   `util/DownloadUtil.playbackFor` (exported own copy → completed download → network through a read-only
   `CacheDataSource`; the network side is the HTTP/1.1 client `App.getDownloadHttpClient`, also used by downloads —
   HTTP/2 stalled streams after buffer pauses) → `onSourceResolved` (`gen` check, clipping by `timeStart/timeFinish`) → `player.prepare`.
   A sold book's fragment (`BookPresenter.playFragment`) is a `Request.sample`: `playbackFor` skips the copy/download
   lookup and the cache key (still the book's route), and `snapshot()` is null, so no checkpoint, listener, legacy
   title/seconds, chapter length or bookmark is written under the book.
2. **Save and resume the place.** `progressTick` every 10 s, and pause, error, chapter change → `checkpointNow` →
   `pojo/StorageUtil.storeCheckpoint` (prefs file `STORAGE`: `checkpoint:<url>`, `checkpoint_last`) →
   `CheckpointListener`s (`CloudSync`, `friends/Engine`). Cold start (media button, car): `restoreBook` →
   `AudioListDBModel.getRows` → `Checkpoint.clampTo` → `apply`.
3. **Chapters and rewind.** `next`/`previous`/`select` → `offerSeekUndo` → `loadChapter`. A seek before 0 →
   `rewindIntoPrevious` (previous chapter at `length+delta`; unknown length → `rewindFromEndMs` applied on READY).
   «Кнопки плеера»: `activity/BookActivity.bindTopSideButtons` (prefs `seekButtonsPref`, `chapterButtonsPref`,
   `seek_mode`) → `BookPresenter.seekBy` → broadcast with `ms` → service `seekFromApp`.
4. **Sleep timer.** `Broadcast_SleepTimer` → `onSleepTimerCommand` → `armSleepTimer` (`Hourglass` counts only while
   playing; clock mode always) → `onSleepTimerTick` (beeps, fade) → `onSleepTimerFired` (pause + 60 s shake-to-wake
   window, or `stop()`; `ShakeDetector` tells the shake). End-of-chapter timer: `onChapterEnded` pauses at every
   chapter's end; the timer stays armed until turned off or stale (a pause over 30 min).
5. **Download, play offline.** `DownloadUtil.addDownloads` (data = Gson `BookPOJO`) → `ExoDownloadService` → COMPLETED:
   `addSaved` + `DownloadStorageHelper.exportCompleted` (one export queued per book; a completion during a run
   queues one more) → row `localUri` → `playbackFor` returns the own copy (no
   clipping). The held chapters (`Request.ordinals`) are swapped for the site's whole list in place by
   `offerList` → `takeList` (at the end of `apply`, or the `TakeChapterList` broadcast): no reload; a last held
   chapter that ended before it goes on to the next one at Play. Failure:
   `DownloadMonitor.onDownloadChanged` → `DownloadRenewal.failed` (401/403/410: an expired signed link is renewed); failed downloads are queued again when the internet comes back or the default network changes
   (`App.retryFailedDownloads`, keeping each one's stop reason: a paused one stays paused).
6. **Sync round.** Trigger (activity start/stop, checkpoint after 30 s paused or 5 min playing, manual) →
   `CloudSync.request` (20 s gap) → `SyncRun.run`: read remote → `Snapshot.merge(base, mine, theirs)` → retry if the
   remote `tag()` moved (≤3) → `DeviceState.apply` → `cloud.write` → save base.
7. **Update.** `Updater.start` (from `App`'s activity-resume callback: the first call 15 s, then every 90 min — once more 10 min
   after a check nothing answered, none offline; a later call runs a due one at once) → `run` (route × site) → `download` →
   `verify` (package, versionCode, signers; sha256 when published) → `MainActivity.offerUpdate` → `Updater.install`. 4pda without a
   login → `Result.LOGIN` → `ForumLoginActivity`.

## State

- **Player:** prefs file `STORAGE` (checkpoints, `KEY_LAST_PLAYED`, `speed`; synchronous `commit` on stop/destroy).
  Legacy title/seconds → Room `audio` (`AudioDBModel`); learned chapter lengths → `AudioListDBModel.learnTime`;
  bookmarks → Room `bookmarkDao`. Default prefs: `rewind_back`, `seekToPausePref`, `bufferSize`, `seek_step*`,
  `flip_pause`, `skip_silence*`.
- **Checkpoint format:** `2|chapter|ms|at|url` (v1 still parsed); `equals` ignores `at`; the index is always the
  full-list index (`ordinals`).
- **Downloads:** Media3 store `<external files volume>/media3_downloads` (`App.DOWNLOAD_CACHE_DIR`). Exports under
  `DownloadStorageHelper.getDownloadPath` (app external `Download`, a picked folder or a SAF URI), laid out
  `<source>/<book>/<reader|author|DefaultVoice>/` or flat `Author - Title (Reader)`. Ids: `v1/<bookKey>/chapter/<n>`
  or `/stream/<host/path>` plus legacy ids (`DownloadIds`). `<n>` is a position: a `chapter/<n>` download holds the
  chapter only if requested for its file (same URL; else, path not shared by other chapters, the same last path
  segment: new query, token or host kept; where other chapters share that name, the request must be nearest this
  one's address; a site that signs the name itself gives the stable one, `SourceParser.mediaFileName`, audio-lib's
  chapter id) — `DownloadIds.holdsCurrent`. Otherwise (the list moved) it is another chapter's: not played,
  exported or listed for this one, no cache key lent (nor while it restarts), and `addDownloads` removes it first.
- **Sync file** `audiobooks-sync.json.gz`: `v`, `seq` (vector clock), `at`, `books`, `fav`, `hist`, `people`,
  `pos{c,ms,t,n}`, `prefs`. Only unknown **top-level** members round-trip (in `rest`, taken from the remote side);
  a new field inside a known section is dropped by older clients on rewrite — check old-reader behaviour before
  extending one. A newer file version raises `NewerException`. Base: `noBackupFilesDir/sync-base.json.gz`, valid only
  when the remote clock descends from it (otherwise the merge uses an empty base); the saved base is the state
  actually kept locally. Prefs prefix `sync_*`.
- **Merge rules** (`Snapshot`): a change on one side wins (deletion included); both changed → edit beats deletion;
  `hist` later time wins; `pos` non-start beats start, then larger `t`, tie → cloud; `prefs` cloud wins;
  `NewerException` → the file is never overwritten.
- **Updater:** prefs `auto_update`, `update_snooze_*`, `update_forum_agent`; APKs in `cacheDir/update`.

## Invariants and traps

- External commands change the user's intent (`wantPlaying`) only through the service's command methods (`play`,
  `pause`, `toggle`, `seekTo`, `setSpeed`, `next`, `previous`, …); intent, broadcast and session adapters stay thin.
  The service's own transitions also write it and must be preserved: a non-user pause in the player callback,
  `apply(request)`, a restore with no book or a book blocked by parental control. `gen` drops stale async results.
  One player for the service's whole life.
- `enterForeground()` runs first on every start command; the service never stays foreground without a book.
  Manifest types `mediaPlayback` and `dataSync`.
- The service is exported: `ACTION_EXIT` needs `EXIT_TOKEN`; the command receiver is `RECEIVER_NOT_EXPORTED`; the
  browse tree is served only to Android Auto, a system automotive app or the app's own uid.
- ExoPlayer owns audio focus and becoming-noisy. A non-user `playWhenReady=false` becomes the user's intent; a
  transient focus loss over 30 min becomes a pause.
- Errors: backoff 2/5/10/30/60 s, 30 min cap (`PlaybackErrorPolicy`). AUTH → one chapter-list refresh, only when
  `ordinals == null` and not a sample; fewer chapters, or another chapter at the current index (neither its name nor its file without the query), gives up (chapters added
  at the end are taken; lengths are kept only for the same list). Network back → the pending TRANSIENT retry runs at once.
- A book only opened is loaded paused: `currentBook()` is what the player holds, `playedBook()` the book now playing or
  played last (null once stopped) — «Сейчас играет» and «Слушаю сейчас» take the second.
- Logs carry host and status only, never a URL (signed URLs).
- A place moved by another writer (the sync) is never overwritten; Play adopts it once. A book only loaded paused
  keeps its stored place.
- Intentional: the session omits SKIP_TO_NEXT/PREVIOUS so rewind/forward custom actions take those slots; hardware
  PLAY/PAUSE never toggle; only the app's own seek adapters resume after a seek; the early-end reload happens once per
  spot; playback never writes the download cache.
- A 206 may hold less than was asked for (redirectto.cc, the audio CDN of slushat-knigi and others: 1 MiB, about a
  minute at 128 kbit/s). Media3 takes its length for the rest of the file and ends the audio there; the early-end
  reload then repeated two seconds every minute. `util/FullBodyDataSource` asks for the parts one after another: any
  HTTP source given to Media3 goes through it (`DownloadUtil.upstreamFor`).
- Threading: a single `dbExecutor` (every submit checks `isShutdown`); `onDestroy` teardown order is documented in
  place; `DownloadMonitor` is main-thread only; sync and updater each have one daemon worker.
- Sync has its own OkHttp client: no proxy, no cookies, no `BrowserHeaders`. The module boundary is enforced by
  `SyncBoundaryTest`. `DeviceState.apply` writes only values unchanged since they were read.
- Updater always verifies the same package, a higher versionCode and the same non-empty signers; it also compares
  SHA-256 when the release metadata supplies a digest (it can be absent). 100 MB cap.

## To change X, touch

| Change | Files |
|---|---|
| Player command | command method in `MediaPlayerService` + adapters (`handleIncomingAction`, `onCommandBroadcast`, `initMediaSession`) + broadcast constant in `BookPresenter` |
| Error kind | `PlaybackErrorPolicy.classify` (+ `PatientLoadErrorPolicy`) and their tests |
| Checkpoint follower | `MediaPlayerService.addCheckpointListener` at process start; must return at once |
| Car browse | `BrowseTree`, `onLoadChildren`/`bookItems` |
| Seek buttons | `SeekStep`, `BookActivity.bindTopSideButtons`, `SettingsFragment`, `res/xml/preferences.xml`, `SyncedSettings` |
| Download ids | `DownloadIds` + tests, `DownloadUtil.entriesFor`/`addDownloads`/`playbackFor` |
| New cloud | class implementing `Cloud` with a nested `Service`, `CloudSync.SERVICES`, `strings_sync.xml` |
| Synced setting | An ordinary string or boolean: `SyncedSettings.TEXTS/FLAGS/LISTS`. Other types and live settings (integers, playback values in `STORAGE`): also their explicit read/write, validation and post-apply effects there. Paths, proxy, cookies and the parental PIN stay device-local on purpose |
| Update source | `UpdateSources` + tests, `Updater.Site`/`latest`/`download` |

## Tests

JVM: `service/` (`CheckpointTest`, `PlaybackErrorPolicyTest`, `PatientLoadErrorPolicyTest`,
`EndAwareRenderersFactoryTest`, processors, `SleepWarningTest`, `ShakeDetectorTest`, `PlaybackSettingsTest`, `SessionExtrasTest`,
`BrowseTreeTest`), `download/` (`DownloadIdsTest`, `DownloadStatusTest`), `sync/` (`SnapshotTest`,
`SyncBoundaryTest`), `update/UpdateSourcesTest`. Not covered on the JVM: `MediaPlayerService`, `DownloadMonitor`,
`DownloadRenewal`, `SyncRun`, `DeviceState`, the updater's network path. Instrumented: `MediaPlayerServiceTest`
(MockWebServer over loopback HTTPS, `setUpstreamFactoryForTest`) and the download/export tests — a connected run needs
the owner's permission (CLAUDE.md, emulator rule 7).

## Docs

- [docs/cloud-sync.md](../cloud-sync.md) — current: owner setup (Google, Yandex) and design.
- [tasks/cloud-sync.md](../../tasks/cloud-sync.md) — design history (v2/v3), corrected to the shipped code; for how
  it works prefer `docs/cloud-sync.md` and the code.
- [docs/other-apps-offline-downloads.md](../other-apps-offline-downloads.md) — research on other apps' offline formats
  for an import parser, not a spec.
- [docs/http-clients.md](../http-clients.md) — the updater's and sync's HTTP clients.
- `tasks/plan.md` §2.5 (audio and downloads) matches `refreshChapters`; `tasks/open-issues.md` notes that the refresh
  during playback was never exercised on a device.
