package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A card (friends-network.md 4.3): {@code kind 1 ‖ (length varint ‖ UTF-8) × k}, k ≥ 1, 2…512 bytes, the first field
 * its key. Open and unsigned: a card counts only as the card of the ref it hashes to, {@code SHA-256(kind ‖ key)[:6]}.
 * Fields this app does not know, after its own, are kept as they came.
 */
public final class Card {

    public static final int MAX = 512;
    /**
     * Kind 0, a book: its key is the canonical address of its page (the caller's to compute); kinds 1 and 2, an
     * author and a narrator: their key is the app's person key.
     */
    public static final int BOOK = 0, AUTHOR = 1, NARRATOR = 2;
    /** A book's fields, in order. */
    public static final int KEY = 0, TITLE = 1, WRITER = 2, READER = 3, COVER = 4, GENRE = 5, DURATION = 6;
    /** A person's fields after the key: the name shown, the pages. */
    public static final int NAME = 1, URLS = 2;

    public final int kind;
    /** The card as it travels. */
    public final byte[] raw;
    private final List<byte[]> fields;

    private Card(byte[] raw, List<byte[]> fields) {
        this.kind = raw[0] & 0xff;
        this.raw = raw;
        this.fields = fields;
    }

    public static Card parse(byte[] raw) throws TrException {
        return TrException.reading(() -> parseStrictly(raw));
    }

    private static Card parseStrictly(byte[] raw) throws TrException {
        return new Card(raw.clone(), check(raw));
    }

    /** The card that is {@code raw}, a buffer nobody else holds: not copied. */
    static Card of(byte[] raw) throws TrException {
        return new Card(raw, check(raw));
    }

    /** The fields of {@code raw} if it is a well-framed card, as the nodes check it; else a {@link TrException}. */
    static List<byte[]> check(byte[] raw) throws TrException {
        if (raw.length < 2 || raw.length > MAX) {
            throw new TrException("bad card");
        }
        Bytes.Reader r = new Bytes.Reader(Arrays.copyOfRange(raw, 1, raw.length));
        List<byte[]> fields = new ArrayList<>();
        while (!r.done()) {
            fields.add(r.take(r.varint()));
        }
        return Collections.unmodifiableList(fields);
    }

    /**
     * A book's card; empty trailing fields are left out. Over 512 bytes the cover goes first, then the title is cut;
     * a key too long even then is refused.
     */
    public static Card book(String key, String title, String author, String narrator, String cover, String genre,
            String duration) throws TrException {
        return fit(BOOK, new String[] {key, title, author, narrator, cover, genre, duration}, COVER);
    }

    /**
     * An author's ({@link #AUTHOR}) or a narrator's ({@link #NARRATOR}) card: the app's person key, the name shown,
     * the person's pages as the app keeps them (newline-separated). Over 512 bytes the pages go, then the name is
     * cut.
     */
    public static Card person(int kind, String key, String name, String urls) throws TrException {
        if (kind != AUTHOR && kind != NARRATOR) {
            throw new IllegalArgumentException("not a person's kind");
        }
        return fit(kind, new String[] {key, name, urls}, URLS);
    }

    /** Fields {@code f} within 512 bytes: field {@code drop} goes first, then field 1 is cut; else refused. */
    private static Card fit(int kind, String[] f, int drop) throws TrException {
        if (f[KEY].isEmpty()) {
            throw new IllegalArgumentException("a card needs a key");
        }
        byte[] raw = encode(kind, f);
        if (raw.length > MAX) {
            f[drop] = "";
            raw = encode(kind, f);
        }
        while (raw.length > MAX && !f[1].isEmpty()) {
            f[1] = Bytes.cut(f[1], Math.max(0, Bytes.utf8(f[1]).length - (raw.length - MAX)));
            raw = encode(kind, f);
        }
        return parse(raw);
    }

    private static byte[] encode(int kind, String[] fields) {
        int n = fields.length;
        while (n > 1 && fields[n - 1].isEmpty()) {
            n--;
        }
        Bytes.Writer w = new Bytes.Writer().u8(kind);
        for (int i = 0; i < n; i++) {
            w.chunk(Bytes.utf8(fields[i]));
        }
        return w.toByteArray();
    }

    public static byte[] ref(int kind, String key) {
        return ref(kind, Bytes.utf8(key));
    }

    private static byte[] ref(int kind, byte[] key) {
        return Arrays.copyOf(Bytes.sha256(new byte[] {(byte) kind}, key), 6);
    }

    public byte[] ref() {
        return ref(kind, fields.get(KEY));
    }

    /** How many fields are not empty: of two cards of a ref, the fuller one is kept (as on the node). */
    public int filled() {
        int n = 0;
        for (byte[] f : fields) {
            n += f.length > 0 ? 1 : 0;
        }
        return n;
    }

    /** Field {@code i} as text, "" when the card has none. */
    public String text(int i) {
        return i < fields.size() ? Bytes.text(fields.get(i)) : "";
    }
}
