package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.friends.core.Peer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** What a round notifies, decided against the marks (plan 8.7 §6.1). */
public class NoticesTest {

    private static final long NOW = 1_800_000_000_000L;
    private static final long H = 3600_000L;

    private final Notices notices = new Notices();
    private final Map<String, Notices.Mark> marks = new HashMap<>();

    private static Notices.Seen seen(String id, int relation, long inVer) {
        return new Notices.Seen(id, relation, inVer, "", false, 0);
    }

    private static Notices.Seen playing(String id, String book, long at) {
        return new Notices.Seen(id, Peer.FRIEND, 0, book, true, at);
    }

    private static Notices.Incoming row(String id, long row, boolean reaction) {
        return new Notices.Incoming(id, row, reaction);
    }

    /** One round with the marks kept as the engine keeps them. */
    private Notices.Result round(boolean first, List<Notices.Seen> people, List<Notices.Incoming> incoming,
            long msgMark, long lastRow, List<Friends.AddOutcome> adds, long addMark, String chatOn,
            boolean requestsOn, boolean listening, long now) {
        Notices.Result r = notices.decide(first, people, marks, incoming, msgMark, lastRow, adds, addMark, chatOn,
                requestsOn, listening, now);
        marks.putAll(r.marks);
        return r;
    }

    private Notices.Result people(boolean requestsOn, boolean listening, long now, Notices.Seen... people) {
        return round(false, Arrays.asList(people), Collections.<Notices.Incoming>emptyList(), 0, 0,
                Collections.<Friends.AddOutcome>emptyList(), 0, null, requestsOn, listening, now);
    }

    private static String kinds(Notices.Result r) {
        List<String> out = new ArrayList<>();
        for (Notices.Notice n : r.post) {
            out.add(n.kind + ":" + n.id + (n.alert ? "!" : ""));
        }
        return String.join(" ", out);
    }

    /** A chat's buttons name the newest row shown: a newer notification's are other intents, never collapsed. */
    @Test
    public void aChatButtonNamesTheNewestRowItShows() {
        assertEquals("READ/ab12/41", Notices.actionPath("READ", "ab12", 41));
        assertFalse(Notices.actionPath("READ", "ab12", 41).equals(Notices.actionPath("READ", "ab12", 42)));
        assertFalse(Notices.actionPath("READ", "ab12", 41).equals(Notices.actionPath("REPLY", "ab12", 41)));
        assertTrue(Notices.redraw(41, 45)); // rows came after what it showed: drawn again
        assertFalse(Notices.redraw(41, 41));
        assertFalse(Notices.redraw(41, 0)); // none left unread: it goes
    }

    @Test
    public void theFirstRunOnlySetsTheMarks() {
        Notices.Result r = round(true, Arrays.asList(seen("a", Peer.INCOMING, 5), seen("b", Peer.OUTGOING, 0),
                seen("c", Peer.FRIEND, 0), playing("d", "0102", NOW)), Arrays.asList(row("c", 7, false)), 0, 42,
                Collections.singletonList(new Friends.AddOutcome("Ира", "K3F9-T7QA", Friends.Added.NOT_FOUND, NOW)),
                0, null, false, true, NOW);
        assertEquals("", kinds(r));
        assertEquals(42, r.msg);
        assertEquals(NOW, r.add);
        assertEquals(5, marks.get("a").req);
        assertEquals(Notices.REL_ASKED, marks.get("b").rel);
        assertEquals(Notices.REL_FRIEND, marks.get("c").rel);
        assertEquals("0102", marks.get("d").book);
        assertEquals(0, marks.get("d").at); // nothing told: the 6 h are not used up
    }

    @Test
    public void aRequestIsToldOncePerVersion() {
        assertEquals("REQUEST:a!", kinds(people(false, false, NOW, seen("a", Peer.INCOMING, 5))));
        assertEquals("", kinds(people(false, false, NOW, seen("a", Peer.INCOMING, 5))));
        assertEquals("REQUEST:a!", kinds(people(false, false, NOW, seen("a", Peer.INCOMING, 6))));
    }

    @Test
    public void aRequestIsNotToldWhileTheListIsOnScreenButItsMarkMoves() {
        assertEquals("", kinds(people(true, false, NOW, seen("a", Peer.INCOMING, 5))));
        assertEquals(5, marks.get("a").req);
        assertEquals("", kinds(people(false, false, NOW, seen("a", Peer.INCOMING, 5))));
    }

    @Test
    public void myRequestTurnedFriendshipIsTold() {
        assertEquals("", kinds(people(false, false, NOW, seen("b", Peer.OUTGOING, 0))));
        assertEquals("FRIEND:b!", kinds(people(false, false, NOW, seen("b", Peer.FRIEND, 3))));
        assertEquals("", kinds(people(false, false, NOW, seen("b", Peer.FRIEND, 3))));
    }

    @Test
    public void acceptingTheirRequestIsNotToldBack() {
        people(false, false, NOW, seen("a", Peer.INCOMING, 5));
        assertEquals("", kinds(people(false, false, NOW, seen("a", Peer.FRIEND, 5))));
        assertEquals(Notices.REL_FRIEND, marks.get("a").rel);
    }

