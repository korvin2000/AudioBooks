package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/**
 * Cross-vectors from implementations other than this one. They were produced once by a Python script: HKDF over the
 * standard hmac module, X25519 and ChaCha20 written out and checked against RFC 5869 A.1, RFC 7748 5.2/6.1 and RFC
 * 8439 A.1/2.4.2; Ed25519, objects and requests by C:/work2000/p2p/relay/tr1.py; answers by its reference node
 * (relay/ref_relay.py, class Relay, in process). Masters: A = bytes 00…1f (the ANDROID.md 3.11 seed), B = 20…3f.
 */
public class CrossTest {

    private static final Keys A = new Keys(Hex.range(0, 32));
    private static final Keys B = new Keys(Hex.range(32, 64));

    static final String A_PK = "1f422781e47382cf05d975832af8cb5be3595a6dfb0615dfe705c2d2ee8028c4";
    static final String A_XPK = "71a151a0d1adc7ff7d4c09cfdeaf9605642218602cd5f9b5e7c02335720beb4e";
    static final String A_GROUP = "dfac1c1f5de9be80d112fc25e2ebeef0c0d45eced83d6084d9ae206a3eb73d2c";
    static final String B_PK = "3fbde1de071e8c583ca40ba05981ff87aa4bbc72ae0384d8f3cb7031c9bd6bf6";
    static final String B_XPK = "d45181a0326695cdc64ccd104246a40f43ed6901691271fd011a848e6b000316";
    static final String PAIR_AB = "5e074794af3593b8bab04e9fa25639696cf505813c4e5ea431bcacc8caf4b107";
    static final String PAIR_BA = "53f049130da8f0eee0644591ad6be3655a6d73e1ad9de6776714640214f80266";
    static final String STATUS_PLAIN = "561122334455668000030104deadbeef";
    static final String STATUS_BODY = "010102030438bb24a41d77ea0e98aeb73a1facf0ba";
    static final String STATUS_A = "017c1f34cb1f55d5e8ad1d15010102030438bb24a41d77ea0e98aeb73a1facf0ba335e9911239370f1"
            + "b9a7597123656e9697c2619f8e9ea02ffac2ce100f09e80c676474b4fb0f08f21fdbc577d2b94845c5365d7753b68ffe69e0"
            + "6f41e7270f05";
    static final String LINK_AB = "8001bd1f34cb1f55d506984b0267a831e9ad1d3700a0a1a2a3e5254457186984171b6e11208e8517c4"
            + "09cbf1e8c014d27dec85b089e677ee5b39cf5cf5490624bf5785a3c964986a111bafbdc383516cd55ae3286a9d5b1d2f8df3"
            + "0c31a12b62394c6fc50d4e73c2e77499d2373389f76cfdddaed3a99a52a7fd44cbff6b263acc5a88a74ecc2623b1b204";
    static final String LINK_BA = "8001bd984b0267a831061f34cb1f55d5eaad1d2b00b0b1b2b32d0ff9ca3e4d0f2708e8ea8f223d6119"
            + "259d894bf709b4bed0014656b89ff2ac4a04274a935cbc3eecf8b21daee223015a9f4b72fc046657e18d6433337af206300c"
            + "bb38612e403dbc753bf655b1e9d269640c8237c70a848ae9ed0ff69cedcbfa016ee4c205";
    static final String IDENT_A = "003c1f34cb1f55d5e8ad1d531f422781e47382cf05d975832af8cb5be3595a6dfb0615dfe705c2d2ee"
            + "8028c471a151a0d1adc7ff7d4c09cfdeaf9605642218602cd5f9b5e7c02335720beb4e00000ad090d0bbd0b8d181d0b00504"
            + "000000743c9ed4eaab4c77e4ef3882b497b1b11526fd74683c601bbdab83230eb01f44b191c6dfb7d0636f84ddba6cc538cf"
            + "a74eac10097dfab2296e1c9f663da4bece0a";
    static final String IDENT_B = "003c984b0267a831e8ad1d533fbde1de071e8c583ca40ba05981ff87aa4bbc72ae0384d8f3cb7031c9"
            + "bd6bf6d45181a0326695cdc64ccd104246a40f43ed6901691271fd011a848e6b00031600000ad091d0bed180d0b8d1810504"
            + "000000797795c3a69a6f0613a2c01447c623062147e3fb560e3dd7bba04c766b0eec43e8018d7fe57d2940ad78e2931a3340"
            + "c39e7f7ea4802b8ea6a3d9be86091a9f7405";
    static final String STATUS_C = "017c03396219237fe8ad1d0f010506070800000000000000000000b889b1b2d2a836e136fae31766cf"
            + "ce78a2123f7d09d0c4ab40fdbed468d6a2d840a870ef89e040f1cbf80ab63911c4646b01534a8c45a6862fa70f9da650110b";
    static final String SYNC_REQ = "5401045452503102017c1f34cb1f55d5e8ad1d15010102030438bb24a41d77ea0e98aeb73a1facf0ba"
            + "335e9911239370f1b9a7597123656e9697c2619f8e9ea02ffac2ce100f09e80c676474b4fb0f08f21fdbc577d2b94845c536"
            + "5d7753b68ffe69e06f41e7270f05017c03396219237fe8ad1d0f010506070800000000000000000000b889b1b2d2a836e136"
            + "fae31766cfce78a2123f7d09d0c4ab40fdbed468d6a2d840a870ef89e040f1cbf80ab63911c4646b01534a8c45a6862fa70f"
            + "9da650110b03001f34cb1f55d500011f34cb1f55d5000200000000000000";
    static final String SYNC_RESP = "0c8d92768012aac86b0fd04b00010004040403003c1f34cb1f55d5e8ad1d531f422781e47382cf05"
            + "d975832af8cb5be3595a6dfb0615dfe705c2d2ee8028c471a151a0d1adc7ff7d4c09cfdeaf9605642218602cd5f9b5e7c023"
            + "35720beb4e00000ad090d0bbd0b8d181d0b00504000000743c9ed4eaab4c77e4ef3882b497b1b11526fd74683c601bbdab83"
            + "230eb01f44b191c6dfb7d0636f84ddba6cc538cfa74eac10097dfab2296e1c9f663da4bece0a003c984b0267a831e8ad1d53"
            + "3fbde1de071e8c583ca40ba05981ff87aa4bbc72ae0384d8f3cb7031c9bd6bf6d45181a0326695cdc64ccd104246a40f43ed"
            + "6901691271fd011a848e6b00031600000ad091d0bed180d0b8d1810504000000797795c3a69a6f0613a2c01447c623062147"
            + "e3fb560e3dd7bba04c766b0eec43e8018d7fe57d2940ad78e2931a3340c39e7f7ea4802b8ea6a3d9be86091a9f74058001bd"
            + "984b0267a831061f34cb1f55d5eaad1d2b00b0b1b2b32d0ff9ca3e4d0f2708e8ea8f223d6119259d894bf709b4bed0014656"
            + "b89ff2ac4a04274a935cbc3eecf8b21daee223015a9f4b72fc046657e18d6433337af206300cbb38612e403dbc753bf655b1"
            + "e9d269640c8237c70a848ae9ed0ff69cedcbfa016ee4c2050103396219237f";
    static final String FIND_ID_REQ = "5401065452503100021f34";
    static final String FIND_NICK_REQ = "540106545250310106d090d09bd098";
    static final String FIND_RESP = "0c8d92768012aac86b0fd04b01003c1f34cb1f55d5e8ad1d531f422781e47382cf05d975832af8cb"
            + "5be3595a6dfb0615dfe705c2d2ee8028c471a151a0d1adc7ff7d4c09cfdeaf9605642218602cd5f9b5e7c02335720beb4e00"
            + "000ad090d0bbd0b8d181d0b00504000000743c9ed4eaab4c77e4ef3882b497b1b11526fd74683c601bbdab83230eb01f44b1"
            + "91c6dfb7d0636f84ddba6cc538cfa74eac10097dfab2296e1c9f663da4bece0a";
    static final String CARD1 = "001a68747470733a2f2f6578616d706c652e6f72672f626f6f6b2f3110d09dd0b0d0b7d0b2d0b0d0bdd0"
            + "b8d0b50ad090d0b2d182d0bed180";
    static final String CARD2 = "001a68747470733a2f2f6578616d706c652e6f72672f626f6f6b2f32055469746c65";
    static final String CARDS_REQ = "540105545250310202d12a151dee5f0a0b0c0d0e0f0238001a68747470733a2f2f6578616d706c65"
            + "2e6f72672f626f6f6b2f3110d09dd0b0d0b7d0b2d0b0d0bdd0b8d0b50ad090d0b2d182d0bed18022001a68747470733a2f2f"
            + "6578616d706c652e6f72672f626f6f6b2f32055469746c65";
    static final String CARDS_RESP = "0c8d92768012aac86b0fd04b00020138001a68747470733a2f2f6578616d706c652e6f72672f626f"
            + "6f6b2f3110d09dd0b0d0b7d0b2d0b0d0bdd0b8d0b50ad090d0b2d182d0bed180010a0b0c0d0e0f";
    static final String CARDS_Z_PAYLOAD = "0c34413d18405087e96bbe6aa093ce21ccb378d20bbcdcdcc5471913b18892dd8820479ae1"
            + "739775db26e700680e7c43c78b7952c070f7fff277afac6d7d4a1547ba88d838087e6c5e00";
    static final String CARDS_Z_RESP = "0c8d92768012aac86b0fd04b01cdd53d0ac24010c5f14d9f1368b3277037df89b7b1885a280926"
            + "85650e61e509ac4410c1422ded84f10a9e442ff05e3b76037f78f0ab260c9f81192dfbbeeda6ced5dbd9ba5dd59366b3705d"
            + "33ef9d3f04b297bb5ce52c27fb3b1e7293cb7bb0de7e869dfda7461d1172446457a751478c1c31d9d569d49120474276751a"
            + "75a4c891925d9d461d1972646457a751478e1c39d9d569d45120474176751a7594c851925d9d461d1572546457a7bd0233c6"
            + "7fd01fd123641f5631724e0439f4d1ea45f305";
    static final String INFO_OLD = "01020304050607086b0cc90001032ae103021568747470733a2f2f646f6f722e6578616d706c652f1f"
            + "796469736b3a68747470733a2f2f796164692e736b2f642f6578616d706c6506742e6d652f78";
    static final String INFO_NEW = "01020304050607086b0cc90009032ae103021568747470733a2f2f646f6f722e6578616d706c652f1f"
            + "796469736b3a68747470733a2f2f796164692e736b2f642f6578616d706c6506742e6d652f78ac02";
    static final String INFO_REF = "0c8d92768012aac86b0fd04b09020404000001";

