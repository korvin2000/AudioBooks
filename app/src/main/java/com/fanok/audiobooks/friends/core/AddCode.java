package com.fanok.audiobooks.friends.core;

import java.util.Locale;

/**
 * The add code (friends-network.md 13): 40 bits, the tag (the first 20 bits of SHA-256(pk), so of the ShortID too)
 * then a code secret (20 bits), written as 8 Crockford base32 characters {@code XXXX-XXXX}. The tag finds the owner,
 * the secret is the consent: a request carrying it is accepted without asking.
 */
public final class AddCode {

    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    /** Cyrillic capitals typed for the Latin letters they look like, and what they read as (О as zero). */
    private static final String CYRILLIC = "АВЕКМНОРСТХ";
    private static final String LATIN = "ABEKMH0PCTX";

    public final int tag;
    public final int secret;

    public AddCode(int tag, int secret) {
        if (tag >>> 20 != 0 || secret >>> 20 != 0) {
            throw new IllegalArgumentException("add code of 40 bits");
        }
        this.tag = tag;
        this.secret = secret;
    }

    public static AddCode of(byte[] pk, int secret) {
        return new AddCode(tag(pk), secret);
    }

    /**
     * Reads what a person typed: case, dashes and spaces do not matter, O reads as 0, I and L as 1, and Cyrillic
     * letters that look like Latin ones (А В Е К М Н О Р С Т Х) as those.
     */
    public static AddCode parse(String text) throws TrException {
        long v = 0;
        int n = 0;
        for (char c : text.toUpperCase(Locale.ROOT).toCharArray()) {
            int k = CYRILLIC.indexOf(c);
            c = k >= 0 ? LATIN.charAt(k) : c;
            if (c != '-' && !Character.isWhitespace(c) && !Character.isSpaceChar(c)) {
                int d = ALPHABET.indexOf(c == 'O' ? '0' : c == 'I' || c == 'L' ? '1' : c);
                if (d < 0 || ++n > 8) {
                    throw new TrException("not an add code");
                }
                v = v << 5 | d;
            }
        }
        if (n != 8) {
            throw new TrException("not an add code");
        }
        return new AddCode((int) (v >>> 20), (int) (v & 0xFFFFF));
    }

    public static int tag(byte[] pk) {
        byte[] h = Bytes.sha256(pk);
        return (h[0] & 0xff) << 12 | (h[1] & 0xff) << 4 | (h[2] & 0xff) >>> 4;
    }

    /** Whether {@code pk} carries this code's tag; the nickname then weeds out chance matches. */
    public boolean matches(byte[] pk) {
        return tag(pk) == tag;
    }

    /** What FIND by ShortID asks for: the tag's first 2 bytes, as the node matches whole bytes. */
    public byte[] prefix() {
        return new byte[] {(byte) (tag >>> 12), (byte) (tag >>> 4)};
    }

    /** {@code XXXX-XXXX}. */
    @Override
    public String toString() {
        long v = (long) tag << 20 | secret;
        StringBuilder s = new StringBuilder(9);
        for (int i = 7; i >= 0; i--) {
            s.append(ALPHABET.charAt((int) (v >>> 5 * i) & 31)).append(i == 4 ? "-" : "");
        }
        return s.toString();
    }
}
