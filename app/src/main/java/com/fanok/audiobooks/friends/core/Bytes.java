package com.fanok.audiobooks.friends.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/** The byte level of TR/1: LEB128 varints of at most 9 bytes, big-endian fixed fields, SHA-256, UTF-8, hex. */
final class Bytes {

    static final byte[] NONE = new byte[0];

    private Bytes() {
    }

    /** Reads a buffer front to back; a read past its end is a {@link TrException}. */
    static final class Reader {

        private final byte[] buf;
        private int pos;

        Reader(byte[] buf) {
            this.buf = buf;
        }

        int pos() {
            return pos;
        }

        int u8() throws TrException {
            if (pos >= buf.length) {
                throw new TrException("truncated");
            }
            return buf[pos++] & 0xff;
        }

        /** A big-endian unsigned number of {@code n} ≤ 7 bytes. */
        long uint(int n) throws TrException {
            long v = 0;
            for (int i = 0; i < n; i++) {
                v = v << 8 | u8();
            }
            return v;
        }

        /** Low 7 bits first, the high bit "more follows"; a tenth byte is an error, as in relay/tr1.py. */
        long varint() throws TrException {
            long v = 0;
            for (int shift = 0; shift <= 56; shift += 7) {
                int b = u8();
                v |= (long) (b & 0x7f) << shift;
                if (b < 0x80) {
                    return v;
                }
            }
            throw new TrException("varint too long");
        }

        byte[] take(long n) throws TrException {
            if (n < 0 || n > buf.length - pos) {
                throw new TrException("truncated");
            }
            pos += (int) n;
            return Arrays.copyOfRange(buf, pos - (int) n, pos);
        }

        byte[] rest() throws TrException {
            return take(buf.length - pos);
        }

        /** The bytes from {@code start} to here. */
        byte[] since(int start) {
            return Arrays.copyOfRange(buf, start, pos);
        }

        boolean done() {
            return pos == buf.length;
        }

        void end() throws TrException {
            if (!done()) {
                throw new TrException("trailing bytes");
            }
        }
    }

    /** Builds a message; varints in their shortest form. */
    static final class Writer extends ByteArrayOutputStream {

        Writer u8(int b) {
            write(b);
            return this;
        }

        Writer uint(long v, int n) {
            for (int i = n - 1; i >= 0; i--) {
                write((int) (v >>> 8 * i));
            }
            return this;
        }

        Writer varint(long v) {
            if (v < 0) {
                throw new IllegalArgumentException("negative varint");
            }
            for (; v >= 0x80; v >>>= 7) {
                write((int) (v | 0x80));
            }
            write((int) v);
            return this;
        }

        Writer put(byte[] b) {
            write(b, 0, b.length);
            return this;
        }

        /** {@code length varint ‖ bytes}. */
        Writer chunk(byte[] b) {
            return varint(b.length).put(b);
        }
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] sha256(byte[]... parts) {
        MessageDigest md = sha256();
        for (byte[] p : parts) {
            md.update(p);
        }
        return md.digest();
    }

    /** Compares as unsigned byte strings. */
    static int compare(byte[] a, byte[] b) {
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            int d = (a[i] & 0xff) - (b[i] & 0xff);
            if (d != 0) {
                return d;
            }
        }
        return a.length - b.length;
    }

    static byte[] cat(byte[]... parts) {
        Writer w = new Writer();
        for (byte[] p : parts) {
            w.put(p);
        }
        return w.toByteArray();
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Malformed UTF-8 reads as U+FFFD: someone else's text is shown, never refused. */
    static String text(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    /** {@code s} cut to at most {@code max} bytes of UTF-8, at a code point boundary. */
    static String cut(String s, int max) {
        int bytes = 0;
        int end = 0;
        while (end < s.length()) {
            int c = s.codePointAt(end);
            bytes += c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4;
            if (bytes > max) {
                break;
            }
            end += Character.charCount(c);
        }
        return s.substring(0, end);
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(2 * b.length);
        for (byte x : b) {
            s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        return s.toString();
    }
}
