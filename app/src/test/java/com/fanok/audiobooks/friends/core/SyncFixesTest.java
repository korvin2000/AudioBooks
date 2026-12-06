package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

/** What 8.7 fixed in the round: a poison object, an object the store refuses for good. */
public class SyncFixesTest {

    private final FakeRelay relay = new FakeRelay();

    private void rounds(SyncTest.Phone... phones) throws IOException {
        for (SyncTest.Phone p : phones) {
            p.sync.round(relay, false);
        }
    }

    private void friends(SyncTest.Phone a, SyncTest.Phone b) throws IOException {
        rounds(a, b);
        assertEquals(Sync.Added.DONE, a.sync.add(relay, b.sync.nick(), b.code()));
        rounds(a, b, a);
        assertEquals(Peer.FRIEND, a.relation(b));
    }

    private static Status playing(int pos) {
        return new Status(Status.PLAYING, 5, false, new byte[6], pos, 0, Collections.<Field>emptyList());
    }

    /**
     * An object whose decoding throws something unforeseen (here a friend's group key of a wrong length, which the
     * cipher's library refuses with an IllegalArgumentException) is skipped as unreadable: the rest of its answer
     * counts, the cursors move past it, and the same answer does not come for ever.
     */
    @Test
    public void aPoisonObjectIsSkippedAndItsAnswerKept() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        SyncTest.Phone c = new SyncTest.Phone("Вера");
        friends(a, b);
        friends(a, c);
        Peer p = a.local.peer(b.keys.pk);
        byte[] group = p.group;
        p.group = new byte[5];
        a.local.peer(p);
        b.sync.status(playing(11), System.currentTimeMillis() / 1000, null);
        c.sync.status(playing(22), System.currentTimeMillis() / 1000, null);
        rounds(b, c);
        rounds(a); // no exception out of the round
        assertEquals(22, a.peer(c).pos); // the rest of the answer counts
        assertEquals(0, a.peer(b).statusVer);
        int calls = relay.asked.size();
        rounds(a);
        for (Wire.Sub s : relay.asked.get(calls)) {
            assertTrue(s.cursor > 0); // past it: it does not come again
        }
        p = a.local.peer(b.keys.pk);
        p.group = group;
        a.local.peer(p);
        b.sync.status(playing(33), System.currentTimeMillis() / 1000, null);
        rounds(b, a);
        assertEquals(33, a.peer(b).pos); // a newer one reads as ever
    }

    /**
     * The storage failing in the middle of an answer (the second message kept, or the chat's numbers) undoes all of
     * it: messages, the object, the numbers and the cursors together; the same answer is read again in full.
     */
    @Test
    public void aStorageFailureUndoesTheWholeAnswer() throws Exception {
        for (String failing : new String[] {"message", "counters"}) {
            SyncTest.Phone a = new SyncTest.Phone("Алиса");
            SyncTest.Phone b = new SyncTest.Phone("Борис");
            friends(a, b);
            for (String t : new String[] {"раз", "два", "три"}) {
                b.sync.send(a.keys.pk, t);
            }
            b.sync.round(relay, false);
            java.util.Map<String, Long> cursors = new java.util.HashMap<>(a.local.cursors);
            String stream = TrObject.stream(b.keys.pk, Msg.TYPE, a.keys.shortId);
            int[] writes = {0};
            a.local.onWrite = what -> {
                if (what.equals(failing) && ++writes[0] == (failing.equals("message") ? 2 : 1)) {
                    throw new IllegalStateException("disk full");
                }
            };
            try {
                a.sync.round(relay, false);
                org.junit.Assert.fail("the failure went unseen");
            } catch (StorageException expected) {
                // the round ends with it, typed: never taken for an object's fault
            }
            assertTrue(a.local.rows.isEmpty());
            assertEquals(null, a.local.value(Sync.QUARANTINE)); // nothing quarantined for it
            assertEquals(null, a.local.counters(b.keys.pk));
            assertEquals(null, a.local.object(stream));
            assertEquals(cursors, a.local.cursors);
            a.local.onWrite = what -> {
            };
            a.sync.round(relay, false);
            assertEquals(3, a.local.rows(b.keys.pk, false).size()); // read again, in full
        }
    }

    /** Refused an hour, six, then a day (a full quota): then it no longer keeps the pace calm; a newer one goes. */
    @Test
    public void anObjectRefusedForADayNoLongerCountsAsWaiting() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        rounds(a);
        relay.refuse = o -> o.type == Status.TYPE;
        a.sync.status(playing(1), System.currentTimeMillis() / 1000, null);
        rounds(a);
        assertTrue(a.sync.unpublished()); // resting an hour
        for (long hold : new long[] {3601, 6 * 3600 + 1}) {
            relay.skew += hold * 1000;
            a.skew += hold * 1000;
            rounds(a);
        }
        assertFalse(a.sync.unpublished()); // refused for a day now: not waiting any more

        relay.refuse = o -> false;
        a.sync.status(playing(2), System.currentTimeMillis() / 1000, null);
        assertTrue(a.sync.unpublished());
        rounds(a); // a newer version is not held by the day the older one rests
        TrObject st = relay.object(a.keys.pk, Status.TYPE, Bytes.NONE);
        assertEquals(2, Status.open(st, Keys.GROUP_EPOCH, a.keys.group(Keys.GROUP_EPOCH)).pos);
        assertFalse(a.sync.unpublished());
    }

    /** The store's quota counts live streams only (8.7's node): one expired frees its room; a stream replaced goes. */
    @Test
    public void theQuotaCountsLiveStreamsOnly() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        rounds(a);
        long ver = a.sync.num(Sync.VER, 0);
        relay.inject(TrObject.sign(a.keys, 7, 0x00, Bytes.utf8("x"), ver - 100, new byte[8]), a.keys.pk); // gone
        relay.quota = 1;
        a.sync.status(playing(5), System.currentTimeMillis() / 1000, null);
        rounds(a);
        assertTrue(relay.object(a.keys.pk, Status.TYPE, Bytes.NONE) != null); // the expired one did not count
        a.sync.open(true); // the open status: a second live stream
        a.sync.status(playing(6), System.currentTimeMillis() / 1000, null);
        rounds(a);
        assertTrue(relay.object(a.keys.pk, Status.PUBLIC, Bytes.NONE) == null);
        assertEquals(6, Status.open(relay.object(a.keys.pk, Status.TYPE, Bytes.NONE), Keys.GROUP_EPOCH,
                a.keys.group(Keys.GROUP_EPOCH)).pos);
    }

    /** A friend's MSG to me, signed and sealed rightly, its plaintext garbage: unreadable (bad UTF-8). */
    private static TrObject garbage(SyncTest.Phone from, SyncTest.Phone to) throws TrException {
        return Msg.seal(from.keys, to.keys.shortId, from.keys.msgTo(to.keys.pk, to.keys.xpk),
                from.sync.num(Sync.VER, 0) + 1, new byte[4], Hex.bytes("01000105000200ff"));
    }

    /**
     * Two objects of one answer that cannot be understood: the answer is undone, each quarantined in turn, and read
     * again without them; their bytes are kept, the acknowledgement not moved past them, the valid sibling applied.
     */
    @Test
    public void twoPoisonedObjectsAreQuarantinedAndTheirSiblingApplied() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        SyncTest.Phone c = new SyncTest.Phone("Вера");
        SyncTest.Phone d = new SyncTest.Phone("Глеб");
        friends(a, b);
        friends(a, c);
        friends(a, d);
        TrObject bad1 = garbage(b, a);
        TrObject bad2 = garbage(c, a);
        relay.inject(bad1, b.keys.pk);
        relay.inject(bad2, c.keys.pk);
        d.sync.send(a.keys.pk, "привет");
        d.sync.round(relay, false);
        a.sync.round(relay, false);
        assertEquals(64, a.local.value(Sync.QUARANTINE).length);
        assertTrue(a.sync.quarantined(bad1.raw) && a.sync.quarantined(bad2.raw));
        assertEquals("привет", Msg.text(a.local.rows(d.keys.pk, false).get(0).body));
        assertEquals(Hex.of(bad1.raw), Hex.of(a.local.object(bad1.stream(b.keys.pk)).raw)); // kept, passed on
        assertEquals(null, a.local.counters(b.keys.pk)); // nothing of it read
        int calls = relay.asked.size();
        a.sync.round(relay, false);
        for (Wire.Sub s : relay.asked.get(calls)) {
            assertTrue(s.cursor > 0); // past them
        }
        a.sync.app(2); // an update: the quarantine goes, the stored ones are read anew (and refused again)
        assertEquals(null, a.local.value(Sync.QUARANTINE));
        a.sync.round(relay, false);
        assertEquals(64, a.local.value(Sync.QUARANTINE).length);
        assertEquals(1, a.local.rows(d.keys.pk, false).size());
    }

    /** The storage failing while an answer is read again without a poisoned one: it goes up, quarantining nothing. */
    @Test
    public void aStorageFailureInTheReplayGoesUpAndQuarantinesNothingMore() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        SyncTest.Phone c = new SyncTest.Phone("Вера");
        friends(a, b);
        friends(a, c);
        TrObject bad = garbage(b, a);
        relay.inject(bad, b.keys.pk);
        c.sync.send(a.keys.pk, "дошло");
        c.sync.round(relay, false);
        java.util.Map<String, Long> cursors = new java.util.HashMap<>(a.local.cursors);
        a.local.onWrite = what -> {
            if (what.equals("message")) { // reached only in the replay: the poisoned one comes first
                throw new IllegalStateException("disk full");
            }
        };
        try {
            a.sync.round(relay, false);
            org.junit.Assert.fail("the failure went unseen");
        } catch (StorageException expected) {
            // up as it is
        }
        assertEquals(Hex.of(Bytes.sha256(bad.raw)), Hex.of(a.local.value(Sync.QUARANTINE))); // that one only
        assertTrue(a.local.rows.isEmpty());
        assertEquals(cursors, a.local.cursors);
        a.local.onWrite = what -> {
        };
        a.sync.round(relay, false);
        assertEquals("дошло", Msg.text(a.local.rows(c.keys.pk, false).get(0).body));
        assertEquals(null, a.local.counters(b.keys.pk));
    }

    /** (7) More objects failing in one read than the quarantine keeps: the read still finishes, all of them skipped. */
    @Test
    public void moreFailuresThanTheQuarantineKeepsStillFinish() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        SyncTest.Phone c = new SyncTest.Phone("Вера");
        SyncTest.Phone d = new SyncTest.Phone("Глеб");
        friends(a, b);
        friends(a, c);
        friends(a, d);
        a.sync.quarantineCap = 1; // the hint keeps one: the read in progress keeps its own
        relay.inject(garbage(b, a), b.keys.pk);
        relay.inject(garbage(c, a), c.keys.pk);
        d.sync.send(a.keys.pk, "дошло");
        d.sync.round(relay, false);
        a.sync.round(relay, false);
        assertEquals("дошло", Msg.text(a.local.rows(d.keys.pk, false).get(0).body));
        assertEquals(32, a.local.value(Sync.QUARANTINE).length);
    }

    /**
     * (8) The phone's clock set two days back while the app was off: a kept message looks two days ahead before the
     * store's first answer. That is the clock's fault: not quarantined, read once the answer set the clock right.
     */
    @Test
    public void aWrongClockQuarantinesNothing() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        friends(a, b);
        b.sync.send(a.keys.pk, "вовремя");
        b.sync.round(relay, false);
        TrObject m = relay.object(b.keys.pk, Msg.TYPE, a.keys.shortId);
        a.local.object(m.stream(b.keys.pk), b.keys.pk, m, true); // kept by an app that stopped before reading it
        a.skew -= 2L * 24 * 3600_000; // the clock set back two days: the offset kept is wrong now
        Sync again = new Sync(a.local, a.keys, FakeRelay.random(4), () -> System.currentTimeMillis() + a.skew,
                () -> {
                }); // the app started anew
        again.round(relay, false);
        assertEquals(null, a.local.value(Sync.QUARANTINE));
        assertEquals("вовремя", Msg.text(a.local.rows(b.keys.pk, false).get(0).body));
    }

    /** (8) An update reads again what an older app quarantined, of any type, past the equality that would skip it. */
    @Test
    public void anUpdateReadsAgainWhatWasQuarantined() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        friends(a, b);
        b.sync.status(playing(7), System.currentTimeMillis() / 1000, null);
        b.sync.round(relay, false);
        TrObject st = relay.object(b.keys.pk, Status.TYPE, Bytes.NONE);
        a.local.object(st.stream(b.keys.pk), b.keys.pk, st, true); // kept, and quarantined by the older app
        a.local.value(Sync.QUARANTINE, Bytes.sha256(st.raw));
        a.sync.round(relay, false);
        assertEquals(0, a.peer(b).statusVer); // the same bytes: not read again
        a.sync.app(870);
        a.sync.round(relay, false);
        assertEquals(7, a.peer(b).pos); // read past the equality, once
        assertEquals(null, a.local.value(Sync.REVISIT));
    }

    /** (9) The storage failing in an answer undoes the refusals that answer brought too: the status is not held. */
    @Test
    public void aStorageFailureUndoesTheRefusalsOfItsAnswer() throws Exception {
        SyncTest.Phone a = new SyncTest.Phone("Алиса");
        SyncTest.Phone b = new SyncTest.Phone("Борис");
        friends(a, b);
        relay.refuse = o -> o.type == Status.TYPE;
        a.sync.status(playing(3), System.currentTimeMillis() / 1000, null);
        b.sync.send(a.keys.pk, "в том же ответе");
        b.sync.round(relay, false);
        a.local.onWrite = what -> {
            if (what.equals("message")) {
                throw new IllegalStateException("disk full");
            }
        };
        try {
            a.sync.round(relay, false);
            org.junit.Assert.fail("the failure went unseen");
        } catch (StorageException expected) {
            // undone
        }
        a.local.onWrite = what -> {
        };
        relay.refuse = o -> false;
        a.sync.round(relay, false); // nothing rests from the answer undone: the status goes
        assertEquals(3, Status.open(relay.object(a.keys.pk, Status.TYPE, Bytes.NONE), Keys.GROUP_EPOCH,
                a.keys.group(Keys.GROUP_EPOCH)).pos);
    }
}
