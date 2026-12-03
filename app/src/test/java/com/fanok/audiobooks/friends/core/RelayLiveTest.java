package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assume.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/**
 * Two phones make friends through a live node, end to end. Skipped unless {@code FRIENDS_RELAY} (an environment
 * variable or system property) names the node, e.g. the reference one: {@code python relay/ref_relay.py 8941 16} and
 * {@code FRIENDS_RELAY=http://127.0.0.1:8941/ FRIENDS_POW=16}; {@code FRIENDS_POW} is the node's proof of work
 * (22 by default). Every run creates two new identities on that node.
 */
public class RelayLiveTest {

    private static final SecureRandom RANDOM = new SecureRandom();

    static String setting(String name) {
        String v = System.getenv(name);
        return v != null && !v.isEmpty() ? v : System.getProperty(name);
    }

    private static byte[] random(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    static byte[] post(String url, byte[] body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(8000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Content-Type", "application/octet-stream");
        c.setRequestProperty("User-Agent", "tropa/1");
        try (OutputStream out = c.getOutputStream()) {
            out.write(body);
        }
        assertEquals("HTTP status", 200, c.getResponseCode());
        ByteArrayOutputStream answer = new ByteArrayOutputStream();
        try (InputStream in = c.getInputStream()) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                answer.write(buf, 0, n);
            }
        }
        return answer.toByteArray();
    }

    /** Reads {@code subs} to the end, following {@code more}; returns every object, in order. */
    private static List<TrObject> read(String url, List<Wire.Sub> subs) throws Exception {
        List<TrObject> out = new ArrayList<>();
        for (int page = 0; page < 50; page++) {
            Wire.Synced r = Wire.parseSync(post(url, Wire.sync(Collections.<TrObject>emptyList(), subs)), subs.size());
            out.addAll(r.objects);
            List<Wire.Sub> next = new ArrayList<>();
            for (int i = 0; i < subs.size(); i++) {
                next.add(new Wire.Sub(subs.get(i).kind, subs.get(i).sid, r.cursors.get(i)));
            }
            subs = next;
            if (!r.more) {
                return out;
            }
        }
        throw new AssertionError("more than 50 pages");
    }

    private static TrObject find(List<TrObject> objects, long type, byte[] owner) {
        for (TrObject o : objects) {
            if (o.type == type && Arrays.equals(o.owner, owner)) {
                return o;
            }
        }
        throw new AssertionError("no object of type " + type);
    }

