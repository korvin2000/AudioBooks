package com.fanok.audiobooks.friends;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import com.fanok.audiobooks.friends.core.Identity;
import com.fanok.audiobooks.friends.core.Manifest;
import com.fanok.audiobooks.friends.core.Msg;
import com.fanok.audiobooks.friends.core.Peer;
import com.fanok.audiobooks.friends.core.Shelf;
import com.fanok.audiobooks.friends.core.Status;
import com.fanok.audiobooks.friends.core.StorageException;
import com.fanok.audiobooks.friends.core.Sync;
import com.fanok.audiobooks.friends.core.TrException;
import com.fanok.audiobooks.friends.core.TrObject;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The module's database, {@code friends.db} among the app's databases and so in the Android backup (a restored phone
 * keeps its identity and friends). WAL; opened, read and written only on the module's thread. The tables are those of
 * {@link Sync.Local}, plus how the routes fared.
 */
final class Db extends SQLiteOpenHelper implements Sync.Local {

    static final String NAME = "friends.db";
    private static final int ORPHANS = 200;

    Db(Context context) {
        super(context, NAME, null, 2);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE kv (k TEXT PRIMARY KEY, v BLOB NOT NULL)");
        // the newest object of each stream; known: the version the store is known to have, -1 none; exp: its last
        // minute, 0 never
        db.execSQL("CREATE TABLE obj (stream TEXT PRIMARY KEY, pk BLOB NOT NULL, type INTEGER NOT NULL,"
                + " ver INTEGER NOT NULL, exp INTEGER NOT NULL, raw BLOB NOT NULL, known INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX obj_pk ON obj (pk)");
        db.execSQL("CREATE TABLE ident (pk BLOB PRIMARY KEY, sid BLOB NOT NULL, body BLOB NOT NULL)");
        db.execSQL("CREATE INDEX ident_sid ON ident (sid)");
        db.execSQL("CREATE TABLE peer (pk BLOB PRIMARY KEY, out_ INTEGER, out_ver INTEGER, code INTEGER,"
                + " dirty INTEGER, in_ INTEGER, in_ver INTEGER, declined INTEGER, epoch INTEGER, grp BLOB,"
                + " status_ver INTEGER, state INTEGER, book BLOB, pos INTEGER, at INTEGER, left_ INTEGER, alias TEXT)");
        db.execSQL("CREATE TABLE sub (kind INTEGER NOT NULL, sid BLOB NOT NULL, cursor INTEGER NOT NULL,"
                + " PRIMARY KEY (kind, sid))");
        db.execSQL("CREATE TABLE card (ref BLOB PRIMARY KEY, data BLOB NOT NULL, known INTEGER NOT NULL,"
                + " used INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE orphan (id INTEGER PRIMARY KEY AUTOINCREMENT, sid BLOB NOT NULL, raw BLOB NOT NULL)");
        db.execSQL("CREATE TABLE route (net TEXT NOT NULL, id TEXT NOT NULL, ok INTEGER NOT NULL,"
                + " lenient INTEGER NOT NULL, PRIMARY KEY (net, id))");
        // the friends' lists as their pages read; the day an entry of mine without a date of its own was first seen
        db.execSQL("CREATE TABLE entry (pk BLOB NOT NULL, list INTEGER NOT NULL, page INTEGER NOT NULL,"
                + " ref BLOB NOT NULL, pct INTEGER NOT NULL, day INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX entry_page ON entry (pk, list, page)");
        db.execSQL("CREATE TABLE seen (list INTEGER NOT NULL, ref BLOB NOT NULL, day INTEGER NOT NULL,"
                + " PRIMARY KEY (list, ref))");
        onUpgrade(db, 1, 2);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) { // when this phone first saw a friend's book or person (epoch ms), for the feed
            db.execSQL("CREATE TABLE met (pk BLOB NOT NULL, ref BLOB NOT NULL, at INTEGER NOT NULL,"
                    + " PRIMARY KEY (pk, ref))");
        }
    }

    /**
     * The chats' tables (8.7), made on every open if missing, the database's version left at 2: an 8.6 app the user
     * goes back to opens it as ever and never sees them. {@code msg}: one row per message, n its number (given as it
     * is written), state ⏱/✓/✓✓ (mirrored, withdrawn, retired) for mine, unread/read for theirs. {@code chat}: a
     * chat's numbers
     * (they outlive its rows), the draft, and the marks the notifications go by.
     */
    static final String[] CHATS = {
        "CREATE TABLE IF NOT EXISTS msg (id INTEGER PRIMARY KEY AUTOINCREMENT, pk BLOB NOT NULL, mine INTEGER NOT NULL,"
                + " n INTEGER, kind INTEGER NOT NULL, body BLOB NOT NULL, at INTEGER NOT NULL, state INTEGER NOT NULL,"
                + " ver INTEGER NOT NULL, UNIQUE (pk, mine, n))",
        "CREATE INDEX IF NOT EXISTS msg_pk ON msg (pk, id)",
        "CREATE TABLE IF NOT EXISTS chat (pk BLOB PRIMARY KEY, ack_in INTEGER NOT NULL DEFAULT 0,"
                + " ack_out INTEGER NOT NULL DEFAULT 0, last_n INTEGER NOT NULL DEFAULT 0,"
                + " feat INTEGER NOT NULL DEFAULT 0, draft TEXT, note_req INTEGER NOT NULL DEFAULT 0,"
                + " note_rel INTEGER NOT NULL DEFAULT 0, note_book BLOB, note_at INTEGER NOT NULL DEFAULT 0)",
    };

    @Override
    public void onOpen(SQLiteDatabase db) {
        for (String sql : CHATS) {
            db.execSQL(sql);
        }
    }

    private SQLiteDatabase w() {
        return getWritableDatabase();
    }

    /**
     * A sync write or read of the database: any of its failures (the database's own exceptions, a cursor window that
     * could not be had, a closed database, a write that did not take) is a {@link StorageException}, so the logic
     * never takes one for an object's fault. Only the database runs in here: what the logic does around it does not.
     */
    private static <T> T stored(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (StorageException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new StorageException(e);
        }
    }

    private static void storing(Runnable call) {
        stored(() -> {
            call.run();
            return null;
        });
    }

    /** A row put, or replaced: -1 is a write that did not take. */
    private static long took(long row) {
        if (row == -1) {
            throw new StorageException("not written");
        }
        return row;
    }

    @Override
    public void atomically(Runnable body) {
        SQLiteDatabase db = stored(this::w);
        storing(db::beginTransaction);
        try {
            body.run(); // its own failures go up as they are: an object's, or the storage's typed already
            storing(db::setTransactionSuccessful);
        } catch (RuntimeException | Error e) {
            try {
                db.endTransaction(); // rolled back; the body's failure is the one that goes up
            } catch (RuntimeException r) { // not rolled back: nothing may be replayed on it, it is the storage's
                StorageException s = new StorageException(r);
                s.addSuppressed(e);
                throw s;
            }
            throw e;
        }
        storing(db::endTransaction); // the commit itself failing is the storage's
    }

    @Override
    public byte[] value(String key) {
        return stored(() -> {
            try (Cursor c = w().rawQuery("SELECT v FROM kv WHERE k = ?", new String[] {key})) {
                return c.moveToFirst() ? c.getBlob(0) : null;
            }
        });
    }

    @Override
    public void value(String key, byte[] value) {
        storing(() -> {
            if (value == null) {
                w().delete("kv", "k = ?", new String[] {key});
            } else {
                ContentValues v = new ContentValues();
                v.put("k", key);
                v.put("v", value);
                took(w().insertWithOnConflict("kv", null, v, SQLiteDatabase.CONFLICT_REPLACE));
            }
        });
    }

    @Override
    public TrObject object(String stream) {
        return stored(() -> {
            try (Cursor c = w().rawQuery("SELECT raw FROM obj WHERE stream = ?", new String[] {stream})) {
                return c.moveToFirst() ? parse(c.getBlob(0)) : null;
            }
        });
    }

    @Override
    public void object(String stream, byte[] pk, TrObject o, boolean known) {
        storing(() -> {
            ContentValues v = new ContentValues();
            v.put("stream", stream);
            v.put("pk", pk);
            v.put("type", o.type);
            v.put("ver", o.ver);
            v.put("exp", o.expiry());
            v.put("raw", o.raw);
            v.put("known", known ? o.ver : -1);
            took(w().insertWithOnConflict("obj", null, v, SQLiteDatabase.CONFLICT_REPLACE));
        });
    }

    @Override
    public void known(String stream, long ver) {
        storing(() -> {
            w().execSQL("UPDATE obj SET known = max(known, ?) WHERE stream = ?", new Object[] {ver, stream});
        });
    }

    @Override
    public Map<String, TrObject> unknown(Collection<byte[]> pks) {
        return stored(() -> {
            Map<String, TrObject> out = new LinkedHashMap<>();
            for (byte[] pk : pks) {
                try (Cursor c = w().rawQuery("SELECT stream, raw FROM obj WHERE pk = x'" + hex(pk)
                        + "' AND known < ver",
                        null)) {
                    while (c.moveToNext()) {
                        TrObject o = parse(c.getBlob(1));
                        if (o != null) {
                            out.put(c.getString(0), o);
                        }
                    }
                }
            }
            return out;
        });
    }

    @Override
    public Map<String, TrObject> objects(byte[] pk, long type) {
        return stored(() -> {
            Map<String, TrObject> out = new LinkedHashMap<>();
            try (Cursor c = w().rawQuery("SELECT stream, raw FROM obj WHERE pk = x'" + hex(pk) + "' AND type = " + type,
                    null)) {
                while (c.moveToNext()) {
                    TrObject o = parse(c.getBlob(1));
                    if (o != null) {
                        out.put(c.getString(0), o);
                    }
                }
            }
            return out;
        });
    }

    @Override
    public void entries(byte[] pk, int list, int page, List<Shelf.Entry> entries) {
        storing(() -> {
            atomically(() -> {
                w().execSQL("DELETE FROM entry WHERE pk = x'" + hex(pk) + "' AND list = " + list + " AND page = "
                        + page);
                for (Shelf.Entry e : entries) {
                    ContentValues v = new ContentValues();
                    v.put("pk", pk);
                    v.put("list", list);
                    v.put("page", page);
                    v.put("ref", e.ref);
                    v.put("pct", e.pct);
                    v.put("day", e.day);
                    w().insertOrThrow("entry", null, v);
                }
            });
            shelvesVersion++;
        });
    }

    @Override
    public void forgetEntries(byte[] pk) {
        storing(() -> {
            w().execSQL("DELETE FROM entry WHERE pk = x'" + hex(pk) + "'");
            shelvesVersion++;
        });
    }

    /** Counts the changes of the friends' entries: the snapshot reads them again when it moved. */
    int shelvesVersion;

    /**
     * Every friend's entry: by friend's key in hex, by list, as {@link Shelf#shown} orders them (the dated newest
     * first, the undated after in the publisher's order), each list within its cap.
     */
    Map<String, List<List<Shelf.Entry>>> shelves() {
        Map<String, List<List<Shelf.Entry>>> out = new LinkedHashMap<>();
        try (Cursor c = w().rawQuery("SELECT pk, list, ref, pct, day FROM entry ORDER BY page, rowid", null)) {
            while (c.moveToNext()) {
                List<List<Shelf.Entry>> lists = out.get(hex(c.getBlob(0)));
                if (lists == null) {
                    lists = new ArrayList<>();
                    for (int i = 0; i < Shelf.LISTS; i++) {
                        lists.add(new ArrayList<Shelf.Entry>());
                    }
                    out.put(hex(c.getBlob(0)), lists);
                }
                lists.get(c.getInt(1)).add(new Shelf.Entry(c.getBlob(2), c.getInt(3), c.getInt(4)));
            }
        }
        for (List<List<Shelf.Entry>> lists : out.values()) {
            for (int list = 0; list < Shelf.LISTS; list++) {
                lists.set(list, Shelf.shown(lists.get(list), Shelf.cap(list)));
            }
        }
        return out;
    }

    /** An entry of a friend's list as the feed reads it. */
    static final class Row {
        final byte[] pk;
        final int list;
        final Shelf.Entry entry;

        Row(byte[] pk, int list, Shelf.Entry entry) {
            this.pk = pk;
            this.list = list;
            this.entry = entry;
        }
    }

    /** The open statuses held (PUBLIC, one per owner), by the owner's key in hex. */
    Map<String, TrObject> publics() {
        Map<String, TrObject> out = new LinkedHashMap<>();
        try (Cursor c = w().rawQuery("SELECT pk, raw FROM obj WHERE type = " + Status.PUBLIC, null)) {
            while (c.moveToNext()) {
                TrObject o = parse(c.getBlob(1));
                if (o != null) {
                    out.put(Books.hex(c.getBlob(0)), o);
                }
            }
        }
        return out;
    }

    /** A participant held here, and the version of their newest status, open or not (0 none): when they were there. */
    static final class Member {
        final Identity id;
        final long ver;

        Member(Identity id, long ver) {
            this.id = id;
            this.ver = ver;
        }
    }

    /**
     * The participants the store is known to hold, the most recently heard first (those never heard last),
     * {@code limit} at most. A status of someone who is no friend does not open, but its version is its minute all
     * the same. One the store has lost (removed there, or a store begun anew) stays in this phone's catalogue but
     * is no participant any more: a full re-read marks again only what the store still gives.
     */
    List<Member> members(int limit) {
        List<Member> out = new ArrayList<>();
        try (Cursor c = w().rawQuery("SELECT i.body, (SELECT MAX(o.ver) FROM obj o WHERE o.pk = i.pk AND o.type IN ("
                + Status.TYPE + ", " + Status.PUBLIC + ")) AS v FROM ident i WHERE EXISTS (SELECT 1 FROM obj k"
                + " WHERE k.pk = i.pk AND k.type = " + Identity.TYPE + " AND k.known >= k.ver)"
                + " ORDER BY v DESC LIMIT " + limit, null)) {
            while (c.moveToNext()) {
                Identity id = identityOf(c.getBlob(0));
                if (id != null) {
                    out.add(new Member(id, c.getLong(1)));
                }
            }
        }
        return out;
    }

    /** When this phone first saw each friend's book or person, by "pk ref" in hex (epoch ms). */
    Map<String, Long> met() {
        Map<String, Long> out = new java.util.HashMap<>();
        try (Cursor c = w().rawQuery("SELECT pk, ref, at FROM met", null)) {
            while (c.moveToNext()) {
                out.put(Books.hex(c.getBlob(0)) + ' ' + Books.hex(c.getBlob(1)), c.getLong(2));
            }
        }
        return out;
    }

    /** Keeps first sights ("pk ref" in hex → epoch ms). */
    void met(Map<String, Long> first) {
        atomically(() -> {
            for (Map.Entry<String, Long> e : first.entrySet()) {
                String[] pkRef = e.getKey().split(" ");
                ContentValues v = new ContentValues();
                v.put("pk", Books.bytes(pkRef[0]));
                v.put("ref", Books.bytes(pkRef[1]));
                v.put("at", e.getValue());
                w().insertWithOnConflict("met", null, v, SQLiteDatabase.CONFLICT_IGNORE);
            }
        });
    }

    /**
     * The newest {@code limit} dated entries of the friends' lists (day 0, what was there before they joined, is no
     * news) that {@code keep} keeps as they are read, newest first, one per friend and ref (its newest).
     */
    List<Row> feed(int limit, java.util.function.Predicate<Row> keep) {
        List<Row> out = new ArrayList<>();
        try (Cursor c = w().rawQuery("SELECT e.pk, e.list, e.ref, e.pct, MAX(e.day) AS d FROM entry e"
                + " JOIN peer p ON p.pk = e.pk AND p.out_ = 1 AND p.in_ = 1 WHERE e.day > 0"
                + " GROUP BY e.pk, e.ref ORDER BY d DESC", null)) {
            while (out.size() < limit && c.moveToNext()) {
                Row r = new Row(c.getBlob(0), c.getInt(1), new Shelf.Entry(c.getBlob(2), c.getInt(3), c.getInt(4)));
                if (keep.test(r)) {
                    out.add(r);
                }
            }
        }
        return out;
    }

    /** The days the entries of my list {@code list} without a date of their own were first seen, by ref in hex. */
    Map<String, Integer> seen(int list) {
        Map<String, Integer> out = new java.util.HashMap<>();
        try (Cursor c = w().rawQuery("SELECT ref, day FROM seen WHERE list = " + list, null)) {
            while (c.moveToNext()) {
                out.put(Books.hex(c.getBlob(0)), c.getInt(1));
            }
        }
        return out;
    }

    /** Keeps the first sights {@code days} (ref in hex → day) of my list {@code list}. */
    void seen(int list, Map<String, Integer> days) {
        for (Map.Entry<String, Integer> e : days.entrySet()) {
            ContentValues v = new ContentValues();
            v.put("list", list);
            v.put("ref", Books.bytes(e.getKey()));
            v.put("day", e.getValue());
            w().insertWithOnConflict("seen", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        }
    }

    @Override
    public void forgetKnown() {
        storing(() -> {
            w().execSQL("UPDATE obj SET known = -1");
        });
    }

    @Override
    public Identity identity(byte[] pk) {
        return stored(() -> {
            try (Cursor c = w().rawQuery("SELECT body FROM ident WHERE pk = x'" + hex(pk) + "'", null)) {
                return c.moveToFirst() ? identityOf(c.getBlob(0)) : null;
            }
        });
    }

    @Override
    public List<Identity> identities(byte[] shortId) {
        return stored(() -> {
            List<Identity> out = new ArrayList<>();
            try (Cursor c = w().rawQuery("SELECT body FROM ident WHERE sid = x'" + hex(shortId) + "'", null)) {
                while (c.moveToNext()) {
                    Identity id = identityOf(c.getBlob(0));
                    if (id != null) {
                        out.add(id);
                    }
                }
            }
            return out;
        });
    }

    @Override
    public void identity(Identity id) {
        storing(() -> {
            ContentValues v = new ContentValues();
            v.put("pk", id.pk);
            v.put("sid", TrObject.shortId(id.pk));
            v.put("body", id.encode());
            took(w().insertWithOnConflict("ident", null, v, SQLiteDatabase.CONFLICT_REPLACE));
        });
    }

    @Override
    public Peer peer(byte[] pk) {
        return stored(() -> {
            try (Cursor c = w().rawQuery("SELECT * FROM peer WHERE pk = x'" + hex(pk) + "'", null)) {
                return c.moveToFirst() ? peerOf(c) : null;
            }
        });
    }

    @Override
    public List<Peer> peers() {
        return stored(() -> {
            List<Peer> out = new ArrayList<>();
            try (Cursor c = w().rawQuery("SELECT * FROM peer", null)) {
                while (c.moveToNext()) {
                    out.add(peerOf(c));
                }
            }
            return out;
        });
    }

    @Override
    public void peer(Peer p) {
        storing(() -> {
            ContentValues v = new ContentValues();
            v.put("pk", p.pk);
            v.put("out_", p.out ? 1 : 0);
            v.put("out_ver", p.outVer);
            v.put("code", p.code);
            v.put("dirty", p.dirty ? 1 : 0);
            v.put("in_", p.in ? 1 : 0);
            v.put("in_ver", p.inVer);
            v.put("declined", p.declined);
            v.put("epoch", p.epoch);
            v.put("grp", p.group);
            v.put("status_ver", p.statusVer);
            v.put("state", p.state);
            v.put("book", p.book);
            v.put("pos", p.pos);
            v.put("at", p.at);
            v.put("left_", p.left ? 1 : 0);
            v.put("alias", p.alias);
            took(w().insertWithOnConflict("peer", null, v, SQLiteDatabase.CONFLICT_REPLACE));
        });
    }

    private static Peer peerOf(Cursor c) {
        Peer p = new Peer(c.getBlob(c.getColumnIndexOrThrow("pk")));
        p.out = c.getInt(c.getColumnIndexOrThrow("out_")) != 0;
        p.outVer = c.getLong(c.getColumnIndexOrThrow("out_ver"));
        p.code = c.getInt(c.getColumnIndexOrThrow("code"));
        p.dirty = c.getInt(c.getColumnIndexOrThrow("dirty")) != 0;
        p.in = c.getInt(c.getColumnIndexOrThrow("in_")) != 0;
        p.inVer = c.getLong(c.getColumnIndexOrThrow("in_ver"));
        p.declined = c.getLong(c.getColumnIndexOrThrow("declined"));
        p.epoch = c.getInt(c.getColumnIndexOrThrow("epoch"));
        int grp = c.getColumnIndexOrThrow("grp");
        p.group = c.isNull(grp) ? null : c.getBlob(grp);
        p.statusVer = c.getLong(c.getColumnIndexOrThrow("status_ver"));
        p.state = c.getInt(c.getColumnIndexOrThrow("state"));
        p.book = c.getBlob(c.getColumnIndexOrThrow("book"));
        p.pos = c.getInt(c.getColumnIndexOrThrow("pos"));
        p.at = c.getLong(c.getColumnIndexOrThrow("at"));
        p.left = c.getInt(c.getColumnIndexOrThrow("left_")) != 0;
        String alias = c.getString(c.getColumnIndexOrThrow("alias"));
        p.alias = alias == null ? "" : alias;
        return p;
    }

    @Override
    public long cursor(int kind, byte[] shortId) {
        return stored(() -> {
            try (Cursor c = w().rawQuery("SELECT cursor FROM sub WHERE kind = " + kind + " AND sid = x'" + hex(shortId)
                    + "'", null)) {
                return c.moveToFirst() ? c.getLong(0) : 0;
            }
        });
    }

    @Override
    public void cursor(int kind, byte[] shortId, long cursor) {
        storing(() -> {
            ContentValues v = new ContentValues();
            v.put("kind", kind);
            v.put("sid", shortId);
            v.put("cursor", cursor);
            took(w().insertWithOnConflict("sub", null, v, SQLiteDatabase.CONFLICT_REPLACE));
        });
    }

    @Override
    public void forgetCursors() {
        storing(() -> {
            w().delete("sub", null, null);
        });
    }

    @Override
    public byte[] card(byte[] ref) {
        return stored(() -> {
            try (Cursor c = w().rawQuery("SELECT data FROM card WHERE ref = x'" + hex(ref) + "'", null)) {
                return c.moveToFirst() ? c.getBlob(0) : null;
            }
        });
    }

    @Override
    public void card(byte[] ref, byte[] card, boolean known) {
        storing(() -> {
            ContentValues v = new ContentValues();
            v.put("ref", ref);
            v.put("data", card);
            v.put("known", known ? 1 : 0);
            v.put("used", System.currentTimeMillis());
            took(w().insertWithOnConflict("card", null, v, SQLiteDatabase.CONFLICT_REPLACE));
        });
    }

    @Override
    public List<byte[]> unknownCards() {
        return stored(() -> {
            List<byte[]> out = new ArrayList<>();
            try (Cursor c = w().rawQuery("SELECT data FROM card WHERE known = 0", null)) {
                while (c.moveToNext()) {
                    out.add(c.getBlob(0));
                }
            }
            return out;
        });
    }

    @Override
    public boolean orphan(TrObject o) {
        return stored(() -> {
            ContentValues v = new ContentValues();
            v.put("sid", o.owner);
            v.put("raw", o.raw);
            w().insertOrThrow("orphan", null, v);
            return w().delete("orphan", "id NOT IN (SELECT id FROM orphan ORDER BY id DESC LIMIT " + ORPHANS + ")",
                    null) > 0;
        });
    }

    @Override
    public List<TrObject> orphans(byte[] shortId) {
        return stored(() -> {
            List<TrObject> out = new ArrayList<>();
            String where = "sid = x'" + hex(shortId) + "'";
            try (Cursor c = w().rawQuery("SELECT raw FROM orphan WHERE " + where + " ORDER BY id", null)) {
                while (c.moveToNext()) {
                    TrObject o = parse(c.getBlob(0));
                    if (o != null) {
                        out.add(o);
                    }
                }
            }
            w().delete("orphan", where, null);
            return out;
        });
    }

    /**
     * Once a day: expired objects; non-friends' objects (but IDENTITY) of 30 days and more; cards unused for 90 days
     * that no stored entry, no friend's status and nothing of mine ({@code mine}, refs) names; routes that have not
     * answered for 30 days; first-sight days of entries no longer mine. {@code me}: my key, {@code minute}: the
     * version clock now, {@code now}: epoch ms.
     */
    void tidy(byte[] me, java.util.Collection<byte[]> mine, long minute, long now) {
        long month = 30L * 24 * 3600_000;
        atomically(() -> {
            w().execSQL("UPDATE card SET used = " + now + " WHERE ref IN (" + refs(mine) + ")");
            w().execSQL("DELETE FROM obj WHERE exp <> 0 AND exp < " + minute);
            w().execSQL("DELETE FROM obj WHERE type <> 0 AND type <> " + Manifest.TYPE // the project's list stays
                    + " AND ver < " + (minute - 30L * 24 * 60) + " AND pk <> x'"
                    + hex(me) + "' AND pk NOT IN (SELECT pk FROM peer WHERE out_ = 1 OR in_ = 1)");
            w().execSQL("DELETE FROM card WHERE used < " + (now - 3 * month)
                    + " AND ref NOT IN (SELECT ref FROM entry) AND ref NOT IN (SELECT book FROM peer)");
            w().execSQL("DELETE FROM route WHERE ok < " + (now - month));
            w().execSQL("DELETE FROM met WHERE at < " + (now - month)
                    + " AND NOT EXISTS (SELECT 1 FROM entry e WHERE e.pk = met.pk AND e.ref = met.ref)");
            w().execSQL("DELETE FROM seen WHERE ref NOT IN (" + refs(mine) + ")");
        });
    }

    private static String refs(java.util.Collection<byte[]> refs) {
        StringBuilder s = new StringBuilder("x''");
        for (byte[] r : refs) {
            s.append(",x'").append(hex(r)).append('\'');
        }
        return s.toString();
    }

    // ---- chats ----

    @Override
    public Msg.Counters counters(byte[] pk) {
        return stored(() -> {
            try (Cursor c = w().rawQuery("SELECT ack_in, ack_out, last_n, feat FROM chat WHERE pk = x'" + hex(pk) + "'",
                    null)) {
                if (!c.moveToFirst()) {
                    return null;
                }
                Msg.Counters k = new Msg.Counters();
                k.ackIn = c.getLong(0);
                k.ackOut = c.getLong(1);
                k.lastN = c.getLong(2);
                k.feat = c.getInt(3);
                return k;
            }
        });
    }

    @Override
    public void counters(byte[] pk, Msg.Counters k) {
        storing(() -> {
            ContentValues v = new ContentValues();
            v.put("ack_in", k.ackIn);
            v.put("ack_out", k.ackOut);
            v.put("last_n", k.lastN);
            v.put("feat", k.feat);
            if (w().update("chat", v, "pk = x'" + hex(pk) + "'", null) == 0) { // the draft and marks stay
                v.put("pk", pk);
                w().insertOrThrow("chat", null, v); // a failure undoes the answer's transaction, never half of it
            }
        });
    }

    @Override
    public List<byte[]> chats() {
        return stored(() -> {
            List<byte[]> out = new ArrayList<>();
            try (Cursor c = w().rawQuery("SELECT pk FROM chat", null)) {
                while (c.moveToNext()) {
                    out.add(c.getBlob(0));
                }
            }
            return out;
        });
    }

    @Override
    public List<Msg.Row> outbox(byte[] pk) {
        return stored(() -> {
            return rows("pk = x'" + hex(pk) + "' AND mine = 1 AND state < " + Msg.DELIVERED, "n IS NULL, n, id", -1);
        });
    }

    @Override
    public Msg.Row message(byte[] pk, boolean mine, long n) {
        return stored(() -> {
            if (n <= 0) {
                return null; // an unnumbered row is none of a number
            }
            List<Msg.Row> out = rows("pk = x'" + hex(pk) + "' AND mine = " + (mine ? 1 : 0) + " AND n = " + n, "id", 1);
            return out.isEmpty() ? null : out.get(0);
        });
    }

    /** The newest {@code limit} messages of the chat with {@code pk} as shown (none withdrawn, retired), oldest 1st. */
    List<Msg.Row> page(byte[] pk, int limit) {
        List<Msg.Row> out = rows("pk = x'" + hex(pk) + "' AND NOT (mine = 1 AND state IN (" + Msg.WITHDRAWN + ", "
                + Msg.RETIRED + "))", "id DESC", limit);
        java.util.Collections.reverse(out);
        return out;
    }

    /** Message {@code id}, null when gone. */
    Msg.Row message(long id) {
        List<Msg.Row> out = rows("id = " + id, "id", 1);
        return out.isEmpty() ? null : out.get(0);
    }

    /** Messages {@code from} on of the chat with {@code pk}, of one side, oldest first, {@code limit} at most. */
    List<Msg.Row> after(byte[] pk, boolean mine, long from, int limit) {
        return rows("pk = x'" + hex(pk) + "' AND mine = " + (mine ? 1 : 0) + " AND id >= " + from, "id", limit);
    }

    private List<Msg.Row> rows(String where, String order, int limit) {
        List<Msg.Row> out = new ArrayList<>();
        try (Cursor c = w().rawQuery("SELECT id, pk, mine, n, kind, body, at, state, ver FROM msg WHERE " + where
                + " ORDER BY " + order + (limit < 0 ? "" : " LIMIT " + limit), null)) {
            while (c.moveToNext()) {
                out.add(new Msg.Row(c.getLong(0), c.getBlob(1), c.getInt(2) != 0, c.isNull(3) ? 0 : c.getLong(3),
                        c.getInt(4), c.getBlob(5), c.getLong(6), c.getInt(7), c.getLong(8)));
            }
        }
        return out;
    }

    @Override
    public boolean message(Msg.Row r) {
        return stored(() -> {
            ContentValues v = new ContentValues();
            v.put("pk", r.pk);
            v.put("mine", r.mine ? 1 : 0);
            if (r.n != 0) {
                v.put("n", r.n);
            }
            v.put("kind", r.kind);
            v.put("body", r.body);
            v.put("at", r.at);
            v.put("state", r.state);
            v.put("ver", r.ver);
            r.id = w().insertWithOnConflict("msg", null, v, SQLiteDatabase.CONFLICT_IGNORE);
            return r.id != -1;
        });
    }

    @Override
    public void update(Msg.Row r) {
        storing(() -> {
            w().execSQL(updateSql(r));
        });
    }

    /** Unnumbered (n 0 here) is NULL in the table, as on insert: never a number 0 that an ack covers or two rows share. */
    static String updateSql(Msg.Row r) {
        return "UPDATE msg SET n = " + (r.n > 0 ? String.valueOf(r.n) : "NULL") + ", state = " + r.state + ", ver = "
                + r.ver + " WHERE id = " + r.id;
    }

    @Override
    public void accepted(byte[] pk, long ver) {
        storing(() -> {
            w().execSQL("UPDATE msg SET state = " + Msg.SENT + " WHERE pk = x'" + hex(pk) + "' AND mine = 1 AND ver = "
                    + ver + " AND state = " + Msg.QUEUED);
        });
    }

    @Override
    public void delivered(byte[] pk, long n) {
        storing(() -> {
            w().execSQL(deliveredSql(pk, n));
        });
    }

    /** An ack covers numbered rows only: one waiting for its number is not delivered by any; withdrawn, retired stay. */
    static String deliveredSql(byte[] pk, long n) {
        return "UPDATE msg SET state = " + Msg.DELIVERED + " WHERE pk = x'" + hex(pk) + "' AND mine = 1 AND n IS NOT NULL"
                + " AND n > 0 AND n <= " + n + " AND state < " + Msg.DELIVERED;
    }

    @Override
    public void forget(byte[] pk, long id) {
        storing(() -> {
            String which = "pk = x'" + hex(pk) + "'" + (id < 0 ? "" : " AND id = " + id);
            // a message of mine, delivered or not, keeps its number as a deletion: no older window brings it back
            w().execSQL("UPDATE msg SET state = " + Msg.WITHDRAWN + " WHERE " + which + " AND mine = 1 AND state <> "
                    + Msg.RETIRED);
            w().execSQL("DELETE FROM msg WHERE " + which + " AND mine = 0");
        });
    }

    /**
     * Their messages to me in the chat with {@code pk} are read, up to row {@code upTo} (the newest shown): one that
     * came after stays unread.
     */
    void read(byte[] pk, long upTo) {
        w().execSQL("UPDATE msg SET state = " + Msg.READ + " WHERE pk = x'" + hex(pk) + "' AND mine = 0 AND state = "
                + Msg.UNREAD + " AND id <= " + upTo);
    }

    /**
     * Unread messages by key in hex: their texts (a part counts with its last), books and messages of a later app;
     * not reactions, nor what is hidden.
     */
    Map<String, Integer> unread() {
        Map<String, Integer> out = new java.util.HashMap<>();
        try (Cursor c = w().rawQuery("SELECT pk, COUNT(*) FROM msg WHERE mine = 0 AND state = " + Msg.UNREAD
                + " AND kind NOT IN (" + Msg.PART + ", " + Msg.REACTION + ") AND kind < " + Msg.HIDDEN
                + " GROUP BY pk", null)) {
            while (c.moveToNext()) {
                out.put(Books.hex(c.getBlob(0)), c.getInt(1));
            }
        }
        return out;
    }

    /** The friends I wrote to and who have not acknowledged it all: their chats are open. */
    List<byte[]> waiting() {
        List<byte[]> out = new ArrayList<>();
        try (Cursor c = w().rawQuery("SELECT DISTINCT pk FROM msg WHERE mine = 1 AND state < " + Msg.DELIVERED,
                null)) {
            while (c.moveToNext()) {
                out.add(c.getBlob(0));
            }
        }
        return out;
    }

    /** The drafts by key in hex (none for an empty one). */
    Map<String, String> drafts() {
        Map<String, String> out = new java.util.HashMap<>();
        try (Cursor c = w().rawQuery("SELECT pk, draft FROM chat WHERE draft IS NOT NULL AND draft <> ''", null)) {
            while (c.moveToNext()) {
                out.put(Books.hex(c.getBlob(0)), c.getString(1));
            }
        }
        return out;
    }

    /** Keeps the draft of the chat with {@code pk}; empty for none. */
    void draft(byte[] pk, String draft) {
        ContentValues v = new ContentValues();
        v.put("draft", draft);
        if (w().update("chat", v, "pk = x'" + hex(pk) + "'", null) == 0) {
            v.put("pk", pk);
            w().insertOrThrow("chat", null, v);
        }
    }

    // ---- the notifications' marks (Notices) ----

    /** Their messages above row {@code after}, oldest first, {@code limit} at most. */
    List<Notices.Incoming> incoming(long after, int limit) {
        List<Notices.Incoming> out = new ArrayList<>();
        try (Cursor c = w().rawQuery("SELECT pk, id, kind FROM msg WHERE mine = 0 AND id > " + after
                + " ORDER BY id LIMIT " + limit, null)) {
            while (c.moveToNext()) {
                out.add(new Notices.Incoming(Books.hex(c.getBlob(0)), c.getLong(1), c.getInt(2) == Msg.REACTION));
            }
        }
        return out;
    }

    /** The highest message row id there is (0 none). */
    long lastRow() {
        try (Cursor c = w().rawQuery("SELECT MAX(id) FROM msg", null)) {
            return c.moveToFirst() && !c.isNull(0) ? c.getLong(0) : 0;
        }
    }

    /** Their unread rows of the chat with {@code pk}, reactions too, oldest first, the newest {@code limit}. */
    List<Msg.Row> unreadRows(byte[] pk, int limit) {
        List<Msg.Row> out = rows("pk = x'" + hex(pk) + "' AND mine = 0 AND state = " + Msg.UNREAD, "id DESC", limit);
        java.util.Collections.reverse(out);
        return out;
    }

    /** The chats (key in hex) with an unread row of theirs, reactions too. */
    java.util.Set<String> unreadChats() {
        java.util.Set<String> out = new java.util.HashSet<>();
        try (Cursor c = w().rawQuery("SELECT DISTINCT pk FROM msg WHERE mine = 0 AND state = " + Msg.UNREAD, null)) {
            while (c.moveToNext()) {
                out.add(Books.hex(c.getBlob(0)));
            }
        }
        return out;
    }

    /** Every person's marks, by key in hex. */
    Map<String, Notices.Mark> notes() {
        Map<String, Notices.Mark> out = new java.util.HashMap<>();
        try (Cursor c = w().rawQuery("SELECT pk, note_req, note_rel, note_book, note_at FROM chat", null)) {
            while (c.moveToNext()) {
                Notices.Mark m = new Notices.Mark();
                m.req = c.getLong(1);
                m.rel = c.getInt(2);
                m.book = c.isNull(3) ? "" : Books.hex(c.getBlob(3));
                m.at = c.getLong(4);
                out.put(Books.hex(c.getBlob(0)), m);
            }
        }
        return out;
    }

    /** Keeps {@code pk}'s marks; the chat's numbers and draft stay. */
    void note(byte[] pk, Notices.Mark m) {
        ContentValues v = new ContentValues();
        v.put("note_req", m.req);
        v.put("note_rel", m.rel);
        if (m.book.isEmpty()) {
            v.putNull("note_book");
        } else {
            v.put("note_book", Books.bytes(m.book));
        }
        v.put("note_at", m.at);
        if (w().update("chat", v, "pk = x'" + hex(pk) + "'", null) == 0) {
            v.put("pk", pk);
            w().insertOrThrow("chat", null, v);
        }
    }

    // ---- routes ----

    void route(String net, String id, long ok, boolean lenient) {
        ContentValues v = new ContentValues();
        v.put("net", net);
        v.put("id", id);
        v.put("ok", ok);
        v.put("lenient", lenient ? 1 : 0);
        took(w().insertWithOnConflict("route", null, v, SQLiteDatabase.CONFLICT_REPLACE));
    }

    void routes(Routes into) {
        try (Cursor c = w().rawQuery("SELECT net, id, ok, lenient FROM route", null)) {
            while (c.moveToNext()) {
                into.remember(c.getString(0), c.getString(1), c.getLong(2), c.getInt(3) != 0);
            }
        }
    }

    private static TrObject parse(byte[] raw) {
        try {
            return TrObject.parse(raw);
        } catch (TrException e) {
            return null;
        }
    }

    private static Identity identityOf(byte[] body) {
        try {
            return Identity.decode(body);
        } catch (TrException e) {
            return null;
        }
    }

    /** Blobs go into the SQL as literals: the platform binds only strings, and these are our own bytes in hex. */
    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(2 * b.length);
        for (byte x : b) {
            s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        return s.toString();
    }
}
