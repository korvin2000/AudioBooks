package com.fanok.audiobooks.friends;

import com.fanok.audiobooks.Url;
import com.fanok.audiobooks.friends.core.Card;
import com.fanok.audiobooks.friends.core.TrException;
import com.fanok.audiobooks.pojo.BookPOJO;

/** How a book of this app is named to friends (friends-network.md 4.3, 13): its key, its card, its share, its speed. */
final class Books {

    private Books() {
    }

    /** The card key of the book at {@code url}: {@link Url#canonical}, no fragment, no trailing slash. Frozen by test. */
    static String key(String url) {
        String s = Url.canonical(url.trim());
        int hash = s.indexOf('#');
        s = hash >= 0 ? s.substring(0, hash) : s;
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** The card of {@code book} under {@code key}; null when it is another book or does not fit a card. A cover that
     *  is no http(s) address (a file of this phone) is left out: a friend could not load it. */
    static Card card(String key, BookPOJO book) {
        if (book == null || book.getUrl() == null || !key.equals(key(book.getUrl()))) {
            return null;
        }
        String cover = text(book.getPhoto());
        try {
            return Card.book(key, text(book.getName()), text(book.getAutor()), text(book.getArtist()),
                    web(cover) ? cover : "", text(book.getGenre()), text(book.getTime()));
        } catch (TrException e) {
            return null;
        }
    }

    /** Whether {@code url} is an http(s) address, something a friend's phone can open. */
    static boolean web(String url) {
        String s = url == null ? "" : url.trim().toLowerCase(java.util.Locale.ROOT);
        return s.startsWith("https://") || s.startsWith("http://");
    }

    private static String text(String s) {
        return s == null ? "" : s.trim();
    }

    /** STATUS's pos for a percent listened (0…100; unknown, below 0, is 0). */
    static int pos(int percent) {
        return percent <= 0 ? 0 : (int) (65535L * Math.min(100, percent) / 100);
    }

    /** The percent a pos stands for. */
    static int percent(int pos) {
        return (int) Math.round(pos * 100.0 / 65535);
    }

    /** A ref or a key as the facade names it: lower-case hex. */
    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(2 * b.length);
        for (byte x : b) {
            s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        return s.toString();
    }

    /** The bytes of {@code hex}; empty for text that is not hex of whole bytes. */
    static byte[] bytes(String hex) {
        if (hex == null || hex.length() % 2 != 0 || !hex.matches("[0-9a-fA-F]*")) {
            return new byte[0];
        }
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    /** STATUS's speed index: speed 0.5 + 0.1 × i, 0…15. */
    static int speed(float speed) {
        return Math.max(0, Math.min(15, Math.round((speed - 0.5f) * 10)));
    }
}
