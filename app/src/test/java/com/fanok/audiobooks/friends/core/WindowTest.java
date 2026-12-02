package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/** The window's files: read strictly, applied as the relay's answers are, their MD5 kept only once applied. */
public class WindowTest {

    /** relay/tr1.py's objects (an IDENTITY, then an object of type 1) in a window file, and a deflated card shard. */
    static final String PY_OBJECTS = "57015452503111111111111111112a02003c56475aa75463e8ad1d5103a107bff3ce10be1d70dd18e74"
            + "bc09967e4d6309ba50d5f1ddc8664125531b8356621e856bd2c2428cc60c33c3579534b95ca0315679e686153babafcd1a5570000"
            + "08d09ed0bad0bdd0be0504000000825427063c23d3de63a07cfe2030ee59d436bd8ebe8636be9a223260e0733a87d12dfee80ab95a"
            + "69a87b3474eddd0ec51556b36e26a6581454a3489812953b2002017c56475aa75463e9ad1d030102032a2662f11c9d68b647982853"
            + "eddd3fd5a8b2555fbdc07514249208730bdc187572afee4361266279ecc8e67e63570e37507e964fbb3f6ffce3025560119faf0c";
    static final String PY_OBJECTS_MD5 = "25da4726d307e85a6ac862a330e72007";
    static final String PY_SHARD = "57025452503111111111111111110102015400abff35001c68747470733a2f2f6578616d706c652e6f726"
            + "72f77696e646f772f3116d09ed0bad0bdd0be20d0b220d09fd0b0d180d0b8d0b61d01056b65797c6b15d098d0bcd18f20d0a4d0b0d"
            + "0bcd0b8d0bbd0b8d18f";
    static final String PY_SHARD_MD5 = "a0faf4f7187ced060505e2eb22440c3f";
    static final String PY_PK = "03a107bff3ce10be1d70dd18e74bc09967e4d6309ba50d5f1ddc8664125531b8";
    /** tr1.py's inbox shard {@code pa.bin}: a LINK of the same owner to ShortID a1b2c3d4e5f6, pair scope. */
    static final String PY_PSHARD = "57015452503111111111111111112b018001bd56475aa7546306a1b2c3d4e5f6eaad1d0300010"
            + "2da35d3e137c6f6e0f5f7dfe976c983ebfa2a5d24a7f9bc571056e6abd521081e248af37e00860185dd0d2e025eb1d28ce4b49bcd2"
            + "d2984112fe97128af816205";
    static final String PY_PSHARD_MD5 = "b8e8fbb9c3424f532ac9529de27bdb4c";

    private final FakeRelay relay = new FakeRelay();

    @Test
    public void filesOfThePythonRelay() throws Exception {
        Window objects = Window.read(Hex.bytes(PY_OBJECTS), PY_OBJECTS_MD5);
        assertEquals(Window.OBJECTS, objects.version);
        assertEquals("1111111111111111", Hex.of(objects.relay));
        assertEquals(2, objects.objects.size());
        Window shard = Window.read(Hex.bytes(PY_SHARD), PY_SHARD_MD5.toUpperCase(java.util.Locale.ROOT));
        assertEquals(Window.CARDS, shard.version);
        assertEquals(2, shard.cards.size());
        assertEquals("Окно в Париж", shard.cards.get(0).text(Card.TITLE));
        assertEquals("ebcaa3037309", Hex.of(shard.cards.get(0).ref()));

        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        assertTrue(a.sync.stale("base.bin", PY_OBJECTS_MD5));
        assertTrue(a.sync.window("base.bin", Hex.bytes(PY_OBJECTS), PY_OBJECTS_MD5));
        assertFalse(a.sync.stale("base.bin", PY_OBJECTS_MD5));
        Identity id = a.local.identity(Hex.bytes(PY_PK));
        assertEquals("Окно", id.nick);
        assertNotNull(a.local.object(TrObject.stream(id.pk, 1, Bytes.NONE))); // verified once its key came first
        assertEquals(-1L, (long) a.local.known.get(TrObject.stream(id.pk, 1, Bytes.NONE))); // another relay's copy

        assertTrue(a.sync.window("c0.bin", Hex.bytes(PY_SHARD), PY_SHARD_MD5)); // under another shard's name
        assertNull(a.local.card(Hex.bytes("ebcaa3037309"))); // its cards are not of that shard: none kept
        assertTrue(a.sync.window("ce.bin", Hex.bytes(PY_SHARD), PY_SHARD_MD5));
        assertNotNull(a.local.card(Hex.bytes("ebcaa3037309"))); // the whole shard into the cache, at once
        assertNotNull(a.local.card(Hex.bytes("edac609f7532")));
        assertTrue(a.local.knownCards.contains("ebcaa3037309")); // never pushed back from a phone
        assertFalse(a.sync.stale("ce.bin", PY_SHARD_MD5)); // applied: not downloaded again for another ref
        assertTrue(a.sync.stale("ce.bin", "0" + PY_SHARD_MD5.substring(1)));
    }

