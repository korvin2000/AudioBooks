package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/** The project's signed list of entries: read as relay/manifest.py writes it, and only under the pinned key. */
public class ManifestTest {

    /** The owner's tool's body (relay/manifest.py): the node, the door, the window's folder. */
    static final String BODY = "0103012c68747470733a2f2f7777772e6162632d677569746172732e636f6d2f646174612f72656c61792f74"
            + "2e706870011d68747470733a2f2f74726f70612d73796e632e70616765732e6465762f022068747470733a2f2f796164692e736b2f64"
            + "2f764f3433386b577a783471565751";
    /** That body signed by tr1.make_object(bytes(range(32, 64)), 7, 0x3C, 481100, body), and the seed's key. */
    static final String PY_OBJECT = "073c24f6ed6acbfeccae1d710103012c68747470733a2f2f7777772e6162632d677569746172732e636f"
            + "6d2f646174612f72656c61792f742e706870011d68747470733a2f2f74726f70612d73796e632e70616765732e6465762f02206874"
            + "7470733a2f2f796164692e736b2f642f764f3433386b577a7834715657517b769d51d73e93676bd8d7643a81913e47da303bff6e72"
            + "edd0422272d7e1c7628faa8567287f0e703fe8332abeb054538ca8e41b2a346eb62ab359851d9a0c0c";
    static final String PY_PROJECT_PK = "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7";

    private final Keys project = new Keys(new byte[32], Hex.range(32, 64), new byte[32]);
    private final FakeRelay relay = new FakeRelay();

    private static List<String> texts(List<Manifest.Entry> entries) {
        List<String> out = new ArrayList<>();
        for (Manifest.Entry e : entries) {
            out.add(e.kind + " " + e.text);
        }
        return out;
    }

    private TrObject manifest(Keys k, long ver, Manifest.Entry... entries) throws TrException {
        return TrObject.sign(k, Manifest.TYPE, Manifest.FLAGS, Bytes.NONE, ver, Fixtures.body(entries));
    }

    private static void window(SyncTest.Phone p, TrObject... objects) {
        byte[] file = Fixtures.objects(new byte[8], 1, Arrays.asList(objects));
        assertTrue(p.sync.window("base.bin", file, Window.md5(file)));
    }

    @Test
    public void theToolsVector() throws Exception {
        List<String> expected = Arrays.asList("1 https://www.abc-guitars.com/data/relay/t.php",
                "1 https://tropa-sync.pages.dev/", "2 https://yadi.sk/d/vO438kWzx4qVWQ");
        assertEquals(expected, texts(Manifest.parse(Hex.bytes(BODY))));
        assertEquals(BODY, Hex.of(Fixtures.body(Manifest.parse(Hex.bytes(BODY)))));
        assertTrue(Manifest.valid(TrObject.parse(Hex.bytes(PY_OBJECT))));
        assertEquals(PY_PROJECT_PK, Hex.of(project.pk));
        TrObject o = TrObject.parse(Hex.bytes(PY_OBJECT));
        assertEquals(Manifest.TYPE, o.type);
        assertTrue(o.signedBy(project.pk));

        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        a.sync.project(project.pk);
        window(a, o);
        assertEquals(expected, texts(Manifest.entries(a.local, project.pk)));
    }

    @Test
    public void foldersAreYandexDiskPublicLinksAndHostsCompareNormalised() {
        assertEquals("disk.yandex.ru", Manifest.host("Disk.Yandex.RU."));
        assertTrue(Manifest.folder("https://yadi.sk/d/vO438kWzx4qVWQ"));
        assertTrue(Manifest.folder("https://YADI.SK./i/a_b-9"));
        assertTrue(Manifest.folder("https://disk.yandex.com/d/x/"));
        for (String bad : new String[] {"http://yadi.sk/d/x", "https://yadi.sk/d/x?y=1", "https://yadi.sk/d/",
                "https://yadi.sk.evil.example/d/x", "https://yadi.sk:8443/d/x", "https://u@yadi.sk/d/x",
                "https://yadi.sk/client/disk", "ydisk:https://yadi.sk/d/x"}) {
            assertFalse(bad, Manifest.folder(bad));
        }
        assertTrue(Manifest.door("https://Door.Example./t"));
        assertFalse(Manifest.door("https://[::1]/"));
    }

    @Test
    public void unknownKindsArePassedOverAndSixteenEntriesAreTheMost() throws Exception {
        List<Manifest.Entry> many = new ArrayList<>();
        many.add(new Manifest.Entry(3, "a kind of tomorrow"));
        for (int i = 0; i < 15; i++) {
            many.add(new Manifest.Entry(Manifest.DOOR, "https://d" + i + ".example/"));
        }
        List<Manifest.Entry> read = Manifest.parse(Fixtures.body(many));
        assertEquals(15, read.size());
        assertEquals("1 https://d0.example/", texts(read).get(0));
        many.add(new Manifest.Entry(Manifest.DOOR, "https://d16.example/"));
        StringBuilder long201 = new StringBuilder("https://door.example/");
        while (long201.length() < 201) {
            long201.append('x');
        }
        for (byte[] bad : new byte[][] {Fixtures.body(many), Fixtures.body(new Manifest.Entry(Manifest.DOOR,
                long201.toString()))}) {
            try {
                Manifest.parse(bad);
                fail("over the bounds");
            } catch (TrException expected) {
                // refused whole
            }
        }
        for (String bad : new String[] {"", "02", "0101", "010101", "01010102c328", BODY + "00"}) {
            try {
                Manifest.parse(Hex.bytes(bad));
                fail("not a manifest: " + bad);
            } catch (TrException expected) {
                // refused whole
            }
        }
    }

