package com.fanok.audiobooks.friends.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A file of the window, the relay's read-only copy in a public Yandex Disk folder (friends-network.md 5.2,
 * ANDROID.md 8.2). Objects ({@code base.bin}, {@code now.bin}, list shards {@code l0.bin}…{@code lf.bin}, inbox
 * shards {@code p0.bin}…{@code pf.bin} of pair-scope objects by their recipient's ShortID):
 * {@code 'W' ‖ 0x01 ‖ "TRP1" ‖ relay 8 ‖ top seq varint ‖ n varint ‖ OBJECT × n}. Cards ({@code c0.bin}…
 * {@code cf.bin}): {@code 'W' ‖ 0x02 ‖ "TRP1" ‖ relay 8 ‖ codec 1 (0 plain, 1 raw DEFLATE) ‖ n varint ‖ payload},
 * the payload {@code (length varint ‖ card) × n}. Read strictly; what it carries is checked as anything from the
 * relay is, by whoever applies it.
 */
public final class Window {

    /** The largest file read; a card shard may hold 20 000 cards and inflate to 16 MB. */
    public static final int MAX = 4 << 20, CARDS_MAX = 20_000;
    private static final int INFLATED = 16 << 20;
    public static final int OBJECTS = 1, CARDS = 2;
    static final byte[] NET = {'T', 'R', 'P', '1'};

    public final int version;
    /** The id of the relay the file is a copy of. */
    public final byte[] relay;
    public final List<TrObject> objects;
    public final List<Card> cards;

    private Window(int version, byte[] relay, List<TrObject> objects, List<Card> cards) {
        this.version = version;
        this.relay = relay;
        this.objects = Collections.unmodifiableList(objects);
        this.cards = Collections.unmodifiableList(cards);
    }

    /** {@code file} as downloaded: within {@link #MAX}, its MD5 the one the listing gave ({@code md5}, hex), parsed. */
    public static Window read(byte[] file, String md5) throws TrException {
        if (file.length > MAX) {
            throw new TrException("window file too large");
        }
        if (!md5(file).equalsIgnoreCase(md5)) {
            throw new TrException("md5 differs from the listing");
        }
        return parse(file);
    }

    public static Window parse(byte[] file) throws TrException {
        Bytes.Reader r = new Bytes.Reader(file);
        if (r.u8() != 'W') {
            throw new TrException("not a window file");
        }
        int version = r.u8();
        if (version != OBJECTS && version != CARDS || !java.util.Arrays.equals(r.take(4), NET)) {
            throw new TrException("another version or network");
        }
        byte[] relay = r.take(8);
        List<TrObject> objects = new ArrayList<>();
        List<Card> cards = new ArrayList<>();
        if (version == OBJECTS) {
            r.varint(); // the relay's highest seq: no cursor is taken from a copy
            for (long n = r.varint(); n > 0; n--) {
                objects.add(TrObject.read(r));
            }
            r.end();
        } else {
            int codec = r.u8();
            long n = r.varint();
            if (codec > 1 || n > CARDS_MAX) { // before anything is inflated
                throw new TrException("unknown codec, or too many cards");
            }
            byte[] payload = r.rest();
            Bytes.Reader p = new Bytes.Reader(codec == 1 ? Wire.inflate(payload, INFLATED) : payload);
            for (; n > 0; n--) {
                cards.add(Card.of(p.take(p.varint())));
            }
            p.end();
        }
        return new Window(version, relay, objects, cards);
    }

    /** MD5 in lower-case hex, as Yandex Disk lists it. */
    public static String md5(byte[] data) {
        try {
            return Bytes.hex(MessageDigest.getInstance("MD5").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
