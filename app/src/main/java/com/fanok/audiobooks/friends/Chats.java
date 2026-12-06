package com.fanok.audiobooks.friends;

import com.fanok.audiobooks.friends.core.Msg;
import com.fanok.audiobooks.friends.core.TrException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A chat's rows as the screens show them ({@link Friends.Message}): the parts of a long text glued in order, each
 * side's reactions on the message they name (the latest per target), a reaction to a feed's book as a line of its
 * own, what this app cannot read as «обновите приложение», what is hidden left out; mine and theirs in the order
 * they came (a long text where its last part did).
 * A message goes by its first row: its id, and its number for a reaction. Plain Java; cards are attached by the getter.
 */
final class Chats {

    private Chats() {
    }

    static List<Friends.Message> messages(List<Msg.Row> rows) {
        List<Msg.Row> mine = new ArrayList<>();
        List<Msg.Row> theirs = new ArrayList<>();
        for (Msg.Row r : rows) {
            (r.mine ? mine : theirs).add(r);
        }
        Map<String, String> reactions = new HashMap<>();
        Map<String, Friends.Message> books = new LinkedHashMap<>();
        List<Friends.Message> out = new ArrayList<>();
        for (List<Msg.Row> side : java.util.Arrays.asList(mine, theirs)) {
            Collections.sort(side, Comparator.comparingLong((Msg.Row r) -> r.n == 0 ? Long.MAX_VALUE : r.n)
                    .thenComparingLong(r -> r.id));
            List<Msg.Row> chain = new ArrayList<>();
            for (Msg.Row r : side) {
                if (r.kind == Msg.PART) {
                    chain.add(r);
                    continue;
                }
                if (r.kind == Msg.TEXT) {
                    chain.add(r);
                    out.add(text(chain, false));
                    chain.clear();
                    continue;
                }
                if (!chain.isEmpty()) { // a part not followed by its end: shown as far as it goes
                    out.add(text(chain, true));
                    chain.clear();
                }
                if (r.kind == Msg.REACTION) {
                    react(r, reactions, books);
                } else if (r.kind == Msg.BOOK) {
                    Msg.Book b = Msg.Book.of(r.body);
                    out.add(b == null ? message(r, r, Friends.Kind.UPDATE, "", null, false)
                            : message(r, r, Friends.Kind.BOOK, b.note == null ? "" : b.note, Books.hex(b.ref), false));
                } else if ((r.kind & Msg.HIDDEN) == 0) {
                    out.add(message(r, r, Friends.Kind.UPDATE, "", null, false));
                }
            }
            if (!chain.isEmpty()) {
                out.add(text(chain, true));
            }
        }
        out.addAll(books.values());
        List<Friends.Message> shown = new ArrayList<>();
        for (Friends.Message m : out) {
            String key = (m.mine ? "m" : "t") + m.n;
            shown.add(m.kind == Friends.Kind.BOOK_REACTION ? m : m.with(orEmpty(reactions.get("m " + key)),
                    orEmpty(reactions.get("t " + key))));
        }
        // as they came, by their newest row: what the store pages by and what "read up to" means. By the time written
        // a message sent long ago and come only now would sit above the screen, hold back the older pages and take
        // the unread ones under it along when read
        Collections.sort(shown, Comparator.comparingLong((Friends.Message m) -> m.last).thenComparingLong(m -> m.id));
        return shown;
    }

    /**
     * A reaction row: on the message it names (by side, from my point of view: "m" mine, "t" theirs), or a line of
     * its own for a feed's book; the latest of a side per target replaces what came before, an empty one takes it
     * back.
     */
    private static void react(Msg.Row r, Map<String, String> reactions, Map<String, Friends.Message> books) {
        Msg.Reaction x = Msg.Reaction.of(r.body);
        if (x == null) {
            return;
        }
        String by = r.mine ? "m " : "t ";
        if (x.target == Msg.YOUR_BOOK) {
            String key = by + Books.hex(x.ref);
            books.remove(key);
            if (!x.emoji.isEmpty()) {
                books.put(key, message(r, r, Friends.Kind.BOOK_REACTION, x.emoji, Books.hex(x.ref), false));
            }
            return;
        }
        boolean theirsMessage = (x.target == Msg.YOURS) == r.mine; // "yours" from the reactor's side
        reactions.put(by + (theirsMessage ? "t" : "m") + x.id, x.emoji);
    }

    private static Friends.Message text(List<Msg.Row> chain, boolean partial) {
        StringBuilder s = new StringBuilder();
        boolean known = true;
        for (Msg.Row r : chain) {
            try {
                String t = Msg.text(r.body);
                known &= t != null;
                s.append(t == null ? "" : t);
            } catch (TrException e) {
                known = false;
            }
        }
        Msg.Row first = chain.get(0);
        Friends.Message m = message(first, chain.get(chain.size() - 1), known ? Friends.Kind.TEXT
                : Friends.Kind.UPDATE, known ? s.toString() : "", null, partial);
        int state = Msg.DELIVERED;
        boolean unread = false;
        for (Msg.Row r : chain) {
            state = Math.min(state, r.state);
            unread |= r.state == Msg.UNREAD;
        }
        return m.state(first.mine ? state : -1, !first.mine && unread);
    }

    private static Friends.Message message(Msg.Row first, Msg.Row last, Friends.Kind kind, String text, String ref,
            boolean partial) {
        return new Friends.Message(first.id, last.id, first.n, first.mine, kind, text, first.at, ref, null,
                first.mine ? delivery(first.state) : null, !first.mine && first.state == Msg.UNREAD, partial, "", "");
    }

    static Friends.Delivery delivery(int state) {
        return state >= Msg.DELIVERED ? Friends.Delivery.DELIVERED
                : state == Msg.SENT || state == Msg.MIRRORED ? Friends.Delivery.SENT : Friends.Delivery.QUEUED;
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
