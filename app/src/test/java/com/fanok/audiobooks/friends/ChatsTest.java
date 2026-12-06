package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.friends.core.Msg;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** A chat's rows as the screens get them, the chat's pace, the adds kept for a connection. */
public class ChatsTest {

    private static final byte[] PK = {1, 2, 3};
    private long id;

    private Msg.Row row(boolean mine, long n, int kind, byte[] body, int state) {
        return new Msg.Row(++id, PK, mine, n, kind, body, 1000 * (n == 0 ? 100 : n), state, mine && n > 0 ? 7 : 0);
    }

    @Test
    public void partsGlueReactionsAttachAndTheUnknownSaysUpdate() {
        List<Msg.Row> rows = new ArrayList<>(Arrays.asList(
                row(true, 10, Msg.PART, Msg.text("Привет, "), Msg.DELIVERED),
                row(true, 11, Msg.TEXT, Msg.text("Борис!"), Msg.SENT),
                row(false, 12, Msg.TEXT, Msg.text("Здравствуй"), Msg.UNREAD),
                row(false, 13, Msg.REACTION, Msg.reaction(Msg.YOURS, 10, null, "❤"), Msg.UNREAD),
                row(false, 14, Msg.REACTION, Msg.reaction(Msg.YOURS, 10, null, "👍"), Msg.UNREAD), // the latest
                row(true, 15, Msg.REACTION, Msg.reaction(Msg.YOURS, 12, null, "😂"), Msg.SENT),
                row(true, 16, Msg.REACTION, Msg.reaction(Msg.YOUR_BOOK, 0, new byte[] {9, 9, 9, 9, 9, 9}, "🎧"),
                        Msg.SENT),
                row(false, 17, 77, new byte[] {1}, Msg.UNREAD), // a kind of a later app
                row(false, 18, Msg.HIDDEN | 5, new byte[] {1}, Msg.UNREAD), // hidden
                row(false, 19, Msg.TEXT, new byte[] {9, 1}, Msg.READ), // an enc of a later app
                row(false, 20, Msg.PART, Msg.text("начало…"), Msg.UNREAD), // its end has not come
                row(true, 0, Msg.TEXT, Msg.text("ещё не ушло"), Msg.QUEUED)));
        List<Friends.Message> m = Chats.messages(rows);
        assertEquals(7, m.size());
        Friends.Message mine = m.get(0);
        assertEquals("Привет, Борис!", mine.text);
        assertEquals(Friends.Delivery.SENT, mine.delivery); // the least of its parts
        assertEquals("👍", mine.theirReaction);
        assertEquals("", mine.myReaction);
        Friends.Message theirs = m.get(1);
        assertEquals("Здравствуй", theirs.text);
        assertTrue(theirs.unread);
        assertEquals("😂", theirs.myReaction);
        Friends.Message book = m.get(2);
        assertEquals(Friends.Kind.BOOK_REACTION, book.kind);
        assertEquals("090909090909", book.ref);
        assertEquals(Friends.Kind.UPDATE, m.get(3).kind);
        assertEquals(Friends.Kind.UPDATE, m.get(4).kind);
        assertEquals("начало…", m.get(5).text);
        assertTrue(m.get(5).partial);
        assertEquals(Friends.Delivery.QUEUED, m.get(6).delivery);

        rows.add(row(false, 21, Msg.REACTION, Msg.reaction(Msg.YOURS, 10, null, ""), Msg.UNREAD)); // taken back
        rows.add(row(true, 22, Msg.REACTION, Msg.reaction(Msg.YOUR_BOOK, 0, new byte[] {9, 9, 9, 9, 9, 9}, ""),
                Msg.SENT));
        m = Chats.messages(rows);
        assertEquals("", m.get(0).theirReaction);
        assertEquals(6, m.size());
        for (Friends.Message x : m) {
            assertFalse(x.kind == Friends.Kind.BOOK_REACTION); // the book's reaction is gone
        }
    }

    @Test
    public void messagesAreInTheOrderTheyCameNotTheOrderTheyWereWritten() {
        id = 0;
        List<Msg.Row> rows = new ArrayList<>(Arrays.asList(
                new Msg.Row(1, PK, false, 5, Msg.TEXT, Msg.text("первое"), 50_000, Msg.READ, 0),
                new Msg.Row(2, PK, true, 6, Msg.TEXT, Msg.text("ответ"), 60_000, Msg.SENT, 7),
                new Msg.Row(3, PK, false, 7, Msg.PART, Msg.text("длин"), 70_000, Msg.UNREAD, 0),
                new Msg.Row(4, PK, false, 9, Msg.TEXT, Msg.text("позже"), 90_000, Msg.UNREAD, 0),
                new Msg.Row(5, PK, false, 8, Msg.TEXT, Msg.text("ное"), 70_000, Msg.UNREAD, 0), // the long one's end
                // written long before all of them, come only now (it waited on a phone without a connection)
                new Msg.Row(6, PK, false, 1, Msg.TEXT, Msg.text("опоздавшее"), 1_000, Msg.UNREAD, 0)));
        List<Friends.Message> m = Chats.messages(rows);
        assertEquals(Arrays.asList("первое", "ответ", "позже", "длинное", "опоздавшее"),
                Arrays.asList(m.get(0).text, m.get(1).text, m.get(2).text, m.get(3).text, m.get(4).text));
        // the row a message is read up to never goes down the list: nothing below what is on screen is read with it
        for (int i = 1; i < m.size(); i++) {
            assertTrue(m.get(i).last > m.get(i - 1).last);
        }
        assertEquals(3, m.get(3).id); // the long text is named by its first row, and stands where its last came
        assertEquals(5, m.get(3).last);
    }

    @Test
    public void aChatOnScreenIsLively() {
        Rhythm r = Rhythm.LIVELY;
        assertEquals(10_000, r.round(true, true, false, true, 1, true, true));
        assertEquals(20_000, r.round(true, true, false, false, 1, true, true)); // not caught up: calm
        assertEquals(20_000, Rhythm.CALM.round(true, true, false, true, 1, true, false));
        assertEquals(30_000, r.round(false, true, false, true, 1, false, true)); // in front, a message lately
        assertEquals(r.round(false, true, false, true, 1), r.round(false, true, false, true, 1, false, false));
        assertEquals(Long.MAX_VALUE, r.round(false, false, false, true, 1, true, true)); // behind: as ever
        assertEquals(60_000, r.round(true, true, false, true, 3, true, true)); // a busy round rests
    }

    @Test
    public void addsKeptForAConnectionReadOldAndNewLines() {
        Map<String, String[]> lines = Engine.lines("K3F9-T7QA\tБорис\nX\n\nAB12-CD34\tВера\tПривет\t123\n"
                .getBytes(StandardCharsets.UTF_8));
        assertEquals(Arrays.asList("K3F9-T7QA", "AB12-CD34"), new ArrayList<>(lines.keySet()));
        assertEquals("Борис", lines.get("K3F9-T7QA")[1]); // as 8.6 kept it
        assertEquals("Привет", lines.get("AB12-CD34")[2]);
        assertFalse(lines.containsKey("X"));
    }
}