    @Test
    public void aCardShardHoldsTwentyThousandCardsAtMost() throws Exception {
        List<byte[]> cards = new ArrayList<>();
        for (int i = 0; i < Window.CARDS_MAX; i++) {
            cards.add(new byte[] {0, 2, (byte) i, (byte) (i >> 8)});
        }
        assertEquals(Window.CARDS_MAX, Window.parse(Fixtures.cards(new byte[8], false, cards)).cards.size());
        cards.add(new byte[] {0, 0});
        try {
            Window.parse(Fixtures.cards(new byte[8], true, cards));
            fail("too many cards");
        } catch (TrException expected) {
            // refused before anything is inflated
        }
    }

    @Test
    public void friendshipRecordsComeFromTheInboxShard() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        byte[] to = Hex.bytes("a1b2c3d4e5f6");
        String link = TrObject.stream(Hex.bytes(PY_PK), Link.TYPE, to);
        assertTrue(a.sync.window("base.bin", Hex.bytes(PY_OBJECTS), PY_OBJECTS_MD5));
        assertNull(a.local.object(link)); // pair-scope objects are no longer in base.bin or now.bin
        assertTrue(a.sync.window("pa.bin", Hex.bytes(PY_PSHARD), PY_PSHARD_MD5));
        TrObject o = a.local.object(link);
        assertEquals(Link.TYPE, o.type);
        assertEquals(2, o.scope());
        assertEquals(-1L, (long) a.local.known.get(link)); // another relay's copy
        assertFalse(a.sync.stale("pa.bin", PY_PSHARD_MD5));
    }

    @Test
    public void aShardInflatesPieceByPieceUpToItsBound() throws Exception {
        byte[] deflated = Wire.deflate(new byte[100_000]);
        assertEquals(100_000, Wire.inflate(deflated, 100_000).length);
        try {
            Wire.inflate(deflated, 99_999);
            fail("over its bound");
        } catch (TrException expected) {
            // refused once the bound is passed
        }
    }

    @Test
    public void aFriendIsHeardThroughTheWindowAlone() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        for (SyncTest.Phone p : new SyncTest.Phone[] {a, b}) {
            p.sync.round(relay, false);
        }
        a.sync.add(relay, "Борис", b.code());
        for (SyncTest.Phone p : new SyncTest.Phone[] {a, b, a}) {
            p.sync.round(relay, false);
        }
        assertEquals(Peer.FRIEND, a.relation(b));
        Card book = Card.book("https://example.org/window/2", "Трудно быть богом", "Стругацкие", "", "", "", "");
        b.sync.status(new Status(Status.PLAYING, 5, false, book.ref(), 0x8000, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, book);
        List<Shelf.Entry> favorites = Collections.singletonList(new Shelf.Entry(book.ref(), Shelf.UNKNOWN, 300));
        java.util.Map<Integer, List<Shelf.Entry>> lists = new java.util.HashMap<>();
        lists.put(Shelf.FAVORITES, favorites);
        b.sync.lists(lists, Collections.singletonList(book), null);
        b.sync.round(relay, false); // a reads nothing from the relay after this: only the window

        TrObject status = relay.object(b.keys.pk, Status.TYPE, Bytes.NONE);
        TrObject page = relay.object(b.keys.pk, Shelf.TYPE, Shelf.key(Shelf.FAVORITES, 0));
        byte[] now = Fixtures.objects(relay.id, 99, Collections.singletonList(status));
        byte[] shard = Fixtures.objects(relay.id, 99, Collections.singletonList(page));
        byte[] cards = Fixtures.cards(relay.id, true, Collections.singletonList(book.raw));
        java.util.Map<String, Long> cursors = new java.util.HashMap<>(a.local.cursors);
        assertTrue(a.sync.window("now.bin", now, Window.md5(now)));
        assertTrue(a.sync.window("l" + Hex.of(b.keys.shortId).charAt(0) + ".bin", shard, Window.md5(shard)));
        assertTrue(a.sync.window("c" + Hex.of(book.ref()).charAt(0) + ".bin", cards, Window.md5(cards)));
        assertEquals(Status.PLAYING, a.peer(b).state);
        assertEquals(favorites, a.local.list(b.keys.pk, Shelf.FAVORITES));
        assertArrayEquals(book.raw, a.local.card(book.ref()));
        // the same relay: what came is known to it, and no cursor moved
        assertEquals(status.ver, (long) a.local.known.get(status.stream(b.keys.pk)));
        assertEquals(cursors, a.local.cursors);
    }

    private int caps(SyncTest.Phone p) throws TrException {
        return Identity.of(relay.object(p.keys.pk, Identity.TYPE, Bytes.NONE)).caps & Identity.CAPS_MIRROR;
    }

    @Test
    public void theConsentIsInTheIdentityAndARestoredInstallKeepsIt() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        a.sync.mirroredByDefault(); // nothing read yet
        assertNull(a.sync.mirrored());
        a.sync.round(relay, false);
        a.sync.mirroredByDefault();
        a.sync.round(relay, false);
        assertEquals(Boolean.TRUE, a.sync.mirrored());
        assertEquals(Identity.CAPS_MIRROR, caps(a));
        a.sync.mirrored(false);
        a.sync.round(relay, false);
        assertEquals(0, caps(a));

        SyncTest.Phone again = new SyncTest.Phone(a.master, "", a.local.value(Sync.POW));
        again.sync.restored(); // as the app does for an identity older than its install
        again.sync.mirroredByDefault();
        again.sync.round(relay, false);
        again.sync.round(relay, false);
        again.sync.mirroredByDefault(); // decided already, by the IDENTITY read back
        assertEquals(0, caps(a));
        assertEquals("Алиса", again.sync.nick());
        assertEquals(Boolean.FALSE, again.sync.mirrored());
        again.sync.mirrored(true);
        again.sync.round(relay, false);
        assertEquals(Identity.CAPS_MIRROR, caps(a));
        assertEquals("Алиса", Identity.of(relay.object(a.keys.pk, Identity.TYPE, Bytes.NONE)).nick);
    }

    @Test
    public void aBadFileIsRefusedAndReadAgainOnceItChanges() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        byte[] good = Hex.bytes(PY_OBJECTS);
        String md5 = PY_OBJECTS_MD5;
        assertFalse(a.sync.window("base.bin", good, "00" + md5.substring(2)));
        byte[] cut = Arrays.copyOf(good, good.length - 10);
        assertFalse(a.sync.window("base.bin", cut, Window.md5(cut)));
        byte[] big = Arrays.copyOf(good, Window.MAX + 1);
        assertFalse(a.sync.window("base.bin", big, Window.md5(big)));
        assertTrue(a.sync.stale("base.bin", md5)); // none of them was kept
        assertTrue(a.local.identities.isEmpty());
        try {
            Window.parse(Hex.bytes("5703545250311111111111111111"));
            fail("another version");
        } catch (TrException expected) {
            // refused
        }

        // a forged object inside a well-formed file: refused as from the relay, the rest read, the file done with
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        TrObject identity = new Identity(b.keys.pk, b.keys.xpk, 0, "Борис", Collections.<Field>emptyList())
                .sign(b.keys, 481000);
        byte[] raw = TrObject.sign(b.keys, Status.TYPE, Status.FLAGS, Bytes.NONE, 481001, new byte[] {1, 2, 3})
                .raw.clone();
        raw[raw.length - 1] ^= 1;
        List<TrObject> objects = new ArrayList<>(Arrays.asList(identity, TrObject.parse(raw)));
        byte[] forged = Fixtures.objects(new byte[8], 1, objects);
        assertTrue(a.sync.window("now.bin", forged, Window.md5(forged)));
        assertNotNull(a.local.identity(b.keys.pk));
        assertNull(a.local.object(TrObject.stream(b.keys.pk, Status.TYPE, Bytes.NONE)));
        assertFalse(a.sync.stale("now.bin", Window.md5(forged)));
        assertTrue(a.sync.stale("now.bin", PY_OBJECTS_MD5)); // another file under that name is read
    }
}
