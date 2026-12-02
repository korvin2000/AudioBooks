package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** A book's card key is part of the format: two versions of the app must name a book alike (friends-network.md 4.3). */
public class BooksTest {

    @Test
    public void theKeyIsFrozen() {
        assertEquals("https://akniga.org/strugackie-piknik", Books.key("https://akniga.org/strugackie-piknik/"));
        assertEquals("https://akniga.org/strugackie-piknik", Books.key(" https://akniga.org/strugackie-piknik#top "));
        assertEquals("https://knigavuhe.org/book/x/?page=2", Books.key("https://knigavuhe.org/book/x/?page=2"));
        assertEquals("https://example.org", Books.key("https://example.org//"));
        assertEquals("https://example.org/a/b", Books.key("https://example.org/a/b"));
        assertEquals("https://knigavuhe.org/book/y", Books.key("http://m.knigavuhe.org/book/y/")); // a mirror
        assertEquals("https://www.izib.uk/book/z", Books.key("https://www.izibuk.ru/book/z#comments"));
    }

    @Test
    public void sharesAndSpeeds() {
        assertEquals(0, Books.pos(-1));
        assertEquals(0, Books.pos(0));
        assertEquals(32767, Books.pos(50));
        assertEquals(65535, Books.pos(100));
        assertEquals(37, Books.percent(Books.pos(37)));
        assertEquals(100, Books.percent(65535));
        assertEquals(5, Books.speed(1.0f));
        assertEquals(0, Books.speed(0.5f));
        assertEquals(15, Books.speed(3.0f));
        assertEquals(10, Books.speed(1.5f));
    }
}