    @Test
    public void twoPhonesBecomeFriendsByNameAndCode() throws Exception {
        String url = setting("FRIENDS_RELAY");
        assumeTrue("FRIENDS_RELAY not set", url != null && !url.isEmpty());
        String pow = setting("FRIENDS_POW");
        int bits = pow != null && !pow.isEmpty() ? Integer.parseInt(pow) : Identity.POW_BITS;

        Wire.Info info = Wire.parseInfo(post(url, Wire.info()));
        assertEquals(Wire.CAPS_EXT, info.caps & Wire.CAPS_EXT);
        long start = info.seq;
        long ver = TrObject.nextVersion(0, System.currentTimeMillis() / 1000);
        String suffix = Hex.of(random(3)).toUpperCase(Locale.ROOT);
        Keys a = new Keys(random(32));
        Keys b = new Keys(random(32));
        Identity ia = new Identity(a.pk, a.xpk, 0, "Алиса-" + suffix,
                Collections.singletonList(new Field(Identity.POW, Identity.solve(a.pk, bits))));
        Identity ib = new Identity(b.pk, b.xpk, Identity.CAPS_MIRROR, "Борис-" + suffix,
                Collections.singletonList(new Field(Identity.POW, Identity.solve(b.pk, bits))));
        assertTrue(ia.proven(bits) && ib.proven(bits));
        byte[] book = random(6);
        Status sa = new Status(Status.PLAYING, 5, false, book, 12345, 0,
                Collections.singletonList(new Field(Status.INSTALL, random(4))));
        Status sb = new Status(Status.PAUSED, 10, false, book, 54321, 2,
                Collections.singletonList(new Field(Status.INSTALL, random(4))));

        // Alice typed Boris's name and code: her LINK carries his code secret; Boris answers with his own LINK
        AddCode borisCode = AddCode.parse(AddCode.of(b.pk, b.codeSecret(0)).toString().toLowerCase(Locale.ROOT));
        List<TrObject> fromA = Arrays.asList(ia.sign(a, ver), sa.seal(a, ver, Hex.bytes("00000001")),
                new Link(Keys.GROUP_EPOCH, a.group(Keys.GROUP_EPOCH), borisCode.secret, "Привет!").seal(a, ib, ver,
                        Hex.bytes("00000002")));
        List<TrObject> fromB = Arrays.asList(sb.seal(b, ver, Hex.bytes("00000001")), ib.sign(b, ver),
                new Link(Keys.GROUP_EPOCH, b.group(Keys.GROUP_EPOCH), 0, "").seal(b, ia, ver, Hex.bytes("00000002")));
        for (List<TrObject> batch : Arrays.asList(fromA, fromB)) {
            Wire.Synced r = Wire.parseSync(post(url, Wire.sync(batch, Collections.<Wire.Sub>emptyList())), 0);
            assertEquals("accepted", 7, r.accepted);
            assertTrue(r.wanted.isEmpty());
        }

        // a second phone of Alice's reads it all back
        List<TrObject> ofBoris = read(url, Collections.singletonList(new Wire.Sub(Wire.Sub.OWNER, b.shortId, 0)));
        assertEquals(new HashSet<>(fromB), new HashSet<>(ofBoris));
        List<TrObject> inbox = read(url, Collections.singletonList(new Wire.Sub(Wire.Sub.INBOX, a.shortId, 0)));
        assertEquals(Arrays.asList(fromB.get(1), fromB.get(2)), inbox);
        List<TrObject> all = read(url, Collections.singletonList(new Wire.Sub(Wire.Sub.ALL, null, start)));
        Set<TrObject> everything = new HashSet<>(fromA);
        everything.addAll(fromB);
        assertTrue(new HashSet<>(all).containsAll(everything));

        Identity boris = Identity.of(find(inbox, Identity.TYPE, b.shortId));
        Link toAlice = Link.open(find(inbox, Link.TYPE, b.shortId), a, boris);
        assertTrue(toAlice.yes);
        assertEquals(0, toAlice.code);
        TrObject status = find(ofBoris, Status.TYPE, b.shortId);
        assertTrue(status.signedBy(boris.pk));
        Status heard = Status.open(status, toAlice.epoch, toAlice.group);
        assertEquals(Status.PAUSED, heard.state);
        assertEquals(54321, heard.pos);
        assertArrayEquals(book, heard.book);

        // and Boris, from his side, accepts Alice's request by his code, then hears her
        Identity alice = Identity.of(find(all, Identity.TYPE, a.shortId));
        Link toBoris = Link.open(find(all, Link.TYPE, a.shortId), b, alice);
        assertEquals(b.codeSecret(0), toBoris.code);
        assertEquals("Привет!", toBoris.greeting);
        TrObject aliceStatus = find(all, Status.TYPE, a.shortId);
        assertEquals(Status.PLAYING, Status.open(aliceStatus, toBoris.epoch, toBoris.group).state);

        // FIND: by the code's tag, then by a nickname prefix in another case
        List<Identity> byCode = new ArrayList<>();
        for (TrObject o : Wire.parseFind(post(url, Wire.find(Wire.BY_ID, borisCode.prefix()))).objects) {
            Identity id = Identity.of(o);
            if (borisCode.matches(id.pk) && id.nick.equalsIgnoreCase("БОРИС-" + suffix)) {
                byCode.add(id);
            }
        }
        assertEquals(1, byCode.size());
        assertArrayEquals(b.pk, byCode.get(0).pk);
        List<TrObject> byNick = Wire.parseFind(post(url, Wire.find(Wire.BY_NICK,
                Bytes.utf8("бОРИС-" + suffix.toLowerCase(Locale.ROOT))))).objects;
        assertEquals(Collections.singletonList(fromB.get(1)), byNick);

        assertTrue("online", Wire.parseInfo(post(url, Wire.info())).online >= 2);
    }

