package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** List pages: the codec, and the planner that keeps entries where they are and changes as few pages as it can. */
public class ShelfTest {

    private static byte[] ref(int i) {
        return new byte[] {0, 0, 0, 0, (byte) (i >> 8), (byte) i};
    }

    private static Shelf.Entry entry(int i, int pct, int day) {
        return new Shelf.Entry(ref(i), pct, day);
    }

    private static List<Shelf.Entry> range(int from, int to) {
        List<Shelf.Entry> out = new ArrayList<>();
        for (int i = from; i < to; i++) {
            out.add(entry(i, Shelf.UNKNOWN, 300));
        }
        return out;
    }

    @Test
    public void aFriendsListShowsTheDatedNewestFirstThenTheUndatedInTheirOrder() {
        List<Shelf.Entry> pageOrder = Arrays.asList(entry(1, 0, 0), entry(2, 0, 310), entry(3, 0, 0),
                entry(4, 0, 320), entry(5, 0, 310), entry(6, 0, 0));
        List<Shelf.Entry> shown = Shelf.shown(pageOrder, 500);
        assertEquals(Arrays.asList(entry(4, 0, 320), entry(2, 0, 310), entry(5, 0, 310), entry(1, 0, 0),
                entry(3, 0, 0), entry(6, 0, 0)), shown);
        assertEquals(Arrays.asList(entry(4, 0, 320), entry(2, 0, 310)), Shelf.shown(pageOrder, 2)); // within the cap
    }

    /** What the pages hold once {@code changed} is applied to them. */
    private static Map<Integer, List<Shelf.Entry>> apply(Map<Integer, List<Shelf.Entry>> pages,
            Map<Integer, List<Shelf.Entry>> changed) {
        Map<Integer, List<Shelf.Entry>> out = new HashMap<>(pages);
        out.putAll(changed);
        return out;
    }

    @Test
    public void pagesAreStrict() throws TrException {
        List<Shelf.Entry> page = Arrays.asList(entry(1, 37, 300), entry(2, Shelf.UNKNOWN, 0));
        byte[] plain = Shelf.encode(page);
        assertEquals(18, plain.length);
        assertEquals(page, Shelf.decode(plain));
        assertEquals(Collections.<Shelf.Entry>emptyList(), Shelf.decode(new byte[0])); // an empty page
        for (byte[] bad : new byte[][] {Arrays.copyOf(plain, 17), Arrays.copyOf(plain, 19), new byte[9 * 54]}) {
            try {
                Shelf.decode(bad);
                fail(bad.length + " bytes");
            } catch (TrException expected) {
                // refused
            }
        }
        plain[6] = 101; // a pct out of range
        try {
            Shelf.decode(plain);
            fail("pct 101");
        } catch (TrException expected) {
            // refused
        }
        Keys k = new Keys(Hex.range(0, 32));
        TrObject o = Shelf.seal(k, Shelf.HISTORY, 3, page, 481000, new byte[4]);
        assertEquals(0xFD, o.flags);
        assertEquals("0103", Hex.of(o.key));
        assertEquals(page, Shelf.open(o, Keys.GROUP_EPOCH, k.group(Keys.GROUP_EPOCH)));
        assertEquals(0, Shelf.day(TrObject.EPOCH + 86399));
        assertEquals(1, Shelf.day(TrObject.EPOCH + 86400));
    }

    @Test
    public void newEntriesFillPagesInTurnAndOverflowToANewOne() {
        Map<Integer, List<Shelf.Entry>> first = Shelf.plan(new HashMap<Integer, List<Shelf.Entry>>(), range(0, 60),
                null);
        assertEquals(2, first.size());
        assertEquals(range(0, 53), first.get(0));
        assertEquals(range(53, 60), first.get(1));
        List<Shelf.Entry> more = range(0, 61);
        Map<Integer, List<Shelf.Entry>> next = Shelf.plan(first, more, null);
        assertEquals(Collections.singleton(1), next.keySet()); // the full page is left alone
        assertEquals(range(53, 61), next.get(1));
    }