    @Test
    public void aFriendshipEndedAndAskedAgainIsToldAgain() {
        people(false, false, NOW, seen("b", Peer.OUTGOING, 0));
        people(false, false, NOW, seen("b", Peer.FRIEND, 3));
        people(false, false, NOW, seen("b", Peer.NONE, 3));
        assertEquals(Notices.REL_NONE, marks.get("b").rel);
        people(false, false, NOW, seen("b", Peer.OUTGOING, 3));
        assertEquals("FRIEND:b!", kinds(people(false, false, NOW, seen("b", Peer.FRIEND, 4))));
    }

    @Test
    public void newMessagesAboveTheMarkAreToldPerChatAndReactionsAreSilent() {
        Notices.Result r = round(false, Collections.<Notices.Seen>emptyList(), Arrays.asList(row("a", 11, false),
                row("a", 12, true), row("b", 13, true), row("c", 9, false)), 10, 0,
                Collections.<Friends.AddOutcome>emptyList(), 0, null, false, false, NOW);
        assertEquals("MESSAGE:a! MESSAGE:b", kinds(r));
        assertEquals(13, r.msg);
    }

    @Test
    public void theChatOnScreenIsNotToldButTheMarkMoves() {
        Notices.Result r = round(false, Collections.<Notices.Seen>emptyList(), Arrays.asList(row("a", 11, false)),
                10, 0, Collections.<Friends.AddOutcome>emptyList(), 0, "a", false, false, NOW);
        assertEquals("", kinds(r));
        assertEquals(11, r.msg);
    }

    @Test
    public void aChatSoundsAgainOnlyAfterAMinute() {
        List<Friends.AddOutcome> none = Collections.emptyList();
        List<Notices.Seen> nobody = Collections.emptyList();
        assertEquals("MESSAGE:a!", kinds(round(false, nobody, Arrays.asList(row("a", 1, false)), 0, 0, none, 0,
                null, false, false, NOW)));
        assertEquals("MESSAGE:a", kinds(round(false, nobody, Arrays.asList(row("a", 2, false)), 1, 0, none, 0,
                null, false, false, NOW + 30_000)));
        assertEquals("MESSAGE:a!", kinds(round(false, nobody, Arrays.asList(row("a", 3, false)), 2, 0, none, 0,
                null, false, false, NOW + 60_000)));
    }

    @Test
    public void aFriendsNewBookIsToldOnlyWithTheSwitchAndAtMostOnceIn6Hours() {
        assertEquals("", kinds(people(false, false, NOW, playing("d", "01", NOW))));
        assertEquals("01", marks.get("d").book); // off: the mark moves, nothing comes when it is switched on
        assertEquals("", kinds(people(false, true, NOW, playing("d", "01", NOW))));
        assertEquals("LISTENING:d", kinds(people(false, true, NOW + H, playing("d", "02", NOW + H))));
        assertEquals("", kinds(people(false, true, NOW + 2 * H, playing("d", "03", NOW + 2 * H))));
        assertEquals("03", marks.get("d").book);
        assertEquals("", kinds(people(false, true, NOW + 7 * H, playing("d", "03", NOW + 7 * H))));
        assertEquals("LISTENING:d", kinds(people(false, true, NOW + 7 * H, playing("d", "04", NOW + 7 * H))));
    }

    @Test
    public void anOldStatusOrAPausedBookIsNoNews() {
        assertEquals("", kinds(people(false, true, NOW, playing("d", "01", NOW - Notices.FRESH_MS - 1))));
        assertEquals("", kinds(people(false, true, NOW, new Notices.Seen("d", Peer.FRIEND, 0, "02", false, NOW))));
        assertEquals("", kinds(people(false, true, NOW, new Notices.Seen("e", Peer.OUTGOING, 0, "02", true, NOW))));
    }

    @Test
    public void failedAddsAreToldOnceTheOldestFirst() {
        List<Friends.AddOutcome> adds = Arrays.asList(
                new Friends.AddOutcome("Ира", "AAAA-BBBB", Friends.Added.NOT_FOUND, NOW + 3),
                new Friends.AddOutcome("Я", "CCCC-DDDD", Friends.Added.SELF, NOW + 2),
                new Friends.AddOutcome("Оля", "EEEE-FFFF", Friends.Added.DONE, NOW + 1),
                new Friends.AddOutcome("Ян", "GGGG-HHHH", Friends.Added.BAD_CODE, NOW - 1),
                new Friends.AddOutcome("Ждёт", "JJJJ-KKKK", Friends.Added.QUEUED, NOW + 9));
        List<Notices.Seen> nobody = Collections.emptyList();
        List<Notices.Incoming> none = Collections.emptyList();
        Notices.Result r = round(false, nobody, none, 0, 0, adds, NOW, null, false, false, NOW + 10);
        assertEquals("ADD_FAILED:CCCC-DDDD! ADD_FAILED:AAAA-BBBB!", kinds(r));
        assertEquals(NOW + 3, r.add); // a queued one waits: its time is no outcome
        assertEquals("", kinds(round(false, nobody, none, 0, 0, adds, r.add, null, false, false, NOW + 10)));
    }

    @Test
    public void unchangedMarksAreNotWrittenAgain() {
        people(false, false, NOW, seen("a", Peer.INCOMING, 5));
        Notices.Result r = people(false, false, NOW, seen("a", Peer.INCOMING, 5), seen("z", Peer.NONE, 0));
        assertTrue(r.marks.isEmpty());
        assertFalse(marks.containsKey("z"));
    }
}
