package com.fanok.audiobooks.friends;

import android.app.Application;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.friends.core.Card;
import com.fanok.audiobooks.friends.core.Shelf;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * «Сеть друзей» (tasks/friends-network.md): the module's facade, the only class the rest of the app may use, with the
 * plain values it hands out. Getters read a snapshot kept in memory, never the database; actions return at once and
 * run on the module's thread; callbacks and listeners are called on the main thread. Until the user has joined (or
 * opens the section) the module does nothing at all: no database, no network.
 */
public final class Friends {

    public enum Phase { NONE, CREATING, REGISTERING, READY }

    /** NONE only for someone a search found. */
    public enum Relation { NONE, FRIEND, INCOMING, OUTGOING }

    public enum Listening { NONE, PLAYING, PAUSED, FINISHED }

    /** What {@link #add} did: QUEUED when there was no connection; it is retried by itself. */
    public enum Added { DONE, QUEUED, NOT_FOUND, BAD_CODE, SELF, ALREADY }

    /** The lists a member shares: favourite books, the history, favourite authors, favourite narrators. */
    public static final int FAVORITES = Shelf.FAVORITES, HISTORY = Shelf.HISTORY, AUTHORS = Shelf.AUTHORS,
            NARRATORS = Shelf.NARRATORS;

    /** Me: the name, the tag of {@code Name#K3F9}, the add code {@code K3F9-T7QA}, and the module's state. */
    public static final class Profile {
        public final String nick;
        public final String tag;
        public final String code;
        public final Phase phase;
        /** Another install of mine publishes: this one only reads until {@link #takeOver}. */
        public final boolean passive;
        public final boolean enabled;
        /** "Show what I listen to". */
        public final boolean listening;
        private final int shares;
        /** «Копия на Яндекс Диске»: I let the relay copy me into its read-only window there. */
        public final boolean mirrored;
        /** «Использовать DHT»: my record goes into the BitTorrent DHT, and friends' are read from it when need be. */
        public final boolean dht;

        Profile(String nick, String tag, String code, Phase phase, boolean passive, boolean enabled,
                boolean listening, int shares, boolean mirrored, boolean dht) {
            this.nick = nick;
            this.tag = tag;
            this.code = code;
            this.phase = phase;
            this.passive = passive;
            this.enabled = enabled;
            this.listening = listening;
            this.shares = shares;
            this.mirrored = mirrored;
            this.dht = dht;
        }

        /** Whether my list {@code list} ({@link #FAVORITES}…) is shown to friends; one switched off is empty. */
        public boolean shared(int list) {
            return (shares & 1 << list) != 0;
        }
    }

    /** An author's or a narrator's card: the app's person key, the name shown, their pages on the sites. */
    public static final class Credit {
        public final String key;
        public final String name;
        public final List<String> urls;

        Credit(String key, String name, List<String> urls) {
            this.key = key;
            this.name = name;
            this.urls = Collections.unmodifiableList(urls);
        }
    }

    /**
     * An entry of a friend's list: its ref (opaque, for {@link #resolve} and {@link #mine}), how far they listened
     * (0…100, -1 unknown), the day (epoch ms of that day, UTC) it was added or last opened, and its card once here:
     * a book in lists 0 and 1, a credit in lists 2 and 3, null until resolved.
     */
    public static final class Entry {
        public final String ref;
        public final int list;
        public final int pct;
        public final long day;
        @Nullable
        public final Book book;
        @Nullable
        public final Credit credit;

        Entry(String ref, int list, int pct, long day, @Nullable Book book, @Nullable Credit credit) {
            this.ref = ref;
            this.list = list;
            this.pct = pct;
            this.day = day;
            this.book = book;
            this.credit = credit;
        }
    }

    /** What a friend did with a book, as {@link #feed} tells it. */
    public enum Happened { LISTENING, LISTENED, FAVORITE }

