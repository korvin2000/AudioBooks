package com.fanok.audiobooks.friends.core;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * One iterative lookup of a BEP 44 item (ANDROID.md 9.6) as a plain loop over an abstract datagram transport, so the
 * JVM tests script the network: the closest known nodes first by XOR distance to the target, 4 queries in flight,
 * 1.8 s each; done when the 8 closest known nodes have answered, after 15 s, or after 5 s in which nothing answered
 * (the DHT is closed on this network). Only an answer from the address a query went to, with its transaction id,
 * counts. It keeps the write tokens of the closest nodes and, of the values, the newest validly signed by the key
 * looked for; {@link #put} then stores an item with those nodes.
 */
public final class Lookup {

    /** Datagrams to and from IPv4 addresses (4 bytes ‖ port 2), on a clock of milliseconds. */
    public interface Net {
        long now();

        void send(byte[] to, byte[] packet) throws IOException;

        /** The next datagram until {@code until}, as {sender, bytes}; null when none came by then. */
        byte[][] receive(long until) throws IOException;
    }

    public static final int K = 8, ALPHA = 4, QUERIES = 80;
    public static final long TIMEOUT = 1800, TOTAL = 15_000, SILENT = 5_000;
    /** Nodes a lookup keeps in mind at most; the bytes of UDP and IPv4 headers, counted with each datagram. */
    private static final int KNOWN = 512, HEADERS = 28;
    private static final AtomicInteger TID = new AtomicInteger(new SecureRandom().nextInt());

    private final byte[] target;
    private final byte[] pk;
    private final byte[] salt;
    /** The newest item validly signed by the key looked for, or null. */
    public Dht.Item item;
    /** The nodes that answered, in the order they did. */
    public final List<Dht.Node> answered = new ArrayList<>();
    /** The closest nodes that answered with a write token, at most 8, and their tokens. */
    public final Map<Dht.Node, byte[]> tokens = new LinkedHashMap<>();
    /** Something answered, an error included; else the DHT is closed here. */
    public boolean heard;
    /** Datagrams out and in, their bytes with headers, values refused, and the time taken (ms). */
    public int sent;
    public int received;
    public int refused;
    /** Datagrams dropped: from where nothing was asked, or of no transaction pending. */
    public int dropped;
    public long bytes;
    public long ms;

    private Lookup(byte[] pk, byte[] salt) {
        this.pk = pk;
        this.salt = salt;
        target = Dht.target(pk, salt);
    }

    private static final class Pending {
        final Dht.Node node;
        final long until;

        Pending(Dht.Node node, long until) {
            this.node = node;
            this.until = until;
        }
    }

    /** Looks up the item of {@code pk} under {@code salt} as node {@code id}, starting from {@code start}. */
    public static Lookup get(Net net, byte[] id, byte[] pk, byte[] salt, Collection<Dht.Node> start)
            throws IOException {
        return get(net, id, pk, salt, start, Collections::emptyList, Long.MAX_VALUE);
    }

    /**
     * The same from the nodes kept ({@code start}), then, when none of them answered, from the routers (asked for
     * only then: their names may take a while to resolve) before the DHT counts as closed here; ending by
     * {@code until} at the latest (the time the DHT has this round).
     */
    public static Lookup get(Net net, byte[] id, byte[] pk, byte[] salt, Collection<Dht.Node> start,
            Supplier<Collection<Dht.Node>> routers, long until) throws IOException {
        Lookup l = new Lookup(pk, salt);
        long begin = net.now();
        if (!start.isEmpty()) {
            l.run(net, id, start, until);
        }
        if (!l.heard && net.now() < until) {
            Collection<Dht.Node> again = routers.get();
            if (!again.isEmpty()) {
                l.run(net, id, again, until);
            }
        }
        l.ms = net.now() - begin;
        return l;
    }

    private void run(Net net, byte[] id, Collection<Dht.Node> start, long until) throws IOException {
        long begin = net.now();
        long end = Math.min(until, begin + TOTAL);
        Map<String, Dht.Node> known = new LinkedHashMap<>();
        for (Dht.Node n : start) {
            known.put(n.key(), n);
        }
        Set<String> queried = new HashSet<>();
        Map<String, Pending> pending = new HashMap<>();
        Map<String, Dht.Node> ok = new LinkedHashMap<>();
        Map<String, byte[]> given = new HashMap<>();
        while (true) {
            long now = net.now();
            pending.values().removeIf(p -> p.until <= now);
            if (now >= end || !heard && now - begin >= SILENT) {
                break;
            }
            List<Dht.Node> best = closest(ok.values(), K);
            byte[] bound = best.size() < K ? null : best.get(K - 1).id;
            List<Dht.Node> next = new ArrayList<>();
            boolean waiting = false;
            for (Dht.Node n : known.values()) {
                if (n.id == null || bound == null || closer(n.id, bound) < 0) {
                    if (!queried.contains(n.key())) {
                        next.add(n);
                    } else if (!ok.containsKey(n.key()) && waits(pending, n)) {
                        waiting = true;
                    }
                }
            }
            if (bound != null && next.isEmpty() && !waiting) {
                break; // the 8 closest have answered
            }
            Collections.sort(next, (a, b) -> a.id == null ? b.id == null ? 0 : -1 : b.id == null ? 1
                    : closer(a.id, b.id));
            for (Dht.Node n : next) {
                if (pending.size() >= ALPHA || queried.size() >= QUERIES) {
                    break;
                }
                queried.add(n.key());
                byte[] tid = tid();
                if (send(net, n.addr, Dht.get(tid, id, target))) {
                    pending.put(Bytes.hex(tid), new Pending(n, now + TIMEOUT));
                }
            }
            if (pending.isEmpty()) {
                break;
            }
            long wait = heard ? end : Math.min(end, begin + SILENT);
            for (Pending p : pending.values()) {
                wait = Math.min(wait, p.until);
            }
            Dht.Reply r = answer(net, wait, pending);
            if (r == null || r.error != 0) {
                continue;
            }
            Dht.Node node = new Dht.Node(r.id, r.from);
            ok.put(node.key(), node);
            known.put(node.key(), node);
            answered.add(node);
            if (r.token != null) {
                given.put(node.key(), r.token);
            }
            for (Dht.Node n : r.nodes) {
                if (known.size() < KNOWN && !known.containsKey(n.key())) {
                    known.put(n.key(), n);
                }
            }
            Dht.Item it = r.item(salt);
            if (it != null) {
                if (Arrays.equals(it.pk, pk) && it.valid()) {
                    item = item == null || it.seq > item.seq ? it : item;
                } else {
                    refused++;
                }
            }
        }
        List<Dht.Node> holders = new ArrayList<>();
        for (Dht.Node n : ok.values()) {
            if (given.containsKey(n.key())) {
                holders.add(n);
            }
        }
        for (Dht.Node n : closest(holders, K)) {
            tokens.put(n, given.get(n.key()));
        }
    }

    /**
     * Stores {@code item} with the closest nodes that gave a write token, all at once, waiting 1.8 s at most for
     * their answers and not past {@code end}; how many took it (a node refuses a lower seq, 302, or a value too
     * large, 205). Nothing goes when the time is up.
     */
    public int put(Net net, byte[] id, Dht.Item item, long end) throws IOException {
        Map<String, Pending> pending = new HashMap<>();
        long until = Math.min(end, net.now() + TIMEOUT);
        if (until <= net.now()) {
            return 0;
        }
        for (Map.Entry<Dht.Node, byte[]> e : tokens.entrySet()) {
            byte[] tid = tid();
            if (send(net, e.getKey().addr, Dht.put(tid, id, item, e.getValue()))) {
                pending.put(Bytes.hex(tid), new Pending(e.getKey(), until));
            }
        }
        int stored = 0;
        while (!pending.isEmpty() && net.now() < until) {
            Dht.Reply r = answer(net, until, pending);
            stored += r != null && r.error == 0 ? 1 : 0;
        }
        return stored;
    }

    private boolean send(Net net, byte[] to, byte[] packet) {
        try {
            net.send(to, packet);
        } catch (IOException e) {
            return false; // that address is out of reach from here; the others may not be
        }
        sent++;
        bytes += packet.length + HEADERS;
        return true;
    }

    /**
     * The next answer to a pending query, which it settles; null when none came by {@code until}, or another
     * datagram: one from an address and port not asked is dropped before it is read, one of another transaction after.
     */
    private Dht.Reply answer(Net net, long until, Map<String, Pending> pending) throws IOException {
        byte[][] d = net.receive(until);
        if (d == null) {
            return null;
        }
        received++;
        bytes += d[1].length + HEADERS;
        boolean asked = false;
        for (Pending p : pending.values()) {
            asked |= Arrays.equals(p.node.addr, d[0]);
        }
        if (!asked) {
            dropped++;
            return null;
        }
        Dht.Reply r;
        try {
            r = Dht.reply(d[1]);
        } catch (TrException e) {
            return null;
        }
        Pending p = pending.get(Bytes.hex(r.tid));
        if (p == null || !Arrays.equals(p.node.addr, d[0])) {
            dropped++;
            return null; // not an answer to this query: a late one, or another's
        }
        pending.remove(Bytes.hex(r.tid));
        heard = true;
        r.from = p.node.addr;
        return r;
    }

    private static boolean waits(Map<String, Pending> pending, Dht.Node n) {
        for (Pending p : pending.values()) {
            if (p.node.key().equals(n.key())) {
                return true;
            }
        }
        return false;
    }

    private static byte[] tid() {
        int t = TID.incrementAndGet();
        return new byte[] {(byte) (t >>> 8), (byte) t};
    }

    private List<Dht.Node> closest(Collection<Dht.Node> nodes, int n) {
        List<Dht.Node> out = new ArrayList<>(nodes);
        Collections.sort(out, (a, b) -> closer(a.id, b.id));
        return out.size() > n ? new ArrayList<>(out.subList(0, n)) : out;
    }

    /** Below 0 when {@code a} is closer to the target than {@code b} by XOR distance. */
    private int closer(byte[] a, byte[] b) {
        for (int i = 0; i < target.length; i++) {
            int x = (a[i] ^ target[i]) & 0xff;
            int y = (b[i] ^ target[i]) & 0xff;
            if (x != y) {
                return x - y;
            }
        }
        return 0;
    }
}
