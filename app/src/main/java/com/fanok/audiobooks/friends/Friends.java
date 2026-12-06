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
        /** Their request's greeting («пара слов о себе»), for {@link Relation#INCOMING}; "" for none. */
        public final String greeting;

        Person(String id, String name, String tag, Relation relation, boolean online, long lastSeen,
                Listening listening, @Nullable Book book, int percent, boolean coded) {
            this(id, name, tag, relation, online, lastSeen, listening, book, percent, coded, "");
        }

        Person(String id, String name, String tag, Relation relation, boolean online, long lastSeen,
                Listening listening, @Nullable Book book, int percent, boolean coded, String greeting) {
            this.greeting = greeting;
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

    /** How far a message of mine went: ⏱ waiting to go out, ✓ the network took it, ✓✓ the friend's app has it. */
    public enum Delivery { QUEUED, SENT, DELIVERED }

    /**
     * What a message is: TEXT; BOOK, a recommended book ({@link Message#ref}, {@link Message#book}, the note in
     * {@link Message#text}); BOOK_REACTION, a reaction to a book of the feed (the emoji in {@link Message#text}, the
     * book in {@link Message#ref}: mine to their book, or theirs to mine); UPDATE, something a later app wrote:
     * «Обновите приложение, чтобы увидеть это сообщение».
     */
    public enum Kind { TEXT, BOOK, BOOK_REACTION, UPDATE }

    /** The most parts a text goes in ({@link #textParts}): about 1800 Russian letters. */
    public static final int MAX_PARTS = com.fanok.audiobooks.friends.core.Msg.PARTS;

    /** Messages in one page of {@link #chat}. */
    public static final int PAGE = 50;

    /**
     * One message of a chat ({@link #chat}): {@code id} names it to {@link #react} and {@link #deleteLocal}; mine or
     * theirs; when (epoch ms: written, for theirs when sent); {@code delivery} for mine only; {@code unread} for theirs
     * not marked read; {@code partial}: a long text whose last part has not come yet; each side's reaction to it
     * ("" none); {@code last}: its newest row, what {@link #markRead} is given for the newest message shown.
     */
    public static final class Message {
        public final long id;
        public final long last;
        public final boolean mine;
        public final Kind kind;
        public final String text;
        public final long at;
        @Nullable
        public final String ref;
        @Nullable
        public final Book book;
        @Nullable
        public final Delivery delivery;
        public final boolean unread;
        public final boolean partial;
        public final String myReaction;
        public final String theirReaction;
        /** Its number in the chat, given as it was written: what a reaction names. */
        final long n;

        Message(long id, long last, long n, boolean mine, Kind kind, String text, long at, @Nullable String ref,
                @Nullable Book book, @Nullable Delivery delivery, boolean unread, boolean partial, String myReaction,
                String theirReaction) {
            this.id = id;
            this.last = last;
            this.n = n;
            this.mine = mine;
            this.kind = kind;
            this.text = text;
            this.at = at;
            this.ref = ref;
            this.book = book;
            this.delivery = delivery;
            this.unread = unread;
            this.partial = partial;
            this.myReaction = myReaction;
            this.theirReaction = theirReaction;
        }

        Message with(String mine, String theirs) {
            return new Message(id, last, n, this.mine, kind, text, at, ref, book, delivery, unread, partial, mine,
                    theirs);
        }

        /** With the state of its parts: mine's least ({@code state} ≥ 0), theirs unread when one part is. */
        Message state(int state, boolean unread) {
            return new Message(id, last, n, mine, kind, text, at, ref, book, state < 0 ? null : Chats.delivery(state),
                    unread, partial, myReaction, theirReaction);
        }

        Message book(@Nullable Book book) {
            return new Message(id, last, n, mine, kind, text, at, ref, book, delivery, unread, partial, myReaction,
                    theirReaction);
        }
    }

    /**
     * A friend's chat as the list shows it: unread messages, the last message (null none), the draft, and
     * {@code oldApp}: their app is known not to read messages yet (a status of the last week without the mark):
     * «Алиса увидит сообщения после обновления приложения». Advisory only: sending is never held back.
     */
    public static final class Dialog {
        public final String id;
        public final int unread;
        @Nullable
        public final Message last;
        public final String draft;
        public final boolean oldApp;

        Dialog(String id, int unread, @Nullable Message last, String draft, boolean oldApp) {
            this.id = id;
            this.unread = unread;
            this.last = last;
            this.draft = draft;
            this.oldApp = oldApp;
        }
    }

    /**
     * An add by code that found no connection ({@link #addOutcomes}): QUEUED while it still waits (at: when it was
     * made), then how it ended once tried again: DONE (found, the request went), NOT_FOUND, BAD_CODE, SELF or
     * ALREADY (at: when it was tried).
     */
    public static final class AddOutcome {
        public final String nick;
        public final String code;
        public final Added added;
        public final long at;

        AddOutcome(String nick, String code, Added added, long at) {
            this.nick = nick;
            this.code = code;
            this.added = added;
            this.at = at;
        }
    }

    /** The chat on screen as last read: whose, how many pages, its messages (cards not attached). */
    static final class ChatView {
        final String id;
        final int pages;
        final List<Message> messages;
        /** The rows read filled the pages: there may be older ones. */
        final boolean more;

        ChatView(String id, int pages, List<Message> messages, boolean more) {
            this.id = id;
            this.pages = pages;
            this.messages = Collections.unmodifiableList(messages);
            this.more = more;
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
        /** The friends' chats by id, unread messages in all of them, the chat on screen, the adds tried again. */
        Map<String, Dialog> dialogs = Collections.emptyMap();
        int unread;
        @Nullable
        ChatView chat;
        List<AddOutcome> adds = Collections.emptyList();
        /** My messages wait for the chat fence ({@link #chatHeld}). */
        boolean held;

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
        add(nick, code, "", callback);
    }

    /**
     * The same, my request carrying {@code greeting} («пара слов о себе», 64 bytes of UTF-8 at most, cut there). A
     * QUEUED add is tried again by itself: how it ended comes in {@link #addOutcomes}.
     */
    public static void add(@NonNull String nick, @NonNull String code, @NonNull String greeting,
            @NonNull Consumer<Added> callback) {
        run(e -> e.add(nick, code, greeting, callback));
    }

    /** The adds that waited for a connection: those still waiting, then how the others ended, the newest first. */
    @NonNull
    public static List<AddOutcome> addOutcomes() {
        return state().adds;
    }

    /** The outcome of the add of {@code code} was shown: it goes from {@link #addOutcomes}. */
    public static void dismissAddOutcome(@NonNull String code) {
        run(e -> e.dismissAdd(code));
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
        request(id, "");
    }

    /** The same, a new request carrying {@code greeting} (64 bytes of UTF-8 at most); theirs: Person#greeting. */
    public static void request(@NonNull String id, @NonNull String greeting) {
        run(e -> e.act(s -> s.request(Books.bytes(id), greeting)));
    }

    // ---- the chats (friends only; the passive install only reads) ----

    /**
     * Writes {@code text} to the friend {@code id}: it shows at once as ⏱, then ✓ and ✓✓; a long one goes in parts,
     * {@link #MAX_PARTS} at most (check {@link #textParts} first: what is beyond is left out). Nothing happens for
     * someone who is no friend, or on an install that only reads ({@link Profile#passive}).
     */
    public static void send(@NonNull String id, @NonNull String text) {
        run(e -> e.send(id, text));
    }

    /** How many parts {@code text} goes in: over {@link #MAX_PARTS} is too long. Any thread; costs a little. */
    public static int textParts(@NonNull String text) {
        return com.fanok.audiobooks.friends.core.Msg.split(text.trim(), MAX_PARTS + 1).size();
    }

    /**
     * Recommends the book at {@code bookUrl} to the friend {@code id} with a {@code note} (may be empty); {@code book},
     * when the screen has it, makes its card, which goes to the network before the message so the friend sees it.
     */
    public static void recommend(@NonNull String id, @NonNull String bookUrl,
            @Nullable com.fanok.audiobooks.pojo.BookPOJO book, @NonNull String note) {
        run(e -> e.recommend(id, bookUrl, book, note));
    }

    /** A reaction ({@code emoji}, "" takes it back) to message {@code messageId} of the chat with {@code id}. */
    public static void react(@NonNull String id, long messageId, @NonNull String emoji) {
        run(e -> e.react(id, messageId, emoji));
    }

    /** A reaction to the friend {@code id}'s book {@code ref} of the feed ({@link Event#ref}); "" takes it back. */
    public static void reactToBook(@NonNull String id, @NonNull String ref, @NonNull String emoji) {
        run(e -> e.reactToBook(id, ref, emoji));
    }

    /**
     * The chat with {@code id}: its newest {@code pages} × {@link #PAGE} messages in the order they came (the store's
     * own, which {@link #markRead} goes by; a message sent long ago that comes only now is the last), cards resolved
     * so far ({@link #resolve} the rest). Read on the module's thread: until it is, this gives what the snapshot
     * holds (maybe nothing, or fewer pages), and the listeners hear when it is in. Any thread.
     */
    @NonNull
    public static List<Message> chat(@NonNull String id, int pages) {
        ChatView v = state().chat;
        Engine e = engine;
        if (e != null && (v == null || !v.id.equals(id) || v.pages < pages)) {
            e.post(() -> e.chat(id, Math.max(1, pages)));
        }
        List<Message> out = new ArrayList<>();
        for (Message m : v == null || !v.id.equals(id) ? Collections.<Message>emptyList() : v.messages) {
            out.add(m.ref == null ? m : m.book(book(card(m.ref))));
        }
        return out;
    }

    /** The chat with {@code id} on screen ({@code null}: none): it goes lively, and its messages stay read. */
    public static void setChatVisible(@Nullable String id) {
        run(e -> e.chatVisible(id));
    }

    /**
     * Their messages in the chat with {@code id} were seen, up to row {@code upTo}: the {@link Message#last} of the
     * newest message shown. One that came after it stays unread.
     */
    public static void markRead(@NonNull String id, long upTo) {
        Engine e = engine;
        if (e != null) {
            e.post(() -> e.markRead(id, upTo)); // no user action: a fallback under way goes on
        }
    }

    /**
     * «Очистить переписку»: every message of the chat goes from this phone; what the friend has not received yet is
     * withdrawn from the network too. The numbering goes on.
     */
    public static void clearChat(@NonNull String id) {
        run(e -> e.clearChat(id));
    }

    /** «Удалить у себя»: message {@code messageId} goes from this phone (not yet received: withdrawn too). */
    public static void deleteLocal(@NonNull String id, long messageId) {
        run(e -> e.deleteLocal(id, messageId));
    }

    /** The draft of the chat with {@code id}; "" for none. */
    @NonNull
    public static String draft(@NonNull String id) {
        Dialog d = state().dialogs.get(id);
        return d == null ? "" : d.draft;
    }

    /** Keeps the chat's draft: call it when the chat is left, not for every key. */
    public static void setDraft(@NonNull String id, @NonNull String text) {
        Engine e = engine;
        if (e != null) {
            e.post(() -> e.draft(id, text));
        }
    }

    /**
     * The friends list, with the requests on top, is on screen or left: while it is, a new request is not notified
     * (the list shows it) and the requests' notifications go.
     */
    public static void setRequestsVisible(boolean visible) {
        Engine e = engine;
        if (e != null) {
            e.post(() -> e.requestsVisible(visible));
        }
    }

    /** «Сообщать, когда друг начинает слушать»: off unless switched on. */
    public static boolean notifyListening() {
        Engine e = engine;
        return e != null && e.notifyListening;
    }

    public static void setNotifyListening(boolean on) {
        Engine e = engine;
        if (e != null) {
            e.post(() -> e.notifyListening(on));
        }
    }

    /**
     * A notification's button ({@link FriendsReceiver}): {@code action} on {@code id} ({@code text}: the reply), the
     * state checked again on the module's thread; {@code done} on the main thread once the round it asks for is over.
     */
    static void fromNotification(String action, String id, String text, long upTo, Runnable done) {
        Engine e = engine;
        if (e == null) {
            done.run();
            return;
        }
        e.nudge(); // a user's action: a fallback under way gives way to a round
        e.post(() -> e.fromNotification(action, id, text, upTo, done));
    }

    /** Unread messages of all the friends' chats: the badge's count. */
    public static int unread() {
        return state().unread;
    }

    /** The friend {@code id}'s chat as the list shows it; an empty one when there is none. */
    @NonNull
    public static Dialog dialog(@NonNull String id) {
        Dialog d = state().dialogs.get(id);
        return d == null ? new Dialog(id, 0, null, "", false) : d;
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

    /**
     * {@link #decline} (for {@code expected} INCOMING) or {@link #remove} (OUTGOING: my request taken back; FRIEND),
     * only while {@code id} still relates to me as {@code expected}: checked on the module's thread together with the
     * change, so what was decided on an older snapshot does nothing once the relation is another (my request
     * accepted meanwhile is not a friendship ended).
     */
    public static void end(@NonNull String id, @NonNull Relation expected) {
        run(e -> e.end(id, expected));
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

    /**
     * «Использовать здесь»: this install publishes again, after another one of mine did; my messages that waited go
     * once its own stream has been read anew. The other install, on reading this one's status, waits in turn.
     */
    public static void takeOver() {
        run(Engine::takeOver);
    }

    /** {@link #takeOver}, by the name the chat's strip gives it. */
    public static void useHere() {
        takeOver();
    }

    /**
     * Whether my messages wait (the chat fence, the owner's «Ждать подтверждения»): this install is passive (another
     * of mine publishes; {@link Profile#passive}), or another install of mine was there within the last 30 minutes
     * (a restore, say). What is written here stays ⏱ until {@link #useHere}, or, when not passive, until that one has
     * been quiet for 30 minutes and this one has read its own messages anew. Receiving goes on. «Сообщения ждут: сеть
     * была активна на другом устройстве · Использовать здесь».
     */
    public static boolean chatHeld() {
        return state().held;
    }

    /**
     * Whether the chat with {@code id} has older rows than the {@code pages} pages read: the snapshot holds those
     * pages and they came full. Ask for one more page then, even if the last added no message to show (reactions).
     */
    public static boolean chatHasMore(@NonNull String id, int pages) {
        ChatView v = state().chat;
        return v != null && v.id.equals(id) && v.pages >= pages && v.more;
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
