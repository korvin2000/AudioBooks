package com.fanok.audiobooks.friends.core;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The open body of IDENTITY (ANDROID.md 3.6, friends-network.md 13):
 * {@code pk 32 ‖ xpk 32 ‖ caps 2 ‖ nick length 1 ‖ nick UTF-8 ‖ fields}. The object is type 0, open and everlasting,
 * without a stream key, and its owner must be the ShortID of the pk inside.
 */
public final class Identity {

    public static final int TYPE = 0;
    public static final int FLAGS = 0x3C;
    /** caps: the owner lets the node copy his objects into the public window on Yandex Disk. */
    public static final int CAPS_MIRROR = 0x8000;
    /** Field: the proof of work, a 4-byte nonce. */
    public static final int POW = 0x05;
    /** What the node asks of a new identity. */
    public static final int POW_BITS = 22;
    /** Bytes of UTF-8 a name may take: 24 Cyrillic letters, a first name and a surname. */
    public static final int MAX_NICK = 48;

    public final byte[] pk;
    public final byte[] xpk;
    public final int caps;
    /** At most {@link #MAX_NICK} bytes of UTF-8, cut at a character boundary; not unique. */
    public final String nick;
    public final List<Field> fields;

    public Identity(byte[] pk, byte[] xpk, int caps, String nick, List<Field> fields) {
        if (pk.length != 32 || xpk.length != 32 || caps >>> 16 != 0) {
            throw new IllegalArgumentException("identity keys or caps");
        }
        this.pk = pk;
        this.xpk = xpk;
        this.caps = caps;
        this.nick = Bytes.cut(nick, MAX_NICK);
        this.fields = Collections.unmodifiableList(new ArrayList<>(fields));
    }

    /** The identity {@code o} announces, once its owner and signature match the key inside. */
    public static Identity of(TrObject o) throws TrException {
        if (o.type != TYPE || o.key.length != 0) {
            throw new TrException("not an identity");
        }
        Identity id = decode(o.body);
        if (!o.signedBy(id.pk)) {
            throw new TrException("bad signature");
        }
        return id;
    }

    public static Identity decode(byte[] body) throws TrException {
        return TrException.reading(() -> decodeStrictly(body));
    }

    private static Identity decodeStrictly(byte[] body) throws TrException {
        Bytes.Reader r = new Bytes.Reader(body);
        byte[] pk = r.take(32);
        byte[] xpk = r.take(32);
        int caps = (int) r.uint(2);
        String nick = Bytes.text(r.take(r.u8()));
        return new Identity(pk, xpk, caps, nick, Field.readAll(r));
    }

    public byte[] encode() {
        byte[] name = Bytes.utf8(nick);
        return Field.writeAll(new Bytes.Writer().put(pk).put(xpk).uint(caps, 2).u8(name.length).put(name), fields)
                .toByteArray();
    }

    /** The IDENTITY object of version {@code ver}, signed with this identity's own {@code keys}. */
    public TrObject sign(Keys keys, long ver) throws TrException {
        if (!Arrays.equals(keys.pk, pk)) {
            throw new IllegalArgumentException("another identity's keys");
        }
        return TrObject.sign(keys, TYPE, FLAGS, Bytes.NONE, ver, encode());
    }

    /** Whether the proof of work field holds a nonce good for {@code bits}; of several, the last counts, as on the nodes. */
    public boolean proven(int bits) {
        byte[] nonce = null;
        for (Field f : fields) {
            nonce = f.type == POW ? f.value : nonce;
        }
        return nonce != null && nonce.length == 4 && zeroBits(Bytes.sha256(pk, nonce)) >= bits;
    }

    /**
     * The proof of work: the first nonce, counting from 0, such that SHA-256(pk ‖ nonce as 4 bytes BE) starts with
     * {@code bits} zero bits. Seconds of work at 22 bits, so off the main thread; an interrupt stops it.
     */
    public static byte[] solve(byte[] pk, int bits) throws InterruptedException {
        MessageDigest md = Bytes.sha256();
        byte[] nonce = new byte[4];
        for (long n = 0; n <= 0xFFFFFFFFL; n++) {
            if ((n & 0xFFFF) == 0 && Thread.interrupted()) {
                throw new InterruptedException();
            }
            for (int i = 0; i < 4; i++) {
                nonce[i] = (byte) (n >>> 24 - 8 * i);
            }
            md.update(pk);
            if (zeroBits(md.digest(nonce)) >= bits) {
                return nonce;
            }
        }
        throw new IllegalArgumentException("no nonce gives " + bits + " zero bits");
    }

    private static int zeroBits(byte[] hash) {
        int n = 0;
        for (byte b : hash) {
            if (b != 0) {
                return n + Integer.numberOfLeadingZeros(b & 0xff) - 24;
            }
            n += 8;
        }
        return n;
    }
}
