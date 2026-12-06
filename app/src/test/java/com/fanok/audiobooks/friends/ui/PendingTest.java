package com.fanok.audiobooks.friends.ui;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.friends.Friends.Relation;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

/** «Отменить» of a request declined or a friend removed: one action a person, answered by its own line only. */
public class PendingTest {

    private static final long HOLD = 10_000;

    @Test
    public void outOfSightAtOnceAndBackOnUndo() {
        Pending pending = new Pending();
        Pending.Action a = pending.begin("alice", Relation.INCOMING, 100);
        assertNotNull(a);
        assertTrue(pending.hides("alice", Relation.INCOMING, 100));
        assertTrue(pending.has("alice", 100));
        assertFalse(pending.hides("boris", Relation.INCOMING, 100));
        assertTrue(pending.undo(a));
        assertFalse(pending.hides("alice", Relation.INCOMING, 101));
        assertFalse(pending.has("alice", 101));
        assertTrue(pending.isEmpty());
        assertFalse(pending.undo(a)); // once
        assertFalse(pending.commit(a, 102, HOLD)); // taken back: never sent
    }

    @Test
    public void aSecondActionOnTheSamePersonIsRefusedWhileTheFirstIsUnderWay() {
        Pending pending = new Pending();
        Pending.Action first = pending.begin("alice", Relation.INCOMING, 100);
        // the same request declined from another list: no second action, so no second line to overwrite the first
        assertNull(pending.begin("alice", Relation.INCOMING, 200));
        assertTrue(pending.undo(first)); // the first line's «Отменить» still works
        Pending.Action again = pending.begin("alice", Relation.INCOMING, 300);
        assertNotNull(again);
        assertTrue(pending.commit(again, 400, HOLD));
        assertNull(pending.begin("alice", Relation.INCOMING, 500)); // being done: not again
        assertNotNull(pending.begin("alice", Relation.INCOMING, 400 + HOLD + 1)); // not done in time: may be tried again
    }

    @Test
    public void aLineAnswersOnlyForItsOwnAction() {
        Pending pending = new Pending();
        Pending.Action old = pending.begin("alice", Relation.OUTGOING, 100);
        assertTrue(pending.undo(old));
        Pending.Action now = pending.begin("alice", Relation.OUTGOING, 200);
        // the old line going away (pushed out by the new one) neither sends nor takes back the new action
        assertFalse(pending.commit(old, 300, HOLD));
        assertFalse(pending.undo(old));
        assertTrue(pending.hides("alice", Relation.OUTGOING, 300));
        assertTrue(pending.undo(now)); // «Отменить» of the new line is still there
    }

    @Test
    public void sentOnceAndHiddenUntilTheNetworkHasDoneIt() {
        Pending pending = new Pending();
        Pending.Action a = pending.begin("alice", Relation.FRIEND, 100);
        assertTrue(pending.commit(a, 1000, HOLD));
        assertFalse(pending.commit(a, 1001, HOLD)); // once
        assertFalse(pending.undo(a)); // too late
        assertTrue(pending.hides("alice", Relation.FRIEND, 1000 + HOLD));
        assertFalse(pending.hides("alice", Relation.FRIEND, 1000 + HOLD + 1)); // not done in time: shown again
        // the snapshot still has them as they were: kept; gone from it: forgotten
        Map<String, Relation> there = new HashMap<>();
        there.put("alice", Relation.FRIEND);
        pending.settle(there, 2000);
        assertFalse(pending.isEmpty());
        there.remove("alice");
        pending.settle(there, 2000);
        assertTrue(pending.isEmpty());
    }

    @Test
    public void aChangedRelationIsNotHiddenAndEndsTheAction() {
        Pending pending = new Pending();
        Pending.Action a = pending.begin("alice", Relation.OUTGOING, 100);
        // they accepted while «Отменить» was offered: a friend now, in sight
        assertFalse(pending.hides("alice", Relation.FRIEND, 150));
        Map<String, Relation> there = new HashMap<>();
        there.put("alice", Relation.FRIEND);
        pending.settle(there, 150);
        assertFalse(pending.isEmpty()); // still offered: its line decides
        assertTrue(pending.commit(a, 200, HOLD)); // what is sent names OUTGOING; the engine leaves a friend alone
        pending.settle(there, 201);
        assertTrue(pending.isEmpty()); // another relation: nothing more to wait for
    }
}
