package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/** The edges of the contracts: where an off-by-one or a lenient parser would hurt. */
public class EdgesTest {

    private static final Keys A = new Keys(Hex.range(0, 32));
    private static final Keys B = new Keys(Hex.range(32, 64));

    private interface Parse {
        void parse(byte[] b) throws TrException;
    }

    private static void rejects(Parse p, byte[] b) {
        try {
            p.parse(b);
            fail("accepted " + Hex.of(b));
        } catch (TrException expected) {
            // refused, as it should be
        }
    }

    /** Every strict prefix and one trailing byte are refused; the whole is read. */
    private static void strict(Parse p, byte[] whole) throws TrException {
        p.parse(whole);
        for (int n = 0; n < whole.length; n++) {
            rejects(p, Arrays.copyOf(whole, n));
        }
        rejects(p, Arrays.copyOf(whole, whole.length + 1));
    }

    private static TrObject status(Keys k, long ver, String body) throws TrException {
        return TrObject.sign(k, Status.TYPE, Status.FLAGS, Bytes.NONE, ver, Hex.bytes(body));
    }

    private static Identity identity(Keys k, String nick) {
        return new Identity(k.pk, k.xpk, 0, nick, Collections.<Field>emptyList());
    }

    /** Every strict prefix is refused, the whole is read, and so is the whole with a byte more. */
    private static void prefixes(Parse p, byte[] whole) throws TrException {
        p.parse(whole);
        for (int n = 0; n < whole.length; n++) {
            rejects(p, Arrays.copyOf(whole, n));
        }
        p.parse(Arrays.copyOf(whole, whole.length + 1));
    }

    @Test
    public void newerByVersionThenByLargerHash() throws TrException {
        TrObject x = status(A, 500, "01");
        TrObject y = status(A, 500, "02");
        // SHA-256 of the whole objects, from relay/tr1.py's own signer: 2ce9bca3… for x, 873c9e87… for y
        assertEquals("2ce9bca38e06d9bc", Hex.of(Arrays.copyOf(Bytes.sha256(x.raw), 8)));
        assertEquals("873c9e8746659235", Hex.of(Arrays.copyOf(Bytes.sha256(y.raw), 8)));
        assertTrue(y.newerThan(x));
        assertFalse(x.newerThan(y));
        assertFalse(y.newerThan(y));
        assertTrue(status(A, 501, "00").newerThan(y));
        assertEquals(y.stream(A.pk), x.stream(A.pk));
    }

    @Test
    public void expiryBoundary() throws TrException {
        TrObject minute = TrObject.sign(A, 4, 0x80, Bytes.NONE, 1000, Bytes.NONE); // lifetime class 0: 2^0 minutes
        assertEquals(1001, minute.expiry());
        assertFalse(minute.expired(1001));
        assertTrue(minute.expired(1002));
        TrObject days = TrObject.sign(A, 4, 0xB9, B.shortId, 1000, Bytes.NONE); // class 14: about 11 days
        assertEquals(1000 + 16384, days.expiry());
        assertEquals(0, status(A, 1000, "00").expiry());
        assertFalse(status(A, 1000, "00").expired(Long.MAX_VALUE));
        TrObject last = TrObject.sign(A, 4, 0xB9, B.shortId, Long.MAX_VALUE - 10, Bytes.NONE);
        assertEquals(Long.MAX_VALUE, last.expiry()); // saturates instead of wrapping into the past
        assertFalse(last.expired(Long.MAX_VALUE - 5));
    }

    @Test
    public void versionClock() {
        assertEquals(0, TrObject.minute(TrObject.EPOCH + 59));
        assertEquals(1, TrObject.minute(TrObject.EPOCH + 60));
        assertEquals(-1, TrObject.minute(TrObject.EPOCH - 1));
        assertEquals(481000, TrObject.nextVersion(10, TrObject.EPOCH + 481000 * 60L + 30));
        assertEquals(481001, TrObject.nextVersion(481000, TrObject.EPOCH + 481000 * 60L));
        try {
            TrObject.nextVersion(Long.MAX_VALUE, 0);
            fail("an exhausted counter");
        } catch (IllegalStateException expected) {
            // refused, not wrapped
        }
    }

