package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.friends.core.Msg;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.Test;

/**
 * The chats' tables come with an open, the database's version left at 2 (an 8.6 app the user goes back to opens it
 * as ever): on friends.db as 8.6.4 left it, in a real SQLite.
 */
public class DbChatsTest {

    /** friends.db of 8.6.4: Db.onCreate and onUpgrade to 2, as shipped. */
    private static final String[] V864 = {
        "CREATE TABLE kv (k TEXT PRIMARY KEY, v BLOB NOT NULL)",
        "CREATE TABLE obj (stream TEXT PRIMARY KEY, pk BLOB NOT NULL, type INTEGER NOT NULL, ver INTEGER NOT NULL,"
                + " exp INTEGER NOT NULL, raw BLOB NOT NULL, known INTEGER NOT NULL)",
        "CREATE INDEX obj_pk ON obj (pk)",
        "CREATE TABLE ident (pk BLOB PRIMARY KEY, sid BLOB NOT NULL, body BLOB NOT NULL)",
        "CREATE INDEX ident_sid ON ident (sid)",
        "CREATE TABLE peer (pk BLOB PRIMARY KEY, out_ INTEGER, out_ver INTEGER, code INTEGER, dirty INTEGER,"
                + " in_ INTEGER, in_ver INTEGER, declined INTEGER, epoch INTEGER, grp BLOB, status_ver INTEGER,"
                + " state INTEGER, book BLOB, pos INTEGER, at INTEGER, left_ INTEGER, alias TEXT)",
        "CREATE TABLE sub (kind INTEGER NOT NULL, sid BLOB NOT NULL, cursor INTEGER NOT NULL, PRIMARY KEY (kind, sid))",
        "CREATE TABLE card (ref BLOB PRIMARY KEY, data BLOB NOT NULL, known INTEGER NOT NULL, used INTEGER NOT NULL)",
        "CREATE TABLE orphan (id INTEGER PRIMARY KEY AUTOINCREMENT, sid BLOB NOT NULL, raw BLOB NOT NULL)",
        "CREATE TABLE route (net TEXT NOT NULL, id TEXT NOT NULL, ok INTEGER NOT NULL, lenient INTEGER NOT NULL,"
                + " PRIMARY KEY (net, id))",
        "CREATE TABLE entry (pk BLOB NOT NULL, list INTEGER NOT NULL, page INTEGER NOT NULL, ref BLOB NOT NULL,"
                + " pct INTEGER NOT NULL, day INTEGER NOT NULL)",
        "CREATE INDEX entry_page ON entry (pk, list, page)",
        "CREATE TABLE seen (list INTEGER NOT NULL, ref BLOB NOT NULL, day INTEGER NOT NULL, PRIMARY KEY (list, ref))",
        "CREATE TABLE met (pk BLOB NOT NULL, ref BLOB NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (pk, ref))",
    };

    private static long one(Statement s, String sql) throws SQLException {
        try (ResultSet r = s.executeQuery(sql)) {
            assertTrue(sql, r.next());
            return r.getLong(1);
        }
    }

    private static String message(int mine, String n) {
        return "INSERT OR IGNORE INTO msg (pk, mine, n, kind, body, at, state, ver) VALUES (x'01', " + mine + ", " + n
                + ", 0, x'0161', 0, 0, 1)";
    }

    @Test
    public void anOpenAddsTheChatsAndLeavesTheRestAndTheVersion() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement s = c.createStatement()) {
            for (String sql : V864) {
                s.execute(sql);
            }
            s.execute("PRAGMA user_version = 2");
            s.execute("INSERT INTO kv VALUES ('nick', x'd091')");
            s.execute("INSERT INTO peer (pk, out_, in_, alias) VALUES (x'01', 1, 1, 'Боря')");
            for (int open = 0; open < 2; open++) { // every open
                for (String sql : Db.CHATS) {
                    s.execute(sql);
                }
            }
            assertEquals(2, one(s, "PRAGMA user_version"));
            assertEquals(1, one(s, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'msg'"));
            assertEquals(1, one(s, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'chat'"));
            assertEquals(1, one(s, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'msg_pk'"));
            assertEquals(1, one(s, "SELECT COUNT(*) FROM kv WHERE k = 'nick'"));
            assertEquals(1, one(s, "SELECT COUNT(*) FROM peer WHERE alias = 'Боря'"));

            // one message per chat, side and number; mine not numbered yet, as many as written
            assertEquals(1, s.executeUpdate(message(0, "5")));
            assertEquals(0, s.executeUpdate(message(0, "5")));
            assertEquals(1, s.executeUpdate(message(1, "5")));
            assertEquals(1, s.executeUpdate(message(1, "NULL")));
            assertEquals(1, s.executeUpdate(message(1, "NULL")));
            assertEquals(4, one(s, "SELECT COUNT(*) FROM msg"));

            // a chat's numbers start at 0 and outlive its rows
            s.execute("INSERT INTO chat (pk, draft) VALUES (x'01', 'черновик')");
            assertEquals(0, one(s, "SELECT ack_in + ack_out + last_n + feat + note_req + note_rel + note_at"
                    + " FROM chat"));
            s.execute("DELETE FROM msg WHERE pk = x'01'");
            assertEquals(1, one(s, "SELECT COUNT(*) FROM chat WHERE draft = 'черновик'"));
        }
    }

    private static Msg.Row row(long id, long n, int state, long ver) {
        return new Msg.Row(id, new byte[] {1}, true, n, 0, new byte[0], 0, state, ver);
    }

    /** ChatSync.merge displacing mine, as Db writes it: unnumbered again is NULL, which no ack covers. */
    @Test
    public void aDisplacedMessageIsUnnumberedAgainAndNoAckDeliversIt() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement s = c.createStatement()) {
            for (String sql : Db.CHATS) {
                s.execute(sql);
            }
            s.execute(message(1, "7")); // row 1
            s.execute(message(1, "8")); // row 2
            s.execute(Db.updateSql(row(1, 0, Msg.QUEUED, 0))); // the other install's took 7
            s.execute(Db.updateSql(row(2, 0, Msg.QUEUED, 0))); // and 8: a second one waiting, no clash
            assertEquals(2, one(s, "SELECT COUNT(*) FROM msg WHERE n IS NULL AND state = " + Msg.QUEUED));
            s.execute(Db.deliveredSql(new byte[] {1}, 100)); // an ack past both: they did not go yet
            assertEquals(2, one(s, "SELECT COUNT(*) FROM msg WHERE state = " + Msg.QUEUED));

            s.execute(Db.updateSql(row(1, 9, Msg.SENT, 3))); // numbered anew, sent: now an ack reaches it
            s.execute(Db.deliveredSql(new byte[] {1}, 9));
            assertEquals(Msg.DELIVERED, one(s, "SELECT state FROM msg WHERE id = 1"));
            assertEquals(Msg.QUEUED, one(s, "SELECT state FROM msg WHERE id = 2"));
        }
    }
}
