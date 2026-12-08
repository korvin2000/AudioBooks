package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.friends.core.Peer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** When the DHT is written and read, and whose record: the pure rules. */
public class DhtClientTest {

    private static final long MINUTE = 60_000, HOUR = 60 * MINUTE;
    private final long now = 10 * HOUR;

    @Test
    public void myRecordGoesHourlyOrSoonAfterAChangeWhileActiveOnAnUnmeteredNetwork() {
        assertTrue(DhtClient.gate(true, true, false));
        assertFalse(DhtClient.gate(false, true, false)); // in the background
        assertFalse(DhtClient.gate(true, false, false)); // metered
        assertFalse(DhtClient.gate(true, true, true)); // a saver on
        assertTrue(DhtClient.publishDue(false, now, 0, false));
        assertFalse(DhtClient.publishDue(false, now, now - 59 * MINUTE, true));
        assertTrue(DhtClient.publishDue(false, now, now - HOUR, true));
        assertTrue(DhtClient.publishDue(true, now, now - 10 * MINUTE, true));
        assertFalse(DhtClient.publishDue(true, now, now - 9 * MINUTE, true));
        assertTrue(DhtClient.publishDue(false, now, now - 10 * MINUTE, false)); // no node took it
    }

    @Test
    public void friendsRecordsAreReadOnlyWhenNothingElseAnswered() {
        assertTrue(DhtClient.readDue(false, true, now, 0));
        assertFalse(DhtClient.readDue(false, false, now, 0)); // the gate is shut
        assertFalse(DhtClient.readDue(false, true, now, now - 4 * MINUTE));
        assertTrue(DhtClient.readDue(false, true, now, now - 5 * MINUTE));
        // the window helped: a message only in a friend's record still comes, every 30 minutes
        assertTrue(DhtClient.readDue(true, true, now, 0));
        assertFalse(DhtClient.readDue(true, true, now, now - 29 * MINUTE));
        assertTrue(DhtClient.readDue(true, true, now, now - 30 * MINUTE));
        assertFalse(DhtClient.readDue(true, false, now, 0)); // the gate is shut

        assertTrue(Rhythm.due(now, 0, DhtClient.RENEW_EVERY));
        assertFalse(Rhythm.due(now, now - 59 * MINUTE, DhtClient.RENEW_EVERY));
        assertTrue(Rhythm.due(now, now - HOUR, DhtClient.RENEW_EVERY));

        assertTrue(DhtClient.bridgeDue(true, now, 0));
        assertFalse(DhtClient.bridgeDue(false, now, 0)); // the gate is shut
        assertFalse(DhtClient.bridgeDue(true, now, now - 29 * MINUTE));
        assertTrue(DhtClient.bridgeDue(true, now, now - 30 * MINUTE));
    }

    private static Peer friend(int i, long heardAgoMs, long wall) {
        Peer p = new Peer(new byte[] {(byte) i});
        p.at = (wall - heardAgoMs) / 1000;
        return p;
    }

    private static List<Integer> ids(List<byte[]> pks) {
        List<Integer> out = new ArrayList<>();
        for (byte[] pk : pks) {
            out.add((int) pk[0]);
        }
        return out;
    }

    @Test
    public void theStalestFriendIsCarriedOnAndTheLookupsRotate() {
        long wall = 100 * HOUR;
        List<Peer> friends = Arrays.asList(friend(1, 10 * MINUTE, wall), friend(2, 5 * HOUR, wall),
                friend(3, 2 * HOUR, wall), friend(4, 30 * HOUR, wall));
        Map<String, Long> looked = new HashMap<>();
        assertEquals(Arrays.asList(4), ids(DhtClient.targets(friends, looked, wall, 1, true))); // heard longest ago
        looked.put(Books.hex(new byte[] {4}), wall - MINUTE); // just looked up: its news is fresh now
        assertEquals(Arrays.asList(2), ids(DhtClient.targets(friends, looked, wall, 1, true)));
        assertTrue(DhtClient.targets(Arrays.asList(friend(1, 10 * MINUTE, wall)), looked, wall, 1, true).isEmpty());

        looked.clear(); // a fallback: never looked up first, the most recently heard among them
        assertEquals(Arrays.asList(1, 3, 2), ids(DhtClient.targets(friends, looked, wall, 3, false)));
        for (byte i = 1; i <= 3; i++) {
            looked.put(Books.hex(new byte[] {i}), wall);
        }
        assertEquals(Arrays.asList(4, 1, 3), ids(DhtClient.targets(friends, looked, wall, 3, false))); // rotated
        java.util.Set<String> chats = new java.util.HashSet<>(Arrays.asList(Books.hex(new byte[] {2})));
        assertEquals(Arrays.asList(2, 4, 1), ids(DhtClient.targets(friends, looked, wall, 3, false, chats))); // open
    }

