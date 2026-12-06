package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.Test;

/** Rounds of several phones against one store that keeps the node's rules: the cases that would hurt. */
public class SyncTest {

    private final FakeRelay relay = new FakeRelay();

    /** One install: its own state, keys and logic. */
    static final class Phone {
        final MemoryLocal local = new MemoryLocal();
        final byte[] master;
        final Keys keys;
        final Sync sync;
        /** What a completed catch-up runs (the app keeps a restored install's number there). */
        Runnable caughtUp = () -> {
        };
        /** How far this phone's clock runs ahead (ms). */
        long skew;

        Phone(byte[] master, String nick, byte[] pow) {
            this.master = master;
            keys = new Keys(master);
            Sync.create(local, master, nick);
            local.value(Sync.POW, pow);
            sync = new Sync(local, keys, FakeRelay.random(4), () -> System.currentTimeMillis() + skew,
                    () -> caughtUp.run());
        }

        Phone(String nick) {
            this(FakeRelay.random(32), nick, new byte[4]);
        }

        String code() {
            return AddCode.of(keys.pk, keys.codeSecret(sync.code())).toString();
        }

        Peer peer(Phone other) {
            Peer p = local.peer(other.keys.pk);
            return p == null ? new Peer(other.keys.pk) : p;
        }

        int relation(Phone other) {
            return peer(other).relation();
        }
    }

    private void rounds(Phone... phones) throws IOException {
        for (Phone p : phones) {
            p.sync.round(relay, false);
        }
    }