    @Test
    public void sizeIsCheckedOnceSigned() throws TrException {
        byte[] body = new byte[523]; // 77 bytes around it at version 481000
        assertEquals(600, status(A, 481000, Hex.of(body)).raw.length);
        try {
            status(A, 481000, Hex.of(new byte[524]));
            fail("601 bytes signed");
        } catch (TrException expected) {
            // refused once signed
        }
        byte[] big = new Bytes.Writer().varint(1).u8(0x7C).put(A.shortId).varint(481000).chunk(new byte[524])
                .put(new byte[64]).toByteArray();
        assertEquals(601, big.length);
        rejects(TrObject::parse, big);
        byte[] huge = new Bytes.Writer().varint(1).u8(0x7C).put(A.shortId).varint(481000).varint(1L << 40)
                .toByteArray(); // a body declared far beyond the buffer and the budget: refused before any copy
        rejects(TrObject::parse, huge);
    }

    @Test
    public void parsersRefuseTruncatedAndTrailingBytes() throws TrException {
        strict(TrObject::parse, status(A, 481000, "0102").raw);
        prefixes(Link::decode, new Link(1, A.group(1), 0x12345, "Ёж").encode()); // later fields may follow
        prefixes(Link::decode, Link.NO.encode());
        strict(Status::decode, Hex.bytes(CrossTest.STATUS_PLAIN));
        strict(b -> Wire.parseSync(b, 3), Hex.bytes(CrossTest.SYNC_RESP));
        strict(Wire::parseFind, Hex.bytes(CrossTest.FIND_RESP));
        strict(b -> Wire.parseCards(b, 2), Hex.bytes(CrossTest.CARDS_RESP));
        strict(b -> Wire.parseCards(b, 12), Hex.bytes(CrossTest.CARDS_Z_RESP));
        byte[] info = Hex.bytes(CrossTest.INFO_NEW); // a node without the online count ends after the contact
        rejects(Wire::parseInfo, Arrays.copyOf(info, info.length - 1));
        assertEquals(300, Wire.parseInfo(Arrays.copyOf(info, info.length + 3)).online); // later fields may follow
        rejects(Wire::parseInfo, Arrays.copyOf(info, 20));
        byte[] id = identity(A, "Алиса").encode();
        rejects(Identity::decode, Arrays.copyOf(id, 66));
        rejects(Identity::decode, Arrays.copyOf(id, id.length - 1));
        rejects(Identity::decode, Arrays.copyOf(id, id.length + 1));
        rejects(b -> Wire.parseFind(b), new byte[Wire.MAX_ANSWER + 1]);
    }

    @Test
    public void strictPlaintexts() {
        rejects(Status::decode, Hex.bytes("02" + "000000000000" + "0000" + "00")); // fields promised, none
        rejects(Status::decode, Hex.bytes("00" + "000000000000" + "0000" + "00" + "010100")); // fields not promised
        byte[] yes = new Link(1, A.group(1), 1, "").encode();
        yes[0] = 2;
        rejects(Link::decode, yes); // unknown state
        yes[0] = 1;
        yes[1] = 0;
        rejects(Link::decode, yes); // epoch 0
        yes[1] = 1;
        yes[36] ^= 1;
        rejects(Link::decode, yes); // the low 4 bits of the code field
        yes[36] ^= 1;
        byte[] long65 = Bytes.cat(Arrays.copyOf(yes, 37), new byte[] {65}, new byte[65]);
        rejects(Link::decode, long65);
    }

    @Test
    public void theLastProofOfWorkCounts() throws Exception {
        byte[] good = Identity.solve(A.pk, 8);
        byte[] bad = good.clone();
        while (new Identity(A.pk, A.xpk, 0, "", Collections.singletonList(new Field(Identity.POW, bad))).proven(8)) {
            bad[3]++;
        }
        Field g = new Field(Identity.POW, good);
        Field b = new Field(Identity.POW, bad);
        assertTrue(new Identity(A.pk, A.xpk, 0, "", Arrays.asList(b, g)).proven(8));
        assertFalse(new Identity(A.pk, A.xpk, 0, "", Arrays.asList(g, b)).proven(8));
        Identity kept = Identity.decode(new Identity(A.pk, A.xpk, 0, "", Arrays.asList(g, b)).encode());
        assertArrayEquals(good, kept.fields.get(0).value); // order preserved
    }