    @Test
    public void openChatsLeaveTheLastLookupToTheOthers() {
        long wall = 100 * HOUR;
        List<Peer> friends = Arrays.asList(friend(1, 10 * MINUTE, wall), friend(2, 5 * HOUR, wall),
                friend(3, 2 * HOUR, wall), friend(4, 30 * HOUR, wall), friend(5, HOUR, wall));
        java.util.Set<String> chats = new java.util.HashSet<>();
        for (byte i = 1; i <= 3; i++) {
            chats.add(Books.hex(new byte[] {i}));
        }
        Map<String, Long> looked = new HashMap<>();
        looked.put(Books.hex(new byte[] {5}), wall - MINUTE);
        // three chats would take every slot: the last goes to the other friend looked up least lately
        assertEquals(Arrays.asList(1, 3, 4), ids(DhtClient.targets(friends, looked, wall, 3, false, chats)));
        looked.put(Books.hex(new byte[] {4}), wall);
        assertEquals(Arrays.asList(1, 3, 5), ids(DhtClient.targets(friends, looked, wall, 3, false, chats)));
        // only chats eligible (a metered network), or a single lookup: as before
        assertEquals(Arrays.asList(1, 3, 2), ids(DhtClient.targets(friends.subList(0, 3), looked, wall, 3, false,
                chats)));
        assertEquals(Arrays.asList(1), ids(DhtClient.targets(friends, looked, wall, 1, false, chats)));
    }

    @Test
    public void theRoundsThirtySecondsRunFromItsFirstStep() {
        long first = DhtClient.phaseEnd(0, now); // the first DHT step of the round, after the window's 40 s maybe
        assertEquals(now + DhtClient.PHASE_MS, first);
        assertEquals(first, DhtClient.phaseEnd(first, now + 25_000)); // a later step: the same end
    }

    @Test
    public void theMapsDhtLineIsOfThisNetworkOnly() {
        assertEquals(Friends.Reach.State.NOT_TRIED, DhtClient.state(false, false, 12, false)); // another network
        assertEquals(Friends.Reach.State.MANUAL, DhtClient.state(false, false, 12, true)); // metered: the button only
        assertEquals(Friends.Reach.State.OK, DhtClient.state(false, true, 12, true));
        assertEquals(Friends.Reach.State.FAILED, DhtClient.state(false, true, 0, false));
        assertEquals(Friends.Reach.State.NOT_TRIED, DhtClient.state(false, true, -1, false));
        assertEquals(Friends.Reach.State.FAILED, DhtClient.state(true, false, -1, true)); // closed here, for the day
        assertEquals(Friends.Reach.State.OK, DiskWindow.state(true, true, true, 1));
        assertEquals(Friends.Reach.State.OK, DiskWindow.state(true, true, true, -1)); // listed, nothing fetched yet
        assertEquals(Friends.Reach.State.PARTIAL, DiskWindow.state(true, true, true, 0)); // its files do not come
        assertEquals(Friends.Reach.State.FAILED, DiskWindow.state(true, true, false, 1));
        assertEquals(Friends.Reach.State.NOT_TRIED, DiskWindow.state(true, false, true, 1)); // another network
        assertEquals(Friends.Reach.State.NOT_ALLOWED, DiskWindow.state(false, true, true, 1)); // not "no answer"
    }

    @Test
    public void aNetworkWithoutTheDhtIsLeftForADayAndThenForgotten() {
        assertFalse(DhtClient.closed(now, 0));
        assertTrue(DhtClient.closed(now, now - 23 * HOUR));
        assertFalse(DhtClient.closed(now, now - 24 * HOUR));
        byte[] kept = ("w:1\t" + (now - 25 * HOUR) + "\nm:25001\t" + (now - HOUR) + "\nbroken\n")
                .getBytes(StandardCharsets.UTF_8);
        Map<String, Long> left = DhtClient.closures(kept, now);
        assertEquals(1, left.size());
        assertEquals(now - HOUR, (long) left.get("m:25001"));
    }

    @Test
    public void aNewNetworkUnderTheSameKeyHasOneFreshTry() {
        assertTrue(DhtClient.closed(now, now - HOUR, 0)); // no new network in this process: the day holds
        assertTrue(DhtClient.closed(now, now - HOUR, now - 2 * HOUR)); // the same network since: the day holds
        assertFalse(DhtClient.closed(now, now - HOUR, now - MINUTE)); // joined a new one (another VPN): tried again
        assertTrue(DhtClient.closed(now, now - 1, now - MINUTE)); // closed there too: left for the day
        assertFalse(DhtClient.closed(now, now - 25 * HOUR, 0)); // expired as ever
    }
}
