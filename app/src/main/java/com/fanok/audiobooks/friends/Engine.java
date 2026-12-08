package com.fanok.audiobooks.friends;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.telephony.TelephonyManager;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.friends.core.AddCode;
import com.fanok.audiobooks.friends.core.Card;
import com.fanok.audiobooks.friends.core.Dht;
import com.fanok.audiobooks.friends.core.Field;
import com.fanok.audiobooks.friends.core.Identity;
import com.fanok.audiobooks.friends.core.Keys;
import com.fanok.audiobooks.friends.core.Link;
import com.fanok.audiobooks.friends.core.Msg;
import com.fanok.audiobooks.friends.core.Peer;
import com.fanok.audiobooks.friends.core.Shelf;
import com.fanok.audiobooks.friends.core.Status;
import com.fanok.audiobooks.friends.core.Sync;
import com.fanok.audiobooks.friends.core.TrException;
import com.fanok.audiobooks.friends.core.TrObject;
import com.fanok.audiobooks.friends.core.Wire;
import com.fanok.audiobooks.model.AudioDBModel;
import com.fanok.audiobooks.model.AudioListDBModel;
import com.fanok.audiobooks.model.ListeningProgress;
import com.fanok.audiobooks.presenter.BookPresenter;
import com.fanok.audiobooks.region.AppRegion;
import com.fanok.audiobooks.region.RegionCheck;
import com.fanok.audiobooks.service.MediaPlayerService;
import java.io.File;
import java.io.IOException;
import java.net.Inet4Address;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The module at work: one low-priority daemon thread owns the database, the store and the snapshot the screens read
 * through {@link Friends}. It decides when to run a round (friends-network.md 5.4, 14: the section on screen every
 * 30 s, the app in front or a book playing every 5 min unless Data Saver or battery saver holds the background back,
 * at once after an action or a new network) and when to publish the status ({@link Beat}). The main thread only
 * hands work over, with the player's state as it was at the event, and receives the change notices; every failure
 * stays here.
 */
final class Engine {

    private static final String TAG = "Friends";
    private static final long POLL_MS = 30_000, INFO_MS = 15 * 60_000, DAY_MS = 24 * 3600_000L, PROBE_MS = 20_000,
            CHECK_MS = 40_000, PROGRESS_MS = 60_000;
    /** «Проверить связь» runs at most once a minute. */
    static final long CHECK_EVERY_MS = 60_000;
    /** The module's own settings beside the protocol's; SHARES: bit {@code 1 << list} for each list shown. */
    private static final String ENABLED = "enabled", LISTENING = "listening", SYNCED = "synced", ROUTE = "route",
            MEMBERS = "members", ONLINE = "online", ADDS = "adds", TRIED = "tried", REACHED = "reached",
            TIDIED = "tidied", SHARES = "shares", DHT = "dht", CHECKED = "checked", SEEN_FEED = "seen_feed",
            OPEN = "open";
    /**
     * How the adds tried again ended ("code TAB nick TAB outcome TAB epoch ms" lines); the status of 8.7 went out
     * once (it tells friends this app reads messages).
     */
    private static final String ADDED = "added", FEATURES = "features1";
    /** The notifications' marks (Notices): their last message row told, the last add outcome told; the switch. */
    private static final String NOTE_MSG = "note_msg", NOTE_ADD = "note_add", NOTIFY_LISTENING = "notify_listening";
    /** A friend's status of the last week without the messages mark: their app does not read them yet. */
    private static final long OLD_APP_S = 7 * 24 * 3600;
    /** The adds tried again kept to be shown at most. */
    private static final int ADDS_KEPT = 20;
    private static final int CARDS = 2000;
    /** Beside the install number, out of backups: switched off, so a start opens nothing. */
    private static final String OFF = "friends.off";
    private static final Sync.Transport OFFLINE = request -> {
        throw new IOException("offline");
    };

