package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.TreeMap;
import org.junit.Test;

/** The lookup against a scripted DHT on a virtual clock: nodes that answer, that never do, that lie or lag behind. */
public class LookupTest {

    /**
     * A DHT of {@code n} nodes, the same for the same seed; each answers a {@code get} with the 8 closest to the target
     * it knows: all of them.
     */
    static final class FakeDht implements Lookup.Net {
        final class Node {
            final byte[] id = bytes(random, 20);
            final byte[] addr;
            final byte[] token = bytes(random, 4);
            boolean silent;
            /** What it stores, and what it answers in its place when set (a liar's). */
            Dht.Item stored;
            Dht.Item serves;
            final List<byte[]> tokensPut = new ArrayList<>();

            Node(int i) {
                addr = new byte[] {5, (byte) (i >> 8), (byte) i, 1, 0x1a, (byte) 0xe1};
            }
        }

        private final class Event {
            final long at;
            final byte[] from;
            final byte[] data;

            Event(long at, byte[] from, byte[] data) {
                this.at = at;
                this.from = from;
                this.data = data;
            }
        }

        long clock = 1_000_000;
        /** A node whose answers come from another address (none when null). */
        byte[] spoof;
        final List<Node> nodes = new ArrayList<>();
        private final Map<String, Node> byAddr = new HashMap<>();
        private final PriorityQueue<Event> queue = new PriorityQueue<>((a, b) -> Long.compare(a.at, b.at));
        private final Random random;
        int queries;
        /** When each query went out, on the virtual clock. */
        final List<Long> sentAt = new ArrayList<>();

        FakeDht(int n) {
            this(n, 1);
        }

        FakeDht(int n, long seed) {
            random = new Random(seed);
            for (int i = 0; i < n; i++) {
                Node node = new Node(i);
                nodes.add(node);
                byAddr.put(Hex.of(node.addr), node);
            }
        }

        /** The nodes sorted by distance to {@code target}. */
        List<Node> closest(byte[] target) {
            List<Node> out = new ArrayList<>(nodes);
            Collections.sort(out, (a, b) -> {
                for (int i = 0; i < 20; i++) {
                    int x = (a.id[i] ^ target[i]) & 0xff;
                    int y = (b.id[i] ^ target[i]) & 0xff;
                    if (x != y) {
                        return x - y;
                    }
                }
                return 0;
            });
            return out;
        }

        /** Four nodes to start from, by address only, as the routers are. */
        List<Dht.Node> routers() {
            List<Dht.Node> out = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                out.add(new Dht.Node(null, nodes.get(i * 7).addr));
            }
            return out;
        }

        @Override
        public long now() {
            return clock;
        }