    /**
     * One item of «Что слушают друзья»: who ({@code person}: their id; {@code name}), what, when (epoch ms: the
     * status's time, else the entry's day), how far (0…100, -1 unknown), the book's ref and card (null until resolved).
     */
    public static final class Event {
        public final String person;
        public final String name;
        public final Happened happened;
        public final long at;
        public final int pct;
        public final String ref;
        @Nullable
        public final Book book;

        Event(String person, String name, Happened happened, long at, int pct, String ref, @Nullable Book book) {
            this.person = person;
            this.name = name;
            this.happened = happened;
            this.at = at;
            this.pct = pct;
            this.ref = ref;
            this.book = book;
        }
    }

    /** A book's card; {@code url} is its page's canonical address. */
    public static final class Book {
        public final String title;
        public final String author;
        public final String narrator;
        public final String cover;
        public final String genre;
        public final String url;

        Book(String title, String author, String narrator, String cover, String genre, String url) {
            this.title = title;
            this.author = author;
            this.narrator = narrator;
            this.cover = cover;
            this.genre = genre;
            this.url = url;
        }
    }

    public static final class Person {
        /** Stable: the hex of the key. */
        public final String id;
        /** The name given here, else their own. */
        public final String name;
        public final String tag;
        public final Relation relation;
        public final boolean online;
        /** When their last status was about (epoch ms), 0 for never. */
        public final long lastSeen;
        public final Listening listening;
        /** The book they listen to, null when none or its card is not here yet. */
        @Nullable
        public final Book book;
        /** How far into it, 0…100; -1 unknown. */
        public final int percent;

        Person(String id, String name, String tag, Relation relation, boolean online, long lastSeen,
                Listening listening, @Nullable Book book, int percent) {
            this.id = id;
            this.name = name;
            this.tag = tag;
            this.relation = relation;
            this.online = online;
            this.lastSeen = lastSeen;
            this.listening = listening;
            this.book = book;
            this.percent = percent;
        }
    }

    /** The connection: the last successful sync (epoch ms, 0 never), the way it went, the node's counts (-1 unknown). */
    public static final class Net {
        public final long synced;
        @Nullable
        public final String route;
        public final long members;
        public final long online;
        /** Something of mine has not reached the network yet. */
        public final boolean unpublished;
        /** Whether the last round reached the store (false offline too), and when it ended (epoch ms, 0 never). */
        public final boolean reached;
        public final long tried;
        /** The reachability map on this network: every way to a store, as it last fared. */
        public final List<Reach> reach;

        Net(long synced, @Nullable String route, long members, long online, boolean unpublished, boolean reached,
                long tried, List<Reach> reach) {
            this.synced = synced;
            this.route = route;
            this.members = members;
            this.online = online;
            this.unpublished = unpublished;
            this.reached = reached;
            this.tried = tried;
            this.reach = Collections.unmodifiableList(reach);
        }
    }

    /**
     * One way to a store on the network now: the node or a door, straight or through the app's proxy («Узел»,
     * «Дверь», «Узел через прокси», «Дверь через прокси», a further door by its host), the window («Яндекс Диск») or
     * «DHT»; how it last fared, in how many ms (-1 unknown) and when (epoch ms, 0 never); for the DHT, how many of
     * its nodes answered.
     */
    public static final class Reach {
        public enum Kind { STORE, WINDOW, DHT }

        /** NOT_ALLOWED: forbidden in this region (Yandex); OFF: switched off by the user (DHT). */
        public enum State { OK, FAILED, NOT_TRIED, NOT_ALLOWED, OFF }

        public final Kind kind;
        public final String label;
        public final State state;
        public final long ms;
        public final long at;
        public final int nodes;

        Reach(Kind kind, String label, State state, long ms, long at, int nodes) {
            this.kind = kind;
            this.label = label;
            this.state = state;
            this.ms = ms;
            this.at = at;
            this.nodes = nodes;
        }
    }

    /** Everything the getters return, replaced as a whole. */
    static final class State {
        static final State NONE = new State(new Profile("", "", "", Phase.NONE, false, true, true, 15, false, true),
                Collections.<Person>emptyList(), new Net(0, null, -1, -1, false, false, 0,
                        Collections.<Reach>emptyList()),
                Collections.<String, List<List<Shelf.Entry>>>emptyMap(), Collections.<Event>emptyList(),
                Collections.<String>emptySet());

