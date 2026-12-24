package com.fanok.audiobooks.service;

import static android.support.v4.media.MediaBrowserCompat.MediaItem.FLAG_PLAYABLE;
import static com.fanok.audiobooks.activity.BookActivity.Broadcast_SET_IMAGE;
import static com.fanok.audiobooks.activity.BookActivity.Broadcast_SET_PROGRESS;
import static com.fanok.audiobooks.activity.BookActivity.Broadcast_SEEK_UNDO_OFFER;
import static com.fanok.audiobooks.activity.BookActivity.Broadcast_SET_SELECTION;
import static com.fanok.audiobooks.activity.BookActivity.Broadcast_SET_TITLE;
import static com.fanok.audiobooks.activity.BookActivity.Broadcast_SHOW_EQUALIZER;
import static com.fanok.audiobooks.activity.BookActivity.Broadcast_SHOW_RATING;
import static com.fanok.audiobooks.activity.SleepTimerActivity.Broadcast_UPDATE_TIMER_START;
import static com.fanok.audiobooks.activity.SleepTimerActivity.bradcast_FinishTimer;
import static com.fanok.audiobooks.activity.SleepTimerActivity.bradcast_UpdateTimer;
import static com.fanok.audiobooks.android_equalizer.EqualizerFragment.Broadcast_EqualizerEnabled;
import static com.fanok.audiobooks.android_equalizer.EqualizerFragment.Broadcast_ReverbChanged;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_Equalizer;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_PAUSE;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_PLAY;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_PLAY_NEXT;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_PLAY_PREVIOUS;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_RESUME;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_SEEK_NEXT_30;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_SEEK_PREVIOUS_10;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_SEEK_TO;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_SEEK_UNDO;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_SET_SPEED;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_SHOW_TITLE;
import static com.fanok.audiobooks.presenter.SleepTimerPresenter.Broadcast_SleepTimer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.SearchManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.media.audiofx.Equalizer;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.PresetReverb;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Build.VERSION;
import android.os.Build.VERSION_CODES;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaBrowserCompat.MediaItem;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.Toast;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.annotation.VisibleForTesting;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.IntentCompat;
import androidx.media.MediaBrowserServiceCompat;
import androidx.media.MediaSessionManager;
import androidx.media.session.MediaButtonReceiver;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.AuxEffectInfo;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem.ClippingConfiguration;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.preference.PreferenceManager;
import com.fanok.audiobooks.App;
import com.fanok.audiobooks.Hourglass;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.activity.BookActivity;
import com.fanok.audiobooks.activity.LoadBook;
import com.fanok.audiobooks.activity.SearchableActivity;
import com.fanok.audiobooks.android_equalizer.EqualizerModel;
import com.fanok.audiobooks.android_equalizer.Settings;
import com.fanok.audiobooks.broadcasts.OnCancelBroadcastReceiver;
import com.fanok.audiobooks.model.AudioDBModel;
import com.fanok.audiobooks.model.AudioListDBModel;
import com.fanok.audiobooks.model.AudioModel;
import com.fanok.audiobooks.model.BookmarkRules;
import com.fanok.audiobooks.model.BooksDBModel;
import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.StorageUtil;
import com.fanok.audiobooks.policy.DefaultCover;
import com.fanok.audiobooks.policy.EmbeddedCover;
import com.fanok.audiobooks.policy.ParentalControl;
import com.fanok.audiobooks.presenter.BookPresenter;
import com.fanok.audiobooks.presenter.SleepTimerPresenter;
import com.fanok.audiobooks.room.AppDatabase;
import com.fanok.audiobooks.room.BookmarkDao;
import com.fanok.audiobooks.room.BookmarkEntity;
import com.fanok.audiobooks.room.BooksAudioEntity;
import com.fanok.audiobooks.util.DeletionPlanner;
import com.fanok.audiobooks.util.DownloadStorageHelper;
import com.fanok.audiobooks.util.DownloadUtil;
import com.fanok.audiobooks.util.SeekUndo;
import com.squareup.picasso.Picasso;
import com.squareup.picasso.Target;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.jsoup.HttpStatusException;

/**
 * Plays one book. The user's intent ({@link #wantPlaying}) is changed only by the commands {@link #play()},
 * {@link #pause()}, {@link #toggle()}, {@link #seekTo(long)}, {@link #setSpeed(float)}, {@link #next()},
 * {@link #previous()}, {@link #select(int, boolean)}, {@link #seekAndPlay(long)} and {@link #stop()}; notification
 * actions, media buttons, session callbacks and the app's broadcasts are thin adapters over them. Every command
 * sets the intent first; asynchronous completions read the intent as it is when they land. One {@link ExoPlayer}
 * lives as long as the service; a chapter change only replaces its media source. Every replacement (requested,
 * not completed) and stop bumps {@link #gen}, and asynchronous work started for an older generation is dropped.
 */
@OptIn(markerClass = UnstableApi.class)
public class MediaPlayerService extends MediaBrowserServiceCompat {

    public static final String MY_MEDIA_ROOT_ID = "Root";

    public static final String ACTION_START = "start";

    /** In-app broadcast of {@link #offerList}: the player holding the book takes {@link #offeredList}. */
    private static final String Broadcast_TAKE_LIST = "TakeChapterList";

    public static final String ACTION_PLAY = "audioBook.ACTION_PLAY";

    /** Of {@link #ACTION_PLAY}: the URL of a book the database knows, played from its checkpoint as a browser asks. */
    public static final String EXTRA_BOOK_URL = "audioBook.bookUrl";

    public static final String ACTION_PAUSE = "audioBook.ACTION_PAUSE";

    public static final String ACTION_PREVIOUS = "audioBook.ACTION_PREVIOUS";

    public static final String ACTION_REWIND = "audioBook.ACTION_REWIND";

    public static final String ACTION_FORWARD = "audioBook.ACTION_FAST_FORWARD";

    public static final String ACTION_NEXT = "audioBook.ACTION_NEXT";

    /** The notification's timer button: starts the sleep timer with the last duration set, or cancels it. */
    public static final String ACTION_TIMER = "audioBook.ACTION_TIMER";

    public static final String ACTION_STOP = "audioBook.ACTION_STOP";

    /** The notification's close button: stop, as {@link #ACTION_STOP}, and close every screen of the app. */
    public static final String ACTION_EXIT = "audioBook.ACTION_EXIT";

    /**
     * The service is exported (media browser), so a start command may come from another app: Exit, which closes the
     * app's screens, is obeyed only with this token, known to this process and to the notification it posted.
     */
    private static final String EXIT_TOKEN = UUID.randomUUID().toString();
    private static final String EXTRA_EXIT_TOKEN = "exitToken";

    private static final String TAG = "MediaPlayerService";
    //AudioPlayer notification ID
    private static final int NOTIFICATION_ID = 101;
    private static final String CHANNEL_ID = "124";
    private static final String CHANNEL_NAME = "Player";
    public static final int countAudioWereShowingRatingPopUp = 15;
    private static final long PROGRESS_INTERVAL_MS = 500;
    private static final long CHECKPOINT_INTERVAL_MS = 10_000;
    /** How far the session's position may run from the player's before it is sent again. */
    private static final long SESSION_DRIFT_MS = 1_000;
    /** How long the retry wake lock outlasts the delay of the retry it keeps on time. */
    private static final long RETRY_WAKE_MARGIN_MS = 20_000;
    /** The retry wake lock while a chapter list refresh is fetched (a few page loads, 10 s timeout each). */
    private static final long REFRESH_WAKE_MS = 60_000;
    /** The retry wake lock after the retry ran, until the player holds its own locks for the load. */
    private static final long HANDOVER_WAKE_MS = 5_000;
    /** A retry that comes during a call waits this long and looks again: focus would be refused. */
    private static final long CALL_RECHECK_MS = 3_000;
    /** A transient audio focus loss longer than this, outside a call, is taken as a pause. */
    private static final long FOCUS_LOSS_LIMIT_MS = 30 * 60_000L;
    private static final long FOCUS_LOSS_RECHECK_MS = 60_000;
    /** Waiting for data longer than this, while it should play, is shown as a stall, not as silent playback. */
    private static final long STALL_NOTICE_MS = 3_000;

    private static final long SESSION_ACTIONS = PlaybackStateCompat.ACTION_PLAY
            | PlaybackStateCompat.ACTION_PAUSE
            | PlaybackStateCompat.ACTION_PLAY_PAUSE
            //no SKIP_TO_NEXT / SKIP_TO_PREVIOUS: Android 13+ would put chapter skips beside play/pause;
            //the first two custom actions (rewind, forward by the seek step) take those slots; timer and exit follow
            | PlaybackStateCompat.ACTION_SEEK_TO
            | PlaybackStateCompat.ACTION_REWIND
            | PlaybackStateCompat.ACTION_FAST_FORWARD
            | PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID
            | PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH
            | PlaybackStateCompat.ACTION_SET_PLAYBACK_SPEED
            | PlaybackStateCompat.ACTION_SKIP_TO_QUEUE_ITEM
            | PlaybackStateCompat.ACTION_STOP;

    // Published for in-process readers; written on the main thread only.
    private static volatile boolean running;
    private static volatile boolean isPlay;
    private static volatile String currentBookUrl;
    @Nullable
    private static volatile String restoringBookUrl;
    @Nullable
    private static volatile BookPOJO currentBook;

    private static final AtomicReference<Request> pendingRequest = new AtomicReference<>();
    /** The book's whole chapter list {@link #offerList} gave, until the player holding the book takes or drops it. */
    private static final AtomicReference<Request> offeredList = new AtomicReference<>();

    private static volatile DataSource.Factory upstreamForTest;

    @Nullable
    private static volatile SessionListener sessionListener;

    /**
     * Follows what the session shows, for an in-process reader such as a launcher widget bridge; told on the main
     * thread after each publication. The service names no reader: one registers itself at process start.
     */
    public interface SessionListener {

        /**
         * @param metadata what the session shows, null without a book
         * @param state    the session's state; its speed is 0 unless playing
         * @param speed    the player's speed
         * @param seconds  the chapters' lengths in seconds (0 = unknown) when they are the whole book, else null
         * @param sleepTimer   the running sleep timer, or null; read on the main thread only
         * @param sleepMinutes a countdown's length in minutes, else 0 (to a clock time, to the chapter's end)
         */
        void onSession(@Nullable MediaMetadataCompat metadata, @NonNull PlaybackStateCompat state, float speed,
                @Nullable int[] seconds, @Nullable Hourglass sleepTimer, int sleepMinutes);
    }

    /** The one listener; null removes it. */
    public static void setSessionListener(@Nullable SessionListener listener) {
        sessionListener = listener;
    }

    private static final CopyOnWriteArrayList<CheckpointListener> checkpointListeners = new CopyOnWriteArrayList<>();

    /**
     * Told on the main thread each time the service stores where its book is, for in-process followers such as a
     * cloud sync. The service names no follower: each registers itself at process start, and must return at once.
     */
    public interface CheckpointListener {

        /** @param playing whether the user wants the book to play on (false once paused or stopped) */
        void onCheckpoint(@NonNull Checkpoint checkpoint, boolean playing);
    }

    public static void addCheckpointListener(@NonNull CheckpointListener listener) {
        checkpointListeners.addIfAbsent(listener);
    }

    public static void removeCheckpointListener(@NonNull CheckpointListener listener) {
        checkpointListeners.remove(listener);
    }

    /** What to play. Handed to the service in-process by {@link #start}, never through preferences. */
    public static final class Request {
        @Nullable
        final BookPOJO book;
        @NonNull
        final String bookUrl;
        @NonNull
        final ArrayList<AudioPOJO> chapters;
        @Nullable
        final int[] ordinals;
        final int index;
        final long positionMs;
        final boolean play;
        /** The place was chosen by the listener (a bookmark), not left there: played from it exactly. */
        final boolean exact;
        /** A sold book's fragment («Слушать фрагмент»): none of the book's chapters, so nothing of the book is stored. */
        final boolean sample;

        /**
         * @param ordinals each chapter's index in the book's full chapter list when {@code chapters} is a subset
         *                 (offline copies), else null; checkpoints always record the full-list index
         */
        public Request(@Nullable BookPOJO book, @NonNull String bookUrl, @NonNull List<AudioPOJO> chapters,
                @Nullable int[] ordinals, int index, long positionMs, boolean play) {
            this(book, bookUrl, chapters, ordinals, index, positionMs, play, false, false);
        }

        public Request(@Nullable BookPOJO book, @NonNull String bookUrl, @NonNull List<AudioPOJO> chapters,
                @Nullable int[] ordinals, int index, long positionMs, boolean play, boolean exact) {
            this(book, bookUrl, chapters, ordinals, index, positionMs, play, exact, false);
        }

        public Request(@Nullable BookPOJO book, @NonNull String bookUrl, @NonNull List<AudioPOJO> chapters,
                @Nullable int[] ordinals, int index, long positionMs, boolean play, boolean exact, boolean sample) {
            this.exact = exact;
            this.sample = sample;
            this.book = book;
            this.bookUrl = bookUrl;
            this.chapters = new ArrayList<>(chapters);
            this.ordinals = ordinals != null && ordinals.length == chapters.size() ? ordinals.clone() : null;
            this.index = index;
            this.positionMs = positionMs;
            this.play = play;
        }
    }

