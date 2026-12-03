package com.fanok.audiobooks.friends.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Bencode (BEP 3) for the DHT's KRPC: a strict reader, bounded in size and depth (canonical numbers and lengths, no
 * key twice, nothing after the value; keys in any order, as libtorrent's own router writes "y" after "v"), and a
 * canonical writer. Values are {@link Long},
 * {@code byte[]}, {@link List} and {@link Map}; keys are Latin-1 strings, one char per byte, so their natural order is
 * the byte order bencode sorts by. A {@link String} value stands for its Latin-1 bytes too.
 */
public final class Bencode {

    /** The largest message read (a datagram of the DHT is far smaller), and how deeply values may nest. */
    public static final int MAX = 4096, DEPTH = 8;

    private Bencode() {
    }

    public static byte[] encode(Object value) {
        Bytes.Writer w = new Bytes.Writer();
        write(w, value);
        return w.toByteArray();
    }

    private static void write(Bytes.Writer w, Object v) {
        if (v instanceof Long || v instanceof Integer) {
            w.put(latin1("i" + v + "e"));
        } else if (v instanceof byte[] || v instanceof String) {
            byte[] b = v instanceof String ? latin1((String) v) : (byte[]) v;
            w.put(latin1(b.length + ":")).put(b);
        } else if (v instanceof List) {
            w.u8('l');
            for (Object o : (List<?>) v) {
                write(w, o);
            }
            w.u8('e');
        } else if (v instanceof Map) {
            w.u8('d');
            for (Map.Entry<?, ?> e : new TreeMap<>((Map<?, ?>) v).entrySet()) {
                write(w, (String) e.getKey());
                write(w, e.getValue());
            }
            w.u8('e');
        } else {
            throw new IllegalArgumentException("not a bencode value: " + v);
        }
    }

    /** The one value that is all of {@code data}; a {@link TrException} for anything else. */
    public static Object decode(byte[] data) throws TrException {
        if (data.length > MAX) {
            throw new TrException("bencode too large");
        }
        In in = new In(data);
        Object v = in.value(0);
        if (in.pos != data.length) {
            throw new TrException("trailing bytes");
        }
        return v;
    }

    /** The dictionary {@code v}, or null when it is something else. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> dict(Object v) {
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    /** The byte string under {@code key}, or null when absent or of another type. */
    public static byte[] bytes(Map<String, Object> d, String key) {
        Object v = d == null ? null : d.get(key);
        return v instanceof byte[] ? (byte[]) v : null;
    }

    static byte[] latin1(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static final class In {
        private final byte[] d;
        private int pos;

        In(byte[] d) {
            this.d = d;
        }

        private int peek() throws TrException {
            if (pos >= d.length) {
                throw new TrException("truncated");
            }
            return d[pos] & 0xff;
        }

        Object value(int depth) throws TrException {
            if (depth > DEPTH) {
                throw new TrException("bencode too deep");
            }
            int c = peek();
            if (c >= '0' && c <= '9') {
                return string();
            }
            pos++;
            if (c == 'i') {
                return number('e', true);
            } else if (c == 'l') {
                List<Object> out = new ArrayList<>();
                while (peek() != 'e') {
                    out.add(value(depth + 1));
                }
                pos++;
                return out;
            } else if (c == 'd') {
                Map<String, Object> out = new TreeMap<>();
                while (peek() != 'e') {
                    int k = peek();
                    if (k < '0' || k > '9') {
                        throw new TrException("key not a string");
                    }
                    String key = new String(string(), StandardCharsets.ISO_8859_1);
                    if (out.put(key, value(depth + 1)) != null) {
                        throw new TrException("key repeated");
                    }
                }
                pos++;
                return out;
            }
            throw new TrException("not bencode");
        }

        private byte[] string() throws TrException {
            long n = number(':', false);
            if (n > d.length - pos) {
                throw new TrException("truncated");
            }
            pos += (int) n;
            return java.util.Arrays.copyOfRange(d, pos - (int) n, pos);
        }

        /**
         * Decimal digits up to {@code end}, in their one canonical form (no leading zero, no "-0"), anywhere in the
         * range of a long: counted below zero, where the range is the wider, every step checked.
         */
        private long number(char end, boolean signed) throws TrException {
            boolean negative = signed && peek() == '-';
            if (negative) {
                pos++;
            }
            int start = pos;
            long v = 0;
            try {
                for (int c = peek(); c != end; c = peek()) {
                    if (c < '0' || c > '9') {
                        throw new TrException("bad number");
                    }
                    v = Math.subtractExact(Math.multiplyExact(v, 10), c - '0');
                    pos++;
                }
                v = negative ? v : Math.negateExact(v);
            } catch (ArithmeticException e) {
                throw new TrException("number out of range");
            }
            int digits = pos - start;
            if (digits == 0 || digits > 1 && d[start] == '0' || negative && v == 0) {
                throw new TrException("number not canonical");
            }
            pos++;
            return v;
        }
    }
}
