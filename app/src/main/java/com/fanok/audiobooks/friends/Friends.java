package com.fanok.audiobooks.friends;

import android.app.Application;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.friends.core.Card;
import com.fanok.audiobooks.friends.core.Shelf;
import com.fanok.audiobooks.friends.core.Sync;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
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

    /** How many participants of {@link #members} are shown. */
    public static final int MEMBERS = 50;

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
        /** An invitation to share as plain text, no links: my name and code, and where to add me. */
        public final String invite;
        /** «Показывать всем, что я слушаю»: in effect with {@link #listening} only. */
        public final boolean open;

        Profile(String nick, String tag, String code, Phase phase, boolean passive, boolean enabled,
                boolean listening, int shares, boolean mirrored, boolean dht, boolean open) {
            this.open = open;
            this.invite = code.isEmpty() ? "" : "Я в „Аудиокнигах“: " + nick + ", код " + code
                    + ". Добавьте меня в разделе „Сеть друзей“.";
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
     * An entry of a friend's list: its ref (opaque, for {@link #resolve}), how far they listened (0…100, -1 unknown),
     * the day (epoch ms of that day, UTC) it was added or last opened, 0 when not known (it was there before they
     * joined), and its card once here: a book in lists 0 and 1, a credit in lists 2 and 3, null until resolved.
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

    /**
     * What a friend did, as {@link #feed} tells it: STARTED a book (first seen within the last day, «начал(а)
     * слушать»), is LISTENING now, LISTENED earlier (with its percent), FINISHED it («дослушал(а)»), added it to their
     * FAVORITE books, or FOLLOWED a person (a favourite author or narrator, {@link Event#credit}).
     */
    public enum Happened { STARTED, LISTENING, LISTENED, FINISHED, FAVORITE, FOLLOWED }

    /**
     * One item of «Что слушают друзья»: who ({@code person}: their id; {@code name}), what, when (epoch ms: the
     * status's time, else the entry's day), how far (0…100, -1 unknown), the list it comes from ({@link #FAVORITES}…,
     * -1 for the status), the ref and its card (a book, or for FOLLOWED a credit; null until resolved), and whether
     * the same book or person is in my own library ({@code shared}: «как у вас»).
     */
    public static final class Event {
        public final String person;
        public final String name;
        public final Happened happened;
        public final long at;
        public final int pct;
        public final int list;
        public final String ref;
        public final boolean shared;
        @Nullable
        public final Book book;
        @Nullable
        public final Credit credit;

        Event(String person, String name, Happened happened, long at, int pct, int list, String ref, boolean shared,
                @Nullable Book book, @Nullable Credit credit) {
            this.person = person;
            this.name = name;
            this.happened = happened;
            this.at = at;
            this.pct = pct;
            this.list = list;
            this.ref = ref;
            this.shared = shared;
            this.book = book;
            this.credit = credit;
        }
    }

    /**
     * A participant listening openly now («Сейчас в сети»): who ({@code id}, the name shown, the tag), how they relate
     * to me, the state as their status says it (PLAYING, PAUSED or FINISHED: only PLAYING is listening), how far
     * (0…100, -1 unknown), when (epoch ms), the book's ref and card (null until resolved through {@link #resolve}),
     * and whether the book is in my library ({@code shared}). Every listener, one each.
     */
    public static final class Around {
        public final String id;
        public final String name;
        public final String tag;
        public final Relation relation;
        public final Listening state;
        public final int pct;
        public final long at;
        public final String ref;
        public final boolean shared;
        @Nullable
        public final Book book;

        Around(String id, String name, String tag, Relation relation, Listening state, int pct, long at,
                String ref, boolean shared, @Nullable Book book) {
            this.id = id;
            this.name = name;
            this.tag = tag;
            this.relation = relation;
            this.state = state;
            this.pct = pct;
            this.at = at;
            this.ref = ref;
            this.shared = shared;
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
        /** My request carries their add code: it needs no answer, only their app in the network once. */
        public final boolean coded;

        Person(String id, String name, String tag, Relation relation, boolean online, long lastSeen,
                Listening listening, @Nullable Book book, int percent, boolean coded) {
            this.coded = coded;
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
        /**
         * «Проверить связь» is running now; when the last one ended (epoch ms, 0 never); whether a step of it did not
         * run (the time up, no network, nothing to verify): «Проверено частично», its lines {@link Reach.State#UNCHECKED}.
         */
        public final boolean checking;
        public final long checked;
        public final boolean partial;
        /** How many participants listen openly now («Сейчас в сети»). */
        public final int open;

        Net(long synced, @Nullable String route, long members, long online, boolean unpublished, boolean reached,
                long tried, List<Reach> reach, boolean checking, long checked, boolean partial, int open) {
            this.open = open;
            this.partial = partial;
            this.synced = synced;
            this.route = route;
            this.members = members;
            this.online = online;
            this.unpublished = unpublished;
            this.reached = reached;
            this.tried = tried;
            this.reach = Collections.unmodifiableList(reach);
            this.checking = checking;
            this.checked = checked;
        }
    }

    /**
     * One way to a store on the network now: the node or a door, straight or through the app's proxy («Узел»,
     * «Дверь», «Узел через прокси», «Дверь через прокси», a further door by its host), the window («Яндекс Диск») or
     * «DHT»; how it last fared, in how many ms (-1 unknown) and when (epoch ms, 0 never); for the DHT, how many of
     * its nodes answered and whether my own record was there ({@code record}: 1 yes, 0 not yet, -1 not looked for).
     */
    public static final class Reach {
        public enum Kind { STORE, WINDOW, DHT }

        /**
         * NOT_ALLOWED: forbidden in this region (Yandex); OFF: switched off by the user (DHT); PARTIAL: the window's
         * list comes but its files do not; MANUAL: the DHT on a metered network, by the button only.
         */
        public enum State { OK, FAILED, NOT_TRIED, NOT_ALLOWED, OFF, PARTIAL, MANUAL, UNCHECKED }

        public final Kind kind;
        public final String label;
        public final State state;
        public final long ms;
        public final long at;
        public final int nodes;
        public final int record;

        Reach(Kind kind, String label, State state, long ms, long at, int nodes, int record) {
            this.kind = kind;
            this.label = label;
            this.state = state;
            this.ms = ms;
            this.at = at;
            this.nodes = nodes;
            this.record = record;
        }
    }

    /** Everything the getters return, replaced as a whole. */
    static final class State {
        static final State NONE = new State(new Profile("", "", "", Phase.NONE, false, true, true, 15, false, true,
                false), Collections.<Person>emptyList(), new Net(0, null, -1, -1, false, false, 0,
                        Collections.<Reach>emptyList(), false, 0, false, 0),
                Collections.<String, List<List<Shelf.Entry>>>emptyMap(), Collections.<Event>emptyList(), 0,
                Collections.<Around>emptyList(), Collections.<Person>emptyList());

        final Profile me;
        final List<Person> people;
        final Net net;
        /**
         * Each friend's lists (by their id), the dated newest first, the undated after; the feed, cards not attached,
         * and how many of its items came since it was last shown.
         */
        final Map<String, List<List<Shelf.Entry>>> shelves;
        final List<Event> feed;
        final int fresh;
        /** «Сейчас в сети», cards not attached. */
        final List<Around> around;
        /** The participants who are no friends of mine, those in the network first. */
        final List<Person> members;

        State(Profile me, List<Person> people, Net net, Map<String, List<List<Shelf.Entry>>> shelves,
                List<Event> feed, int fresh, List<Around> around, List<Person> members) {
            this.members = Collections.unmodifiableList(members);
            this.me = me;
            this.people = Collections.unmodifiableList(people);
            this.net = net;
            this.shelves = shelves;
            this.feed = feed;
            this.fresh = fresh;
            this.around = around;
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
            Card card = card(e.ref);
            out.add(new Event(e.person, e.name, e.happened, e.at, e.pct, e.list, e.ref, e.shared, book(card),
                    credit(card)));
        }
        return out;
    }

    /**
     * «Сейчас в сети»: the participants listening openly right now, the newest event first, 200 at most, with the
     * cards resolved so far ({@link #resolve} the rest); {@link #request} works for each of them.
     */
    @NonNull
    public static List<Around> around() {
        List<Around> out = new ArrayList<>();
        for (Around a : state().around) {
            out.add(new Around(a.id, a.name, a.tag, a.relation, a.state, a.pct, a.at, a.ref, a.shared,
                    book(card(a.ref))));
        }
        return out;
    }

    /**
     * The participants of the network who are no friends of mine (never me), to ask: those in the network now first,
     * then the most recently there: {@link #MEMBERS} to show, and one more when there are more (the rest are found by
     * name). Of someone who is no friend only the name and when they were last there is known; {@link #request}
     * works for each of them.
     */
    @NonNull
    public static List<Person> members() {
        return state().members;
    }

    /** «Сейчас в сети» is on screen or not: while it is, the open network is read on a metered network too. */
    public static void setAroundVisible(boolean visible) {
        Engine e = engine;
        if (e != null) {
            e.post(() -> e.around(visible));
        }
    }

    /** «Показывать всем, что я слушаю»: my status open to all participants, with «Показывать, что я слушаю» only. */
    public static void setOpen(boolean open) {
        run(e -> e.openly(open));
    }

    /** How many items of the feed came since it was last shown ({@link #seenFeed}): the drawer's badge. */
    public static int fresh() {
        return state().fresh;
    }

    /** The feed was shown now: nothing in it is fresh any more. */
    public static void seenFeed() {
        Engine e = engine;
        if (e != null) {
            e.post(e::seenFeed); // no user action: a fallback under way goes on
        }
    }

    /**
     * «Копия на Яндекс Диске»: lets the relay copy me into its read-only window on Yandex Disk, so friends who reach
     * nothing else still see me (my IDENTITY carries the consent), or stops it.
     */
    public static void setMirrored(boolean mirrored) {
        run(e -> e.act(s -> s.mirrored(mirrored)));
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

    /** The epoch ms a list's day number stands for; 0 for day 0, "not known" (what was there before joining). */
    static long day(int day) {
        return day == 0 ? 0 : (com.fanok.audiobooks.friends.core.TrObject.EPOCH + day * 86400L) * 1000;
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

    /**
     * Becomes a member named {@code nick}: an identity, its proof of work, its registration; {@code open}: «Показывать
     * всем, что я слушаю» as the first screen's switch was left ({@link #setOpen} changes it later).
     */
    public static void join(@NonNull String nick, boolean open) {
        run(e -> e.join(nick, open));
    }

    /** Adds the person named {@code nick} whose add code is {@code code}. */
    public static void add(@NonNull String nick, @NonNull String code, @NonNull Consumer<Added> callback) {
        run(e -> e.add(nick, code, callback));
    }

    /** People whose name starts with {@code prefix}; null when the network could not be asked. */
    public static void search(@NonNull String prefix, @NonNull Consumer<List<Person>> callback) {
        run(e -> e.search(prefix, callback));
    }

    /**
     * Asks {@code id} to be friends, without a code: they decide. Checked against things as they are: a request sent
     * already or a friend does nothing, a request of theirs is accepted; the relation comes with the next change.
     */
    public static void request(@NonNull String id) {
        run(e -> e.act(s -> s.request(Books.bytes(id))));
    }

    public static void accept(@NonNull String id) {
        run(e -> e.act(s -> s.befriend(Books.bytes(id))));
    }

    public static void decline(@NonNull String id) {
        run(e -> e.act(s -> s.decline(Books.bytes(id))));
    }

    public static void remove(@NonNull String id) {
        run(e -> e.act(s -> s.remove(Books.bytes(id))));
    }

    /** A name of my own for {@code id}; empty for theirs. */
    public static void rename(@NonNull String id, @NonNull String alias) {
        run(e -> e.act(s -> s.rename(Books.bytes(id), alias)));
    }

    public static void setNick(@NonNull String nick) {
        run(e -> e.act(s -> s.nick(nick)));
    }

    /** A new add code; the old one no longer adds without asking. */
    public static void newCode() {
        run(e -> e.act(Sync::newCode));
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

    /**
     * «Проверить связь»: a round, then every way to a store tried once (each route, the window's list and a file, my
     * own record in the DHT, even on a metered network): at most once a minute, 40 s at most; {@link Net#checking}
     * while it runs, the map and {@link Net#checked} after.
     */
    public static void checkNow() {
        run(Engine::checkNow);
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
