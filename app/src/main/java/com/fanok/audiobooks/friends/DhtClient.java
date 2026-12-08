package com.fanok.audiobooks.friends;

import android.os.SystemClock;
import android.util.Log;
import com.fanok.audiobooks.friends.core.Dht;
import com.fanok.audiobooks.friends.core.Keys;
import com.fanok.audiobooks.friends.core.Lookup;
import com.fanok.audiobooks.friends.core.Peer;
import com.fanok.audiobooks.friends.core.Sync;
import com.fanok.audiobooks.friends.core.TrObject;
import com.fanok.audiobooks.friends.core.Udp;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/**
 * The DHT from the phone (ANDROID.md 9.4–9.7): one IPv4 UDP socket ({@link Udp}) while a batch of lookups runs, closed
 * after; only the answers to its own queries are read (it says "ro" and sits in nobody's table). Lookups start from
 * the up to 64 nodes that last answered, kept in the database, then, when none of them answers, from the routers,
 * whose names resolve on a helper thread (3 s at most, one at a time: a filtered network's resolver may hang). A
 * round's DHT work has 30 s from when it starts; a network where sent queries went unanswered is left for a day, or
 * until the device joins a new network.
 * The module's thread only.
 */
final class DhtClient {

    /** What the screens say an exchange through it was. */
    static final String LABEL = "DHT";
    private static final String TAG = "Friends";
    /** The nodes that last answered (26 bytes each, newest first); the networks found closed, "key TAB ms" lines. */
    private static final String NODES = "dht_nodes", CLOSED = "dht_closed";
    private static final long HOUR = 3600_000, SOON = 10 * 60_000, READ_EVERY = 5 * 60_000, DAY = 24 * HOUR,
            BRIDGE_EVERY = 30 * 60_000, DNS_MS = 3_000;
    /** What a round's DHT work may take in all, from when it starts; how often a friend's record read is put back. */
    static final long PHASE_MS = 30_000, RENEW_EVERY = HOUR;
    private static final int KEEP = 64, LOOKUPS = 3;
    private static final ExecutorService DNS = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "friends-dns");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private final Db db;
    private final Keys keys;
    private final byte[] project;
    /** This process's node id: 20 random bytes. */
    private final byte[] id = new byte[20];
    private List<Dht.Node> routers;
    private Future<List<Dht.Node>> resolving;
    /** When this round's DHT work must end (elapsedRealtime), 0 before it starts. */
    private long until;
    /**
     * The cool-downs, from when a step went out (elapsedRealtime, 0 never): my record put in, and whether a node took
     * it; friends' records read, one carried to the relay; a friend's record put back (by key). When each friend's
     * record was looked up (epoch ms).
     */
    long publishedAt;
    boolean stored;
    long readAt;
    long bridgedAt;
    private final Map<String, Long> renewed = new HashMap<>();
    /** My MSG my record carries ({@link Sync#dhtMessage}: while the store is out of reach), null for none. */
    TrObject message;
    private final Map<String, Long> looked = new HashMap<>();
    /** The last lookup: how many nodes answered; the last look for my own record: whether it was there (1 or 0). */
    private Routes.Seen seen;
    private Routes.Seen record;
    /** The last lookup went out (packets sent). */
    private boolean asked;
    /** When the device last joined a new network (wall ms), 0 not in this process. */
    private long changedAt;

    DhtClient(Db db, Keys keys, byte[] project) {
        this.db = db;
        this.keys = keys;
        this.project = project;
        new SecureRandom().nextBytes(id);
    }

    /** Pure (ANDROID.md 9.5): the DHT's gate: the user there, an unmetered network, no Data Saver or battery saver. */
    static boolean gate(boolean active, boolean unmetered, boolean saver) {
        return active && unmetered && !saver;
    }

    /**
     * Pure (ANDROID.md 9.4): my record, once the {@link #gate} is open, goes in once an hour, 10 minutes after the last
     * time when its content changed or no node took it.
     */
    static boolean publishDue(boolean changed, long now, long publishedAt, boolean stored) {
        return Rhythm.due(now, publishedAt, HOUR) || (changed || !stored) && now - publishedAt >= SOON;
    }

    /**
     * Pure (ANDROID.md 9.5): once the relay failed by every route, friends' records are read through the open
     * {@link #gate}: every 5 minutes, every 30 while the window helps ({@code windowOk}: my inbox came, no chat open
     * nor a message of mine unacknowledged), since a message may be only in a friend's record.
     */
    static boolean readDue(boolean windowOk, boolean gate, long now, long readAt) {
        return gate && Rhythm.due(now, readAt, windowOk ? BRIDGE_EVERY : READ_EVERY);
    }

    /**
     * Pure (friends-network.md 5.4, phones as bridges): while the relay works and the {@link #gate} is open, one
     * friend's record is read every 30 minutes, what only the DHT had going on to it.
     */
    static boolean bridgeDue(boolean gate, long now, long bridgedAt) {
        return gate && Rhythm.due(now, bridgedAt, BRIDGE_EVERY);
    }

    /** Pure: the DHT was found closed on a network at wall time {@code closedAt} (0 never): left alone for a day. */
    static boolean closed(long wall, long closedAt) {
        return closedAt != 0 && wall - closedAt < DAY;
    }

    /**
     * Pure: the same, a mark made before the device last joined a new network ({@code changedAt}, wall ms, 0 none)
     * not counted: the network key is shared (every VPN, a hashed Wi-Fi), so each new network has one fresh try.
     */
    static boolean closed(long wall, long closedAt, long changedAt) {
        return closed(wall, closedAt) && closedAt >= changedAt;
    }

    /**
     * Pure: whose records to look up at wall time {@code wall}, {@code n} at most. In a fallback ({@code stalest}
     * false) the friends looked up least lately first, the most recently heard among equals, so the targets rotate;
     * for a bridge the one whose news is the stalest (heard or looked up), none heard within the hour.
     */
    static List<byte[]> targets(List<Peer> friends, Map<String, Long> looked, long wall, int n, boolean stalest) {
        return targets(friends, looked, wall, n, stalest, Collections.<String>emptySet());
    }

    /**
     * The same, the friends of {@code first} (keys in hex: an open chat) ahead of the others; when they would take
     * every one of {@code n} slots (more than one), the last goes to the other friend looked up least lately, so none starves.
     */
    static List<byte[]> targets(List<Peer> friends, Map<String, Long> looked, long wall, int n, boolean stalest,
            java.util.Set<String> first) {
        List<Peer> order = new ArrayList<>();
        for (Peer p : friends) {
            if (!stalest || wall - p.at * 1000 >= HOUR) {
                order.add(p);
            }
        }
        Collections.sort(order, (a, b) -> {
            boolean fa = first.contains(Books.hex(a.pk));
            if (fa != first.contains(Books.hex(b.pk))) {
                return fa ? -1 : 1;
            }
            long la = at(looked, a);
            long lb = at(looked, b);
            return stalest ? Long.compare(Math.max(la, a.at * 1000), Math.max(lb, b.at * 1000))
                    : la != lb ? Long.compare(la, lb) : Long.compare(b.at, a.at);
        });
        List<Peer> picked = new ArrayList<>(order.subList(0, Math.min(n, order.size())));
        if (n > 1 && order.size() > n && first.contains(Books.hex(order.get(n - 1).pk))) {
            for (Peer p : order.subList(n, order.size())) { // the others in their own order: the stalest first
                if (!first.contains(Books.hex(p.pk))) {
                    picked.set(n - 1, p);
                    break;
                }
            }
        }
        List<byte[]> out = new ArrayList<>();
        for (Peer p : picked) {
            out.add(p.pk);
        }
        return out;
    }

    private static long at(Map<String, Long> looked, Peer p) {
        Long at = looked.get(Books.hex(p.pk));
        return at == null ? 0 : at;
    }

    /** Pure: the networks found closed in {@code kept} ("key TAB wall ms" lines), those of the last day only. */
    static Map<String, Long> closures(byte[] kept, long wall) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (String line : kept == null ? new String[0] : new String(kept, StandardCharsets.UTF_8).split("\n")) {
            int tab = line.lastIndexOf('\t');
            try {
                long at = tab > 0 ? Long.parseLong(line.substring(tab + 1)) : 0;
                if (closed(wall, at)) {
                    out.put(line.substring(0, tab), at);
                }
            } catch (NumberFormatException e) {
                // a damaged line goes
            }
        }
        return out;
    }

    /** Pure: the end of a round's DHT work at {@code now}: 30 s from its first step, then fixed ({@code until} 0 before). */
    static long phaseEnd(long until, long now) {
        return until == 0 ? now + PHASE_MS : until;
    }

    /**
     * Pure: the DHT's line in the map on a network: closed there (failed), nothing seen there yet ({@code here}
     * false: another network's lookups say nothing of this one; on a metered one only the button looks), or how many
     * nodes answered.
     */
    static Friends.Reach.State state(boolean closed, boolean here, int answered, boolean metered) {
        return closed ? Friends.Reach.State.FAILED : !here || answered < 0
                ? metered ? Friends.Reach.State.MANUAL : Friends.Reach.State.NOT_TRIED
                : answered > 0 ? Friends.Reach.State.OK : Friends.Reach.State.FAILED;
    }

    /** A round begins: its DHT work, if any, has its 30 s from when it starts. */
    void round() {
        until = 0;
    }

    /** Whether DHT work may go on now, starting the round's time with the first of it. */
    private boolean time() {
        long now = SystemClock.elapsedRealtime();
        until = phaseEnd(until, now);
        return now < until;
    }

    /** The device joined a new network (Android's default network changed): the marks made before it do not count. */
    void networkChanged() {
        changedAt = System.currentTimeMillis();
    }

    /**
     * Whether the DHT was found closed on {@code network} within the day, since the device last joined a new network;
     * the expired marks go.
     */
    boolean closed(String network) {
        byte[] kept = db.value(CLOSED);
        long wall = System.currentTimeMillis();
        Map<String, Long> c = closures(kept, wall);
        if (kept != null && !java.util.Arrays.equals(kept, text(c))) {
            db.value(CLOSED, text(c));
        }
        Long at = c.get(network);
        return at != null && closed(wall, at, changedAt);
    }

    /** Marks the DHT closed on {@code network} for a day ({@code closed}), or open again: something answered there. */
    private void mark(String network, boolean closed) {
        Map<String, Long> c = closures(db.value(CLOSED), System.currentTimeMillis());
        if (closed) {
            c.put(network, System.currentTimeMillis());
        } else if (c.remove(network) == null) {
            return;
        }
        db.value(CLOSED, text(c));
    }

    private static byte[] text(Map<String, Long> closures) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Long> e : closures.entrySet()) {
            text.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** The DHT in the reachability map, from its own last lookups on this network ({@code metered}: as it is now). */
    Friends.Reach reach(String network, boolean metered) {
        boolean here = Routes.Seen.on(seen, network);
        return new Friends.Reach(Friends.Reach.Kind.DHT, LABEL, state(closed(network), here, here ? seen.n : -1,
                metered), -1, here ? seen.at : 0, here ? seen.n : 0, Routes.Seen.on(record, network) ? record.n : -1);
    }

    /** Puts my record into the DHT, over the one there (its sequence goes on). */
    void publish(String network, long now) {
        if (!time()) {
            return;
        }
        try (Udp net = new Udp(SystemClock::elapsedRealtime)) {
            Lookup l = look(network, net);
            if (l != null) {
                put(l, net, network, now);
            }
        } catch (IOException e) {
            Log.i(TAG, "dht: " + e);
        }
    }

    /**
     * One look for my own record by {@code end} («Проверить связь», which may use a metered network, or the probe),
     * put in when it is not there and {@code publish}. Whether a lookup went out: checked, whatever came of it.
     */
    boolean own(String network, boolean publish, long end) {
        until = end;
        asked = false;
        long now = SystemClock.elapsedRealtime();
        if (now < until) {
            try (Udp net = new Udp(SystemClock::elapsedRealtime)) {
                Lookup l = look(network, net);
                if (l != null && publish && l.item == null) {
                    put(l, net, network, now);
                }
            } catch (IOException e) {
                Log.i(TAG, "dht: " + e);
            }
        }
        return asked;
    }

    /** A lookup of my own record; whether it is there is kept for the map. */
    private Lookup look(String network, Udp net) throws IOException {
        Lookup l = lookup(keys.pk, network, net);
        if (l != null) {
            record = new Routes.Seen(network, System.currentTimeMillis(), l.item != null ? 1 : 0, -1);
        }
        return l;
    }

    /** Puts my record in after lookup {@code l}: the cool-down starts, and whether a node took it is kept. */
    private void put(Lookup l, Udp net, String network, long now) throws IOException {
        publishedAt = now;
        Dht.Item mine = Dht.mine(db, keys, project, TrObject.minute(System.currentTimeMillis() / 1000), l.item,
                message);
        int took = l.put(net, id, mine, until);
        stored = took > 0;
        record = new Routes.Seen(network, System.currentTimeMillis(), stored || l.item != null ? 1 : 0, -1);
        Log.i(TAG, "dht: my record (seq " + mine.seq + ", " + mine.v.length + " B) stored by " + took + " of "
                + l.tokens.size());
    }

    /**
     * Reads the records of up to 3 of {@code friends} into {@code sync}, the targets rotating, each put back
     * unchanged once an hour; stops when {@code stop} says something new waits. True when one came.
     */
    boolean read(Sync sync, List<Peer> friends, String network, long now, BooleanSupplier stop) {
        return read(sync, friends, Collections.<String>emptySet(), network, now, stop);
    }

    /** The same, the friends of {@code first} (an open chat: keys in hex) looked up first. */
    boolean read(Sync sync, List<Peer> friends, java.util.Set<String> first, String network, long now,
            BooleanSupplier stop) {
        return lookups(sync, targets(friends, looked, System.currentTimeMillis(), LOOKUPS, false, first), network,
                now, stop, false);
    }

    /** One friend's record, the stalest news, read while the relay works, to carry it on. */
    boolean bridge(Sync sync, List<Peer> friends, String network, long now, BooleanSupplier stop) {
        return lookups(sync, targets(friends, looked, System.currentTimeMillis(), 1, true), network, now, stop, true);
    }

    private boolean lookups(Sync sync, List<byte[]> targets, String network, long now, BooleanSupplier stop,
            boolean bridge) {
        boolean came = false;
        boolean ran = false;
        try (Udp net = new Udp(SystemClock::elapsedRealtime)) {
            for (byte[] pk : targets) {
                if (stop.getAsBoolean() || !time()) {
                    break;
                }
                Lookup l = lookup(pk, network, net);
                if (l == null) {
                    break;
                }
                ran = true;
                looked.put(Books.hex(pk), System.currentTimeMillis());
                if (l.item != null && sync.dht(l.item)) {
                    came = true;
                    Long at = renewed.get(Books.hex(pk));
                    if (Rhythm.due(now, at == null ? 0 : at, RENEW_EVERY)) {
                        int sent = l.sent;
                        l.put(net, id, l.item, until);
                        if (l.sent > sent) {
                            renewed.put(Books.hex(pk), now); // it went: not again for an hour
                        }
                    }
                }
            }
        } catch (IOException e) {
            Log.i(TAG, "dht: " + e);
        }
        if (ran && bridge) { // a cool-down moves only when a lookup really went out
            bridgedAt = now;
        } else if (ran) {
            readAt = now;
        }
        return came;
    }

    /**
     * A lookup of {@code pk}'s record within the round's time, the nodes that answered kept; null when nothing went
     * out (no node known yet) or nothing answered: then, unless the round's time cut it short, the DHT is closed on
     * this network for a day.
     */
    private Lookup lookup(byte[] pk, String network, Udp net) throws IOException {
        byte[] kept = db.value(NODES);
        Lookup l = Lookup.get(net, id, pk, Dht.SALT, kept == null ? Collections.<Dht.Node>emptyList()
                : Dht.Node.parse(kept), this::routers, until);
        Log.i(TAG, "dht: lookup " + l.ms + " ms, " + l.sent + "/" + l.received + " packets, " + l.bytes + " B, "
                + l.answered.size() + " answered, " + l.dropped + " dropped, "
                + (l.item == null ? "no record" : "seq " + l.item.seq));
        if (l.sent == 0) {
            return null;
        }
        asked = true;
        seen = new Routes.Seen(network, System.currentTimeMillis(), l.answered.size(), -1);
        if (!l.heard) {
            if (SystemClock.elapsedRealtime() < until) {
                mark(network, true);
            }
            return null;
        }
        mark(network, false); // it answers here after all: «Проверить связь» found it so
        keep(l.answered);
        return l;
    }

    /** The routers, resolved on the helper thread: 3 s at most here, one resolution at a time; none while pending. */
    private Collection<Dht.Node> routers() {
        if (routers != null && !routers.isEmpty()) {
            return routers;
        }
        if (resolving == null) {
            resolving = DNS.submit(Udp::routers);
        }
        try {
            routers = resolving.get(DNS_MS, TimeUnit.MILLISECONDS);
            resolving = null;
            return routers;
        } catch (TimeoutException e) {
            return Collections.emptyList(); // still resolving: used by a later lookup
        } catch (ExecutionException e) {
            resolving = null;
            return Collections.emptyList();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Collections.emptyList();
        }
    }

    /** Keeps the nodes that answered first, then those kept before; 64 at most. */
    private void keep(List<Dht.Node> answered) {
        Map<String, Dht.Node> nodes = new LinkedHashMap<>();
        for (int i = answered.size() - 1; i >= 0 && nodes.size() < KEEP; i--) {
            nodes.put(Books.hex(answered.get(i).addr), answered.get(i));
        }
        byte[] kept = db.value(NODES);
        for (Dht.Node n : kept == null ? new ArrayList<Dht.Node>() : Dht.Node.parse(kept)) {
            if (nodes.size() < KEEP && !nodes.containsKey(Books.hex(n.addr))) {
                nodes.put(Books.hex(n.addr), n);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Dht.Node n : nodes.values()) {
            byte[] c = n.compact();
            out.write(c, 0, c.length);
        }
        db.value(NODES, out.toByteArray());
    }
}
