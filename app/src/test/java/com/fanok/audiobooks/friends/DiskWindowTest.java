package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.region.Region;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

/** The window's pure rules: where Yandex may be used, when it is read, where a download may go. */
public class DiskWindowTest {

    private static final long MINUTE = 60_000;

    @Test
    public void yandexIsUsedOnlyWhereNothingSaysUkraine() {
        for (Region r : new Region[] {Region.RUSSIA, Region.WEST, Region.OTHER}) {
            assertTrue(DiskWindow.allowed(r, "", ""));
            assertTrue(DiskWindow.allowed(r, null, null)); // an unknown country is no reason by itself
            assertTrue(DiskWindow.allowed(r, "ru", "kz"));
        }
        assertFalse(DiskWindow.allowed(null, "ru", "ru")); // the region not known yet
        assertFalse(DiskWindow.allowed(Region.UKRAINE, "ru", "ru"));
        assertFalse(DiskWindow.allowed(Region.RUSSIA, "ua", ""));
        assertFalse(DiskWindow.allowed(Region.RUSSIA, "", "UA"));
        assertFalse(DiskWindow.allowed(Region.WEST, "de", " ua "));
    }

    @Test
    public void readOnceTheRelayFailedAndNotAgainWithinFiveMinutes() {
        long now = 3_600_000;
        assertTrue(Rhythm.due(now, 0, DiskWindow.EVERY_MS)); // the relay failed: read
        assertFalse(Rhythm.due(now + 4 * MINUTE, now, DiskWindow.EVERY_MS)); // failed again soon after: not again
        assertTrue(Rhythm.due(now + 5 * MINUTE, now, DiskWindow.EVERY_MS));
    }

    @Test
    public void anEmptyListingOrFailedDownloadsLeaveTheDhtItsTurn() {
        long now = 3_600_000;
        assertFalse(DiskWindow.useful(Collections.<DiskWindow.Fate>emptyList())); // an empty listing
        assertFalse(DiskWindow.useful(Arrays.asList(DiskWindow.Fate.MISSING, DiskWindow.Fate.FAILED)));
        assertTrue(DhtClient.readDue(false, true, now, 0)); // so the DHT is read
        assertTrue(DiskWindow.useful(Arrays.asList(DiskWindow.Fate.FAILED, DiskWindow.Fate.UNCHANGED)));
        assertFalse(DhtClient.readDue(true, true, now, now - 5 * MINUTE)); // a window that helped: every 30 minutes
    }

    /** An unchanged mirror file is no inbox: when my p-shard failed, the DHT still has its turn for my messages. */
    @Test
    public void aFailedInboxShardLeavesTheDhtItsTurnThoughTheWindowHelped() {
        long now = 3_600_000;
        boolean useful = DiskWindow.useful(Arrays.asList(DiskWindow.Fate.UNCHANGED, DiskWindow.Fate.UNCHANGED,
                DiskWindow.Fate.FAILED)); // base.bin, now.bin unchanged; p*.bin failed
        assertTrue(useful);
        assertFalse(DiskWindow.inbox(DiskWindow.Fate.FAILED));
        assertFalse(DiskWindow.enough(useful, DiskWindow.inbox(DiskWindow.Fate.FAILED)));
        assertTrue(DhtClient.readDue(DiskWindow.enough(useful, false), true, now, 0)); // the DHT is read
        for (DiskWindow.Fate f : new DiskWindow.Fate[] {DiskWindow.Fate.APPLIED, DiskWindow.Fate.UNCHANGED,
                DiskWindow.Fate.MISSING}) {
            assertTrue(DiskWindow.enough(useful, DiskWindow.inbox(f))); // read, the same, or nothing for me there
        }
    }

    @Test
    public void eachReadsItsShardByTheFirstDigit() {
        assertEquals("pa.bin", DiskWindow.shard('p', new byte[] {(byte) 0xa1, (byte) 0xb2, 0, 0, 0, 0}));
        assertEquals("l0.bin", DiskWindow.shard('l', new byte[] {0x0f, 0, 0, 0, 0, 0}));
        assertEquals("cf.bin", DiskWindow.shard('c', new byte[] {(byte) 0xff, 0, 0, 0, 0, 0}));
    }

    @Test
    public void aRunHasFortySecondsByOneClockAndAFileTwenty() {
        long start = 1_000_000;
        long deadline = start + DiskWindow.RUN_MS;
        assertEquals(start + DiskWindow.FILE_MS, DiskWindow.fileEnd(deadline, start));
        assertEquals(deadline, DiskWindow.fileEnd(deadline, deadline - 5_000)); // the run's end comes first
        long fileEnd = DiskWindow.fileEnd(deadline, start);
        assertEquals(12_000, DiskWindow.left(fileEnd, start + 8_000)); // a redirect or retry: what is left of it
        assertTrue(DiskWindow.left(deadline, deadline) <= 0); // stop: the next run goes on
    }

    @Test
    public void aShardIsReadOncePerVersion() {
        assertTrue(DiskWindow.wanted("m1", true, null));
        assertFalse(DiskWindow.wanted("m1", false, null)); // applied at this MD5: a new ref is a plain miss
        assertFalse(DiskWindow.wanted("m1", true, "m1")); // refused at this MD5
        assertTrue(DiskWindow.wanted("m2", true, "m1")); // it changed

        byte[] body = "not a window file".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String md5 = com.fanok.audiobooks.friends.core.Window.md5(body);
        assertTrue(DiskWindow.malformed(body, md5)); // what the listing named, and it does not parse: refused
        assertTrue(DiskWindow.malformed(body, md5.toUpperCase(java.util.Locale.ROOT)));
        assertFalse(DiskWindow.malformed(body, "0123456789abcdef0123456789abcdef")); // cut or changed: read again
    }

    @Test
    public void downloadsGoOnlyToYandex() {
        assertTrue(DiskWindow.yandex("downloader.disk.yandex.ru"));
        assertTrue(DiskWindow.yandex("S123VLA.storage.YANDEX.net"));
        assertTrue(DiskWindow.yandex("cloud-api.yandex.com"));
        assertTrue(DiskWindow.yandex("x.storage.yandexcloud.net"));
        assertFalse(DiskWindow.yandex("yandex.ru")); // the bare domain is not a download host
        assertFalse(DiskWindow.yandex("evilyandex.ru"));
        assertFalse(DiskWindow.yandex("yandex.ru.example.org"));
        assertFalse(DiskWindow.yandex("disk.yandex.org"));
        assertFalse(DiskWindow.yandex(null));
        assertTrue(DiskWindow.yandex("downloader.disk.yandex.ru.")); // a fully qualified name
        assertTrue(DiskWindow.yandex("Cloud-API.Yandex.NET"));
        assertTrue(DiskWindow.yandex("x.yadi.sk"));
        assertTrue(Routes.yandex("yadi.sk", true)); // a door or folder there is Yandex, gated as it is
        assertTrue(Routes.yandex("YADI.SK.", true));
    }
}
