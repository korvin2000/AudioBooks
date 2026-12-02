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
 * round's DHT work has 30 s from when it starts; a network where sent queries went unanswered is left for a day.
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
    /** What a round's DHT work may take in all, from when it starts. */
    static final long PHASE_MS = 30_000;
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
     * When my record last went in (elapsedRealtime, 0 never) and whether a node took it; when friends' records were
     * last read, and one carried to the relay; when a friend's record was put back, and looked up (epoch ms).
     */
    long publishedAt;
    boolean stored;
    long readAt;
    long bridgedAt;
    private final Map<String, Long> renewed = new HashMap<>();
    private final Map<String, Long> looked = new HashMap<>();
    /**
     * The last lookup, on network {@link #seenOn}: how many nodes answered (-1 none yet), and when (epoch ms); the
     * last look for my own record, on network {@link #recordOn}: 1 there, 0 not yet, -1 not looked for.
     */
    private String seenOn = "";
    private int answered = -1;
    private long lookedAt;
    private String recordOn = "";
    private int record = -1;
    /** The last lookup went out (packets sent). */
    private boolean asked;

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
     * Pure (ANDROID.md 9.4): my record goes in through the open {@link #gate}; once an hour, 10 minutes after the
     * last time when its content changed or no node took it.
     */
    static boolean publishDue(boolean gate, boolean changed, long now, long publishedAt, boolean stored) {
        return gate && (publishedAt == 0 || now - publishedAt >= HOUR || (changed || !stored) && now - publishedAt >= SOON);
    }

    /**
     * Pure (ANDROID.md 9.5): friends' records are read when the relay failed by every route and the window did not
     * help (not allowed, or nothing of use came), through the open {@link #gate}; every 5 minutes.
     */
    static boolean readDue(boolean relayFailed, boolean windowOk, boolean gate, long now, long readAt) {
        return relayFailed && !windowOk && gate && (readAt == 0 || now - readAt >= READ_EVERY);
    }

    /**
     * Pure (friends-network.md 5.4, phones as bridges): while the relay works and the {@link #gate} is open, one
     * friend's record is read every 30 minutes, what only the DHT had going on to it.
     */
    static boolean bridgeDue(boolean gate, long now, long bridgedAt) {
        return gate && (bridgedAt == 0 || now - bridgedAt >= BRIDGE_EVERY);
    }

    /** Pure: a friend's record read is put back unchanged once an hour at most ({@code at} 0 for never). */
    static boolean renewDue(long now, long at) {
        return at == 0 || now - at >= HOUR;
    }

    /** Pure: the DHT was found closed on a network at wall time {@code closedAt} (0 never): left alone for a day. */
    static boolean closed(long wall, long closedAt) {
        return closedAt != 0 && wall - closedAt < DAY;
    }

    /**
     * Pure: whose records to look up at wall time {@code wall}, {@code n} at most. In a fallback ({@code stalest}
     * false) the friends looked up least lately first, the most recently heard among equals, so the targets rotate;
     * for a bridge the one whose news is the stalest (heard or looked up), none heard within the hour.
     */
    static List<byte[]> targets(List<Peer> friends, Map<String, Long> looked, long wall, int n, boolean stalest) {
        List<Peer> order = new ArrayList<>();
        for (Peer p : friends) {
            if (!stalest || wall - p.at * 1000 >= HOUR) {
                order.add(p);
            }
        }
        Collections.sort(order, (a, b) -> {
            long la = at(looked, a);
            long lb = at(looked, b);
            return stalest ? Long.compare(Math.max(la, a.at * 1000), Math.max(lb, b.at * 1000))
                    : la != lb ? Long.compare(la, lb) : Long.compare(b.at, a.at);
        });
        List<byte[]> out = new ArrayList<>();
        for (Peer p : order.subList(0, Math.min(n, order.size()))) {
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

    /** Pure: a cool-down's start after a step at {@code now}: it moves only when an attempt really went out. */
    static long cooled(long at, boolean attempted, long now) {
        return attempted ? now : at;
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

    /** Whether the DHT was found closed on {@code network} within the day; the expired marks go. */
    boolean closed(String network) {
        byte[] kept = db.value(CLOSED);
        Map<String, Long> c = closures(kept, System.currentTimeMillis());
        if (kept != null && !java.util.Arrays.equals(kept, text(c))) {
            db.value(CLOSED, text(c));
        }
        return c.containsKey(network);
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
        boolean here = network.equals(seenOn);
        return new Friends.Reach(Friends.Reach.Kind.DHT, LABEL, state(closed(network), here, answered, metered), -1,
                here ? lookedAt : 0, here ? Math.max(0, answered) : 0, network.equals(recordOn) ? record : -1);
    }

    /** Puts my record into the DHT; true when a node took it. The cool-down starts only when a lookup went out. */
    boolean publish(String network, long now) {
        return time() && mine(network, now, true, false);
    }

    /**
     * One look for my own record by {@code end} («Проверить связь», which may use a metered network, or the probe),
     * {@code publish}: putting it in when it is not there. Whether a node answered.
     */
    boolean own(String network, boolean publish, long end) {
        until = end;
        long now = SystemClock.elapsedRealtime();
        asked = false;
        if (now < until) {
            mine(network, now, publish, true);
        }
        return asked; // a look that went out: checked, whatever came of it
    }

    /**
     * Looks for my record and puts it in: always ({@code absent} false), or only when it is not there; true when a
     * node took it (a look only: when one answered).
     */
    private boolean mine(String network, long now, boolean publish, boolean absent) {
        try (Udp net = new Udp(SystemClock::elapsedRealtime)) {
            Lookup l = lookup(keys.pk, network, net);
            if (!absent) {
                publishedAt = cooled(publishedAt, l != null, now);
            }
            if (l == null) {
                return false;
            }
            recordOn = network;
            record = l.item != null ? 1 : 0;
            if (!publish || absent && l.item != null) {
                return true;
            }
            publishedAt = cooled(publishedAt, true, now);
            Dht.Item mine = Dht.mine(db, keys, project, TrObject.minute(System.currentTimeMillis() / 1000), l.item);
            int took = l.put(net, id, mine, until);
            stored = took > 0;
            record = stored || l.item != null ? 1 : 0;
            Log.i(TAG, "dht: my record (seq " + mine.seq + ", " + mine.v.length + " B) stored by " + took + " of "
                    + l.tokens.size());
            return stored || absent;
        } catch (IOException e) {
            Log.i(TAG, "dht: " + e);
            return false;
        }
    }

    /**
     * Reads the records of up to 3 of {@code friends} into {@code sync}, the targets rotating, each put back
     * unchanged once an hour; stops when {@code stop} says something new waits. True when one came.
     */
    boolean read(Sync sync, List<Peer> friends, String network, long now, BooleanSupplier stop) {
        return lookups(sync, targets(friends, looked, System.currentTimeMillis(), LOOKUPS, false), network, now, stop,
                false);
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
                    if (renewDue(now, at == null ? 0 : at)) {
                        int sent = l.sent;
                        l.put(net, id, l.item, until);
                        renewed.put(Books.hex(pk), cooled(at == null ? 0 : at, l.sent > sent, now)); // went: an hour
                    }
                }
            }
        } catch (IOException e) {
            Log.i(TAG, "dht: " + e);
        }
        bridgedAt = cooled(bridgedAt, ran && bridge, now);
        readAt = cooled(readAt, ran && !bridge, now);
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
        seenOn = network;
        answered = l.answered.size();
        lookedAt = System.currentTimeMillis();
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
