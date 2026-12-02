package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

/** The card codec of friends-network.md 4.3, and the code numbers a card's reader is asked with. */
public class CardTest {

    private static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append(s);
        }
        return b.toString();
    }

    @Test
    public void refIsTheKindAndTheKey() throws TrException {
        Card c = Card.parse(Hex.bytes(CrossTest.CARD1));
        assertEquals("d12a151dee5f", Hex.of(c.ref()));
        assertEquals("https://example.org/book/1", c.text(Card.KEY));
        assertArrayEquals(c.ref(), Card.ref(Card.BOOK, "https://example.org/book/1"));
        assertEquals("", c.text(Card.DURATION));
    }

    @Test
    public void aBookCardInOrderWithoutEmptyTail() throws TrException {
        Card c = Card.book("https://example.org/b", "Название", "Автор", "", "", "", "");
        assertEquals(Card.BOOK, c.kind);
        assertEquals("Название", c.text(Card.TITLE));
        assertEquals("Автор", c.text(Card.WRITER));
        assertEquals(Hex.of(Hex.bytes("00" + "15" + Hex.of(Bytes.utf8("https://example.org/b")) + "10"
                + Hex.of(Bytes.utf8("Название")) + "0a" + Hex.of(Bytes.utf8("Автор")))), Hex.of(c.raw));
        Card full = Card.book("k", "t", "a", "n", "c", "g", "1:00");
        assertEquals("1:00", full.text(Card.DURATION));
        assertEquals("c", full.text(Card.COVER));
    }

    @Test
    public void overflowDropsTheCoverThenCutsTheTitle() throws TrException {
        String cover = "https://example.org/" + repeat("c", 200);
        Card c = Card.book("https://example.org/b", "Короткое", "А", "Ч", cover, "Жанр", "1:00");
        assertEquals(cover, c.text(Card.COVER));
        Card big = Card.book("https://example.org/b", repeat("Длинное название ", 20), "А", "Ч", cover, "Жанр", "1:00");
        assertTrue(big.raw.length <= Card.MAX);
        assertEquals("", big.text(Card.COVER));
        assertEquals("Жанр", big.text(Card.GENRE)); // positions kept
        assertTrue(big.text(Card.TITLE).startsWith("Длинное название"));
        assertTrue(big.raw.length > Card.MAX - 3); // cut no further than needed
        try {
            Card.book("https://example.org/" + repeat("k", 600), "t", "", "", "", "", "");
            fail("a key that cannot fit");
        } catch (TrException expected) {
            // refused
        }
    }

    @Test
    public void unknownTrailingFieldsSurvive() throws TrException {
        byte[] raw = new Bytes.Writer().u8(0).chunk(Bytes.utf8("k")).chunk(Bytes.utf8("t")).chunk(new byte[0])
                .chunk(new byte[0]).chunk(new byte[0]).chunk(new byte[0]).chunk(new byte[0]).chunk(Hex.bytes("ff01"))
                .toByteArray();
        Card c = Card.parse(raw);
        assertArrayEquals(raw, c.raw);
        assertEquals("t", c.text(Card.TITLE));
        Card other = Card.parse(new Bytes.Writer().u8(2).chunk(Bytes.utf8("person")).toByteArray());
        assertEquals(2, other.kind); // a kind this app does not show yet is still a card
    }

    @Test
    public void codeNumbersWithASecret() {
        Keys k = new Keys(Hex.range(0, 32));
        assertEquals(0, k.codeNumber(0));
        assertEquals(5, k.codeNumber(5));
        assertEquals(0, k.codeNumber(256)); // wraps as the 1-byte number does
        assertTrue(k.codeSecret(k.codeNumber(17)) != 0);
    }
}