    private static Identity identity(Keys k) {
        return new Identity(k.pk, k.xpk, 0, "", Collections.<Field>emptyList());
    }

    private static TrObject object(String hex) throws TrException {
        return TrObject.parse(Hex.bytes(hex));
    }

    @Test
    public void keysFromTheMasterSecret() {
        assertEquals(A_PK, Hex.of(A.pk));
        assertEquals(A_XPK, Hex.of(A.xpk));
        assertEquals(A_GROUP, Hex.of(A.group(1)));
        assertEquals(B_PK, Hex.of(B.pk));
        assertEquals(B_XPK, Hex.of(B.xpk));
        assertEquals(66524, A.codeSecret(0));
        assertEquals(155089, B.codeSecret(0));
    }

    @Test
    public void pairKeysAgreeAndDifferByDirection() throws TrException {
        assertEquals(PAIR_AB, Hex.of(A.pairTo(B.pk, B.xpk)));
        assertEquals(PAIR_AB, Hex.of(B.pairFrom(A.pk, A.xpk)));
        assertEquals(PAIR_BA, Hex.of(B.pairTo(A.pk, A.xpk)));
        assertEquals(PAIR_BA, Hex.of(A.pairFrom(B.pk, B.xpk)));
        assertNotEquals(PAIR_AB, PAIR_BA);
    }

