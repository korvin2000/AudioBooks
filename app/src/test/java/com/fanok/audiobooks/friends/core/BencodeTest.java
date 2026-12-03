package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** Bencode: one canonical form written, and nothing else read. */
public class BencodeTest {

    private static String text(byte[] b) {
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    public void canonicalAndBackAgain() throws Exception {
        Map<String, Object> inner = new HashMap<>();
        Map<String, Object> m = new HashMap<>(); // inserted out of order: written sorted
        m.put("zz", 0L);
        m.put("b", Arrays.asList(-42L, "x", new byte[] {0, (byte) 0xff}, Collections.emptyList(), inner));
        m.put("a", 7);
        m.put("ÿ", "high"); // a key's bytes sort unsigned
        byte[] e = Bencode.encode(m);
        assertEquals("d1:ai7e1:bli-42e1:x2:\u0000ÿledee2:zzi0e1:ÿ4:highe", text(e));
        assertArrayEquals(e, Bencode.encode(Bencode.decode(e)));
        Map<String, Object> d = Bencode.dict(Bencode.decode(e));
        assertEquals(-42L, ((List<?>) d.get("b")).get(0));
        assertArrayEquals(bytes("high"), Bencode.bytes(d, "ÿ"));
        assertEquals(null, Bencode.bytes(d, "a")); // a number, not a string
        assertArrayEquals(bytes("0:"), Bencode.encode(new byte[0]));
    }

    @Test
    public void nothingButTheCanonicalFormIsRead() {
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i <= Bencode.DEPTH + 1; i++) {
            deep.insert(0, 'l').append('e');
        }
        for (String bad : new String[] {"", "x", "i03e", "i-0e", "ie", "i-e", "i1", "i1.5e", "i9223372036854775808e",
                "i-9223372036854775809e", "i99999999999999999999e",
                "03:abc", "5:abc", "-1:a", "1:", "d1:a0:1:a0:e", "d1:b0:1:a0:1:b0:e", "di1e0:e", "d1:a", "l", "i1ei2e",
                "4:spamx", deep.toString()}) {
            try {
                Bencode.decode(bytes(bad));
                fail("read: " + bad);
            } catch (TrException expected) {
                // refused
            }
        }
        try {
            Bencode.decode(new byte[Bencode.MAX + 1]);
            fail("too large");
        } catch (TrException expected) {
            // refused before anything is read
        }
    }

    @Test
    public void boundsAreInclusive() throws Exception {
        StringBuilder deep = new StringBuilder("0:");
        for (int i = 0; i < Bencode.DEPTH; i++) {
            deep.insert(0, 'l').append('e');
        }
        Bencode.decode(bytes(deep.toString()));
        assertEquals(Long.MAX_VALUE, Bencode.decode(bytes("i9223372036854775807e")));
        assertEquals(Long.MIN_VALUE, Bencode.decode(bytes("i-9223372036854775808e")));
        assertEquals(0L, Bencode.decode(bytes("i0e")));
        // libtorrent's router as it answered: "y" after "v"; read, and written back sorted
        assertEquals("d1:t2:aa1:v4:LT\u0001\u00021:y1:re",
                text(Bencode.encode(Bencode.decode(bytes("d1:t2:aa1:y1:r1:v4:LT\u0001\u0002e")))));
    }
}