        final Profile me;
        final List<Person> people;
        final Net net;
        /** Each friend's lists (by their id), newest day first; the feed, its cards not attached; my refs. */
        final Map<String, List<List<Shelf.Entry>>> shelves;
        final List<Event> feed;
        final Set<String> mine;

        State(Profile me, List<Person> people, Net net, Map<String, List<List<Shelf.Entry>>> shelves,
                List<Event> feed, Set<String> mine) {
            this.me = me;
            this.people = Collections.unmodifiableList(people);
            this.net = net;
            this.shelves = shelves;
            this.feed = feed;
            this.mine = mine;
        }
    }

    private static volatile Engine engine;

    private Friends() {
    }

    /** At process start, after {@code AppProxy.install}: cheap, it only starts following the app and the player. */
    public static void install(@NonNull Application app) {
        if (engine == null) {
            engine = new Engine(app);
            engine.install(app);
        }
    }

    private static State state() {
        Engine e = engine;
        return e == null ? State.NONE : e.state;
    }

    private static void run(Consumer<Engine> action) {
        Engine e = engine;
        if (e != null) {
            e.nudge(); // a user's action: a fallback under way gives way to a round
            e.post(() -> action.accept(e));
        }
    }

    public static boolean joined() {
        return state().me.phase != Phase.NONE;
    }

    @NonNull
    public static Profile me() {
        return state().me;
    }

    /** Friends and requests both ways. */
    @NonNull
    public static List<Person> people() {
        return state().people;
    }

    @NonNull
    public static Net net() {
        return state().net;
    }

    /**
     * Friend {@code personId}'s list {@code list} ({@link #FAVORITES}…), the newest day first, with the cards
     * resolved so far ({@link #resolve} the rest).
     */
    @NonNull
    public static List<Entry> shelf(@NonNull String personId, int list) {
        List<List<Shelf.Entry>> lists = state().shelves.get(personId);
        List<Entry> out = new ArrayList<>();
        if (lists != null && list >= 0 && list < lists.size()) {
            for (Shelf.Entry e : lists.get(list)) {
                String ref = Books.hex(e.ref);
                Card card = card(ref);
                out.add(new Entry(ref, list, e.pct == Shelf.UNKNOWN ? -1 : e.pct, day(e.day), book(card),
                        credit(card)));
            }
        }
        return out;
    }

    /** How many entries friend {@code personId}'s list {@code list} holds. */
    public static int count(@NonNull String personId, int list) {
        List<List<Shelf.Entry>> lists = state().shelves.get(personId);
        return lists == null || list < 0 || list >= lists.size() ? 0 : lists.get(list).size();
    }

    /** Asks for the cards of {@code refs} (a window on screen): from here, else the network; listeners hear it. */
    public static void resolve(@NonNull Collection<String> refs) {
        Engine e = engine;
        if (e != null) {
            e.resolve(new ArrayList<>(refs));
        }
    }

    /**
     * «Что слушают друзья»: what the friends listen to now, listened to and added to their favourites, one item per
     * friend and book (the newest), newest first, at most 300.
     */
    @NonNull
    public static List<Event> feed() {
        List<Event> out = new ArrayList<>();
        for (Event e : state().feed) {
            out.add(new Event(e.person, e.name, e.happened, e.at, e.pct, e.ref, book(card(e.ref))));
        }
        return out;
    }

    /** Whether the book, author or narrator of {@code ref} is in my own library already. */
    public static boolean mine(@NonNull String ref) {
        return state().mine.contains(ref);
    }

    /**
     * «Копия на Яндекс Диске»: lets the relay copy me into its read-only window on Yandex Disk, so friends who reach
     * nothing else still see me (my IDENTITY carries the consent), or stops it.
     */
    public static void setMirrored(boolean mirrored) {
        run(e -> e.mirrored(mirrored));
    }

