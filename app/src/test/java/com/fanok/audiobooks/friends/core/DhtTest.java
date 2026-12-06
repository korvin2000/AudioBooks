package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Test;

/** BEP 44 by its own vectors, the KRPC messages, and the owner's record: what it holds, its size, its seq. */
public class DhtTest {

    /** BEP 44's test vectors: "Hello World!" at seq 1, without and with the salt "foobar". */
    private static final byte[] PK = Hex.bytes("77ff84905a91936367c01360803104f92432fcd904a43511876df5cdf3e7e548");
    private static final byte[] SIG = Hex.bytes("305ac8aeb6c9c151fa120f120ea2cfb923564e11552d06a5d856091e5e853cff"
            + "1260d3f39e4999684aa92eb73ffd136e6f4f3ecbfda0ce53a1608ecd7ae21f01");
    private static final byte[] SALTED_SIG = Hex.bytes("6834284b6b24c3204eb2fea824d82f88883a3d95e8b4a21b8c0ded553d17d17d"
            + "df9a8a7104b1258f30bed3787e6cb896fca78c58f8e03b5f18f14951a87d9a08");
    private static final byte[] HELLO = latin1("Hello World!");
    private static final byte[] FOOBAR = latin1("foobar");

    private final FakeRelay relay = new FakeRelay();