        @Override
        public void send(byte[] to, byte[] packet) {
            Node n = byAddr.get(Hex.of(to));
            queries++;
            sentAt.add(clock);
            if (n == null || n.silent) {
                return;
            }
            try {
                Map<String, Object> q = Bencode.dict(Bencode.decode(packet));
                Map<String, Object> a = Bencode.dict(q.get("a"));
                assertEquals(1L, q.get("ro"));
                Map<String, Object> r = new TreeMap<>();
                r.put("id", n.id);
                if ("get".equals(new String(Bencode.bytes(q, "q"), "ISO-8859-1"))) {
                    ByteArrayOutputStream compact = new ByteArrayOutputStream();
                    for (Node c : closest(Bencode.bytes(a, "target")).subList(0, 8)) {
                        compact.write(c.id);
                        compact.write(c.addr);
                    }
                    r.put("nodes", compact.toByteArray());
                    r.put("token", n.token);
                    Dht.Item item = n.serves != null ? n.serves : n.stored;
                    if (item != null) {
                        r.put("k", item.pk);
                        r.put("seq", item.seq);
                        r.put("sig", item.sig);
                        r.put("v", item.v);
                    }
                    reply(n, q, "r", r);
                    return;
                }
                n.tokensPut.add(Bencode.bytes(a, "token"));
                Dht.Item item = new Dht.Item(Bencode.bytes(a, "k"), Bencode.bytes(a, "salt"), (Long) a.get("seq"),
                        Bencode.bytes(a, "v"), Bencode.bytes(a, "sig"));
                if (!java.util.Arrays.equals(n.token, Bencode.bytes(a, "token")) || !item.valid()) {
                    reply(n, q, "e", java.util.Arrays.asList(203L, "bad"));
                } else if (n.stored != null && item.seq < n.stored.seq) {
                    reply(n, q, "e", java.util.Arrays.asList(302L, "seq less than current"));
                } else {
                    n.stored = item;
                    reply(n, q, "r", r);
                }
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        private void reply(Node n, Map<String, Object> q, String y, Object body) {
            Map<String, Object> m = new TreeMap<>();
            m.put("t", q.get("t"));
            m.put("y", y);
            m.put(y, body);
            byte[] from = java.util.Arrays.equals(n.addr, spoof) ? new byte[] {7, 7, 7, 7, 0x1a, (byte) 0xe1} : n.addr;
            queue.add(new Event(clock + 40 + (n.addr[2] & 0x3f), from, Bencode.encode(m)));
        }

        @Override
        public byte[][] receive(long until) {
            Event e = queue.peek();
            if (e == null || e.at > until) {
                clock = Math.max(clock, until);
                return null;
            }
            queue.poll();
            clock = Math.max(clock, e.at);
            return new byte[][] {e.from, e.data};
        }
    }

    /** Fixed seeds: every test sees the same DHT, keys and ids on every run. */
    private final Random random = new Random(7);
    private final Keys owner = new Keys(bytes(random, 32));
    private final byte[] me = bytes(random, 20);

    static byte[] bytes(Random random, int n) {
        byte[] b = new byte[n];
        random.nextBytes(b);
        return b;
    }

    private Dht.Item item(long seq) {
        return Dht.Item.sign(owner, Dht.SALT, seq, new byte[] {1, (byte) seq});
    }

    @Test
    public void findsTheNewestRecordAmongTheClosestAndStoresWithThem() throws Exception {
        FakeDht dht = new FakeDht(300);
        List<FakeDht.Node> closest = dht.closest(Dht.target(owner.pk, Dht.SALT));
        for (int i = 0; i < 8; i++) {
            closest.get(i).stored = item(i < 3 ? 7 : 3); // some lag behind
        }
        Lookup l = Lookup.get(dht, me, owner.pk, Dht.SALT, dht.routers());
        assertTrue(l.heard);
        assertEquals(7, l.item.seq);
        assertEquals(0, l.refused);
        assertTrue("a few hops, not the whole DHT: " + l.sent, l.sent < 40);
        assertTrue(l.ms < Lookup.TOTAL);
        assertEquals(8, l.tokens.size());
        List<String> expected = new ArrayList<>();
        for (FakeDht.Node n : closest.subList(0, 8)) {
            expected.add(Hex.of(n.addr));
        }
        List<String> got = new ArrayList<>();
        for (Dht.Node n : l.tokens.keySet()) {
            got.add(Hex.of(n.addr));
        }
        assertEquals(expected, got);

        assertEquals(8, l.put(dht, me, item(8), Long.MAX_VALUE));
        for (FakeDht.Node n : closest.subList(0, 8)) {
            assertEquals(8, n.stored.seq);
            assertArrayEquals(n.token, n.tokensPut.get(0)); // each node's own token went back to it
        }
        assertEquals(0, l.put(dht, me, item(7), Long.MAX_VALUE)); // a lower seq is refused (302)
        assertEquals(0, l.put(dht, me, item(9), dht.now())); // the round's time is up: nothing goes
        assertEquals(8, closest.get(0).stored.seq);
    }

    @Test
    public void nodesThatNeverAnswerArePassedOver() throws Exception {
        FakeDht dht = new FakeDht(300);
        List<FakeDht.Node> closest = dht.closest(Dht.target(owner.pk, Dht.SALT));
        for (int i = 0; i < 3; i++) {
            closest.get(i).silent = true;
        }
        closest.get(5).stored = item(4);
        Lookup l = Lookup.get(dht, me, owner.pk, Dht.SALT, dht.routers());
        assertEquals(4, l.item.seq);
        assertEquals(8, l.tokens.size());
        for (Dht.Node n : l.tokens.keySet()) {
            for (int i = 0; i < 3; i++) {
                assertFalse(Hex.of(n.addr).equals(Hex.of(closest.get(i).addr)));
            }
        }
        assertTrue(l.ms >= Lookup.TIMEOUT); // the silent ones were waited for, once
    }

    @Test
    public void aDhtThatNeverAnswersIsLeftAfterFiveSeconds() throws Exception {
        FakeDht dht = new FakeDht(50);
        for (FakeDht.Node n : dht.nodes) {
            n.silent = true;
        }
        Lookup l = Lookup.get(dht, me, owner.pk, Dht.SALT, dht.routers());
        assertFalse(l.heard);
        assertNull(l.item);
        assertTrue(l.tokens.isEmpty());
        assertEquals(4, l.sent); // the routers, then nothing more to ask
        assertTrue(l.ms <= Lookup.SILENT);

        Lookup none = Lookup.get(dht, me, owner.pk, Dht.SALT, Collections.<Dht.Node>emptyList());
        assertFalse(none.heard);
        assertEquals(0, none.sent);
    }

    @Test
    public void theRoundsTimeEndsALookup() throws Exception {
        for (long seed = 1; seed <= 20; seed++) { // the contract, whatever the topology: nothing goes out at its end
            FakeDht dht = new FakeDht(300, seed);
            long until = dht.now() + 100; // what is left of the round's 30 s
            Lookup l = Lookup.get(dht, me, owner.pk, Dht.SALT, dht.routers(), Collections::emptyList, until);
            assertTrue(l.ms <= 100);
            assertTrue(l.sent >= Lookup.ALPHA);
            for (long at : dht.sentAt) {
                assertTrue("a query at " + (at - until) + " ms past the end", at < until);
            }
            assertTrue(dht.now() <= until);
        }
    }

    @Test
    public void keptNodesThatAreGoneGiveWayToTheRouters() throws Exception {
        FakeDht dht = new FakeDht(300);
        dht.closest(Dht.target(owner.pk, Dht.SALT)).get(0).stored = item(3);
        List<Dht.Node> gone = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            gone.add(new Dht.Node(bytes(random, 20), new byte[] {9, 9, 9, (byte) i, 0x1a, (byte) 0xe1}));
        }
        int[] asked = {0};
        Lookup l = Lookup.get(dht, me, owner.pk, Dht.SALT, gone, () -> {
            asked[0]++;
            return dht.routers();
        }, Long.MAX_VALUE);
        assertEquals(1, asked[0]); // only once the kept ones were silent
        assertTrue(l.heard);
        assertEquals(3, l.item.seq);

        Lookup fine = Lookup.get(dht, me, owner.pk, Dht.SALT, dht.routers(), () -> {
            throw new AssertionError("not asked while the kept nodes answer");
        }, Long.MAX_VALUE);
        assertTrue(fine.heard);
    }

