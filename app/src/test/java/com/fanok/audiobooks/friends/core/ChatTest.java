package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/** Chats between phones on a store that keeps the node's rules (MSG, friends-network.md 13): what would hurt. */
public class ChatTest {

    private final FakeRelay relay = new FakeRelay();
    private final List<Phone> phones = new ArrayList<>();

    /** One install: its own state, keys and logic; its clock runs with the store's ({@link #tick}). */
    final class Phone {
        final MemoryLocal local;
        final byte[] master;
        final byte[] install;
        final Keys keys;
        final Sync sync;
        long skew = relay.skew;

        Phone(String nick) {
            this(FakeRelay.random(32), nick, new MemoryLocal());
        }

        /** {@code nick} null: another install of the identity in {@code local}, as a backup left it. */
        Phone(byte[] master, String nick, MemoryLocal local) {
            this(master, nick, local, FakeRelay.random(4));
        }

        private Phone(byte[] master, String nick, MemoryLocal local, byte[] install) {
            this.master = master;
            this.local = local;
            this.install = install;
            keys = new Keys(master);
            if (nick != null) {
                Sync.create(local, master, nick);
                local.value(Sync.POW, new byte[4]);
            }
            sync = new Sync(local, keys, install, () -> System.currentTimeMillis() + skew, () -> {
            });
            phones.add(this);
        }

        /** This install started anew: the same state and number, the logic's memory gone. */
        Phone restart() {
            Phone p = new Phone(master, null, local, install);
            p.skew = skew;
            return p;
        }

        String code() {
            return AddCode.of(keys.pk, keys.codeSecret(sync.code())).toString();
        }

        int relation(Phone other) {
            Peer p = local.peer(other.keys.pk);
            return p == null ? Peer.NONE : p.relation();
        }

        /** The texts of one side of the chat with {@code other}, as kept. */
        List<String> texts(Phone other, boolean mine) throws TrException {
            List<String> out = new ArrayList<>();
            for (Msg.Row r : local.rows(other.keys.pk, mine)) {
                if (r.kind == Msg.TEXT || r.kind == Msg.PART) {
                    out.add(Msg.text(r.body));
                }
            }
            return out;
        }

        List<Msg.Row> mine(Phone other) {
            return local.rows(other.keys.pk, true);
        }

        Msg.Counters counters(Phone other) {
            Msg.Counters c = local.counters(other.keys.pk);
            return c == null ? new Msg.Counters() : c;
        }
    }

    /** Time goes on for the store and every phone. */
    private void tick(long ms) {
        relay.skew += ms;
        for (Phone p : phones) {
            p.skew += ms;
        }
    }

