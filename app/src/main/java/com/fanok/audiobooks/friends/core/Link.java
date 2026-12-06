package com.fanok.audiobooks.friends.core;

import java.util.Arrays;

/**
 * One side of a friendship (friends-network.md 13): LINK, type 128, pair scope, everlasting, its stream key the
 * addressee's ShortID. Plaintext {@code state 1}: 0 "no"; 1 "let us be friends", then {@code epoch 1 ‖ group key 32 ‖
 * the addressee's code secret 3 (20 bits from the left; zeros without a code) ‖ greeting length 1 ‖ UTF-8 ≤ 64 bytes}.
 * Read strictly up to there; bytes after the known fields, in either state, are reserved for future fields and ignored.
 */
public final class Link {

    public static final int TYPE = 128;
    public static final int FLAGS = 0xBD;
    public static final int MAX_GREETING = 64;
    /** "No": the friendship is withdrawn, or never was. */
    public static final Link NO = new Link(false, 0, null, 0, "");

    public final boolean yes;
    /** With {@link #group}: the key that opens the sender's scope 1 objects. */
    public final int epoch;
    public final byte[] group;
    /** The addressee's code secret the request carries; 0 without a code. */
    public final int code;
    public final String greeting;

    /** "Let us be friends"; {@code greeting} is cut to 64 bytes. */
    public Link(int epoch, byte[] group, int code, String greeting) {
        this(true, epoch, group, code, Bytes.cut(greeting, MAX_GREETING));
        if (epoch < 1 || epoch > 255 || group.length != 32 || code >>> 20 != 0) {
            throw new IllegalArgumentException("link out of range");
        }
    }

    private Link(boolean yes, int epoch, byte[] group, int code, String greeting) {
        this.yes = yes;
        this.epoch = epoch;
        this.group = group;
        this.code = code;
        this.greeting = greeting;
    }

    public byte[] encode() {
        Bytes.Writer w = new Bytes.Writer().u8(yes ? 1 : 0);
        if (yes) {
            byte[] g = Bytes.utf8(greeting);
            w.u8(epoch).put(group).uint((long) code << 4, 3).u8(g.length).put(g);
        }
        return w.toByteArray();
    }

    public static Link decode(byte[] plain) throws TrException {
        return TrException.reading(() -> decodeStrictly(plain));
    }

    private static Link decodeStrictly(byte[] plain) throws TrException {
        Bytes.Reader r = new Bytes.Reader(plain);
        int state = r.u8();
        Link link = NO;
        if (state != 0) {
            int epoch = r.u8();
            byte[] group = r.take(32);
            long code = r.uint(3);
            int n = r.u8();
            if (state != 1 || epoch == 0 || (code & 15) != 0 || n > MAX_GREETING) {
                throw new TrException("bad link");
            }
            link = new Link(true, epoch, group, (int) (code >>> 4), Bytes.text(r.take(n)));
        }
        return link;
    }

    /** The LINK object from {@code keys}' owner to {@code to}, sealed with their pair key. */
    public TrObject seal(Keys keys, Identity to, long ver, byte[] salt) throws TrException {
        byte[] body = Cipher.seal(keys.pairTo(to.pk, to.xpk), 0, salt, ver, encode());
        return TrObject.sign(keys, TYPE, FLAGS, TrObject.shortId(to.pk), ver, body);
    }

    /** The link in {@code o}, a LINK verified as {@code from}'s, if it is addressed to {@code keys}' owner. */
    public static Link open(TrObject o, Keys keys, Identity from) throws TrException {
        if (o.type != TYPE || !Arrays.equals(o.key, keys.shortId)) {
            throw new TrException("not a link to this identity");
        }
        return decode(Cipher.open(keys.pairFrom(from.pk, from.xpk), 0, o.ver, o.body));
    }

    /** The link in {@code o}, a LINK verified as {@code keys}' owner's own, if it is addressed to {@code to}. */
    public static Link sent(TrObject o, Keys keys, Identity to) throws TrException {
        if (o.type != TYPE || !Arrays.equals(o.key, TrObject.shortId(to.pk))) {
            throw new TrException("not a link to this identity");
        }
        return decode(Cipher.open(keys.pairTo(to.pk, to.xpk), 0, o.ver, o.body));
    }
}
