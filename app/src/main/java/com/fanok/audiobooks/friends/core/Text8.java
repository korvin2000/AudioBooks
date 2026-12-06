package com.fanok.audiobooks.friends.core;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Text8 (friends-network.md 13, MSG): Russian text at one byte a letter. {@code 00–7F} ASCII; {@code 80–BF} А…я
 * (U+0410–U+044F); {@code C0} Ё, {@code C1} ё; {@code C2–FE} the frozen table {@link #TABLE}; {@code FF} ‖ the UTF-8
 * of one code point for anything else (an emoji of a surrogate pair is one code point). Read strictly: a code point
 * cut short or malformed is a {@link TrException}.
 */
public final class Text8 {

    /**
     * {@code C2…FE}, in order: typography, Ukrainian and Belarusian letters, the joiner and the emoji presentation
     * selector, frequent emoji (the reactions' first). Frozen with the format (a test holds it): never reordered,
     * never refilled.
     */
    static final int[] TABLE = {
        0x00AB, 0x00BB, 0x2014, 0x2013, 0x2026, 0x2116, 0x2011, 0x2019, // « » — – … № ‑ ’
        0x2018, 0x201C, 0x201D, 0x201E, 0x2022, 0x00B0, 0x00A0, 0x202F, // ‘ “ ” „ • ° nbsp, narrow nbsp
        0x00B7, 0x00D7, 0x00B1, 0x00A7, 0x00A9, 0x2122, 0x20AC, 0x20BD, // · × ± § © ™ € ₽
        0x2192, 0x2190, 0x0404, 0x0454, 0x0406, 0x0456, 0x0407, 0x0457, // → ← Є є І і Ї ї
        0x0490, 0x0491, 0x040E, 0x045E, 0x200D, 0xFE0F, 0x2764, 0x1F44D, // Ґ ґ Ў ў zwj vs16 ❤ 👍
        0x1F602, 0x1F62E, 0x1F622, 0x1F64F, 0x1F60A, 0x1F60D, 0x1F525, 0x1F914, // 😂 😮 😢 🙏 😊 😍 🔥 🤔
        0x1F601, 0x1F609, 0x1F44C, 0x1F923, 0x1F618, 0x1F600, 0x1F642, 0x1F605, // 😁 😉 👌 🤣 😘 😀 🙂 😅
        0x1F44F, 0x1F3A7, 0x1F4DA, 0x1F62D, 0x1F4AA, // 👏 🎧 📚 😭 💪
    };
    private static final int FIRST = 0xC2, ESCAPE = 0xFF;

    private Text8() {
    }

    public static byte[] encode(String s) {
        Bytes.Writer w = new Bytes.Writer();
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (Character.isSurrogate((char) c) && c < 0x10000) {
                c = 0xFFFD; // a lone surrogate: no code point of its own
            }
            if (c < 0x80) {
                w.u8(c);
            } else if (c >= 0x410 && c <= 0x44F) {
                w.u8(0x80 + c - 0x410);
            } else if (c == 0x401 || c == 0x451) {
                w.u8(c == 0x401 ? 0xC0 : 0xC1);
            } else {
                int t = indexOf(c); // the table holds none of the above
                if (t >= 0) {
                    w.u8(FIRST + t);
                } else {
                    w.u8(ESCAPE).put(Bytes.utf8(new String(Character.toChars(c))));
                }
            }
        }
        return w.toByteArray();
    }

    public static String decode(byte[] b) throws TrException {
        StringBuilder s = new StringBuilder(b.length);
        for (int i = 0; i < b.length; ) {
            int x = b[i++] & 0xff;
            if (x < 0x80) {
                s.append((char) x);
            } else if (x < 0xC0) {
                s.append((char) (0x410 + x - 0x80));
            } else if (x < FIRST) {
                s.append(x == 0xC0 ? 'Ё' : 'ё');
            } else if (x < ESCAPE) {
                s.appendCodePoint(TABLE[x - FIRST]);
            } else {
                int n = i < b.length ? length(b[i] & 0xff) : 0;
                if (n == 0 || i + n > b.length) {
                    throw new TrException("bad escape");
                }
                String c = utf8(java.util.Arrays.copyOfRange(b, i, i + n));
                if (c.codePointCount(0, c.length()) != 1) {
                    throw new TrException("bad escape");
                }
                s.append(c);
                i += n;
            }
        }
        return s.toString();
    }

    /** UTF-8 read strictly: malformed, overlong or a surrogate is a {@link TrException}. */
    static String utf8(byte[] b) throws TrException {
        try {
            CharBuffer c = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b));
            return c.toString();
        } catch (CharacterCodingException e) {
            throw new TrException("bad UTF-8");
        }
    }

    /** The bytes of a UTF-8 sequence by its first byte; 0 for none. */
    private static int length(int first) {
        return first < 0x80 ? 1 : first >= 0xC2 && first <= 0xDF ? 2 : first >= 0xE0 && first <= 0xEF ? 3
                : first >= 0xF0 && first <= 0xF4 ? 4 : 0;
    }

    private static int indexOf(int c) {
        for (int i = 0; i < TABLE.length; i++) {
            if (TABLE[i] == c) {
                return i;
            }
        }
        return -1;
    }
}
