package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.Test;

/** MSG and Text8 byte for byte (friends-network.md 13): the formats are frozen once released. */
public class MsgTest {

    private static final byte[] A = Hex.range(0, 32), B = Hex.range(32, 64);

    @Test
    public void text8IsOneByteALetterAndEscapesTheRest() throws TrException {
        String s = "Ёж, «ёлка» — 5 € 👍🎧!ä𝄞";
        byte[] t = Text8.encode(s);
        assertEquals("c0a62c20c2c1abaaa0c320c4203520d820e9fb21ffc3a4fff09d849e", Hex.of(t));
        assertEquals(s, Text8.decode(t));
        assertEquals("�", Text8.decode(Text8.encode("\uD83D"))); // a lone surrogate is no code point
        for (String bad : new String[] {"ff", "ffc3", "fff09d84", "ff80", "ffc0af", "ffeda080", "fff4908080"}) {
            try {
                Text8.decode(Hex.bytes(bad));
                fail("read " + bad);
            } catch (TrException expected) {
                // cut short, malformed, overlong, a surrogate, past U+10FFFF
            }
        }
    }

    /** C2…FE, frozen: a reordered or refilled table would turn every stored text into other letters. */
    @Test
    public void theTableIsFrozen() throws TrException {
        int[] frozen = {0x00AB, 0x00BB, 0x2014, 0x2013, 0x2026, 0x2116, 0x2011, 0x2019, 0x2018, 0x201C, 0x201D,
            0x201E, 0x2022, 0x00B0, 0x00A0, 0x202F, 0x00B7, 0x00D7, 0x00B1, 0x00A7, 0x00A9, 0x2122, 0x20AC, 0x20BD,
            0x2192, 0x2190, 0x0404, 0x0454, 0x0406, 0x0456, 0x0407, 0x0457, 0x0490, 0x0491, 0x040E, 0x045E, 0x200D,
            0xFE0F, 0x2764, 0x1F44D, 0x1F602, 0x1F62E, 0x1F622, 0x1F64F, 0x1F60A, 0x1F60D, 0x1F525, 0x1F914,
            0x1F601, 0x1F609, 0x1F44C, 0x1F923, 0x1F618, 0x1F600, 0x1F642, 0x1F605, 0x1F44F, 0x1F3A7, 0x1F4DA,
            0x1F62D, 0x1F4AA};
        assertArrayEquals(frozen, Text8.TABLE);
        assertEquals(0xFE - 0xC2 + 1, Text8.TABLE.length);
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < frozen.length; i++) {
            int c = frozen[i];
            assertTrue("twice: " + c, seen.add(c));
            assertFalse(c < 0x80 || c >= 0x410 && c <= 0x44F || c == 0x401 || c == 0x451); // a byte of its own
            String one = new String(Character.toChars(c));
            assertArrayEquals(new byte[] {(byte) (0xC2 + i)}, Text8.encode(one));
            assertEquals(one, Text8.decode(new byte[] {(byte) (0xC2 + i)}));
        }
        StringBuilder all = new StringBuilder(); // every one-byte letter reads back
        for (int c = 0x410; c <= 0x44F; c++) {
            all.append((char) c);
        }
        assertEquals(all + "Ёё", Text8.decode(Text8.encode(all + "Ёё")));
        assertEquals(66, Text8.encode(all + "Ёё").length);
    }

    @Test
    public void aPlaintextByTheFormat() throws TrException {
        List<Msg.Item> items = Arrays.asList(new Msg.Item(1000, Msg.TEXT, Msg.text("Привет")),
                new Msg.Item(1002, Msg.REACTION, Msg.reaction(Msg.YOURS, 7, null, "👍")));
        byte[] plain = Msg.encode(300, items);
        assertEquals("01ac0202e8070007018fb0a8a2a5b202040600" + "07f09f918d", Hex.of(plain));
        Msg.Body b = Msg.decode(Bytes.cat(plain, Hex.bytes("ffff"))); // what follows is a later format's
        assertEquals(300, b.ack);
        assertEquals(2, b.items.size());
        assertEquals(1002, b.items.get(1).id);
        assertEquals("Привет", Msg.text(b.items.get(0).data));
        Msg.Reaction r = Msg.Reaction.of(b.items.get(1).data);
        assertEquals(Msg.YOURS, r.target);
        assertEquals(7, r.id);
        assertEquals("👍", r.emoji);

        assertEquals("00" + Hex.of(Bytes.utf8("hello")), Hex.of(Msg.text("hello"))); // a tie: UTF-8
        assertEquals("00f09f8e89", Hex.of(Msg.text("🎉"))); // shorter than Text8's escape
        byte[] long8 = Msg.text(repeat("абвгдежзик ", 30)); // deflate wins on a repeated text
        assertEquals(Msg.DEFLATED, long8[0]);
        assertEquals(repeat("абвгдежзик ", 30), Msg.text(long8));
        assertNull(Msg.text(Hex.bytes("09616263"))); // an enc of a later app: kept, not read
        Msg.Book book = Msg.Book.of(Msg.book(Hex.bytes("a1a2a3a4a5a6"), "Прочти!"));
        assertEquals("a1a2a3a4a5a6", Hex.of(book.ref));
        assertEquals("Прочти!", book.note);
    }

    @Test
    public void malformedPlaintextsAreRefusedWhole() {
        for (String bad : new String[] {
            "02000100010000", // fmt 2
            "01000901", // count 9
            "010002054d00004d00", // a rise of 0
            "0100010500050161", // a length past the end
            "01000105000200ff", // UTF-8 0xff
            "01000105000201ff", // Text8: an escape cut short
            "0100010500020261", // deflate that does not inflate
        }) {
            try {
                Msg.decode(Hex.bytes(bad));
                fail("read " + bad);
            } catch (TrException expected) {
                // refused
            }
        }
        for (String bad : new String[] {"0402", "040007" + "f09f918df09f918d00", "0400" + "07c3"}) { // reactions
            try {
                Msg.decode(Hex.bytes("01000101" + bad.substring(0, 2) + Hex.of(new Bytes.Writer().chunk(
                        Hex.bytes(bad.substring(2))).toByteArray())));
                fail("read " + bad);
            } catch (TrException expected) {
                // a book's ref cut short; an emoji over 8 bytes; bad UTF-8
            }
        }
    }

    @Test
    public void unknownKindsEncsAndTargetsAreKept() throws TrException {
        Msg.Body b = Msg.decode(Msg.encode(0, Arrays.asList(new Msg.Item(5, 77, new byte[] {1, 2, 3}),
                new Msg.Item(6, Msg.HIDDEN | 1, new byte[0]), new Msg.Item(7, Msg.TEXT, Hex.bytes("0900")),
                new Msg.Item(8, Msg.REACTION, Hex.bytes("09ff")))));
        assertEquals(4, b.items.size());
    }

    @Test
    public void aLongTextGoesInPartsCutAtWordsNeverInsideACodePoint() {
        String text = words(3, 2000) + " "; // no deflate takes it in one part
        List<String> parts = Msg.split(text, 30);
        assertTrue(parts.size() > 1);
        assertEquals(text, String.join("", parts));
        for (String p : parts.subList(0, parts.size() - 1)) {
            assertTrue(p.endsWith(" "));
            assertTrue(Msg.text(p).length <= Msg.ITEM);
        }
        String emoji = repeat("😀🤖", 300); // no spaces, two chars a code point, escaped in Text8
        parts = Msg.split(emoji, 30);
        assertEquals(emoji, String.join("", parts));
        for (String p : parts) {
            assertFalse(Character.isLowSurrogate(p.charAt(0)));
            assertTrue(Msg.text(p).length <= Msg.ITEM);
        }
        assertEquals(Msg.PARTS, Msg.split(repeat("слово ", 2000), Msg.PARTS).size()); // the rest is left out
        assertTrue(Msg.split("", 4).isEmpty());
    }

    /** The message key has a label of its own: as an independent implementation derives it (pure Python, RFC 7748). */
    @Test
    public void theMessageKeyIsThePairsSecretUnderItsOwnLabel() throws TrException {
        Keys a = new Keys(A);
        Keys b = new Keys(B);
        assertEquals("1f422781e47382cf05d975832af8cb5be3595a6dfb0615dfe705c2d2ee8028c4", Hex.of(a.pk));
        assertEquals("5e074794af3593b8bab04e9fa25639696cf505813c4e5ea431bcacc8caf4b107", Hex.of(a.pairTo(b.pk, b.xpk)));
        assertEquals("d482cf430d83a0a8d2e783ce8296877de228a17cc1e83576416aa5e4dff4aeef", Hex.of(a.msgTo(b.pk, b.xpk)));
        assertEquals(Hex.of(a.msgTo(b.pk, b.xpk)), Hex.of(b.msgFrom(a.pk, a.xpk)));
        assertEquals("8d8c6e492f5373a32383913a3bd563afb3fd4ee3c4df095864a22e768f10dfb5", Hex.of(b.msgTo(a.pk, a.xpk)));
    }

    @Test
    public void anObjectStaysWithin600BytesWhateverTheCut() throws TrException {
        Keys a = new Keys(A);
        Keys b = new Keys(B);
        byte[] key = a.msgTo(b.pk, b.xpk);
        Random random = new Random(7);
        String[] alphabets = {"абвгдеёжзий ", "abcdefghij ", "😀🤖🎧❤️ ", "аб😀c 𝄞ä€"};
        for (int round = 0; round < 200; round++) {
            int[] alphabet = alphabets[round % alphabets.length].codePoints().toArray();
            StringBuilder s = new StringBuilder();
            for (int i = 0, n = 200 + random.nextInt(2000); i < n; i++) {
                s.appendCodePoint(alphabet[random.nextInt(alphabet.length)]);
            }
            List<Msg.Item> items = new ArrayList<>();
            long id = 1_000_000;
            for (String part : Msg.split(s.toString(), Msg.PARTS)) {
                items.add(new Msg.Item(id++, Msg.PART, Msg.text(part)));
            }
            // as many as the window takes by its framing at most: never over 600 once signed
            int size = 7;
            List<Msg.Item> window = new ArrayList<>();
            for (Msg.Item i : items) {
                if (!window.isEmpty() && size + 8 + i.data.length > Msg.WINDOW) {
                    break;
                }
                window.add(i);
                size += 8 + i.data.length;
            }
            TrObject o = Msg.seal(a, b.shortId, key, 600_000_000L, new byte[4], Msg.encode(1L << 34,
                    window)); // an ack and a version of five bytes each, as far as any clock goes
            assertTrue(o.raw.length <= TrObject.MAX);
            Msg.Body back = Msg.open(TrObject.parse(o.raw), b.msgFrom(a.pk, a.xpk));
            assertEquals(window.size(), back.items.size());
        }
        try { // six hundred bytes of text in one item cannot go
            Msg.seal(a, b.shortId, key, 1, new byte[4], Msg.encode(0, Arrays.asList(new Msg.Item(1, Msg.TEXT,
                    new byte[600]))));
            fail("over 600 bytes");
        } catch (TrException expected) {
            // refused once signed
        }
    }

    /** An object of 599 and 600 bytes is one; of 601, none: the size is known only once signed. */
    @Test
    public void sixHundredBytesExactly() throws TrException {
        Keys a = new Keys(A);
        Keys b = new Keys(B);
        byte[] key = a.msgTo(b.pk, b.xpk);
        int[] made = new int[3];
        for (int n = 450; n < 560; n++) {
            byte[] plain = new byte[n];
            plain[0] = Msg.FMT;
            try {
                int size = Msg.seal(a, b.shortId, key, 1, new byte[4], plain).raw.length;
                assertTrue(size <= TrObject.MAX);
                if (size >= 599) {
                    made[size - 599]++;
                }
            } catch (TrException over) {
                made[2]++; // the first one refused would have been 601
                break;
            }
        }
        assertEquals(1, made[0]);
        assertEquals(1, made[1]);
        assertEquals(1, made[2]);
    }

    /** Texts that are no ordinary letters read back as they went: nothing, U+FFFF, a lone surrogate as U+FFFD. */
    @Test
    public void edgeTextsReadBackEndToEnd() throws TrException {
        assertEquals("", Msg.text(Msg.text("")));
        assertEquals(1, Msg.text("").length); // enc alone
        assertEquals("￿", Msg.text(Msg.text("￿")));
        assertEquals("а￿б", Msg.text(Msg.text("а￿б")));
        assertEquals("x�y", Msg.text(Msg.text("x\uD800y")));
        assertEquals("�", Msg.text(Msg.text("\uDC00")));
        assertEquals("ё�", Msg.text(Msg.text("ё\uD83D")));
        assertEquals("😀", Msg.text(Msg.text("😀")));
        assertEquals("", Msg.Book.of(Msg.book(new byte[6], "")).note);
    }

    /**
     * Any one item, at its largest and with every number at its longest, signed alone fits a DHT record's 320 bytes;
     * a text of 800 Russian letters goes in the parts allowed and reads back whole.
     */
    @Test
    public void oneItemAtItsWorstFitsTheDhtAndEightHundredLettersGo() throws TrException {
        Keys a = new Keys(A);
        Keys b = new Keys(B);
        long longest = 1L << 34; // five bytes as a varint: past any id, acknowledgement or version a clock gives
        TrObject o = Msg.seal(a, b.shortId, a.msgTo(b.pk, b.xpk), longest, new byte[4], Msg.encode(longest,
                Arrays.asList(new Msg.Item(longest, Msg.TEXT, new byte[Msg.ITEM]))));
        assertTrue(o.raw.length + " bytes", o.raw.length <= 320);
        String text = words(11, 800);
        List<String> parts = Msg.split(text, Msg.PARTS);
        assertEquals(text, String.join("", parts));
        StringBuilder back = new StringBuilder();
        for (String p : parts) {
            byte[] data = Msg.text(p);
            assertTrue(data.length <= Msg.ITEM);
            back.append(Msg.text(data));
        }
        assertEquals(text, back.toString());
        assertTrue(Msg.split(note(300), 1, Msg.ITEM - 6).get(0).length() < 300); // a book's note leaves its ref room
        assertTrue(Msg.book(new byte[6], Msg.split(note(300), 1, Msg.ITEM - 6).get(0)).length <= Msg.ITEM);
    }

    private static String note(int letters) {
        return words(13, letters);
    }

    /** Whatever a body holds, reading it ends in a plaintext or a TrException: never anything else. */
    @Test
    public void randomBodiesOnlyEverThrowTrException() {
        Random random = new Random(20261205);
        Keys a = new Keys(A);
        Keys b = new Keys(B);
        int read = 0;
        for (int i = 0; i < 20000; i++) {
            byte[] plain = new byte[random.nextInt(i % 10 == 0 ? 600 : 40)];
            random.nextBytes(plain);
            if (plain.length > 0 && i % 3 == 0) {
                plain[0] = 1; // the known format, so the items are what is fuzzed
                if (plain.length > 2) {
                    plain[2] = (byte) random.nextInt(9);
                }
            }
            try {
                Msg.decode(plain);
                read++;
            } catch (TrException expected) {
                // refused
            }
            try {
                Msg.open(TrObject.sign(a, Msg.TYPE, Msg.FLAGS, b.shortId, 1, plain), b.msgFrom(a.pk, a.xpk));
            } catch (TrException expected) {
                // refused
            }
            try {
                Text8.decode(plain);
            } catch (TrException expected) {
                // refused
            }
            Msg.Reaction.of(plain);
            Msg.Book.of(plain);
        }
        assertTrue(read > 0);
    }

    /** A decoder's own failure on strange bytes is a TrException, whatever it threw. */
    @Test
    public void whatADecoderThrowsIsATrException() {
        try {
            Cipher.open(new byte[5], 0, 1, new byte[20]); // a key of a wrong length: the library's argument check
            fail("opened");
        } catch (TrException expected) {
            // unreadable
        }
    }

    /** Random Russian words, {@code length} chars or so: text deflate gains little on. */
    static String words(long seed, int length) {
        Random random = new Random(seed);
        StringBuilder words = new StringBuilder();
        while (words.length() < length) {
            for (int i = 2 + random.nextInt(8); i > 0; i--) {
                words.append((char) ('а' + random.nextInt(32)));
            }
            words.append(' ');
        }
        return words.toString().trim();
    }

    static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append(s);
        }
        return b.toString();
    }
}