    @Test
    public void aChangeOrARemovalTouchesItsPageOnly() {
        Map<Integer, List<Shelf.Entry>> pages = Shelf.plan(new HashMap<Integer, List<Shelf.Entry>>(), range(0, 120),
                null);
        assertEquals(3, pages.size());
        List<Shelf.Entry> want = new ArrayList<>(range(0, 120));
        want.remove(60); // on page 1
        want.set(0, entry(0, 42, 301)); // on page 0
        Map<Integer, List<Shelf.Entry>> changed = Shelf.plan(pages, want, null);
        assertEquals(new java.util.TreeSet<>(Arrays.asList(0, 1)), changed.keySet());
        assertEquals(52, changed.get(1).size());
        assertEquals(entry(0, 42, 301), changed.get(0).get(0));
        pages = apply(pages, changed);

        want.add(entry(500, 10, 302)); // the hole on page 1 is filled, not page 2
        changed = Shelf.plan(pages, want, null);
        assertEquals(Collections.singleton(1), changed.keySet());
        assertEquals(entry(500, 10, 302), changed.get(1).get(52));
        assertTrue(Shelf.plan(apply(pages, changed), want, null).isEmpty()); // nothing left to do
    }

    @Test
    public void anEmptiedPageIsPublishedEmpty() {
        Map<Integer, List<Shelf.Entry>> pages = Shelf.plan(new HashMap<Integer, List<Shelf.Entry>>(), range(0, 60),
                null);
        Map<Integer, List<Shelf.Entry>> changed = Shelf.plan(pages, range(0, 53), null);
        assertEquals(Collections.singleton(1), changed.keySet());
        assertTrue(changed.get(1).isEmpty());
        changed = Shelf.plan(apply(pages, changed), Collections.<Shelf.Entry>emptyList(), null);
        assertEquals(Collections.singleton(0), changed.keySet()); // page 1 is empty already
    }

    @Test
    public void thePlayingBookKeepsItsPublishedPct() {
        Map<Integer, List<Shelf.Entry>> pages = Shelf.plan(new HashMap<Integer, List<Shelf.Entry>>(),
                Arrays.asList(entry(1, 10, 300), entry(2, 20, 300)), null);
        List<Shelf.Entry> want = Arrays.asList(entry(1, 11, 300), entry(2, 20, 300));
        assertTrue(Shelf.plan(pages, want, ref(1)).isEmpty());
        assertEquals(1, Shelf.plan(pages, want, null).size());
        assertEquals(1, Shelf.plan(pages, Arrays.asList(entry(1, 11, 301), entry(2, 20, 300)), ref(1)).size());
    }

    @Test
    public void capsKeepTheNewest() {
        List<Shelf.Entry> history = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            history.add(entry(i, 0, 1000 - i)); // the first is the newest
        }
        Collections.shuffle(history, new java.util.Random(5));
        List<Shelf.Entry> kept = Shelf.cap(Shelf.HISTORY, history);
        assertEquals(200, kept.size());
        for (Shelf.Entry e : kept) {
            assertTrue(e.day > 800);
        }
        assertEquals(500, Shelf.cap(Shelf.FAVORITES, range(0, 600)).size());
        assertEquals(100, Shelf.cap(Shelf.AUTHORS, range(0, 150)).size());
        assertEquals(100, Shelf.cap(Shelf.NARRATORS, range(0, 150)).size());
        assertEquals(40, Shelf.cap(Shelf.HISTORY, range(0, 40)).size());
    }

    @Test
    public void personCardsGoThroughTheCardCodec() throws TrException {
        Card a = Card.person(Card.AUTHOR, "стругацкий|аб", "Аркадий Стругацкий",
                "https://akniga.org/author/a\nhttps://knigavuhe.org/author/a");
        assertEquals(Card.AUTHOR, a.kind);
        assertEquals("Аркадий Стругацкий", a.text(Card.NAME));
        assertTrue(Arrays.equals(a.ref(), Card.ref(Card.AUTHOR, "стругацкий|аб")));
        assertTrue(!Arrays.equals(a.ref(), Card.ref(Card.NARRATOR, "стругацкий|аб"))); // the kind is in the ref
        StringBuilder urls = new StringBuilder();
        while (urls.length() < 600) {
            urls.append("https://example.org/author/").append(urls.length()).append('\n');
        }
        Card big = Card.person(Card.NARRATOR, "k", "Чтец", urls.toString());
        assertEquals("", big.text(Card.URLS)); // the pages go first
        assertEquals("Чтец", big.text(Card.NAME));
    }
}
