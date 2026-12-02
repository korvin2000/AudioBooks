package com.fanok.audiobooks.friends.ui;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** The add code as it is typed: capitals, XXXX-XXXX, whatever came in; a name and code pasted together. */
public class CodeFieldTest {

    @Test
    public void anyCaseSpacesAndDashesBecomeTheCode() {
        assertEquals("K3F9-T7QA", CodeField.format("k3f9t7qa"));
        assertEquals("K3F9-T7QA", CodeField.format(" k3f9 - t7qa "));
        assertEquals("K3F9-T7QA", CodeField.format("K3F9--T7QA"));
        assertEquals("K3F9-T7QA", CodeField.format("k 3 f 9 t 7 q a"));
        assertEquals("К3Ф9", CodeField.format("к3ф9")); // the network reads look-alike Cyrillic; the rest is its error
    }

    @Test
    public void theDashComesWithTheFifthCharacterAndTheCodeEndsAtEight() {
        assertEquals("", CodeField.format(""));
        assertEquals("K3F", CodeField.format("k3f"));
        assertEquals("K3F9", CodeField.format("k3f9"));
        assertEquals("K3F9", CodeField.format("K3F9-")); // backspace over the fifth: the dash goes too
        assertEquals("K3F9-T", CodeField.format("K3F9T"));
        assertEquals("K3F9-T7QA", CodeField.format("K3F9-T7QAX"));
    }

    @Test
    public void theCursorStaysAfterTheSameCharacters() {
        assertEquals(3, CodeField.cursor("k3f", 3));
        assertEquals(4, CodeField.cursor("k3f9", 4));
        assertEquals(6, CodeField.cursor("K3F9T", 5));
        assertEquals(2, CodeField.cursor("k3 f9t7", 3));
        assertEquals(9, CodeField.cursor("K3F9-T7QAX", 10));
        assertEquals(0, CodeField.cursor("k3f9", 0));
    }

    @Test
    public void aNameAndCodePastedTogetherSplit() {
        assertArrayEquals(new String[] {"Алиса", "K3F9-T7QA"}, CodeField.split("Алиса K3F9-T7QA"));
        assertArrayEquals(new String[] {"Анна Мария", "k3f9-t7qa"}, CodeField.split(" Анна Мария  k3f9-t7qa "));
        assertNull(CodeField.split("Анна Каренина")); // eight letters without the dash are a name
        assertNull(CodeField.split("K3F9-T7QA"));
        assertNull(CodeField.split("Алиса"));
    }
}