    private static byte[] latin1(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String text(byte[] b) {
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    @Test
    public void bep44Vectors() {
        assertEquals("3:seqi1e1:v12:Hello World!", text(Dht.signed(new byte[0], 1, HELLO)));
        assertEquals("4:salt6:foobar3:seqi1e1:v12:Hello World!", text(Dht.signed(FOOBAR, 1, HELLO)));
        assertTrue(new Dht.Item(PK, new byte[0], 1, HELLO, SIG).valid());
        assertTrue(new Dht.Item(PK, FOOBAR, 1, HELLO, SALTED_SIG).valid());
        assertFalse(new Dht.Item(PK, FOOBAR, 2, HELLO, SALTED_SIG).valid()); // the seq is signed
        assertFalse(new Dht.Item(PK, new byte[0], 1, HELLO, SALTED_SIG).valid()); // and the salt
        assertEquals("4a533d47ec9c7d95b1ad75f576cffc641853b750", Hex.of(Dht.target(PK, new byte[0])));
        assertEquals("411eba73b6f087ca51a3795d9c8c938d365e32c1", Hex.of(Dht.target(PK, FOOBAR)));

        Keys keys = new Keys(FakeRelay.random(32));
        Dht.Item mine = Dht.Item.sign(keys, Dht.SALT, 482000, HELLO);
        assertTrue(mine.valid());
        assertFalse(new Dht.Item(PK, Dht.SALT, mine.seq, mine.v, mine.sig).valid()); // another key
        assertFalse(Dht.Item.sign(keys, Dht.SALT, 1, new byte[Dht.ITEM]).valid()); // over 1000 bytes bencoded
    }

    @Test
    public void readOnlyQueriesAndTheirAnswers() throws Exception {
        byte[] id = new byte[20];
        Arrays.fill(id, (byte) 'i');
        byte[] target = new byte[20];
        Arrays.fill(target, (byte) 't');
        String i = text(id);
        assertEquals("d1:ad2:id20:" + i + "6:target20:" + text(target) + "e1:q3:get2:roi1e1:t2:aa1:y1:qe",
                text(Dht.get(latin1("aa"), id, target)));
        Dht.Item item = new Dht.Item(PK, FOOBAR, 1, HELLO, SALTED_SIG);
        assertEquals("d1:ad2:id20:" + i + "1:k32:" + text(PK) + "4:salt6:foobar3:seqi1e3:sig64:" + text(SALTED_SIG)
                + "5:token3:tok1:v12:Hello World!e1:q3:put2:roi1e1:t2:bb1:y1:qe",
                text(Dht.put(latin1("bb"), id, item, latin1("tok"))));

        byte[] nodes = Bytes.cat(id, new byte[] {5, 6, 7, 8, 0x1a, (byte) 0xe1}, target,
                new byte[] {(byte) 192, (byte) 168, 1, 1, 0x1a, (byte) 0xe1}, target, new byte[] {9, 9, 9, 9, 0, 0},
                new byte[] {1, 2, 3}); // a private address, no port, a stray tail: only the first is kept
        Map<String, Object> r = new TreeMap<>();
        r.put("id", id);
        r.put("nodes", nodes);
        r.put("token", latin1("tok"));
        r.put("k", PK);
        r.put("seq", 1L);
        r.put("sig", SALTED_SIG);
        r.put("v", HELLO);
        Dht.Reply reply = Dht.reply(answer("aa", "r", r));
        assertEquals("aa", text(reply.tid));
        assertEquals(0, reply.error);
        assertEquals(1, reply.nodes.size());
        assertArrayEquals(new byte[] {5, 6, 7, 8, 0x1a, (byte) 0xe1}, reply.nodes.get(0).addr);
        assertEquals("tok", text(reply.token));
        assertTrue(reply.item(FOOBAR).valid());

        assertEquals(302, Dht.reply(answer("aa", "e", Arrays.asList(302L, "seq less than current"))).error);
        for (byte[] bad : new byte[][] {Dht.get(latin1("aa"), id, target), latin1("d1:t2:aa1:y1:re"),
                answer("aa", "r", Collections.singletonMap("id", new byte[19]))}) {
            try {
                Dht.reply(bad);
                fail("not an answer: " + text(bad));
            } catch (TrException expected) {
                // refused
            }
        }
    }

    static byte[] answer(String tid, String y, Object body) {
        Map<String, Object> m = new TreeMap<>();
        m.put("t", tid);
        m.put("y", y);
        m.put(y, body);
        return Bencode.encode(m);
    }

    // ---- the record ----

    private static TrObject object(Keys k, long type, int flags, byte[] key, long ver, int size) throws TrException {
        return TrObject.sign(k, type, flags, key, ver, new byte[size]);
    }

    private static void hold(MemoryLocal local, Keys k, TrObject o) {
        local.object(o.stream(k.pk), k.pk, o, true);
    }

    /** Me with my STATUS, IDENTITY, a page and 3 LINKs, and 10 friends with a STATUS each, and a stranger's. */
    private static List<TrObject> fill(MemoryLocal local, Keys me, int body) throws TrException {
        List<TrObject> expected = new ArrayList<>();
        TrObject status = object(me, Status.TYPE, Status.FLAGS, Bytes.NONE, 100, body);
        hold(local, me, status);
        expected.add(status);
        hold(local, me, new Identity(me.pk, me.xpk, 0, "я", Collections.<Field>emptyList()).sign(me, 99));
        hold(local, me, object(me, Shelf.TYPE, Shelf.FLAGS, Shelf.key(Shelf.FAVORITES, 0), 98, body));
        TrObject[] links = new TrObject[3];
        for (int i = 0; i < 3; i++) {
            links[i] = object(me, Link.TYPE, Link.FLAGS, FakeRelay.random(6), new long[] {101, 103, 102}[i], body);
            hold(local, me, links[i]);
        }
        expected.addAll(Arrays.asList(links[1], links[2], links[0]));
        List<TrObject> friends = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Keys f = new Keys(FakeRelay.random(32));
            Peer p = new Peer(f.pk);
            p.out = true;
            p.in = true;
            local.peer(p);
            TrObject o = object(f, Status.TYPE, Status.FLAGS, Bytes.NONE, 200 + i, body);
            hold(local, f, o);
            friends.add(0, o);
        }
        expected.addAll(friends.subList(0, 8));
        Keys stranger = new Keys(FakeRelay.random(32));
        hold(local, stranger, object(stranger, Status.TYPE, Status.FLAGS, Bytes.NONE, 300, body));
        return expected;
    }

    private static List<String> hexes(List<TrObject> objects) {
        List<String> out = new ArrayList<>();
        for (TrObject o : objects) {
            out.add(Hex.of(o.raw));
        }
        return out;
    }

    @Test
    public void theRecordHoldsMyStatusMyLinksAndEightFriendsStatusesWithin990Bytes() throws Exception {
        MemoryLocal local = new MemoryLocal();
        Keys me = new Keys(FakeRelay.random(32));
        List<TrObject> expected = fill(local, me, 1);
        byte[] v = Dht.record(local, me, null, null);
        assertEquals(1, v[0]);
        assertEquals(hexes(expected), hexes(Dht.objects(v)));

        MemoryLocal big = new MemoryLocal();
        expected = fill(big, me, 100); // objects of some 180 bytes: the first five fit
        v = Dht.record(big, me, null, null);
        assertTrue(v.length <= Dht.RECORD);
        assertEquals(hexes(expected.subList(0, 5)), hexes(Dht.objects(v)));
        assertTrue(Dht.Item.sign(me, Dht.SALT, 1, v).valid());

        for (byte[] bad : new byte[][] {new byte[0], {2}, {1, 0}, new byte[Dht.RECORD + 1]}) {
            try {
                Dht.objects(bad);
                fail("not a record");
            } catch (TrException expectedRefusal) {
                // refused
            }
        }
    }

    @Test
    public void theSeqMovesWithTheContentOnlyAndNeverBelowTheDht() throws Exception {
        assertEquals(500, Dht.seq(0, true, 500, -1, false));
        assertEquals(500, Dht.seq(500, false, 900, -1, false)); // unchanged: the same seq
        assertEquals(501, Dht.seq(500, true, 400, -1, false)); // a clock behind
        assertEquals(900, Dht.seq(500, true, 900, -1, false));
        assertEquals(700, Dht.seq(500, false, 900, 700, true)); // a restored install goes on from the DHT's
        assertEquals(701, Dht.seq(500, false, 900, 700, false));
        assertEquals(901, Dht.seq(500, true, 900, 900, false));

        MemoryLocal local = new MemoryLocal();
        Keys me = new Keys(FakeRelay.random(32));
        fill(local, me, 1);
        assertTrue(Dht.changed(local, me, null, null));
        Dht.Item first = Dht.mine(local, me, null,482000, null);
        assertEquals(482000, first.seq);
        assertFalse(Dht.changed(local, me, null, null));
        Dht.Item again = Dht.mine(local, me, null,482005, null);
        assertEquals(first.seq, again.seq);
        assertArrayEquals(first.sig, again.sig);

        hold(local, me, object(me, Status.TYPE, Status.FLAGS, Bytes.NONE, 104, 1));
        assertTrue(Dht.changed(local, me, null, null));
        assertEquals(482001, Dht.mine(local, me, null,482000, null).seq);
        Dht.Item held = Dht.Item.sign(me, Dht.SALT, 490000, new byte[] {1});
        assertEquals(490001, Dht.mine(local, me, null,482000, held).seq); // another install of mine went further
        assertEquals(490001, Dht.mine(local, me, null,482000, null).seq);
    }

    @Test
    public void theWeeklyReReadHoldsNothingOfMineBack() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        a.sync.round(relay, false);
        a.sync.put(Sync.REREAD, 1); // the last full re-read: long ago
        a.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], 1, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        a.sync.round(relay, false);
        assertTrue(a.sync.num(Sync.REREAD, 0) > 1); // it ran
        assertEquals(0, a.sync.num(Sync.CATCHUP, 0)); // and held nothing back: no catch-up
        TrObject status = relay.object(a.keys.pk, Status.TYPE, Bytes.NONE);
        assertNotNull(status); // sealed and sent in the same round
        assertEquals(Hex.of(status.raw), Hex.of(Dht.objects(Dht.record(a.local, a.keys, null, null)).get(0).raw));
    }

    // ---- a record read ----

    private void rounds(SyncTest.Phone... phones) throws IOException {
        for (SyncTest.Phone p : phones) {
            p.sync.round(relay, false);
        }
    }

    @Test
    public void aFriendsRecordIsTakenInAndPassedOnToTheRelay() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        SyncTest.Phone c = new SyncTest.Phone("Вера");
        rounds(a, b, c);
        a.sync.add(relay, "Борис", b.code());
        c.sync.add(relay, "Борис", b.code());
        rounds(a, b, c, a, b, c);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Peer.FRIEND, c.relation(b));
        c.sync.status(new Status(Status.PAUSED, 5, false, new byte[6], 7, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        rounds(c, b);

        // Борис's relay is out of reach: his new status is sealed all the same, and goes into his record
        Sync.Transport cut = request -> {
            throw new IOException("no route");
        };
        Card book = Card.book("https://example.org/dht/1", "Понедельник начинается в субботу", "", "", "", "", "");
        b.sync.status(new Status(Status.PLAYING, 5, false, book.ref(), 100, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, book);
        for (int i = 0; i < 2; i++) {
            try {
                b.sync.round(cut, false);
            } catch (IOException expected) {
                // the round fails; what it sealed stays
            }
        }
        Dht.Item record = Dht.mine(b.local, b.keys, null, TrObject.minute(System.currentTimeMillis() / 1000), null);
        List<TrObject> inside = Dht.objects(record.v);
        assertEquals(Status.TYPE, inside.get(0).type);
        assertNull(relay.object(b.keys.pk, Status.TYPE, Bytes.NONE));
        String vera = TrObject.stream(c.keys.pk, Status.TYPE, Bytes.NONE);
        assertTrue(hexes(inside).contains(Hex.of(b.local.object(vera).raw))); // a friend's status rides along

        a.local.objects.remove(vera);
        assertTrue(a.sync.dht(record));
        assertEquals(Status.PLAYING, a.peer(b).state);
        assertArrayEquals(book.ref(), a.peer(b).book);
        assertNotNull(a.local.object(vera)); // verified by the key the catalogue gave, though no friend of a's
        rounds(a);
        assertEquals(inside.get(0).ver, relay.object(b.keys.pk, Status.TYPE, Bytes.NONE).ver); // a was the relay

        Keys stranger = new Keys(FakeRelay.random(32));
        TrObject unknown = object(stranger, Status.TYPE, Status.FLAGS, Bytes.NONE, 5, 3);
        assertTrue(a.sync.dht(Dht.Item.sign(b.keys, Dht.SALT, record.seq + 1, Bytes.cat(new byte[] {1},
                unknown.raw))));
        assertEquals(Hex.of(unknown.raw), Hex.of(a.local.orphans.get(a.local.orphans.size() - 1).raw));
        assertFalse(a.sync.dht(Dht.Item.sign(b.keys, Dht.SALT, record.seq + 2, new byte[] {2})));
    }
}