    /** The one snapshot the getters read, replaced whole. */
    volatile Friends.State state = Friends.State.NONE;
    final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    /** Cards resolved for the screens, by ref in hex, the least recently read going first beyond 2000. */
    private final Map<String, Card> cards = Collections.synchronizedMap(new LinkedHashMap<String, Card>(256, 0.75f,
            true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Card> eldest) {
            return size() > CARDS;
        }
    });

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean posted = new AtomicBoolean();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "friends");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY); // never in the player's way
        return t;
    });
    /** Joined and switched on; read on the main thread, so the player's checkpoints cost nothing otherwise. */
    private volatile boolean running;
    /** A screen of the app is started (main thread writes). */
    private volatile boolean front;
    /** Counts what should end a fallback early for a round at once: a user's action, a new network. */
    private final AtomicLong nudges = new AtomicLong();

    // the worker's own
    private Db db;
    private Keys keys;
    private Sync sync;
    private Relay relay;
    private boolean visible;
    /** The followed default network and its callback, null while not followed. */
    private ConnectivityManager.NetworkCallback following;
    private Network lastNetwork;
    /** The player and the app as the last event handed them over: playing, the book, a screen in front. */
    private boolean playing;
    private String book;
    private boolean here;
    private final Beat beat = new Beat();
    /** When the playing book's percent was last looked at (elapsedRealtime, 0 never). */
    private long progressAt;
    private long infoAt;
    /** My library as last collected, what it hashed to when it last went to the logic, whether a book played then;
     *  the friends' lists as last read. */
    private Library library;
    private int published;
    private boolean wasPlaying;
    /** What the library's tables and listening looked like when it was last read, and when (elapsedRealtime). */
    private String tablesRead = "";
    private String progressRead = "";
    private long readAt;
    /** The friends' lists and the feed as last built, and the inputs they were built from. */
    private Map<String, List<List<Shelf.Entry>>> shelves = Collections.emptyMap();
    private List<Friends.Event> feed = Collections.emptyList();
    private int shelvesRead = -1;
    private String feedFrom = "";
    /** When this phone first saw each friend's ref in the feed ("pk ref"), as the feed was last built. */
    private Map<String, Long> feedMet = Collections.emptyMap();
    /** Refs the screens asked cards for, not looked at yet; whether a look is posted. */
    private final java.util.Set<String> asked = new java.util.LinkedHashSet<>();
    private boolean looking;
    /** Refs the screens asked for that neither the database nor the relay gave: the window is asked. Worker's. */
    private final java.util.Set<String> unresolved = new java.util.LinkedHashSet<>();
    /** The relay's read-only copy on Yandex Disk, and whether its last read helped. */
    private DiskWindow window;
    private boolean windowOk;
    /** The DHT (ANDROID.md 9); the key of the network last gone out on. */
    private DhtClient dht;
    private String network = "";
    /** The last probe (elapsedRealtime); when «Проверить связь» last started, whether it runs. */
    private Routes.Seen probed;
    private long checkStarted;
    private boolean checking;
    /** How the last round ended: caught up, and with how many calls to the relay (the pace of the next). */
    private boolean caughtUp = true;
    private int roundCalls;
    /** The last check: when it began (epoch ms), and its steps that did not run. */
    private long checkedFrom;
    private final java.util.Set<Check> unchecked = java.util.EnumSet.noneOf(Check.class);
    /** The library's tables as the poll last saw them, and the poll while the app is in front. */
    private String polled = "";
    private ScheduledFuture<?> polling;
    private ScheduledFuture<?> next;
    private long nextAt;
    /** The chat on screen (key in hex, null none), and the chat the snapshot holds with how many pages. */
    private String chatOn;
    private String chatShown;
    private int chatPages = 1;
    /** The notifications' decisions (their marks in the database), whether the requests list is on screen. */
    private final Notices notices = new Notices();
    private boolean requestsOn;
    /** «Сообщать, когда друг начинает слушать» (kv), read by the screens. */
    volatile boolean notifyListening;

    Engine(Context app) {
        this.app = app.getApplicationContext();
    }

    void install(Application application) {
        application.registerActivityLifecycleCallbacks(new Foreground());
        MediaPlayerService.addCheckpointListener((checkpoint, playing) -> {
            if (running) {
                boolean in = front;
                post(() -> saw(playing, checkpoint.bookUrl, in));
            }
        });
        post(() -> open(false));
    }

    /** Something new waits (a user's action, a new network): a window read or DHT lookup under way stops early. */
    void nudge() {
        nudges.incrementAndGet();
    }

    /** Runs {@code task} on the module's thread; whatever it throws ends there. */
    void post(Runnable task) {
        try {
            worker.execute(guarded(task));
        } catch (RuntimeException e) {
            Log.w(TAG, "not run", e);
        }
    }

    private static Runnable guarded(Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (Throwable t) {
                Log.w(TAG, "failed", t);
            }
        };
    }

    // ---- start ----

    /** Opens the database if there is one: at start only when switched on, for the section always. */
    private boolean open(boolean section) {
        if (db != null) {
            return true;
        }
        if (!app.getDatabasePath(Db.NAME).exists() || !section && off().exists()) {
            return false;
        }
        db = new Db(app);
        keys = Me.keys(db);
        notifyListening = num(NOTIFY_LISTENING, 0) != 0;
        if (keys != null) {
            try {
                Me me = Me.open(app);
                start(me);
                if (me.fresh) {
                    // an identity older than this install's number: restored from a backup. The number is kept only
                    // once the catch-up is complete, so a crash before that catches up again
                    sync.restored();
                }
            } catch (IOException e) {
                Log.w(TAG, "no install number", e);
            }
        }
        changed();
        return true;
    }

    private void start(Me me) {
        sync = new Sync(db, keys, me.install, System::currentTimeMillis, me::commit);
        sync.app(com.fanok.audiobooks.BuildConfig.VERSION_CODE); // an update reads the quarantined anew
        sync.project(Project.key());
        sync.open(num(OPEN, 0) != 0 && num(LISTENING, 1) != 0);
        relay = new Relay(app, db, this::yandex);
        window = new DiskWindow(relay, db, this::yandex);
        dht = new DhtClient(db, keys, Project.key());
        if (num(ENABLED, 1) != 0) {
            resume();
        }
    }

    /** Runs again: a round now if the user is there, the status once what it says changes. */
    private void resume() {
        running = true;
        follow();
        playing = MediaPlayerService.isPlay();
        book = MediaPlayerService.currentBookUrl();
        here = front;
        polling(front);
        if (!here && !playing) {
            beat.quiet(what()); // a process started in the background (a widget, a download) has nothing to say
        }
        if (num(FEATURES, 0) == 0) { // the first start of an app that reads messages: friends hear so at once
            beat.soon(what(), SystemClock.elapsedRealtime());
            put(FEATURES, 1);
        }
        saw(playing, book, here);
        if (here || visible || playing) {
            wake(0);
        }
    }

    private File off() {
        return new File(app.getNoBackupFilesDir(), OFF);
    }

    void join(String nick, boolean open) {
        if (sync != null || nick.trim().isEmpty()) {
            return;
        }
        try {
            db = db == null ? new Db(app) : db;
            Me me = Me.open(app);
            me.commit(); // the number first: an identity older than it would read as restored
            keys = Me.create(db, nick);
            put(ENABLED, 1);
            put(OPEN, open ? 1 : 0); // as the first screen's switch was left
            off().delete();
            start(me);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "not joined", e);
        }
        changed();
    }

    /** A round on every new default network, its routes' rests forgotten (not on the one there already). */
    private void follow() {
        if (following != null) {
            return;
        }
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            lastNetwork = cm.getActiveNetwork();
            following = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network now) {
                    nudge();
                    post(() -> {
                        if (!now.equals(lastNetwork)) {
                            lastNetwork = now;
                            relay.retryAll();
                            dht.networkChanged(); // one fresh DHT try: its network key may be another network's
                            if (running) {
                                wake(0);
                            }
                        }
                    });
                }
            };
            cm.registerDefaultNetworkCallback(following);
        } catch (RuntimeException e) {
            following = null;
            Log.w(TAG, "the network is not followed", e);
        }
    }

    private void unfollow() {
        try {
            if (following != null) {
                app.getSystemService(ConnectivityManager.class).unregisterNetworkCallback(following);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "network callback", e);
        }
        following = null;
    }

    // ---- rhythm ----

    private void wake(long delayMs) {
        long at = SystemClock.elapsedRealtime() + Math.max(0, delayMs);
        if (next != null && !next.isDone() && nextAt <= at) {
            return;
        }
        if (next != null) {
            next.cancel(false);
        }
        nextAt = at;
        next = worker.schedule(guarded(this::tick), Math.max(0, delayMs), TimeUnit.MILLISECONDS);
    }

    private void tick() {
        next = null;
        if (sync == null || !running) {
            return;
        }
        try {
            if (db.value(Sync.POW) == null) {
                changed(); // "creating your code"
                Me.prove(db, keys);
            }
            long now = SystemClock.elapsedRealtime();
            if (beat.due(now, present())) {
                beat.published(what(), publish(), now, rhythm().beat(playing));
            }
            try {
                collect();
            } catch (RuntimeException e) {
                Log.w(TAG, "library not read", e); // the round goes on without it
            }
            tidy();
            if (yandex()) {
                sync.mirroredByDefault(); // on where Yandex may be used, once the region is known
            }
            String route = null;
            boolean reached = false;
            long nudged = nudges.get();
            BooleanSupplier stop = () -> nudges.get() != nudged || !running; // something new waits: a round at once
            try {
                if (online()) {
                    IOException failed = null;
                    dht.round();
                    int calls = relay.calls;
                    try {
                        sync.round(relay, metered());
                        route = relay.label;
                        reached = true;
                        bridge(stop);
                    } catch (IOException e) {
                        failed = e;
                        route = fallback(stop);
                    }
                    roundCalls = relay.calls - calls;
                    caughtUp = failed == null && sync.caughtUp();
                    sync.reachable(failed == null); // out of reach: windows fit my DHT record (ChatSync.small)
                    record(); // the DHT is one more store, whatever else answered
                    probe();
                    if (failed != null) {
                        throw failed;
                    }
                    queued();
                    if (infoAt == 0 || now - infoAt > INFO_MS) {
                        Wire.Info info = relay.info();
                        infoAt = now;
                        put(MEMBERS, info.owners);
                        put(ONLINE, info.online);
                    }
                }
            } finally {
                settle(route, reached);
            }
        } catch (IOException e) {
            Log.i(TAG, "round: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            notices();
            changed();
            plan();
        }
    }

    /**
     * A round ended: {@code route} read something in it (null: nothing did); {@code reached}: the store answered (the
     * relay or a door), not only a way that reads its copies.
     */
    private void settle(@Nullable String route, boolean reached) {
        if (route != null) {
            put(SYNCED, System.currentTimeMillis());
            db.value(ROUTE, route.getBytes(StandardCharsets.UTF_8));
        }
        put(TRIED, System.currentTimeMillis());
        put(REACHED, reached ? 1 : 0);
    }

    /** The steps of «Проверить связь», in order. */
    enum Check { ROUND, ROUTES, WINDOW, DHT }

    /** Pure: its steps: a round and every route always; the window where Yandex may be used; the DHT unless off. */
    static List<Check> checks(boolean yandex, boolean dht) {
        List<Check> out = new ArrayList<>(Arrays.asList(Check.ROUND, Check.ROUTES));
        if (yandex) {
            out.add(Check.WINDOW);
        }
        if (dht) {
            out.add(Check.DHT);
        }
        return out;
    }

    /**
     * «Проверить связь» (П2): at most once a minute, 40 s in all on this thread: a round, an INFO over every route
     * (for the map only, never a route's rest), the window's list and {@code now.bin}, a look for my own DHT record,
     * on a metered network too since the user asked (put in when absent and I have a friend).
     */
    void checkNow() {
        long now = SystemClock.elapsedRealtime();
        if (sync == null || !running || !Rhythm.due(now, checkStarted, CHECK_EVERY_MS)) {
            return;
        }
        checkStarted = now;
        checkedFrom = System.currentTimeMillis();
        checking = true;
        unchecked.clear();
        changed();
        long until = now + CHECK_MS; // one end for every step and every call in it
        List<Check> steps = checks(yandex(), num(DHT, 1) != 0);
        unchecked.addAll(steps); // each one leaves the list once it ran
        relay.until(until);
        try {
            boolean online = online();
            for (Check step : steps) {
                if (!online || SystemClock.elapsedRealtime() >= until) {
                    break; // not checked: the time is up, or no network
                }
                boolean ran = true;
                if (step == Check.ROUND) {
                    String route = null;
                    relay.retryAll(); // the user asks: every route may try again; the round records as ever
                    try {
                        sync.round(relay, metered());
                        route = relay.label;
                    } catch (IOException e) {
                        Log.i(TAG, "check: " + e);
                    } finally {
                        settle(route, route != null);
                    }
                } else if (step == Check.ROUTES) {
                    ran = relay.probe(until, true);
                } else if (step == Check.WINDOW) {
                    ran = window.check(sync, network, until);
                } else {
                    ran = dht.own(network, !friends().isEmpty() && !sync.passive() && db.value(Sync.POW) != null,
                            until);
                }
                if (ran) {
                    unchecked.remove(step);
                }
            }
        } finally {
            relay.until(Long.MAX_VALUE);
            checking = false;
            put(CHECKED, System.currentTimeMillis());
            changed();
        }
    }

    /**
     * Pure: a map line as the last check leaves it: a line its step did not check, and nothing told of since the check
     * began ({@code from}, epoch ms), reads "not checked".
     */
    static Friends.Reach unchecked(Friends.Reach r, java.util.Set<Check> unchecked, long from) {
        Check step = r.kind == Friends.Reach.Kind.STORE ? Check.ROUTES : r.kind == Friends.Reach.Kind.WINDOW
                ? Check.WINDOW : Check.DHT;
        return unchecked.contains(step) && r.at < from && r.state != Friends.Reach.State.OFF
                && r.state != Friends.Reach.State.NOT_ALLOWED ? new Friends.Reach(r.kind, r.label,
                Friends.Reach.State.UNCHECKED, -1, r.at, r.nodes, r.record) : r;
    }

    private void plan() {
        if (!running) {
            return;
        }
        long wall = System.currentTimeMillis();
        boolean chatting = chatOn != null && wall - sync.talked(Books.bytes(chatOn)) < Rhythm.CHATTING_MS;
        boolean talking = wall - sync.talked(null) < Rhythm.TALKING_MS;
        long delay = rhythm().round(visible, front, playing && !thrifty(), caughtUp, roundCalls, chatting, talking);
        delay = Math.min(delay, beat.next(SystemClock.elapsedRealtime(), present()));
        if (delay != Long.MAX_VALUE) {
            wake(delay);
        }
    }

    /** The rhythm for the network's size as INFO last told it. */
    private Rhythm rhythm() {
        return Rhythm.of(num(ONLINE, -1));
    }

    /**
     * While the app is in front, every 30 s: the library's tables, cheaply; a change starts a round at once, so a new
     * favourite reaches the relay within a minute, the section open or not.
     */
    private void poll() {
        if (sync == null || !running || !front) {
            return;
        }
        String tables = Library.tables(app, (int) num(SHARES, 15));
        if (Library.moved(tables, polled)) {
            wake(0);
        }
        polled = tables;
    }

    /** The poll runs while the app is in front ({@code on}) and stops behind it. */
    private void polling(boolean on) {
        if (on && polling == null) {
            polling = worker.scheduleWithFixedDelay(guarded(this::poll), POLL_MS, POLL_MS, TimeUnit.MILLISECONDS);
        } else if (!on && polling != null) {
            polling.cancel(false);
            polling = null;
        }
    }

    /**
     * The relay out of reach by every route: its read-only copy on Yandex Disk where allowed (every 5 min at most),
     * else, while the app is active on an unmetered network, the friends' records in the DHT (every 30 minutes while
     * the window helps and no chat waits); the route that read something now, null for none.
     */
    @Nullable
    private String fallback(BooleanSupplier stop) {
        long now = SystemClock.elapsedRealtime();
        boolean read = false; // the window read in this call, and it helped
        if (!yandex()) { // asked now, right before the window would be read
            windowOk = false;
        } else if (Rhythm.due(now, window.readAt, DiskWindow.EVERY_MS)) {
            read = windowOk = window(now, stop);
        }
        String via = read ? DiskWindow.LABEL : null;
        now = SystemClock.elapsedRealtime(); // the window may have taken its 40 s
        java.util.Set<String> open = chatting();
        boolean gate = gate(here || playing);
        // on a metered network only the friends of an open chat, a few packets each
        boolean chats = !gate && !open.isEmpty() && (here || playing) && !saver();
        // my inbox shard failed, a chat is open or a message of mine unacknowledged: the DHT at its 5-minute cadence
        boolean helped = DiskWindow.enough(windowOk, window.inbox) && open.isEmpty();
        if (stop.getAsBoolean() || !dhtOpen() || !DhtClient.readDue(helped, gate || chats, now, dht.readAt)) {
            return via;
        }
        List<Peer> targets = new ArrayList<>();
        for (Peer p : friends()) {
            if (gate || open.contains(Books.hex(p.pk))) {
                targets.add(p);
            }
        }
        return dht.read(sync, targets, open, network, now, stop) ? DhtClient.LABEL : via;
    }

    /** The friends whose chat is open: on screen, or with messages of mine they have not acknowledged (keys in hex). */
    private java.util.Set<String> chatting() {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (chatOn != null) {
            out.add(chatOn);
        }
        for (byte[] pk : db.waiting()) {
            out.add(Books.hex(pk));
        }
        return out;
    }

    /**
     * Phones as bridges (friends-network.md 5.4): while the relay works, one friend's record, the stalest news, is
     * read from the DHT every 30 minutes, so what only the DHT had goes on to the relay with the next round.
     */
    private void bridge(BooleanSupplier stop) {
        long now = SystemClock.elapsedRealtime();
        if (dhtOpen() && DhtClient.bridgeDue(gate(front), now, dht.bridgedAt)) {
            dht.bridge(sync, friends(), network, now, stop);
        }
    }

    private List<Peer> friends() {
        List<Peer> out = new ArrayList<>();
        for (Peer p : db.peers()) {
            if (p.relation() == Peer.FRIEND) {
                out.add(p);
            }
        }
        return out;
    }

    /**
     * My record into the DHT when due (ANDROID.md 9.4): only with a friend to read it, from the install that
     * publishes, once my key is proven.
     */
    private void record() {
        if (!dhtOpen() || sync.passive() || db.value(Sync.POW) == null || !gate(here || playing)
                || friends().isEmpty()) {
            return; // before the record is built
        }
        long now = SystemClock.elapsedRealtime();
        dht.message = sync.dhtMessage();
        if (DhtClient.publishDue(Dht.changed(db, keys, Project.key(), dht.message), now, dht.publishedAt, dht.stored)) {
            dht.publish(network, now);
            sync.dhtRotate(); // the next chat's MSG goes in the next record
        }
    }

    /**
     * The probe: on a new network and every 30 minutes while the app is in front, never under a saver,
     * every way to a store not used for 30 minutes is tried once, the window first, and, through the DHT's gate, my
     * own record looked for, so its line says something; 20 s from when it starts.
     */
    private void probe() {
        long now = SystemClock.elapsedRealtime();
        if (!front || saver() || Routes.Seen.recent(probed, network, now)) {
            return;
        }
        probed = new Routes.Seen(network, now, 1, -1);
        long until = now + PROBE_MS;
        window.probe(now + PROBE_MS / 2, network); // one listing, then the routes all at once in what is left
        relay.probe(until, false);
        if (dhtOpen() && gate(true)) {
            dht.own(network, false, until);
        }
    }

    /**
     * Reads the window: my inbox, then the friends' lists and the cards the screens wait for (and, unmetered, their
     * statuses' books), as they are once the shared files are in; whether it helped.
     */
    private boolean window(long now, BooleanSupplier stop) {
        boolean metered = metered();
        DiskWindow.Needs needs = new DiskWindow.Needs() {
            @Override
            public Collection<byte[]> friends() {
                List<byte[]> out = new ArrayList<>();
                for (Peer p : Engine.this.friends()) {
                    out.add(TrObject.shortId(p.pk));
                }
                return out;
            }

            @Override
            public Collection<byte[]> refs() {
                List<byte[]> out = new ArrayList<>();
                for (String ref : unresolved) {
                    out.add(Books.bytes(ref));
                }
                for (Peer p : metered ? Collections.<Peer>emptyList() : Engine.this.friends()) {
                    if (p.statusVer != 0 && !Arrays.equals(p.book, new byte[6]) && db.card(p.book) == null) {
                        out.add(p.book);
                    }
                }
                return out;
            }
        };
        boolean useful;
        try {
            useful = window.read(sync, keys.shortId, needs, now, network, metered, stop);
        } catch (IOException e) {
            Log.i(TAG, "window: " + e);
            return false;
        }
        for (java.util.Iterator<String> i = unresolved.iterator(); i.hasNext(); ) {
            if (load(i.next())) {
                i.remove();
            }
        }
        return useful;
    }

    /** Once a day: what this phone no longer needs goes ({@link Db#tidy}). */
    private void tidy() {
        long now = System.currentTimeMillis();
        if (now - num(TIDIED, 0) > DAY_MS && library != null) {
            put(TIDIED, now);
            List<byte[]> mine = new ArrayList<>();
            for (String ref : library.refs) {
                mine.add(Books.bytes(ref));
            }
            if (book != null) {
                mine.add(Card.ref(Card.BOOK, Books.key(book)));
            }
            db.tidy(keys.pk, mine, TrObject.minute(sync.now()), now);
        }
    }

    /**
     * Reads my library when its tables or the shares changed, or listening moved on (while a book plays, at most
     * every 10 min), or an own page came from the store; hands my lists to the logic when they changed, or while a
     * book plays (its pct is held back for 10 min) and once after: the logic re-seals the pages that changed.
     */
    private void collect() {
        int shares = (int) num(SHARES, 15);
        String tables = Library.tables(app, shares);
        String progress = Library.progress(app);
        long at = SystemClock.elapsedRealtime();
        boolean force = sync.replan();
        if (library != null && !force && !Library.due(tables, tablesRead, progress, progressRead, playing, at, readAt,
                rhythm().listPlaying)) {
            return;
        }
        Library now = Library.read(app, db, shares);
        tablesRead = tables;
        progressRead = progress;
        readAt = at;
        boolean changed = library == null || force || now.hash != published;
        byte[] ref = playing && Books.web(book) ? Card.ref(Card.BOOK, Books.key(book)) : null;
        library = now;
        if (changed || ref != null || wasPlaying) {
            sync.lists(now.lists, changed ? now.cards : Collections.<Card>emptyList(), ref);
            published = now.hash;
        }
        wasPlaying = ref != null;
    }

    // ---- status ----

    /** The player or the app as handed over with an event; {@link Beat} decides when the status says it. */
    private void saw(boolean playing, String book, boolean here) {
        if (sync == null || !running) {
            return;
        }
        this.playing = playing;
        this.book = book;
        this.here = here;
        long now = SystemClock.elapsedRealtime();
        beat.saw(what(), now);
        if (playing && Rhythm.due(now, progressAt, PROGRESS_MS)) { // the player's checkpoints: a look a minute
            progressAt = now;
            beat.at(percent(), now, rhythm().progress(thrifty()));
        }
        plan();
    }

    private String what() {
        return (playing ? "playing " : "") + (!here && !playing ? "left " : "") + book;
    }

    /**
     * The status of the player as last handed over: the book by its card's ref (its card goes after the round), the
     * share listened from {@link ListeningProgress}; no book, and state 0, when nothing is loaded or the user does
     * not show it; "left" when no screen is in front and nothing plays. Returns the percent it told ({@link #percent}).
     */
    private int publish() {
        boolean left = !here && !playing;
        int percent = percent();
        if (!Books.web(book) || num(LISTENING, 1) == 0) { // a local file is no book a friend can open
            status(Status.IDLE, left, new byte[6], 0, null);
            return percent;
        }
        String key = Books.key(book);
        status(playing ? Status.PLAYING : percent >= 100 ? Status.FINISHED : Status.PAUSED, left,
                Card.ref(Card.BOOK, key), Books.pos(percent), Books.card(key, MediaPlayerService.currentBook()));
        return percent;
    }

    /** How far the player's book is listened, as a status tells it: 0…100; -1 unknown, or no book to tell of. */
    private int percent() {
        if (!Books.web(book) || num(LISTENING, 1) == 0) {
            return -1;
        }
        try {
            return ListeningProgress.of(new AudioListDBModel(app), new AudioDBModel(app), book);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** Hands the logic the status to publish, as of now, at the player's speed; {@code card}: its book's, if known. */
    private void status(int state, boolean left, byte[] ref, int pos, @Nullable Card card) {
        sync.status(new Status(state, Books.speed(BookPresenter.getSpeed()), left, ref, pos, 0,
                Collections.<Field>emptyList()), System.currentTimeMillis() / 1000, card);
    }

    // ---- actions ----

    void add(String nick, String code, String greeting, Consumer<Friends.Added> callback) {
        Friends.Added result = Friends.Added.NOT_FOUND;
        if (sync != null) {
            try {
                result = Friends.Added.valueOf(sync.add(online() ? relay : OFFLINE, nick, code, greeting).name());
            } catch (IOException e) {
                queue(nick, code, greeting);
                result = Friends.Added.QUEUED;
            } catch (RuntimeException e) {
                Log.w(TAG, "add", e); // the caller hears of it all the same: its button waits for the answer
            }
            changed();
            wake(0);
        }
        Friends.Added added = result;
        main.post(() -> callback.accept(added));
    }

    /** An add that found no connection: kept, and tried after the next round that reached the store. */
    private void queue(String nick, String code, String greeting) {
        Map<String, String[]> adds = lines(ADDS);
        adds.put(code.trim(), new String[] {code.trim(), nick.trim(), greeting.trim(),
                Long.toString(System.currentTimeMillis())});
        lines(ADDS, adds.values());
    }

    /** Pure: "a TAB b …" lines by their first field; a line of one field is none. */
    static Map<String, String[]> lines(byte[] v) {
        Map<String, String[]> out = new LinkedHashMap<>();
        for (String line : v == null ? new String[0] : new String(v, StandardCharsets.UTF_8).split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length > 1 && !f[0].isEmpty()) {
                out.put(f[0], f);
            }
        }
        return out;
    }

    private Map<String, String[]> lines(String key) {
        return lines(db.value(key));
    }

    private void lines(String key, Collection<String[]> lines) {
        StringBuilder s = new StringBuilder();
        for (String[] f : lines) {
            for (int i = 0; i < f.length; i++) {
                s.append(i == 0 ? "" : "\t").append(f[i].replace('\t', ' ').replace('\n', ' '));
            }
            s.append('\n');
        }
        db.value(key, s.length() == 0 ? null : s.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The adds that waited for a connection, tried again: each one's outcome is kept for the screens
     * ({@link Friends#addOutcomes}), and it leaves the queue; one the store could not be asked for stays.
     */
    private void queued() throws IOException {
        Map<String, String[]> adds = lines(ADDS);
        if (adds.isEmpty()) {
            return;
        }
        Map<String, String[]> done = lines(ADDED);
        try {
            for (String[] f : new ArrayList<>(adds.values())) {
                Sync.Added a = sync.add(relay, f[1], f[0], f.length > 2 ? f[2] : "");
                adds.remove(f[0]);
                done.remove(f[0]);
                done.put(f[0], new String[] {f[0], f[1], a.name(), Long.toString(System.currentTimeMillis())});
            }
        } finally {
            lines(ADDS, adds.values());
            List<String[]> kept = new ArrayList<>(done.values());
            lines(ADDED, kept.subList(Math.max(0, kept.size() - ADDS_KEPT), kept.size()));
            changed();
        }
        wake(0);
    }

    private static long parse(String n) {
        try {
            return Long.parseLong(n);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** The outcome of the add of {@code code} was shown. */
    void dismissAdd(String code) {
        if (db != null) {
            Map<String, String[]> done = lines(ADDED);
            if (done.remove(code.trim()) != null) {
                lines(ADDED, done.values());
                changed();
            }
        }
    }

    // ---- the chats ----

    void send(String id, String text) {
        act(s -> s.send(Books.bytes(id), text));
    }

    /** A book's card from {@code book} when it is that book, else as cached; the ref alone otherwise. */
    void recommend(String id, String url, @Nullable com.fanok.audiobooks.pojo.BookPOJO book, String note) {
        if (sync == null || url == null || url.trim().isEmpty()) {
            return;
        }
        String key = Books.key(url);
        byte[] ref = Card.ref(Card.BOOK, key);
        Card card = Books.card(key, book);
        if (card == null) {
            byte[] raw = db.card(ref);
            try {
                card = raw == null ? null : Card.parse(raw);
            } catch (TrException e) {
                card = null;
            }
        }
        Card c = card;
        act(s -> s.recommend(Books.bytes(id), ref, c, note));
    }

    /** A reaction to a message of the chat: theirs or mine, by its number. */
    void react(String id, long message, String emoji) {
        Msg.Row r = db == null ? null : db.message(message);
        if (r != null && Arrays.equals(r.pk, Books.bytes(id)) && r.n != 0) {
            act(s -> s.react(r.pk, r.mine ? Msg.MINE : Msg.YOURS, r.n, null, emoji));
        }
    }

    void reactToBook(String id, String ref, String emoji) {
        act(s -> s.react(Books.bytes(id), Msg.YOUR_BOOK, 0, Books.bytes(ref), emoji));
    }

    /** The snapshot holds the chat with {@code id}, {@code pages} pages of it. */
    void chat(String id, int pages) {
        if (sync != null && (!id.equals(chatShown) || pages > chatPages)) {
            chatShown = id;
            chatPages = Math.max(1, pages);
            changed();
        }
    }

    void chatVisible(@Nullable String id) {
        chatOn = id;
        if (id != null && sync != null) {
            Alerts.cancelChat(app, id); // opened: its notification goes
            chat(id, id.equals(chatShown) ? chatPages : 1);
            if (running) {
                wake(0);
            }
        }
    }

    /** Their messages up to row {@code upTo} (the newest shown) are read; one that came since stays unread. */
    void markRead(String id, long upTo) {
        if (db != null) {
            boolean any = db.read(Books.bytes(id), upTo) > 0;
            List<Msg.Row> left = db.unreadRows(Books.bytes(id), 1);
            if (sync != null && Notices.redraw(upTo, left.isEmpty() ? 0 : left.get(left.size() - 1).id)) {
                chatNotice(id, false); // newer ones came after what was read: drawn again, quietly
            } else {
                Alerts.cancelChat(app, id);
            }
            if (any) { // a scroll over what was read already changes nothing to show
                changed();
            }
        }
    }

    void clearChat(String id) {
        act(s -> s.forget(Books.bytes(id), -1));
        Alerts.cancelChat(app, id);
    }

    /** Message {@code message} goes: a text with all its parts. */
    void deleteLocal(String id, long message) {
        Msg.Row first = db == null ? null : db.message(message);
        if (first == null || !Arrays.equals(first.pk, Books.bytes(id))) {
            return;
        }
        List<Long> rows = new ArrayList<>();
        if (first.kind == Msg.PART || first.kind == Msg.TEXT) {
            for (Msg.Row r : db.after(first.pk, first.mine, first.id, Msg.PARTS + 1)) {
                rows.add(r.id);
                if (r.kind != Msg.PART) {
                    break;
                }
            }
        } else {
            rows.add(first.id);
        }
        act(s -> {
            for (long r : rows) {
                s.forget(first.pk, r);
            }
        });
    }

    void draft(String id, String text) {
        if (db != null && sync != null) {
            byte[] pk = Books.bytes(id);
            String was = db.drafts().get(Books.hex(pk)); // in order with the drafts kept before: a chat left as it was
            if (!text.equals(was == null ? "" : was)) {
                db.draft(pk, text);
                changed();
            }
        }
    }

    void search(String prefix, Consumer<List<Friends.Person>> callback) {
        List<Friends.Person> out = null;
        if (sync != null && online()) {
            try {
                List<Friends.Person> found = new ArrayList<>();
                long now = sync.now();
                for (Identity id : sync.search(relay, prefix)) {
                    Peer p = db.peer(id.pk);
                    found.add(person(p == null ? new Peer(id.pk) : p, id, now));
                }
                out = found;
            } catch (IOException | RuntimeException e) { // the caller hears of it all the same
                Log.i(TAG, "search: " + e);
            }
        }
        List<Friends.Person> result = out;
        main.post(() -> callback.accept(result));
    }

    void takeOver() {
        act(s -> {
            s.takeOver();
            beat.soon(what(), SystemClock.elapsedRealtime()); // this install says what is true at once
        });
    }

    /** «Показывать всем, что я слушаю»: in effect while «Показывать, что я слушаю» is on; said at once. */
    void openly(boolean on) {
        act(s -> {
            put(OPEN, on ? 1 : 0);
            s.open(on && num(LISTENING, 1) != 0);
            beat.soon(what(), SystemClock.elapsedRealtime());
        });
    }

    /** «Сейчас в сети» on screen: the open network read on a metered network too, a round at once. */
    void around(boolean on) {
        if (sync != null) {
            sync.around(on);
            if (on && running) {
                wake(0);
            }
        }
    }

    void listening(boolean show) {
        act(s -> {
            s.open(num(OPEN, 0) != 0 && show);
            put(LISTENING, show ? 1 : 0);
            beat.soon(what(), SystemClock.elapsedRealtime());
        });
    }

    /** «Использовать DHT»: whether my record goes into the DHT and friends' records are read from it. */
    void dht(boolean on) {
        act(s -> put(DHT, on ? 1 : 0));
    }

    void shared(int list, boolean on) {
        if (list >= 0 && list < Shelf.LISTS) {
            act(s -> {
                int shares = (int) num(SHARES, 15);
                put(SHARES, on ? shares | 1 << list : shares & ~(1 << list));
            });
        }
    }

    /** The card a screen may show for {@code ref}: resolved before, else null. Any thread. */
    @Nullable
    Card card(String ref) {
        return cards.get(ref);
    }

    /**
     * The screens want the cards of {@code refs}: added to what waits, looked at once on the module's thread however
     * often this is called meanwhile. Any thread.
     */
    void resolve(List<String> refs) {
        synchronized (asked) {
            asked.addAll(refs);
            if (looking) {
                return;
            }
            looking = true;
        }
        post(this::look);
    }

    /**
     * The cards asked for: from the database, else fetched (a ref the store lacks is not asked again for 10 min);
     * the screens hear only when at least one card came.
     */
    private void look() {
        List<String> refs;
        synchronized (asked) {
            refs = new ArrayList<>(asked);
            asked.clear();
            looking = false;
        }
        if (sync == null) {
            return;
        }
        int came = 0;
        List<byte[]> missing = new ArrayList<>();
        for (String ref : refs) {
            if (cards.get(ref) == null) {
                if (load(ref)) {
                    came++;
                } else {
                    missing.add(Books.bytes(ref));
                }
            }
        }
        try {
            if (!missing.isEmpty() && online() && sync.fetch(relay, missing) > 0) {
                for (byte[] ref : missing) {
                    came += load(Books.hex(ref)) ? 1 : 0;
                }
            }
        } catch (IOException e) {
            Log.i(TAG, "cards: " + e);
        }
        for (byte[] ref : missing) { // what is still missing the window is asked for, when it is read
            if (cards.get(Books.hex(ref)) == null && unresolved.size() < CARDS) {
                unresolved.add(Books.hex(ref));
            }
        }
        if (came > 0) {
            changed();
        }
    }

    /** Puts the cached card of {@code ref} where the screens read it; whether there is one. */
    private boolean load(String ref) {
        byte[] raw = ref.length() == 12 ? db.card(Books.bytes(ref)) : null;
        try {
            if (raw != null) {
                cards.put(ref, Card.parse(raw));
            }
            return raw != null;
        } catch (TrException e) {
            return false;
        }
    }

    /** A user's action on the logic: done here, shown, and the store told at once. */
    void act(Consumer<Sync> action) {
        if (sync != null) {
            action.accept(sync);
            changed();
            wake(0);
        }
    }

    /**
     * A request declined ({@code expected} INCOMING), mine taken back (OUTGOING) or a friend removed (FRIEND), only
     * while {@code id} still relates to me as {@code expected}: checked here, on the module's thread, with the change
     * itself. A screen's «Отменить» runs out on a snapshot that may be older: a request accepted meanwhile is a
     * friend, and stays one.
     */
    void end(String id, Friends.Relation expected) {
        byte[] pk = Books.bytes(id);
        Peer p = sync == null ? null : db.peer(pk);
        if (p == null || expected == Friends.Relation.NONE || relation(p.relation()) != expected.ordinal()) {
            return;
        }
        act(s -> {
            if (expected == Friends.Relation.INCOMING) {
                s.decline(pk);
            } else {
                s.remove(pk);
            }
        });
    }

    /** Off: "left" is published once, then nothing goes out and nothing is scheduled; on: as after a start. */
    void enabled(boolean on) {
        if (sync == null || on == running) {
            return;
        }
        put(ENABLED, on ? 1 : 0);
        if (on) {
            off().delete();
            resume();
            beat.soon(what(), SystemClock.elapsedRealtime()); // friends saw "left": what is true goes at once
            wake(0);
        } else {
            status(Status.IDLE, true, new byte[6], 0, null);
            try {
                if (online()) {
                    sync.round(relay, metered());
                }
            } catch (IOException e) {
                Log.i(TAG, "left: " + e);
            }
            running = false;
            polling(false);
            if (next != null) {
                next.cancel(false);
                next = null;
            }
            unfollow();
            try {
                off().createNewFile();
            } catch (IOException e) {
                Log.w(TAG, "off marker", e);
            }
        }
        changed();
    }

    void visible(boolean on) {
        visible = on;
        if (on && open(true) && running) {
            wake(0);
        }
    }

    // ---- what the screens read ----

    private void changed() {
        try {
            state = build();
        } catch (RuntimeException e) {
            Log.w(TAG, "no snapshot", e);
        }
        if (posted.compareAndSet(false, true)) {
            main.post(() -> {
                posted.set(false);
                for (Runnable l : listeners) {
                    try {
                        l.run();
                    } catch (RuntimeException e) {
                        Log.w(TAG, "listener failed", e); // one screen's failure is not the others'
                    }
                }
            });
        }
    }

    private Friends.State build() {
        if (sync == null) {
            return Friends.State.NONE;
        }
        Friends.Phase phase = db.value(Sync.POW) == null ? Friends.Phase.CREATING
                : sync.registered() ? Friends.Phase.READY : Friends.Phase.REGISTERING;
        Friends.Profile me = new Friends.Profile(sync.nick(), Feed.tag(keys.pk),
                AddCode.of(keys.pk, keys.codeSecret(sync.code())).toString(), phase, sync.passive(), running,
                num(LISTENING, 1) != 0, (int) num(SHARES, 15), Boolean.TRUE.equals(sync.mirrored()),
                num(DHT, 1) != 0, num(OPEN, 0) != 0);
        List<Friends.Person> people = new ArrayList<>();
        List<Peer> friends = new ArrayList<>();
        Map<String, Peer> peers = new HashMap<>();
        long now = sync.now();
        for (Peer p : db.peers()) {
            peers.put(Books.hex(p.pk), p);
            Identity id = p.relation() == Peer.NONE ? null : db.identity(p.pk);
            if (id != null) {
                people.add(person(p, id, now));
                if (p.relation() == Peer.FRIEND) {
                    friends.add(p);
                }
            }
        }
        // requests to answer, then friends (online first, the most recently heard next), then my requests
        Collections.sort(people, (a, b) -> a.relation != b.relation ? rank(a.relation) - rank(b.relation)
                : a.online != b.online ? a.online ? -1 : 1 : Long.compare(b.lastSeen, a.lastSeen));
        if (db.shelvesVersion != shelvesRead) {
            shelvesRead = db.shelvesVersion;
            shelves = Collections.unmodifiableMap(db.shelves());
        }
        long wall = System.currentTimeMillis();
        Set<String> mine = library == null ? Collections.<String>emptySet() : library.refs;
        Map<String, String> names = new HashMap<>(); // by key in hex: my people's, then the open listeners'
        Map<String, Friends.Relation> relations = new HashMap<>();
        StringBuilder from = new StringBuilder().append(shelvesRead) // what the feed is made of
                .append(library == null ? 0 : library.hash).append(wall / DAY_MS);
        for (Friends.Person p : people) {
            names.put(p.id, p.name);
            relations.put(p.id, p.relation);
            from.append('|').append(p.id).append(p.name).append(p.relation).append(p.lastSeen).append(p.listening)
                    .append(p.percent);
        }
        if (!from.toString().equals(feedFrom)) {
            feedFrom = from.toString();
            feed = feed(friends, names, mine, wall);
        }
        byte[] route = db.value(ROUTE);
        List<Friends.Reach> reach = relay.reach();
        reach.add(window.reach(network));
        reach.add(num(DHT, 1) == 0 ? new Friends.Reach(Friends.Reach.Kind.DHT, DhtClient.LABEL, Friends.Reach.State.OFF,
                -1, 0, -1, -1) : dht.reach(network, metered()));
        for (int i = 0; i < reach.size() && !checking; i++) {
            reach.set(i, unchecked(reach.get(i), unchecked, checkedFrom));
        }
        Map<String, TrObject> publics = Feed.shown(db.publics(), Books.hex(keys.pk), wall);
        for (String pk : publics.keySet()) {
            if (!names.containsKey(pk)) {
                Identity id = db.identity(Books.bytes(pk));
                Peer p = db.peer(Books.bytes(pk));
                names.put(pk, p != null && !p.alias.isEmpty() ? p.alias : id == null ? "" : id.nick);
                relations.put(pk, Friends.Relation.values()[relation(p == null ? Peer.NONE : p.relation())]);
            }
        }
        List<Friends.Around> around = Feed.around(publics, names, relations, Books.hex(keys.pk), mine, wall);
        // the participants who are no friends: of them only the name and the minute of their last status are known
        List<Friends.Person> members = new ArrayList<>();
        // one more than is shown tells that there are more; room for the friends, me and the project
        for (Db.Member m : db.members(Friends.MEMBERS + friends.size() + 3)) {
            Peer p = peers.get(Books.hex(m.id.pk));
            long at = m.ver == 0 ? 0 : TrObject.EPOCH + m.ver * 60;
            if (members.size() > Friends.MEMBERS) {
                break;
            }
            if (!Arrays.equals(m.id.pk, keys.pk) && !Arrays.equals(m.id.pk, Project.key())
                    && (p == null || p.relation() != Peer.FRIEND)) {
                members.add(new Friends.Person(Books.hex(m.id.pk), p != null && !p.alias.isEmpty() ? p.alias : m.id.nick,
                        Feed.tag(m.id.pk), Friends.Relation.values()[relation(p == null ? Peer.NONE : p.relation())],
                        at != 0 && now - at < Feed.ONLINE_S, at * 1000, Friends.Listening.NONE, null, -1,
                        p != null && coded(p, m.id)));
            }
        }
        Friends.State out = new Friends.State(me, people, new Friends.Net(num(SYNCED, 0),
                route == null ? null : new String(route, StandardCharsets.UTF_8), num(MEMBERS, -1), num(ONLINE, -1),
                sync.unpublished(), num(REACHED, 0) != 0, num(TRIED, 0), reach, checking, num(CHECKED, 0),
                !unchecked.isEmpty(), around.size()), shelves, feed, Feed.fresh(feed, feedMet, num(SEEN_FEED, 0), wall),
                around, members);
        chats(out, friends, now);
        return out;
    }

    /** The chats into the snapshot: each friend's, the one on screen, and the adds tried again. */
    private void chats(Friends.State out, List<Peer> friends, long now) {
        Map<String, Integer> unread = db.unread();
        Map<String, String> drafts = db.drafts();
        Map<String, Friends.Dialog> dialogs = new HashMap<>();
        int total = 0;
        for (Peer p : friends) {
            String id = Books.hex(p.pk);
            List<Friends.Message> last = Chats.messages(db.page(p.pk, 2 * Msg.PARTS + 4));
            Integer n = unread.get(id);
            total += n == null ? 0 : n;
            boolean old = (sync.features(p.pk) & Msg.FEATURE) == 0 && p.statusVer != 0 && now - p.at < OLD_APP_S;
            String draft = drafts.get(id);
            dialogs.put(id, new Friends.Dialog(id, n == null ? 0 : n, last.isEmpty() ? null : last.get(last.size() - 1),
                    draft == null ? "" : draft, old));
        }
        out.dialogs = Collections.unmodifiableMap(dialogs);
        out.unread = total;
        if (chatShown != null) {
            List<Msg.Row> rows = db.page(Books.bytes(chatShown), chatPages * Friends.PAGE);
            out.chat = new Friends.ChatView(chatShown, chatPages, Chats.messages(rows),
                    rows.size() >= chatPages * Friends.PAGE);
        }
        out.adds = Collections.unmodifiableList(adds());
        out.held = sync.chatHeld();
    }

    /** The adds that waited for a connection: those still waiting, then how the others ended, the newest first. */
    private List<Friends.AddOutcome> adds() {
        List<Friends.AddOutcome> adds = new ArrayList<>();
        for (String[] f : lines(ADDS).values()) { // still waiting for a connection
            adds.add(new Friends.AddOutcome(f[1], f[0], Friends.Added.QUEUED, f.length > 3 ? parse(f[3]) : 0));
        }
        for (String[] f : lines(ADDED).values()) {
            try {
                adds.add(0, new Friends.AddOutcome(f[1], f[0], Friends.Added.valueOf(f[2]), Long.parseLong(f[3])));
            } catch (RuntimeException e) {
                // a damaged line is none
            }
        }
        return adds;
    }

    // ---- the notifications ----

    /**
     * After a round (and a notification's action): what is new against the marks ({@link Notices}) is posted, the
     * marks kept, and what no longer holds taken off ({@link Alerts#reconcile}). Never breaks the round.
     */
    private void notices() {
        if (sync == null) {
            return;
        }
        try {
            boolean first = db.value(NOTE_MSG) == null; // the first run of 8.7 (or a new member): only the marks
            long wall = System.currentTimeMillis();
            long msgMark = num(NOTE_MSG, 0), addMark = num(NOTE_ADD, 0);
            List<Notices.Seen> people = new ArrayList<>();
            Map<String, String> names = new HashMap<>();
            List<String> incoming = new ArrayList<>();
            for (Peer p : db.peers()) {
                Identity id = p.relation() == Peer.NONE ? null : db.identity(p.pk);
                String hex = Books.hex(p.pk);
                if (id == null) {
                    continue;
                }
                names.put(hex, p.alias.isEmpty() ? id.nick : p.alias);
                if (p.relation() == Peer.INCOMING) {
                    incoming.add(hex);
                }
                boolean book = p.statusVer != 0 && !Arrays.equals(p.book, new byte[6]);
                people.add(new Notices.Seen(hex, p.relation(), p.inVer, book ? Books.hex(p.book) : "",
                        book && p.state == Status.PLAYING && !p.left, p.at * 1000));
            }
            Notices.Result r = notices.decide(first, people, db.notes(), first
                    ? Collections.<Notices.Incoming>emptyList() : db.incoming(msgMark, 500), msgMark,
                    first ? db.lastRow() : 0, adds(), addMark, chatOn, requestsOn, notifyListening, wall);
            db.atomically(() -> {
                for (Map.Entry<String, Notices.Mark> m : r.marks.entrySet()) {
                    db.note(Books.bytes(m.getKey()), m.getValue());
                }
                if (first || r.msg != msgMark) { // written once they move: a round mostly leaves them
                    put(NOTE_MSG, r.msg);
                }
                if (first || r.add != addMark) {
                    put(NOTE_ADD, r.add);
                }
            });
            Alerts.reconcile(app, incoming, db.unreadChats());
            if (requestsOn) {
                Alerts.cancelRequests(app);
            }
            for (Notices.Notice n : r.post) {
                String name = names.get(n.id);
                switch (n.kind) {
                    case REQUEST:
                        Alerts.request(app, n.id, name == null ? "" : name, sync.greeting(Books.bytes(n.id)));
                        break;
                    case FRIEND:
                        Alerts.friend(app, n.id, name == null ? "" : name);
                        break;
                    case MESSAGE:
                        chatNotice(n.id, n.alert);
                        break;
                    case LISTENING:
                        Peer p = db.peer(Books.bytes(n.id));
                        Friends.Book b = p == null ? null : Friends.book(cardOf(p.book));
                        Alerts.listening(app, n.id, name == null ? "" : name, b == null ? null : b.title);
                        break;
                    default:
                        Alerts.addFailed(app, n.add);
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "notices", e);
        }
    }

    /** The chat with {@code id}'s notification drawn anew from its unread rows (none: it goes). */
    private void chatNotice(String id, boolean alert) {
        byte[] pk = Books.bytes(id);
        Peer p = db.peer(pk);
        Identity who = db.identity(pk);
        if (p == null || who == null || p.relation() != Peer.FRIEND) {
            Alerts.cancelChat(app, id);
            return;
        }
        List<Msg.Row> rows = db.unreadRows(pk, 4 * Msg.PARTS + 20);
        List<Alerts.Line> lines = Alerts.lines(app, rows, ref -> Friends.book(cardOf(Books.bytes(ref))));
        long upTo = rows.isEmpty() ? 0 : rows.get(rows.size() - 1).id; // the newest shown: no further is read
        Alerts.chat(app, id, p.alias.isEmpty() ? who.nick : p.alias, lines, upTo, alert, !sync.passive());
    }

    @Nullable
    private Card cardOf(byte[] ref) {
        byte[] raw = ref == null || ref.length != 6 ? null : db.card(ref);
        try {
            return raw == null ? null : Card.parse(raw);
        } catch (TrException e) {
            return null;
        }
    }

    void requestsVisible(boolean on) {
        requestsOn = on;
        if (on && db != null) {
            Alerts.cancelRequests(app);
        }
    }

    void notifyListening(boolean on) {
        if (db != null) {
            put(NOTIFY_LISTENING, on ? 1 : 0);
            notifyListening = on;
            if (on) {
                Alerts.channel(app, Alerts.CH_LISTENING); // the quiet channel exists only once it is wanted
            }
            changed();
        }
    }

    /**
     * A notification's button: the state checked again, the action written here at once, then one round; {@code
     * done} (main thread) once it is over, the notifications drawn anew from the database first.
     */
    void fromNotification(String action, String id, String text, long upTo, Runnable done) {
        try {
            byte[] pk = Books.bytes(id);
            Peer p = sync == null ? null : db.peer(pk);
            int relation = p == null ? Peer.NONE : p.relation();
            if (Alerts.ACTION_ACCEPT.equals(action) && relation == Peer.INCOMING) {
                act(s -> s.befriend(pk));
            } else if (Alerts.ACTION_DECLINE.equals(action)) {
                end(id, Friends.Relation.INCOMING);
            } else if (Alerts.ACTION_READ.equals(action) && db != null) {
                markRead(id, upTo);
            } else if (Alerts.ACTION_REPLY.equals(action) && relation == Peer.FRIEND && !text.isEmpty()
                    && sync.send(pk, text)) {
                db.read(pk, upTo); // answered: what it showed is read
                changed();
                wake(0);
            }
            notices(); // an answered request's notification goes at once
            if (sync != null && Alerts.ACTION_REPLY.equals(action)) {
                chatNotice(id, false); // the reply's spinner ends: drawn anew, or gone when all is read
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "notification action", e);
        }
        post(() -> { // after the round just asked for (scheduled before this), or at once when none was
            notices();
            main.post(done);
        });
    }

    /**
     * «Что слушают друзья» ({@link Feed#events}): the lists' part read with one bounded query, the first sights kept.
     * Cards are attached by the getter.
     */
    private List<Friends.Event> feed(List<Peer> friends, Map<String, String> names, Set<String> mine, long wall) {
        Map<String, Long> known = db.met();
        Map<String, Long> met = new HashMap<>(known);
        List<Friends.Event> out = Feed.events(friends, db.feed(Feed.FEED, Feed.caps()), names, met, mine, wall);
        Map<String, Long> first = new HashMap<>(met);
        first.keySet().removeAll(known.keySet());
        if (!first.isEmpty()) {
            db.met(first);
        }
        feedMet = met;
        return out;
    }

    /** The feed was shown: what is in it is not fresh any more. */
    void seenFeed() {
        if (db != null) {
            put(SEEN_FEED, System.currentTimeMillis());
            changed();
        }
    }

    private Friends.Person person(Peer p, Identity id, long now) {
        boolean heard = p.statusVer != 0;
        boolean book = heard && !Arrays.equals(p.book, new byte[6]);
        Friends.Book card = null;
        byte[] raw = book ? db.card(p.book) : null;
        if (raw != null) {
            try {
                card = Friends.book(Card.parse(raw));
            } catch (TrException e) {
                // a card is framed before it is stored
            }
        }
        Friends.Listening listening = !heard ? Friends.Listening.NONE : Friends.Listening.values()[p.state];
        return new Friends.Person(Books.hex(p.pk), p.alias.isEmpty() ? id.nick : p.alias, Feed.tag(p.pk),
                Friends.Relation.values()[relation(p.relation())], heard && !p.left && now - p.at < Feed.ONLINE_S,
                heard ? p.at * 1000 : 0, listening, card, book ? Books.percent(p.pos) : -1, coded(p, id),
                p.relation() == Peer.INCOMING ? sync.greeting(p.pk) : "");
    }

    /**
     * Whether my pending request to {@code p} carries their add code: the one still to be sealed, else what my LINK
     * to them says (sealing it empties {@link Peer#code}).
     */
    private boolean coded(Peer p, Identity id) {
        if (p.relation() != Peer.OUTGOING || p.code != 0) {
            return p.relation() == Peer.OUTGOING;
        }
        TrObject mine = db.object(TrObject.stream(keys.pk, Link.TYPE, TrObject.shortId(p.pk)));
        try {
            return mine != null && Link.sent(mine, keys, id).code != 0;
        } catch (TrException | RuntimeException e) {
            return false; // not a link of mine to them that opens
        }
    }

    /** Peer's relation as {@link Friends.Relation}'s ordinal. */
    private static int relation(int peer) {
        return peer == Peer.FRIEND ? 1 : peer == Peer.INCOMING ? 2 : peer == Peer.OUTGOING ? 3 : 0;
    }

    private static int rank(Friends.Relation r) {
        return r == Friends.Relation.INCOMING ? 0 : r == Friends.Relation.FRIEND ? 1 : 2;
    }

    // ---- the device ----

    /**
     * The network key of ANDROID.md 7.3 ({@code m:<mcc-mnc>}; {@code w:} and a hash of the IPv4 gateway and prefix, so
     * a guest Wi-Fi is not home; {@code v} for a VPN); null offline.
     */
    @Nullable
    private String network() {
        ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
        Network n = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
        if (caps == null) {
            return null;
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return "v";
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            try {
                TelephonyManager tm = app.getSystemService(TelephonyManager.class);
                return "m:" + (tm == null ? "" : tm.getNetworkOperator());
            } catch (RuntimeException e) {
                return "m:";
            }
        }
        StringBuilder lan = new StringBuilder();
        LinkProperties lp = cm.getLinkProperties(n);
        if (lp != null) {
            for (RouteInfo r : lp.getRoutes()) {
                if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) {
                    lan.append(r.getGateway().getHostAddress());
                }
            }
            for (LinkAddress a : lp.getLinkAddresses()) {
                if (a.getAddress() instanceof Inet4Address) {
                    lan.append('/').append(a.getPrefixLength());
                }
            }
        }
        return "w:" + Integer.toHexString(lan.toString().hashCode());
    }

    /** Whether the module may go out now: switched on and a network there; the relay told which one. */
    private boolean online() {
        String net = running ? network() : null;
        if (net != null) {
            relay.network(net);
            network = net;
        }
        return net != null;
    }

    /** The user is there for the presence heartbeat: the app in front, or a book playing that may use the network. */
    private boolean present() {
        return here || playing && !thrifty();
    }

    /** In the background, Data Saver or battery saver holds periodic traffic back. */
    private boolean thrifty() {
        return !front && saver();
    }

    /** Data Saver or battery saver is on. */
    private boolean saver() {
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            PowerManager pm = app.getSystemService(PowerManager.class);
            return cm != null && cm.getRestrictBackgroundStatus()
                    == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED || pm != null && pm.isPowerSaveMode();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The DHT's gate (ANDROID.md 9.5): the user there ({@code active}), an unmetered network, no saver on. */
    private boolean gate(boolean active) {
        return DhtClient.gate(active, !metered(), saver());
    }

    /** Whether the DHT may be used on this network: switched on, and not found closed here within the day. */
    private boolean dhtOpen() {
        return num(DHT, 1) != 0 && !dht.closed(network);
    }

    /** Whether Yandex may be used here (ANDROID.md 7.6): the region known, not Ukraine, no Ukrainian SIM or network. */
    private boolean yandex() {
        RegionCheck.Result r = AppRegion.last(app);
        String sim = "";
        String net = "";
        try {
            TelephonyManager tm = app.getSystemService(TelephonyManager.class);
            if (tm != null) {
                sim = tm.getSimCountryIso();
                net = tm.getNetworkCountryIso();
            }
        } catch (RuntimeException e) {
            // no telephony: unknown, no reason to refuse by itself
        }
        return DiskWindow.allowed(r == null || r.source == RegionCheck.Source.NONE ? null : r.region, sim, net);
    }

    private boolean metered() {
        ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
        return cm == null || cm.isActiveNetworkMetered();
    }

    private long num(String key, long otherwise) {
        byte[] v = db == null ? null : db.value(key);
        return v == null || v.length != 8 ? otherwise : ByteBuffer.wrap(v).getLong();
    }

    private void put(String key, long value) {
        db.value(key, ByteBuffer.allocate(8).putLong(value).array());
    }

    /**
     * The app comes to the front or goes to the background, with the player's state at that moment; a recreated
     * screen is neither (as in the cloud sync's own follower, which this module may not share).
     */
    private final class Foreground implements Application.ActivityLifecycleCallbacks {
        private int started;
        private boolean recreating;

        @Override
        public void onActivityStarted(@NonNull Activity activity) {
            if (started++ == 0 && !recreating) {
                front(true);
            }
            recreating = false;
        }

        @Override
        public void onActivityStopped(@NonNull Activity activity) {
            recreating = activity.isChangingConfigurations();
            if (--started == 0 && !recreating) {
                front(false);
            }
        }

        private void front(boolean in) {
            front = in;
            if (running) {
                boolean playing = MediaPlayerService.isPlay();
                String book = MediaPlayerService.currentBookUrl();
                post(() -> {
                    saw(playing, book, in);
                    polling(in);
                    wake(0); // in front: what is new; to the background: my lists as they are now
                });
            }
        }

        @Override
        public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {
        }

        @Override
        public void onActivityResumed(@NonNull Activity activity) {
        }

        @Override
        public void onActivityPaused(@NonNull Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) {
        }

        @Override
        public void onActivityDestroyed(@NonNull Activity activity) {
        }
    }
}