    private static SyncTest.Phone phone(String nick, int bits) throws InterruptedException {
        byte[] master = random(32);
        return new SyncTest.Phone(master, nick, Identity.solve(new Keys(master).pk, bits));
    }

    /**
     * The project's list of entries as relay/manifest.py published it on the node ({@code FRIENDS_PROJECT_PK}: the
     * key it signed with), read through SYNC by a phone that pins that key, on an unmetered network and a metered one.
     */
    @Test
    public void theProjectsListComesThroughSync() throws Exception {
        String url = setting("FRIENDS_RELAY");
        String project = setting("FRIENDS_PROJECT_PK");
        assumeTrue("FRIENDS_RELAY and FRIENDS_PROJECT_PK not set", url != null && !url.isEmpty() && project != null
                && !project.isEmpty());
        String pow = setting("FRIENDS_POW");
        int bits = pow != null && !pow.isEmpty() ? Integer.parseInt(pow) : Identity.POW_BITS;
        Sync.Transport node = request -> post(url, request);
        for (boolean metered : new boolean[] {false, true}) {
            SyncTest.Phone a = phone("Список-" + Hex.of(random(3)), bits);
            a.sync.project(Hex.bytes(project));
            a.sync.round(node, metered);
            a.sync.round(node, metered);
            List<String> got = new ArrayList<>();
            for (Manifest.Entry e : Manifest.entries(a.local, Hex.bytes(project))) {
                got.add(e.kind + " " + e.text);
            }
            System.out.println("manifest, " + (metered ? "metered" : "unmetered") + ": " + got);
            assertFalse(got.isEmpty());
        }
    }