    @Test
    public void statusSealedWithTheGroupKey() throws TrException {
        byte[] salt = Hex.bytes("01020304");
        assertEquals(STATUS_BODY, Hex.of(Cipher.seal(A.group(1), 1, salt, 481000, Hex.bytes(STATUS_PLAIN))));
        Status s = Status.decode(Hex.bytes(STATUS_PLAIN));
        assertEquals(Status.PLAYING, s.state);
        assertEquals(5, s.speed);
        assertFalse(s.left);
        assertEquals("112233445566", Hex.of(s.book));
        assertEquals(0x8000, s.pos);
        assertEquals(3, s.dt);
        assertEquals("deadbeef", Hex.of(Field.find(s.fields, Status.INSTALL)));
        TrObject o = s.seal(A, 481000, salt);
        assertEquals(STATUS_A, Hex.of(o.raw));
        assertArrayEquals(Hex.bytes(STATUS_PLAIN), Status.open(o, 1, A.group(1)).encode());
    }

    @Test
    public void linkSealedWithThePairKey() throws TrException {
        Link link = new Link(1, A.group(1), B.codeSecret(0), "Привет");
        TrObject o = link.seal(A, identity(B), 481001, Hex.bytes("a0a1a2a3"));
        assertEquals(LINK_AB, Hex.of(o.raw));
        Link back = Link.open(TrObject.parse(o.raw), B, identity(A));
        assertTrue(back.yes);
        assertEquals(1, back.epoch);
        assertArrayEquals(A.group(1), back.group);
        assertEquals(B.codeSecret(0), back.code);
        assertEquals("Привет", back.greeting);
    }