    /**
     * «Использовать DHT»: my record (status, friendships, friends' statuses) goes into the BitTorrent DHT and friends'
     * are read from it when nothing else answers, or not. DHT nodes see the phone's address and whose record it asks.
     */
    public static void setDht(boolean on) {
        run(e -> e.dht(on));
    }

    /** Shows my list {@code list} ({@link #FAVORITES}…) to friends or not: a list not shown is published empty. */
    public static void setShared(int list, boolean shared) {
        run(e -> e.shared(list, shared));
    }

    @Nullable
    private static Card card(String ref) {
        Engine e = engine;
        return e == null ? null : e.card(ref);
    }

    /** The epoch ms a list's day number stands for. */
    static long day(int day) {
        return (com.fanok.audiobooks.friends.core.TrObject.EPOCH + day * 86400L) * 1000;
    }

    @Nullable
    static Book book(@Nullable Card c) {
        return c == null || c.kind != Card.BOOK ? null : new Book(c.text(Card.TITLE), c.text(Card.WRITER),
                c.text(Card.READER), c.text(Card.COVER), c.text(Card.GENRE), c.text(Card.KEY));
    }

    @Nullable
    private static Credit credit(@Nullable Card c) {
        if (c == null || c.kind != Card.AUTHOR && c.kind != Card.NARRATOR) {
            return null;
        }
        String urls = c.text(Card.URLS);
        return new Credit(c.text(Card.KEY), c.text(Card.NAME),
                urls.isEmpty() ? Collections.<String>emptyList() : Arrays.asList(urls.split("\n")));
    }

    /** Becomes a member named {@code nick}: an identity, its proof of work, its registration. */
    public static void join(@NonNull String nick) {
        run(e -> e.join(nick));
    }

    /** Adds the person named {@code nick} whose add code is {@code code}. */
    public static void add(@NonNull String nick, @NonNull String code, @NonNull Consumer<Added> callback) {
        run(e -> e.add(nick, code, callback));
    }

    /** People whose name starts with {@code prefix}; null when the network could not be asked. */
    public static void search(@NonNull String prefix, @NonNull Consumer<List<Person>> callback) {
        run(e -> e.search(prefix, callback));
    }

    /** Asks {@code id} to be friends, without a code: they decide. */
    public static void request(@NonNull String id) {
        run(e -> e.befriend(id));
    }

    public static void accept(@NonNull String id) {
        run(e -> e.befriend(id));
    }

    public static void decline(@NonNull String id) {
        run(e -> e.decline(id));
    }

    public static void remove(@NonNull String id) {
        run(e -> e.remove(id));
    }

    /** A name of my own for {@code id}; empty for theirs. */
    public static void rename(@NonNull String id, @NonNull String alias) {
        run(e -> e.rename(id, alias));
    }

    public static void setNick(@NonNull String nick) {
        run(e -> e.nick(nick));
    }

    /** A new add code; the old one no longer adds without asking. */
    public static void newCode() {
        run(Engine::newCode);
    }

    /** Off: "left" is published once, then no network at all; the identity and the friends stay. */
    public static void setEnabled(boolean enabled) {
        run(e -> e.enabled(enabled));
    }

    /** This install publishes again, after another one of mine did. */
    public static void takeOver() {
        run(Engine::takeOver);
    }

    /** The section is on screen (sync every 30 s) or left. */
    public static void setVisible(boolean visible) {
        run(e -> e.visible(visible));
    }

    /** "Show what I listen to": off, the status names no book. */
    public static void setShowListening(boolean show) {
        run(e -> e.listening(show));
    }

    public static void syncNow() {
        run(Engine::syncNow);
    }

    /** Called on the main thread after a change, several changes at once. */
    public static void addListener(@NonNull Runnable listener) {
        Engine e = engine;
        if (e != null) {
            e.listeners.addIfAbsent(listener);
        }
    }

    public static void removeListener(@NonNull Runnable listener) {
        Engine e = engine;
        if (e != null) {
            e.listeners.remove(listener);
        }
    }
}
