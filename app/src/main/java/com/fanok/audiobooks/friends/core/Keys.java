package com.fanok.audiobooks.friends.core;

import java.nio.charset.StandardCharsets;
import org.bouncycastle.crypto.agreement.X25519Agreement;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.generators.HKDFBytesGenerator;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters;
import org.bouncycastle.crypto.params.HKDFParameters;
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters;
import org.bouncycastle.crypto.params.X25519PublicKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;

/**
 * The keys of one identity, all derived from its 32-byte master secret (friends-network.md 13, ANDROID.md 4.2) by
 * HKDF-SHA-256 with a salt of 32 zero bytes and 32 bytes out, so the secret alone restores every one of them.
 */
public final class Keys {

    /** The group key's epoch: fixed, as a removed friend loses his LINK rather than the key being rotated. */
    public static final int GROUP_EPOCH = 1;

    private final byte[] master;
    private final Ed25519PrivateKeyParameters signing;
    private final X25519PrivateKeyParameters dh;
    /** The Ed25519 public key: the identity itself. */
    public final byte[] pk;
    /** The X25519 public key, published in IDENTITY for pair keys. */
    public final byte[] xpk;
    public final byte[] shortId;

    public Keys(byte[] master) {
        this(master, hkdf(master, ascii("TR1 sign")), hkdf(master, ascii("TR1 dh")));
    }

    /** Keys over a bare Ed25519 seed and X25519 secret, as the vectors of ANDROID.md 3.11 sign. */
    Keys(byte[] master, byte[] seed, byte[] dhSecret) {
        if (master.length != 32) {
            throw new IllegalArgumentException("master secret of 32 bytes");
        }
        this.master = master.clone();
        signing = new Ed25519PrivateKeyParameters(seed, 0);
        dh = new X25519PrivateKeyParameters(dhSecret, 0);
        pk = signing.generatePublicKey().getEncoded();
        xpk = dh.generatePublicKey().getEncoded();
        shortId = TrObject.shortId(pk);
    }

    /** The group key of {@code epoch} (1…255): seals this owner's scope 1 objects for all his friends. */
    public byte[] group(int epoch) {
        return hkdf(master, Bytes.cat(ascii("TR1 group"), new byte[] {(byte) epoch}));
    }

    /** The pair key from this identity to the one of {@code pk} and {@code xpk}: seals scope 2 objects for it. */
    public byte[] pairTo(byte[] pk, byte[] xpk) throws TrException {
        return pair(xpk, this.pk, pk);
    }

    /** The pair key from the identity of {@code pk} and {@code xpk} to this one: opens what it sealed for us. */
    public byte[] pairFrom(byte[] pk, byte[] xpk) throws TrException {
        return pair(xpk, pk, this.pk);
    }

    /**
     * The message key from this identity to the one of {@code pk} and {@code xpk} ({@link Msg}): the pair's secret
     * under a label of its own, so MSG and LINK never share a nonce space.
     */
    public byte[] msgTo(byte[] pk, byte[] xpk) throws TrException {
        return pair(xpk, this.pk, pk, "TR1 msg");
    }

    /** The message key from the identity of {@code pk} and {@code xpk} to this one: opens what it sent us. */
    public byte[] msgFrom(byte[] pk, byte[] xpk) throws TrException {
        return pair(xpk, pk, this.pk, "TR1 msg");
    }

    private byte[] pair(byte[] xpk, byte[] from, byte[] to) throws TrException {
        return pair(xpk, from, to, "TR1 pair");
    }

    private byte[] pair(byte[] xpk, byte[] from, byte[] to, String label) throws TrException {
        if (xpk.length != 32) { // the key parameters would read 32 bytes of a longer array and ignore the rest
            throw new TrException("bad exchange key");
        }
        byte[] shared = new byte[32];
        try {
            X25519Agreement agreement = new X25519Agreement();
            agreement.init(dh);
            agreement.calculateAgreement(new X25519PublicKeyParameters(xpk, 0), shared, 0);
        } catch (RuntimeException e) { // BouncyCastle refuses an all-zero secret (a low-order key), and a wrong size
            throw new TrException("bad exchange key");
        }
        return hkdf(shared, Bytes.cat(ascii(label), from, to));
    }

    /** The secret of add code number {@code n} (0…255): the first 20 bits of its HKDF output. */
    public int codeSecret(int n) {
        byte[] h = hkdf(master, Bytes.cat(ascii("TR1 code"), new byte[] {(byte) n}));
        return (h[0] & 0xff) << 12 | (h[1] & 0xff) << 4 | (h[2] & 0xff) >>> 4;
    }

    /**
     * The code number to issue from {@code n} on (mod 256): the first whose secret is not 0, as 0 in a LINK means "no
     * code" and could never be accepted by it.
     */
    public int codeNumber(int n) {
        for (int i = 0; i < 256; i++) {
            if (codeSecret(n + i & 255) != 0) {
                return n + i & 255;
            }
        }
        throw new IllegalStateException("every code secret is 0");
    }

    byte[] sign(byte[]... message) {
        Ed25519Signer signer = new Ed25519Signer();
        signer.init(true, signing);
        for (byte[] m : message) {
            signer.update(m, 0, m.length);
        }
        return signer.generateSignature();
    }

    static boolean verify(byte[] pk, byte[] sig, byte[]... message) {
        if (pk.length != 32 || sig.length != 64) {
            return false;
        }
        try {
            Ed25519Signer signer = new Ed25519Signer();
            signer.init(false, new Ed25519PublicKeyParameters(pk, 0));
            for (byte[] m : message) {
                signer.update(m, 0, m.length);
            }
            return signer.verifySignature(sig);
        } catch (RuntimeException e) { // not a point of the curve, not 32 bytes
            return false;
        }
    }

    private static byte[] hkdf(byte[] ikm, byte[] info) {
        HKDFBytesGenerator hkdf = new HKDFBytesGenerator(new SHA256Digest());
        hkdf.init(new HKDFParameters(ikm, new byte[32], info));
        byte[] out = new byte[32];
        hkdf.generateBytes(out, 0, out.length);
        return out;
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }
}