    @Test
    public void cardsAnswersStayInStep() throws TrException {
        byte[] head = Hex.bytes("0102030405060708" + "6b0fd04b" + "00");
        byte[] card = Hex.bytes(CrossTest.CARD2);
        byte[] one = Bytes.cat(head, new Bytes.Writer().varint(1).varint(1).chunk(card).varint(0).toByteArray());
        assertEquals(1, Wire.parseCards(one, 1).cards.size());
        rejects(b -> Wire.parseCards(b, 0), one); // more done than asked
        byte[] none = Bytes.cat(head, Hex.bytes("000000"));
        assertEquals(0, Wire.parseCards(none, 0).done); // a request that only stored cards
        rejects(b -> Wire.parseCards(b, 3), none); // asked, nothing gone through: paging would never end
        byte[] over = Bytes.cat(head, new Bytes.Writer().varint(1).varint(1).chunk(card).varint(1).put(new byte[6])
                .toByteArray());
        rejects(b -> Wire.parseCards(b, 2), over); // more answered than gone through
        byte[] broken = Bytes.cat(head, new Bytes.Writer().varint(1).varint(1).chunk(Hex.bytes("0005414243"))
                .varint(0).toByteArray());
        rejects(b -> Wire.parseCards(b, 1), broken); // a card whose field runs past its end
        rejects(b -> Wire.cards(0, Collections.<byte[]>emptyList(), Collections.singletonList(Hex.bytes("00"))),
                Bytes.NONE); // a card of one byte never leaves
    }

    @Test
    public void unknownStatusFieldsSurvive() throws TrException {
        byte[] plain = Hex.bytes("fa" + "a1a2a3a4a5a6" + "ffff" + "07" + "0104c0ffee00" + "7f03abcdef");
        Status s = Status.decode(plain);
        assertEquals(Status.FINISHED, s.state);
        assertEquals(14, s.speed);
        assertFalse(s.left);
        assertEquals(2, s.fields.size());
        assertEquals("abcdef", Hex.of(Field.find(s.fields, 0x7f)));
        assertArrayEquals(plain, s.encode());
        assertTrue(Status.decode(Hex.bytes("41" + "000000000000" + "0000" + "00")).left);
    }

    @Test
    public void nickIsCutAtACharacterBoundary() throws TrException {
        // 48 bytes with the hyphen: one more letter is 50
        assertEquals("Александра Константинова-", identity(A, "Александра Константинова-Петрова").nick);
        String latin = "abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqr"; // 44 bytes
        assertEquals(latin + "s", identity(A, latin + "s😀").nick); // emoji: 4 bytes
        assertEquals(latin + "😀", identity(A, latin + "😀!").nick);
        assertEquals("aАБВГДЕЖЗИЙКЛМНОПРСТУФХЦ", identity(A, "aАБВГДЕЖЗИЙКЛМНОПРСТУФХЦЧ").nick);
        Identity back = Identity.decode(identity(A, "Ёжик в тумане и опять ёжик! И ещё один").encode());
        assertEquals("Ёжик в тумане и опять ёжик!", back.nick); // exactly 48 bytes
        assertEquals(Identity.MAX_NICK, Bytes.utf8(back.nick).length);
    }

    @Test
    public void addCodeInput() throws TrException {
        AddCode code = AddCode.parse("0000-0001");
        for (String typed : new String[] {"oOoo-ooOl", "OOOO000I", "oooo0001", "0000--000i", "-0000000L-",
                " 0000 0001 ", "ОООО-000I", "оооо 0001"}) { // the last two with Cyrillic О
            AddCode c = AddCode.parse(typed);
            assertEquals(typed, code.tag, c.tag);
            assertEquals(typed, code.secret, c.secret);
        }
        assertEquals(1, code.secret);
        assertEquals("ZZZZ-ZZZZ", AddCode.parse("zzzzzzzz").toString());
        assertEquals("ABEK-MH0P", AddCode.parse("АВЕК-МНОР").toString()); // Cyrillic look-alikes
        assertEquals("CTXA-BEKT", AddCode.parse("стха вект").toString());
        for (String bad : new String[] {"0000-000U", "0000-00001", "0000-000", "0000_0001", "", "ЖЖЖЖ-ЖЖЖЖ"}) {
            try {
                AddCode.parse(bad);
                fail(bad);
            } catch (TrException expected) {
                // not a code
            }
        }
    }

    @Test
    public void lowOrderExchangeKeysAreRefused() {
        byte[] one = new byte[32];
        one[0] = 1;
        byte[] longer = Arrays.copyOf(B.xpk, 33); // read as B's key before: 32 bytes taken, the rest ignored
        for (byte[] xpk : new byte[][] {new byte[32], one, new byte[31], longer}) {
            try {
                A.pairTo(B.pk, xpk);
                fail(Hex.of(xpk));
            } catch (TrException expected) {
                // no shared secret
            }
        }
    }

