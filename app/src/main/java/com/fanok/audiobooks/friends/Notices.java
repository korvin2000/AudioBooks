package com.fanok.audiobooks.friends;

import com.fanok.audiobooks.friends.core.Peer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a round brought that the user should hear of (plan 8.7 §6.1), decided from the database against persistent
 * marks, never by comparing snapshots: their messages above the last row id told ({@code kv note_msg}), a request of
 * a version above the one told ({@code chat.note_req}), my request turned friendship ({@code chat.note_rel}: 1 my
 * request seen, 2 the friendship seen; a crossed or code accept counts), a friend's new book ({@code chat.note_book},
 * told at most once in 6 h per friend: {@code note_at}), and the queued adds that failed ({@code kv note_add}, the
 * newest outcome told). The first run after the update only sets the marks. A notice whose screen is on (that chat,
 * the requests list) is not posted, its mark moves all the same. Plain Java: {@link Alerts} posts what it decides.
 */
final class Notices {

    /** A friend's new book is told at most this often; a chat sounds again at most this often. */
    static final long LISTEN_EVERY_MS = 6 * 3600_000L, ALERT_EVERY_MS = 60_000;
    /** A status older than this does not start anything: read late, it is no news. */
    static final long FRESH_MS = 30 * 60_000L;
    /** {@link Mark#rel}: nothing seen, my request seen, the friendship seen. */
    static final int REL_NONE = 0, REL_ASKED = 1, REL_FRIEND = 2;

    enum Kind { REQUEST, FRIEND, MESSAGE, LISTENING, ADD_FAILED }

    /** A person as the round left them: {@code relation} a {@link Peer} constant; {@code book} hex, "" none. */
    static final class Seen {
        final String id;
        final int relation;
        final long inVer;
        final String book;
        final boolean playing;
        /** When their status was about (epoch ms). */
        final long at;

        Seen(String id, int relation, long inVer, String book, boolean playing, long at) {
            this.id = id;
            this.relation = relation;
            this.inVer = inVer;
            this.book = book;
            this.playing = playing;
            this.at = at;
        }
    }

    /** A person's marks ({@code chat.note_*}); {@code book} hex, "" none. */
    static final class Mark {
        long req;
        int rel;
        String book = "";
        long at;

        Mark copy() {
            Mark m = new Mark();
            m.req = req;
            m.rel = rel;
            m.book = book;
            m.at = at;
            return m;
        }

        boolean same(Mark m) {
            return req == m.req && rel == m.rel && book.equals(m.book) && at == m.at;
        }
    }

    /** A message row of theirs: the chat's id, the row's, and whether it is a reaction (told silently). */
    static final class Incoming {
        final String id;
        final long row;
        final boolean reaction;

        Incoming(String id, long row, boolean reaction) {
            this.id = id;
            this.row = row;
            this.reaction = reaction;
        }
    }

    /** One thing to post: whose ({@code id}: a person's, or for ADD_FAILED the code), and whether it sounds. */
    static final class Notice {
        final Kind kind;
        final String id;
        final boolean alert;
        /** ADD_FAILED only: the outcome. */
        final Friends.AddOutcome add;

        Notice(Kind kind, String id, boolean alert, Friends.AddOutcome add) {
            this.kind = kind;
            this.id = id;
            this.alert = alert;
            this.add = add;
        }
    }

    /** What to post, and the marks to keep: the people's that changed, the message row and the add told last. */
    static final class Result {
        final List<Notice> post = new ArrayList<>();
        final Map<String, Mark> marks = new LinkedHashMap<>();
        long msg;
        long add;
    }

    /** When each chat last sounded (epoch ms): in memory, a restart may sound once more. */
    private final Map<String, Long> sounded = new HashMap<>();

