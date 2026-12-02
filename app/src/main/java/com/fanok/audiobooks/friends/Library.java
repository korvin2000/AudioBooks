package com.fanok.audiobooks.friends;

import android.content.Context;
import android.os.Looper;
import com.fanok.audiobooks.friends.core.Card;
import com.fanok.audiobooks.friends.core.Shelf;
import com.fanok.audiobooks.friends.core.TrException;
import com.fanok.audiobooks.model.AudioDBModel;
import com.fanok.audiobooks.model.AudioListDBModel;
import com.fanok.audiobooks.model.FavoritePeople;
import com.fanok.audiobooks.model.ListeningProgress;
import com.fanok.audiobooks.pojo.StorageUtil;
import com.fanok.audiobooks.room.AppDatabase;
import com.fanok.audiobooks.room.BookBaseEntity;
import com.fanok.audiobooks.room.FavoriteEntity;
import com.fanok.audiobooks.room.FavoritePersonEntity;
import com.fanok.audiobooks.room.HistoryEntity;
import com.fanok.audiobooks.service.Checkpoint;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * My lists as friends see them (friends-network.md 4.4, 4.7), read on the module's thread from the app's own data
 * (read-only queries): the favourites, the history with the share listened, the favourite authors and narrators,
 * newest first. Only a book with an http(s) page goes. A list the user does not share holds nothing. A day the app
 * does not know is the day the entry was first seen here, and 0, "not known", for all that was there at the first
 * reading after joining (П4). Each list is de-duplicated and capped before any share or card is worked out.
 */
final class Library {

    private static final long PLAYING_MS = 10 * 60_000;

    /** The entries of each list as they should be published, and the cards they name. */
    final Map<Integer, List<Shelf.Entry>> lists = new HashMap<>();
    final List<Card> cards = new ArrayList<>();
    /** Every ref of my library, shared or not, in hex: "already mine". */
    final Set<String> refs = new HashSet<>();
    /** Changes whenever what would be published changes. */
    final int hash;

    /** A list's baseline, taken (П4): the key's suffix is the list. */
    private static final String BASELINE = "baseline:";

    /** One row of a list before it is capped: its ref, day (-1 until its first sight is known), its card's source. */
    private static final class Row {
        final byte[] ref;
        int day;
        final Object from;

        Row(byte[] ref, int day, Object from) {
            this.ref = ref;
            this.day = day;
            this.from = from;
        }
    }

    /**
     * Pure: whether to read the library again. Its tables or the shares changed ({@code tables}); or listening
     * moved on ({@code progress}): at once when nothing plays, at most every 10 minutes while something does.
     */
    static boolean due(String tables, String tablesBefore, String progress, String progressBefore, boolean playing,
            long now, long readAt) {
        return due(tables, tablesBefore, progress, progressBefore, playing, now, readAt, PLAYING_MS);
    }

    /** The same, listening read again every {@code every} ms while a book plays ({@link Rhythm#listPlaying}). */
    static boolean due(String tables, String tablesBefore, String progress, String progressBefore, boolean playing,
            long now, long readAt, long every) {
        return !tables.equals(tablesBefore)
                || !progress.equals(progressBefore) && (!playing || now - readAt >= every);
    }

    /** Pure: whether a polled signature of the tables moved (the first poll only sets what it is compared with). */
    static boolean moved(String tables, String before) {
        return !before.isEmpty() && !tables.equals(before);
    }

    /** What the tables and the shares look like, cheaply: the signatures of the three tables. */
    static String tables(Context app, int shares) {
        AppDatabase room = AppDatabase.getDatabase(app);
        return shares + "|" + room.favoriteDao().signature() + "|" + room.historyDao().signature() + "|"
                + room.favoritePersonDao().signature();
    }

    /** Where listening got to last: the newest checkpoint. */
    static String progress(Context app) {
        Checkpoint last = new StorageUtil(app).loadLastCheckpoint();
        return last == null ? "" : last.serialize();
    }