    @Test
    public void addCode() throws TrException {
        AddCode code = AddCode.of(A.pk, A.codeSecret(0));
        assertEquals("3WTC-20YW", code.toString());
        AddCode typed = AddCode.parse("3wtc20yw");
        assertEquals(code.tag, typed.tag);
        assertEquals(code.secret, typed.secret);
        assertTrue(typed.matches(A.pk));
        assertFalse(typed.matches(B.pk));
        assertEquals(Hex.of(Arrays.copyOf(A.shortId, 2)), Hex.of(typed.prefix()));
    }

    @Test
    public void syncRequest() throws TrException {
        List<Wire.Sub> subs = Arrays.asList(new Wire.Sub(Wire.Sub.OWNER, A.shortId, 0),
                new Wire.Sub(Wire.Sub.INBOX, A.shortId, 0), new Wire.Sub(Wire.Sub.ALL, null, 0));
        assertEquals(SYNC_REQ, Hex.of(Wire.sync(Arrays.asList(object(STATUS_A), object(STATUS_C)), subs)));
    }

    @Test
    public void syncAnswerCarriesTheInboxAfterItsSender() throws TrException {
        Wire.Synced r = Wire.parseSync(Hex.bytes(SYNC_RESP), 3);
        assertEquals("0c8d92768012aac8", Hex.of(r.relay));
        assertEquals(0x6b0fd04bL, r.time);
        assertEquals(1, r.accepted);
        assertFalse(r.more);
        assertEquals(Arrays.asList(4L, 4L, 4L), r.cursors);
        assertEquals(Arrays.asList(object(IDENT_A), object(IDENT_B), object(LINK_BA)), r.objects);
        assertEquals(Collections.singletonList("03396219237f"), Hex.of(r.wanted));
        Identity a = Identity.of(r.objects.get(0));
        Identity b = Identity.of(r.objects.get(1));
        assertEquals("Алиса", a.nick);
        assertEquals("Борис", b.nick);
        assertTrue(a.proven(8));
        Link link = Link.open(r.objects.get(2), A, b);
        assertArrayEquals(B.group(1), link.group);
        assertEquals(A.codeSecret(0), link.code);
        assertEquals("", link.greeting);
    }