    /**
     * The round's notices. {@code first}: no mark kept yet (the update's first run), all is set silently;
     * {@code incoming}: their rows above {@code msgMark}, oldest first; {@code lastRow}: the highest row id there is;
     * {@code chatOn}: the chat on screen (null none); {@code requestsOn}: the requests list on screen;
     * {@code listening}: «Сообщать, когда друг начинает слушать».
     */
    Result decide(boolean first, List<Seen> people, Map<String, Mark> marks, List<Incoming> incoming, long msgMark,
            long lastRow, List<Friends.AddOutcome> adds, long addMark, String chatOn, boolean requestsOn,
            boolean listening, long now) {
        Result out = new Result();
        for (Seen p : people) {
            Mark was = marks.get(p.id);
            Mark m = was == null ? new Mark() : was.copy();
            person(first, p, m, out, requestsOn, listening, now);
            if (was == null ? !m.same(new Mark()) : !m.same(was)) {
                out.marks.put(p.id, m);
            }
        }
        out.msg = first ? Math.max(msgMark, lastRow) : msgMark;
        Map<String, Boolean> chats = new LinkedHashMap<>(); // chat → whether something other than a reaction came
        for (Incoming r : incoming) {
            out.msg = Math.max(out.msg, r.row);
            if (!first && r.row > msgMark && !r.id.equals(chatOn)) {
                chats.put(r.id, Boolean.TRUE.equals(chats.get(r.id)) || !r.reaction);
            }
        }
        for (Map.Entry<String, Boolean> c : chats.entrySet()) {
            Long last = sounded.get(c.getKey());
            boolean alert = c.getValue() && (last == null || now - last >= ALERT_EVERY_MS || now < last);
            if (alert) {
                sounded.put(c.getKey(), now);
            }
            out.post.add(new Notice(Kind.MESSAGE, c.getKey(), alert, null));
        }
        out.add = addMark;
        List<Friends.AddOutcome> failed = new ArrayList<>();
        for (Friends.AddOutcome a : adds) {
            if (a.added == Friends.Added.QUEUED) {
                continue;
            }
            out.add = Math.max(out.add, a.at);
            if (!first && a.at > addMark && (a.added == Friends.Added.NOT_FOUND || a.added == Friends.Added.BAD_CODE
                    || a.added == Friends.Added.SELF)) {
                failed.add(a);
            }
        }
        Collections.reverse(failed); // the oldest told first
        for (Friends.AddOutcome a : failed) {
            out.post.add(new Notice(Kind.ADD_FAILED, a.code, true, a));
        }
        return out;
    }

    private static void person(boolean first, Seen p, Mark m, Result out, boolean requestsOn, boolean listening,
            long now) {
        if (p.relation == Peer.INCOMING && p.inVer > m.req) {
            m.req = p.inVer;
            if (!first && !requestsOn) {
                out.post.add(new Notice(Kind.REQUEST, p.id, true, null));
            }
        }
        if (p.relation == Peer.OUTGOING) {
            m.rel = REL_ASKED;
        } else if (p.relation == Peer.FRIEND) {
            if (m.rel == REL_ASKED && !first && !requestsOn) {
                out.post.add(new Notice(Kind.FRIEND, p.id, true, null));
            }
            m.rel = REL_FRIEND;
        } else if (m.rel == REL_FRIEND) {
            m.rel = REL_NONE; // the friendship ended: a later one is news again
        }
        boolean starts = p.relation == Peer.FRIEND && p.playing && !p.book.isEmpty() && now - p.at < FRESH_MS;
        if (starts && !p.book.equals(m.book)) {
            m.book = p.book;
            if (!first && listening && (now - m.at >= LISTEN_EVERY_MS || now < m.at)) {
                m.at = now;
                out.post.add(new Notice(Kind.LISTENING, p.id, false, null));
            }
        }
    }

    /**
     * Pure: the path of a chat notification's button ({@code action}, the chat {@code id} as encoded in a URI) with the
     * newest row it shows, {@code upTo}: a newer notification's buttons are other PendingIntents, never the older's
     * with its extras replaced.
     */
    static String actionPath(String action, String id, long upTo) {
        return action + "/" + id + "/" + upTo;
    }

    /**
     * Pure: after an action on a notification that showed rows up to {@code upTo}, whether it is drawn again (newer
     * unread rows came since, {@code newestUnread} the newest of them, 0 none) rather than taken away.
     */
    static boolean redraw(long upTo, long newestUnread) {
        return newestUnread > upTo;
    }
}
