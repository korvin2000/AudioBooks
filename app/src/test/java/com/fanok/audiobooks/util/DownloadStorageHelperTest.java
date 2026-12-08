package com.fanok.audiobooks.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import androidx.media3.exoplayer.offline.Download;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class DownloadStorageHelperTest {

    @Test
    public void everySiteHasItsFolderByItsCurrentHostAndAliases() {
        assertEquals("Knigoblud", DownloadStorageHelper.getSourceName("https://www.knigoblud.club/book/x"));
        assertEquals("Knigoblud", DownloadStorageHelper.getSourceName("https://mob.knigoblud.club/book/x"));
        assertEquals("Otrub", DownloadStorageHelper.getSourceName("https://otrub.in/book/x.html"));
        assertEquals("Otrub", DownloadStorageHelper.getSourceName("https://m.otrub.in/book/x.html"));
        assertEquals("BazaKnig", DownloadStorageHelper.getSourceName("https://baza-knig.top/x.html"));
        assertEquals("Audioboo", DownloadStorageHelper.getSourceName("https://audioboo.org/x.html"));
        assertEquals("Uknig", DownloadStorageHelper.getSourceName("https://uknig.com/x.html"));
        for (com.fanok.audiobooks.search.Provider provider : com.fanok.audiobooks.search.Provider.values()) {
            assertNotEquals(provider.name(), "Audiobooks", DownloadStorageHelper.getSourceName(provider.server + "/b"));
        }
        assertEquals("Audiobooks", DownloadStorageHelper.getSourceName("https://example.com/b"));
        assertEquals("Audiobooks", DownloadStorageHelper.getSourceName(null));
    }

    @Test
    public void nestedExportFoldersStayAsTheyWere() {
        assertEquals("Akniga/Мастер и Маргарита/Козий Владимир", DownloadStorageHelper.exportRelativeDir(
                "https://akniga.org/x", "Мастер и Маргарита", "Козий Владимир", "Булгаков", false));
        assertEquals("Akniga/Мастер и Маргарита/Булгаков", DownloadStorageHelper.exportRelativeDir(
                "https://akniga.org/x", "Мастер и Маргарита", " ", "Булгаков", false));
        assertEquals("Audiobooks/Гарри Поттер_ Тайная комната_/DefaultVoice", DownloadStorageHelper.exportRelativeDir(
                "https://example.com/b", "Гарри Поттер: Тайная комната?", null, null, false));
        assertEquals("Akniga/Unknown/DefaultVoice", DownloadStorageHelper.exportRelativeDir(
                "https://akniga.org/x", null, "", "", false));
    }

    @Test
    public void aFlatExportFolderIsOneSegment() {
        String flat = DownloadStorageHelper.exportRelativeDir("https://akniga.org/x", "Война/мир: том 1", "Козий",
                "Толстой", true);

        assertEquals("Толстой - Войнамир том 1 (Козий)", flat);
        assertFalse(flat.contains("/"));
        assertEquals(StorageNames.bookFolderName("Мастер и Маргарита", "Булгаков", "Козий Владимир"),
                DownloadStorageHelper.exportRelativeDir("https://akniga.org/x", "Мастер и Маргарита",
                        "Козий Владимир", "Булгаков", true));
    }

    @Test
    public void aPendingDownloadInAnyStateKeepsTheBookRows() {
        for (int state : new int[]{Download.STATE_QUEUED, Download.STATE_DOWNLOADING, Download.STATE_STOPPED,
                Download.STATE_FAILED, Download.STATE_RESTARTING, Download.STATE_COMPLETED}) {
            Map<String, Integer> index = new HashMap<>();
            index.put("v1/b/chapter/0", Download.STATE_COMPLETED);
            index.put("v1/b/chapter/1", state);
            // Chapter 0 was just deleted; chapter 1 is still in the index.
            assertTrue("state " + state, DownloadStorageHelper.stillNeeded(index, Collections.singleton("v1/b/chapter/0")));
        }
        assertFalse(DownloadStorageHelper.stillNeeded(
                Collections.singletonMap("v1/b/chapter/1", Download.STATE_REMOVING), Collections.<String>emptySet()));
        assertFalse(DownloadStorageHelper.stillNeeded(
                Collections.singletonMap("v1/b/chapter/1", Download.STATE_QUEUED), Collections.singleton("v1/b/chapter/1")));
    }

    @Test
    public void importedBooksOfTwoRootsWithTheSameSourceTitleAndReaderStaySeparate() {
        String a = DownloadStorageHelper.importedBookUrl("/storage/emulated/0/Download/AudioBooks", "Локально",
                "Мастер и Маргарита", "Основной");
        String b = DownloadStorageHelper.importedBookUrl(
                "content://com.android.externalstorage.documents/tree/primary%3AMusic", "Локально",
                "Мастер и Маргарита", "Основной");

        assertNotEquals(a, b);
        assertEquals(a, DownloadStorageHelper.importedBookUrl("/storage/emulated/0/Download/AudioBooks/", "Локально",
                "Мастер и Маргарита", "Основной"));
        assertTrue(a.matches("https://локально[.]org/imported/[0-9a-f]{8}/Мастер и Маргарита/Основной"));
        assertTrue(DeletionPlanner.isImportedBook(a));
        assertNotEquals(a, DownloadStorageHelper.importedBookUrl("/storage/emulated/0/Download/AudioBooks", "Локально",
                "Мастер и Маргарита", "Другой"));
    }

    @Test
    public void completionsOfABookQueueOneExportUntilItStarts() {
        Set<String> pending = new HashSet<>();
        List<Runnable> worker = new ArrayList<>();
        List<String> runs = new ArrayList<>();
        assertTrue(DownloadStorageHelper.queueOnce(pending, "a", worker::add, () -> runs.add("a")));
        assertFalse("queued, not started: it covers this one", DownloadStorageHelper.queueOnce(pending, "a",
                worker::add, () -> runs.add("a")));
        assertTrue("another book", DownloadStorageHelper.queueOnce(pending, "b", worker::add, () -> runs.add("b")));
        assertEquals(2, worker.size());

        // a completion during the run (after it started) queues exactly one more
        worker.set(0, wrap(worker.get(0), () -> assertTrue(DownloadStorageHelper.queueOnce(pending, "a", worker::add,
                () -> runs.add("a again")))));
        worker.remove(0).run();
        worker.remove(0).run();
        assertEquals(1, worker.size());
        assertFalse(DownloadStorageHelper.queueOnce(pending, "a", worker::add, () -> runs.add("a")));
        worker.remove(0).run();
        assertEquals(Arrays.asList("a", "b", "a again"), runs);
        assertTrue("nothing left pending", pending.isEmpty());
    }

    private static Runnable wrap(Runnable task, Runnable after) {
        return () -> {
            task.run();
            after.run();
        };
    }
}