    @Test
    public void find() throws TrException {
        assertEquals(FIND_ID_REQ, Hex.of(Wire.find(Wire.BY_ID, AddCode.of(A.pk, 0).prefix())));
        assertEquals(FIND_NICK_REQ, Hex.of(Wire.find(Wire.BY_NICK, Bytes.utf8("АЛИ"))));
        assertEquals(Collections.singletonList(object(IDENT_A)), Wire.parseFind(Hex.bytes(FIND_RESP)).objects);
    }

    @Test
    public void cardsRaw() throws TrException {
        byte[] ref1 = Hex.bytes("d12a151dee5f");
        byte[] nowhere = Hex.bytes("0a0b0c0d0e0f");
        assertEquals(CARDS_REQ, Hex.of(Wire.cards(Wire.BODIES, Arrays.asList(ref1, nowhere),
                Arrays.asList(Hex.bytes(CARD1), Hex.bytes(CARD2)))));
        Wire.Cards r = Wire.parseCards(Hex.bytes(CARDS_RESP), 2);
        assertEquals(0, r.mode);
        assertEquals(2, r.done);
        assertEquals(Collections.singletonList(CARD1), Hex.of(r.cards));
        assertEquals(Collections.singletonList("0a0b0c0d0e0f"), Hex.of(r.missing));
    }

    /** DEFLATE output is not canonical: requests are compared once inflated, answers by what they carry. */
    @Test
    public void cardsDeflated() throws TrException {
        List<byte[]> cards = new ArrayList<>();
        List<byte[]> refs = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            StringBuilder title = new StringBuilder();
            for (int j = 0; j < 6; j++) {
                title.append("Книга номер ").append(i).append(" — ");
            }
            byte[] url = Bytes.utf8("https://example.org/soft/" + i);
            cards.add(new Bytes.Writer().u8(0).chunk(url).chunk(Bytes.utf8(title.toString())).toByteArray());
            refs.add(Arrays.copyOf(Bytes.sha256(new byte[] {0}, url), 6));
        }
        int mode = Wire.DEFLATED | Wire.BODIES | Wire.MAY_DEFLATE;
        byte[] request = Wire.cards(mode, refs, Collections.<byte[]>emptyList());
        assertEquals("54010554525031" + "07", Hex.of(Arrays.copyOf(request, 8)));
        assertEquals(CARDS_Z_PAYLOAD, Hex.of(Wire.inflate(Arrays.copyOfRange(request, 8, request.length))));
        Wire.Cards r = Wire.parseCards(Hex.bytes(CARDS_Z_RESP), 12);
        assertEquals(Wire.DEFLATED, r.mode);
        assertEquals(12, r.done);
        assertEquals(Hex.of(cards), Hex.of(r.cards));
        assertTrue(r.missing.isEmpty());
    }

    @Test
    public void info() throws TrException {
        Wire.Info now = Wire.parseInfo(Hex.bytes(INFO_NEW));
        assertEquals("0102030405060708", Hex.of(now.relay));
        assertEquals(1796000000L, now.time);
        assertEquals(0x09, now.caps);
        assertEquals(3, now.owners);
        assertEquals(42, now.objects);
        assertEquals(481, now.seq);
        assertEquals(Arrays.asList("https://door.example/", "ydisk:https://yadi.sk/d/example"), now.doors);
        assertEquals("t.me/x", now.contact);
        assertEquals(300, now.online);
        Wire.Info old = Wire.parseInfo(Hex.bytes(INFO_OLD));
        assertEquals(0x01, old.caps);
        assertEquals(-1, old.online);
        Wire.Info ref = Wire.parseInfo(Hex.bytes(INFO_REF));
        assertEquals(Wire.CAPS_EXT, ref.caps & Wire.CAPS_EXT);
        assertTrue(ref.doors.isEmpty());
        assertEquals(1, ref.online);
    }
}