    /** What the app holds now; {@code shares}: bit {@code 1 << list} set for each list the user shows. Worker only. */
    static Library read(Context app, Db db, int shares) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("the library is read on the module's thread");
        }
        Library[] out = new Library[1];
        db.atomically(() -> out[0] = new Library(app, db, shares)); // first sights and baselines together
        return out[0];
    }

    /**
     * Pure (П4): the first sights to keep for the entries of a list without a date of their own ({@code refs}, in
     * hex), given those kept ({@code kept}): at the list's baseline (its first reading after joining: not
     * {@code taken} and nothing kept, an install that kept days before keeps them) day 0, "not known", for every one,
     * so what was there before is no news; after it, today for each new one.
     */
    static Map<String, Integer> firstSights(Collection<String> refs, Map<String, Integer> kept, boolean taken,
            int today) {
        int day = !taken && kept.isEmpty() ? 0 : today;
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String ref : refs) {
            if (!kept.containsKey(ref)) {
                out.put(ref, day);
            }
        }
        return out;
    }

    private Library(Context app, Db db, int shares) {
        AppDatabase room = AppDatabase.getDatabase(app);
        int today = Shelf.day(System.currentTimeMillis() / 1000);
        List<FavoriteEntity> favorites = room.favoriteDao().getAll();
        Collections.reverse(favorites); // newest first
        List<Row> rows = new ArrayList<>();
        for (FavoriteEntity f : favorites) {
            String key = key(f);
            if (key != null) {
                rows.add(new Row(Card.ref(Card.BOOK, key), -1, f));
            }
        }
        add(Shelf.FAVORITES, date(db, Shelf.FAVORITES, rows, today), shares, null);
        List<HistoryEntity> history = room.historyDao().getAll();
        Collections.reverse(history);
        rows = new ArrayList<>();
        for (HistoryEntity h : history) {
            String key = key(h);
            if (key != null) {
                rows.add(new Row(Card.ref(Card.BOOK, key), h.openedAt > 0 ? dated(h.openedAt) : -1, h));
            }
        }
        add(Shelf.HISTORY, date(db, Shelf.HISTORY, rows, today), shares, new Progress(app));
        for (int list : new int[] {Shelf.AUTHORS, Shelf.NARRATORS}) {
            rows = new ArrayList<>();
            int kind = list == Shelf.AUTHORS ? FavoritePeople.AUTHOR : FavoritePeople.READER;
            for (FavoritePersonEntity p : room.favoritePersonDao().getAll(kind)) { // newest first
                if (p.personKey != null && !p.personKey.isEmpty()) {
                    byte[] ref = Card.ref(list == Shelf.AUTHORS ? Card.AUTHOR : Card.NARRATOR, p.personKey);
                    rows.add(new Row(ref, p.addedAt > 0 ? dated(p.addedAt) : -1, p));
                }
            }
            add(list, date(db, list, rows, today), shares, null);
        }
        hash = lists.hashCode() * 31 + shares;
    }

    /** A date of the app's own (epoch ms) as a list's day: never 0, which means "not known". */
    private static int dated(long ms) {
        return Math.max(1, Shelf.day(ms / 1000));
    }

    /** The days of {@code rows} without one of their own: their first sights, the list's baseline taken once. */
    private static List<Row> date(Db db, int list, List<Row> rows, int today) {
        List<String> refs = new ArrayList<>();
        for (Row r : rows) {
            if (r.day < 0) {
                refs.add(Books.hex(r.ref));
            }
        }
        Map<String, Integer> kept = db.seen(list);
        boolean taken = db.value(BASELINE + list) != null;
        Map<String, Integer> fresh = firstSights(refs, kept, taken, today);
        db.seen(list, fresh);
        if (!taken) {
            db.value(BASELINE + list, new byte[] {1}); // an empty list too: what comes later is dated
        }
        kept.putAll(fresh);
        for (Row r : rows) {
            r.day = r.day < 0 ? kept.get(Books.hex(r.ref)) : r.day;
        }
        return rows;
    }

    /** The card key of a book with an http(s) page; null for any other (a local file friends cannot open). */
    private static String key(BookBaseEntity b) {
        return Books.web(b.urlBook) ? Books.key(b.urlBook) : null;
    }

    /** The share listened of a book, from the app's own records; one reader for the whole history. */
    private static final class Progress {
        final AudioListDBModel chapters;
        final AudioDBModel positions;

        Progress(Context app) {
            chapters = new AudioListDBModel(app);
            positions = new AudioDBModel(app);
        }

        int of(String url) {
            int pct = ListeningProgress.of(chapters, positions, url);
            return pct < 0 ? Shelf.UNKNOWN : pct;
        }
    }

    /** List {@code list} from {@code rows} (newest first): de-duplicated, capped, then its shares and cards. */
    private void add(int list, List<Row> rows, int shares, Progress progress) {
        List<Row> kept = new ArrayList<>();
        Set<String> placed = new HashSet<>();
        for (Row r : rows) {
            String hex = Books.hex(r.ref);
            refs.add(hex);
            if (placed.add(hex)) { // a second page of one book (a mirror): the newest counts
                kept.add(r);
            }
        }
        List<Shelf.Entry> entries = new ArrayList<>();
        lists.put(list, entries); // a list not shown is published empty
        if ((shares & 1 << list) == 0) {
            return;
        }
        Collections.sort(kept, (a, b) -> Integer.compare(b.day, a.day)); // stable: newest first among equal days
        for (Row r : kept.subList(0, Math.min(kept.size(), Shelf.cap(list)))) {
            Card card = card(r.from);
            int pct = progress != null ? progress.of(((BookBaseEntity) r.from).urlBook) : Shelf.UNKNOWN;
            entries.add(new Shelf.Entry(r.ref, pct, r.day));
            if (card != null) {
                cards.add(card);
            }
        }
    }

    private static Card card(Object from) {
        if (from instanceof BookBaseEntity) {
            BookBaseEntity b = (BookBaseEntity) from;
            return Books.card(Books.key(b.urlBook), b.toPojo());
        }
        FavoritePersonEntity p = (FavoritePersonEntity) from;
        try {
            return Card.person(p.kind == FavoritePeople.AUTHOR ? Card.AUTHOR : Card.NARRATOR, p.personKey, p.name,
                    p.urls == null ? "" : p.urls);
        } catch (TrException e) {
            return null; // a key too long for any card
        }
    }
}
