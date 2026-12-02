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
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * My lists as friends see them (friends-network.md 4.4, 4.7), read on the module's thread from the app's own data
 * (read-only queries): the favourites, the history with the share listened, the favourite authors and narrators,
 * newest first. Only a book with an http(s) page goes. A list the user does not share holds nothing. A day the app
 * does not know is the day the entry was first seen here. Each list is de-duplicated and capped before any share or
 * card is worked out.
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

    /** One row of a list before it is capped: its ref, day, and what its card and share come from. */
    private static final class Row {
        final byte[] ref;
        final int day;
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
        return !tables.equals(tablesBefore)
                || !progress.equals(progressBefore) && (!playing || now - readAt >= PLAYING_MS);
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
        return new Library(app, db, shares);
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
                byte[] ref = Card.ref(Card.BOOK, key);
                rows.add(new Row(ref, db.seen(Shelf.FAVORITES, ref, today), f));
            }
        }
        add(Shelf.FAVORITES, rows, shares, null);
        List<HistoryEntity> history = room.historyDao().getAll();
        Collections.reverse(history);
        rows = new ArrayList<>();
        for (HistoryEntity h : history) {
            String key = key(h);
            if (key != null) {
                byte[] ref = Card.ref(Card.BOOK, key);
                rows.add(new Row(ref, h.openedAt > 0 ? Shelf.day(h.openedAt / 1000)
                        : db.seen(Shelf.HISTORY, ref, today), h));
            }
        }
        add(Shelf.HISTORY, rows, shares, new Progress(app));
        for (int list : new int[] {Shelf.AUTHORS, Shelf.NARRATORS}) {
            rows = new ArrayList<>();
            int kind = list == Shelf.AUTHORS ? FavoritePeople.AUTHOR : FavoritePeople.READER;
            for (FavoritePersonEntity p : room.favoritePersonDao().getAll(kind)) { // newest first
                if (p.personKey != null && !p.personKey.isEmpty()) {
                    byte[] ref = Card.ref(list == Shelf.AUTHORS ? Card.AUTHOR : Card.NARRATOR, p.personKey);
                    rows.add(new Row(ref, p.addedAt > 0 ? Shelf.day(p.addedAt / 1000) : db.seen(list, ref, today), p));
                }
            }
            add(list, rows, shares, null);
        }
        hash = lists.hashCode() * 31 + shares;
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