    /** «Сейчас в сети» through a live node: A listens openly, B (no friend) sees A with the book and asks A. */
    @Test
    public void anOpenListenerIsSeenAndAskedByAStranger() throws Exception {
        String url = setting("FRIENDS_RELAY");
        assumeTrue("FRIENDS_RELAY not set", url != null && !url.isEmpty());
        String pow = setting("FRIENDS_POW");
        int bits = pow != null && !pow.isEmpty() ? Integer.parseInt(pow) : Identity.POW_BITS;
        Sync.Transport node = request -> post(url, request);
        String suffix = Hex.of(random(3)).toUpperCase(Locale.ROOT);
        SyncTest.Phone a = phone("Открыто-" + suffix, bits);
        SyncTest.Phone b = phone("Гость-" + suffix, bits);
        a.sync.round(node, false);
        b.sync.round(node, false);
        a.sync.open(true);
        Card book = Card.book("https://example.org/open/" + suffix, "Град обреченный", "Стругацкие", "", "", "", "");
        a.sync.status(new Status(Status.PLAYING, 5, false, book.ref(), 0x4000, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, book);
        a.sync.round(node, false);

        b.sync.round(node, false);
        TrObject o = b.local.object(TrObject.stream(a.keys.pk, Status.PUBLIC, Bytes.NONE));
        assertNotNull("B does not see A's open status", o);
        Status s = Status.shown(o, System.currentTimeMillis());
        assertNotNull(s);
        b.sync.fetch(node, Collections.singletonList(s.book));
        assertEquals("Град обреченный", Card.parse(b.local.card(s.book)).text(Card.TITLE));
        System.out.println("around: B sees A playing " + Math.round(s.pos * 100f / 65535) + " % of the book");
        b.sync.befriend(a.keys.pk);
        b.sync.round(node, false);
        a.sync.round(node, false);
        assertEquals(Peer.INCOMING, a.relation(b));
    }

    /** Two phones through the app's own logic: friends by name and code, a book heard, a removal. */
    @Test
    public void twoPhonesThroughTheSyncLogic() throws Exception {
        String url = setting("FRIENDS_RELAY");
        assumeTrue("FRIENDS_RELAY not set", url != null && !url.isEmpty());
        String pow = setting("FRIENDS_POW");
        int bits = pow != null && !pow.isEmpty() ? Integer.parseInt(pow) : Identity.POW_BITS;
        Sync.Transport node = request -> post(url, request);
        String suffix = Hex.of(random(3)).toUpperCase(Locale.ROOT);
        SyncTest.Phone a = phone("Алиса-" + suffix, bits);
        SyncTest.Phone b = phone("Борис-" + suffix, bits);
        a.sync.round(node, false);
        b.sync.round(node, false);
        assertTrue(a.sync.registered() && b.sync.registered());

        assertEquals(Sync.Added.DONE, a.sync.add(node, "борис-" + suffix.toLowerCase(Locale.ROOT),
                b.code().replace("-", " ").toLowerCase(Locale.ROOT)));
        a.sync.round(node, false);
        b.sync.round(node, false); // accepts by the code, answers in the same round
        a.sync.round(node, false);
        assertEquals(Peer.FRIEND, a.relation(b));
        assertEquals(Peer.FRIEND, b.relation(a));

        Card book = Card.book("https://example.org/live/" + suffix, "Пикник на обочине", "Стругацкие",
                "Чтец", "https://example.org/live/c.jpg", "Фантастика", "7:12:00");
        a.sync.status(new Status(Status.PLAYING, 5, false, book.ref(), 0x8000, 0, Collections.<Field>emptyList()),
                System.currentTimeMillis() / 1000, book);
        a.sync.round(node, false);
        b.sync.round(node, false);
        Peer heard = b.peer(a);
        assertEquals(Status.PLAYING, heard.state);
        assertEquals(50, Math.round(heard.pos * 100f / 65535));
        assertEquals("Пикник на обочине", Card.parse(b.local.card(heard.book)).text(Card.TITLE));
        assertTrue(System.currentTimeMillis() / 1000 - heard.at < 600);

        b.sync.remove(a.keys.pk);
        b.sync.round(node, false);
        a.sync.round(node, false);
        assertEquals(Peer.NONE, a.relation(b));
        assertEquals(Peer.NONE, b.relation(a));
        assertFalse(a.sync.unpublished());
    }

    /** Counts the requests and bytes of a phone's calls. */
    static final class Meter implements Sync.Transport {
        final Sync.Transport to;
        int calls;
        long up;
        long down;

        Meter(Sync.Transport to) {
            this.to = to;
        }

        @Override
        public byte[] call(byte[] request) throws IOException {
            byte[] answer = to.call(request);
            calls++;
            up += request.length;
            down += answer.length;
            return answer;
        }

        @Override
        public String toString() {
            return calls + " requests, " + up + " bytes up, " + down + " bytes down";
        }
    }

    private static Map<Integer, List<Shelf.Entry>> lists(List<Shelf.Entry> favorites, List<Shelf.Entry> history) {
        Map<Integer, List<Shelf.Entry>> out = new HashMap<>();
        out.put(Shelf.FAVORITES, favorites);
        out.put(Shelf.HISTORY, history);
        out.put(Shelf.AUTHORS, Collections.<Shelf.Entry>emptyList());
        out.put(Shelf.NARRATORS, Collections.<Shelf.Entry>emptyList());
        return out;
    }

    /** A's versions of its list pages, by stream. */
    private static Map<String, Long> pages(SyncTest.Phone p) {
        Map<String, Long> out = new HashMap<>();
        for (Map.Entry<String, TrObject> e : p.local.objects(p.keys.pk, Shelf.TYPE).entrySet()) {
            out.put(e.getKey(), e.getValue().ver);
        }
        return out;
    }

    /** A's lists through the live node: B reads every page, resolves cards, and sees a change of two pages. */
    @Test
    public void listsAndCardsThroughTheLiveNode() throws Exception {
        String url = setting("FRIENDS_RELAY");
        assumeTrue("FRIENDS_RELAY not set", url != null && !url.isEmpty());
        String pow = setting("FRIENDS_POW");
        int bits = pow != null && !pow.isEmpty() ? Integer.parseInt(pow) : Identity.POW_BITS;
        Sync.Transport node = request -> post(url, request);
        String suffix = Hex.of(random(3)).toUpperCase(Locale.ROOT);
        SyncTest.Phone a = phone("Алиса-" + suffix, bits);
        SyncTest.Phone b = phone("Борис-" + suffix, bits);
        a.sync.round(node, false);
        b.sync.round(node, false);
        assertEquals(Sync.Added.DONE, a.sync.add(node, "Борис-" + suffix, b.code()));
        a.sync.round(node, false);
        b.sync.round(node, false);
        a.sync.round(node, false);
        assertEquals(Peer.FRIEND, a.relation(b));

        List<Card> cards = new ArrayList<>();
        List<Shelf.Entry> favorites = new ArrayList<>();
        List<Shelf.Entry> history = new ArrayList<>();
        int today = Shelf.day(System.currentTimeMillis() / 1000);
        String letters = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        for (int i = 0; i < 150; i++) { // varied, as a real library: DEFLATE gains little
            StringBuilder title = new StringBuilder();
            for (int j = 0; j < 40 + RANDOM.nextInt(40); j++) {
                title.append(letters.charAt(RANDOM.nextInt(letters.length())));
            }
            Card c = Card.book("https://example.org/live/" + suffix + "/" + Hex.of(random(10)), title.toString(),
                    "Автор " + Hex.of(random(5)), "Чтец " + Hex.of(random(5)),
                    "https://example.org/covers/" + Hex.of(random(12)) + ".jpg", "Фантастика", "7:12:" + (10 + i % 50));
            cards.add(c);
            (i < 120 ? favorites : history).add(new Shelf.Entry(c.ref(), i < 120 ? Shelf.UNKNOWN : i % 100,
                    today - i));
        }
        Meter publication = new Meter(node);
        a.sync.lists(lists(favorites, history), cards, null);
        a.sync.round(publication, false);
        assertEquals(4, pages(a).size()); // 53 + 53 + 14 favourites, 30 history
        assertFalse(a.sync.unpublished());

        Meter reading = new Meter(node);
        b.sync.round(reading, false);
        assertEquals(favorites, b.local.list(a.keys.pk, Shelf.FAVORITES));
        assertEquals(history, b.local.list(a.keys.pk, Shelf.HISTORY));
        List<byte[]> window = new ArrayList<>();
        for (Shelf.Entry e : favorites.subList(0, 40)) {
            window.add(e.ref);
        }
        Meter resolving = new Meter(node);
        assertEquals(40, b.sync.fetch(resolving, window));
        assertEquals(cards.get(7).text(Card.TITLE), Card.parse(b.local.card(favorites.get(7).ref)).text(Card.TITLE));
        System.out.println("A's first publication: " + publication + "; B's first read: " + reading
                + "; B resolving 40 cards: " + resolving);

        Map<String, Long> before = pages(a);
        List<Shelf.Entry> fewer = new ArrayList<>(favorites);
        fewer.remove(70); // on the second page
        List<Shelf.Entry> moved = new ArrayList<>(history);
        Shelf.Entry h = moved.get(3);
        moved.set(3, new Shelf.Entry(h.ref, 99, h.day));
        a.sync.lists(lists(fewer, moved), Collections.<Card>emptyList(), null);
        a.sync.round(node, false);
        int resealed = 0;
        for (Map.Entry<String, Long> e : pages(a).entrySet()) {
            resealed += e.getValue() > before.get(e.getKey()) ? 1 : 0;
        }
        assertEquals(2, resealed);
        b.sync.round(node, false);
        assertEquals(fewer, b.local.list(a.keys.pk, Shelf.FAVORITES));
        assertEquals(99, b.local.list(a.keys.pk, Shelf.HISTORY).get(3).pct);
    }

    /** Cards stored with a deflated request and read back over pages; a subscription read over pages. */
    @Test
    public void cardsAndObjectsComeInPages() throws Exception {
        String url = setting("FRIENDS_RELAY");
        assumeTrue("FRIENDS_RELAY not set", url != null && !url.isEmpty());
        String pow = setting("FRIENDS_POW");
        int bits = pow != null && !pow.isEmpty() ? Integer.parseInt(pow) : Identity.POW_BITS;
        String suffix = Hex.of(random(4));

        List<byte[]> cards = new ArrayList<>();
        List<byte[]> refs = new ArrayList<>();
        StringBuilder title = new StringBuilder();
        while (title.length() < 200) {
            title.append("Понедельник начинается в субботу. ");
        }
        for (int i = 0; i < 24; i++) {
            Card c = Card.book("https://example.org/paged/" + suffix + "/" + i, title.toString(), "Стругацкие", "",
                    "", "Фантастика", "");
            cards.add(c.raw);
            refs.add(c.ref());
        }
        byte[] put = Wire.cards(Wire.DEFLATED, Collections.<byte[]>emptyList(), cards);
        assertTrue(put.length < Wire.MAX_REQUEST);
        assertTrue(Wire.inflate(Arrays.copyOfRange(put, 8, put.length)).length > Wire.MAX_REQUEST);
        Wire.parseCards(post(url, put), 0);
        Set<String> back = new HashSet<>();
        int pages = 0;
        for (int i = 0; i < refs.size(); pages++) {
            List<byte[]> ask = refs.subList(i, refs.size());
            Wire.Cards r = Wire.parseCards(post(url, Wire.cards(Wire.BODIES, ask, Collections.<byte[]>emptyList())),
                    ask.size());
            assertTrue(r.missing.isEmpty());
            back.addAll(Hex.of(r.cards));
            i += (int) r.done;
        }
        assertTrue("pages " + pages, pages >= 2);
        assertEquals(new HashSet<>(Hex.of(cards)), back);

        Keys c = new Keys(random(32));
        Identity ic = new Identity(c.pk, c.xpk, 0, "Вера-" + suffix,
                Collections.singletonList(new Field(Identity.POW, Identity.solve(c.pk, bits))));
        long ver = TrObject.nextVersion(0, System.currentTimeMillis() / 1000);
        List<TrObject> mine = new ArrayList<>();
        mine.add(ic.sign(c, ver));
        for (int i = 0; i < 20; i++) {
            mine.add(TrObject.sign(c, 7, 0x3C, new byte[] {(byte) i}, ver, new byte[450]));
        }
        for (int i = 0; i < mine.size(); i += 6) {
            List<TrObject> batch = mine.subList(i, Math.min(mine.size(), i + 6));
            Wire.Synced r = Wire.parseSync(post(url, Wire.sync(batch, Collections.<Wire.Sub>emptyList())), 0);
            assertEquals((1 << batch.size()) - 1, r.accepted);
        }
        List<Wire.Sub> subs = Collections.singletonList(new Wire.Sub(Wire.Sub.OWNER, c.shortId, 0));
        Wire.Synced first = Wire.parseSync(post(url, Wire.sync(Collections.<TrObject>emptyList(), subs)), 1);
        assertTrue(first.more);
        assertEquals(new HashSet<>(mine), new HashSet<>(read(url, subs)));
    }
}
