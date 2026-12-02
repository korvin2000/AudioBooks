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
    private static final long POLL_MS = 30_000, INFO_MS = 15 * 60_000, ONLINE_S = 25 * 60,
            DAY_MS = 24 * 3600_000L, PROBE_MS = 20_000, CHECK_MS = 40_000, CHECK_EVERY_MS = 60_000;
    /** An item of the feed counts as unread only when it happened within these days ({@link #fresh}). */
    private static final int FRESH_DAYS = 3;
    /** The module's own settings beside the protocol's; SHARES: bit {@code 1 << list} for each list shown. */
    private static final String ENABLED = "enabled", LISTENING = "listening", SYNCED = "synced", ROUTE = "route",
            MEMBERS = "members", ONLINE = "online", ADDS = "adds", TRIED = "tried", REACHED = "reached",
            TIDIED = "tidied", SHARES = "shares", DHT = "dht", CHECKED = "checked", SEEN_FEED = "seen_feed",
            OPEN = "open";
    private static final int FEED = 300, CARDS = 2000, FAVORITES_A_DAY = 3, AROUND = 200;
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
    /** The network last probed on, and when (elapsedRealtime); when «Проверить связь» last started, whether it runs. */
    private String probedOn = "";
    private long probedAt;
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
        saw(playing, book, here);
        if (here || visible || playing) {
            wake(0);
        }
    }

    private File off() {
        return new File(app.getNoBackupFilesDir(), OFF);
    }

    void join(String nick) {
        if (sync != null || nick.trim().isEmpty()) {
            return;
        }
        try {
            db = db == null ? new Db(app) : db;
            Me me = Me.open(app);
            me.commit(); // the number first: an identity older than it would read as restored
            keys = Me.create(db, nick);
            put(ENABLED, 1);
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
                publish();
                beat.published(what(), now, rhythm().beat(playing));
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
                        bridge(stop);
                    } catch (IOException e) {
                        failed = e;
                        route = fallback(stop);
                    }
                    roundCalls = relay.calls - calls;
                    caughtUp = failed == null && sync.caughtUp();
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
                settle(route);
            }
        } catch (IOException e) {
            Log.i(TAG, "round: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            changed();
            plan();
        }
    }

    /** A round ended: through {@code route}, or (null) through none. */
    private void settle(@Nullable String route) {
        if (route != null) {
            put(SYNCED, System.currentTimeMillis());
            db.value(ROUTE, route.getBytes(StandardCharsets.UTF_8));
        }
        put(TRIED, System.currentTimeMillis());
        put(REACHED, route != null ? 1 : 0);
    }

    /** The steps of «Проверить связь», in order. */
    enum Check { ROUND, ROUTES, WINDOW, DHT }

    /** Pure: «Проверить связь» runs at most once a minute ({@code last}: when it last started, 0 never). */
    static boolean checkDue(long now, long last) {
        return last == 0 || now - last >= CHECK_EVERY_MS;
    }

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
        if (sync == null || !running || !checkDue(now, checkStarted)) {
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
                        settle(route);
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
        long delay = rhythm().round(visible, front, playing && !thrifty(), caughtUp, roundCalls);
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

    /** The user is there for the presence heartbeat: the app in front, or a book playing that may use the network. */
    private boolean present() {
        return here || playing && !thrifty();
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

    /**
     * The relay out of reach by every route: its read-only copy on Yandex Disk where allowed (every 5 min at most),
     * else, while the app is active on an unmetered network, the friends' records in the DHT; the route it was.
     */
    @Nullable
    private String fallback(BooleanSupplier stop) {
        long now = SystemClock.elapsedRealtime();
        if (!yandex()) { // asked now, right before the window would be read
            windowOk = false;
        } else if (DiskWindow.due(now, window.readAt)) {
            windowOk = window(now, stop);
            if (windowOk) {
                return DiskWindow.LABEL;
            }
        }
        now = SystemClock.elapsedRealtime(); // the window may have taken its 40 s
        if (stop.getAsBoolean() || num(DHT, 1) == 0 || dht.closed(network)
                || !DhtClient.readDue(true, windowOk, gate(here || playing), now, dht.readAt)) {
            return null;
        }
        return dht.read(sync, friends(), network, now, stop) ? DhtClient.LABEL : null;
    }

    /**
     * Phones as bridges (friends-network.md 5.4): while the relay works, one friend's record, the stalest news, is
     * read from the DHT every 30 minutes, so what only the DHT had goes on to the relay with the next round.
     */
    private void bridge(BooleanSupplier stop) {
        long now = SystemClock.elapsedRealtime();
        if (num(DHT, 1) != 0 && !dht.closed(network) && DhtClient.bridgeDue(gate(front), now, dht.bridgedAt)) {
            dht.bridge(sync, friends(), network, now, stop);
        }
    }

    /** The DHT's gate (ANDROID.md 9.5): the user there ({@code active}), an unmetered network, no saver on. */
    private boolean gate(boolean active) {
        return DhtClient.gate(active, !metered(), saver());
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
        if (num(DHT, 1) == 0 || sync.passive() || db.value(Sync.POW) == null || dht.closed(network)) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!gate(here || playing) || friends().isEmpty()) {
            return; // before the record is built
        }
        if (DhtClient.publishDue(true, Dht.changed(db, keys.pk, Project.key()), now, dht.publishedAt, dht.stored)) {
            dht.publish(network, now);
        }
    }

    /**
     * The probe (stage 4b): on a new network and every 30 minutes while the app is in front, never under a saver,
     * every way to a store not used for 30 minutes is tried once, the window first, and, through the DHT's gate, my
     * own record looked for, so its line says something; 20 s from when it starts.
     */
    private void probe() {
        long now = SystemClock.elapsedRealtime();
        if (!front || saver() || network.equals(probedOn) && now - probedAt < Routes.PROBE_MS) {
            return;
        }
        probedOn = network;
        probedAt = now;
        long until = now + PROBE_MS;
        window.probe(now + PROBE_MS / 2, network); // one listing, then the routes all at once in what is left
        relay.probe(until, false);
        if (num(DHT, 1) != 0 && gate(true) && !dht.closed(network)) {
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
                for (Peer p : db.peers()) {
                    if (p.relation() == Peer.FRIEND) {
                        out.add(TrObject.shortId(p.pk));
                    }
                }
                return out;
            }

            @Override
            public Collection<byte[]> refs() {
                List<byte[]> out = new ArrayList<>();
                for (String ref : unresolved) {
                    out.add(Books.bytes(ref));
                }
                for (Peer p : metered ? Collections.<Peer>emptyList() : db.peers()) {
                    if (p.relation() == Peer.FRIEND && p.statusVer != 0 && !Arrays.equals(p.book, new byte[6])
                            && db.card(p.book) == null) {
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
        beat.saw(what(), SystemClock.elapsedRealtime());
        plan();
    }

    private String what() {
        return (playing ? "playing " : "") + (!here && !playing ? "left " : "") + book;
    }

    /**
     * The status of the player as last handed over: the book by its card's ref (its card goes after the round), the
     * share listened from {@link ListeningProgress}; no book, and state 0, when nothing is loaded or the user does
     * not show it; "left" when no screen is in front and nothing plays.
     */
    private void publish() {
        String url = book;
        boolean left = !here && !playing;
        int speed = Books.speed(BookPresenter.getSpeed());
        List<Field> none = Collections.emptyList();
        long event = System.currentTimeMillis() / 1000;
        if (!Books.web(url) || num(LISTENING, 1) == 0) { // a local file is no book a friend can open
            sync.status(new Status(Status.IDLE, speed, left, new byte[6], 0, 0, none), event, null);
            return;
        }
        String key = Books.key(url);
        int percent;
        try {
            percent = ListeningProgress.of(new AudioListDBModel(app), new AudioDBModel(app), url);
        } catch (RuntimeException e) {
            percent = -1;
        }
        int state = playing ? Status.PLAYING : percent >= 100 ? Status.FINISHED : Status.PAUSED;
        sync.status(new Status(state, speed, left, Card.ref(Card.BOOK, key), Books.pos(percent), 0, none), event,
                Books.card(key, MediaPlayerService.currentBook()));
    }

    // ---- actions ----

    void add(String nick, String code, Consumer<Friends.Added> callback) {
        Friends.Added result = Friends.Added.NOT_FOUND;
        if (sync != null) {
            try {
                result = Friends.Added.valueOf(sync.add(online() ? relay : OFFLINE, nick, code).name());
            } catch (IOException e) {
                queue(nick, code);
                result = Friends.Added.QUEUED;
            }
            changed();
            wake(0);
        }
        Friends.Added added = result;
        main.post(() -> callback.accept(added));
    }

    /** An add that found no connection: kept, and tried after the next round that reached the store. */
    private void queue(String nick, String code) {
        Map<String, String> adds = adds();
        adds.put(code.trim(), nick.trim());
        StringBuilder s = new StringBuilder();
        for (Map.Entry<String, String> e : adds.entrySet()) {
            s.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        db.value(ADDS, s.toString().getBytes(StandardCharsets.UTF_8));
    }

    private Map<String, String> adds() {
        Map<String, String> adds = new LinkedHashMap<>();
        byte[] v = db.value(ADDS);
        for (String line : v == null ? new String[0] : new String(v, StandardCharsets.UTF_8).split("\n")) {
            int tab = line.indexOf('\t');
            if (tab > 0) {
                adds.put(line.substring(0, tab), line.substring(tab + 1));
            }
        }
        return adds;
    }

    private void queued() throws IOException {
        Map<String, String> adds = adds();
        if (adds.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> e : adds.entrySet()) {
            sync.add(relay, e.getValue(), e.getKey()); // whatever it finds: the person shows, or nobody does
        }
        db.value(ADDS, null);
        wake(0);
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
            } catch (IOException e) {
                Log.i(TAG, "search: " + e);
            }
        }
        List<Friends.Person> result = out;
        main.post(() -> callback.accept(result));
    }

    void befriend(String id) {
        act(() -> sync.befriend(Books.bytes(id)));
    }

    void request(String id) {
        act(() -> sync.request(Books.bytes(id)));
    }

    void decline(String id) {
        act(() -> sync.decline(Books.bytes(id)));
    }

    void remove(String id) {
        act(() -> sync.remove(Books.bytes(id)));
    }

    void rename(String id, String alias) {
        act(() -> sync.rename(Books.bytes(id), alias));
    }

    void nick(String nick) {
        act(() -> sync.nick(nick));
    }

    void newCode() {
        act(() -> sync.newCode());
    }

    void takeOver() {
        act(() -> {
            sync.takeOver();
            beat.soon(what(), SystemClock.elapsedRealtime()); // this install says what is true at once
        });
    }

    /** «Показывать всем, что я слушаю»: in effect while «Показывать, что я слушаю» is on; said at once. */
    void openly(boolean on) {
        act(() -> {
            put(OPEN, on ? 1 : 0);
            sync.open(on && num(LISTENING, 1) != 0);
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
        act(() -> {
            sync.open(num(OPEN, 0) != 0 && show);
            put(LISTENING, show ? 1 : 0);
            beat.soon(what(), SystemClock.elapsedRealtime());
        });
    }

    /** My consent to be copied into the window on Yandex Disk: my IDENTITY is sealed again. */
    void mirrored(boolean on) {
        act(() -> sync.mirrored(on));
    }

    /** «Использовать DHT»: whether my record goes into the DHT and friends' records are read from it. */
    void dht(boolean on) {
        act(() -> put(DHT, on ? 1 : 0));
    }

    void shared(int list, boolean on) {
        if (list >= 0 && list < Shelf.LISTS) {
            act(() -> {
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

    /** A user's action: done here, shown, and the store told at once. */
    private void act(Runnable action) {
        if (sync != null) {
            action.run();
            changed();
            wake(0);
        }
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
            sync.status(new Status(Status.IDLE, Books.speed(BookPresenter.getSpeed()), true, new byte[6], 0, 0,
                    Collections.<Field>emptyList()), System.currentTimeMillis() / 1000, null);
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
        Friends.Profile me = new Friends.Profile(sync.nick(), tag(keys.pk),
                AddCode.of(keys.pk, keys.codeSecret(sync.code())).toString(), phase, sync.passive(), running,
                num(LISTENING, 1) != 0, (int) num(SHARES, 15), Boolean.TRUE.equals(sync.mirrored()),
                num(DHT, 1) != 0, num(OPEN, 0) != 0);
        List<Friends.Person> people = new ArrayList<>();
        List<Peer> friends = new ArrayList<>();
        long now = sync.now();
        for (Peer p : db.peers()) {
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
        StringBuilder from = new StringBuilder().append(shelvesRead) // what the feed is made of
                .append(library == null ? 0 : library.hash).append(System.currentTimeMillis() / DAY_MS);
        for (Friends.Person p : people) {
            from.append('|').append(p.id).append(p.name).append(p.relation).append(p.lastSeen).append(p.listening)
                    .append(p.percent);
        }
        if (!from.toString().equals(feedFrom)) {
            feedFrom = from.toString();
            feed = feed(friends, people);
        }
        byte[] route = db.value(ROUTE);
        List<Friends.Reach> reach = relay.reach();
        reach.add(window.reach(network));
        reach.add(num(DHT, 1) == 0 ? new Friends.Reach(Friends.Reach.Kind.DHT, DhtClient.LABEL, Friends.Reach.State.OFF,
                -1, 0, -1, -1) : dht.reach(network, metered()));
        for (int i = 0; i < reach.size() && !checking; i++) {
            reach.set(i, unchecked(reach.get(i), unchecked, checkedFrom));
        }
        Map<String, String> names = new java.util.HashMap<>();
        Map<String, Friends.Relation> relations = new java.util.HashMap<>();
        Map<String, TrObject> publics = shown(db.publics(), Books.hex(keys.pk), System.currentTimeMillis());
        for (String pk : publics.keySet()) {
            Identity id = db.identity(Books.bytes(pk));
            Peer p = db.peer(Books.bytes(pk));
            names.put(pk, p != null && !p.alias.isEmpty() ? p.alias : id == null ? "" : id.nick);
            relations.put(pk, Friends.Relation.values()[relation(p == null ? Peer.NONE : p.relation())]);
        }
        List<Friends.Around> around = around(publics, names, relations, Books.hex(keys.pk),
                library == null ? Collections.<String>emptySet() : library.refs, System.currentTimeMillis());
        return new Friends.State(me, people, new Friends.Net(num(SYNCED, 0),
                route == null ? null : new String(route, StandardCharsets.UTF_8), num(MEMBERS, -1), num(ONLINE, -1),
                sync.unpublished(), num(REACHED, 0) != 0, num(TRIED, 0), reach, checking, num(CHECKED, 0),
                !unchecked.isEmpty(), around.size()), shelves, feed, fresh(feed, feedMet, num(SEEN_FEED, 0), System.currentTimeMillis()),
                around);
    }

    /**
     * Pure («Сейчас в сети»): the participants listening openly now, from the open statuses held ({@code publics}, by
     * owner): what {@link Status#shown} shows at {@code wall}, never mine ({@code me}), the newest event first, 200 at
     * most; {@code names} and {@code relations} by owner, {@code mine} my library's refs.
     */
    static List<Friends.Around> around(Map<String, TrObject> publics, Map<String, String> names,
            Map<String, Friends.Relation> relations, String me, Set<String> mine, long wall) {
        List<Friends.Around> out = new ArrayList<>();
        for (Map.Entry<String, TrObject> e : shown(publics, me, wall).entrySet()) {
            Status s = Status.shown(e.getValue(), wall);
            if (s != null) {
                String ref = Books.hex(s.book);
                Friends.Relation relation = relations.get(e.getKey());
                out.add(new Friends.Around(e.getKey(), names.containsKey(e.getKey()) ? names.get(e.getKey()) : "",
                        tag(Books.bytes(e.getKey())), relation == null ? Friends.Relation.NONE : relation,
                        Friends.Listening.values()[s.state], Books.percent(s.pos), Status.at(e.getValue(), s), ref,
                        mine.contains(ref), null));
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.at, a.at));
        return out.size() > AROUND ? new ArrayList<>(out.subList(0, AROUND)) : out;
    }

    /**
     * Pure: the open statuses that show at {@code wall} (not expired, not "left", something playing, recent), mine
     * ({@code me}, by full key) left out: what names are then loaded for.
     */
    static Map<String, TrObject> shown(Map<String, TrObject> publics, String me, long wall) {
        Map<String, TrObject> out = new LinkedHashMap<>();
        for (Map.Entry<String, TrObject> e : publics.entrySet()) {
            if (!e.getKey().equals(me) && Status.shown(e.getValue(), wall) != null) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /**
     * «Что слушают друзья»: for each friend and book the newest of what they listen to now (their status), listened
     * to (history) and added to their favourites; newest first, at most 300, the lists' part read with one bounded
     * query. Cards are attached by the getter.
     */
    private List<Friends.Event> feed(List<Peer> friends, List<Friends.Person> people) {
        Map<String, String> names = new java.util.HashMap<>();
        for (Friends.Person p : people) {
            names.put(p.id, p.name);
        }
        Map<String, Long> known = db.met();
        Map<String, Long> met = new java.util.HashMap<>(known);
        List<Friends.Event> out = events(friends, db.feed(FEED, caps()), names, met,
                library == null ? Collections.<String>emptySet() : library.refs, System.currentTimeMillis());
        Map<String, Long> first = new java.util.HashMap<>(met);
        first.keySet().removeAll(known.keySet());
        if (!first.isEmpty()) {
            db.met(first);
        }
        feedMet = met;
        return out;
    }

    /**
     * Pure (the feed): what the friends did, from their statuses ({@code friends}) and the dated entries of their
     * lists ({@code rows}, newest first; day 0, there before they joined, is no news): a book STARTED (first seen here
     * within the last day, and that recent), LISTENING now, LISTENED, FINISHED (finished or at 100 %), a FAVORITE, a
     * person FOLLOWED; at most 3 favourites and persons a friend a day, the newest. One item a friend and ref (its
     * newest), newest first, 300 at most; {@code shared} when it is in my library ({@code mine}, refs in hex).
     * {@code met}: when this phone first saw each "friend ref" (epoch ms), what it had not yet seen added as {@code wall}.
     */
    static List<Friends.Event> events(List<Peer> friends, List<Db.Row> rows, Map<String, String> names,
            Map<String, Long> met, Set<String> mine, long wall) {
        Map<String, Friends.Event> newest = new LinkedHashMap<>(); // by friend and ref
        for (Peer p : friends) {
            if (p.statusVer != 0 && p.state != Status.IDLE && !Arrays.equals(p.book, new byte[6])) {
                int pct = Books.percent(p.pos);
                long at = Math.min(p.at * 1000, wall); // a clock ahead tells no future
                boolean began = began(met, wall, p.pk, p.book, at);
                boolean now = p.state == Status.PLAYING && !p.left && wall - at < ONLINE_S * 1000; // the status fresh
                Friends.Happened h = p.state == Status.FINISHED || pct >= 100 ? Friends.Happened.FINISHED
                        : now ? Friends.Happened.LISTENING : began ? Friends.Happened.STARTED : Friends.Happened.LISTENED;
                event(newest, event(p.pk, p.book, names, h, at, pct, -1, mine));
            }
        }
        for (Db.Row r : rows) { // capped as read (caps): dated, a few favourites a friend a day
            long at = Math.min(Friends.day(r.entry.day), wall);
            int pct = r.entry.pct == Shelf.UNKNOWN ? -1 : r.entry.pct;
            boolean history = r.list == Shelf.HISTORY;
            boolean began = began(met, wall, r.pk, r.entry.ref, at);
            Friends.Happened h = !history ? r.list == Shelf.FAVORITES ? Friends.Happened.FAVORITE
                    : Friends.Happened.FOLLOWED : pct >= 100 ? Friends.Happened.FINISHED
                    : began ? Friends.Happened.STARTED : Friends.Happened.LISTENED;
            event(newest, event(r.pk, r.entry.ref, names, h, at, pct, r.list, mine));
        }
        List<Friends.Event> out = new ArrayList<>(newest.values());
        Collections.sort(out, (a, b) -> Long.compare(b.at, a.at));
        out = out.size() > FEED ? new ArrayList<>(out.subList(0, FEED)) : out;
        for (Friends.Event e : out) {
            if (!met.containsKey(identity(e))) { // first told now: a later finish or favourite is news again
                met.put(identity(e), wall);
            }
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * Pure: what the feed reads of the friends' list rows (newest first): only dated ones (day 0 is no news), and at
     * most 3 favourites and persons a friend a day, the first (newest) of them; it decides as the rows are read,
     * before the feed's 300, so a busy friend crowds nobody out.
     */
    static java.util.function.Predicate<Db.Row> caps() {
        Map<String, Integer> told = new java.util.HashMap<>(); // by friend and day
        return r -> {
            String day = Books.hex(r.pk) + ' ' + r.entry.day;
            int n = told.containsKey(day) ? told.get(day) : 0;
            if (r.entry.day == 0 || r.list != Shelf.HISTORY && n >= FAVORITES_A_DAY) {
                return false;
            }
            told.put(day, r.list == Shelf.HISTORY ? n : n + 1);
            return true;
        };
    }

    /** An item's identity for what is unread: the friend, the ref and the kind (listening in any form is one). */
    static String identity(Friends.Event e) {
        int kind = e.happened == Friends.Happened.FINISHED ? 1 : e.happened == Friends.Happened.FAVORITE ? 2
                : e.happened == Friends.Happened.FOLLOWED ? 3 : 0;
        return e.person + ' ' + e.ref + "0" + kind;
    }

    /** Whether a friend's ref was first seen here within the last day, and its event is that recent; seen now if new. */
    private static boolean began(Map<String, Long> met, long wall, byte[] pk, byte[] ref, long at) {
        String key = Books.hex(pk) + ' ' + Books.hex(ref);
        if (!met.containsKey(key)) {
            met.put(key, wall);
        }
        return wall - met.get(key) < DAY_MS && wall - at < DAY_MS;
    }

    private static Friends.Event event(byte[] pk, byte[] ref, Map<String, String> names, Friends.Happened h, long at,
            int pct, int list, Set<String> mine) {
        String id = Books.hex(pk);
        return new Friends.Event(id, names.get(id), h, at, pct, list, Books.hex(ref), mine.contains(Books.hex(ref)),
                null, null);
    }

    /**
     * Pure: how many items of the feed this phone first saw after {@code seen} (epoch ms, 0: never shown) and that
     * happened lately themselves, within 3 days (within a day for a feed never shown): the unread ones, a friend's old
     * history arriving at once not among them.
     */
    static int fresh(List<Friends.Event> feed, Map<String, Long> met, long seen, long now) {
        long lately = seen == 0 ? DAY_MS : FRESH_DAYS * DAY_MS;
        int n = 0;
        for (Friends.Event e : feed) {
            Long first = met.get(identity(e));
            n += first != null && first > seen && now - e.at < lately ? 1 : 0;
        }
        return n;
    }

    /** The feed was shown: what is in it is not fresh any more. */
    void seenFeed() {
        if (db != null) {
            put(SEEN_FEED, System.currentTimeMillis());
            changed();
        }
    }

    /** Keeps the newest event of a friend's book; at the same time, the one told first (now, then the lists). */
    private static void event(Map<String, Friends.Event> newest, Friends.Event e) {
        String key = e.person + e.ref;
        Friends.Event had = newest.get(key);
        if (had == null || e.at > had.at) {
            newest.put(key, e);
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
        return new Friends.Person(Books.hex(p.pk), p.alias.isEmpty() ? id.nick : p.alias, tag(p.pk),
                Friends.Relation.values()[relation(p.relation())], heard && !p.left && now - p.at < ONLINE_S,
                heard ? p.at * 1000 : 0, listening, card, book ? Books.percent(p.pos) : -1);
    }

    /** Peer's relation as {@link Friends.Relation}'s ordinal. */
    private static int relation(int peer) {
        return peer == Peer.FRIEND ? 1 : peer == Peer.INCOMING ? 2 : peer == Peer.OUTGOING ? 3 : 0;
    }

    private static int rank(Friends.Relation r) {
        return r == Friends.Relation.INCOMING ? 0 : r == Friends.Relation.FRIEND ? 1 : 2;
    }

    private static String tag(byte[] pk) {
        return AddCode.of(pk, 0).toString().substring(0, 4);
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