    @Test
    public void onlyThePinnedKeysNewestCounts() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        a.sync.project(project.pk);
        relay.inject(manifest(project, 481200, new Manifest.Entry(Manifest.DOOR, "https://door.example/")),
                project.pk);
        a.sync.round(relay, false); // through the global subscription
        assertEquals(Collections.singletonList("1 https://door.example/"),
                texts(Manifest.entries(a.local, project.pk)));

        window(a, manifest(project, 481150, new Manifest.Entry(Manifest.DOOR, "https://older.example/")));
        Keys other = new Keys(FakeRelay.random(32));
        byte[] forged = manifest(other, 481300, new Manifest.Entry(Manifest.DOOR, "https://evil.example/")).raw;
        System.arraycopy(project.shortId, 0, forged, 2, 6); // claims the project's ShortID, signed by another
        window(a, TrObject.parse(forged), manifest(other, 481301, new Manifest.Entry(Manifest.DOOR,
                "https://evil.example/")));
        assertEquals(Collections.singletonList("1 https://door.example/"),
                texts(Manifest.entries(a.local, project.pk)));

        // a newer one of the project's, but with an entry that is no door: ignored, the one held stays
        for (Manifest.Entry bad : new Manifest.Entry[] {new Manifest.Entry(Manifest.DOOR, "http://plain.example/"),
                new Manifest.Entry(Manifest.DOOR, "https://1.2.3.4/"), new Manifest.Entry(Manifest.DOOR,
                "https://door.example:8443/"), new Manifest.Entry(Manifest.DOOR, "https://u@door.example/"),
                new Manifest.Entry(Manifest.WINDOW, "https://evil.example/d/x")}) {
            window(a, manifest(project, 481400, new Manifest.Entry(Manifest.DOOR, "https://new.example/"), bad));
        }
        window(a, TrObject.sign(project, Manifest.TYPE, 0x3D, Hex.bytes("01"), 481401,
                Fixtures.body(new Manifest.Entry(Manifest.DOOR, "https://keyed.example/")))); // flags, a key
        assertEquals(Collections.singletonList("1 https://door.example/"),
                texts(Manifest.entries(a.local, project.pk)));
        window(a, manifest(project, 481500, new Manifest.Entry(Manifest.DOOR, "https://new.example./"),
                new Manifest.Entry(Manifest.WINDOW, "https://disk.yandex.ru/d/AbC-9_x")));
        assertEquals(Arrays.asList("1 https://new.example./", "2 https://disk.yandex.ru/d/AbC-9_x"),
                texts(Manifest.entries(a.local, project.pk)));

        SyncTest.Phone b = new SyncTest.Phone("Борис");
        b.sync.project(new byte[32]); // the placeholder: inactive
        window(b, TrObject.parse(Hex.bytes(PY_OBJECT)));
        assertTrue(Manifest.entries(b.local, project.pk).isEmpty());
        assertTrue(Manifest.entries(b.local, null).isEmpty());
    }

    private boolean asked(int kind, byte[] sid) {
        for (Wire.Sub s : relay.asked.get(relay.asked.size() - 1)) {
            if (s.kind == kind && Arrays.equals(s.sid, sid)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void aMeteredRoundAsksForTheProjectByItsShortId() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        a.sync.project(project.pk);
        a.sync.round(relay, false);
        a.sync.round(relay, false);
        assertTrue(asked(Wire.Sub.ALL, new byte[6]));
        assertFalse(asked(Wire.Sub.OWNER, project.shortId));
        a.sync.round(relay, true);
        assertFalse(asked(Wire.Sub.ALL, new byte[6]));
        assertTrue(asked(Wire.Sub.OWNER, project.shortId));
    }

    @Test
    public void myDhtRecordCarriesItWhenThereIsRoom() throws Exception {
        MemoryLocal local = new MemoryLocal();
        Keys me = new Keys(FakeRelay.random(32));
        TrObject status = TrObject.sign(me, Status.TYPE, Status.FLAGS, Bytes.NONE, 100, new byte[20]);
        local.object(status.stream(me.pk), me.pk, status, true);
        TrObject m = TrObject.parse(Hex.bytes(PY_OBJECT));
        local.object(m.stream(project.pk), project.pk, m, true);
        List<TrObject> inside = Dht.objects(Dht.record(local, me, project.pk, null));
        assertEquals(2, inside.size());
        assertEquals(PY_OBJECT, Hex.of(inside.get(1).raw));
        assertEquals(1, Dht.objects(Dht.record(local, me, null, null)).size());
    }
}
