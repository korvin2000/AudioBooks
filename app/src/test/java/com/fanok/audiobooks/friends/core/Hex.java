package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.List;

/** Test vectors as hex text; spaces are ignored. */
final class Hex {

    private Hex() {
    }

    static byte[] bytes(String hex) {
        String s = hex.replace(" ", "");
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    static String of(byte[] b) {
        return Bytes.hex(b);
    }

    static List<String> of(List<byte[]> items) {
        List<String> out = new ArrayList<>();
        for (byte[] b : items) {
            out.add(Bytes.hex(b));
        }
        return out;
    }

    /** Bytes {@code from}, {@code from + 1}, … below {@code to}. */
    static byte[] range(int from, int to) {
        byte[] out = new byte[to - from];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) (from + i);
        }
        return out;
    }
}
