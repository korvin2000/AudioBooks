package com.fanok.audiobooks.friends;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import com.fanok.audiobooks.friends.core.Identity;
import com.fanok.audiobooks.friends.core.Manifest;
import com.fanok.audiobooks.friends.core.Peer;
import com.fanok.audiobooks.friends.core.Shelf;
import com.fanok.audiobooks.friends.core.Status;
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

    private SQLiteDatabase w() {
        return getWritableDatabase();
    }

    @Override
    public void atomically(Runnable body) {
        SQLiteDatabase db = w();
        db.beginTransaction();
        try {
            body.run();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public byte[] value(String key) {
        try (Cursor c = w().rawQuery("SELECT v FROM kv WHERE k = ?", new String[] {key})) {
            return c.moveToFirst() ? c.getBlob(0) : null;
        }
    }

    @Override
    public void value(String key, byte[] value) {
        if (value == null) {
            w().delete("kv", "k = ?", new String[] {key});
        } else {
            ContentValues v = new ContentValues();
            v.put("k", key);
            v.put("v", value);
            w().insertWithOnConflict("kv", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        }
    }

    @Override
    public TrObject object(String stream) {
        try (Cursor c = w().rawQuery("SELECT raw FROM obj WHERE stream = ?", new String[] {stream})) {
            return c.moveToFirst() ? parse(c.getBlob(0)) : null;
        }
    }

    @Override
    public void object(String stream, byte[] pk, TrObject o, boolean known) {
        ContentValues v = new ContentValues();
        v.put("stream", stream);
        v.put("pk", pk);
        v.put("type", o.type);
        v.put("ver", o.ver);
        v.put("exp", o.expiry());
        v.put("raw", o.raw);
        v.put("known", known ? o.ver : -1);
        w().insertWithOnConflict("obj", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    @Override
    public void known(String stream, long ver) {
        w().execSQL("UPDATE obj SET known = max(known, ?) WHERE stream = ?", new Object[] {ver, stream});
    }

    @Override
    public Map<String, TrObject> unknown(Collection<byte[]> pks) {
        Map<String, TrObject> out = new LinkedHashMap<>();
        for (byte[] pk : pks) {
            try (Cursor c = w().rawQuery("SELECT stream, raw FROM obj WHERE pk = x'" + hex(pk) + "' AND known < ver",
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
    }

    @Override
    public Map<String, TrObject> objects(byte[] pk, long type) {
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
    }

    @Override
    public void entries(byte[] pk, int list, int page, List<Shelf.Entry> entries) {
        atomically(() -> {
            w().execSQL("DELETE FROM entry WHERE pk = x'" + hex(pk) + "' AND list = " + list + " AND page = " + page);
            for (Shelf.Entry e : entries) {
                ContentValues v = new ContentValues();
                v.put("pk", pk);
                v.put("list", list);
                v.put("page", page);
                v.put("ref", e.ref);
                v.put("pct", e.pct);
                v.put("day", e.day);
                w().insert("entry", null, v);
            }
        });
        shelvesVersion++;
    }

    @Override
    public void forgetEntries(byte[] pk) {
        w().execSQL("DELETE FROM entry WHERE pk = x'" + hex(pk) + "'");
        shelvesVersion++;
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
        w().execSQL("UPDATE obj SET known = -1");
    }

    @Override
    public Identity identity(byte[] pk) {
        try (Cursor c = w().rawQuery("SELECT body FROM ident WHERE pk = x'" + hex(pk) + "'", null)) {
            return c.moveToFirst() ? identityOf(c.getBlob(0)) : null;
        }
    }

    @Override
    public List<Identity> identities(byte[] shortId) {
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
    }

    @Override
    public void identity(Identity id) {
        ContentValues v = new ContentValues();
        v.put("pk", id.pk);
        v.put("sid", TrObject.shortId(id.pk));
        v.put("body", id.encode());
        w().insertWithOnConflict("ident", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    @Override
    public Peer peer(byte[] pk) {
        try (Cursor c = w().rawQuery("SELECT * FROM peer WHERE pk = x'" + hex(pk) + "'", null)) {
            return c.moveToFirst() ? peerOf(c) : null;
        }
    }

    @Override
    public List<Peer> peers() {
        List<Peer> out = new ArrayList<>();
        try (Cursor c = w().rawQuery("SELECT * FROM peer", null)) {
            while (c.moveToNext()) {
                out.add(peerOf(c));
            }
        }
        return out;
    }

    @Override
    public void peer(Peer p) {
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
        w().insertWithOnConflict("peer", null, v, SQLiteDatabase.CONFLICT_REPLACE);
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
        try (Cursor c = w().rawQuery("SELECT cursor FROM sub WHERE kind = " + kind + " AND sid = x'" + hex(shortId)
                + "'", null)) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        }
    }

    @Override
    public void cursor(int kind, byte[] shortId, long cursor) {
        ContentValues v = new ContentValues();
        v.put("kind", kind);
        v.put("sid", shortId);
        v.put("cursor", cursor);
        w().insertWithOnConflict("sub", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    @Override
    public void forgetCursors() {
        w().delete("sub", null, null);
    }

    @Override
    public byte[] card(byte[] ref) {
        try (Cursor c = w().rawQuery("SELECT data FROM card WHERE ref = x'" + hex(ref) + "'", null)) {
            return c.moveToFirst() ? c.getBlob(0) : null;
        }
    }

    @Override
    public void card(byte[] ref, byte[] card, boolean known) {
        ContentValues v = new ContentValues();
        v.put("ref", ref);
        v.put("data", card);
        v.put("known", known ? 1 : 0);
        v.put("used", System.currentTimeMillis());
        w().insertWithOnConflict("card", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    @Override
    public List<byte[]> unknownCards() {
        List<byte[]> out = new ArrayList<>();
        try (Cursor c = w().rawQuery("SELECT data FROM card WHERE known = 0", null)) {
            while (c.moveToNext()) {
                out.add(c.getBlob(0));
            }
        }
        return out;
    }

    @Override
    public boolean orphan(TrObject o) {
        ContentValues v = new ContentValues();
        v.put("sid", o.owner);
        v.put("raw", o.raw);
        w().insert("orphan", null, v);
        return w().delete("orphan", "id NOT IN (SELECT id FROM orphan ORDER BY id DESC LIMIT " + ORPHANS + ")",
                null) > 0;
    }

    @Override
    public List<TrObject> orphans(byte[] shortId) {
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

    // ---- routes ----

    void route(String net, String id, long ok, boolean lenient) {
        ContentValues v = new ContentValues();
        v.put("net", net);
        v.put("id", id);
        v.put("ok", ok);
        v.put("lenient", lenient ? 1 : 0);
        w().insertWithOnConflict("route", null, v, SQLiteDatabase.CONFLICT_REPLACE);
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