    private final IBinder mBinder = new LocalBinder();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();
    /** Generation of the newest queued legacy write per kind and book; an older one queued before it is stale. */
    private final ConcurrentHashMap<String, Integer> legacyWrites = new ConcurrentHashMap<>();
    private final PlaybackErrorPolicy errorPolicy = new PlaybackErrorPolicy();
    private final PatientLoadErrorPolicy loadErrorPolicy = new PatientLoadErrorPolicy(() -> this.wantPlaying);
    private final DefaultExtractorsFactory extractorsFactory =
            new DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true);

    private ExoPlayer player;
    private EndAwareRenderersFactory renderersFactory;
    private MediaSessionCompat mediaSession;
    private StorageUtil storage;
    private SharedPreferences mPreferences;
    private AudioDBModel mAudioDBModel;
    private boolean receiverRegistered;

    // the book
    @Nullable
    private BookPOJO book;
    @Nullable
    private String bookUrl;
    @Nullable
    private ArrayList<AudioPOJO> chapters;
    @Nullable
    private int[] ordinals;
    /** The loaded list is a sold book's fragment ({@link Request#sample}): no place, length or mark of it is stored. */
    private boolean sample;
    private int chapterIndex;
    /**
     * The book lists' legacy place (title and seconds) follows audio heard only: each start of playback records the
     * place heard ({@link #recordChapter}), a chapter that follows one heard is recorded as it loads, and seconds are
     * written while the book plays and once as it stops. A book only loaded (opened, restored) writes nothing: it
     * stays «Просмотренные», and one marked listened keeps its mark until it plays.
     */
    private boolean chapterUnrecorded;
    /** The book whose audio was heard since its legacy seconds were last written, or null. */
    @Nullable
    private String heardBook;
    @Nullable
    private PendingIntent contentIntent;
    private String imageUrl = "";
    private Bitmap image;
    private Target artworkTarget;
    private String artworkFailedUrl;

    // the state machine
    /** The user's intent; volatile because the load policy reads it on the playback thread. */
    private volatile boolean wantPlaying;
    private int gen;
    /** The chapter's source is being resolved on the executor. */
    private boolean resolving;
    /** A cold start is reading the last book from the database. */
    private boolean restoring;
    /** Where the chapter being loaded starts. */
    private long startPositionMs;
    /**
     * A rewind into the previous chapter, its length not known: how far before its end it goes once the chapter is
     * loaded and its length known (READY); 0 for none.
     */
    private long rewindFromEndMs;
    /** Where the chapter's audio ended early and the chapter was loaded again, {@link C#TIME_UNSET} for nowhere. */
    private long recoveredAtMs = C.TIME_UNSET;
    /** The chapter was ended where its audio ended early, short of an end Media3 never reached: Play replays. */
    private boolean finishedEarly;
    /** The load ({@link #gen}) whose chapter length is recorded or known: READY again after a seek writes nothing. */
    private int lengthKnownGen = -1;
    /** The error being shown, or retried while {@link #retryTask}/{@link #refreshTask} is pending. */
    @Nullable
    private PlaybackErrorPolicy.Kind failedKind;
    @Nullable
    private Runnable retryTask;
    @Nullable
    private Disposable refreshTask;
    /** Keeps a pending retry or refresh on time with the screen off: in IDLE the player holds no lock. */
    @Nullable
    private PowerManager.WakeLock retryWakeLock;
    @Nullable
    private ConnectivityManager.NetworkCallback networkCallback;
    /** The player gave up while playing: Next and Previous play the chapter they load. Any other command clears it. */
    private boolean resumeOnSkip;
    /** A stall notice is shown (chapter title, notification), or due after {@link #STALL_NOTICE_MS}. */
    private boolean stallShown;
    private boolean stallPending;
    private final Runnable stallNotice = this::onStallNotice;
    /** elapsedRealtime when a transient audio focus loss silenced the player, -1 while it is not silenced. */
    private long suppressedSince = -1;
    /** elapsedRealtime of the pause, 0 for "long ago" (a freshly loaded book), -1 while not paused. */
    private long pausedAt = -1;
    private long lastCheckpointAt;
    /** The checkpoint this service last stored: a stored one that differs was written by another writer. */
    @Nullable
    private Checkpoint written;
    /** The place of another writer that Play last reloaded the book at. */
    @Nullable
    private Checkpoint adopted;
    /** The book was loaded paused and no command has moved or played it since. */
    private boolean untouched;
    private int shownIcon;
    /** What the session was last given, handed to the {@link SessionListener} as one sample. */
    @Nullable
    private MediaMetadataCompat shownMetadata;
    @Nullable
    private PlaybackStateCompat shownState;
    @Nullable
    private int[] shownSeconds;
    private boolean isForeground;
    @Nullable
    private Hourglass sleepTimer;

    private boolean mEqualizerEnabled = true;
    private Equalizer mEqualizer;
    private PresetReverb presetReverb;

    /** Starts (or reaches the running) service and makes it play {@code request}. */
    public static void start(@NonNull Context context, @NonNull Request request) {
        pendingRequest.set(request);
        try {
            ContextCompat.startForegroundService(context,
                    new Intent(context, MediaPlayerService.class).setAction(ACTION_START));
        } catch (RuntimeException e) {
            pendingRequest.compareAndSet(request, null);
            throw e;
        }
    }

    /**
     * The book's whole chapter list (its site's), come after its downloaded chapters were listed: a player holding
     * them, or about to by a request on its way, takes it in place ({@link #takeList}), the playing chapter, its
     * position and the play intent untouched. Anything else is left as it is.
     */
    public static void offerList(@NonNull Context context, @NonNull String bookUrl, @NonNull List<AudioPOJO> chapters) {
        Request pending = pendingRequest.get();
        if (!bookUrl.equals(currentBookUrl) && (pending == null || !bookUrl.equals(pending.bookUrl))) {
            return; // the player neither holds the book nor is about to
        }
        offeredList.set(new Request(null, bookUrl, chapters, null, 0, 0, false));
        if (pending == null) { //else the request on its way takes it once applied (apply)
            context.sendBroadcast(new Intent(Broadcast_TAKE_LIST).setPackage(context.getPackageName()));
        }
    }

    /** Whether the user wants the loaded book to play (it may still be buffering). */
    public static boolean isPlay() {
        return isPlay;
    }

    public static boolean isRunning() {
        return running;
    }

    /** The book the service holds, or null. */
    @Nullable
    public static String currentBookUrl() {
        return currentBookUrl;
    }

    /**
     * The book a cold start (media button, «Слушать последнюю книгу», a browser client) is reading from the database
     * to play, or null: the player holds it next, unless a newer command comes first.
     */
    @Nullable
    public static String restoringBookUrl() {
        return restoringBookUrl;
    }

    /** The book the service holds, as the screen that opened it knows it; null without a book. */
    @Nullable
    public static BookPOJO currentBook() {
        return currentBook;
    }

    /**
     * "Выход" (the drawer, the notification's close button): playback ends, the notification goes, and every screen
     * of the app closes; the app stays in the recent apps. Downloads have their own service and go on.
     */
    public static void exitApp(@NonNull Context context) {
        stopPlayback(context);
        App.finishActivities();
    }

    /** Ends playback, if any, and its notification; the position is kept as on any stop. */
    public static void stopPlayback(@NonNull Context context) {
        if (running) {
            try {
                context.startService(new Intent(context, MediaPlayerService.class).setAction(ACTION_STOP));
            } catch (IllegalStateException e) {
                Log.w(TAG, "stop command refused, stopping the service", e);
                context.stopService(new Intent(context, MediaPlayerService.class));
            }
        }
    }

    public static int getNotificationId() {
        return NOTIFICATION_ID;
    }

    /** Instrumentation tests serve fixtures from a loopback HTTPS server through their own upstream. */
    @VisibleForTesting
    public static void setUpstreamFactoryForTest(@Nullable DataSource.Factory factory) {
        upstreamForTest = factory;
    }

    private final BroadcastReceiver commandReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            onCommandBroadcast(intent);
        }
    };

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int playbackState) {
            if(com.fanok.audiobooks.diagnostics.Diag.active()) com.fanok.audiobooks.diagnostics.Diag.log("player.state","state="+playbackState);
            if (playbackState == Player.STATE_ENDED) {
                recordChapterLength();
                onChapterEnded();
                return;
            }
            if (playbackState == Player.STATE_READY) {
                //READY never changes the intent and never seeks: the start position went with the source; but for
                //a rewind into a chapter of a length not known before
                errorPolicy.reset();
                failedKind = null;
                recordChapterLength();
                if (rewindFromEndMs > 0 && player.getDuration() != C.TIME_UNSET) {
                    seekTo(Math.max(0, player.getDuration() - rewindFromEndMs));
                }
                sendProgress(); //a chapter loaded paused (a rewind into the previous one) shows its own place
                publishMetadata();
            }
            publishState();
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            if(com.fanok.audiobooks.diagnostics.Diag.active()) com.fanok.audiobooks.diagnostics.Diag.log("player.playing","playing="+isPlaying);
            if (isPlaying) {
                //the place heard, whatever was written since (a mark, a place kept while it was only loaded)
                if (hasBook() && chapterIndex >= 0 && chapterIndex < chapters.size()) {
                    recordChapter(chapters.get(chapterIndex), chapterUnrecorded);
                }
                chapterUnrecorded = false;
                heardBook = sample ? null : bookUrl; // a fragment heard is none of the book's places
                checkpointNow(false); //the book now really plays: it is the last played, however short the session
                startProgress();
                onSleepTimerPlaying(true);
            } else {
                stopProgress();
                onSleepTimerPlaying(false);
                sendProgress();
            }
            publishState();
        }

        @Override
        public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
            if(com.fanok.audiobooks.diagnostics.Diag.active()) com.fanok.audiobooks.diagnostics.Diag.log("player.intent","ready="+playWhenReady+" reason="+reason);
            if (!playWhenReady && wantPlaying && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                //focus loss or unplugged headphones paused the player: from now on that is the intent
                wantPlaying = false;
                pausedAt = SystemClock.elapsedRealtime();
                checkpointNow(false);
            }
            updateFlip();
            publishState();
        }

        @Override
        public void onPlaybackSuppressionReasonChanged(int playbackSuppressionReason) {
            if(com.fanok.audiobooks.diagnostics.Diag.active()) com.fanok.audiobooks.diagnostics.Diag.log("player.suppression","reason="+playbackSuppressionReason);
            //another app's transient focus silences the player: the controls offer Play, which asks for it back
            handler.removeCallbacks(focusLossWatchdog);
            if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
                suppressedSince = SystemClock.elapsedRealtime();
                handler.postDelayed(focusLossWatchdog, FOCUS_LOSS_LIMIT_MS);
            } else {
                suppressedSince = -1;
            }
            publishState();
        }

        @Override
        public void onPlayerError(@NonNull PlaybackException error) {
            if(com.fanok.audiobooks.diagnostics.Diag.active()) com.fanok.audiobooks.diagnostics.Diag.log("player.error",error.getErrorCodeName());
            handleError(error);
        }

        @Override
        public void onAudioSessionIdChanged(int audioSessionId) {
            attachEffects();
        }
    };

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (finishIfAudioEndedEarly()) {
                return;
            }
            sendProgress();
            syncSessionPosition();
            if (SystemClock.elapsedRealtime() - lastCheckpointAt >= CHECKPOINT_INTERVAL_MS) {
                checkpointNow(false);
            }
            handler.postDelayed(this, PROGRESS_INTERVAL_MS);
        }
    };

    private final Runnable notifyTask = this::postNotification;

    private final Runnable focusLossWatchdog = this::onLongFocusLoss;
    /**
     * A new seek step redraws the notification's and the session's seek buttons; the face-down pause switched on or
     * off takes effect at once (held: prefs keep it weakly), so does skip silence.
     */
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener = (prefs, key) -> {
        if (SeekStep.PREF.equals(key)) {
            publishState();
        } else if (PREF_FLIP_PAUSE.equals(key)) {
            updateFlip();
        } else if (SkipSilenceProcessor.PREF.equals(key) || SkipSilenceProcessor.PREF_LEVEL.equals(key)) {
            applySkipSilence();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        storage = new StorageUtil(getApplicationContext());
        mPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        mPreferences.registerOnSharedPreferenceChangeListener(prefListener);
        mAudioDBModel = new AudioDBModel(this);
        createNotificationChannel();
        initMediaSession();
        initPlayer();
        registerCommandReceiver();
        registerNetworkCallback();
        EmbeddedCover.listen(embeddedCover);
        publishState();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        //1. nothing started before this point may act any more; the final position is written synchronously
        gen++;
        checkpointNow(true);

        //2. timers, handlers, artwork
        mPreferences.unregisterOnSharedPreferenceChangeListener(prefListener);
        releaseSleepTimer();
        closeFlipWindow();
        listenForFlip(false);
        SleepTimerPresenter.setTimerStarted(false);
        unregisterNetworkCallback();
        cancelRetry();
        handler.removeCallbacksAndMessages(null);
        cancelArtwork();
        EmbeddedCover.unlisten(embeddedCover);

        //3. effects, player, session
        stopEqualizer();
        if (player != null) {
            try {
                player.release();
            } catch (RuntimeException e) {
                Log.e(TAG, "player.release failed", e);
            }
            player = null;
        }
        releaseReverb();
        if (mediaSession != null) {
            try {
                mediaSession.setActive(false);
                mediaSession.release();
            } catch (RuntimeException e) {
                Log.e(TAG, "mediaSession.release failed", e);
            }
            mediaSession = null;
        }
        //the listener learns the session is gone
        shownMetadata = null;
        tellListener();

        //4. receivers
        if (receiverRegistered) {
            try {
                unregisterReceiver(commandReceiver);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "receiver was not registered", e);
            }
            receiverRegistered = false;
        }
        leaveForeground();
        removeNotification();
        isPlay = false;
        currentBookUrl = null;
        restoringBookUrl = null;
        currentBook = null;

        //5. the executor goes last; every submit checks isShutdown()
        dbExecutor.shutdown();
        //only now is the teardown complete, checkpoint included
        running = false;
    }

    /**
     * Service lifecycle methods
     */
    @Override
    public IBinder onBind(Intent intent) {
        if (SERVICE_INTERFACE.equals(intent.getAction())) {
            return super.onBind(intent);
        }
        return mBinder;
    }

    @Nullable
    @Override
    public BrowserRoot onGetRoot(@NonNull final String clientPackageName, final int clientUid,
            @Nullable final Bundle rootHints) {
        return new MediaBrowserServiceCompat.BrowserRoot(MY_MEDIA_ROOT_ID, null);
    }

    /**
     * A car ({@link #isCarClient}) browses the library, {@link BrowseTree}; any other client sees what it always saw:
     * the current book's chapters at the root and nothing else.
     */
    @Override
    public void onLoadChildren(@NonNull final String parentId, @NonNull final Result<List<MediaItem>> result) {
        if (!isCarClient()) {
            if (MY_MEDIA_ROOT_ID.equals(parentId)) {
                loadChapters(result, false);
            } else {
                result.sendResult(new ArrayList<>());
            }
            return;
        }
        switch (parentId) {
            case MY_MEDIA_ROOT_ID:
                result.sendResult(rootItems());
                break;
            case BrowseTree.NODE_CURRENT:
                loadChapters(result, true);
                break;
            case BrowseTree.NODE_HISTORY:
            case BrowseTree.NODE_FAVORITE:
            case BrowseTree.NODE_SAVED:
                loadBooks(parentId, result);
                break;
            default:
                result.sendResult(new ArrayList<>());
        }
    }

    /**
     * The library is the user's: only Android Auto, a car's own preinstalled media apps and this app read it. The
     * framework checks a browser's package against its uid; a browser the compat library cannot name (a framework
     * one before Android 9) is none of them.
     */
    private boolean isCarClient() {
        MediaSessionManager.RemoteUserInfo client;
        try {
            client = getCurrentBrowserInfo();
        } catch (IllegalStateException e) {
            return false;
        }
        if (client.getUid() == Process.myUid()) {
            return true;
        }
        PackageManager packages = getPackageManager();
        //a compat browser names its package itself: only a package of the calling uid is believed
        String[] owned = packages.getPackagesForUid(client.getUid());
        if (owned == null || !Arrays.asList(owned).contains(client.getPackageName())) {
            return false;
        }
        if (BrowseTree.ANDROID_AUTO.equals(client.getPackageName())) {
            return true;
        }
        if (!packages.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)) {
            return false;
        }
        try {
            return (packages.getApplicationInfo(client.getPackageName(), 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** The library's lists, each under the app's own name for it. */
    @NonNull
    private List<MediaItem> rootItems() {
        List<MediaItem> items = new ArrayList<>();
        for (String node : BrowseTree.rootNodes(hasBook())) {
            int title = BrowseTree.NODE_CURRENT.equals(node) ? R.string.auto_current_book
                    : BrowseTree.NODE_HISTORY.equals(node) ? R.string.menu_history
                    : BrowseTree.NODE_FAVORITE.equals(node) ? R.string.menu_favorite : R.string.menu_saved;
            MediaDescriptionCompat description = new MediaDescriptionCompat.Builder()
                    .setMediaId(node)
                    .setTitle(getString(title))
                    .build();
            items.add(new MediaItem(description, MediaItem.FLAG_BROWSABLE));
        }
        return items;
    }

    /**
     * The current book's chapters, unless parental control hides the book; the policy is read off this thread.
     * {@code bounded}: a car's list, the {@link BrowseTree#firstListedChapter} window of them.
     */
    private void loadChapters(@NonNull final Result<List<MediaItem>> result, boolean bounded) {
        if (!hasBook()) {
            result.sendResult(new ArrayList<>());
            return;
        }
        final String url = bookUrl;
        final String subtitle = bookName();
        final List<MediaBrowserCompat.MediaItem> mediaItems = new ArrayList<>();
        int from = bounded ? BrowseTree.firstListedChapter(chapters.size(), chapterIndex) : 0;
        int to = bounded ? Math.min(chapters.size(), from + BrowseTree.MAX_ITEMS) : chapters.size();
        for (int i = from; i < to; i++) {
            MediaDescriptionCompat description = new MediaDescriptionCompat.Builder()
                    .setMediaId(Integer.toString(i))
                    .setTitle(chapters.get(i).getName())
                    .setSubtitle(subtitle)
                    .build();
            mediaItems.add(new MediaBrowserCompat.MediaItem(description, FLAG_PLAYABLE));
        }
        final Context app = getApplicationContext();
        result.detach();
        boolean queued = execDb(() -> {
            boolean allowed;
            try {
                allowed = ParentalControl.isAllowed(app, new BooksDBModel(app).getSomewhere(url));
            } catch (RuntimeException e) {
                Log.w(TAG, "onLoadChildren: cannot read the book", e);
                allowed = false;
            }
            final List<MediaBrowserCompat.MediaItem> children = allowed ? mediaItems : new ArrayList<>();
            handler.post(() -> result.sendResult(children));
        });
        if (!queued) {
            result.sendResult(new ArrayList<>());
        }
    }

    /** A list of the library ({@link BrowseTree#NODE_HISTORY} and the like), read off the main thread. */
    private void loadBooks(@NonNull final String node, @NonNull final Result<List<MediaItem>> result) {
        final Context app = getApplicationContext();
        result.detach();
        boolean queued = execDb(() -> {
            List<MediaItem> items = new ArrayList<>();
            try {
                items = bookItems(app, node);
            } catch (RuntimeException e) {
                Log.w(TAG, "onLoadChildren: cannot read " + node, e);
            }
            final List<MediaItem> children = items;
            handler.post(() -> result.sendResult(children));
        });
        if (!queued) {
            result.sendResult(new ArrayList<>());
        }
    }

    /**
     * The first {@link BrowseTree#MAX_ITEMS} books of a list, newest first, that start from a car: allowed by
     * parental control and with their chapters stored, which {@link #restoreBook} plays without the book's page. Any
     * other book (a collection, a book only looked at) would need its site, which only the book's screen loads.
     */
    @NonNull
    private static List<MediaItem> bookItems(@NonNull Context app, @NonNull String node) {
        BooksDBModel books = new BooksDBModel(app);
        List<BookPOJO> source = BrowseTree.NODE_HISTORY.equals(node) ? books.getAllHistory()
                : BrowseTree.NODE_FAVORITE.equals(node) ? books.getAllFavorite() : books.getAllSaved();
        AudioListDBModel stored = new AudioListDBModel(app);
        ParentalControl.Store parental = ParentalControl.store(app);
        List<MediaItem> items = new ArrayList<>();
        for (BookPOJO book : source) {
            if (items.size() >= BrowseTree.MAX_ITEMS) {
                break;
            }
            String url = book.getUrl();
            if (!BrowseTree.isBook(url) || !stored.isset(url)) {
                continue;
            }
            BookPOJO known = books.getSomewhere(url); //the row restoreBook judges the book by
            if (!ParentalControl.isAllowed(parental, known != null ? known : book)) {
                continue;
            }
            MediaDescriptionCompat description = new MediaDescriptionCompat.Builder()
                    .setMediaId(url)
                    .setTitle(book.getName())
                    .setSubtitle(BrowseTree.subtitle(book.getAutor(), book.getArtist()))
                    .build();
            items.add(new MediaItem(description, FLAG_PLAYABLE));
        }
        return items;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        //startForegroundService() requires this within seconds, whatever the start reason
        if (!enterForeground()) {
            stop();
            return START_NOT_STICKY;
        }
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_START.equals(action)) {
            Request request = pendingRequest.getAndSet(null);
            if (request != null) {
                apply(request);
            }
        } else if (Intent.ACTION_MEDIA_BUTTON.equals(action)) {
            KeyEvent event = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent.class);
            if (event != null) {
                handleMediaKey(event);
            }
        } else if (ACTION_EXIT.equals(action) && !EXIT_TOKEN.equals(intent.getStringExtra(EXTRA_EXIT_TOKEN))) {
            Log.w(TAG, "exit without the notification's token ignored");
        } else if (ACTION_PLAY.equals(action) && intent.getStringExtra(EXTRA_BOOK_URL) != null) {
            playFromMediaId(intent.getStringExtra(EXTRA_BOOK_URL)); //that book, whatever was loaded last
        } else if (action != null) {
            handleIncomingAction(action);
        }
        if (!hasBook() && !restoring) {
            //nothing to play and nothing on its way: never stay foreground on a placeholder
            stop();
        }
        return START_NOT_STICKY;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Commands: the only code that changes the intent or playWhenReady

    /** Plays the loaded book; after an error re-prepares the chapter, after the end replays the book. */
    public void play() {
        resumeOnSkip = false;
        wantPlaying = true;
        untouched = false;
        if (player == null) {
            return;
        }
        if (!hasBook()) {
            //the book is read from the database; its arrival plays it unless a pause came first
            if (!restoring) {
                restoreBook(null);
            }
            publishState();
            return;
        }
        Checkpoint moved = resolving || restoring ? null : movedByOther(snapshot());
        if (moved != null && !moved.equals(adopted)) {
            //moved on elsewhere (listened to further on another device): the book is read again at that place, and
            //plays; tried once, so a book that cannot be read again plays on where it stands
            adopted = moved;
            restoreBook(bookUrl);
            publishState();
            return;
        }
        int state = player.getPlaybackState();
        if (!resolving && (state == Player.STATE_ENDED || finishedEarly)) {
            //the finished book starts over; the last downloaded chapter, ended before the whole list came
            //(takeList), goes on to the next one
            pausedAt = -1;
            loadChapter(chapterIndex >= chapters.size() - 1 ? 0 : chapterIndex + 1, 0, true);
            return;
        }
        if (!resolving && pausedAt >= 0 && state != Player.STATE_IDLE) {
            long position = player.getCurrentPosition();
            long rewound = rewoundAfterPause(position, pausedAt);
            if (rewound != position) {
                player.seekTo(rewound);
            }
        }
        pausedAt = -1;
        if (!resolving && state == Player.STATE_IDLE) {
            //after an error, or a retry still waiting: the user asked to try now
            retryNow(true);
            publishState();
            return;
        }
        //also while another app's transient focus silences the player: asking again takes the focus back
        player.setPlayWhenReady(true);
        publishState();
    }

    /**
     * Re-prepares the failed chapter now, at the position the player keeps. Only the user's Play restores the
     * error budget; an automatic retry goes on spending it.
     */
    private void retryNow(boolean byUser) {
        cancelRetry();
        failedKind = null;
        if (byUser) {
            errorPolicy.reset();
        }
        if (player.getMediaItemCount() == 0) {
            //the chapter never loaded (invalid clip, unresolved source): load it again, never another one
            loadChapter(chapterIndex, startPositionMs, false);
            return;
        }
        player.prepare();
        player.setPlayWhenReady(true);
    }

    /** Pauses in every state; pending retries and source resolution can no longer start audio. */
    public void pause() {
        //also before the book or the player exists: a pending restore or resolution reads this when it lands
        resumeOnSkip = false;
        resetFlip(); //a pause ends the face-down countdown and resume, even with the player already paused
        wantPlaying = false;
        cancelRetry();
        closeWakeWindow(); // the timer opens it after its own pause: a later pause is the user's, no shake plays on
        if (pausedAt < 0) {
            pausedAt = SystemClock.elapsedRealtime();
        }
        if (player != null) {
            player.setPlayWhenReady(false);
        }
        checkpointNow(false);
        publishState();
    }

    /**
     * The only toggling command: decided by the intent, not by what the engine is doing. A player silenced by
     * another app's transient audio focus shows Play, so the press plays (takes the focus back).
     */
    public void toggle() {
        if (wantPlaying && !isFocusSuppressed()) {
            pause();
        } else {
            play();
        }
    }

    /**
     * Seeks within the chapter, clamped to it; never changes the intent. While the chapter is not loaded (its
     * source is being resolved, or it failed to load) the seek moves where it will start.
     */
    public void seekTo(long positionMs) {
            if(com.fanok.audiobooks.diagnostics.Diag.active()) com.fanok.audiobooks.diagnostics.Diag.log("player.seek","position_ms="+positionMs);
        if (player == null || !hasBook()) {
            return;
        }
        untouched = false;
        rewindFromEndMs = 0; //an explicit place wins over a rewind waiting for the chapter's length
        long target = Math.max(0, positionMs);
        if (resolving || player.getMediaItemCount() == 0) {
            startPositionMs = target;
        } else {
            Timeline timeline = player.getCurrentTimeline();
            if (!timeline.isEmpty()) {
                Timeline.Window window = timeline.getWindow(player.getCurrentMediaItemIndex(), new Timeline.Window());
                //a chapter still preparing shows a placeholder, never seekable: the player keeps such a seek
                if (!window.isPlaceholder && !window.isSeekable) {
                    return;
                }
            }
            long duration = player.getDuration();
            if (duration != C.TIME_UNSET) {
                target = Math.min(target, duration);
            }
            player.seekTo(target);
        }
        //an explicit position is not rewound after the pause
        pausedAt = -1;
        sendProgress();
        publishState();
    }

    /**
     * The "resume after seeking" preference (spec §8): the one command in which a seek also plays. Only the app's
     * own seek bar and skip buttons use it, and only while the preference is on; binder and session seeks go to
     * {@link #seekTo(long)}, which never changes the intent.
     */
    public void seekAndPlay(long positionMs) {
        seekTo(positionMs);
        if (!wantPlaying && hasBook()) {
            play();
        }
    }

    private void seekBy(long deltaMs) {
        if (player != null && hasBook() && !rewindIntoPrevious(currentPositionMs() + deltaMs)) {
            seekTo(currentPositionMs() + deltaMs);
        }
    }

    /**
     * A rewind past the chapter's start goes on back from the end of the previous chapter, as {@link #previous()}
     * moves there: loaded at that place when its length is known, else at its start and moved there once its length
     * is ({@link #rewindFromEndMs}). In the first chapter it stops at the start.
     */
    private boolean rewindIntoPrevious(long positionMs) {
        if (positionMs >= 0) {
            return false;
        }
        if (rewindFromEndMs > 0) {
            rewindFromEndMs -= positionMs; //again while that chapter loads: further back from its end
            return true;
        }
        if (chapterIndex <= 0) {
            return false;
        }
        long length = lengthMs(chapters.get(chapterIndex - 1));
        long target = length > 0 ? Math.max(0, length + positionMs) : 0;
        untouched = false;
        pausedAt = -1; //an explicit position, as seekTo's, is not rewound after the pause
        offerSeekUndo(chapterIndex - 1, target);
        loadChapter(chapterIndex - 1, target, true);
        rewindFromEndMs = length > 0 ? 0 : -positionMs;
        return true;
    }

    /** The chapter's length as the list has it (a part of a file by its bounds); 0 when unknown. */
    private static long lengthMs(@NonNull AudioPOJO chapter) {
        return chapter.getTimeStart() >= 0 && chapter.getTimeFinish() > chapter.getTimeStart()
                ? (chapter.getTimeFinish() - chapter.getTimeStart()) * 1000L
                : SessionExtras.chapterDurationMs(chapter.getTime());
    }

    /** Changes the speed only; a paused player stays paused. */
    public void setSpeed(float speed) {
        if (player == null) {
            return;
        }
        player.setPlaybackParameters(new PlaybackParameters(PlaybackSettings.clampSpeed(speed)));
        publishState();
    }

    /** The next chapter with the current intent; skips a chapter that failed. */
    public void next() {
        if (player != null && hasBook() && chapterIndex < chapters.size() - 1) {
            untouched = false;
            resumeAfterGiveUp();
            offerSeekUndo(chapterIndex + 1, 0);
            loadChapter(chapterIndex + 1, 0, true);
        }
    }

    /** Skipping the chapter that made the player give up goes on playing, as it would have without the error. */
    private void resumeAfterGiveUp() {
        if (resumeOnSkip) {
            resumeOnSkip = false;
            wantPlaying = true;
            pausedAt = -1;
        }
    }

    /** The previous chapter with the current intent; on the first chapter restarts it. */
    public void previous() {
        if (player == null || !hasBook()) {
            return;
        }
        untouched = false;
        offerSeekUndo(Math.max(0, chapterIndex - 1), 0);
        if (chapterIndex > 0) {
            resumeAfterGiveUp();
            loadChapter(chapterIndex - 1, 0, true);
        } else {
            seekTo(0);
        }
    }

    /** A chapter chosen from the list, with an explicit intent. */
    public void select(int index, boolean play) {
        if (player == null || !hasBook() || index < 0 || index >= chapters.size()) {
            return;
        }
        resumeOnSkip = false;
        wantPlaying = play;
        untouched = false;
        pausedAt = play ? -1 : 0;
        offerSeekUndo(index, 0);
        loadChapter(index, 0, true);
    }

    /** Ends playback: checkpoint, release the media, remove the notification, stop the service. */
    public void stop() {
        wantPlaying = false;
        resumeOnSkip = false;
        cancelRetry();
        gen++;
        //on disk before the book's identity goes: onDestroy has nothing left to snapshot
        checkpointNow(true);
        if (player != null) {
            player.setPlayWhenReady(false);
            player.stop();
            player.clearMediaItems();
        }
        stopProgress();
        if (sleepTimer != null || wakeWindowOpen) {
            releaseSleepTimer();
            SleepTimerPresenter.setTimerStarted(false);
            sendInternal(new Intent(bradcast_FinishTimer));
        }
        closeFlipWindow();
        listenForFlip(false);
        resolving = false;
        setRestoring(null);
        failedKind = null;
        book = null;
        bookUrl = null;
        chapters = null;
        ordinals = null;
        sample = false;
        contentIntent = null;
        currentBookUrl = null;
        currentBook = null;
        cancelArtwork();
        image = null;
        imageUrl = "";
        leaveForeground();
        if (mediaSession != null) {
            mediaSession.setActive(false);
            publishMetadata();
            publishQueue();
        }
        publishState();
        removeNotification();
        notifyChildrenChanged(MY_MEDIA_ROOT_ID);
        notifyChildrenChanged(BrowseTree.NODE_CURRENT);
        stopSelf();
    }

    // ---------------------------------------------------------------------------------------------------------
    // Test accessors (main thread)

    @VisibleForTesting
    @Nullable
    public ExoPlayer getPlayer() {
        return player;
    }

    public int getChapterIndex() {
        return chapterIndex;
    }

    public boolean isWantPlaying() {
        return wantPlaying;
    }

    @VisibleForTesting
    @Nullable
    public PlaybackStateCompat getSessionPlaybackState() {
        return mediaSession != null ? mediaSession.getController().getPlaybackState() : null;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Loading

    private boolean hasBook() {
        return bookUrl != null && chapters != null && !chapters.isEmpty();
    }

    private void apply(@NonNull Request request) {
        if (request.chapters.isEmpty() || player == null) {
            return;
        }
        //the outgoing book keeps where it was left
        checkpointNow(false);
        //a chapter chosen on the book's screen is a jump; another book, or another list of its chapters (the
        //downloaded ones only), ends the offer: its place is an index in the list that goes
        if (hasBook() && sample == request.sample && Objects.equals(bookUrl, request.bookUrl)
                && sameChapters(chapters, request.chapters)) {
            keepLengths(chapters, request.chapters);
            offerSeekUndo(Math.max(0, Math.min(request.index, chapters.size() - 1)), request.positionMs);
        } else if (seekUndo.take() != null) {
            sendInternal(new Intent(Broadcast_SEEK_UNDO_OFFER));
        }
        if (!Objects.equals(bookUrl, request.bookUrl)) {
            //a wake window belongs to the book the timer paused: a shake must not start another one
            closeWakeWindow();
            wakeWindowBook = null;
            resetFlip(); //nor does a face-down pause carry over to another book
        }
        book = request.book;
        bookUrl = request.bookUrl;
        chapters = request.chapters;
        ordinals = request.ordinals;
        sample = request.sample;
        currentBookUrl = bookUrl;
        currentBook = book;
        contentIntent = buildContentIntent();
        String photo = book != null && book.getPhoto() != null ? book.getPhoto() : "";
        if (!photo.equals(imageUrl)) {
            cancelArtwork();
            imageUrl = photo;
            image = null;
        }
        resumeOnSkip = false;
        wantPlaying = request.play;
        untouched = !request.play && !request.exact;
        long position = request.positionMs;
        if (request.exact) {
            pausedAt = -1; //as after a seek: not rewound, now or at a later Play
        } else if (request.play) {
            position = rewoundAfterPause(position, 0);
            pausedAt = -1;
        } else {
            pausedAt = 0;
        }
        int index = Math.max(0, Math.min(request.index, chapters.size() - 1));
        if (mediaSession != null) {
            mediaSession.setActive(true);
            publishQueue();
        }
        if (!isForeground) {
            //a browser client bound the service and asked to play: become a started foreground service
            try {
                ContextCompat.startForegroundService(this, new Intent(this, MediaPlayerService.class));
            } catch (RuntimeException e) {
                Log.w(TAG, "cannot start in the foreground", e);
            }
        }
        loadChapter(index, position, true);
        notifyChildrenChanged(MY_MEDIA_ROOT_ID);
        notifyChildrenChanged(BrowseTree.NODE_CURRENT);
        takeList(offeredList.getAndSet(null)); //the whole list offered while this request was on its way
    }

    /**
     * {@link #offerList}: the book's whole list in place of the downloaded chapters this player holds, when the
     * playing one has its name at its place there. Nothing is reloaded: that chapter goes on from its copy, playing
     * or paused, at its position; the ones after it come from the whole list, held or not.
     */
    private void takeList(@Nullable Request offered) {
        if (offered == null || !hasBook() || sample || ordinals == null || !Objects.equals(bookUrl, offered.bookUrl)) {
            return;
        }
        int at = ordinalOf(chapterIndex);
        if (at >= offered.chapters.size()
                || !Objects.equals(offered.chapters.get(at).getName(), chapters.get(chapterIndex).getName())) {
            return;
        }
        if (seekUndo.take() != null) {
            sendInternal(new Intent(Broadcast_SEEK_UNDO_OFFER)); //its place is an index in the list that goes
        }
        chapters = offered.chapters;
        ordinals = null;
        chapterIndex = at;
        publishQueue();
        publishMetadata();
        publishState();
        sendChapterToUi();
        notifyChildrenChanged(BrowseTree.NODE_CURRENT);
    }

    /** Whether two lists name the same chapters in the same order: an index in one is that chapter in the other. */
    /** The same chapter in a fresh list: its name, or its file (the address without a signature's query). */
    private static boolean sameChapter(@NonNull AudioPOJO was, @NonNull AudioPOJO now) {
        return Objects.equals(was.getName(), now.getName())
                || String.valueOf(was.getUrl()).split("[?#]", 2)[0].equals(String.valueOf(now.getUrl()).split("[?#]", 2)[0]);
    }

    private static boolean sameChapters(@NonNull List<AudioPOJO> a, @NonNull List<AudioPOJO> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!Objects.equals(a.get(i).getName(), b.get(i).getName())) {
                return false;
            }
        }
        return true;
    }

    /**
     * A new list of the same chapters (the page read again) keeps the lengths known of the old one, learned as they
     * played: a rewind past a chapter's start goes back into the previous one by its length.
     */
    private static void keepLengths(@NonNull List<AudioPOJO> known, @NonNull List<AudioPOJO> fresh) {
        for (int i = 0; i < fresh.size(); i++) {
            if (fresh.get(i).getTime() <= 0) {
                fresh.get(i).setTime(known.get(i).getTime());
            }
        }
    }

    /**
     * Replaces the chapter. The source is resolved (downloads, cache) on the executor and built on this thread;
     * the player and the foreground state stay as they are.
     */
    private void loadChapter(int index, long positionMs, boolean freshChapter) {
        final int generation = ++gen;
        rewindFromEndMs = 0;
        cancelRetry();
        //the newest command wins over a book still being read from the database
        setRestoring(null);
        if (freshChapter) {
            errorPolicy.reset();
            recoveredAtMs = C.TIME_UNSET;
        }
        finishedEarly = false;
        failedKind = null;
        if (index != chapterIndex && chapters.size() > BrowseTree.MAX_ITEMS) {
            notifyChildrenChanged(BrowseTree.NODE_CURRENT); //a car lists a window of chapters around this one
        }
        chapterIndex = index;
        startPositionMs = Math.max(0, positionMs);
        final AudioPOJO audio = chapters.get(index);
        resolving = true;
        //the previous chapter must not go on while this one resolves, nor come back if this one fails to load:
        //Play would prepare it under this chapter's identity (stopped first, so the empty player stays IDLE)
        player.stop();
        player.clearMediaItems();
        //a chapter after one heard of this book (the next one, a jump) is its place now, even loaded paused; one only
        //loaded (a book opened, restored) is recorded as it first plays
        boolean heard = bookUrl != null && bookUrl.equals(heardBook);
        heardBook = null;
        checkpointNow(false);
        Checkpoint here = snapshot();
        if (freshChapter) {
            boolean record = here == null || !keepsStoredPlace(here);
            chapterUnrecorded = record && !heard;
            if (record && heard) {
                recordChapter(audio, true);
            }
        }
        publishMetadata();
        publishState();
        sendChapterToUi();

        if (!PlaybackErrorPolicy.isValidClip(audio.getTimeStart(), audio.getTimeFinish())) {
            resolving = false;
            failedKind = PlaybackErrorPolicy.Kind.CONTENT;
            if (wantPlaying) {
                //nothing can play: the controls must offer Play (and Next), not a pause that does nothing
                giveUp("invalid clip", -1, null);
                return;
            }
            publishState();
            return;
        }
        final String book = bookUrl;
        final ArrayList<AudioPOJO> playlist = new ArrayList<>(chapters);
        final boolean isSample = sample;
        final Context app = getApplicationContext();
        boolean queued = execDb(() -> {
            //download lookup and database reads stay off the main thread
            DownloadUtil.Playback playback = null;
            try {
                playback = DownloadUtil.playbackFor(app, book, playlist, index, isSample);
            } catch (RuntimeException e) {
                Log.e(TAG, "Cannot resolve the chapter source", e);
            }
            final DownloadUtil.Playback resolved = playback;
            handler.post(() -> onSourceResolved(generation, audio, resolved));
        });
        if (!queued) {
            resolving = false;
        }
    }

    private void onSourceResolved(int generation, @NonNull AudioPOJO audio, @Nullable DownloadUtil.Playback playback) {
        if (generation != gen || player == null) {
            return;
        }
        resolving = false;
        if (playback == null) {
            failedKind = PlaybackErrorPolicy.Kind.OTHER;
            if (wantPlaying) {
                giveUp("no source", -1, hostOf(audio.getUrl()));
                return;
            }
            publishState();
            return;
        }
        DataSource.Factory dataSourceFactory = playback.dataSourceFactory;
        if (upstreamForTest != null && DeletionPlanner.isRemote(audio.getUrl())) {
            dataSourceFactory = upstreamForTest;
        }
        androidx.media3.common.MediaItem.Builder item = playback.mediaItem.setMediaId(Integer.toString(chapterIndex));
        if (playback.ownCopy) {
            //the exported copy is the chapter itself: nothing to clip
        } else if (audio.getTimeStart() >= 0 && audio.getTimeFinish() >= 0) {
            item.setClippingConfiguration(new ClippingConfiguration.Builder()
                    .setStartPositionMs(audio.getTimeStart() * 1000L)
                    .setEndPositionMs(audio.getTimeFinish() * 1000L)
                    .build());
        } else if (audio.getTimeStart() > 0) {
            //the open-ended last chapter of a shared stream plays from its start to the end of the stream
            item.setClippingConfiguration(new ClippingConfiguration.Builder()
                    .setStartPositionMs(audio.getTimeStart() * 1000L)
                    .setEndPositionMs(C.TIME_END_OF_SOURCE)
                    .build());
        }
        MediaSource mediaSource = new DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                .setLoadErrorHandlingPolicy(loadErrorPolicy)
                .createMediaSource(item.build());
        player.setMediaSource(mediaSource, startPositionMs);
        player.setPlayWhenReady(wantPlaying);
        player.prepare();
        renderersFactory.onNewSource(player);
        publishState();
    }

    /**
     * A cold start (media button, browser client) loads the last book, or the given known one, from the database
     * with the intent as it is when the book arrives.
     */
    private void restoreBook(@Nullable String requestedUrl) {
        Checkpoint last = storage.loadLastCheckpoint();
        final String url = requestedUrl != null ? requestedUrl : last != null ? last.bookUrl : null;
        if (url == null) {
            //nothing to play: the intent cannot be honoured
            wantPlaying = false;
            publishState();
            return;
        }
        //taken at request time, so the newest request wins and an older one still on its way is dropped
        final int generation = ++gen;
        final Context app = getApplicationContext();
        setRestoring(url);
        boolean queued = execDb(() -> {
            final ArrayList<AudioPOJO> list = new ArrayList<>();
            BookPOJO found = null;
            try {
                for (BooksAudioEntity row : new AudioListDBModel(app).getRows(url)) {
                    String local = DownloadStorageHelper.localCopyOf(app, row);
                    //an exported copy is exactly its chapter: the stream's clipping no longer applies
                    boolean ownCopy = local != null && local.equals(row.localUri);
                    AudioPOJO audio = new AudioPOJO();
                    audio.setName(row.nameAudio);
                    audio.setBookName(row.booksName);
                    audio.setUrl(local != null ? local : row.urlAudio);
                    audio.setTime(row.time);
                    audio.setTimeStart(ownCopy ? -1 : row.timeStart);
                    audio.setTimeFinish(ownCopy ? -1 : row.timeEnd);
                    list.add(audio);
                }
                found = new BooksDBModel(app).getSomewhere(url);
            } catch (RuntimeException e) {
                Log.w(TAG, "restoreBook: cannot read the book", e);
            }
            final BookPOJO restored = found != null || list.isEmpty() ? found : knownBook(url, list.get(0));
            handler.post(() -> {
                if (generation != gen || player == null) {
                    return;
                }
                setRestoring(null);
                if (restored != null && !ParentalControl.isAllowed(app, restored)) {
                    //a blocked book is never started by a command: the book screen asks for the PIN first
                    wantPlaying = false;
                    if (!hasBook()) {
                        stop();
                        return;
                    }
                    if (resolving) {
                        //this request dropped the loaded chapter's resolution: resolve it again, paused
                        loadChapter(chapterIndex, startPositionMs, false);
                        return;
                    }
                    publishState();
                    return;
                }
                if (list.isEmpty()) {
                    if (!hasBook()) {
                        stop();
                    } else if (resolving) {
                        //this request dropped the loaded chapter's resolution: resolve it again
                        loadChapter(chapterIndex, startPositionMs, false);
                    } else if (wantPlaying && player.getPlaybackState() == Player.STATE_IDLE) {
                        //the unknown book is ignored; this request dropped the loaded one's pending retry: retry now
                        play();
                    } else {
                        //the unknown book is ignored; the loaded one follows the intent the request set
                        player.setPlayWhenReady(wantPlaying);
                        publishState();
                    }
                    return;
                }
                Checkpoint checkpoint = storage.loadCheckpoint(url);
                Checkpoint at = checkpoint != null ? checkpoint.clampTo(list.size()) : new Checkpoint(url, 0, 0);
                //the intent as it is now: a pause that came while the book was read wins
                apply(new Request(restored, url, list, null, at.chapterIndex, at.positionMs, wantPlaying));
            });
        });
        if (!queued) {
            setRestoring(null);
        }
        publishState();
    }

    /** A cold start reads the book {@code url} from the database; null: none does. */
    private void setRestoring(@Nullable String url) {
        restoring = url != null;
        restoringBookUrl = url;
    }

    /**
     * A book the database knows only by its chapter rows (no saved, favorite or history entry): enough for the
     * notification to open its screen, offline too, instead of loading the page.
     */
    @NonNull
    private static BookPOJO knownBook(@NonNull String url, @NonNull AudioPOJO firstChapter) {
        BookPOJO book = new BookPOJO();
        book.setUrl(url);
        book.setName(firstChapter.getBookName());
        return book;
    }

    @VisibleForTesting
    void playFromMediaId(@Nullable String mediaId) {
        int index = parseMediaIndex(mediaId);
        if (index >= 0) {
            select(index, true);
        } else if (BrowseTree.isBook(mediaId)) {
            //a book this app knows (a car's list holds only such): restoreBook ignores URLs without chapters in the
            //database
            if (mediaId.equals(bookUrl)) {
                play();
            } else {
                wantPlaying = true;
                restoreBook(mediaId);
            }
        } else {
            Log.w(TAG, "onPlayFromMediaId: ignoring invalid media id");
        }
    }

    /** @return the chapter index for a client-supplied media id, or -1 when it is not one this service issued. */
    private int parseMediaIndex(@Nullable String mediaId) {
        if (mediaId == null || mediaId.isEmpty() || !hasBook()) {
            return -1;
        }
        try {
            int index = Integer.parseInt(mediaId);
            return index >= 0 && index < chapters.size() ? index : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Engine events

    private void onChapterEnded() {
        if (resolving || !hasBook()) {
            publishState();
            return;
        }
        //an armed end-of-chapter sleep timer wins over auto-advance
        boolean sleepNow = sleepTimer != null && sleepTimer.chapterEnded();
        if (chapterIndex < chapters.size() - 1) {
            if (sleepNow) {
                wantPlaying = false;
                pausedAt = SystemClock.elapsedRealtime();
            }
            loadChapter(chapterIndex + 1, 0, true);
        } else {
            //end of the book: paused at the end, Play replays it
            wantPlaying = false;
            pausedAt = SystemClock.elapsedRealtime();
            player.setPlayWhenReady(false);
            checkpointNow(false);
            publishState();
        }
    }

    /**
     * The chapter's audio has played out while the clock is still short of the chapter's declared duration: Media3
     * would play silence up to it, and a seek into that stretch plays nothing either, as its source has finished
     * loading. Only a new source brings the sound back, so the chapter is loaded again from a little before where it
     * went silent, once per spot. An early end again at about that spot is where its audio really ends: the chapter
     * ends, through Media3's own end where it can seek (STATE_ENDED, then {@link #onChapterEnded}). One that cannot
     * seek would start over from its beginning: it ends at once. Checked while it plays.
     */
    private boolean finishIfAudioEndedEarly() {
        if (player == null || resolving || player.getPlaybackState() != Player.STATE_READY) {
            return false;
        }
        long position = player.getCurrentPosition();
        long duration = player.getDuration();
        if (!EndAwareRenderersFactory.endedEarly(renderersFactory.isAudioEnded(), position, duration)) {
            return false;
        }
        boolean seekable = player.isCurrentMediaItemSeekable();
        if (seekable && EndAwareRenderersFactory.shouldRecover(recoveredAtMs, position)) {
            Log.w(TAG, "the audio ended " + (duration - position) + " ms before the chapter's end: loading it again");
            recoveredAtMs = position;
            loadChapter(chapterIndex, Math.max(0, position - EndAwareRenderersFactory.RECOVERY_REWIND_MS), false);
            return true;
        }
        Log.w(TAG, "the audio ended " + (duration - position) + " ms before the chapter's end, seekable=" + seekable
                + ": ending the chapter");
        if (seekable) {
            player.seekTo(duration);
        } else {
            //the player stays READY: Play must still replay a book whose last chapter this was
            finishedEarly = true;
            onChapterEnded();
        }
        return true;
    }

    private void handleError(@NonNull PlaybackException error) {
        Log.w(TAG, "onPlayerError: " + error.getErrorCodeName(), error);
        cancelRetry();
        checkpointNow(false);
        int status = httpStatusOf(error);
        PlaybackErrorPolicy.Decision decision =
                errorPolicy.onError(error.errorCode, status, SystemClock.elapsedRealtime());
        failedKind = decision.kind;
        if (wantPlaying && decision.action == PlaybackErrorPolicy.Action.RETRY) {
            scheduleRetry(decision.delayMs);
        } else if (wantPlaying && decision.action == PlaybackErrorPolicy.Action.REFRESH && ordinals == null
                && !sample) {
            refreshChapters();
        } else if (wantPlaying) {
            //FAIL, or a refused address of offline copies or of a fragment, which no fresh chapter list can replace
            giveUp(error.getErrorCodeName(), status, hostOf(error));
            return;
        }
        publishState();
    }

    private static int httpStatusOf(@NonNull Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof HttpDataSource.InvalidResponseCodeException) {
                return ((HttpDataSource.InvalidResponseCodeException) t).responseCode;
            }
        }
        return -1;
    }

    /** The host the failed request went to, else the chapter's: never a path or a query, which may be signed. */
    @Nullable
    private String hostOf(@NonNull Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof HttpDataSource.HttpDataSourceException) {
                return ((HttpDataSource.HttpDataSourceException) t).dataSpec.uri.getHost();
            }
        }
        return hasBook() ? hostOf(chapters.get(chapterIndex).getUrl()) : null;
    }

    @Nullable
    private static String hostOf(@Nullable String url) {
        return url != null ? Uri.parse(url).getHost() : null;
    }

    /**
     * The policy stopped trying: the intent goes, so the app's button, the notification and the headset button
     * offer Play, and one press of it retries with a full budget. The error stays published until then.
     */
    private void giveUp(@NonNull String what, int httpStatus, @Nullable String host) {
        //the code, the status and the host only: chapter addresses carry signatures, some carry credentials
        Log.w(TAG, "giving up: " + what + " status=" + httpStatus + " host=" + host);
        pause();
        resumeOnSkip = true;
        Toast.makeText(getApplicationContext(), getString(errorMessage()), Toast.LENGTH_LONG).show();
    }

    /**
     * Re-prepares the chapter at the checkpoint position (the player keeps it) after {@code delayMs} unless the
     * intent changed, kept on time by the retry wake lock. During a call it looks again a little later without
     * spending the budget: the focus would be refused, and the refusal taken as a pause.
     */
    private void scheduleRetry(long delayMs) {
        final int generation = gen;
        retryTask = new Runnable() {
            @Override
            public void run() {
                if (retryTask != this) {
                    return;
                }
                if (generation != gen || player == null || !wantPlaying) {
                    retryTask = null;
                    releaseRetryWakeLock();
                    publishState();
                    return;
                }
                if (isInCall() && !errorPolicy.isExpired(SystemClock.elapsedRealtime())) {
                    handler.removeCallbacks(this);
                    holdRetryWakeLock(CALL_RECHECK_MS + RETRY_WAKE_MARGIN_MS);
                    handler.postDelayed(this, CALL_RECHECK_MS);
                    return;
                }
                retryTask = null;
                if (isInCall() || isOtherAudioActive()) {
                    //a call outlasted the retries, or the user listens to something else now: never take the focus
                    giveUp(isInCall() ? "call outlasted the retries" : "another app plays", -1, null);
                    return;
                }
                retryNow(false);
                //the player takes its own locks on its own thread
                holdRetryWakeLock(HANDOVER_WAKE_MS);
                publishState();
            }
        };
        holdRetryWakeLock(delayMs + RETRY_WAKE_MARGIN_MS);
        handler.postDelayed(retryTask, delayMs);
    }

    /**
     * The chapter address was refused: fetch the chapter list once more, quietly, and retry with it. A fetch that
     * fails is retried like network trouble; a list that no longer matches the book gives up.
     */
    private void refreshChapters() {
        final int generation = gen;
        final String url = bookUrl;
        final int index = chapterIndex;
        final int count = chapters.size();
        holdRetryWakeLock(REFRESH_WAKE_MS);
        com.fanok.audiobooks.model.BookPages.forget(com.fanok.audiobooks.Url.canonical(url)); // a fresh page, fresh addresses
        refreshTask = new AudioModel(getApplicationContext()).getAudio(url)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(fresh -> {
                    refreshTask = null;
                    releaseRetryWakeLock();
                    if (generation != gen || !wantPlaying || !hasBook()) {
                        publishState();
                        return;
                    }
                    if (fresh.size() < count || !sameChapter(chapters.get(index), fresh.get(index))) {
                        //the book changed on the site (chapters removed, or another one at this place: neither its
                        //name nor its file, the signature aside): the checkpoint's chapter may be another one now;
                        //chapters added at the end keep it
                        giveUp("refresh: " + fresh.size() + " chapters (was " + count + "), or another one at "
                                + index, -1, hostOf(url));
                        return;
                    }
                    if (sameChapters(chapters, fresh)) {
                        keepLengths(chapters, fresh);
                    }
                    chapters = new ArrayList<>(fresh);
                    publishQueue();
                    //where the chapter is now: a seek during the fetch moved the idle player
                    loadChapter(index, currentPositionMs(), false);
                    holdRetryWakeLock(HANDOVER_WAKE_MS);
                }, e -> {
                    refreshTask = null;
                    releaseRetryWakeLock();
                    Log.w(TAG, "chapter list refresh failed", e);
                    if (generation != gen || !wantPlaying || !hasBook()) {
                        publishState();
                        return;
                    }
                    int status = e instanceof HttpStatusException ? ((HttpStatusException) e).getStatusCode() : -1;
                    if (!PlaybackErrorPolicy.isRetryableRefreshError(e instanceof IOException, status)) {
                        //a challenge, a changed page, a book the site removed: asking again will not help
                        failedKind = PlaybackErrorPolicy.Kind.OTHER;
                        giveUp("refresh: " + e.getClass().getSimpleName(), status, hostOf(url));
                        return;
                    }
                    PlaybackErrorPolicy.Decision decision =
                            errorPolicy.onRefreshFailed(SystemClock.elapsedRealtime());
                    failedKind = decision.kind;
                    if (decision.action == PlaybackErrorPolicy.Action.RETRY) {
                        scheduleRetry(decision.delayMs);
                        publishState();
                    } else {
                        giveUp("refresh: " + e.getClass().getSimpleName(), -1, hostOf(url));
                    }
                });
    }

    private void cancelRetry() {
        if (retryTask != null) {
            handler.removeCallbacks(retryTask);
            retryTask = null;
        }
        if (refreshTask != null) {
            refreshTask.dispose();
            refreshTask = null;
        }
        releaseRetryWakeLock();
    }

    /** (Re)arms the retry wake lock for {@code timeoutMs}; it is not reference counted. */
    private void holdRetryWakeLock(long timeoutMs) {
        try {
            if (retryWakeLock == null) {
                PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (power == null) {
                    return;
                }
                retryWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "audiobooks:retry");
                retryWakeLock.setReferenceCounted(false);
            }
            retryWakeLock.acquire(timeoutMs);
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot hold the retry wake lock", e);
        }
    }

    private void releaseRetryWakeLock() {
        if (retryWakeLock != null && retryWakeLock.isHeld()) {
            try {
                retryWakeLock.release();
            } catch (RuntimeException e) {
                Log.w(TAG, "cannot release the retry wake lock", e);
            }
        }
    }

    /** A call rings or is in progress: audio focus requests are refused until it ends. */
    private boolean isInCall() {
        int mode = audioMode();
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
                || mode == AudioManager.MODE_RINGTONE
                || VERSION.SDK_INT >= VERSION_CODES.R && mode == AudioManager.MODE_CALL_SCREENING;
    }

    /** Some app plays music now; this player is idle while it retries, so it is another one. */
    private boolean isOtherAudioActive() {
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        return audio != null && audio.isMusicActive();
    }

    private int audioMode() {
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        return audio != null ? audio.getMode() : AudioManager.MODE_NORMAL;
    }

    /** A network coming up (registering reports the current one at once) runs a pending retry now. */
    private void registerNetworkCallback() {
        ConnectivityManager connectivity = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivity == null) {
            return;
        }
        ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                //called on a connectivity thread
                handler.post(MediaPlayerService.this::onNetworkAvailable);
            }
        };
        try {
            connectivity.registerDefaultNetworkCallback(callback);
            networkCallback = callback;
        } catch (RuntimeException e) {
            //SecurityException without the permission, TooManyRequestsException past the platform's limit
            Log.w(TAG, "cannot watch the network", e);
        }
    }

    private void unregisterNetworkCallback() {
        if (networkCallback == null) {
            return;
        }
        ConnectivityManager connectivity = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        try {
            if (connectivity != null) {
                connectivity.unregisterNetworkCallback(networkCallback);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "network callback was not registered", e);
        }
        networkCallback = null;
    }

    /**
     * Retries after network trouble now instead of after the backoff. Only a retry that is still pending: once the
     * policy gave up, nothing resumes without the user.
     */
    private void onNetworkAvailable() {
        Runnable pending = retryTask;
        if (player != null && wantPlaying && failedKind == PlaybackErrorPolicy.Kind.TRANSIENT && pending != null) {
            //the retry keeps its own guards: generation, intent, a call in progress
            handler.removeCallbacks(pending);
            pending.run();
        }
    }

    /** Another app's transient audio focus holds the player silent while it would play. */
    private boolean isFocusSuppressed() {
        return player != null && player.getPlaybackSuppressionReason()
                == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS;
    }

    /** What the play/pause controls show: Pause while the book plays or is on its way, else Play. */
    private boolean showsPause() {
        return wantPlaying && !isFocusSuppressed();
    }

    /**
     * Another app took the audio focus "for a moment" half an hour ago and never gave it back (ExoPlayer issue
     * #7182): outside a call the player stops waiting and is paused as of when it went silent.
     */
    private void onLongFocusLoss() {
        if (!wantPlaying || !isFocusSuppressed() || suppressedSince < 0) {
            return;
        }
        if (audioMode() != AudioManager.MODE_NORMAL) {
            //a call: the focus comes back when it ends
            handler.postDelayed(focusLossWatchdog, FOCUS_LOSS_RECHECK_MS);
            return;
        }
        long since = suppressedSince;
        pause();
        pausedAt = since;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Checkpoints

    private int ordinalOf(int index) {
        return ordinals != null && index < ordinals.length ? ordinals[index] : index;
    }

    /**
     * An immutable snapshot of where the book is, or null when nothing is loaded or the loaded list is a fragment
     * ({@link #sample}): its place is not the book's, so no checkpoint, listener or legacy seconds follow it.
     */
    @Nullable
    private Checkpoint snapshot() {
        if (!hasBook() || player == null || sample) {
            return null;
        }
        return new Checkpoint(bookUrl, ordinalOf(chapterIndex), currentPositionMs());
    }

    /**
     * The book's stored place when another writer (a cloud sync of a place reached on another device) moved it while
     * this player stood still at {@code here}, its last stored place; else null. Such a place is neither overwritten
     * with the old one nor ignored: Play resumes from it.
     */
    @Nullable
    private Checkpoint movedByOther(@Nullable Checkpoint here) {
        if (here == null || !here.equals(written)) {
            return null;
        }
        Checkpoint stored = storage.loadCheckpoint(here.bookUrl);
        return stored != null && !stored.equals(here) ? stored : null;
    }

    /** Where the chapter is: the pending start while it loads or after it failed to load. */
    private long currentPositionMs() {
        return resolving || player.getMediaItemCount() == 0 ? startPositionMs : player.getCurrentPosition();
    }

    /**
     * A book only loaded paused, elsewhere than it was left (its chapter has no offline copy): the stored place
     * stays until a command plays or moves it.
     */
    private boolean keepsStoredPlace(@NonNull Checkpoint here) {
        if (!untouched) {
            return false;
        }
        Checkpoint stored = storage.loadCheckpoint(here.bookUrl);
        return stored != null && !stored.equals(here);
    }

    private void checkpointNow(boolean synchronous) {
        Checkpoint checkpoint = snapshot();
        if (checkpoint == null || movedByOther(checkpoint) != null || keepsStoredPlace(checkpoint)) {
            return;
        }
        //only audio actually heard makes the book the last played: not one loaded paused, nor a failed attempt
        storage.storeCheckpoint(checkpoint, player.isPlaying(), synchronous);
        written = checkpoint;
        adopted = null;
        lastCheckpointAt = SystemClock.elapsedRealtime();
        for (CheckpointListener listener : checkpointListeners) { // a snapshot, in the order they registered
            try {
                listener.onCheckpoint(checkpoint, wantPlaying);
            } catch (RuntimeException e) {
                Log.w(TAG, "checkpoint listener failed", e); // a follower's failure is never the player's
            }
        }
        //legacy book-level seconds, written for the book lists only: while it plays and once as it stops, into the
        //chapter they belong to; a book marked listened meanwhile (ListeningProgress.markListened) keeps its mark
        final String url = checkpoint.bookUrl;
        if (!url.equals(heardBook)) {
            return;
        }
        if (!player.isPlaying()) {
            heardBook = null; // written once as it stops: a passive checkpoint later leaves the place be
        }
        final int seconds = (int) (checkpoint.positionMs / 1000);
        AudioPOJO audio = chapterIndex >= 0 && chapterIndex < chapters.size() ? chapters.get(chapterIndex) : null;
        final String name = audio != null && audio.getName() != null ? audio.getName() : "";
        queueLegacyWrite("time:" + url, () -> mAudioDBModel.setTime(url, name, seconds));
    }

    /**
     * Legacy place of the book: the chapter's title and the seconds into it, in one write; {@code counted}: a chapter
     * played, once each, for the rating prompt's counter.
     */
    private void recordChapter(@NonNull AudioPOJO audio, boolean counted) {
        if (sample) {
            return; // a fragment is none of the book's chapters
        }
        final String url = bookUrl;
        final String name = audio.getName() != null ? audio.getName() : "";
        final int seconds = (int) (currentPositionMs() / 1000);
        queueLegacyWrite("chapter:" + url, () -> mAudioDBModel.add(url, name, seconds));
        if (counted && storage.loadShowRating()) {
            int count = storage.loadCountAudioListneredForRating() + 1;
            if (count >= countAudioWereShowingRatingPopUp) {
                storage.storeCountAudioListneredForRating(0);
                sendInternal(new Intent(Broadcast_SHOW_RATING));
            } else {
                storage.storeCountAudioListneredForRating(count);
            }
        }
    }

    /**
     * The length the player found for a chapter the site gave none, written to its row once per load: the books'
     * percent and the history's status (ListeningProgress) count the chapters' lengths, and without any stay at 0.
     */
    private void recordChapterLength() {
        if (resolving || !hasBook() || player == null || sample || lengthKnownGen == gen) {
            return;
        }
        final AudioPOJO chapter = chapters.get(chapterIndex);
        long durationMs = player.getDuration();
        if (chapter.getTime() > 0) {
            lengthKnownGen = gen;
            return;
        }
        if (durationMs == C.TIME_UNSET || durationMs < 1000) {
            return;
        }
        lengthKnownGen = gen;
        final String url = bookUrl;
        final int ordinal = ordinalOf(chapterIndex);
        final String name = chapter.getName();
        final int seconds = (int) (durationMs / 1000);
        chapter.setTime(seconds); //known from now on here too: a rewind from the next chapter goes back into it
        final Context app = getApplicationContext();
        execDb(() -> {
            try {
                new AudioListDBModel(app).learnTime(url, ordinal, name, seconds);
            } catch (RuntimeException e) {
                Log.e(TAG, "cannot record the chapter's length", e);
            }
        });
    }

    /** The "rewind after a long pause" preference: 10 s after 10 s of pause, 30 s after 30 s. */
    private long rewoundAfterPause(long position, long pausedSince) {
        if (!mPreferences.getBoolean("rewind_back", false) || pausedSince < 0) {
            return position;
        }
        long paused = pausedSince == 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() - pausedSince;
        if (paused < 10_000) {
            return position;
        }
        return Math.max(0, position - (paused < 30_000 ? 10_000 : 30_000));
    }

    // ---------------------------------------------------------------------------------------------------------
    // Published state: session, notification, UI broadcasts

    private void publishState() {
        isPlay = hasBook() && wantPlaying;
        if (mediaSession != null) {
            mediaSession.setPlaybackState(shownState = buildPlaybackState());
        }
        int icon = showsPause() ? R.drawable.ic_pause : R.drawable.ic_play;
        if (icon != shownIcon) {
            shownIcon = icon;
            sendPlayIcon();
        }
        updateStallNotice();
        handler.removeCallbacks(notifyTask);
        handler.post(notifyTask);
        tellListener();
    }

    /** Waiting for data while it should play: a moment at a chapter start or a seek, or a network stall. */
    private boolean isStalled() {
        return hasBook() && player != null && wantPlaying && !isShowingError() && !isFocusSuppressed()
                && (isWaiting() || player.getPlaybackState() == Player.STATE_BUFFERING);
    }

    /**
     * A wait longer than {@link #STALL_NOTICE_MS} is shown in the chapter title and the notification, so a network
     * stall does not look like playback without sound; it goes away when the audio plays again.
     */
    private void updateStallNotice() {
        if (isStalled()) {
            if (!stallShown && !stallPending) {
                stallPending = true;
                handler.postDelayed(stallNotice, STALL_NOTICE_MS);
            }
            return;
        }
        handler.removeCallbacks(stallNotice);
        stallPending = false;
        if (stallShown) {
            stallShown = false;
            sendChapterToUi();
            publishMetadata();
        }
    }

    private void onStallNotice() {
        stallPending = false;
        if (!stallShown && isStalled()) {
            stallShown = true;
            sendChapterToUi();
            publishMetadata();
            handler.removeCallbacks(notifyTask);
            handler.post(notifyTask);
        }
    }

    private boolean isWaiting() {
        return resolving || restoring || retryTask != null || refreshTask != null;
    }

    private boolean isShowingError() {
        return failedKind != null && !isWaiting() && player != null
                && player.getPlaybackState() == Player.STATE_IDLE;
    }

    @NonNull
    private PlaybackStateCompat buildPlaybackState() {
        PlaybackStateCompat.Builder builder = new PlaybackStateCompat.Builder().setActions(SESSION_ACTIONS)
                .addCustomAction(ACTION_REWIND, SeekStep.SINGLE.label(this, false),
                        SeekStep.notificationIcon(this, false))
                .addCustomAction(ACTION_FORWARD, SeekStep.SINGLE.label(this, true),
                        SeekStep.notificationIcon(this, true))
                //Android 13+ shows two more custom actions: the five buttons are timer, rewind, play, forward, exit
                .addCustomAction(ACTION_TIMER, timerLabel(), timerIcon())
                .addCustomAction(ACTION_EXIT, getString(R.string.exit), R.drawable.ic_notification_close);
        int state;
        long position = 0;
        float speed = 0f;
        if (!hasBook() || player == null) {
            state = restoring ? PlaybackStateCompat.STATE_CONNECTING : PlaybackStateCompat.STATE_NONE;
        } else {
            position = currentPositionMs();
            builder.setActiveQueueItemId(chapterIndex);
            Bundle extras = new Bundle();
            extras.putFloat(SessionExtras.SPEED, player.getPlaybackParameters().speed);
            builder.setExtras(extras);
            if (isShowingError()) {
                state = PlaybackStateCompat.STATE_ERROR;
                builder.setErrorMessage(PlaybackStateCompat.ERROR_CODE_APP_ERROR, getString(errorMessage()));
            } else if (player.isPlaying()) {
                state = PlaybackStateCompat.STATE_PLAYING;
                speed = player.getPlaybackParameters().speed;
            } else if (!wantPlaying) {
                state = PlaybackStateCompat.STATE_PAUSED;
            } else if (isWaiting() || player.getPlaybackState() != Player.STATE_READY) {
                state = PlaybackStateCompat.STATE_BUFFERING;
            } else {
                //ready but silenced for a moment (transient focus loss)
                state = PlaybackStateCompat.STATE_PAUSED;
            }
        }
        builder.setState(state, position, speed, SystemClock.elapsedRealtime());
        return builder.build();
    }

    private int errorMessage() {
        return failedKind == PlaybackErrorPolicy.Kind.CONTENT
                ? R.string.playback_error_skip : R.string.playback_error_retry;
    }

    @NonNull
    private String bookName() {
        if (book != null && book.getName() != null && !book.getName().isEmpty()) {
            return book.getName();
        }
        if (hasBook() && chapters.get(chapterIndex).getBookName() != null) {
            return chapters.get(chapterIndex).getBookName();
        }
        return "";
    }

    private void publishMetadata() {
        if (mediaSession == null) {
            return;
        }
        if (!hasBook()) {
            mediaSession.setMetadata(shownMetadata = null);
            tellListener();
            return;
        }
        AudioPOJO audio = chapters.get(chapterIndex);
        //Android 13+ media controls show the session's title, not the notification text: the stall goes there too
        String title = stallShown
                ? getString(R.string.playback_stalled_title, audio.getName() != null ? audio.getName() : "")
                : audio.getName();
        MediaMetadataCompat.Builder metadata = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, Integer.toString(chapterIndex))
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, bookName())
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, bookName())
                .putLong(MediaMetadataCompat.METADATA_KEY_TRACK_NUMBER, chapterIndex + 1)
                .putLong(MediaMetadataCompat.METADATA_KEY_NUM_TRACKS, chapters.size())
                .putLong(SessionExtras.CHAPTER_INDEX, chapterIndex);
        String bookKey = SessionExtras.bookKey(bookUrl);
        if (bookKey != null) {
            metadata.putString(SessionExtras.BOOK_KEY, bookKey);
        }
        if (book != null) {
            if (book.getAutor() != null) {
                metadata.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, book.getAutor());
                metadata.putString(MediaMetadataCompat.METADATA_KEY_AUTHOR, book.getAutor());
            }
            if (book.getArtist() != null) {
                //the reader
                metadata.putString(MediaMetadataCompat.METADATA_KEY_COMPOSER, book.getArtist());
                metadata.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_DESCRIPTION, book.getArtist());
            }
        }
        if (!imageUrl.isEmpty() && !DefaultCover.replaces(imageUrl)) {
            // not a cover of a site whose images are never requested: another app showing the session might ask
            metadata.putString(MediaMetadataCompat.METADATA_KEY_ART_URI, imageUrl);
        }
        if (image != null) {
            metadata.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, image);
        }
        if (!resolving && player != null && player.getPlaybackState() == Player.STATE_READY
                && player.getDuration() != C.TIME_UNSET) {
            metadata.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, player.getDuration());
        }
        mediaSession.setMetadata(shownMetadata = metadata.build());
        //an offline subset is not the whole book: its lengths would make a wrong share of it
        shownSeconds = ordinals == null ? BookPresenter.secondsOf(chapters) : null;
        tellListener();
    }

    /**
     * The playing list as the session's queue, queue id = chapter index: the chapter list of Android Auto, and a
     * launcher widget's time left in the book from the known lengths. Set when the list changes, not with the state.
     */
    private void publishQueue() {
        if (mediaSession == null) {
            return;
        }
        if (!hasBook()) {
            mediaSession.setQueue(null);
            return;
        }
        List<MediaSessionCompat.QueueItem> queue = new ArrayList<>(chapters.size());
        for (int i = 0; i < chapters.size(); i++) {
            AudioPOJO chapter = chapters.get(i);
            MediaDescriptionCompat.Builder description = new MediaDescriptionCompat.Builder()
                    .setMediaId(Integer.toString(i))
                    .setTitle(chapter.getName());
            long durationMs = SessionExtras.chapterDurationMs(chapter.getTime());
            if (durationMs > 0) {
                Bundle extras = new Bundle();
                extras.putLong(SessionExtras.CHAPTER_DURATION_MS, durationMs);
                description.setExtras(extras);
            }
            queue.add(new MediaSessionCompat.QueueItem(description.build(), i));
        }
        mediaSession.setQueue(queue);
    }

    /** Hands the listener the session's last metadata and state together; its failure never reaches playback. */
    private void tellListener() {
        SessionListener listener = sessionListener;
        if (listener == null || shownState == null) {
            return;
        }
        try {
            listener.onSession(shownMetadata, shownState,
                    player != null ? player.getPlaybackParameters().speed : currentSpeed(), shownSeconds, sleepTimer,
                    sleepMode == SleepTimerPresenter.MODE_COUNTDOWN ? (int) (sleepDurationMs / 60_000L) : 0);
        } catch (RuntimeException e) {
            Log.e(TAG, "session listener failed", e);
        }
    }

    private void sendInternal(Intent intent) {
        intent.setPackage(getPackageName());
        sendBroadcast(intent);
    }

    private void sendPlayIcon() {
        sendInternal(new Intent(Broadcast_SET_IMAGE).putExtra("id", showsPause() ? R.drawable.ic_pause : R.drawable.ic_play));
    }

    private void sendProgress() {
        if (player == null || !hasBook()) {
            return;
        }
        long duration = player.getDuration();
        Intent intent = new Intent(Broadcast_SET_PROGRESS);
        intent.putExtra("timeCurrent", (int) currentPositionMs());
        intent.putExtra("timeEnd", duration == C.TIME_UNSET ? 0 : (int) duration);
        intent.putExtra("buffered", (int) player.getBufferedPosition());
        sendInternal(intent);
    }

    private void sendChapterToUi() {
        if (!hasBook()) {
            return;
        }
        String name = chapters.get(chapterIndex).getName();
        sendInternal(new Intent(Broadcast_SET_SELECTION).putExtra("postion", chapterIndex).putExtra("name", name));
        String title = stallShown ? getString(R.string.playback_stalled_title, name != null ? name : "") : name;
        sendInternal(new Intent(Broadcast_SET_TITLE).putExtra("title", title));
    }

    private void startProgress() {
        handler.removeCallbacks(progressTick);
        lastCheckpointAt = SystemClock.elapsedRealtime();
        handler.post(progressTick);
    }

    private void stopProgress() {
        handler.removeCallbacks(progressTick);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Notification

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager notificationManager = getSystemService(NotificationManager.class);
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            if (notificationManager != null) {
                notificationManager.createNotificationChannel(channel);
            }
        }
    }

    /** @return false when the platform refused: the service must not go on as a background one */
    private boolean enterForeground() {
        try {
            Notification notification = buildNotification();
            if (VERSION.SDK_INT >= VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            isForeground = true;
            return true;
        } catch (IllegalStateException e) {
            Log.e(TAG, "startForeground refused", e);
            return false;
        }
    }

    private void leaveForeground() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        isForeground = false;
    }

    private void removeNotification() {
        NotificationManager notificationManager = (NotificationManager) getSystemService(
                Context.NOTIFICATION_SERVICE);
        if (notificationManager != null) {
            notificationManager.cancel(NOTIFICATION_ID);
        }
    }

    /** Updates the foreground notification from the current state; chapter changes never touch foreground. */
    private void postNotification() {
        if (!isForeground) {
            return;
        }
        NotificationManager notificationManager = (NotificationManager) getSystemService(
                Context.NOTIFICATION_SERVICE);
        if (notificationManager != null) {
            notificationManager.notify(NOTIFICATION_ID, buildNotification());
        }
        loadArtwork();
    }

    @NonNull
    private Notification buildNotification() {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_headset)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT);
        if (!hasBook()) {
            return builder.setContentTitle(getString(R.string.app_name))
                    .setContentText(getString(R.string.loading))
                    .setOngoing(true)
                    .build();
        }
        boolean showPause = showsPause();
        builder.setContentTitle(chapters.get(chapterIndex).getName())
                .setContentText(isShowingError() ? getString(errorMessage())
                        : stallShown ? getString(R.string.playback_stalled) : bookName())
                .setLargeIcon(image)
                .setOngoing(wantPlaying)
                .setContentIntent(contentIntent)
                .setDeleteIntent(PendingIntent.getBroadcast(getApplicationContext(), 0,
                        new Intent(this, OnCancelBroadcastReceiver.class), PendingIntent.FLAG_IMMUTABLE))
                //five buttons, as in the Android 13+ card: timer, rewind, play/pause, forward, exit; the compact view
                //keeps the middle three. Chapters stay on the headset and car keys. A paused notification is
                //dismissed by swiping (the delete intent).
                .addAction(timerIcon(), timerLabel(), playbackAction(ACTION_TIMER, 7))
                .addAction(SeekStep.notificationIcon(this, false), SeekStep.SINGLE.label(this, false),
                        playbackAction(ACTION_REWIND, 4))
                .addAction(showPause ? R.drawable.ic_notification_pause : R.drawable.ic_notification_play,
                        getString(showPause ? R.string.pause : R.string.play),
                        showPause ? playbackAction(ACTION_PAUSE, 1) : playbackAction(ACTION_PLAY, 0))
                .addAction(SeekStep.notificationIcon(this, true), SeekStep.SINGLE.label(this, true),
                        playbackAction(ACTION_FORWARD, 5))
                .addAction(R.drawable.ic_notification_close, getString(R.string.exit), exitAction());
        if (book != null && book.getAutor() != null) {
            builder.setSubText(book.getAutor());
        }
        androidx.media.app.NotificationCompat.MediaStyle style =
                new androidx.media.app.NotificationCompat.MediaStyle().setShowActionsInCompactView(1, 2, 3);
        if (mediaSession != null) {
            style.setMediaSession(mediaSession.getSessionToken());
        }
        return builder.setStyle(style).build();
    }

    /** Opens the book screen from the saved book itself; only an unknown book goes through the page loader. */
    @Nullable
    private PendingIntent buildContentIntent() {
        Intent intent;
        if (book != null && book.getUrl() != null && !book.getUrl().isEmpty()) {
            intent = BookActivity.notificationIntent(this, book);
        } else if (bookUrl != null) {
            intent = new Intent(this, LoadBook.class)
                    .putExtra("url", bookUrl)
                    .putExtra("notificationClick", true);
        } else {
            return null;
        }
        return PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The notification's Exit, with this process's token (a notification left by an earlier process gets the new one). */
    private PendingIntent exitAction() {
        Intent exit = new Intent(this, MediaPlayerService.class).setAction(ACTION_EXIT)
                .putExtra(EXTRA_EXIT_TOKEN, EXIT_TOKEN);
        return PendingIntent.getService(this, 6, exit, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent playbackAction(String action, int requestCode) {
        Intent playbackAction = new Intent(this, MediaPlayerService.class).setAction(action);
        return PendingIntent.getService(this, requestCode, playbackAction, PendingIntent.FLAG_IMMUTABLE);
    }

    /** One strong target per cover; a result for a cover that is no longer shown is dropped. */
    private void loadArtwork() {
        if (image != null || artworkTarget != null) {
            return;
        }
        final String url = imageUrl;
        // the user's own cover, else the one kept with the download (offline too), else the site's
        java.io.File local = bookUrl == null ? null : com.fanok.audiobooks.policy.OwnCover.of(this, bookUrl);
        if (local == null && bookUrl != null && !url.isEmpty() && !DefaultCover.replaces(url)) {
            java.io.File kept = DownloadStorageHelper.keptCover(this, bookUrl);
            local = kept.isFile() ? kept : null;
        }
        if (local == null && (url.isEmpty() || url.equals(artworkFailedUrl))) {
            return;
        }
        if (local == null && DefaultCover.replaces(url)) {
            // its site's covers are never requested (its bot protection would then refuse the app's pages): the cover
            // in its audio, at once when it was read before, else when EmbeddedCover has read it (embeddedCover); asked
            // again on the next update, so a failed read is retried (EmbeddedCover drops repeats and paces retries)
            image = EmbeddedCover.cached(this, bookUrl);
            if (image != null) {
                publishMetadata();
                handler.removeCallbacks(notifyTask);
                handler.post(notifyTask);
            } else if (chapters != null && !chapters.isEmpty()) {
                EmbeddedCover.fetch(this, bookUrl, chapters.get(0).getUrl());
            }
            return;
        }
        artworkTarget = new Target() {
            @Override
            public void onBitmapLoaded(Bitmap bitmap, Picasso.LoadedFrom from) {
                if (artworkTarget != this) {
                    return;
                }
                artworkTarget = null;
                if (url.equals(imageUrl)) {
                    image = bitmap;
                    publishMetadata();
                    handler.removeCallbacks(notifyTask);
                    handler.post(notifyTask);
                }
            }

            @Override
            public void onBitmapFailed(Exception e, Drawable errorDrawable) {
                if (artworkTarget == this) {
                    artworkTarget = null;
                    artworkFailedUrl = url;
                }
            }

            @Override
            public void onPrepareLoad(Drawable placeHolderDrawable) {
            }
        };
        try {
            (local != null ? Picasso.get().load(local) : Picasso.get().load(url)).into(artworkTarget);
        } catch (RuntimeException e) {
            Log.w(TAG, "artwork", e);
            artworkTarget = null;
            artworkFailedUrl = url;
        }
    }

    /** The cover read from the audio of the book in the player, when its site's own is never requested. */
    private final EmbeddedCover.Listener embeddedCover = (key, cover) -> {
        if (image == null && EmbeddedCover.isOf(key, bookUrl) && DefaultCover.replaces(imageUrl)) {
            image = cover;
            publishMetadata();
            handler.removeCallbacks(notifyTask);
            handler.post(notifyTask);
        }
    };

    private void cancelArtwork() {
        if (artworkTarget != null) {
            Picasso.get().cancelRequest(artworkTarget);
            artworkTarget = null;
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Adapters: session, media buttons, notification actions, in-app broadcasts

    private void initMediaSession() {
        mediaSession = new MediaSessionCompat(getApplicationContext(), "AudioPlayer");
        Intent mediaButtonIntent = new Intent(Intent.ACTION_MEDIA_BUTTON, null, getApplicationContext(),
                MediaButtonReceiver.class);
        mediaSession.setMediaButtonReceiver(PendingIntent.getBroadcast(getApplicationContext(), 0,
                mediaButtonIntent, PendingIntent.FLAG_IMMUTABLE));
        mediaSession.setCallback(new MediaSessionCompat.Callback() {
            @Override
            public boolean onMediaButtonEvent(Intent mediaButtonEvent) {
                KeyEvent event = IntentCompat.getParcelableExtra(mediaButtonEvent, Intent.EXTRA_KEY_EVENT,
                        KeyEvent.class);
                if (event != null && handleMediaKey(event)) {
                    return true;
                }
                return super.onMediaButtonEvent(mediaButtonEvent);
            }

            @Override
            public void onPlay() {
                play();
            }

            @Override
            public void onPause() {
                pause();
            }

            @Override
            public void onSkipToNext() {
                next();
            }

            @Override
            public void onSkipToPrevious() {
                previous();
            }

            @Override
            public void onStop() {
                stop();
            }

            @Override
            public void onSeekTo(long position) {
                seekTo(position);
            }

            @Override
            public void onRewind() {
                seekBy(-SeekStep.SINGLE.millis(MediaPlayerService.this));
            }

            @Override
            public void onFastForward() {
                seekBy(SeekStep.SINGLE.millis(MediaPlayerService.this));
            }

            /** A controller's speed (a launcher widget) is kept as the book screen keeps its own: for later chapters. */
            @Override
            public void onSetPlaybackSpeed(float speed) {
            if(com.fanok.audiobooks.diagnostics.Diag.active()) com.fanok.audiobooks.diagnostics.Diag.log("player.speed","speed="+speed);
                float value = PlaybackSettings.clampSpeed(speed);
                BookPresenter.setSpeedWithoutBroadcast(value);
                new StorageUtil(MediaPlayerService.this).storeSpeed(value);
                setSpeed(value);
            }

            /** A chapter from the queue (Android Auto, a launcher widget) plays from its start. */
            @Override
            public void onSkipToQueueItem(long id) {
                if (id == (int) id) {
                    select((int) id, true);
                }
            }

            /** The playback state's custom actions carry the notification action names. */
            @Override
            public void onCustomAction(final String action, final Bundle extras) {
                if (action != null) {
                    handleIncomingAction(action);
                }
            }

            @Override
            public void onPlayFromMediaId(final String mediaId, final Bundle extras) {
                playFromMediaId(mediaId);
            }

            /** An empty query ("play an audiobook") resumes the last book; anything else opens the search. */
            @Override
            public void onPlayFromSearch(final String query, final Bundle extras) {
                if (query == null || query.trim().isEmpty()) {
                    play();
                    return;
                }
                Intent search = new Intent(MediaPlayerService.this, SearchableActivity.class)
                        .setAction(Intent.ACTION_SEARCH)
                        .putExtra(SearchManager.QUERY, query)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(search);
            }
        });
        setSessionToken(mediaSession.getSessionToken());
    }

    /** PLAY → play, PAUSE → pause, PLAY_PAUSE and the headset button → toggle. */
    private boolean handleMediaKey(@NonNull KeyEvent event) {
        int code = event.getKeyCode();
        boolean known = code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_PAUSE
                || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_HEADSETHOOK
                || code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_MEDIA_PREVIOUS
                || code == KeyEvent.KEYCODE_MEDIA_STOP || code == KeyEvent.KEYCODE_MEDIA_REWIND
                || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
        if (!known) {
            return false;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() > 0) {
            return true;
        }
        switch (code) {
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                play();
                break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                pause();
                break;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                next();
                break;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                previous();
                break;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                stop();
                break;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                seekBy(-SeekStep.SINGLE.millis(MediaPlayerService.this));
                break;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                seekBy(SeekStep.SINGLE.millis(MediaPlayerService.this));
                break;
            default:
                toggle();
        }
        return true;
    }

    /** Notification actions. */
    private void handleIncomingAction(@NonNull String action) {
        switch (action) {
            case ACTION_PLAY:
                play();
                break;
            case ACTION_PAUSE:
                pause();
                break;
            case ACTION_NEXT:
                next();
                break;
            case ACTION_PREVIOUS:
                previous();
                break;
            case ACTION_STOP:
                stop();
                break;
            case ACTION_EXIT:
                stop();
                App.finishActivities();
                break;
            case ACTION_TIMER:
                toggleSleepTimer();
                break;
            case ACTION_REWIND:
                seekBy(-SeekStep.SINGLE.millis(MediaPlayerService.this));
                break;
            case ACTION_FORWARD:
                seekBy(SeekStep.SINGLE.millis(MediaPlayerService.this));
                break;
            default:
        }
    }

    /** App-internal actions are never exported: other apps must not be able to drive the player. */
    private void registerCommandReceiver() {
        IntentFilter filter = new IntentFilter();
        for (String action : new String[]{Broadcast_PLAY, Broadcast_RESUME, Broadcast_PAUSE, Broadcast_PLAY_NEXT,
                Broadcast_PLAY_PREVIOUS,
                Broadcast_SEEK_TO, Broadcast_SEEK_UNDO, Broadcast_SEEK_NEXT_30, Broadcast_SEEK_PREVIOUS_10,
                BookPresenter.Broadcast_ADD_BOOKMARK, Broadcast_SET_SPEED,
                Broadcast_SHOW_TITLE, Broadcast_SleepTimer, Broadcast_UPDATE_TIMER_START, Broadcast_Equalizer,
                Broadcast_EqualizerEnabled, Broadcast_ReverbChanged, Broadcast_TAKE_LIST}) {
            filter.addAction(action);
        }
        ContextCompat.registerReceiver(this, commandReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        receiverRegistered = true;
    }

    private void onCommandBroadcast(@NonNull Intent intent) {
        String action = intent.getAction();
        if (action == null) {
            return;
        }
        switch (action) {
            case Broadcast_PLAY:
                //the app's play/pause button and the PLAY_PAUSE key
                toggle();
                break;
            case Broadcast_RESUME:
                play();
                break;
            case Broadcast_PAUSE:
                pause();
                break;
            case Broadcast_PLAY_NEXT:
                next();
                break;
            case Broadcast_PLAY_PREVIOUS:
                previous();
                break;
            case Broadcast_SEEK_TO:
                seekFromApp(intent.getIntExtra("postion", 0));
                break;
            case Broadcast_SEEK_UNDO:
                undoSeek();
                break;
            case BookPresenter.Broadcast_ADD_BOOKMARK:
                addBookmark(intent.getStringExtra("url"));
                break;
            case Broadcast_SEEK_NEXT_30:
                if (player != null && hasBook()) {
                    seekFromApp(currentPositionMs() + intent.getLongExtra("ms", SeekStep.SINGLE.millis(this)));
                }
                break;
            case Broadcast_SEEK_PREVIOUS_10:
                if (player != null && hasBook()) {
                    seekFromApp(currentPositionMs() - intent.getLongExtra("ms", SeekStep.SINGLE.millis(this)));
                }
                break;
            case Broadcast_SET_SPEED:
                setSpeed(intent.getFloatExtra("speed", BookPresenter.getSpeed()));
                break;
            case Broadcast_SHOW_TITLE:
                sendChapterToUi();
                sendPlayIcon();
                sendProgress();
                break;
            case Broadcast_SleepTimer:
                onSleepTimerCommand(intent);
                break;
            case Broadcast_UPDATE_TIMER_START:
                if (sleepTimer != null) {
                    sendSleepTimerState(sleepTimer.getTimeRemaining());
                }
                break;
            case Broadcast_Equalizer:
                Intent reply = new Intent(Broadcast_SHOW_EQUALIZER);
                if (player != null) {
                    reply.putExtra("id", player.getAudioSessionId());
                }
                sendInternal(reply);
                break;
            case Broadcast_EqualizerEnabled:
                mEqualizerEnabled = intent.getBooleanExtra("enabled", false);
                if (!mEqualizerEnabled) {
                    stopEqualizer();
                } else {
                    storage.loadEqualizerSettings();
                    startEqualizer();
                }
                applyReverb();
                break;
            case Broadcast_ReverbChanged:
                applyReverb();
                break;
            case Broadcast_TAKE_LIST:
                takeList(offeredList.getAndSet(null));
                break;
            default:
        }
    }

    /** The app's seek adapters: {@link #seekAndPlay(long)} while "resume after seeking" is on, else a plain seek. */
    private void seekFromApp(long positionMs) {
        boolean resume = mPreferences.getBoolean("seekToPausePref", true);
        if (rewindIntoPrevious(positionMs)) {
            if (resume && !wantPlaying) {
                play();
            }
            return;
        }
        long duration = player == null ? C.TIME_UNSET : player.getDuration();
        long target = Math.max(0, positionMs);
        offerSeekUndo(chapterIndex, duration == C.TIME_UNSET ? target : Math.min(target, duration)); //as seekTo clamps
        if (resume) {
            seekAndPlay(positionMs);
        } else {
            seekTo(positionMs);
        }
    }

    /** Takes back a jump made by mistake; kept here, where the place before the jump is known exactly. */
    private final SeekUndo seekUndo = new SeekUndo();

    /**
     * The listener is about to move the place to {@code toChapter}, {@code toMs} (the app's seek bar, a chapter
     * chosen, previous or next): when that is a jump, the book's screen offers the way back to where the player
     * stands now. The player's own moves (the end of a chapter, a recovery, an undo) do not come here.
     */
    private void offerSeekUndo(int toChapter, long toMs) {
        if (player == null || !hasBook()) {
            return;
        }
        SeekUndo.Place back = seekUndo.move(SystemClock.elapsedRealtime(), chapterIndex, currentPositionMs(),
                toChapter, toMs);
        if (back != null) {
            sendInternal(new Intent(Broadcast_SEEK_UNDO_OFFER).putExtra("position", back.positionMs)
                    .putExtra("name", chapters.get(back.chapter).getName()));
        } else if (!seekUndo.pending()) {
            sendInternal(new Intent(Broadcast_SEEK_UNDO_OFFER)); //back where the jumps began: nothing to take back
        }
    }

    /** Back to where the last jump started, playing or paused as it is; offers no undo of its own. */
    private void undoSeek() {
        SeekUndo.Place back = seekUndo.take();
        if (back == null || player == null || !hasBook() || back.chapter >= chapters.size()) {
            return;
        }
        untouched = false;
        if (back.chapter == chapterIndex) {
            seekTo(back.positionMs);
        } else {
            loadChapter(back.chapter, back.positionMs, true);
        }
    }

    /**
     * Marks the place now in book {@code url}, when it is the one loaded: kept here, where the place is known exactly.
     * The chapter is stored by its index in the full list (the loaded one may be the downloaded chapters only) and by
     * name; a place marked a moment ago is that mark. The book's screen hears Broadcast_BOOKMARK_ADDED once stored.
     */
    private void addBookmark(@Nullable String url) {
        if (player == null || !hasBook() || sample || !Objects.equals(bookUrl, url)) {
            return; //another book came into the player since the tap (or a fragment, none of its chapters)
        }
        final BookmarkEntity mark = BookmarkRules.create(bookUrl, ordinalOf(chapterIndex),
                chapters.get(chapterIndex).getName(), currentPositionMs(), System.currentTimeMillis());
        final Context app = getApplicationContext();
        execDb(() -> {
            try {
                BookmarkDao dao = AppDatabase.getDatabase(app).bookmarkDao();
                BookmarkEntity same = BookmarkRules.findSame(dao.getByBook(mark.urlBook), mark);
                int id = same != null ? same.id : (int) dao.insert(mark);
                sendInternal(new Intent(BookActivity.Broadcast_BOOKMARK_ADDED).putExtra("id", id)
                        .putExtra("url", mark.urlBook).putExtra("added", same == null));
            } catch (RuntimeException e) {
                Log.e(TAG, "cannot store the bookmark", e);
            }
        });
    }

    // ---------------------------------------------------------------------------------------------------------
    // Sleep timer

    /** The last stretch before a timed stop: beep bursts, a volume fade and, with "shake", the accelerometer. */
    private static final long SLEEP_WARNING_MS = SleepWarning.WARNING_MS;
    /** The book's share of its volume at the warning's end: the fade is heard, the last words are still understood. */
    private static final float SLEEP_MIN_VOLUME = 0.4f;
    /** A countdown paused this long is stale (yesterday's): playing again cancels it rather than finish it later. */
    private static final long SLEEP_STALE_MS = 30 * 60_000L;
    /** After a timed stop with "shake": paused this long with the accelerometer on, then the full stop. */
    private static final long SLEEP_WAKE_WINDOW_MS = 60_000;
    /** A clock-mode timer that a shake extends or re-arms ends this much later. */
    private static final long SLEEP_CLOCK_EXTEND_MS = 15 * 60_000L;
    private static final float SHAKE_G = 2.4f;
    private static final long SHAKE_DEBOUNCE_MS = 1_500;
    /**
     * A shake is {@link #SHAKE_PEAKS} jolts past {@link #SHAKE_G}, each at least {@link #SHAKE_PEAK_GAP_MS} after the
     * last, all within {@link #SHAKE_WITHIN_MS}: picking the phone up or putting it down is one jolt, not a shake.
     */
    private static final int SHAKE_PEAKS = 3;
    private static final long SHAKE_PEAK_GAP_MS = 200;
    private static final long SHAKE_WITHIN_MS = 1_500;
    /**
     * A beep: a DTMF tone, which lasts as long as asked (the old TONE_PROP_BEEP was cut to 35 ms whatever the
     * duration). 941 + 1633 Hz stands out of speech. ToneGenerator's volume steps are 0.5 dB: 90 is 5 dB under the
     * full one, about 30% quieter to the ear, and still well above the ducked book.
     */
    private static final int BEEP_TONE = ToneGenerator.TONE_DTMF_D;
    private static final int BEEP_VOLUME = 90;
    private static final int BEEP_MS = 300;
    private static final long BEEP_PERIOD_MS = 500;
    private static final int BEEPS_PER_BURST = 4;
    /** Under a burst the book plays this share of its volume before the warning, so the beeps are heard over it. */
    private static final float BEEP_DUCK = 0.5f;

    /** The armed timer's {@code SleepTimerPresenter.MODE_*}, countdown duration and options, kept to re-arm it. */
    private int sleepMode;
    private long sleepDurationMs;
    private boolean sleepWarn;
    private boolean sleepShake;
    /** The player volume before the warning's fade; -1 while no warning runs. */
    private float volumeBeforeWarning = -1;
    /** Bursts already sounded in the warning running, and the uptime until which the book is ducked under one. */
    private int beepBursts;
    private long duckedUntil;
    private final Runnable burstEnd = this::applyWarningVolume;
    private boolean shakeListening;
    private long lastShakeAt;
    /** The jolts of the shake under way, and when the last came (elapsedRealtime). */
    private int shakePeaks;
    private long firstPeakAt;
    private long lastPeakAt;
    private boolean shakeAbove;
    /** When the open wake window ends (elapsedRealtime): a frozen process may miss its scheduled end. */
    private long wakeWindowUntil;
    /** When the countdown paused with the book (elapsedRealtime), -1 while counting or none. */
    private long sleepPausedAt = -1;
    /** The timer paused the book with "shake" on: a shake within the window plays on and re-arms it. */
    private boolean wakeWindowOpen;
    @Nullable
    private String wakeWindowBook;
    @Nullable
    private PowerManager.WakeLock wakeWindowLock;
    private final Runnable wakeWindowEnd = this::onWakeWindowEnd;
    /** The beep generator in use; released by its scheduled release or by {@link #releaseSleepTimer()}. */
    @Nullable
    private ToneGenerator activeTone;
    private final SensorEventListener shakeListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            float x = event.values[0];
            float y = event.values[1];
            float z = event.values[2];
            double g = Math.sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH;
            long now = SystemClock.elapsedRealtime();
            boolean rising = g > SHAKE_G && !shakeAbove; // a jolt is counted once, however long it lasts
            shakeAbove = g > SHAKE_G;
            if (!rising || now - lastPeakAt < SHAKE_PEAK_GAP_MS) {
                return;
            }
            if (shakePeaks == 0 || now - firstPeakAt > SHAKE_WITHIN_MS) {
                shakePeaks = 0;
                firstPeakAt = now;
            }
            shakePeaks++;
            lastPeakAt = now;
            if (shakePeaks >= SHAKE_PEAKS && now - lastShakeAt > SHAKE_DEBOUNCE_MS) {
                shakePeaks = 0;
                lastShakeAt = now;
                onShake();
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    /** The notification's timer button: a running timer is cancelled, else the last one starts (ending a wake window). */
    private void toggleSleepTimer() {
        if (!hasBook()) {
            return;
        }
        boolean running = sleepTimer != null;
        Intent command = running ? new Intent().putExtra("start", false)
                : SleepTimerPresenter.quickStart(mPreferences);
        onSleepTimerCommand(command);
        Toast.makeText(getApplicationContext(), running ? getString(R.string.sleep_timer_off_toast)
                : getString(R.string.sleep_timer_on_toast, command.getLongExtra("time", 0) / 60_000L),
                Toast.LENGTH_SHORT).show();
    }

    @DrawableRes
    private int timerIcon() {
        return sleepTimer != null ? R.drawable.ic_notification_timer_on : R.drawable.ic_notification_timer;
    }

    @NonNull
    private String timerLabel() {
        return getString(sleepTimer != null ? R.string.sleep_timer_turn_off : R.string.sleep_timer);
    }

    /**
     * Arms, extends or cancels the sleep timer. An end-of-chapter timer is a boundary on whatever chapter is current
     * when one ENDS (spec §8): a manual next/previous/select or a book replacement re-arms it on the new chapter's
     * end, since only {@link #onChapterEnded()} consumes it.
     */
    private void onSleepTimerCommand(@NonNull Intent intent) {
        if (intent.hasExtra("extend")) {
            extendSleepTimer(intent.getLongExtra("extend", 0));
            return;
        }
        releaseSleepTimer();
        if (!intent.getBooleanExtra("start", false)) {
            SleepTimerPresenter.setTimerStarted(false);
            sendInternal(new Intent(bradcast_FinishTimer));
            publishState(); //the notification's timer button shows it is off
            return;
        }
        sleepWarn = intent.getBooleanExtra("warn", false);
        sleepShake = intent.getBooleanExtra("shake", false);
        long at = intent.getLongExtra("at", 0);
        if (intent.getBooleanExtra("endOfChapter", false)) {
            sleepMode = SleepTimerPresenter.MODE_END_OF_CHAPTER;
            armSleepTimer(0);
        } else if (at > 0) {
            sleepMode = SleepTimerPresenter.MODE_CLOCK;
            armSleepTimer(at - System.currentTimeMillis());
        } else {
            sleepMode = SleepTimerPresenter.MODE_COUNTDOWN;
            sleepDurationMs = intent.getLongExtra("time", 0);
            armSleepTimer(sleepDurationMs);
        }
    }

    /** Starts a timer in {@link #sleepMode}: a countdown counts only while the book plays, a clock-mode one always. */
    private void armSleepTimer(long timeMs) {
        Hourglass timer = new Hourglass(timeMs, sleepMode == SleepTimerPresenter.MODE_END_OF_CHAPTER) {
            @Override
            public void onTimerFinish() {
                if (sleepTimer == this) {
                    sleepTimer = null;
                    onSleepTimerFired(isEndOfChapter());
                }
            }

            @Override
            public void onTimerTick(final long timeRemaining) {
                onSleepTimerTick(timeRemaining);
            }

            @Override
            protected long boundaryRemainingMs() {
                return chapterRemainingMs();
            }
        };
        sleepTimer = timer;
        SleepTimerPresenter.setTimerStarted(true);
        timer.startTimer();
        if (sleepMode != SleepTimerPresenter.MODE_CLOCK && (player == null || !player.isPlaying())) {
            timer.pauseTimer();
        }
        sendSleepTimerState(timer.getTimeRemaining());
        publishState(); //the notification's timer button shows it runs
    }

    /** Playback started or stopped: a countdown counts only while playing; playing on by hand ends a wake window. */
    private void onSleepTimerPlaying(boolean playing) {
        if (playing) {
            closeWakeWindow();
        }
        if (volumeBeforeWarning >= 0 && sleepShake) {
            listenForShake(playing);
        }
        if (!playing) {
            releaseTone(activeTone); //a pause silences a burst still sounding
        }
        if (sleepTimer == null || sleepMode == SleepTimerPresenter.MODE_CLOCK) {
            return;
        }
        if (playing && sleepPausedAt >= 0 && SystemClock.elapsedRealtime() - sleepPausedAt > SLEEP_STALE_MS) {
            // a countdown left paused for long would end a later listening out of the blue: it is cancelled
            onSleepTimerCommand(new Intent().putExtra("start", false));
            Toast.makeText(getApplicationContext(), R.string.sleep_timer_stale_off, Toast.LENGTH_LONG).show();
            return;
        }
        if (playing) {
            sleepPausedAt = -1;
            sleepTimer.resumeTimer();
        } else {
            if (sleepPausedAt < 0) {
                sleepPausedAt = SystemClock.elapsedRealtime();
            }
            sleepTimer.pauseTimer();
        }
        sendSleepTimerState(sleepTimer.getTimeRemaining());
    }

    /**
     * Each tick: the warning while the book plays (a burst of beeps at 30, 20 and 10 s left over the ducked book,
     * and the fade), and the screen's update.
     */
    private void onSleepTimerTick(long remaining) {
        if (sleepWarn && sleepMode != SleepTimerPresenter.MODE_END_OF_CHAPTER && remaining <= SLEEP_WARNING_MS
                && player != null) {
            if (volumeBeforeWarning < 0 && wantPlaying) {
                volumeBeforeWarning = player.getVolume();
                beepBursts = 0;
                if (sleepShake) {
                    listenForShake(true);
                }
            }
            if (volumeBeforeWarning >= 0) {
                int due = SleepWarning.burstsDue(remaining);
                if (player.isPlaying() && beepBursts < due) { // never over a call, a focus loss or buffering
                    beepBursts = due;
                    duckedUntil = SystemClock.uptimeMillis() + BEEPS_PER_BURST * BEEP_PERIOD_MS;
                    beep(BEEPS_PER_BURST);
                    handler.removeCallbacks(burstEnd);
                    handler.postDelayed(burstEnd, BEEPS_PER_BURST * BEEP_PERIOD_MS);
                }
                applyWarningVolume();
            }
        }
        sendSleepTimerState(remaining);
    }

    /** The fade for the time left, lower still while a burst sounds. */
    private void applyWarningVolume() {
        if (volumeBeforeWarning < 0 || player == null || sleepTimer == null) {
            return;
        }
        float left = Math.min(1f, sleepTimer.getTimeRemaining() / (float) SLEEP_WARNING_MS);
        float level = volumeBeforeWarning * (SLEEP_MIN_VOLUME + (1 - SLEEP_MIN_VOLUME) * left);
        if (SystemClock.uptimeMillis() < duckedUntil) {
            level = Math.min(level, volumeBeforeWarning * BEEP_DUCK);
        }
        player.setVolume(level);
    }

    /**
     * The timer ran out. The volume comes back first, so the next play is at normal volume. An end-of-chapter timer
     * leaves the pause to {@link #onChapterEnded()}; a timed one pauses with a wake window ("shake", while the book
     * was playing) or stops the service as it always did.
     */
    private void onSleepTimerFired(boolean endOfChapter) {
        if (!endOfChapter && player != null) {
            player.setPlayWhenReady(false); // silent before the volume comes back: no full-volume blip
        }
        stopSleepWarning();
        SleepTimerPresenter.setTimerStarted(false);
        sendInternal(new Intent(bradcast_FinishTimer));
        if (endOfChapter) {
            publishState();
            return;
        }
        if (sleepShake && wantPlaying && hasAccelerometer()) {
            pause();
            checkpointNow(true); // the place is on disk before the system may freeze or end the paused app
            openWakeWindow();
        } else {
            stop();
        }
    }

    /** More time for a running countdown or clock-mode timer; a warning in progress ends (volume back). */
    private void extendSleepTimer(long ms) {
        if (sleepTimer == null || sleepMode == SleepTimerPresenter.MODE_END_OF_CHAPTER) {
            return;
        }
        stopSleepWarning();
        sleepTimer.extend(ms);
        sendSleepTimerState(sleepTimer.getTimeRemaining());
        tellListener(); //a widget's countdown follows
    }

    /** A shake during the warning gives the timer its time back; within the wake window it plays on and re-arms. */
    private void onShake() {
        if (wakeWindowOpen && SystemClock.elapsedRealtime() > wakeWindowUntil) {
            onWakeWindowEnd(); // its end was missed (a frozen process): too late to play on
            return;
        }
        boolean clock = sleepMode == SleepTimerPresenter.MODE_CLOCK;
        if (wakeWindowOpen) {
            closeWakeWindow();
            if (!Objects.equals(wakeWindowBook, bookUrl)) {
                return;
            }
            play();
            armSleepTimer(clock ? SLEEP_CLOCK_EXTEND_MS : sleepDurationMs);
        } else if (sleepTimer != null && volumeBeforeWarning >= 0) {
            extendSleepTimer(clock ? SLEEP_CLOCK_EXTEND_MS : sleepDurationMs - sleepTimer.getTimeRemaining());
        } else {
            return;
        }
        beep(1);
    }

    /** Cancels the timer and all it started: the fade (volume back), the accelerometer, the wake window. */
    private void releaseSleepTimer() {
        sleepPausedAt = -1;
        if (sleepTimer != null) {
            sleepTimer.cancel();
            sleepTimer = null;
        }
        stopSleepWarning();
        closeWakeWindow();
        releaseTone(activeTone);
    }

    private void stopSleepWarning() {
        handler.removeCallbacks(burstEnd);
        duckedUntil = 0;
        beepBursts = 0;
        if (volumeBeforeWarning >= 0) {
            releaseTone(activeTone); //a burst still sounding stops with the warning
            if (player != null) {
                player.setVolume(volumeBeforeWarning);
            }
            volumeBeforeWarning = -1;
        }
        listenForShake(false);
    }

    /** Paused, foreground and awake for {@link #SLEEP_WAKE_WINDOW_MS}, listening for a shake. */
    private void openWakeWindow() {
        wakeWindowOpen = true;
        wakeWindowUntil = SystemClock.elapsedRealtime() + SLEEP_WAKE_WINDOW_MS;
        wakeWindowBook = bookUrl;
        holdWakeWindowLock(true);
        listenForShake(true);
        handler.postDelayed(wakeWindowEnd, SLEEP_WAKE_WINDOW_MS);
    }

    private void closeWakeWindow() {
        if (!wakeWindowOpen) {
            return;
        }
        wakeWindowOpen = false;
        handler.removeCallbacks(wakeWindowEnd);
        listenForShake(false);
        holdWakeWindowLock(false);
    }

    /** No shake in time: the full stop the timer always made, unless the user played on or changed the book. */
    private void onWakeWindowEnd() {
        closeWakeWindow();
        if (!wantPlaying && Objects.equals(wakeWindowBook, bookUrl)) {
            stop();
        }
    }

    private void holdWakeWindowLock(boolean hold) {
        wakeWindowLock = holdLock(wakeWindowLock, "audiobooks:sleepTimer", hold ? SLEEP_WAKE_WINDOW_MS + 5_000 : 0);
    }

    /** Acquires {@code lock} (made on first use) for {@code ms}, or releases it for 0; returns it, null if none. */
    @Nullable
    private PowerManager.WakeLock holdLock(@Nullable PowerManager.WakeLock lock, @NonNull String tag, long ms) {
        try {
            if (ms > 0) {
                if (lock == null) {
                    PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
                    if (power == null) {
                        return null;
                    }
                    lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag);
                    lock.setReferenceCounted(false);
                }
                lock.acquire(ms);
            } else if (lock != null && lock.isHeld()) {
                lock.release();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, tag, e);
        }
        return lock;
    }

    private boolean hasAccelerometer() {
        SensorManager sensors = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        return sensors != null && sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null;
    }

    /** The accelerometer is registered only during the warning and the wake window (battery). */
    private void listenForShake(boolean listen) {
        if (listen == shakeListening) {
            return;
        }
        SensorManager sensors = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensors == null) {
            return;
        }
        if (listen) {
            Sensor accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            shakeListening = accelerometer != null
                    && sensors.registerListener(shakeListener, accelerometer, SensorManager.SENSOR_DELAY_GAME);
        } else {
            sensors.unregisterListener(shakeListener);
            shakeListening = false;
            shakePeaks = 0;
            shakeAbove = false;
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Face-down pause: laid screen down while playing, the book pauses after FLIP_PAUSE_MS; turned back (screen up
    // or picked up) within FLIP_RESUME_MS, it plays on

    public static final String PREF_FLIP_PAUSE = "flip_pause";
    private static final long FLIP_PAUSE_MS = 4_000;
    private static final long FLIP_RESUME_MS = 120_000;
    /** Gravity's z below this: screen down within ~37° of flat; above the second: turned back (past ~72°). */
    private static final float FACE_DOWN_Z = -0.8f * SensorManager.GRAVITY_EARTH;
    private static final float FACE_UP_Z = -0.3f * SensorManager.GRAVITY_EARTH;

    private boolean flipListening;
    /** Seen turned up since listening began: a phone lying face down as playback starts does not pause it. */
    private boolean flipArmed;
    private boolean faceDownPending;
    /** The book the face-down pause stopped while turning the phone back can still play it on; null otherwise. */
    @Nullable
    private String flipBook;
    @Nullable
    private PowerManager.WakeLock flipLock;
    private final Runnable faceDownPause = this::onFaceDown;
    private final Runnable flipWindowEnd = () -> {
        closeFlipWindow();
        updateFlip();
    };
    private final SensorEventListener flipListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            float z = event.values[2];
            if (z > FACE_UP_Z) {
                flipArmed = true;
                if (flipBook != null) {
                    boolean same = flipBook.equals(bookUrl);
                    closeFlipWindow();
                    if (same && !wantPlaying) {
                        play();
                    }
                    updateFlip();
                }
            }
            if (z >= FACE_DOWN_Z) {
                cancelFaceDown();
            } else if (flipArmed && !faceDownPending) {
                faceDownPending = true;
                handler.postDelayed(faceDownPause, FLIP_PAUSE_MS);
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    /** Face down for FLIP_PAUSE_MS: the pause, then FLIP_RESUME_MS awake listening for the phone to turn back. */
    private void onFaceDown() {
        faceDownPending = false;
        if (!wantPlaying || bookUrl == null) {
            return;
        }
        pause(); //resets: the window opened below is the only one
        flipBook = bookUrl;
        flipLock = holdLock(flipLock, "audiobooks:flipPause", FLIP_RESUME_MS + 5_000);
        handler.postDelayed(flipWindowEnd, FLIP_RESUME_MS);
        updateFlip();
    }

    private void cancelFaceDown() {
        faceDownPending = false;
        handler.removeCallbacks(faceDownPause);
    }

    /** A pause or another book: no countdown, no resume window, and the phone must be seen turned up again. */
    private void resetFlip() {
        cancelFaceDown();
        closeFlipWindow();
        flipArmed = false;
        updateFlip();
    }

    private void closeFlipWindow() {
        if (flipBook == null) {
            return;
        }
        flipBook = null;
        handler.removeCallbacks(flipWindowEnd);
        flipLock = holdLock(flipLock, "audiobooks:flipPause", 0);
    }

    /**
     * The accelerometer runs, with the setting on, while the player is meant to play or a face-down pause can still
     * be undone; playing again by any means, or the setting off, ends that chance.
     */
    private void updateFlip() {
        boolean enabled = mPreferences.getBoolean(PREF_FLIP_PAUSE, false);
        boolean playing = player != null && player.getPlayWhenReady();
        if (!enabled || playing) {
            closeFlipWindow();
        }
        listenForFlip(enabled && (playing || flipBook != null));
    }

    private void listenForFlip(boolean listen) {
        if (!listen) {
            cancelFaceDown();
        }
        if (listen == flipListening) {
            return;
        }
        SensorManager sensors = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensors == null) {
            return;
        }
        if (listen) {
            flipArmed = false;
            Sensor accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            flipListening = accelerometer != null
                    && sensors.registerListener(flipListener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL);
        } else {
            sensors.unregisterListener(flipListener);
            flipListening = false;
        }
    }

    /** {@code count} short beeps on the music stream; the generator is released after the last one. */
    private void beep(int count) {
        releaseTone(activeTone);
        final ToneGenerator tone;
        try {
            tone = new ToneGenerator(AudioManager.STREAM_MUSIC, BEEP_VOLUME);
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot beep", e);
            return;
        }
        activeTone = tone;
        for (int i = 0; i < count; i++) {
            handler.postDelayed(() -> {
                if (activeTone == tone) {
                    tone.startTone(BEEP_TONE, BEEP_MS);
                }
            }, i * BEEP_PERIOD_MS);
        }
        handler.postDelayed(() -> releaseTone(tone), count * BEEP_PERIOD_MS);
    }

    /** Releases {@code tone} if it is still the active generator (a teardown may have dropped its scheduled release). */
    private void releaseTone(@Nullable ToneGenerator tone) {
        if (tone == null || activeTone != tone) {
            return;
        }
        activeTone = null;
        try {
            tone.release();
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot release beep", e);
        }
    }

    /**
     * To the screen: "time" (remaining ms), "endAt" (epoch ms of the stop, 0 for end-of-chapter), "paused" (the
     * countdown waits for playback), "mode" ({@code SleepTimerPresenter.MODE_*}).
     */
    private void sendSleepTimerState(long remaining) {
        //to the second: a clock-mode timer reads as the minute it was set to
        long endAt = sleepMode == SleepTimerPresenter.MODE_END_OF_CHAPTER ? 0
                : (System.currentTimeMillis() + remaining + 500) / 1000 * 1000;
        sendInternal(new Intent(bradcast_UpdateTimer).putExtra("time", remaining).putExtra("endAt", endAt)
                .putExtra("paused", sleepTimer != null && sleepTimer.isPaused()).putExtra("mode", sleepMode));
    }

    /** Media time left in the chapter at the current speed. */
    private long chapterRemainingMs() {
        if (player == null || resolving) {
            return 0;
        }
        long duration = player.getDuration();
        if (duration == C.TIME_UNSET) {
            return 0;
        }
        float speed = player.getPlaybackParameters().speed;
        return (long) (Math.max(0, duration - player.getCurrentPosition()) / speed);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Player and effects

    private static float currentSpeed() {
        return PlaybackSettings.clampSpeed(BookPresenter.getSpeed());
    }

    private void initPlayer() {
        PlaybackSettings.BufferDurations buffer = PlaybackSettings.bufferDurations(
                mPreferences.getString("bufferSize", String.valueOf(PlaybackSettings.DEFAULT_BUFFER_SECONDS)));
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(buffer.minBufferMs, buffer.maxBufferMs,
                        buffer.bufferForPlaybackMs, buffer.bufferForPlaybackAfterRebufferMs)
                .setBackBuffer(PlaybackSettings.BACK_BUFFER_MS, true)
                .build();
        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build();
        renderersFactory = new EndAwareRenderersFactory(this);
        player = new ExoPlayer.Builder(this, renderersFactory)
                .setLoadControl(loadControl)
                .setTrackSelector(new DefaultTrackSelector(this))
                //ExoPlayer owns audio focus and becoming-noisy; both change audibility, onPlayWhenReadyChanged syncs intent
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        player.addListener(playerListener);
        player.setPlaybackParameters(new PlaybackParameters(currentSpeed()));
        applySkipSilence();
        attachEffects();
    }

    /** Skip silence as set: its level, and on or off (the player's switch drives the sink's skipper). */
    private void applySkipSilence() {
        SkipSilenceProcessor.setLevel(mPreferences.getInt(SkipSilenceProcessor.PREF_LEVEL,
                SkipSilenceProcessor.DEFAULT_LEVEL));
        if (player != null) {
            player.setSkipSilenceEnabled(mPreferences.getBoolean(SkipSilenceProcessor.PREF, false));
        }
    }

    /**
     * Skipped silence moves the position faster than the session's speed tells the lock screen, the notification and
     * the car: their position is sent again once it is a second off, not on every skip.
     */
    private void syncSessionPosition() {
        PlaybackStateCompat shown = shownState;
        if (mediaSession == null || shown == null || shown.getState() != PlaybackStateCompat.STATE_PLAYING) {
            return;
        }
        long elapsed = SystemClock.elapsedRealtime() - shown.getLastPositionUpdateTime();
        long expected = shown.getPosition() + (long) (elapsed * shown.getPlaybackSpeed());
        if (Math.abs(currentPositionMs() - expected) >= SESSION_DRIFT_MS) {
            mediaSession.setPlaybackState(shownState = buildPlaybackState());
            tellListener(); //the launcher widget extrapolates the same way
        }
    }

    /** Effects belong to the audio session, which outlives chapter changes: attached once and on a new session. */
    private void attachEffects() {
        if (!mEqualizerEnabled) {
            return;
        }
        storage.loadEqualizerSettings(); //also the sink's balance and night sound, which play with the equalizer off too
        if (Settings.isEqualizerEnabled) {
            startEqualizer();
        } else {
            stopEqualizer();
        }
        applyReverb();
    }

    private void startEqualizer() {
        if (player == null) return;
        stopEqualizer();
        int audioSesionId = player.getAudioSessionId();
        if (audioSesionId > 0) {
            if (Settings.equalizerModel == null) {
                Settings.equalizerModel = new EqualizerModel();
                Settings.equalizerModel.setReverbPreset(PresetReverb.PRESET_NONE);
                Settings.equalizerModel.setBassStrength((short) 0);
            }

            try {
                mEqualizer = new Equalizer(0, audioSesionId);
                mEqualizer.setEnabled(Settings.isEqualizerEnabled);
                //the same mapping as the dialog: the sound heard while editing is the one kept after closing it
                Settings.applyTo(mEqualizer);
            } catch (RuntimeException e) {
                stopEqualizer();
            }
        }
    }

    private void stopEqualizer() {
        if (mEqualizer != null) {
            mEqualizer.release();
            mEqualizer = null;
        }
    }

    /**
     * The 3D room, played as an auxiliary send of the player: a PresetReverb on the player's own session is an insert
     * effect and passes only the reverb's wet sound, which on some devices is silence. The send keeps the dry sound.
     * No room chosen, the equalizer off or a reverb the device refuses takes the send away.
     */
    private void applyReverb() {
        short preset = Settings.equalizerModel == null ? PresetReverb.PRESET_NONE
                : Settings.equalizerModel.getReverbPreset();
        if (player != null && Settings.isReverbOn(preset)) {
            try {
                if (presetReverb == null) {
                    presetReverb = new PresetReverb(0, 0); //session 0: the output mix, where a send effect lives
                }
                presetReverb.setPreset(preset);
                if (presetReverb.setEnabled(true) == AudioEffect.SUCCESS) {
                    player.setAuxEffectInfo(new AuxEffectInfo(presetReverb.getId(), 1f));
                    return;
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "No reverb", e);
            }
        }
        releaseReverb();
    }

    private void releaseReverb() {
        if (player != null) {
            player.clearAuxEffectInfo();
        }
        if (presetReverb != null) {
            presetReverb.release();
            presetReverb = null;
        }
    }

    /**
     * Queues a legacy DB write taken from an immutable snapshot. It carries the generation it was taken in and is
     * dropped when a write of the same kind for the same book from a newer generation is queued behind it.
     */
    private void queueLegacyWrite(@NonNull final String key, @NonNull final Runnable write) {
        final int generation = gen;
        legacyWrites.put(key, generation);
        boolean queued = execDb(() -> {
            Integer newest = legacyWrites.get(key);
            if (newest != null && newest != generation) {
                return;
            }
            legacyWrites.remove(key, generation);
            try {
                write.run();
            } catch (RuntimeException e) {
                Log.e(TAG, "legacy DB write failed", e);
            }
        });
        if (!queued) {
            legacyWrites.remove(key, generation);
        }
    }

    private boolean execDb(Runnable task) {
        if (dbExecutor.isShutdown()) {
            return false;
        }
        try {
            dbExecutor.execute(task);
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {
            return false;
        }
    }

    /**
     * Service Binder
     */
    public class LocalBinder extends Binder {
        public MediaPlayerService getService() {
            // Return this instance of LocalService so clients can call public methods
            return MediaPlayerService.this;
        }
    }

}
