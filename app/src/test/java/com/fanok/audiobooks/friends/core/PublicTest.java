package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.List;
import org.junit.Test;

/** «Сейчас в сети»: the open status (PUBLIC, type 129): its form, when it goes, what is shown, who may be asked. */
public class PublicTest {

    private final FakeRelay relay = new FakeRelay();

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    private static List<Field> install() {
        return Collections.singletonList(new Field(Status.INSTALL, new byte[] {1, 2, 3, 4}));
    }

    @Test
    public void anOpenStatusIsTheStatusPlaintextUnsealedForAnHour() throws Exception {
        Keys k = new Keys(FakeRelay.random(32));
        long ver = TrObject.minute(now());
        Status s = new Status(Status.PLAYING, 5, false, new byte[] {1, 2, 3, 4, 5, 6}, 1000, 2, install());
        TrObject o = s.open(k, ver);
        assertEquals(129, o.type);
        assertEquals(0x18, o.flags);
        assertEquals(0, o.scope());
        assertEquals(0, o.key.length);
        assertEquals(ver + 64, o.expiry());
        Status open = Status.decode(o.body); // only the state, the book, the position and dt: no speed, no fields
        assertArrayEquals(new Status(Status.PLAYING, 0, false, s.book, 1000, 2, Collections.<Field>emptyList())
                .encode(), o.body);
        assertEquals(0, open.speed);
        assertTrue(open.fields.isEmpty());
        assertTrue(o.signedBy(k.pk));
        long wall = now() * 1000;
        assertNotNull(Status.shown(o, wall));
        TrObject older = TrObject.sign(k, Status.PUBLIC, Status.PUBLIC_FLAGS, Bytes.NONE, ver, s.encode());
        assertNotNull(Status.shown(older, wall)); // the first shape, with its fields, is read as well
        assertNull(Status.shown(o, wall + 65 * 60_000)); // expired
        assertNull(Status.shown(new Status(Status.PLAYING, 5, true, s.book, 0, 0, install()).open(k, ver), wall));
        assertNull(Status.shown(new Status(Status.IDLE, 5, false, s.book, 0, 0, install()).open(k, ver), wall));
        assertNull(Status.shown(new Status(Status.PAUSED, 5, false, new byte[6], 0, 0, install()).open(k, ver), wall));
        assertNull(Status.shown(new Status(Status.PAUSED, 5, false, s.book, 0, 30, install()).open(k, ver), wall));
        assertNotNull(Status.shown(new Status(Status.PAUSED, 5, false, s.book, 0, 20, install()).open(k, ver), wall));
        assertNull(Status.shown(TrObject.sign(k, Status.TYPE, Status.FLAGS, Bytes.NONE, ver, s.encode()), wall));
    }

    private static Card book(String title) throws TrException {
        return Card.book("https://example.org/open/" + title.hashCode(), title, "Автор", "", "", "", "");
    }

    private void playing(SyncTest.Phone p, Card book) {
        p.sync.status(new Status(Status.PLAYING, 5, false, book.ref(), 0x4000, 0, Collections.<Field>emptyList()),
                now(), book);
    }

    private TrObject open(SyncTest.Phone p) {
        return relay.object(p.keys.pk, Status.PUBLIC, Bytes.NONE);
    }

    @Test
    public void itGoesWithTheStatusOnlyWhileOnAndSaysLeftOnceWhenSwitchedOff() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        a.sync.round(relay, false);
        playing(a, book("Гиперион"));
        a.sync.round(relay, false);
        assertNull(open(a)); // off by default

        a.sync.open(true);
        playing(a, book("Эндимион"));
        a.sync.round(relay, false);
        TrObject o = open(a);
        assertEquals(relay.object(a.keys.pk, Status.TYPE, Bytes.NONE).ver, o.ver); // in the same batch
        assertFalse(Status.decode(o.body).left);
        assertNull(Field.find(Status.decode(o.body).fields, Status.INSTALL)); // the install number stays sealed

        a.sync.open(false);
        a.sync.round(relay, false);
        TrObject left = open(a);
        assertTrue(left.ver > o.ver);
        assertTrue(Status.decode(left.body).left);
        playing(a, book("Падение Гипериона"));
        a.sync.round(relay, false);
        assertEquals(left.ver, open(a).ver); // and then nothing: it expires by itself
    }

    @Test
    public void aStrangerSeesWhoListensOpenlyAndMayAskThem() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        a.sync.round(relay, false);
        b.sync.round(relay, false);
        a.sync.open(true);
        Card book = book("Солярис");
        playing(a, book);
        a.sync.round(relay, false);

        b.sync.round(relay, false); // the open network: identities and open statuses
        TrObject o = b.local.object(TrObject.stream(a.keys.pk, Status.PUBLIC, Bytes.NONE));
        assertNotNull(o);
        Status s = Status.shown(o, now() * 1000);
        assertArrayEquals(book.ref(), s.book);
        b.sync.fetch(relay, Collections.singletonList(s.book));
        assertEquals("Солярис", Card.parse(b.local.card(s.book)).text(Card.TITLE));
        assertEquals(Peer.NONE, b.relation(a));

        b.sync.befriend(a.keys.pk); // a request to someone taken from «Сейчас в сети»
        b.sync.round(relay, false);
        a.sync.round(relay, false);
        assertEquals(Peer.INCOMING, a.relation(b));
        assertEquals(Peer.OUTGOING, b.relation(a));
    }

    private int links(SyncTest.Phone p) {
        int n = 0;
        for (TrObject o : relay.received) {
            n += o.type == Link.TYPE && java.util.Arrays.equals(o.owner, p.keys.shortId) ? 1 : 0;
        }
        return n;
    }

    @Test
    public void aRequestIsSentOnceAndAcceptsOneOfTheirs() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        a.sync.round(relay, false);
        b.sync.round(relay, false);
        b.sync.round(relay, false); // b knows a from the catalogue
        b.sync.request(a.keys.pk);
        b.sync.round(relay, false);
        int sent = links(b);
        long ver = b.sync.num(Sync.VER, 0);
        b.sync.request(a.keys.pk); // twice: nothing more
        b.sync.round(relay, false);
        assertEquals(sent, links(b));
        assertEquals(ver, b.sync.num(Sync.VER, 0));
        assertEquals(Peer.OUTGOING, b.relation(a));

        a.sync.round(relay, false);
        assertEquals(Peer.INCOMING, a.relation(b));
        a.sync.request(b.keys.pk); // theirs waiting: an acceptance
        a.sync.round(relay, false);
        b.sync.round(relay, false);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Peer.FRIEND, b.relation(a));
        int friends = links(a);
        a.sync.request(b.keys.pk); // friends: nothing
        a.sync.round(relay, false);
        assertEquals(friends, links(a));
    }

    private boolean readsAll() {
        for (Wire.Sub sub : relay.asked.get(relay.asked.size() - 1)) {
            if (sub.kind == Wire.Sub.ALL) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void onAMeteredNetworkTheOpenNetworkIsReadOnlyWhileOnScreen() throws Exception {
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        b.sync.round(relay, true);
        assertFalse(readsAll());
        b.sync.around(true);
        b.sync.round(relay, true);
        assertTrue(readsAll());
        b.sync.around(false);
        b.sync.round(relay, true);
        assertFalse(readsAll());
        b.sync.round(relay, false);
        assertTrue(readsAll()); // unmetered: always
    }
}
