package com.fanok.audiobooks.download;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class DownloadIdsTest {

    private static final String BOOK = "https://baza-knig.top/books/123-master/";

    @Test
    public void queryAddressedChaptersOfOneBookGetDistinctIds() {
        List<DownloadIds.Entry> e = DownloadIds.forBook(BOOK, Arrays.asList(
                "https://baza-knig.top/get.php?file=3", "https://baza-knig.top/get.php?file=4"), new int[]{2, 3});

        assertNotEquals(e.get(0).id, e.get(1).id);
        assertEquals("v1/baza-knig.top/books/123-master/chapter/2", e.get(0).id);
        assertEquals(e.get(0).id, e.get(0).cacheKey);
        // The legacy ids collide, which is why they are only a fallback for old downloads.
        assertEquals(e.get(0).legacyId, e.get(1).legacyId);
        assertTrue(e.get(0).legacyShared);
    }

    /** golosknig plays one MP3 of the whole book cut by time bounds: the file downloads once, whatever its query. */
    @Test
    public void chaptersOfOneFileShareItsDownloadWhereTheSiteSaysSo() {
        String book = "https://golosknig.com/yacheyka-21-hellstrem-roslund";
        String mp3 = "https://r1.akniga.club/s/b/92055/yacheyka-21.mp3?res=a&expires=2051222400";
        List<DownloadIds.Entry> e = DownloadIds.forBook(book,
                Arrays.asList(mp3, mp3, mp3.replace("res=a", "res=b")), new int[]{0, 1, 2});

        String id = "v1/golosknig.com/yacheyka-21-hellstrem-roslund/stream/r1.akniga.club/s/b/92055/yacheyka-21.mp3";
        for (DownloadIds.Entry entry : e) {
            assertEquals(id, entry.id);
            assertEquals("progressive: its own cache key", id, entry.cacheKey);
            assertFalse(entry.hls);
        }
        assertTrue(DownloadIds.holdsCurrent(e.get(0), mp3, mp3.replace("res=a", "res=c")));
        assertFalse(DownloadIds.holdsCurrent(e.get(0), mp3, "https://r1.akniga.club/s/b/1/other.mp3"));
        // one row alone, or a book of one chapter, names the same download
        assertEquals(id, DownloadIds.forBook(book, Collections.singletonList(mp3), new int[]{5}).get(0).id);
        // a re-uploaded file is another download
        assertEquals(id + "?v=2", DownloadIds.forBook(book, Collections.singletonList(mp3 + "&v=2"), null).get(0).id);
        // any other site keeps a download per chapter
        String akniga = "https://akniga.org/bulgakov-master";
        assertEquals("v1/akniga.org/bulgakov-master/chapter/1",
                DownloadIds.forBook(akniga, Arrays.asList(mp3, mp3), null).get(1).id);
    }

    @Test
    public void schemeTrailingSlashAndWwwVariantsOfABookGiveOneId() {
        String id = DownloadIds.chapterId(BOOK, 0);
        for (String variant : Arrays.asList("http://baza-knig.top/books/123-master/", "https://baza-knig.top/books/123-master",
                "https://www.baza-knig.top/books/123-master//", "HTTPS://WWW.Baza-Knig.top/books/123-master#comments")) {
            assertEquals(variant, id, DownloadIds.chapterId(variant, 0));
        }
        assertNotEquals(id, DownloadIds.chapterId("https://baza-knig.top/books/1234-master/", 0));
    }

    @Test
    public void movedHostGivesTheSameIdAsTheCurrentHost() {
        assertEquals(DownloadIds.chapterId(BOOK, 5), DownloadIds.chapterId("https://baza-knig.ink/books/123-master/", 5));
        assertTrue(DownloadIds.belongsTo(DownloadIds.chapterId(BOOK, 5), "http://www.baza-knig.ink/books/123-master"));
        assertFalse(DownloadIds.belongsTo(DownloadIds.chapterId(BOOK, 5), "https://baza-knig.top/books/123-maste"));
    }

    @Test
    public void hlsChaptersShareOneStreamDownloadWithoutCustomCacheKey() {
        String hls = "https://r1.akniga.club/b/111286/pl.m3u8?res=abc";
        String book = "https://akniga.org/bulgakov-master";
        List<DownloadIds.Entry> e = DownloadIds.forBook(book,
                Arrays.asList(hls, hls, "https://cdn.akniga.org/extra.mp3", hls, "https://r2.akniga.club/b/1/PL.M3U8"),
                new int[]{0, 1, 2, 3, 4});

        assertEquals("v1/akniga.org/bulgakov-master/stream/r1.akniga.club/b/111286/pl.m3u8", e.get(0).id);
        assertEquals(e.get(0).id, e.get(1).id);
        assertEquals(e.get(0).id, e.get(3).id);
        assertNull(e.get(0).cacheKey);
        assertTrue(e.get(0).hls);
        assertEquals("v1/akniga.org/bulgakov-master/chapter/2", e.get(2).id);
        assertEquals("v1/akniga.org/bulgakov-master/stream/r2.akniga.club/b/1/PL.M3U8", e.get(4).id);
        assertFalse(e.get(0).legacyShared);
    }

    @Test
    public void theBookKeyIsReadBackFromV1IdsOnly() {
        String book = "https://akniga.org/bulgakov-master";
        assertEquals(DownloadIds.bookKey(BOOK), DownloadIds.bookKeyOfId(DownloadIds.chapterId(BOOK, 12)));
        assertEquals("akniga.org/bulgakov-master",
                DownloadIds.bookKeyOfId(DownloadIds.streamId(book, "https://cdn.x/stream/b/1/chapter/2/pl.m3u8")));
        // a book path holding "/chapter/" itself: the id's own suffix is the ordinal at its end
        assertEquals("x.org/chapter/5/book", DownloadIds.bookKeyOfId(DownloadIds.chapterId("https://x.org/chapter/5/book/", 3)));
        assertNull(DownloadIds.bookKeyOfId(DownloadIds.legacyId("https://h/old.mp3")));
        assertNull(DownloadIds.bookKeyOfId("v1/akniga.org/bulgakov-master/chapter/x"));
        assertNull(DownloadIds.bookKeyOfId(null));
    }

    @Test
    public void aStreamKeepsItsIdWhenAnEarlierStreamIsDropped() {
        String book = "https://akniga.org/bulgakov-master";
        String a = "https://r1.akniga.club/b/1/a.m3u8?res=1";
        String b = "https://r1.akniga.club/b/1/b.m3u8?res=1";
        String bLater = "https://r1.akniga.club/b/1/b.m3u8?res=2";
        // [A, A, B, B] then [B, B]: syncChapters renumbers B's chapters 0 and 1, its new token changes the query.
        String before = DownloadIds.forBook(book, Arrays.asList(a, a, b, b), new int[]{0, 1, 2, 3}).get(2).id;
        List<DownloadIds.Entry> after = DownloadIds.forBook(book, Arrays.asList(bLater, bLater), new int[]{0, 1});

        assertEquals(before, after.get(0).id);
        assertNotEquals(DownloadIds.forBook(book, Arrays.asList(a), new int[]{0}).get(0).id, after.get(0).id);
        // A stream download is accepted only for a request of the same host and path.
        assertTrue(DownloadIds.holdsCurrent(after.get(0), bLater, b));
        assertFalse(DownloadIds.holdsCurrent(after.get(0), bLater, a));
    }

    /** F12: a chapter id is a position; after the list moved, the download under it is another chapter's file. */
    @Test
    public void aChapterIdHoldsNoOtherChaptersFileAfterTheListMoved() {
        String book = "https://akniga.org/bulgakov-master";
        String a = "https://cdn.akniga.org/m/01.mp3?res=1";
        String b = "https://cdn.akniga.org/m/02.mp3?res=1";
        String c = "https://cdn.akniga.org/m/03.mp3?res=1";
        List<DownloadIds.Entry> before = DownloadIds.forBook(book, Arrays.asList(a, b, c), new int[]{0, 1, 2});
        Map<String, String> stored = new java.util.HashMap<>();
        for (int i = 0; i < 3; i++) stored.put(before.get(i).id, Arrays.asList(a, b, c).get(i));

        // [A, B, C] then [B, C] (an error track dropped): B takes A's id, C takes B's; new signatures too
        String b2 = b.replace("res=1", "res=2");
        String c2 = c.replace("res=1", "res=2");
        List<DownloadIds.Entry> shifted = DownloadIds.forBook(book, Arrays.asList(b2, c2), new int[]{0, 1});
        assertEquals(before.get(0).id, shifted.get(0).id);
        assertFalse(DownloadIds.holdsCurrent(shifted.get(0), b2, a));
        assertFalse(DownloadIds.holdsCurrent(shifted.get(1), c2, b));
        assertTrue(DownloadIds.ownedIds(shifted.get(0), b2, stored).isEmpty());
        assertTrue(DownloadIds.ownedIds(shifted.get(1), c2, stored).isEmpty());

        // X inserted at the front of [A, B]: X takes A's id, A takes B's
        String x = "https://cdn.akniga.org/m/00.mp3?res=1";
        List<DownloadIds.Entry> inserted = DownloadIds.forBook(book, Arrays.asList(x, a, b), new int[]{0, 1, 2});
        assertFalse(DownloadIds.holdsCurrent(inserted.get(0), x, a));
        assertFalse(DownloadIds.holdsCurrent(inserted.get(1), a, b));

        // query-addressed files share one path: only the full address tells them apart
        List<DownloadIds.Entry> query = DownloadIds.forBook(BOOK, Arrays.asList(
                "https://baza-knig.top/get.php?file=2", "https://baza-knig.top/get.php?file=3"), new int[]{0, 1});
        assertFalse(DownloadIds.holdsCurrent(query.get(0), "https://baza-knig.top/get.php?file=2",
                "https://baza-knig.top/get.php?file=1"));
        assertTrue(DownloadIds.holdsCurrent(query.get(0), "https://baza-knig.top/get.php?file=2",
                "https://baza-knig.top/get.php?file=2"));

        // volumes repeat file names: reordered, the request is nearer the other chapter of that name
        String v1 = "https://cdn.akniga.org/m/vol1/0001.mp3";
        String v2 = "https://cdn.akniga.org/m/vol2/0001.mp3";
        List<DownloadIds.Entry> reordered = DownloadIds.forBook(book, Arrays.asList(v2, v1), new int[]{0, 1});
        assertFalse(DownloadIds.holdsCurrent(reordered.get(0), v2, v1));
        assertFalse(DownloadIds.holdsCurrent(reordered.get(1), v1, v2));
        // query-addressed files on two CDN hosts share no path, only the file name
        List<DownloadIds.Entry> hosts = DownloadIds.forBook(BOOK, Arrays.asList(
                "https://s2.h.org/get.php?file=2", "https://s1.h.org/get.php?file=3"), new int[]{0, 1});
        assertFalse(DownloadIds.holdsCurrent(hosts.get(0), "https://s2.h.org/get.php?file=2",
                "https://s1.h.org/get.php?file=1"));
    }

    /** The download a chapter made keeps holding it while its file is the same, whatever its address became. */
    @Test
    public void aChapterIdKeepsItsOwnFileUnderANewSignatureTokenOrHost() {
        List<String> fresh = Arrays.asList(signed("c001", "new"), signed("c002", "new"));
        List<DownloadIds.Entry> e = DownloadIds.forBook(BOOK, fresh, new int[]{0, 1});
        assertTrue(DownloadIds.holdsCurrent(e.get(1), fresh.get(1), fresh.get(1)));
        assertTrue("a new signature in the query", DownloadIds.holdsCurrent(e.get(1), fresh.get(1), signed("c002", "old")));
        assertTrue("the file moved to another host",
                DownloadIds.holdsCurrent(e.get(1), fresh.get(1), signed("c002", "old").replace("r4.", "r5.")));
        assertFalse(DownloadIds.holdsCurrent(e.get(1), fresh.get(1), signed("c001", "old")));

        // audiokniga-online: a token rotates in the path; volumes repeat the file names in their folders
        String book = "https://audiokniga-online.ru/klassika/123-voina-i-mir.html";
        String dir = "https://audiokniga-online.ru/f/audiobooks%s/lev-tolstoi/voina-i-mir/Том_%d/%s";
        List<String> now = Arrays.asList(String.format(dir, "777", 1, "0001.mp3"), String.format(dir, "777", 1, "0002.mp3"),
                String.format(dir, "777", 2, "0001.mp3"));
        List<DownloadIds.Entry> v = DownloadIds.forBook(book, now, new int[]{0, 1, 2});
        assertEquals(DownloadIds.chapterId(book, 2), v.get(2).id);
        assertTrue(DownloadIds.holdsCurrent(v.get(0), now.get(0), String.format(dir, "513925", 1, "0001.mp3")));
        assertTrue(DownloadIds.holdsCurrent(v.get(2), now.get(2), String.format(dir, "513925", 2, "0001.mp3")));
        assertFalse("moved by one",
                DownloadIds.holdsCurrent(v.get(1), now.get(1), String.format(dir, "513925", 1, "0001.mp3")));

        assertEquals("Глава 1.mp3", DownloadIds.fileName("https://h.org/a/%D0%93%D0%BB%D0%B0%D0%B2%D0%B0%201.mp3#t"));
        assertEquals("123", DownloadIds.fileName("https://h.org/track/123/?x=1"));
        assertEquals("", DownloadIds.fileName("https://h.org/?file=1"));
    }

    @Test
    public void aRetainedRowHasItsLegacyIdOnlyAndNeverTakesPositionZero() {
        List<DownloadIds.Entry> e = DownloadIds.forBook(BOOK, Arrays.asList("https://h/old.mp3", "https://h/new.mp3"),
                new int[]{-8, 0});

        assertEquals("https://h/old.mp3", e.get(0).id);
        assertNull(e.get(0).cacheKey);
        assertEquals(DownloadIds.chapterId(BOOK, 0), e.get(1).id);
        assertNotEquals(e.get(1).id, e.get(0).id);
    }

    @Test
    public void onlyTheChapterWhoseUrlMadeASharedLegacyDownloadOwnsIt() {
        String one = "https://baza-knig.top/get.php?file=1";
        String two = "https://baza-knig.top/get.php?file=2";
        List<DownloadIds.Entry> e = DownloadIds.forBook(BOOK, Arrays.asList(one, two), new int[]{0, 1});
        Map<String, String> stored = Collections.singletonMap("https://baza-knig.top/get.php", two);

        assertTrue(DownloadIds.ownedIds(e.get(0), one, stored).isEmpty());
        assertEquals(Collections.singletonList("https://baza-knig.top/get.php"), DownloadIds.ownedIds(e.get(1), two, stored));
    }

    @Test
    public void missingOrdinalFallsBackToThePosition() {
        List<DownloadIds.Entry> e = DownloadIds.forBook(BOOK, Arrays.asList("https://h/1.mp3", "https://h/2.mp3"), new int[]{-1, -1});
        assertEquals(DownloadIds.chapterId(BOOK, 1), e.get(1).id);
    }

    @Test
    public void legacyIdIsTheCleanUrlAsBefore() {
        assertEquals("https://cdn.akniga.org/m/01.mp3", DownloadIds.legacyId("https://cdn.akniga.org/m/01.mp3?token=a%25b_c#t"));
        assertEquals("https://baza-knig.top/get.php", DownloadIds.legacyId("https://baza-knig.top/get.php?file=3"));
        // android.net.Uri.Builder re-encodes the decoded path: raw Cyrillic and spaces become %XX, '/' stays.
        assertEquals("https://h.org/%D0%93%D0%BB%D0%B0%D0%B2%D0%B0%201.mp3", DownloadIds.legacyId("https://h.org/Глава 1.mp3"));
        assertEquals("https://h.org/%D0%93%201.mp3", DownloadIds.legacyId("https://h.org/%d0%93%201.mp3"));
        assertEquals("/storage/a.mp3", DownloadIds.legacyId("/storage/a.mp3"));
    }

    @Test
    public void rowsAlignByUrlAndOccurrence() {
        List<String> rows = Arrays.asList("a", "s", "s", "b");
        assertArrayEquals(new int[]{1, 3, 2, -1}, DownloadIds.align(rows, Arrays.asList("s", "b", "s", "c")));
    }

    private static String signed(String file, String signature) {
        return "https://r4.audioknigi.xyz/a3f1/audio/" + file + ".mp3?md5=" + signature + "&expires=1793670303";
    }

    /** An expired signature: the chapter at the download's place in the list read again, same file, new query. */
    @Test
    public void aRefusedChapterIsRenewedWithItsFreshSignature() {
        List<String> fresh = Arrays.asList(signed("c001", "new"), signed("c002", "new"), signed("c003", "new"));
        List<DownloadIds.Entry> entries = DownloadIds.forBook(BOOK, fresh, null);
        String id = DownloadIds.chapterId(BOOK, 1);

        assertEquals(fresh.get(1), DownloadIds.renewedUrl(id, signed("c002", "old"), fresh, entries));
        // the address did not change: renewing cannot help
        assertNull(DownloadIds.renewedUrl(id, fresh.get(1), fresh, entries));
        // the list no longer has that chapter
        assertNull(DownloadIds.renewedUrl(DownloadIds.chapterId(BOOK, 3), signed("c004", "old"), fresh, entries));
    }

    /** A chapter inserted before it: its id now names another file, which must not continue its cached bytes. */
    @Test
    public void aChangedListLeavesTheDownloadAsItWas() {
        List<String> fresh = Arrays.asList(signed("c000", "new"), signed("c001", "new"), signed("c002", "new"));
        List<DownloadIds.Entry> entries = DownloadIds.forBook(BOOK, fresh, null);

        assertNull(DownloadIds.renewedUrl(DownloadIds.chapterId(BOOK, 1), signed("c002", "old"), fresh, entries));
        // another host is another file too
        assertNull(DownloadIds.renewedUrl(DownloadIds.chapterId(BOOK, 2),
                signed("c002", "old").replace("r4.", "r5."), fresh, entries));
    }

    /** Query-addressed files share one path: it does not tell which file the chapter now is. */
    @Test
    public void aPathSharedByOtherChaptersIsNoProof() {
        List<String> fresh = Arrays.asList("https://baza-knig.top/get.php?file=3&sign=new",
                "https://baza-knig.top/get.php?file=4&sign=new");
        List<DownloadIds.Entry> entries = DownloadIds.forBook(BOOK, fresh, null);

        assertNull(DownloadIds.renewedUrl(DownloadIds.chapterId(BOOK, 0),
                "https://baza-knig.top/get.php?file=3&sign=old", fresh, entries));
    }

    /** One stream for many chapters, or a shared file where the site says so: its id names the file itself. */
    @Test
    public void aStreamIsRenewedByItsOwnHostAndPath() {
        String hls = "https://media.4read.org/b/77/pl.m3u8?expires=2&md5=new";
        List<String> fresh = Arrays.asList(hls, hls, hls);
        List<DownloadIds.Entry> entries = DownloadIds.forBook(BOOK, fresh, null);
        String id = DownloadIds.streamId(BOOK, hls);

        assertEquals(hls, DownloadIds.renewedUrl(id, "https://media.4read.org/b/77/pl.m3u8?expires=1&md5=old",
                fresh, entries));

        String book = "https://golosknig.com/yacheyka-21-hellstrem-roslund";
        String mp3 = "https://r1.akniga.club/s/b/92055/yacheyka-21.mp3?res=a&expires=2051222400";
        List<String> chapters = Arrays.asList(mp3, mp3.replace("res=a", "res=b"));
        List<DownloadIds.Entry> shared = DownloadIds.forBook(book, chapters, null);
        assertEquals(mp3, DownloadIds.renewedUrl(shared.get(1).id, mp3.replace("2051222400", "1"), chapters, shared));
    }

    /** A legacy download is keyed by its full address: a new one would lose its bytes. */
    @Test
    public void aLegacyDownloadIsNotRenewed() {
        List<String> fresh = Collections.singletonList(signed("c001", "new"));
        List<DownloadIds.Entry> entries = DownloadIds.forBook(BOOK, fresh, null);

        assertNull(DownloadIds.renewedUrl(entries.get(0).legacyId, signed("c001", "old"), fresh, entries));
    }

    /**
     * audio-lib.club signs the file name itself ({@code /api/s/<base64 "<chapter id>.<expiry>">.<signature>}, new at
     * every playlist read): its chapter id names the file, so a fresh list keeps a finished download and renews one
     * under way, while another chapter's token at the same place is another file.
     */
    @Test
    public void aFileNamedByItsSignatureIsKnownByTheSitesOwnName() {
        String book = "https://audio-lib.club/book/vojny/";
        String api = "https://audio-lib.club/api/s/";
        String old = api + "Y214ZXAxcWpsMDAwMm1vbWs2YWJoODBzbC4xNzk2NzYzMjI5MjY3.xW5wEQ9nEJ";
        String fresh = api + "Y214ZXAxcWpsMDAwMm1vbWs2YWJoODBzbC4xNzk2NzgzMzMzMzMz.Dc3wF0AZYR";
        String other = api + "Y214eno5cWpsMDAwMm1vbWs2YWJoODBhYS4xNzk2NzYzMjI5MjY3.SXhha9eWUe";
        List<DownloadIds.Entry> entries = DownloadIds.forBook(book, Collections.singletonList(fresh), null);

        assertEquals("cmxep1qjl0002momk6abh80sl", DownloadIds.fileName(fresh));
        assertTrue("the same chapter, signed anew", DownloadIds.holdsCurrent(entries.get(0), fresh, old));
        assertFalse("another chapter at its place", DownloadIds.holdsCurrent(entries.get(0), fresh, other));
        assertEquals(fresh, DownloadIds.renewedUrl(entries.get(0).id, old, Collections.singletonList(fresh), entries));
        assertNull(DownloadIds.renewedUrl(entries.get(0).id, other, Collections.singletonList(fresh), entries));
        // any other site's name is still its last path segment
        assertEquals("01.mp3", DownloadIds.fileName("https://aiaudiobooks.org/media/books/x/01.mp3?v=1"));
    }
}