    @Test
    public void whatComesFromWhereNothingWasAskedIsDroppedUnread() throws Exception {
        FakeDht dht = new FakeDht(300);
        FakeDht.Node liar = dht.nodes.get(7); // a router: asked first
        dht.spoof = liar.addr; // answers, as if from another node, every query sent to it
        dht.closest(Dht.target(owner.pk, Dht.SALT)).get(2).stored = item(4);
        Lookup l = Lookup.get(dht, me, owner.pk, Dht.SALT, dht.routers());
        assertTrue(l.dropped > 0);
        assertEquals(4, l.item.seq);
    }

    @Test
    public void forgedAndForeignValuesAreRefused() throws Exception {
        FakeDht dht = new FakeDht(300);
        List<FakeDht.Node> closest = dht.closest(Dht.target(owner.pk, Dht.SALT));
        Keys other = new Keys(bytes(random, 32));
        closest.get(0).serves = Dht.Item.sign(other, Dht.SALT, 99, new byte[] {1}); // signed, by another key
        Dht.Item good = item(9);
        closest.get(1).serves = new Dht.Item(owner.pk, Dht.SALT, 50, good.v, good.sig); // its seq raised
        closest.get(2).stored = item(5);
        closest.get(3).stored = good;
        Lookup l = Lookup.get(dht, me, owner.pk, Dht.SALT, dht.routers());
        assertEquals(9, l.item.seq);
        assertArrayEquals(good.sig, l.item.sig);
        assertEquals(2, l.refused);
    }
}