    @Test
    public void openingChecksEpochAddresseeAndOwner() throws TrException {
        byte[] salt = Hex.bytes("00000001");
        rejects(b -> Cipher.open(A.group(1), 2, 1, b), Cipher.seal(A.group(1), 1, salt, 1, new byte[3]));
        rejects(b -> Cipher.open(A.group(1), 1, 1, b), new byte[4]);
        TrObject link = new Link(1, A.group(1), 0, "").seal(A, identity(B, ""), 7, salt);
        rejects(b -> Link.open(TrObject.parse(b), A, identity(B, "")), link.raw); // addressed to B, not A
        TrObject stranger = TrObject.sign(A, Identity.TYPE, Identity.FLAGS, Bytes.NONE, 7, identity(B, "x").encode());
        rejects(b -> Identity.of(TrObject.parse(b)), stranger.raw); // B's body, A's signature
        assertFalse(stranger.signedBy(B.pk));
        assertTrue(stranger.signedBy(A.pk));
        assertFalse(stranger.signedBy(new byte[32]));
    }

    @Test
    public void buildersRefuseWhatTheNodeWould() throws TrException {
        TrObject full = status(A, 481000, Hex.of(new byte[523]));
        assertEquals(7 + 1 + 6 * 600 + 1, Wire.sync(Collections.nCopies(6, full), Collections.<Wire.Sub>emptyList())
                .length);
        rejects(b -> Wire.sync(Collections.nCopies(7, full), Collections.<Wire.Sub>emptyList()), Bytes.NONE);
        TrObject small = status(A, 481000, "00");
        rejects(b -> Wire.sync(Collections.nCopies(17, small), Collections.<Wire.Sub>emptyList()), Bytes.NONE);
        Wire.Sub all = new Wire.Sub(Wire.Sub.ALL, null, 5);
        assertEquals("000000000000", Hex.of(all.sid));
        rejects(b -> Wire.sync(Collections.<TrObject>emptyList(), Arrays.asList(all, all)), Bytes.NONE);
        rejects(b -> Wire.find(Wire.BY_ID, new byte[1]), Bytes.NONE);
        rejects(b -> Wire.find(Wire.BY_ID, new byte[7]), Bytes.NONE);
        rejects(b -> Wire.find(Wire.BY_NICK, new byte[25]), Bytes.NONE);
        rejects(b -> Wire.find(2, new byte[3]), Bytes.NONE);
        List<byte[]> refs = Collections.nCopies(680, new byte[6]); // ANDROID.md 5.6: 680 refs fit, 681 do not
        assertEquals(7 + 1 + 2 + 680 * 6 + 1, Wire.cards(0, refs, Collections.<byte[]>emptyList()).length);
        rejects(b -> Wire.cards(0, Collections.nCopies(681, new byte[6]), Collections.<byte[]>emptyList()), Bytes.NONE);
        rejects(b -> Wire.cards(8, Collections.<byte[]>emptyList(), Collections.<byte[]>emptyList()), Bytes.NONE);
        assertTrue(Wire.cards(Wire.DEFLATED, Collections.nCopies(1024, new byte[6]), Collections.<byte[]>emptyList())
                .length < 100);
    }

    @Test
    public void inflatedSizeIsCapped() throws TrException {
        assertEquals(Wire.MAX_INFLATED, Wire.inflate(Wire.deflate(new byte[Wire.MAX_INFLATED])).length);
        rejects(Wire::inflate, Wire.deflate(new byte[Wire.MAX_INFLATED + 1]));
        byte[] z = Wire.deflate(new byte[100]);
        rejects(Wire::inflate, Arrays.copyOf(z, z.length - 1));
        rejects(Wire::inflate, Arrays.copyOf(z, z.length + 1));
        rejects(Wire::inflate, Hex.bytes("ff"));
    }

    @Test
    public void proofOfWorkStopsWhenInterrupted() {
        Thread.currentThread().interrupt();
        try {
            Identity.solve(A.pk, 32);
            fail("not interrupted");
        } catch (InterruptedException expected) {
            assertFalse(Thread.currentThread().isInterrupted());
        }
    }

    @Test
    public void varintLimits() throws TrException {
        byte[] nine = Hex.bytes("ffffffffffffffff7f");
        assertEquals(Long.MAX_VALUE, new Bytes.Reader(nine).varint());
        assertArrayEquals(nine, new Bytes.Writer().varint(Long.MAX_VALUE).toByteArray());
        rejects(b -> new Bytes.Reader(b).varint(), Hex.bytes("ffffffffffffffffff01"));
        rejects(b -> new Bytes.Reader(b).varint(), Hex.bytes("80"));
    }
}
