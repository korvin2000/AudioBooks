package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import org.junit.Test;

/** The check data of ANDROID.md 3.11 (made by relay/tr1.py), byte for byte: Ed25519 signatures are deterministic. */
public class VectorsTest {

    /** 3.11 signs with this seed directly, not with keys derived from a master secret. */
    private static final Keys K = new Keys(new byte[32], Hex.range(0, 32), new byte[32]);

    @Test
    public void keyAndShortId() {
        assertEquals("03a107bff3ce10be1d70dd18e74bc09967e4d6309ba50d5f1ddc8664125531b8", Hex.of(K.pk));
        assertEquals("56475aa75463", Hex.of(K.shortId));
    }

    @Test
    public void proofOfWorkIsTheFirstNonceFromZero() throws InterruptedException {
        assertEquals("0049d69e", Hex.of(Identity.solve(K.pk, 22)));
    }

    @Test
    public void identity() throws TrException {
        Identity id = new Identity(K.pk, Hex.range(0x20, 0x40), Identity.CAPS_MIRROR, "Алиса",
                Collections.singletonList(new Field(Identity.POW, Hex.bytes("0049d69e"))));
        TrObject o = id.sign(K, 481000);
        assertEquals("003c56475aa75463e8ad1d5303a107bff3ce10be1d70dd18e74bc09967e4d6309ba50d5f1ddc8664125531b8"
                + "202122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f80000ad090d0bbd0b8d181d0"
                + "b005040049d69e2e760e0514a2e2ba383c593754459f0a6bcca5ef2f723b108feb9b24bd2974ffa4f7be2c67"
                + "4d100f7b5cbcabb5f445d501b57361c11c2c05f14255e083ef9200", Hex.of(o.raw));
        Identity back = Identity.of(TrObject.parse(o.raw));
        assertEquals("Алиса", back.nick);
        assertEquals(Identity.CAPS_MIRROR, back.caps);
        assertTrue(back.proven(22));
        assertArrayEquals(id.encode(), back.encode());
    }

    @Test
    public void status() throws TrException {
        TrObject o = TrObject.sign(K, Status.TYPE, Status.FLAGS, Bytes.NONE, 481001, Hex.bytes("039b19a052"
                + "00010203040506070809"));
        assertEquals("017c56475aa75463e9ad1d0f039b19a052000102030405060708095d343860df841ebc4078e13fcfedf33d7b"
                + "4f7d7ce0ca8e3b36901af1a5311d7479a325ece0b005bba17894b043cd58be81fb914dc3f9245f4d28d4a05e"
                + "29ee02", Hex.of(o.raw));
        assertEquals("923182bf9393fea6c2b4ab97e97e775d4cd258e582ff27cb0f93b303dae074b6", Hex.of(Bytes.sha256(o.raw)));
        assertTrue(o.signedBy(K.pk));
    }

    @Test
    public void direct() throws TrException {
        TrObject o = TrObject.sign(K, 4, 0xB9, Hex.bytes("a1b2c3d4e5f6"), 481002, Hex.bytes("000102030468656c6c6f"));
        assertEquals("04b956475aa7546306a1b2c3d4e5f6eaad1d0a000102030468656c6c6f3cf084247d4ef0e45bbf91308f8cdf"
                + "e2c460d39b8765ace6ab585f307aa995613abe93dae265e950f243e437f1741d4aab872d44e22c7c780d3004"
                + "50c08b1f03", Hex.of(o.raw));
        TrObject back = TrObject.parse(o.raw);
        assertEquals(4, back.type);
        assertEquals(481002, back.ver);
        assertEquals("a1b2c3d4e5f6", Hex.of(back.key));
        assertEquals(o, back);
    }

    @Test
    public void infoRequestAndVarint() throws TrException {
        assertEquals("540102545250310000", Hex.of(Wire.info()));
        assertEquals("e8ad1d", Hex.of(new Bytes.Writer().varint(481000).toByteArray()));
        assertEquals(481000, new Bytes.Reader(Hex.bytes("e8ad1d")).varint());
    }
}
