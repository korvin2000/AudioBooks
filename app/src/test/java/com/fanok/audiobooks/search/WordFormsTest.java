package com.fanok.audiobooks.search;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WordFormsTest {

    @Test
    public void caseAndNumberFormsAreOneWord() {
        for (String[] pair : new String[][]{{"братьев", "братья"}, {"карамазовых", "карамазовы"}, {"кот", "кота"},
                {"дюны", "дюна"}, {"руки", "рука"}, {"сапковского", "сапковский"}, {"дэвид", "дэвида"},
                {"дэвида", "девид"}, {"предназначение", "предназначения"}, {"звезд", "звезды"}, {"кобзарі", "кобзар"}, {"братів", "брати"}}) {
            assertTrue(pair[0] + " " + pair[1], WordForms.sameStem(pair[0], pair[1]));
            assertTrue(pair[1] + " " + pair[0], WordForms.sameStem(pair[1], pair[0]));
        }
    }

    @Test
    public void anotherWordWithTheSameBeginningIsNot() {
        for (String[] pair : new String[][]{{"дэви", "дэвид"}, {"дэви", "дэвис"}, {"дэви", "дэвы"}, {"дэви", "дэва"},
                {"дэви", "дэв"},
                {"дэви", "девица"}, {"кинг", "кингсбридж"}, {"книга", "книжный"}, {"маг", "магия"}, {"оно", "она"},
                {"кот", "который"}}) {
            assertFalse(pair[0] + " " + pair[1], WordForms.sameStem(pair[0], pair[1]));
            assertFalse(pair[1] + " " + pair[0], WordForms.sameStem(pair[1], pair[0]));
        }
    }

    @Test
    public void aNameSoundsTheSameInBothScripts() {
        for (String[] pair : new String[][]{{"harry", "гарри"}, {"potter", "поттер"}, {"king", "кинг"},
                {"pengborn", "пэнгборн"}, {"rowling", "роулинг"}, {"stephen", "стивен"}, {"christie", "кристи"},
                {"sherlock", "шерлок"}, {"holmes", "холмс"}, {"chekhov", "чехов"}, {"dostoevsky", "достоевский"},
                {"tolstoy", "толстой"}}) {
            assertTrue(pair[0] + " " + pair[1], WordForms.sameSound(pair[0], pair[1]));
            assertTrue(pair[1] + " " + pair[0], WordForms.sameSound(pair[1], pair[0]));
        }
        assertFalse(WordForms.sameSound("harry", "генри"));
        assertFalse(WordForms.sameSound("king", "книга"));
        assertFalse("one script: a typo's business", WordForms.sameSound("гарри", "гарри"));
        assertFalse(WordForms.sameSound("", "гарри"));
    }
}
