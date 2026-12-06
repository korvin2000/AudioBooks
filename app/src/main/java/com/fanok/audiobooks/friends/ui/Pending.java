package com.fanok.audiobooks.friends.ui;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.friends.Friends;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * What the user did to people and may still take back: a request declined, mine taken back, a friend removed. The
 * person is out of sight at once; «Отменить» is offered while the line at the bottom shows; when it goes, the action
 * is sent to the network and the person stays out of sight until the network has done it (or a while, if it does
 * not). One state for every list a person shows in: each action has its own identity, a second one for the same
 * person is refused while the first is under way, and only the action a line belongs to answers that line. Plain
 * rules over plain values (JVM tests check them); the section keeps one, on the main thread.
 */
final class Pending {

    /** One action: on whom, what they were to me then; {@code until}: 0 while «Отменить» is offered, else how long hidden. */
    static final class Action {
        final String id;
        final Friends.Relation was;
        private long until;

        private Action(String id, Friends.Relation was) {
            this.id = id;
            this.was = was;
        }
    }

    private final Map<String, Action> actions = new HashMap<>();

    /**
     * A new action on {@code id}, who is {@code was} to me; null when one is under way for them already (the same
     * person tapped in another list, or twice): that one's line still answers for it.
     */
    @Nullable
    Action begin(@NonNull String id, @NonNull Friends.Relation was, long now) {
        Action old = actions.get(id);
        if (live(old, now)) {
            return null;
        }
        Action action = new Action(id, was);
        actions.put(id, action);
        return action;
    }

    /** «Отменить» of {@code action}'s line: true when it is taken back (it was still offered), and the person shows again. */
    boolean undo(@NonNull Action action) {
        if (actions.get(action.id) != action || action.until != 0) {
            return false;
        }
        actions.remove(action.id);
        return true;
    }

    /**
     * {@code action}'s line went without «Отменить»: true when it is to be sent to the network now, once; the person
     * stays out of sight for {@code hold} ms more, or until {@link #settle} sees it done.
     */
    boolean commit(@NonNull Action action, long now, long hold) {
        if (actions.get(action.id) != action || action.until != 0) {
            return false;
        }
        action.until = now + hold;
        return true;
    }

    /** Whether {@code id}, who is {@code relation} to me in the snapshot, is out of sight now. */
    boolean hides(@NonNull String id, @NonNull Friends.Relation relation, long now) {
        Action action = actions.get(id);
        return live(action, now) && action.was == relation;
    }

    /** Whether an action on {@code id} is under way: offered to take back, or being done. */
    boolean has(@NonNull String id, long now) {
        Action action = actions.get(id);
        return live(action, now);
    }

    /** Whether {@code action} is under way at {@code now}: offered to take back, or being done. */
    private static boolean live(@Nullable Action action, long now) {
        return action != null && (action.until == 0 || now <= action.until);
    }

    boolean isEmpty() {
        return actions.isEmpty();
    }

    /**
     * Forgets the actions sent that the network has done ({@code there}: everyone's relation in the snapshot; gone
     * from it, or another relation) or did not do in time; those still offered stay.
     */
    void settle(@NonNull Map<String, Friends.Relation> there, long now) {
        for (Iterator<Action> i = actions.values().iterator(); i.hasNext(); ) {
            Action action = i.next();
            if (action.until != 0 && (there.get(action.id) != action.was || now > action.until)) {
                i.remove();
            }
        }
    }
}