    private void friends(Phone a, Phone b) throws IOException {
        rounds(a, b);
        assertEquals(Sync.Added.DONE, a.sync.add(relay, b.sync.nick(), b.code()));
        rounds(a, b, a);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Peer.FRIEND, b.relation(a));
    }

    private static Status playing(byte[] book, int pos) {
        return new Status(Status.PLAYING, 5, false, book, pos, 0, Collections.<Field>emptyList());
    }

    private static Card card(String key, String title) throws TrException {
        return Card.book(key, title, "Автор", "Чтец", "https://example.org/c.jpg", "Фантастика", "10:00:00");
    }

    private long now() {
        return System.currentTimeMillis() / 1000;
    }

    private int sentBy(Phone p, long type) {
        int n = 0;
        for (TrObject o : relay.received) {
            n += Arrays.equals(o.owner, p.keys.shortId) && o.type == type ? 1 : 0;
        }
        return n;
    }

    @Test
    public void aCurrentCodeIsConsentAndNeedsNoAnswer() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        rounds(a, b);
        assertTrue(a.sync.registered() && b.sync.registered());
        assertEquals(Sync.Added.BAD_CODE, a.sync.add(relay, "Борис", "K3F9-T7Q"));
        assertEquals(Sync.Added.NOT_FOUND, a.sync.add(relay, "Боря", b.code()));
        assertEquals(Sync.Added.SELF, a.sync.add(relay, "алиса", a.code()));
        assertEquals(Sync.Added.DONE, a.sync.add(relay, " бОрис ", b.code().toLowerCase(Locale.ROOT)));
        assertEquals(Peer.OUTGOING, a.relation(b));
        rounds(a, b); // Boris accepts by the code and answers in the same round
        assertEquals(Peer.FRIEND, b.relation(a));
        rounds(a);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Sync.Added.ALREADY, a.sync.add(relay, "Борис", b.code()));

        Phone c = new Phone("Вера"); // a revoked code is a plain request
        String old = b.code();
        b.sync.newCode();
        assertFalse(old.equals(b.code()));
        rounds(c);
        assertEquals(Sync.Added.DONE, c.sync.add(relay, "Борис", old));
        rounds(c, b);
        assertEquals(Peer.INCOMING, b.relation(c));
    }

    @Test
    public void aPlainRequestWaitsForTheAnswer() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        rounds(a, b);
        assertEquals(1, a.sync.search(relay, "бор").size());
        assertTrue(a.sync.search(relay, "али").isEmpty()); // not oneself
        a.sync.befriend(b.keys.pk);
        rounds(a, b);
        assertEquals(Peer.OUTGOING, a.relation(b));
        assertEquals(Peer.INCOMING, b.relation(a));
        b.sync.befriend(a.keys.pk);
        rounds(b, a);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Peer.FRIEND, b.relation(a));
    }

    @Test
    public void aDeclinedRequestStaysHiddenUntilANewerOne() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        rounds(a, b);
        a.sync.search(relay, "Борис");
        a.sync.befriend(b.keys.pk);
        rounds(a, b);
        b.sync.decline(a.keys.pk);
        assertEquals(Peer.NONE, b.relation(a));
        rounds(a, b, a, b);
        assertEquals(Peer.NONE, b.relation(a));
        a.sync.befriend(b.keys.pk); // asked again: a newer version
        rounds(a, b);
        assertEquals(Peer.INCOMING, b.relation(a));
    }

    @Test
    public void removalReachesTheOtherSide() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        Card book = card("https://example.org/book/1", "Пикник на обочине");
        b.sync.status(playing(book.ref(), 0x8000), now(), book);
        rounds(b, a);
        assertEquals(Status.PLAYING, a.peer(b).state);
        assertArrayEquals(book.ref(), a.peer(b).book);
        assertEquals("Пикник на обочине", Card.parse(a.local.card(book.ref())).text(Card.TITLE));

        b.sync.remove(a.keys.pk);
        assertNull(b.peer(a).group);
        rounds(b, a);
        assertEquals(Peer.NONE, a.relation(b));
        assertNull(a.peer(b).group);
        assertEquals(0, a.peer(b).statusVer);
        assertFalse(Link.open(relay.object(a.keys.pk, Link.TYPE, b.keys.shortId), b.keys, b.local.identity(a.keys.pk))
                .yes); // Alice's half went too
        rounds(b);
        assertEquals(Peer.NONE, b.relation(a));
    }

    @Test
    public void crossingRequestsMakeFriends() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        rounds(a, b);
        a.sync.search(relay, "Борис");
        b.sync.search(relay, "Алиса");
        a.sync.befriend(b.keys.pk);
        b.sync.befriend(a.keys.pk);
        rounds(a, b, a, b);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Peer.FRIEND, b.relation(a));
        assertEquals(1, sentBy(a, Link.TYPE));
        assertEquals(1, sentBy(b, Link.TYPE));
    }

    @Test
    public void aRestoredInstallAdoptsItsObjectsAndPublishesNothingOfThem() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        long ver = a.sync.num(Sync.VER, 0);
        int sent = relay.received.size();

        Phone again = new Phone(a.master, "", a.local.value(Sync.POW)); // the same identity, nothing else
        again.sync.restored();
        rounds(again, again);
        assertEquals(sent, relay.received.size());
        assertEquals("Алиса", again.sync.nick());
        assertEquals(Peer.FRIEND, again.relation(b));
        assertTrue(again.sync.num(Sync.VER, 0) >= ver);
        assertFalse(again.sync.passive());
        assertFalse(again.sync.unpublished());

        Card book = card("https://example.org/book/2", "Улитка на склоне");
        again.sync.status(playing(book.ref(), 100), now(), book);
        rounds(again, b);
        assertTrue(relay.object(a.keys.pk, Status.TYPE, Bytes.NONE).ver > ver);
        assertEquals(Status.PLAYING, b.peer(a).state);
    }

    @Test
    public void aNewerStatusOfAnotherInstallMakesThisOnePassive() throws Exception {
        Phone a = new Phone("Алиса");
        rounds(a);
        a.sync.status(playing(new byte[6], 0), now(), null);
        rounds(a);
        Phone tablet = new Phone(a.master, "", a.local.value(Sync.POW));
        tablet.sync.restored();
        rounds(tablet);
        assertTrue(tablet.sync.passive()); // the phone published after this copy was made

        tablet.sync.takeOver();
        tablet.sync.status(playing(new byte[6], 1), now(), null);
        rounds(tablet, a);
        assertTrue(a.sync.passive());
        int sent = relay.received.size();
        a.sync.status(playing(new byte[6], 2), now(), null);
        rounds(a);
        assertEquals(sent, relay.received.size());
        assertTrue(a.sync.unpublished());
    }

    @Test
    public void anotherStoreIdResetsCursorsAndRepublishes() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        relay.wipe();
        rounds(a);
        assertNotNull(relay.object(a.keys.pk, Identity.TYPE, Bytes.NONE));
        assertNotNull(relay.object(a.keys.pk, Link.TYPE, b.keys.shortId));
        assertNotNull(relay.object(b.keys.pk, Identity.TYPE, Bytes.NONE)); // a friend's, carried over
        assertNotNull(relay.object(b.keys.pk, Link.TYPE, a.keys.shortId));
        rounds(b, a);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Peer.FRIEND, b.relation(a));
        assertNotNull(relay.object(b.keys.pk, Link.TYPE, a.keys.shortId));
    }

    @Test
    public void anObjectWaitsForItsOwnersIdentityAcrossPages() throws Exception {
        Phone c = new Phone("Вера");
        rounds(c);
        TrObject unknown = TrObject.sign(c.keys, 7, 0x3C, Bytes.utf8("k"), c.sync.num(Sync.VER, 0) + 1,
                new byte[40]);
        relay.inject(unknown, c.keys.pk);
        c.sync.nick("Вера П."); // her IDENTITY now comes after that object
        rounds(c);
        relay.room = 200; // one object per answer
        Phone a = new Phone("Алиса");
        rounds(a);
        assertNotNull(a.local.object(unknown.stream(c.keys.pk)));
        assertTrue(a.local.orphans.isEmpty());
        assertEquals("Вера П.", a.local.identity(c.keys.pk).nick);
    }

    @Test
    public void moreIsFollowedWithinARound() throws Exception {
        Phone c = new Phone("Вера");
        rounds(c);
        for (int i = 0; i < 10; i++) {
            relay.inject(TrObject.sign(c.keys, 7, 0x3C, new byte[] {(byte) i}, 5000, new byte[250]), c.keys.pk);
        }
        relay.room = 700;
        Phone a = new Phone("Алиса");
        rounds(a);
        for (int i = 0; i < 10; i++) {
            assertNotNull(a.local.object(TrObject.stream(c.keys.pk, 7, new byte[] {(byte) i})));
        }
    }

    /** What «Участники сети» rests on: a full re-read leaves marked as the store's only what it still gives. */
    @Test
    public void afterAFullReReadOnlyWhatTheStoreStillGivesIsKnownToIt() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис"); // no friends of hers: read with the open network
        Phone c = new Phone("Вера");
        rounds(b);
        rounds(c);
        rounds(a);
        String stays = TrObject.stream(b.keys.pk, Identity.TYPE, Bytes.NONE);
        String goes = TrObject.stream(c.keys.pk, Identity.TYPE, Bytes.NONE);
        assertEquals(a.local.object(stays).ver, (long) a.local.known.get(stays));
        assertEquals(a.local.object(goes).ver, (long) a.local.known.get(goes));

        relay.forgetIdentity(c.keys.pk); // removed from the store
        a.sync.put(Sync.REREAD, 1); // the last full re-read: long ago
        rounds(a);
        assertEquals(a.local.object(stays).ver, (long) a.local.known.get(stays));
        assertNotNull(a.local.object(goes)); // still in this phone's catalogue
        assertEquals(-1L, (long) a.local.known.get(goes)); // but no participant any more
    }

    @Test
    public void aRefusalForAMissingIdentityIsRetriedOnceWithItElseRests() throws Exception {
        Phone a = new Phone("Алиса");
        rounds(a);
        relay.forgetIdentity(a.keys.pk); // a store rolled back under the same id
        a.sync.status(playing(new byte[6], 1), now(), null);
        rounds(a);
        assertNotNull(relay.object(a.keys.pk, Identity.TYPE, Bytes.NONE));
        assertNotNull(relay.object(a.keys.pk, Status.TYPE, Bytes.NONE));

        relay.refuse = o -> o.type == Status.TYPE;
        int sent = sentBy(a, Status.TYPE);
        a.sync.status(playing(new byte[6], 2), now(), null);
        rounds(a, a);
        assertEquals(sent + 1, sentBy(a, Status.TYPE));
    }

    @Test
    public void forgedObjectsAndCardsOfAnotherRefAreRefused() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        Card book = card("https://example.org/book/3", "Град обреченный");
        b.sync.status(playing(book.ref(), 10), now(), book);
        rounds(b);
        Card other = card("https://example.org/book/4", "Жук в муравейнике");
        relay.cards.put(Bytes.hex(book.ref()), other.raw); // a store hands out a card under another ref
        rounds(a);
        long real = relay.object(b.keys.pk, Status.TYPE, Bytes.NONE).ver;
        assertEquals(real, a.peer(b).statusVer);
        assertEquals(10, a.peer(b).pos);
        assertNull(a.local.card(book.ref()));

        byte[] raw = playing(new byte[6], 99).seal(b.keys, real + 5, new byte[4]).raw.clone();
        raw[raw.length - 1] ^= 1; // a newer status of Boris's, but not signed by him
        relay.inject(TrObject.parse(raw), b.keys.pk);
        rounds(a);
        assertEquals(real, a.peer(b).statusVer);
        assertEquals(real, a.local.object(TrObject.stream(b.keys.pk, Status.TYPE, Bytes.NONE)).ver);
    }

    private static String status(Phone p) {
        return TrObject.stream(p.keys.pk, Status.TYPE, Bytes.NONE);
    }

    @Test
    public void aRestoredInstallIsDoneCatchingUpOnlyOnceItsNumberIsKept() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        Phone again = new Phone(a.master, "", a.local.value(Sync.POW));
        again.sync.restored();
        again.caughtUp = () -> {
            throw new IllegalStateException("the process dies before the number is kept");
        };
        int sent = relay.received.size();
        try {
            again.sync.round(relay, false);
            fail("caught up without keeping the number");
        } catch (IllegalStateException expected) {
            // the catch-up is not done
        }
        assertEquals(1, again.sync.num(Sync.CATCHUP, 0));
        assertEquals(sent, relay.received.size());
        int[] kept = {0};
        again.caughtUp = () -> kept[0]++;
        again.sync.round(relay, false);
        assertEquals(1, kept[0]);
        assertEquals(0, again.sync.num(Sync.CATCHUP, 0));
        assertEquals(Peer.FRIEND, again.relation(b));
    }

    @Test
    public void inACatchUpTheStoresCopyReplacesAnUnsentDraftOfMine() throws Exception {
        Phone a = new Phone("Алиса");
        rounds(a);
        a.sync.status(playing(new byte[6], 7), now(), null);
        rounds(a);
        TrObject published = relay.object(a.keys.pk, Status.TYPE, Bytes.NONE);
        Phone again = new Phone(a.master, "", a.local.value(Sync.POW));
        TrObject draft; // the backup's: sealed, never sent, of the same version, winning the tie-break
        int salt = 0;
        do {
            draft = playing(new byte[6], 99).seal(again.keys, published.ver, new byte[] {9, (byte) (salt >>> 16), (byte) (salt >>> 8), (byte) salt++});
        } while (published.newerThan(draft));
        again.local.object(status(a), a.keys.pk, draft, false);
        again.sync.restored();
        rounds(again);
        assertArrayEquals(published.raw, again.local.object(status(a)).raw);
        assertArrayEquals(published.raw, relay.object(a.keys.pk, Status.TYPE, Bytes.NONE).raw);
    }

    @Test
    public void aFriendRemovedAndAddedAgainBeforeSeeingItKeepsTheirKey() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        b.sync.status(playing(new byte[6], 40), now(), null);
        rounds(b, a);
        a.sync.remove(b.keys.pk);
        assertNull(a.peer(b).group);
        a.sync.befriend(b.keys.pk); // their LINK never changed, so it never comes again: it is read again here
        assertEquals(Peer.FRIEND, a.relation(b));
        assertNotNull(a.peer(b).group);
        assertEquals(40, a.peer(b).pos);

        a.sync.remove(b.keys.pk);
        rounds(a); // the "no" is out, Boris has not read it
        a.sync.befriend(b.keys.pk);
        assertNotNull(a.peer(b).group);
        rounds(a, b, a);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Peer.FRIEND, b.relation(a));
    }

    @Test
    public void aRequestGoesAgainWithACorrectedCode() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        rounds(a, b);
        String wrong = AddCode.of(b.keys.pk, b.keys.codeSecret(b.sync.code()) ^ 2).toString();
        assertEquals(Sync.Added.DONE, a.sync.add(relay, "Борис", wrong));
        rounds(a, b);
        assertEquals(Peer.INCOMING, b.relation(a));
        assertEquals(Sync.Added.DONE, a.sync.add(relay, "Борис", b.code()));
        rounds(a, b, a);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Peer.FRIEND, b.relation(a));
        assertEquals(Sync.Added.ALREADY, a.sync.add(relay, "Борис", b.code()));
    }

    @Test
    public void aVersionAheadOfTheStoreGoesBackAndIsSealedAgain() throws Exception {
        long minute = TrObject.minute(now());
        Phone b = new Phone("Борис");
        rounds(b);
        // a status sealed while the clock ran 100 min ahead, never sent: the store refuses it, and says its time
        b.local.object(status(b), b.keys.pk, playing(new byte[6], 5).seal(b.keys, minute + 100, new byte[4]), false);
        rounds(b);
        TrObject st = relay.object(b.keys.pk, Status.TYPE, Bytes.NONE);
        assertNotNull(st);
        assertTrue(st.ver <= minute + 61);
        assertEquals(5, Status.open(st, Keys.GROUP_EPOCH, b.keys.group(Keys.GROUP_EPOCH)).pos);
        assertTrue(b.sync.num(Sync.VER, 0) <= minute + 61);
        assertFalse(b.sync.unpublished());

        Phone c = new Phone("Вера"); // a counter two hours ahead before anything went out: it goes back first
        c.sync.put(Sync.VER, minute + 120);
        rounds(c);
        assertTrue(c.sync.registered());
        assertTrue(relay.object(c.keys.pk, Identity.TYPE, Bytes.NONE).ver <= minute + 61);
    }

    @Test
    public void onlyTheSameBytesAcknowledgeAVersion() throws Exception {
        Phone a = new Phone("Алиса");
        rounds(a);
        a.sync.status(playing(new byte[6], 1), now(), null);
        rounds(a);
        TrObject mine = relay.object(a.keys.pk, Status.TYPE, Bytes.NONE);
        TrObject other; // the same version, other bytes, losing the tie-break: the store holds it instead
        int salt = 0;
        do {
            other = playing(new byte[6], 2).seal(a.keys, mine.ver, new byte[] {0, (byte) (salt >>> 16), (byte) (salt >>> 8), (byte) salt++});
        } while (other.newerThan(mine));
        relay.inject(other, a.keys.pk);
        rounds(a);
        assertArrayEquals(mine.raw, relay.object(a.keys.pk, Status.TYPE, Bytes.NONE).raw);
        assertArrayEquals(mine.raw, a.local.object(status(a)).raw);
    }

    @Test
    public void aSubscriptionCutShortGoesFirstNext() throws Exception {
        Phone a = new Phone("Алиса");
        Phone c = new Phone("Вера");
        friends(a, c);
        for (int i = 0; i < 6; i++) {
            relay.inject(TrObject.sign(c.keys, 7, 0x3C, new byte[] {(byte) i}, 5000, new byte[250]), c.keys.pk);
        }
        relay.room = 700;
        relay.asked.clear();
        rounds(a);
        boolean first = false;
        for (List<Wire.Sub> subs : relay.asked) {
            first |= subs.get(0).kind == Wire.Sub.OWNER && Arrays.equals(subs.get(0).sid, c.keys.shortId);
        }
        assertTrue("Vera's subscription led a request", first);
        for (int i = 0; i < 6; i++) {
            assertNotNull(a.local.object(TrObject.stream(c.keys.pk, 7, new byte[] {(byte) i})));
        }
    }

    private static Map<Integer, List<Shelf.Entry>> lists(List<Shelf.Entry> favorites, List<Shelf.Entry> history) {
        Map<Integer, List<Shelf.Entry>> out = new java.util.HashMap<>();
        out.put(Shelf.FAVORITES, favorites);
        out.put(Shelf.HISTORY, history);
        out.put(Shelf.AUTHORS, Collections.<Shelf.Entry>emptyList());
        out.put(Shelf.NARRATORS, Collections.<Shelf.Entry>emptyList());
        return out;
    }

    private static List<Card> books(int from, int to) throws TrException {
        List<Card> out = new ArrayList<>();
        for (int i = from; i < to; i++) {
            out.add(card("https://example.org/shelf/" + i, "Книга № " + i));
        }
        return out;
    }

    private static List<Shelf.Entry> entries(List<Card> cards, int pct) {
        List<Shelf.Entry> out = new ArrayList<>();
        for (Card c : cards) {
            out.add(new Shelf.Entry(c.ref(), pct, 300));
        }
        return out;
    }

    private int pagesSentBy(Phone p) {
        return sentBy(p, Shelf.TYPE);
    }

    @Test
    public void listsGoAsFewPagesInOneVersionAndFriendsReadThem() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        List<Card> cards = books(0, 60);
        List<Shelf.Entry> favorites = entries(cards, Shelf.UNKNOWN);
        a.sync.lists(lists(favorites, entries(books(60, 65), 40)), cards, null);
        rounds(a, b);
        assertEquals(3, pagesSentBy(a)); // favourites on two pages, the history on one; empty lists none
        TrObject p0 = relay.object(a.keys.pk, Shelf.TYPE, Shelf.key(Shelf.FAVORITES, 0));
        TrObject p1 = relay.object(a.keys.pk, Shelf.TYPE, Shelf.key(Shelf.FAVORITES, 1));
        assertEquals(p0.ver, p1.ver);
        assertFalse(Arrays.equals(Arrays.copyOfRange(p0.body, 1, 5), Arrays.copyOfRange(p1.body, 1, 5)));
        assertEquals(favorites, b.local.list(a.keys.pk, Shelf.FAVORITES));
        assertEquals(5, b.local.list(a.keys.pk, Shelf.HISTORY).size());

        a.sync.lists(lists(favorites.subList(0, 53), entries(books(60, 65), 40)), Collections.<Card>emptyList(),
                null); // page 1 now empty: a shorter page in place of the longer
        rounds(a, b);
        assertEquals(4, pagesSentBy(a));
        assertEquals(favorites.subList(0, 53), b.local.list(a.keys.pk, Shelf.FAVORITES));

        TrObject odd = Shelf.seal(a.keys, 9, 0, favorites.subList(0, 3), p0.ver + 1, new byte[] {7, 7, 7, 7});
        relay.inject(odd, a.keys.pk); // a list this app does not know: kept, not read
        rounds(b);
        assertNotNull(b.local.object(odd.stream(a.keys.pk)));
        assertTrue(b.local.list(a.keys.pk, 9).isEmpty());

        b.sync.remove(a.keys.pk); // a removed friend's lists go with him
        assertTrue(b.local.list(a.keys.pk, Shelf.FAVORITES).isEmpty());
    }

    @Test
    public void onlyTheCardsTheStoreLacksArePutAndAgainAfterItLostThem() throws Exception {
        Phone a = new Phone("Алиса");
        rounds(a);
        List<Card> cards = books(0, 3);
        relay.cards.put(Hex.of(cards.get(0).ref()), cards.get(0).raw); // the store has this one already
        a.sync.lists(lists(entries(cards, Shelf.UNKNOWN), Collections.<Shelf.Entry>emptyList()), cards, null);
        rounds(a);
        assertEquals(Arrays.asList(Hex.of(cards.get(1).raw), Hex.of(cards.get(2).raw)), Hex.of(relay.puts));
        int calls = relay.cardCalls;
        rounds(a);
        assertEquals(calls, relay.cardCalls); // known now: no card traffic
        relay.wipe();
        relay.puts.clear();
        rounds(a);
        assertEquals(3, relay.puts.size());
        assertEquals(3, relay.cards.size());
    }

    @Test
    public void cardsAreFetchedOnDemandOverPages() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        List<Card> cards = books(0, 20);
        a.sync.lists(lists(entries(cards, Shelf.UNKNOWN), Collections.<Shelf.Entry>emptyList()), cards, null);
        rounds(a, b);
        List<byte[]> refs = new ArrayList<>();
        for (Shelf.Entry e : b.local.list(a.keys.pk, Shelf.FAVORITES)) {
            refs.add(e.ref);
        }
        assertTrue(b.local.cards.isEmpty()); // not fetched eagerly
        relay.room = 900; // a handful of cards per answer
        int calls = relay.cardCalls;
        assertEquals(20, b.sync.fetch(relay, refs));
        assertTrue(relay.cardCalls - calls >= 3);
        for (Card c : cards) {
            assertArrayEquals(c.raw, b.local.card(c.ref()));
        }
        assertEquals(0, b.sync.fetch(relay, refs)); // cached
    }

    /** Cards DEFLATE gains little on: random-looking titles and addresses. */
    private static List<Card> varied(int n) throws TrException {
        java.util.Random random = new java.util.Random(n);
        String letters = "абвгдеёжзийклмнопрстуфхцчшщъыьэюяABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        List<Card> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            StringBuilder title = new StringBuilder();
            for (int j = 0; j < 90; j++) {
                title.append(letters.charAt(random.nextInt(letters.length())));
            }
            out.add(Card.book("https://example.org/" + Hex.of(FakeRelay.random(12)), title.toString(),
                    Hex.of(FakeRelay.random(10)), "", "https://example.org/c/" + Hex.of(FakeRelay.random(16)), "",
                    ""));
        }
        return out;
    }

    @Test
    public void variedCardsGoInAsManyRequestsAsTheyNeed() throws Exception {
        Phone a = new Phone("Алиса");
        rounds(a);
        List<Card> cards = varied(60);
        a.sync.lists(lists(entries(cards, Shelf.UNKNOWN), Collections.<Shelf.Entry>emptyList()), cards, null);
        rounds(a);
        assertTrue("put requests: " + relay.putCalls, relay.putCalls >= 3);
        assertEquals(60, relay.puts.size());
        assertEquals(60, relay.cards.size());
        assertFalse(a.sync.unpublished());
    }

    @Test
    public void pagesWaitForTheirCardsAndTheStatusAtMostOneRound() throws Exception {
        Phone a = new Phone("Алиса");
        rounds(a);
        List<Card> cards = books(0, 5);
        Card playing = card("https://example.org/now", "Сейчас");
        relay.failCards = true;
        a.sync.lists(lists(entries(cards, Shelf.UNKNOWN), Collections.<Shelf.Entry>emptyList()), cards, null);
        a.sync.status(playing(playing.ref(), 1), now(), playing);
        rounds(a);
        assertEquals(0, pagesSentBy(a)); // the cards did not go: the pages wait
        assertEquals(0, sentBy(a, Status.TYPE)); // the status waits one round for its card
        rounds(a);
        assertEquals(0, pagesSentBy(a));
        assertEquals(1, sentBy(a, Status.TYPE)); // ...one round, no more
        a.sync.status(new Status(Status.PAUSED, 5, false, new byte[6], 0, 0, Collections.<Field>emptyList()),
                now(), null);
        rounds(a);
        assertEquals(2, sentBy(a, Status.TYPE)); // a status naming no card never waits
        relay.failCards = false;
        rounds(a);
        assertEquals(1, pagesSentBy(a));
        assertTrue(relay.log.indexOf("put") < relay.log.indexOf("page")); // cards first
    }

    /** A page of {@code n} entries sealed by hand, as a publisher of another app might. */
    private static TrObject page(Keys k, int list, int page, int n, long ver) throws TrException {
        Bytes.Writer w = new Bytes.Writer();
        for (int i = 0; i < n; i++) {
            w.put(new byte[] {1, 2, 3, 4, 5, (byte) i}).u8(10).uint(300, 2);
        }
        byte[] body = Cipher.seal(k.group(Keys.GROUP_EPOCH), Keys.GROUP_EPOCH, new byte[4], ver, w.toByteArray());
        return TrObject.sign(k, Shelf.TYPE, Shelf.FLAGS, Shelf.key(list, page), ver, body);
    }

    @Test
    public void aFriendsPagesBeyondTheBoundsAreNotRead() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        long ver = a.sync.num(Sync.VER, 0) + 1;
        relay.inject(page(a.keys, Shelf.FAVORITES, 15, 53, ver), a.keys.pk);
        relay.inject(page(a.keys, Shelf.FAVORITES, 16, 5, ver), a.keys.pk); // no publisher within the caps has it
        relay.inject(page(a.keys, Shelf.HISTORY, 0, 54, ver), a.keys.pk); // a page holds 53 at most
        rounds(b);
        assertEquals(53, b.local.list(a.keys.pk, Shelf.FAVORITES).size());
        assertTrue(b.local.list(a.keys.pk, Shelf.HISTORY).isEmpty());
    }

    @Test
    public void ownPagesFromTheStoreAskForAPlanAndABrokenOneIsSealedInPlace() throws Exception {
        Phone a = new Phone("Алиса");
        rounds(a);
        List<Card> cards = books(0, 3);
        a.sync.lists(lists(entries(cards, Shelf.UNKNOWN), Collections.<Shelf.Entry>emptyList()), cards, null);
        rounds(a);
        Phone again = new Phone(a.master, "", a.local.value(Sync.POW));
        again.sync.restored();
        rounds(again);
        assertTrue(again.sync.replan()); // the app's lists are compared with these pages again
        assertFalse(again.sync.replan());

        String stream = TrObject.stream(a.keys.pk, Shelf.TYPE, Shelf.key(Shelf.FAVORITES, 0));
        TrObject was = a.local.object(stream);
        byte[] garbage = Arrays.copyOf(was.body, was.body.length);
        garbage[0] = 9; // another epoch: it does not open
        a.local.object(stream, a.keys.pk, TrObject.sign(a.keys, Shelf.TYPE, Shelf.FLAGS, was.key, was.ver, garbage),
                true);
        a.sync.lists(lists(entries(cards, Shelf.UNKNOWN), Collections.<Shelf.Entry>emptyList()), cards, null);
        rounds(a);
        TrObject now = relay.object(a.keys.pk, Shelf.TYPE, Shelf.key(Shelf.FAVORITES, 0));
        assertTrue(now.ver > was.ver);
        assertEquals(entries(cards, Shelf.UNKNOWN), Shelf.open(now, Keys.GROUP_EPOCH, a.keys.group(Keys.GROUP_EPOCH)));
        assertNull(relay.object(a.keys.pk, Shelf.TYPE, Shelf.key(Shelf.FAVORITES, 1)));
    }

    @Test
    public void aRebaseSealsPagesInPlaceAndKeepsANewerIntent() throws Exception {
        Phone a = new Phone("Алиса");
        Phone c = new Phone("Вера");
        rounds(a, c);
        a.sync.search(relay, "Вера");
        long minute = TrObject.minute(now());
        List<Shelf.Entry> kept = entries(books(0, 2), 50);
        a.local.object(TrObject.stream(a.keys.pk, Shelf.TYPE, Shelf.key(Shelf.HISTORY, 4)), a.keys.pk,
                Shelf.seal(a.keys, Shelf.HISTORY, 4, kept, minute + 100, new byte[4]), false);
        a.local.object(TrObject.stream(a.keys.pk, Link.TYPE, c.keys.shortId), a.keys.pk,
                new Link(Keys.GROUP_EPOCH, a.keys.group(Keys.GROUP_EPOCH), 0, "").seal(a.keys, identityOf(c),
                        minute + 100, new byte[4]), false);
        Peer p = a.peer(c);
        p.out = false; // the user withdrew since: the newer intent
        p.dirty = true;
        a.local.peer(p);
        a.sync.put(Sync.VER, minute + 100); // a clock that ran ahead
        rounds(a);
        TrObject page = relay.object(a.keys.pk, Shelf.TYPE, Shelf.key(Shelf.HISTORY, 4));
        assertNotNull(page);
        assertTrue(page.ver <= minute + 61);
        assertEquals(kept, Shelf.open(page, Keys.GROUP_EPOCH, a.keys.group(Keys.GROUP_EPOCH)));
        TrObject link = relay.object(a.keys.pk, Link.TYPE, c.keys.shortId);
        assertFalse(Link.open(link, c.keys, identityOf(a)).yes);
    }

    private static Identity identityOf(Phone p) {
        return new Identity(p.keys.pk, p.keys.xpk, 0, "", Collections.<Field>emptyList());
    }

    @Test
    public void aCardTheStoreLacksIsNotAskedForAgainWithinTenMinutes() throws Exception {
        Phone b = new Phone("Борис");
        rounds(b);
        List<byte[]> nowhere = Collections.singletonList(FakeRelay.random(6));
        int calls = relay.cardCalls;
        assertEquals(0, b.sync.fetch(relay, nowhere));
        assertEquals(calls + 1, relay.cardCalls);
        assertEquals(0, b.sync.fetch(relay, nowhere));
        b.skew = 9 * 60_000;
        assertEquals(0, b.sync.fetch(relay, nowhere));
        assertEquals(calls + 1, relay.cardCalls); // not asked again
        b.skew = 11 * 60_000;
        b.sync.fetch(relay, nowhere);
        assertEquals(calls + 2, relay.cardCalls);
    }

    @Test
    public void aLostOrphanBringsAFullReReadOnTheNextUnmeteredRound() throws Exception {
        Phone a = new Phone("Алиса");
        rounds(a);
        a.local.room = 2;
        Keys stranger = new Keys(FakeRelay.random(32)); // never published an IDENTITY
        for (int i = 0; i < 4; i++) {
            relay.inject(TrObject.sign(stranger, 7, 0x3C, new byte[] {(byte) i}, 5000, new byte[8]), stranger.pk);
        }
        rounds(a);
        assertEquals(1, a.sync.num(Sync.FULL, 0));
        a.sync.round(relay, true);
        assertEquals(1, a.sync.num(Sync.FULL, 0)); // not on a metered network
        relay.asked.clear();
        a.sync.round(relay, false);
        for (Wire.Sub s : relay.asked.get(0)) {
            assertEquals(0, s.cursor);
        }
        // the open network from 0 again, in the same round (a re-read holds nothing back): the orphans overflow again
        assertEquals(1, a.sync.num(Sync.FULL, 0));
        relay.asked.clear();
        a.sync.round(relay, false);
        assertEquals(1, a.sync.num(Sync.FULL, 0)); // one full re-read a day at most
        assertTrue(relay.asked.get(0).get(0).cursor > 0);
        a.skew = 25 * 3600_000L;
        relay.asked.clear();
        a.sync.round(relay, false);
        assertEquals(0, relay.asked.get(0).get(0).cursor); // a day later: read again
    }
}