    /** A round of each, 6 s apart: a chat alone may be sealed every 5 s. */
    private void rounds(Phone... ps) throws IOException {
        for (Phone p : ps) {
            tick(6_000);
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

    /** My MSG to {@code to} as the store holds it, opened. */
    private Msg.Body onStore(Phone from, Phone to) throws TrException {
        TrObject o = relay.object(from.keys.pk, Msg.TYPE, to.keys.shortId);
        return o == null ? null : Msg.open(o, to.keys.msgFrom(from.keys.pk, from.keys.xpk));
    }

    private static List<Integer> states(List<Msg.Row> rows) {
        List<Integer> out = new ArrayList<>();
        for (Msg.Row r : rows) {
            out.add(r.state);
        }
        return out;
    }

    private int sentBy(Phone p, long type) {
        int n = 0;
        for (TrObject o : relay.received) {
            n += Arrays.equals(o.owner, p.keys.shortId) && o.type == type ? 1 : 0;
        }
        return n;
    }

    @Test
    public void aMessageIsTakenAcknowledgedClearedAndLeftToExpire() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        assertFalse(a.sync.unpublished());
        assertTrue(a.sync.send(b.keys.pk, "Привет, Борис!"));
        assertEquals(Arrays.asList(Msg.QUEUED), states(a.mine(b))); // ⏱
        assertTrue(a.sync.unpublished());
        rounds(a);
        assertEquals(Arrays.asList(Msg.SENT), states(a.mine(b))); // ✓: the store took it
        long id = a.mine(b).get(0).n;
        assertTrue(id > 0);
        assertEquals(Arrays.asList("Привет, Борис!"), Arrays.asList(Msg.text(onStore(a, b).items.get(0).data)));
        assertFalse(a.sync.unpublished());

        rounds(b);
        assertEquals(Arrays.asList("Привет, Борис!"), b.texts(a, false));
        assertEquals(id, b.counters(a).ackIn);
        assertEquals(Msg.FEATURE, b.sync.features(a.keys.pk)); // a message says what their app reads
        assertEquals(id, onStore(b, a).ack); // the acknowledgement went in the same round
        assertTrue(onStore(b, a).items.isEmpty());

        rounds(a);
        assertEquals(Arrays.asList(Msg.DELIVERED), states(a.mine(b))); // ✓✓
        assertTrue(onStore(a, b).items.isEmpty()); // cleared: no text stays on the store once read
        rounds(b, a, b, a);
        int sent = sentBy(a, Msg.TYPE) + sentBy(b, Msg.TYPE);
        rounds(a, b, a, b);
        assertEquals(sent, sentBy(a, Msg.TYPE) + sentBy(b, Msg.TYPE)); // nothing more to say: left to expire
        assertFalse(a.sync.unpublished() || b.sync.unpublished());

        tick(12L * 24 * 3600_000); // past 2^14 minutes
        rounds(a, b);
        assertEquals(sent, sentBy(a, Msg.TYPE) + sentBy(b, Msg.TYPE));
        assertEquals(1, b.texts(a, false).size()); // the chat stays on the phones
    }

    @Test
    public void anUnreadWindowIsSealedAgainBeforeItExpires() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "Ты где?");
        rounds(a);
        long first = relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId).ver;
        tick(5L * 24 * 3600_000);
        rounds(a);
        assertEquals(first, relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId).ver); // 6 days to live still
        tick(3L * 24 * 3600_000);
        rounds(a);
        TrObject again = relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId);
        assertTrue(again.ver > first); // under 4 days left: the same window again
        assertEquals(1, onStore(a, b).items.size());
        rounds(b);
        assertEquals(Arrays.asList("Ты где?"), b.texts(a, false)); // the head never goes by age
    }

    @Test
    public void manyMessagesGoInOrderInWindowsOfEight() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        List<String> said = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            said.add("№ " + i);
            a.sync.send(b.keys.pk, "№ " + i);
        }
        rounds(a);
        assertEquals(Msg.ITEMS, onStore(a, b).items.size());
        for (int i = 0; i < 10 && b.texts(a, false).size() < said.size(); i++) {
            rounds(b, a);
        }
        assertEquals(said, b.texts(a, false));
        rounds(b, a);
        for (Msg.Row r : a.mine(b)) {
            assertEquals(Msg.DELIVERED, r.state);
        }
        List<Long> ids = new ArrayList<>();
        for (Msg.Row r : b.local.rows(a.keys.pk, false)) {
            ids.add(r.n);
        }
        List<Long> sorted = new ArrayList<>(ids);
        Collections.sort(sorted);
        assertEquals(sorted, ids);
    }

    @Test
    public void aLongTextGoesInPartsAndBooksAndReactionsToo() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        String text = MsgTest.words(5, 800); // no deflate takes it in one part
        assertTrue(Msg.split(text, Msg.PARTS).size() > 1);
        a.sync.send(b.keys.pk, text);
        Card book = Card.book("https://example.org/book/msg", "Трудно быть богом", "", "", "", "", "");
        assertTrue(a.sync.recommend(b.keys.pk, book.ref(), book, "Прочти!"));
        for (int i = 0; i < 10; i++) {
            rounds(a, b);
        }
        List<Msg.Row> rows = b.local.rows(a.keys.pk, false);
        StringBuilder glued = new StringBuilder();
        for (Msg.Row r : rows.subList(0, rows.size() - 1)) {
            glued.append(Msg.text(r.body));
        }
        assertEquals(text, glued.toString());
        assertEquals(Msg.PART, rows.get(0).kind);
        assertEquals(Msg.TEXT, rows.get(rows.size() - 2).kind);
        Msg.Row recommended = rows.get(rows.size() - 1);
        assertEquals(Msg.BOOK, recommended.kind);
        assertArrayEquals(book.ref(), Msg.Book.of(recommended.body).ref);
        assertNotNull(relay.cards.get(Bytes.hex(book.ref()))); // its card went to the store

        assertTrue(b.sync.react(a.keys.pk, Msg.YOURS, rows.get(0).n, null, "👍"));
        assertFalse(b.sync.react(a.keys.pk, Msg.YOURS, 0, null, "👍")); // no such message
        rounds(b, a);
        Msg.Row reaction = a.local.rows(b.keys.pk, false).get(0);
        assertEquals(Msg.REACTION, reaction.kind);
        assertEquals(rows.get(0).n, Msg.Reaction.of(reaction.body).id);
    }

    /** IDENTITY, then LINK, then the rest: a message reads only within the friendship its own answer sets. */
    @Test
    public void aMessageBeforeTheLinkInOneAnswerFollowsTheLink() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        b.sync.remove(a.keys.pk);
        rounds(b);
        TrObject no = relay.object(b.keys.pk, Link.TYPE, a.keys.shortId);
        // a message of b's to a, sealed before the "no", and stored before it in the same answer
        long ver = b.sync.num(Sync.VER, 0);
        TrObject late = Msg.seal(b.keys, a.keys.shortId, b.keys.msgTo(a.keys.pk, a.keys.xpk), ver - 1, new byte[4],
                Msg.encode(0, Collections.singletonList(new Msg.Item(99, Msg.TEXT, Msg.text("последнее")))));
        relay.inject(late, b.keys.pk);
        relay.inject(no, b.keys.pk); // after it
        rounds(a);
        assertEquals(Peer.NONE, a.relation(b));
        assertTrue(a.texts(b, false).isEmpty()); // the "no" came first

        Phone c = new Phone("Вера");
        rounds(c);
        assertEquals(Sync.Added.DONE, c.sync.add(relay, "Алиса", a.code()));
        rounds(c, a); // a accepts by the code: her LINK and her first message go in one batch
        assertTrue(a.sync.send(c.keys.pk, "Рада тебе!"));
        rounds(a);
        TrObject yes = relay.object(a.keys.pk, Link.TYPE, c.keys.shortId);
        relay.inject(yes, a.keys.pk); // the message now comes first
        rounds(c);
        assertEquals(Peer.FRIEND, c.relation(a));
        assertEquals(Arrays.asList("Рада тебе!"), c.texts(a, false));
    }

    @Test
    public void anExactReplayChangesNothing() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "раз");
        rounds(a, b);
        TrObject first = relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId);
        a.sync.send(b.keys.pk, "два");
        rounds(a, b);
        assertEquals(Arrays.asList("раз", "два"), b.texts(a, false));
        b.local.forgetCursors(); // everything again
        relay.inject(first, a.keys.pk); // and an older version over the newer
        rounds(b);
        assertEquals(Arrays.asList("раз", "два"), b.texts(a, false));
        b.local.values.keySet().removeIf(k -> k.startsWith(ChatSync.SEEN)); // as if never read: read again
        Phone again = b.restart();
        rounds(again);
        assertEquals(Arrays.asList("раз", "два"), again.texts(a, false));
        assertEquals(2, b.local.rows(a.keys.pk, false).size());
    }

    /** A store gone back (cursors past its top): nothing is sealed until it is read again, mine included. */
    @Test
    public void aStoreGoneBackIsReadBeforeAnythingIsSealed() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        Object[] before = relay.save();
        List<String> said = new ArrayList<>();
        for (int i = 0; i < 4; i++) { // the store goes on well past what it will go back to
            said.add("до отката " + i);
            a.sync.send(b.keys.pk, "до отката " + i);
            rounds(a, b);
        }
        TrObject was = a.local.object(TrObject.stream(a.keys.pk, Msg.TYPE, b.keys.shortId));
        relay.restore(before); // gone back: my message is lost there, and the cursors are past its top
        a.sync.send(b.keys.pk, "после отката");
        relay.room = 300; // the catch-up takes several answers
        tick(6_000);
        int[] calls = {0, -1};
        a.sync.round(request -> {
            calls[0]++;
            if (a.sync.num(Sync.CATCHUP, 0) != 0 && calls[1] < 0) {
                calls[1] = relay.received.size(); // the store went back: from here nothing of mine...
            }
            byte[] answer = relay.call(request);
            if (a.sync.num(Sync.CATCHUP, 0) != 0) {
                assertEquals(calls[1], relay.received.size()); // ...goes while it catches up
            }
            return answer;
        }, false);
        assertTrue(calls[1] >= 0);
        relay.room = 8192 - 24;
        rounds(a, b, a, b);
        assertEquals(0, a.sync.num(Sync.CATCHUP, 0));
        said.add("после отката");
        assertEquals(said, b.texts(a, false));
        assertTrue(relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId).ver > was.ver);
    }

    /**
     * A backup restored on the sender: until its own stream is read nothing goes, then what the other install wrote
     * after the backup is merged, so the first sealing never wipes it.
     */
    @Test
    public void aRestoredSenderMergesWhatItsStreamSaysBeforeSealing() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "до копии");
        rounds(a, b, a);
        MemoryLocal backup = a.local.copy();
        a.sync.send(b.keys.pk, "после копии");
        rounds(a); // on the store; Boris has not read it

        Phone again = new Phone(a.master, null, backup.copy());
        again.sync.restored();
        assertTrue(again.sync.send(b.keys.pk, "из копии")); // written while it catches up
        int sent = relay.received.size();
        rounds(again);
        for (TrObject o : relay.received.subList(sent, relay.received.size())) {
            if (o.type == Msg.TYPE) { // the first it seals holds what it adopted
                assertEquals(2, Msg.open(o, b.keys.msgFrom(a.keys.pk, a.keys.xpk)).items.size());
            }
        }
        assertEquals(2, onStore(a, b).items.size());
        rounds(b);
        assertEquals(Arrays.asList("до копии", "после копии", "из копии"), b.texts(a, false));
        assertEquals(Arrays.asList("до копии", "после копии", "из копии"), again.texts(b, true));
    }

    /** A backup restored on the receiver: what the sender still holds comes again; ids already had are dropped. */
    @Test
    public void aRestoredReceiverGetsWhatIsStillHeldAndOldIdsAreDropped() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "первое");
        rounds(a, b, a, b);
        MemoryLocal backup = b.local.copy();
        a.sync.send(b.keys.pk, "второе");
        rounds(a, b); // b read it and acknowledged it; a has not read that yet
        Phone again = new Phone(b.master, null, backup.copy());
        again.sync.restored();
        rounds(again);
        assertEquals(Arrays.asList("первое", "второе"), again.texts(a, false));

        // the sender restored from before the acknowledgement of the first: it sends it again, under its old id
        MemoryLocal old = a.local.copy();
        for (Msg.Row r : old.rows) {
            r.state = Msg.SENT;
        }
        Msg.Counters c = old.counters(b.keys.pk);
        c.ackOut = 0;
        old.counters(b.keys.pk, c);
        relay.forget(TrObject.stream(b.keys.pk, Msg.TYPE, a.keys.shortId)); // his acknowledgement long expired
        again.local.objects.remove(TrObject.stream(b.keys.pk, Msg.TYPE, a.keys.shortId));
        old.objects.remove(TrObject.stream(a.keys.pk, Msg.TYPE, b.keys.shortId));
        Phone sender = new Phone(a.master, null, old);
        sender.sync.restored();
        rounds(sender, again, sender);
        assertEquals(Arrays.asList("первое", "второе"), again.texts(a, false)); // dropped, not doubled
        assertEquals(Arrays.asList(Msg.DELIVERED, Msg.DELIVERED), states(sender.mine(b))); // and acknowledged
    }

    /**
     * A message that comes before the friendship (here through a DHT record, without the LINK) is kept and not read;
     * once the friendship comes, it is read from what was kept: the store's copy is the same and is never read again.
     */
    @Test
    public void aMessageBeforeTheFriendshipIsKeptThenReadOnceFriends() throws Exception {
        Phone a = new Phone("Алиса");
        Phone c = new Phone("Вера");
        rounds(a, c);
        a.sync.search(relay, "Вера");
        a.sync.request(c.keys.pk, "Привет! Это Алиса из книжного клуба");
        rounds(a, c);
        assertEquals("Привет! Это Алиса из книжного клуба", c.sync.greeting(a.keys.pk));
        assertEquals(Peer.INCOMING, c.relation(a));
        assertFalse(c.sync.send(a.keys.pk, "кто это?")); // no friend yet: nothing to write to
        c.sync.befriend(a.keys.pk);
        assertTrue(c.sync.send(a.keys.pk, "Привет, это Вера"));
        rounds(c); // her LINK and her message
        TrObject early = relay.object(c.keys.pk, Msg.TYPE, a.keys.shortId);
        assertTrue(a.sync.dht(Dht.Item.sign(c.keys, Dht.SALT, 1, Bytes.cat(new byte[] {1}, early.raw))));
        assertNotNull(a.local.object(early.stream(c.keys.pk))); // kept, to be passed on
        assertTrue(a.texts(c, false).isEmpty()); // not read: no friend yet
        rounds(a);
        assertEquals(Peer.FRIEND, a.relation(c));
        assertEquals(Arrays.asList("Привет, это Вера"), a.texts(c, false)); // read once a friend
    }

    /**
     * 100 messages in 10 minutes, a status each minute as while a book plays: the shared counter stays within 16
     * minutes of the clock, and the status goes every time.
     */
    @Test
    public void aBusyChatNeverHoldsTheStatusBack() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        List<String> said = new ArrayList<>();
        long lead = 0;
        for (int i = 0; i < 100; i++) {
            said.add("сообщение " + i);
            a.sync.send(b.keys.pk, "сообщение " + i);
            if (i % 10 == 0) {
                a.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], i, 0, Collections.<Field>emptyList()),
                        System.currentTimeMillis() / 1000, null);
            }
            tick(3_000); // 6 s a turn: 10 minutes
            a.sync.round(relay, false);
            tick(3_000);
            b.sync.round(relay, false);
            if (i % 10 == 0) {
                TrObject st = relay.object(a.keys.pk, Status.TYPE, Bytes.NONE);
                assertEquals(i, Status.open(st, Keys.GROUP_EPOCH, a.keys.group(Keys.GROUP_EPOCH)).pos);
            }
            for (Phone p : Arrays.asList(a, b)) {
                lead = Math.max(lead, p.sync.num(Sync.VER, 0) - TrObject.minute(p.sync.now()));
            }
        }
        assertTrue("lead " + lead, lead <= 16); // chats alone stop 15 ahead; a status a minute rides above
        for (int i = 0; i < 60 && b.texts(a, false).size() < said.size(); i++) {
            tick(60_000);
            rounds(a, b);
        }
        assertEquals(said, b.texts(a, false));
    }

    @Test
    public void aPassiveInstallReadsAndNeverSeals() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], 1, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        a.sync.send(b.keys.pk, "с телефона");
        rounds(a);
        Phone tablet = new Phone(a.master, "", new MemoryLocal()); // the same identity, nothing else
        tablet.sync.restored();
        b.sync.send(a.keys.pk, "привет обоим");
        rounds(b, tablet);
        assertTrue(tablet.sync.passive());
        rounds(tablet, b, tablet);
        assertEquals(Arrays.asList("привет обоим"), tablet.texts(b, false)); // it reads
        assertEquals(Arrays.asList("с телефона"), tablet.texts(b, true)); // and adopts what the phone wrote
        assertTrue(tablet.sync.send(b.keys.pk, "с планшета")); // written, it waits behind the fence
        assertEquals(0, row(tablet.mine(b), "с планшета").n); // unnumbered, ⏱
        int sent = relay.received.size();
        rounds(tablet, tablet);
        assertEquals(sent, relay.received.size()); // nothing published
        assertEquals(Msg.QUEUED, row(tablet.mine(b), "с планшета").state);
    }

    @Test
    public void aClearedChatWithdrawsWhatIsUnreadAndKeepsTheNumbers() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "раз");
        a.sync.send(b.keys.pk, "два");
        rounds(a);
        long last = a.counters(b).lastN;
        assertEquals(2, onStore(a, b).items.size());
        a.sync.forget(b.keys.pk, -1);
        assertEquals(Arrays.asList(Msg.WITHDRAWN, Msg.WITHDRAWN), states(a.mine(b))); // kept unseen, never sent
        rounds(a);
        assertTrue(onStore(a, b).items.isEmpty()); // withdrawn from the store
        a.sync.send(b.keys.pk, "три");
        rounds(a, b);
        List<Msg.Row> mine = a.mine(b);
        assertTrue(mine.get(mine.size() - 1).n > last); // the numbering goes on
        assertEquals(Arrays.asList("три"), b.texts(a, false));
        rounds(a);
        assertEquals(Arrays.asList(Msg.WITHDRAWN, Msg.WITHDRAWN, Msg.DELIVERED), states(a.mine(b))); // they stay so
    }

    @Test
    public void anEndedFriendshipGetsOneClearingVersionThenNothing() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "ты тут?");
        rounds(a);
        assertEquals(1, onStore(a, b).items.size());
        b.sync.remove(a.keys.pk);
        rounds(b, a); // Alice's half goes too, and what she wrote with it
        assertEquals(Peer.NONE, a.relation(b));
        assertTrue(onStore(a, b).items.isEmpty());
        int sent = sentBy(a, Msg.TYPE);
        rounds(a, a, a);
        assertEquals(sent, sentBy(a, Msg.TYPE));
        assertFalse(a.sync.unpublished());
    }

    /** A MSG of a friend's, signed and sealed for me, holding garbage: nothing of it is written, nothing breaks. */
    @Test
    public void aGarbledMessageWritesNothing() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        java.util.Random random = new java.util.Random(131);
        byte[] key = b.keys.msgTo(a.keys.pk, a.keys.xpk);
        for (int i = 0; i < 60; ) {
            byte[] plain = new byte[random.nextInt(300)];
            random.nextBytes(plain);
            if (i % 2 == 0 && plain.length > 5) {
                plain[0] = Msg.FMT;
                plain[1] = 0;
                plain[2] = 1; // the frame right, a known kind garbled
                plain[3] = 1;
                plain[4] = (byte) new int[] {Msg.TEXT, Msg.PART, Msg.BOOK, Msg.REACTION}[random.nextInt(4)];
            }
            try {
                Msg.decode(plain);
                continue; // it reads: no garbage, whatever it says
            } catch (TrException expected) {
                i++;
            }
            tick(60_000); // a minute apart: each one a newer version, none ahead of the clock
            relay.inject(Msg.seal(b.keys, a.keys.shortId, key, TrObject.minute(a.sync.now()), new byte[4], plain),
                    b.keys.pk);
            rounds(a);
        }
        assertTrue(a.local.rows.isEmpty());
        assertEquals(0, a.counters(b).ackIn);
        b.sync.send(a.keys.pk, "а это читается");
        rounds(b, b, a); // b's own version goes past the garbage it finds in its stream
        assertEquals(Arrays.asList("а это читается"), a.texts(b, false));
    }

    @Test
    public void aFriendOnAnOldAppKeepsTheMessageAndReadsItOnceUpdated() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        long ver = b.sync.num(Sync.VER, 0) + 1; // an 8.6 status: the install number, no features
        TrObject old = new Status(Status.PAUSED, 5, false, new byte[6], 0, 0, Collections.singletonList(
                new Field(Status.INSTALL, b.install))).seal(b.keys, ver, new byte[4]);
        relay.inject(old, b.keys.pk);
        rounds(a);
        assertEquals(0, a.sync.features(b.keys.pk)); // «Борис увидит сообщения после обновления»
        a.sync.send(b.keys.pk, "ты ещё на старой версии?");
        rounds(a);
        assertNotNull(onStore(a, b)); // sending is never held back

        // Boris's 8.6 app kept the object, as it keeps any, and did not read it: an exact copy is never read again
        TrObject kept = relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId);
        b.local.object(kept.stream(a.keys.pk), a.keys.pk, kept, true);
        assertTrue(b.texts(a, false).isEmpty());
        Phone updated = b.restart(); // 8.7 starts: what was kept and not read is read once
        rounds(updated);
        assertEquals(Arrays.asList("ты ещё на старой версии?"), updated.texts(a, false));
        rounds(a);
        assertEquals(Msg.FEATURE, a.sync.features(b.keys.pk)); // his acknowledgement says it
        assertEquals(Arrays.asList(Msg.DELIVERED), states(a.mine(b)));
    }

    @Test
    public void everyStatusSaysWhatTheAppReads() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        b.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], 3, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        rounds(b, a);
        Status s = Status.open(relay.object(b.keys.pk, Status.TYPE, Bytes.NONE), Keys.GROUP_EPOCH,
                b.keys.group(Keys.GROUP_EPOCH));
        assertArrayEquals(new byte[] {Msg.FEATURE}, Field.find(s.fields, Status.FEATURES));
        assertEquals(Msg.FEATURE, a.sync.features(b.keys.pk));
    }

    /**
     * The DHT record: STATUS, my one MSG while the store is out of reach, LINKs saying yes, friends' statuses; with
     * the store back, my MSG only once a message of mine has waited 30 minutes for its acknowledgement (the friend
     * may reach only the DHT), in a window cut to the record's, till it is acknowledged.
     */
    @Test
    public void theDhtRecordCarriesMyMessageWhileTheStoreIsOutOfReachOrAMessageWaitsLong() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        Phone c = new Phone("Вера");
        Phone d = new Phone("Глеб");
        friends(a, b);
        friends(a, c);
        rounds(d);
        a.sync.search(relay, "Глеб");
        a.sync.request(d.keys.pk);
        rounds(a);
        a.sync.remove(d.keys.pk); // a LINK saying no
        b.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], 1, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        a.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], 2, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        rounds(a, b, a);
        assertNull(a.sync.dhtMessage());
        String no = TrObject.stream(a.keys.pk, Link.TYPE, d.keys.shortId);
        assertFalse(Link.sent(a.local.object(no), a.keys, a.local.identity(d.keys.pk)).yes);

        a.sync.reachable(false);
        a.sync.send(b.keys.pk, MsgTest.repeat("длинное сообщение ", 10));
        a.sync.send(b.keys.pk, "и ещё одно");
        Sync.Transport cut = request -> {
            throw new IOException("no route");
        };
        tick(6_000);
        try {
            a.sync.round(cut, false);
        } catch (IOException expected) {
            // sealed all the same
        }
        TrObject msg = a.sync.dhtMessage();
        assertNotNull(msg);
        assertTrue(msg.raw.length <= 320);
        List<TrObject> inside = Dht.objects(Dht.record(a.local, a.keys, null, msg));
        List<Long> types = new ArrayList<>();
        for (TrObject o : inside) {
            types.add(o.type);
            assertFalse(o.stream(a.keys.pk).equals(no)); // never a "no"
        }
        assertEquals(Arrays.asList((long) Status.TYPE, (long) Msg.TYPE, (long) Link.TYPE, (long) Link.TYPE,
                (long) Status.TYPE), types);
        assertTrue(inside.get(2).ver >= inside.get(3).ver); // the newest LINK first
        assertArrayEquals(b.keys.shortId, inside.get(4).owner); // a friend's status

        a.sync.reachable(true);
        assertNull(a.sync.dhtMessage());
        rounds(a);
        assertEquals(2, onStore(a, b).items.size()); // back on the store: the whole window again
        assertNull(a.sync.dhtMessage()); // nothing of mine has waited long yet

        tick(ChatSync.WAITS_MS); // Борис has not acknowledged them for 30 minutes: he may reach only the DHT
        rounds(a);
        TrObject waits = a.sync.dhtMessage();
        assertNotNull(waits);
        assertTrue(waits.raw.length <= 320);
    }

    /**
     * F18: Алиса reaches the store, Борис only the DHT. A message of hers unacknowledged for 30 minutes goes in her
     * record too, in a window cut to the record's (the store gets the same object), till he acknowledges it through
     * his record; then her record carries no MSG again. Nothing is lost or doubled.
     */
    @Test
    public void aMessageUnacknowledgedFor30MinutesGoesByTheDhtTooTillItIsAcknowledged() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        List<String> said = Arrays.asList(MsgTest.words(50, 170), MsgTest.words(51, 170)); // a record's window: one
        for (String s : said) {
            a.sync.send(b.keys.pk, s);
        }
        rounds(a);
        assertEquals(2, onStore(a, b).items.size()); // the store's window holds both
        tick(ChatSync.WAITS_MS - 60_000);
        rounds(a);
        assertNull(a.sync.dhtMessage()); // 29 minutes: the store alone
        assertEquals(2, onStore(a, b).items.size());

        tick(60_000);
        rounds(a);
        TrObject waits = a.sync.dhtMessage();
        assertNotNull(waits);
        assertTrue(waits.raw.length <= 320);
        assertEquals(1, onStore(a, b).items.size()); // one object for both ways
        assertArrayEquals(relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId).raw, waits.raw);
        List<Integer> delivered = Arrays.asList(Msg.DELIVERED, Msg.DELIVERED);
        for (int i = 0; i < 8 && !delivered.equals(states(a.mine(b))); i++) {
            assertNotNull(a.sync.dhtMessage()); // till both are acknowledged
            dht(a, b); // Борис reads her record only
            offline(b); // and acknowledges in his
            dht(b, a); // which reaches her (a bridge, or her own lookup)
            rounds(a); // her store answers: the next window is sealed
        }
        assertEquals(delivered, states(a.mine(b)));
        assertEquals(said, b.texts(a, false));
        assertNull(a.sync.dhtMessage()); // nothing waits: no MSG in her record while the store answers
    }

    /**
     * F18 the other way: Борис on the DHT alone writes to Алиса, who reaches the store and reads his record (a
     * bridge). Her acknowledgement goes in her record once his still carries a message she acknowledged, written 30
     * minutes ago, till his record lets it go; so his window never stalls and his later messages go on.
     */
    @Test
    public void myAcknowledgementGoesByTheDhtWhileTheFriendStillCarriesWhatIAcknowledged() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        List<String> said = new ArrayList<>(Arrays.asList(MsgTest.words(60, 170), MsgTest.words(61, 170)));
        for (String s : said) {
            b.sync.send(a.keys.pk, s); // a record's window holds one
        }
        offline(b);
        dht(b, a);
        rounds(a); // she acknowledges on the store, which he does not reach
        assertEquals(said.subList(0, 1), a.texts(b, false));
        assertNull(a.sync.dhtMessage()); // written just now: the store alone
        offline(b);
        dht(b, a);
        assertFalse(states(b.mine(a)).contains(Msg.DELIVERED)); // he never heard of it

        tick(ChatSync.WAITS_MS);
        said.add("и ещё одно");
        b.sync.send(a.keys.pk, said.get(2));
        List<Integer> delivered = Arrays.asList(Msg.DELIVERED, Msg.DELIVERED, Msg.DELIVERED);
        for (int i = 0; i < 12 && !delivered.equals(states(b.mine(a))); i++) {
            offline(b);
            dht(b, a); // a bridge
            rounds(a);
            if (a.sync.dhtMessage() == null) {
                tick(ChatSync.WAITS_MS); // the newest of his, acknowledged on the store only: 30 minutes on
                continue;
            }
            dht(a, b); // her acknowledgement, from her record
        }
        assertEquals(delivered, states(b.mine(a)));
        assertEquals(said, a.texts(b, false));
        offline(b); // his window empty now
        dht(b, a);
        assertNull(a.sync.dhtMessage()); // he carries nothing she acknowledged: her record has no MSG again
    }

    @Test
    public void aFriendsMessageFromTheirDhtRecordIsCarriedToTheStore() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        Phone c = new Phone("Вера");
        friends(a, b);
        friends(b, c);
        b.sync.reachable(false);
        b.sync.send(c.keys.pk, "через DHT");
        tick(6_000);
        try {
            b.sync.round(request -> {
                throw new IOException("no route");
            }, false);
        } catch (IOException expected) {
            // sealed all the same
        }
        Dht.Item record = Dht.mine(b.local, b.keys, null, TrObject.minute(b.sync.now()), null, b.sync.dhtMessage());
        assertNull(relay.object(b.keys.pk, Msg.TYPE, c.keys.shortId));
        assertTrue(a.sync.dht(record)); // a, b's friend but no friend of c's, reads b's record
        rounds(a); // and passes it on
        assertNotNull(relay.object(b.keys.pk, Msg.TYPE, c.keys.shortId));
        rounds(c);
        assertEquals(Arrays.asList("через DHT"), c.texts(b, false));
    }

    @Test
    public void theOpenFeedCarriesNoMessages() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        Phone c = new Phone("Вера"); // reads the whole open network, friends of neither
        friends(a, b);
        a.sync.send(b.keys.pk, "только Борису");
        rounds(a, c);
        assertNull(c.local.object(TrObject.stream(a.keys.pk, Msg.TYPE, b.keys.shortId)));
    }

    // ---- what the review of the engine found ----

    private static final Sync.Transport CUT = request -> {
        throw new IOException("no route");
    };

    /** A round while the store is out of reach: what is due is sealed all the same. */
    private void offline(Phone p) {
        tick(6_000);
        p.sync.reachable(false);
        try {
            p.sync.round(CUT, false);
        } catch (IOException expected) {
            // sealed, not sent
        }
    }

    /** {@code from}'s DHT record read by {@code to}, the next chat's turn after it. */
    private void dht(Phone from, Phone to) throws TrException {
        to.sync.dht(Dht.mine(from.local, from.keys, null, TrObject.minute(from.sync.now()), null,
                from.sync.dhtMessage()));
        from.sync.dhtRotate();
    }

    private static Msg.Row row(List<Msg.Row> rows, String text) throws TrException {
        Msg.Row found = null;
        for (Msg.Row r : rows) {
            if (r.kind == Msg.TEXT && text.equals(Msg.text(r.body))) {
                assertNull("twice: " + text, found);
                found = r;
            }
        }
        assertNotNull(text, found);
        return found;
    }

    /**
     * Two installs of one identity writing at once from the same last number give two messages the same id in the
     * same version; the store keeps the larger hash and says "taken" to both. The one whose message lost sees it in
     * its own stream and sends it again under a new number: the friend gets both, once each, and neither text is
     * marked delivered for the other's. Both orders of arrival at the store.
     */
    @Test
    public void twoWritersOfOneNumberBothGetThrough() throws Exception {
        for (boolean loserFirst : new boolean[] {true, false}) {
            Phone a = new Phone("Алиса");
            Phone b = new Phone("Борис");
            friends(a, b);
            Phone tablet = new Phone(a.master, null, a.local.copy()); // a second writer, before either sees the other
            long minute = TrObject.minute(a.sync.now());
            for (Phone p : Arrays.asList(a, tablet)) { // the same next number and the same next version, for sure
                Msg.Counters c = new Msg.Counters();
                c.lastN = a.sync.now() - TrObject.EPOCH + 100;
                p.local.counters(b.keys.pk, c);
                p.sync.put(Sync.VER, minute + 5);
            }
            a.sync.send(b.keys.pk, "с телефона");
            tablet.sync.send(b.keys.pk, "с планшета");
            long shared = a.mine(b).get(0).n;
            assertEquals(shared, tablet.mine(b).get(0).n);
            offline(a);
            offline(tablet);
            String s = TrObject.stream(a.keys.pk, Msg.TYPE, b.keys.shortId);
            TrObject mine = a.local.object(s);
            TrObject other = tablet.local.object(s);
            assertEquals(mine.ver, other.ver);
            Phone winner = mine.newerThan(other) ? a : tablet;
            Phone loser = winner == a ? tablet : a;
            String lost = loser == a ? "с телефона" : "с планшета";
            for (Phone p : loserFirst ? Arrays.asList(loser, winner) : Arrays.asList(winner, loser)) {
                p.sync.reachable(true);
                rounds(p);
            }
            rounds(b); // the store's choice: the winner's text under the shared number
            assertEquals(loser == a ? "с планшета" : "с телефона",
                    Msg.text(b.local.message(a.keys.pk, false, shared).body));
            for (int i = 0; i < 4; i++) {
                rounds(loser, winner, b);
            }
            List<String> got = b.texts(a, false);
            Collections.sort(got);
            assertEquals(Arrays.asList("с планшета", "с телефона"), got); // both, once each
            String won = loser == a ? "с планшета" : "с телефона";
            for (Phone p : Arrays.asList(a, tablet)) { // under the shared number, on both: what the friend has
                assertEquals(won, Msg.text(p.local.message(b.keys.pk, true, shared).body));
                assertEquals(Msg.DELIVERED, p.local.message(b.keys.pk, true, shared).state);
            }
            Msg.Row again = row(loser.mine(b), lost);
            assertTrue(again.n > shared); // it went again under a new number, and arrived
            assertEquals(Msg.DELIVERED, again.state);
            // the winner keeps a copy of it only if a window of the loser's holding it reached it: the store keeps
            // the newest version alone; when it did, it is the same number, acknowledged
            for (Msg.Row r : winner.mine(b)) {
                assertTrue(r.n == shared || r.n == again.n && (r.state == Msg.DELIVERED || r.state == Msg.RETIRED));
            }
        }
    }

    /** A backup taken after a message was written and before it went: it goes once, under its number. */
    @Test
    public void aBackupTakenRightAfterSendingSendsItOnce() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "один раз");
        MemoryLocal backup = a.local.copy(); // numbered, not sealed yet
        rounds(a);
        Phone again = new Phone(a.master, null, backup);
        again.sync.restored();
        for (int i = 0; i < 3; i++) {
            rounds(again, b);
        }
        assertEquals(Arrays.asList("один раз"), b.texts(a, false));
        assertEquals(1, again.mine(b).size());
        assertEquals(Msg.DELIVERED, again.mine(b).get(0).state);
    }

    /**
     * A passive install mirrors a message the active one then withdraws: the newer, empty window retires it there
     * too, so taking over never sends it.
     */
    @Test
    public void aMessageWithdrawnElsewhereIsNeverSentAfterATakeover() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], 1, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        a.sync.send(b.keys.pk, "передумала");
        rounds(a);
        Phone tablet = new Phone(a.master, "", new MemoryLocal());
        tablet.sync.restored();
        rounds(tablet);
        assertTrue(tablet.sync.passive());
        assertEquals(Msg.MIRRORED, row(tablet.mine(b), "передумала").state);
        a.sync.forget(b.keys.pk, a.mine(b).get(0).id); // «Удалить у себя» before Boris read it
        rounds(a, tablet);
        assertTrue(onStore(a, b).items.isEmpty());
        assertEquals(Msg.RETIRED, row(tablet.mine(b), "передумала").state); // unseen, never sent
        tablet.sync.takeOver();
        rounds(tablet, tablet, b);
        assertTrue(onStore(a, b).items.isEmpty());
        assertTrue(b.texts(a, false).isEmpty());
    }

    /**
     * After a takeover nothing of the chats goes until my own stream was read again in an answer the store finished;
     * and in each round, nothing before an answer showed the store is the one known.
     */
    @Test
    public void aTakeoverReadsMyStreamBeforeAnyMessageGoes() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], 1, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        rounds(a);
        a.sync.send(b.keys.pk, "до планшета");
        rounds(a);
        Phone tablet = new Phone(a.master, "", new MemoryLocal());
        tablet.sync.restored();
        rounds(tablet);
        assertTrue(tablet.sync.passive());
        b.sync.send(a.keys.pk, "привет");
        rounds(b, tablet); // the tablet has it: its acknowledgement lags what its stale stream says
        for (int i = 0; i < 6; i++) {
            a.sync.send(b.keys.pk, "с телефона " + i);
        }
        rounds(a); // the phone acknowledges and writes on; the tablet has not read that
        tablet.sync.takeOver();
        relay.room = 400; // its own stream takes several answers
        int[] firstMsg = {-1};
        int[] call = {0};
        tick(6_000);
        tablet.sync.round(request -> {
            boolean first = call[0]++ == 0;
            boolean gated = tablet.sync.num(Sync.MSG_GATE, 0) != 0 || first;
            int before = relay.received.size();
            byte[] answer = relay.call(request);
            for (TrObject o : relay.received.subList(before, relay.received.size())) {
                if (o.type == Msg.TYPE && Arrays.equals(o.owner, a.keys.shortId)) {
                    assertFalse("a message went before my stream was read", gated);
                    firstMsg[0] = Math.max(firstMsg[0], call[0]);
                }
            }
            return answer;
        }, false);
        relay.room = 8192 - 24;
        rounds(tablet, tablet, b);
        assertEquals(0, tablet.sync.num(Sync.MSG_GATE, 0));
        assertEquals(7, tablet.texts(b, true).size()); // merged, never overwritten
        assertEquals(7, b.texts(a, false).size());
    }

    /** A store wiped is seen only in its answer: the round's first request carries none of my messages. */
    @Test
    public void theFirstRequestOfARoundCarriesNoMessageOfMine() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "до сброса");
        rounds(a);
        relay.wipe();
        a.sync.send(b.keys.pk, "после сброса");
        int[] call = {0};
        tick(6_000);
        a.sync.round(request -> {
            int before = relay.received.size();
            byte[] answer = relay.call(request);
            if (call[0]++ == 0) {
                for (TrObject o : relay.received.subList(before, relay.received.size())) {
                    assertTrue(o.type != Msg.TYPE);
                }
            }
            return answer;
        }, false);
        rounds(a, b, a, b);
        assertEquals(Arrays.asList("до сброса", "после сброса"), b.texts(a, false));
    }

    /** Acknowledgements and numbers far past the clock are garbage: nothing of them is kept. */
    @Test
    public void numbersPastTheClockAreNeverKept() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        long far = a.sync.now() - TrObject.EPOCH + 2 * 24 * 3600;
        byte[] key = b.keys.msgTo(a.keys.pk, a.keys.xpk);
        long ver = b.sync.num(Sync.VER, 0);
        relay.inject(Msg.seal(b.keys, a.keys.shortId, key, ++ver, new byte[4], Msg.encode(Long.MAX_VALUE,
                Collections.<Msg.Item>emptyList())), b.keys.pk);
        rounds(a);
        relay.inject(Msg.seal(b.keys, a.keys.shortId, key, ++ver, new byte[4], Msg.encode(0,
                Collections.singletonList(new Msg.Item(far, Msg.TEXT, Msg.text("из будущего"))))), b.keys.pk);
        rounds(a);
        assertTrue(a.local.rows.isEmpty());
        assertEquals(0, a.counters(b).ackOut);
        assertEquals(0, a.counters(b).lastN);
        a.sync.send(b.keys.pk, "всё в порядке");
        assertTrue(a.mine(b).get(0).n < far);
    }

    /** Two phones that reach only the DHT: windows one way, acknowledgements the other, each record in turn. */
    @Test
    public void twoPhonesOnTheDhtAloneTalkInWindowsAndAcknowledgements() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        List<String> said = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            said.add(MsgTest.words(40 + i, 170)); // about 170 bytes each, none deflates much: a window each
            a.sync.send(b.keys.pk, said.get(i));
        }
        for (int i = 0; i < 12 && b.texts(a, false).size() < said.size(); i++) {
            offline(a);
            dht(a, b);
            offline(b);
            dht(b, a);
        }
        assertEquals(said, b.texts(a, false));
        offline(a);
        dht(a, b);
        offline(b);
        dht(b, a);
        assertEquals(Arrays.asList(Msg.DELIVERED, Msg.DELIVERED, Msg.DELIVERED), states(a.mine(b)));
    }

    /** Only an object within 320 bytes signed goes into my record (319 and 320 do, 321 does not); chats in turn. */
    @Test
    public void theDhtCarriesObjectsOf320BytesAtMostAndTheChatsInTurn() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        Phone c = new Phone("Вера");
        friends(a, b);
        friends(a, c);
        a.sync.reachable(false);
        String s = TrObject.stream(a.keys.pk, Msg.TYPE, b.keys.shortId);
        byte[] key = a.keys.msgTo(b.keys.pk, b.keys.xpk);
        a.local.counters(b.keys.pk, new Msg.Counters());
        long ver = a.sync.num(Sync.VER, 0) + 1;
        for (int size : new int[] {319, 320, 321}) {
            TrObject o = null;
            for (int n = 100; n < 300 && (o == null || o.raw.length != size); n++) {
                byte[] text = new byte[n];
                Arrays.fill(text, (byte) 'a');
                o = Msg.seal(a.keys, b.keys.shortId, key, ver, new byte[4], Msg.encode(0, Collections.singletonList(
                        new Msg.Item(5, Msg.TEXT, Bytes.cat(new byte[] {Msg.UTF8}, text)))));
            }
            assertEquals(size, o.raw.length);
            a.local.object(s, a.keys.pk, o, false);
            assertEquals(size <= 320 ? Hex.of(o.raw) : null, a.sync.dhtMessage() == null ? null
                    : Hex.of(a.sync.dhtMessage().raw));
        }
        a.sync.reachable(true);
        a.sync.send(b.keys.pk, "Борису");
        a.sync.send(c.keys.pk, "Вере");
        offline(a);
        List<String> turns = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            turns.add(Hex.of(a.sync.dhtMessage().key));
            a.sync.dhtRotate();
        }
        assertEquals(turns.get(0), turns.get(2));
        assertEquals(turns.get(1), turns.get(3));
        assertFalse(turns.get(0).equals(turns.get(1)));
        a.sync.reachable(true);
        assertNull(a.sync.dhtMessage());
    }

    /**
     * What an older app kept without reading (8.7 → 8.6 → 8.7): a friend's newer MSG, and my own from another
     * install, are read at the next start; what was read already is not read twice.
     */
    @Test
    public void whatAnOlderAppKeptIsReadAtTheNextStart() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "при 8.7");
        rounds(a, b);
        a.sync.send(b.keys.pk, "при 8.6");
        rounds(a);
        TrObject kept = relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId);
        b.local.object(kept.stream(a.keys.pk), a.keys.pk, kept, true); // 8.6 keeps it, does not read it
        Msg.Counters bc = b.local.counters(a.keys.pk);
        long id = bc.lastN + 1000;
        TrObject own = Msg.seal(b.keys, a.keys.shortId, b.keys.msgTo(a.keys.pk, a.keys.xpk),
                b.sync.num(Sync.VER, 0) + 1, new byte[4], Msg.encode(bc.ackIn, Collections.singletonList(
                        new Msg.Item(id, Msg.TEXT, Msg.text("с планшета при 8.6")))));
        b.local.object(own.stream(b.keys.pk), b.keys.pk, own, true); // my own, by another install, kept unread
        Phone back = b.restart(); // 8.7 again
        rounds(back);
        assertEquals(Arrays.asList("при 8.7", "при 8.6"), back.texts(a, false));
        Msg.Row tablet = row(back.mine(a), "с планшета при 8.6");
        assertEquals(id, tablet.n);
        assertTrue(tablet.state == Msg.MIRRORED || tablet.state == Msg.SENT);
        rounds(back.restart());
        assertEquals(2, b.local.rows(a.keys.pk, false).size());
    }

    /** A friend on an old app never acknowledges: the same window is sealed anew before each expiry, read once. */
    @Test
    public void anOldFriendGetsTheSameWindowRefreshedAndReadsItOnce() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "дождётся");
        rounds(a);
        long id = onStore(a, b).items.get(0).id;
        long ver = relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId).ver;
        for (int i = 0; i < 3; i++) {
            tick(8L * 24 * 3600_000);
            rounds(a);
            TrObject now = relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId);
            assertTrue(now.ver > ver);
            ver = now.ver;
            assertEquals(id, onStore(a, b).items.get(0).id);
            b.local.object(now.stream(a.keys.pk), a.keys.pk, now, true); // kept by 8.6, unread
        }
        rounds(b.restart());
        assertEquals(Arrays.asList("дождётся"), b.texts(a, false));
    }

    /** A restart forgets the pace (a batch may go at once) and a clock set back changes nothing of the rule. */
    @Test
    public void aRestartOrAClockSetBackKeepsTheCounterNearTheClock() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "раз");
        rounds(a);
        a.sync.send(b.keys.pk, "два");
        Phone again = a.restart();
        again.sync.round(relay, false); // at once: no 5 s of memory
        assertEquals(2, onStore(a, b).items.size());
        again.skew -= 3600_000; // the phone's clock an hour back; the store's goes on
        again.sync.send(b.keys.pk, "три");
        again.sync.round(relay, false);
        again.sync.round(relay, false);
        assertEquals(3, onStore(a, b).items.size());
        assertTrue(again.sync.num(Sync.VER, 0) - TrObject.minute(again.sync.now()) <= 16);
        rounds(b);
        assertEquals(Arrays.asList("раз", "два", "три"), b.texts(a, false));
    }

    // ---- round 2: recovery, the writer fence, sticky states ----

    /**
     * Written during a restore, a message waits unnumbered until my own stream and the friend's acknowledgement set
     * the floor: numbered above an acknowledgement higher than the backup knew, it arrives once, ✓✓ comes, and the
     * window empties with a clearing version.
     */
    @Test
    public void aMessageWrittenDuringARestoreIsNumberedAboveWhatTheFriendAcknowledged() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        MemoryLocal backup = a.local.copy();
        Msg.Counters ahead = new Msg.Counters(); // the phone wrote fast after the backup: numbers past the clock
        ahead.lastN = a.sync.now() - TrObject.EPOCH + 1000;
        a.local.counters(b.keys.pk, ahead);
        a.sync.send(b.keys.pk, "после копии");
        long high = a.mine(b).get(0).n;
        rounds(a, b, a); // delivered and acknowledged; the window emptied
        Phone again = new Phone(a.master, null, backup);
        again.sync.restored();
        assertTrue(again.sync.send(b.keys.pk, "из копии"));
        assertEquals(0, row(again.mine(b), "из копии").n); // behind the fence: no number yet
        for (int i = 0; i < 3; i++) {
            rounds(again, b);
        }
        rounds(again);
        assertEquals(Arrays.asList("после копии", "из копии"), b.texts(a, false)); // once
        Msg.Row r = row(again.mine(b), "из копии");
        assertTrue(r.n > high);
        assertEquals(Msg.DELIVERED, r.state);
        assertTrue(onStore(a, b).items.isEmpty()); // cleared
    }

    /** A draft of mine at a higher version, never sent, and the store's older copy holding what the draft lacks. */
    @Test
    public void anOlderWindowOnTheStoreIsMergedIntoAHigherDraft() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        MemoryLocal early = a.local.copy();
        a.sync.send(b.keys.pk, "со старого");
        rounds(a); // on the store
        Phone again = new Phone(a.master, null, early);
        again.sync.put(Sync.VER, TrObject.minute(again.sync.now()) + 8); // ahead, within a chat batch's reach
        again.sync.send(b.keys.pk, "черновик");
        offline(again); // sealed above, never sent
        TrObject draft = again.local.object(TrObject.stream(a.keys.pk, Msg.TYPE, b.keys.shortId));
        assertTrue(draft.ver > relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId).ver);
        again.sync.reachable(true);
        again.sync.restored();
        for (int i = 0; i < 3; i++) {
            rounds(again, b);
        }
        assertEquals(Arrays.asList("со старого", "черновик"), b.texts(a, false)); // nothing lost
        assertTrue(relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId).ver > draft.ver); // published above both
    }

    /**
     * (Round 3: a passive install stays so, as in 8.6; 30 quiet minutes no longer end it.) The writer fence: an
     * install that saw another of mine publish holds its messages (⏱, nothing published, still receiving);
     * «Использовать здесь» opens it; a fresh status of the other closes it again, until the next one.
     */
    @Test
    public void theWriterFenceHoldsOpensAndClosesAgain() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], 1, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        rounds(a);
        Phone tablet = new Phone(a.master, "", new MemoryLocal());
        tablet.sync.restored();
        rounds(tablet);
        assertTrue(tablet.sync.passive());
        tablet.sync.send(b.keys.pk, "с планшета, раз");
        b.sync.send(a.keys.pk, "тебе");
        int sent = sentBy(a, Msg.TYPE);
        rounds(b, tablet, tablet);
        assertEquals(sent, sentBy(a, Msg.TYPE)); // held: nothing published
        assertEquals(Arrays.asList("тебе"), tablet.texts(b, false)); // receiving goes on
        assertTrue(tablet.counters(b).ackIn > 0);

        tablet.sync.takeOver(); // «Использовать здесь»
        rounds(tablet, tablet, b);
        assertEquals(Arrays.asList("с планшета, раз"), b.texts(a, false));

        a.sync.status(new Status(Status.PAUSED, 5, false, new byte[6], 2, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        rounds(a, tablet); // the phone in use again: the tablet holds
        assertTrue(tablet.sync.passive());
        tablet.sync.send(b.keys.pk, "с планшета, два");
        rounds(tablet, b);
        assertEquals(1, b.texts(a, false).size());

        tick((Sync.FENCE + 1) * 60_000); // the phone quiet for 30 minutes: passive all the same
        rounds(tablet, tablet, b);
        assertTrue(tablet.sync.passive());
        assertEquals(1, b.texts(a, false).size());
        tablet.sync.takeOver(); // only «Использовать здесь» ends it
        rounds(tablet, tablet, b);
        assertEquals(Arrays.asList("с планшета, раз", "с планшета, два"), b.texts(a, false));
    }

    /** Withdrawn and retired stay so: through an acknowledgement, an older window adopted, and a restore. */
    @Test
    public void withdrawnAndRetiredStaySo() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.status(new Status(Status.PLAYING, 5, false, new byte[6], 1, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, null);
        a.sync.send(b.keys.pk, "заберу");
        rounds(a);
        TrObject held = relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId);
        Phone tablet = new Phone(a.master, "", new MemoryLocal());
        tablet.sync.restored();
        rounds(tablet); // mirrors it
        rounds(b); // Boris got it, and acknowledges
        a.sync.forget(b.keys.pk, row(a.mine(b), "заберу").id); // withdrawn before the phone read that
        rounds(a, tablet);
        assertEquals(Msg.WITHDRAWN, row(a.mine(b), "заберу").state); // the acknowledgement changes nothing
        assertEquals(Msg.RETIRED, row(tablet.mine(b), "заберу").state); // left out by the newer window
        relay.inject(held, a.keys.pk); // the older window that still held it, again
        rounds(a, tablet);
        assertEquals(Msg.WITHDRAWN, row(a.mine(b), "заберу").state);
        assertEquals(Msg.RETIRED, row(tablet.mine(b), "заберу").state);
        Phone again = new Phone(a.master, null, a.local.copy());
        again.sync.restored();
        rounds(again, again);
        assertEquals(Msg.WITHDRAWN, row(again.mine(b), "заберу").state);
    }

    /** A text in parts withdrawn before its last part went: the friend keeps the parts, never a whole text. */
    @Test
    public void aTextWithdrawnBetweenItsPartsStaysPartialThere() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        String text = MsgTest.words(9, 700);
        assertTrue(Msg.split(text, Msg.PARTS).size() >= 3);
        a.sync.send(b.keys.pk, text);
        rounds(a, b); // the first window: two parts at most
        for (Msg.Row r : a.mine(b)) {
            a.sync.forget(b.keys.pk, r.id);
        }
        rounds(a, b, a, b);
        List<Msg.Row> got = b.local.rows(a.keys.pk, false);
        assertFalse(got.isEmpty());
        for (Msg.Row r : got) {
            assertEquals(Msg.PART, r.kind); // no last part: the chat shows it as partial (Friends.Message.partial)
        }
        assertTrue(onStore(a, b).items.isEmpty());
    }

    // ---- round 3 ----

    private Status playing(int pos) {
        return new Status(Status.PLAYING, 5, false, new byte[6], pos, 0, Collections.<Field>emptyList());
    }

    /** My own window and Boris's acknowledgement, put on the store by hand: another install's, a later page's. */
    private void foreign(Phone a, Phone b, long id, String text, long ack) throws TrException {
        relay.inject(Msg.seal(a.keys, b.keys.shortId, a.keys.msgTo(b.keys.pk, b.keys.xpk),
                a.sync.num(Sync.VER, 0) + 1, new byte[4], Msg.encode(0, Collections.singletonList(
                        new Msg.Item(id, Msg.TEXT, Msg.text(text))))), a.keys.pk);
        if (ack > 0) {
            relay.inject(Msg.seal(b.keys, a.keys.shortId, b.keys.msgTo(a.keys.pk, a.keys.xpk),
                    b.sync.num(Sync.VER, 0) + 1, new byte[4], Msg.encode(ack, Collections.<Msg.Item>emptyList())),
                    b.keys.pk);
        }
    }

    /**
     * (1) A collision during a catch-up sends my message away from its number; an acknowledgement read after it
     * covers far more: it is numbered only above the whole floor, goes, and is delivered then, never before.
     */
    @Test
    public void aDisplacedMessageIsNumberedAboveTheWholeFloor() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "мой"); // numbered, not sent
        long x = a.mine(b).get(0).n;
        foreign(a, b, x, "чужой", x + 1000);
        a.sync.restored();
        rounds(a);
        Msg.Row mine = row(a.mine(b), "мой");
        assertTrue(mine.state != Msg.DELIVERED);
        for (int i = 0; i < 3; i++) {
            rounds(a, b);
        }
        assertTrue(b.texts(a, false).contains("мой")); // it went
        mine = row(a.mine(b), "мой");
        assertTrue(mine.n > x + 1000);
        assertEquals(Msg.DELIVERED, mine.state);
    }

    /**
     * (2) A restore whose backup holds the old phone's latest status: the store gives the very same, never read as
     * new; it holds my chats all the same for 30 minutes from its event (not passive: nothing newer came).
     */
    @Test
    public void aRestoredInstallIsHeldByTheStatusItsBackupHolds() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.status(playing(1), System.currentTimeMillis() / 1000, null);
        rounds(a);
        Phone again = new Phone(a.master, null, a.local.copy());
        again.sync.restored();
        assertTrue(again.sync.chatHeld());
        rounds(again);
        assertFalse(again.sync.passive());
        assertTrue(again.sync.chatHeld());
        again.sync.send(b.keys.pk, "с нового");
        int sent = sentBy(a, Msg.TYPE);
        rounds(again, again);
        assertEquals(sent, sentBy(a, Msg.TYPE));
        tick((Sync.FENCE + 1) * 60_000);
        rounds(again, again, b);
        assertFalse(again.sync.chatHeld());
        assertEquals(Arrays.asList("с нового"), b.texts(a, false));
    }

    /** (2, 5) The same restore with «Использовать здесь»: the chats go at once, after my own stream is read anew. */
    @Test
    public void aRestoredInstallWritesAtOnceAfterUseHere() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.status(playing(1), System.currentTimeMillis() / 1000, null);
        rounds(a);
        Phone again = new Phone(a.master, null, a.local.copy());
        again.sync.restored();
        rounds(again);
        again.sync.send(b.keys.pk, "сразу");
        again.sync.takeOver();
        assertFalse(again.sync.chatHeld());
        rounds(again, again, b);
        assertEquals(Arrays.asList("сразу"), b.texts(a, false));
        a.sync.status(playing(2), System.currentTimeMillis() / 1000, null);
        rounds(a, again); // the old phone's event after the takeover: held again
        assertTrue(again.sync.chatHeld());
    }

    /**
     * (3) No mitigation for a duplicate: a new message written on a restored backup while it catches up, byte for
     * byte one the original install sent (and the store still holds), is a message of its own. It never takes the
     * sent one's number: both go, Boris gets two.
     */
    @Test
    public void aNewMessageAlikeASentOneIsSentAsANewOne() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        MemoryLocal backup = a.local.copy();
        a.sync.send(b.keys.pk, "ок");
        rounds(a, a);
        assertEquals(1, onStore(a, b).items.size()); // sent; Boris has not read it
        Phone again = new Phone(a.master, null, backup);
        again.sync.restored(); // the fence closed while it catches up
        again.sync.send(b.keys.pk, "ок"); // a new one, alike
        assertEquals(0, row(again.mine(b), "ок").n);
        for (int i = 0; i < 3; i++) {
            rounds(again, b);
        }
        assertEquals(Arrays.asList("ок", "ок"), b.texts(a, false));
        List<Msg.Row> mine = again.mine(b);
        assertEquals(2, mine.size());
        assertNotEquals(mine.get(0).n, mine.get(1).n);
        assertTrue(mine.get(0).n > 0 && mine.get(1).n > 0);
    }

    /**
     * (4) When the 30 minutes are over the fence stays shut until a round has read my own stream anew: a message
     * written meanwhile waits too, and the backlog goes first, in the order written.
     */
    @Test
    public void theFenceOpensOnlyThroughTheRereadAndTheBacklogGoesFirst() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.status(playing(1), System.currentTimeMillis() / 1000, null);
        rounds(a);
        Phone again = new Phone(a.master, null, a.local.copy());
        again.sync.restored();
        rounds(again);
        again.sync.send(b.keys.pk, "раньше");
        tick((Sync.FENCE + 1) * 60_000); // over, but no round has read anything yet
        assertFalse(again.sync.chatOpen());
        again.sync.reachable(false);
        assertNull(again.sync.dhtMessage());
        again.sync.reachable(true);
        again.sync.send(b.keys.pk, "позже");
        assertEquals(0, row(again.mine(b), "позже").n); // waits as well
        for (int i = 0; i < 3; i++) {
            rounds(again, b);
        }
        assertEquals(Arrays.asList("раньше", "позже"), b.texts(a, false));
        assertTrue(row(again.mine(b), "раньше").n < row(again.mine(b), "позже").n);
    }

    /**
     * The fence waits for my own stream read anew, not for the whole store: with far more of others' traffic than a
     * round reads, it opens once my stream is read to its end, and the message goes in that very round.
     */
    @Test
    public void theOwnStreamReadOpensTheChatsThoughTheStoreHasMore() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        Phone c = new Phone("Чужая");
        rounds(c);
        for (int i = 0; i < 400; i++) { // ~200 KB in the open feed: eight answers of 8 KB read a part of it
            relay.inject(TrObject.sign(c.keys, 200, 0x3C, Bytes.utf8("x" + i), TrObject.minute(c.sync.now()),
                    new byte[400]), c.keys.pk);
        }
        a.sync.takeOver(); // my own stream is to be read anew before any chat
        a.sync.send(b.keys.pk, "сквозь толпу");
        assertEquals(0, row(a.mine(b), "сквозь толпу").n);
        rounds(a);
        assertFalse(a.sync.caughtUp()); // the store has more to give all along
        assertTrue(a.sync.chatOpen());
        assertNotNull(onStore(a, b));
        rounds(b);
        assertEquals(Arrays.asList("сквозь толпу"), b.texts(a, false));
    }

    /**
     * An older window of mine that looks too far ahead on a clock set back (from the DHT, before any answer of the
     * store's) is kept, not dropped: once the store's answer has set the clock right it is merged, and nothing is
     * late any more.
     */
    @Test
    public void anOlderWindowOfMinePutOffForTheClockIsMergedOnceItIsRight() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        Phone x = new Phone(a.master, null, a.local.copy()); // another install of Alice's
        x.sync.send(b.keys.pk, "с другого");
        offline(x); // sealed, never sent
        TrObject older = x.local.object(TrObject.stream(x.keys.pk, Msg.TYPE, b.keys.shortId));
        assertNotNull(older);
        // past the furthest the shared counter may run ahead of the clock (Sync.AHEAD, 30 minutes): this one's next
        // version is newer than the other's whatever minute of the real clock the test starts in
        tick(31 * 60_000);
        a.sync.send(b.keys.pk, "с этого");
        rounds(a, a);
        assertTrue(relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId).ver > older.ver);
        a.skew -= 2 * 86_400_000L; // the clock set back two days, no answer of the store's since
        assertTrue(a.sync.dht(Dht.Item.sign(x.keys, Dht.SALT, 1, Bytes.cat(new byte[] {1}, older.raw))));
        assertEquals(Arrays.asList("с этого"), a.texts(b, true)); // put off, not merged, not lost
        assertEquals(1, a.sync.chats.deferred().size());
        assertTrue(a.sync.chats.late);
        rounds(a); // the store's answer sets the clock right
        List<String> mine = a.texts(b, true);
        assertEquals(2, mine.size());
        assertTrue(mine.contains("с другого"));
        assertTrue(a.sync.chats.deferred().isEmpty());
        assertFalse(a.sync.chats.late);
    }

    /**
     * (5) PASSIVE keeps its 8.6 meaning: a passive install never takes over by itself, however long the other is
     * quiet; so an 8.6 install is never made passive by one of ours, and two of ours never trade the role.
     */
    @Test
    public void aPassiveInstallNeverTakesOverByItself() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.status(playing(1), System.currentTimeMillis() / 1000, null);
        rounds(a);
        Phone tablet = new Phone(a.master, "", new MemoryLocal());
        tablet.sync.restored();
        rounds(tablet);
        assertTrue(tablet.sync.passive());
        for (int i = 0; i < 3; i++) {
            tick(2 * 3600_000L); // quiet for two hours
            tablet.sync.status(playing(10 + i), System.currentTimeMillis() / 1000, null); // its app would say so
            rounds(tablet, tablet);
            assertTrue(tablet.sync.passive());
            Status st = Status.open(relay.object(a.keys.pk, Status.TYPE, Bytes.NONE), Keys.GROUP_EPOCH,
                    a.keys.group(Keys.GROUP_EPOCH));
            assertArrayEquals(a.install, Field.find(st.fields, Status.INSTALL)); // the phone's alone
            a.sync.status(playing(20 + i), System.currentTimeMillis() / 1000, null);
            rounds(a, tablet);
            assertFalse(a.sync.passive());
            assertTrue(tablet.sync.passive());
        }
    }

    /**
     * (10) A deletion keeps its number: clearing a delivered message, and an older window of mine that still held it;
     * a deleted one whose number another install's window gives another message.
     */
    @Test
    public void aDeletionKeepsItsNumberThroughClearingAndCollisions() throws Exception {
        Phone a = new Phone("Алиса");
        Phone b = new Phone("Борис");
        friends(a, b);
        a.sync.send(b.keys.pk, "было");
        rounds(a);
        TrObject held = relay.object(a.keys.pk, Msg.TYPE, b.keys.shortId);
        rounds(b, a);
        assertEquals(Msg.DELIVERED, row(a.mine(b), "было").state);
        a.sync.forget(b.keys.pk, -1); // «Очистить переписку»
        relay.inject(held, a.keys.pk); // the older window that held it
        rounds(a, a);
        assertEquals(1, a.mine(b).size());
        assertEquals(Msg.WITHDRAWN, row(a.mine(b), "было").state); // not back

        a.sync.send(b.keys.pk, "передумал");
        Msg.Row r = row(a.mine(b), "передумал");
        a.sync.forget(b.keys.pk, r.id); // deleted before it went
        foreign(a, b, r.n, "чужой", 0); // another install's window gives that number another message
        rounds(a, a);
        Msg.Row after = row(a.mine(b), "передумал");
        assertEquals(r.n, after.n); // the deletion keeps its number
        assertEquals(Msg.WITHDRAWN, after.state);
        for (Msg.Row m : a.mine(b)) {
            assertFalse("чужой".equals(Msg.text(m.body))); // and that number is not taken again from an older window
        }
    }
}
