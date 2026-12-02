package com.fanok.audiobooks.friends.core;

import java.util.Arrays;

/**
 * One TR/1 object (ANDROID.md 3.2), kept as the exact bytes it travels in:
 * {@code otype varint ‖ flags 1 ‖ owner 6 ‖ [key length varint ‖ key] ‖ ver varint ‖ length varint ‖ body ‖ sig 64},
 * at most 600 bytes, signed with Ed25519 over {@code "TR1" ‖ owner's pk ‖ everything before the signature}. Nothing
 * here depends on the type, so a type this app does not know is stored and passed on unchanged.
 */
public final class TrObject {

    public static final int MAX = 600;
    public static final int MAX_KEY = 16;
    /** 2026-01-01T00:00:00Z: versions count minutes from here. */
    public static final long EPOCH = 1767225600L;

    private static final byte[] PREFIX = {'T', 'R', '1'};

    public final long type;
    /** Scope (bits 7–6), lifetime class (5–2), "has a key" (0). */
    public final int flags;
    /** ShortID of the owner: a hint for finding the key, which only the signature proves. */
    public final byte[] owner;
    /** The stream key, empty when there is none. */
    public final byte[] key;
    public final long ver;
    public final byte[] body;
    /** All the bytes, the signature included. */
    public final byte[] raw;
    private final int signed;

    private TrObject(long type, int flags, byte[] owner, byte[] key, long ver, byte[] body, byte[] raw) {
        this.type = type;
        this.flags = flags;
        this.owner = owner;
        this.key = key;
        this.ver = ver;
        this.body = body;
        this.raw = raw;
        this.signed = raw.length - 64;
    }

    /** The object that is all of {@code raw}. */
    public static TrObject parse(byte[] raw) throws TrException {
        Bytes.Reader r = new Bytes.Reader(raw);
        TrObject o = read(r);
        r.end();
        return o;
    }

    static TrObject read(Bytes.Reader r) throws TrException {
        int start = r.pos();
        long type = r.varint();
        int flags = r.u8();
        byte[] owner = r.take(6);
        byte[] key = Bytes.NONE;
        if ((flags & 1) != 0) {
            long n = r.varint();
            if (n > MAX_KEY) {
                throw new TrException("key too long");
            }
            key = r.take(n);
        }
        long ver = r.varint();
        long n = r.varint();
        if (n > MAX - 64 - (r.pos() - start)) { // checked before anything is copied
            throw new TrException("object too large");
        }
        byte[] body = r.take(n);
        r.take(64);
        return new TrObject(type, flags, owner, key, ver, body, r.since(start));
    }

    /**
     * The object of {@code keys}' owner; "has a key" follows {@code key}. Refused when it comes out over 600 bytes:
     * the size is only known once signed.
     */
    public static TrObject sign(Keys keys, long type, int flags, byte[] key, long ver, byte[] body) throws TrException {
        if (key.length > MAX_KEY) {
            throw new TrException("key too long");
        }
        Bytes.Writer w = new Bytes.Writer().varint(type).u8(flags & 0xfe | (key.length > 0 ? 1 : 0)).put(keys.shortId);
        if (key.length > 0) {
            w.chunk(key);
        }
        byte[] head = w.varint(ver).chunk(body).toByteArray();
        return parse(w.put(keys.sign(PREFIX, keys.pk, head)).toByteArray());
    }

    /** Whether {@code pk}, whose ShortID this object names, signed it. */
    public boolean signedBy(byte[] pk) {
        return Arrays.equals(shortId(pk), owner) && Keys.verify(pk, Arrays.copyOfRange(raw, signed, raw.length),
                PREFIX, pk, Arrays.copyOf(raw, signed));
    }

    /** 0 open, 1 friends, 2 pair, 3 on request (served only to a SYNC of kind 0). */
    public int scope() {
        return flags >>> 6;
    }

    /**
     * The last minute this object lives (2^k minutes from its version for a lifetime class k < 15, at most
     * {@link Long#MAX_VALUE}), 0 for never.
     */
    public long expiry() {
        int k = flags >>> 2 & 15;
        return k == 15 ? 0 : ver > Long.MAX_VALUE - (1L << k) ? Long.MAX_VALUE : ver + (1L << k);
    }

    public boolean expired(long minute) {
        long e = expiry();
        return e != 0 && minute > e;
    }

    /**
     * The rule of ANDROID.md 3.3, the node's own: the higher version wins; at equal versions, the larger SHA-256 of
     * all the bytes as an unsigned byte string, so every copy settles on the same object.
     */
    public boolean newerThan(TrObject o) {
        return ver != o.ver ? ver > o.ver : Bytes.compare(Bytes.sha256(raw), Bytes.sha256(o.raw)) > 0;
    }

    /** The stream this object fills when {@code pk} signed it: one object per (owner's pk, type, key), the newest. */
    public String stream(byte[] pk) {
        return stream(pk, type, key);
    }

    /** The stream of type {@code type} and key {@code key} of the owner of {@code pk}. */
    public static String stream(byte[] pk, long type, byte[] key) {
        return Bytes.hex(pk) + ':' + type + ':' + Bytes.hex(key);
    }

    /** The first 6 bytes of SHA-256(pk). */
    public static byte[] shortId(byte[] pk) {
        return Arrays.copyOf(Bytes.sha256(pk), 6);
    }

    /** The version clock: whole minutes since {@link #EPOCH}. */
    public static long minute(long unixSeconds) {
        return Math.floorDiv(unixSeconds - EPOCH, 60L); // the long overload: floorDiv(long, int) is API 31+
    }

    /** The version of a new publication: past every earlier version of the owner and not behind the clock. */
    public static long nextVersion(long prev, long unixSeconds) {
        if (prev == Long.MAX_VALUE) {
            throw new IllegalStateException("version counter exhausted");
        }
        return Math.max(prev + 1, minute(unixSeconds));
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof TrObject && Arrays.equals(raw, ((TrObject) o).raw);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(raw);
    }
}
