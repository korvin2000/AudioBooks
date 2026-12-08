package com.fanok.audiobooks.friends.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * The phone's side of TR/1 against one store (friends-network.md 4.5, 13, 14; ANDROID.md 6): a round publishes what
 * the user did, sends the store what it lacks, reads the subscriptions and applies what came, so that the friendship
 * rules and the friends' statuses follow from the objects alone. Everything persists through {@link Local}, which
 * the caller owns; one thread at a time, never the main one. Not thread-safe.
 */
public final class Sync {

    /** A way to the store: a request in, the store's answer out; an {@link IOException} when none came. */
    public interface Transport {
        byte[] call(byte[] request) throws IOException;
    }

    /** The phone's own state, persisted by the caller. Streams are {@link TrObject#stream}s. */
    public interface Local {

        /** Runs {@code body} as one transaction: all of its writes, or none. */
        void atomically(Runnable body);

        /** A setting by name ({@link #MASTER} and the like), null when absent. */
        byte[] value(String key);

        /** Stores a setting; null removes it. */
        void value(String key, byte[] value);

        /** The object held for {@code stream}, or null. */
        TrObject object(String stream);

        /** Holds {@code o}, signed by {@code pk}, for {@code stream}; the store has it when {@code known}. */
        void object(String stream, byte[] pk, TrObject o, boolean known);

        /** The store has {@code stream} at {@code ver} or newer (a mark only ever raised). */
        void known(String stream, long ver);

        /** The objects of the owners of {@code pks} whose version the store is not known to have, by stream. */
        Map<String, TrObject> unknown(Collection<byte[]> pks);

        /** The objects of type {@code type} of the owner of {@code pk}, by stream. */
        Map<String, TrObject> objects(byte[] pk, long type);

        /** Page {@code page} of list {@code list} of the friend {@code pk} as it now reads, in place of the last. */
        void entries(byte[] pk, int list, int page, List<Shelf.Entry> entries);

        /** Forgets every list entry of {@code pk}. */
        void forgetEntries(byte[] pk);

        /** The store may have lost anything: no object counts as known to it any more (cards are left as they are). */
        void forgetKnown();

        Identity identity(byte[] pk);

        List<Identity> identities(byte[] shortId);

        void identity(Identity id);

        Peer peer(byte[] pk);

        List<Peer> peers();

        void peer(Peer p);

        /** The cursor of a subscription, 0 before the first read. */
        long cursor(int kind, byte[] shortId);

        void cursor(int kind, byte[] shortId, long cursor);

        void forgetCursors();

        /** The card of {@code ref}, or null. */
        byte[] card(byte[] ref);

        void card(byte[] ref, byte[] card, boolean known);

        /** Cards the store is not known to have. */
        List<byte[]> unknownCards();

        /**
         * Keeps an object no known key verifies yet, a bounded number of them; true when the oldest had to go to make
         * room (it is lost unless read again).
         */
        boolean orphan(TrObject o);

        /** Takes back the orphans of {@code shortId}. */
        List<TrObject> orphans(byte[] shortId);

        // ---- the chats ({@link Msg}) ----

        /** The numbers of the chat with {@code pk}; null before anything of it. */
        Msg.Counters counters(byte[] pk);

        void counters(byte[] pk, Msg.Counters c);

        /** The keys of every chat that has numbers. */
        List<byte[]> chats();

        /** My messages to {@code pk} still to be acknowledged (a state below DELIVERED), by number. */
        List<Msg.Row> outbox(byte[] pk);

        /** The message of the chat with {@code pk}, of my side or theirs, numbered {@code n}; null for none. */
        Msg.Row message(byte[] pk, boolean mine, long n);

        /**
         * Keeps {@code r}, its id set; false, and nothing kept, when a message of that chat, side and number is held
         * already. A failure of the storage is thrown, never taken for "held already".
         */
        boolean message(Msg.Row r);

        /** Message {@code r.id} now has {@code r}'s number, state and version. */
        void update(Msg.Row r);

        /** My messages to {@code pk} that version {@code ver} carried, still queued: the store took them (SENT). */
        void accepted(byte[] pk, long ver);

        /**
         * My numbered messages to {@code pk} up to {@code n}: acknowledged (DELIVERED), but a WITHDRAWN or RETIRED one,
         * which stays so for good (idempotent: called on every read and sealing).
         */
        void delivered(byte[] pk, long n);

        /**
         * Forgets message {@code id} of the chat with {@code pk}, or every message of it for a negative id: one of mine
         * not acknowledged yet stays as WITHDRAWN (unseen, never sent, never brought back), a RETIRED one stays, the
         * rest go.
         */
        void forget(byte[] pk, long id);
    }

    /** What {@link #add} did; a request that could not reach the store is the caller's to queue. */
    public enum Added { DONE, NOT_FOUND, BAD_CODE, SELF, ALREADY }

    /** Settings: the master secret (32 bytes), the nickname (UTF-8), the proof of work (4 bytes). */
    public static final String MASTER = "master", NICK = "nick", POW = "pow";
    /** Numbers: the version counter, the code number in use, and flags. */
    static final String VER = "ver", CODE = "code", PASSIVE = "passive", CATCHUP = "catchup", RENAMED = "renamed";
    /**
     * The store's id, its clock's offset (s), the last full re-read (Unix s), the status to publish and its event.
     * The re-read's key was "reread" up to 8.6.3: under a new one every install reads the store once more right
     * after the update, so participants removed from the store leave its lists at once, not within a week.
     */
    static final String RELAY = "relay", OFFSET = "offset", REREAD = "reread2", STATUS = "status", EVENT = "event";
    /** The highest version of mine the store took; a full re-read due at the next unmetered round (an orphan lost),
     *  and when the last one ran (Unix s): at most one a day. */
    static final String ACKED = "acked", FULL = "full", FULL_AT = "full_at";
    private static final long DAY = 24 * 3600;
    /** ShortIDs of the addressees of my own LINKs whose IDENTITY is still to come, 6 bytes each. */
    static final String SEEK = "seek";
    /** A window file's MD5 as last applied, by "w:" and its name; my consent to be copied into the window (0/1). */
    static final String WINDOW = "w:", MIRROR = "mirror";
    /** My status goes out open as well (0/1); one open "left" is still to go after it was switched off (0/1). */
    static final String PUBLIC = "public", PUBLIC_LEFT = "public_left";
    /**
     * By "greet:" and a key in hex: the greeting my next LINK to them carries. By "refused:" and a stream of mine:
     * the version the store refused for a day (it no longer counts as waiting; a newer one does). Armed (1): nothing
     * of the chats goes out until my own stream has been read again (a takeover, a restore, a store that went back).
     */
    static final String GREET = "greet:", REFUSED = "refused:", MSG_GATE = "msg_gate";
    /**
     * The chat fence, apart from {@link #PASSIVE} (which keeps its 8.6 meaning): the minute of the newest event of a
     * STATUS of another install of mine seen after the last «Использовать здесь»; whether my chats are held for it
     * (1, until 30 minutes after it, then my own stream is read again); the minute of that takeover (-1 none).
     * The SHA-256 of objects that could not be understood, 32 bytes each, the newest last (the quarantine: kept,
     * passed on, never read; a hint, a read in progress has its own); those an older app quarantined, to read again
     * once; the app's version.
     */
    static final String OTHER_AT = "other_at", HELD = "chat_held", TAKEN = "taken_at", QUARANTINE = "quarantine",
            REVISIT = "revisit", APP = "app_version";
    /** My chats are held this long (minutes) after another install of mine was last there. */
    static final long FENCE = 30;
    /** The quarantine kept at most (the persisted hint only); a test may set it lower. */
    int quarantineCap = 128;

    private static final int CALLS = 8;
    private static final int SEEKS = 64;
    /** A version may run this many minutes ahead of the clock (the node refuses an hour). */
    private static final long AHEAD = 30;
    private static final long WEEK = 7 * 24 * 3600;
    /** How long a refused object rests: an hour, six, then a day. */
    private static final long[] HOLDS = {3600, 6 * 3600, 24 * 3600};

    private final Local local;
    private final Keys keys;
    private final byte[] install;
    private final LongSupplier clock;
    private final Runnable caughtUp;
    private final SecureRandom random = new SecureRandom();
    /** Refused streams, or owners (their pk in hex), resting: until when (store s) and how often. */
    private final Map<String, long[]> holds = new HashMap<>();
    /** The status waited one round for its card already: the next one goes without it. */
    private boolean statusWaited;
    /** While a window file of another relay than mine is applied: nothing counts as known to my relay. */
    private boolean copy;
    /** The project's pinned key, which alone signs a MANIFEST that counts; null while none is pinned. */
    private byte[] project;
    /** «Сейчас в сети» is on screen: the open network is read on a metered one too. */
    private boolean around;
    /** The store's last answer had more to give. */
    private boolean more;
    /**
     * An answer of this round came from the store known before, gone back nowhere: only then may a request carry my
     * MSG (a store reset is seen only in its answer). The stored chats were reconciled since this started.
     */
    private boolean confirmed;
    private boolean reconciled;
    /** The quarantine as stored ({@link #QUARANTINE}), hex hashes; null until read. */
    private Set<String> quarantine;
    /** The objects the read in progress found it cannot understand: skipped through to its commit. */
    private Set<String> skipping = Collections.emptySet();
    private final CardSync cards;
    private final ShelfSync shelves;
    final ChatSync chats; // package-private: tests look at what waits for the clock
    private final Friendships friends;

    /**
     * {@code install}: this install's 4 random bytes; {@code clock}: Unix milliseconds; {@code caughtUp}: run when a
     * catch-up is complete, before anything is published (in that answer's transaction: if it throws, the catch-up
     * repeats). A restored install keeps its new number there.
     */
    public Sync(Local local, Keys keys, byte[] install, LongSupplier clock, Runnable caughtUp) {
        this.local = local;
        this.keys = keys;
        this.install = install.clone();
        this.clock = clock;
        this.caughtUp = caughtUp;
        cards = new CardSync(local, clock);
        shelves = new ShelfSync(local, keys, clock);
        chats = new ChatSync(local, keys, clock, this::now, this::chatOpen, this::quarantined);
        friends = new Friendships(local, keys, shelves, chats);
    }

    // ---- the quarantine ----

    /**
     * One object of an answer (or of a window file, a DHT record, a stored MSG read again) could not be understood:
     * what was written for the answer is undone, the object quarantined in a transaction of its own, and the answer
     * read again without it ({@link #applying}).
     */
    static final class Poisoned extends RuntimeException {
        final byte[] raw;

        Poisoned(byte[] raw, Throwable cause) {
            super(cause);
            this.raw = raw;
        }
    }

    /**
     * Runs {@code body} as one transaction. When an object in it cannot be understood ({@link Poisoned}), all of it
     * is undone, the object is skipped from then on in this read (and kept in the quarantine as a hint for later
     * ones), and {@code body} runs again: once more per distinct object that fails, never twice for one. Whenever a
     * run fails (a poisoned object, the storage), {@code undo} puts back the attempt's own memory first.
     */
    private void applying(Runnable body, Runnable undo) {
        Set<String> outer = skipping;
        skipping = new HashSet<>(outer);
        try {
            while (true) {
                boolean done = false;
                try {
                    local.atomically(body);
                    done = true;
                    return;
                } catch (Poisoned p) {
                    byte[] hash = Bytes.sha256(p.raw);
                    if (!skipping.add(Bytes.hex(hash))) {
                        throw p; // the same one again: no way forward
                    }
                    java.util.logging.Logger.getLogger("Friends").warning("quarantined: " + p.getCause());
                    local.atomically(() -> quarantine(hash));
                } finally {
                    if (!done) {
                        undo.run();
                    }
                }
            }
        } finally {
            skipping = outer;
        }
    }

    private static final Runnable NOTHING = () -> {
    };

    /** {@link #applying(Runnable, Runnable)} with no memory of its own to put back. */
    private void applying(Runnable body) {
        applying(body, NOTHING);
    }

    private Set<String> quarantine() {
        if (quarantine == null) {
            quarantine = new LinkedHashSet<>();
            for (byte[] h : hashes(value(QUARANTINE))) {
                quarantine.add(Bytes.hex(h));
            }
        }
        return quarantine;
    }

    /** The SHA-256 hashes {@code b} holds one after another (a shorter tail is none). */
    private static List<byte[]> hashes(byte[] b) {
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i + 32 <= b.length; i += 32) {
            out.add(Arrays.copyOfRange(b, i, i + 32));
        }
        return out;
    }

    /** Whether {@code raw} is quarantined: kept and passed on, never read. */
    boolean quarantined(byte[] raw) {
        if (skipping.isEmpty() && quarantine().isEmpty()) {
            return false;
        }
        String h = Bytes.hex(Bytes.sha256(raw));
        return skipping.contains(h) || quarantine().contains(h);
    }

    private void quarantine(byte[] hash) {
        byte[] q = Bytes.cat(value(QUARANTINE), hash);
        local.value(QUARANTINE, Arrays.copyOfRange(q, Math.max(0, q.length - 32 * quarantineCap), q.length));
        quarantine = null;
        revisited(Bytes.hex(hash));
    }

    /** Whether {@code raw} was quarantined by an older app: read again once, the store's copy being the same. */
    private boolean revisit(byte[] raw) {
        byte[] r = local.value(REVISIT);
        if (r == null) {
            return false;
        }
        byte[] h = Bytes.sha256(raw);
        for (byte[] q : hashes(r)) {
            if (Arrays.equals(h, q)) {
                return true;
            }
        }
        return false;
    }

    /** {@code hash} was read again (or quarantined anew): no more to revisit. */
    private void revisited(String hash) {
        byte[] r = local.value(REVISIT);
        if (r == null) {
            return;
        }
        Bytes.Writer rest = new Bytes.Writer();
        for (byte[] h : hashes(r)) {
            if (!Bytes.hex(h).equals(hash)) {
                rest.put(h);
            }
        }
        local.value(REVISIT, rest.size() == 0 ? null : rest.toByteArray());
    }

    /**
     * This app is of version {@code code}: on a change (an update) the quarantine goes and its objects, of any type,
     * are read again: every subscription from 0 (not a catch-up), the store's copy of each read past the equality
     * that would skip it; a stored MSG by the next reconciling.
     */
    public void app(long code) {
        if (num(APP, -1) != code) {
            local.atomically(() -> {
                byte[] q = local.value(QUARANTINE);
                if (q != null && q.length > 0) {
                    local.value(REVISIT, Bytes.cat(value(REVISIT), q));
                    rewind(false, false);
                }
                local.value(QUARANTINE, null);
                put(APP, code);
            });
            quarantine = null;
            reconciled = false;
        }
    }

    /**
     * A new identity in an empty {@code local}: its master secret, nickname and first code number. Its IDENTITY goes
     * out once the proof of work is stored under {@link #POW}.
     */
    public static void create(Local local, byte[] master, String nick) {
        int code = new Keys(master).codeNumber(0);
        local.atomically(() -> {
            local.value(MASTER, master.clone());
            local.value(NICK, Bytes.utf8(Bytes.cut(nick.trim(), Identity.MAX_NICK)));
            local.value(CODE, ByteBuffer.allocate(8).putLong(code).array());
        });
    }

    // ---- what the user does: recorded here, published by the next round ----

    /** The status to publish next, on behalf of an event at {@code event} (Unix s); its card goes after the round. */
    public void status(Status draft, long event, Card card) {
        local.atomically(() -> {
            local.value(STATUS, draft.encode());
            put(EVENT, event);
            if (card != null) {
                cards.keep(card, false);
            }
        });
    }

    /**
     * What my lists ({@link Shelf#FAVORITES}…) should hold, the cards of their entries, and the book playing (its
     * pct alone re-seals a page at most every 10 min); published by the next batch as the fewest changed pages.
     */
    public void lists(Map<Integer, List<Shelf.Entry>> want, Collection<Card> named, byte[] playing) {
        local.atomically(() -> {
            for (Card c : named) {
                cards.keep(c, false);
            }
        });
        shelves.lists(want, playing);
    }

    /** Whether an own page came from the store since the last call: the app's lists are to be planned again. */
    public boolean replan() {
        return shelves.replan();
    }

    /** Asks {@code pk} to be friends, or accepts their request. */
    public void befriend(byte[] pk) {
        friends.befriend(pk);
        reread(pk);
    }

    /**
     * A request to {@code pk} (someone found, or seen in «Сейчас в сети»), as things stand: none yet, it goes; theirs
     * waiting, it accepts; mine sent already or friends, nothing at all (no LINK sealed again).
     */
    public void request(byte[] pk) {
        request(pk, "");
    }

    /** The same with a greeting ({@link Link#MAX_GREETING} bytes at most), which a new request carries. */
    public void request(byte[] pk, String greeting) {
        Peer p = local.peer(pk);
        int relation = p == null ? Peer.NONE : p.relation();
        if (relation == Peer.NONE || relation == Peer.INCOMING) {
            if (relation == Peer.NONE && local.identity(pk) != null) {
                friends.greet(pk, greeting);
            }
            befriend(pk);
        }
    }

    /** Their stored MSG to me is read again once {@code pk} is a friend: what came before the friendship. */
    private void reread(byte[] pk) {
        Peer p = local.peer(pk);
        if (p != null && p.relation() == Peer.FRIEND) {
            applying(() -> chats.reread(pk));
        }
    }

    // ---- the chats ----

    /**
     * Writes {@code text} to the friend {@code pk}: in parts when long, {@link Msg#PARTS} at most (the rest is left
     * out); sealed by the next batch. While the writer fence is closed ({@link #chatOpen}: another install of mine was
     * active lately, or the store is being read again) it waits unnumbered, ⏱. False when nothing is queued: no
     * friend, or nothing to say.
     */
    public boolean send(byte[] pk, String text) {
        List<String> parts = Msg.split(text.trim(), Msg.PARTS);
        if (parts.isEmpty() || !writer(pk)) {
            return false;
        }
        chats.send(pk, parts);
        return true;
    }

    /**
     * Recommends book {@code card} to the friend {@code pk} with {@code note}: the card goes to the store before the
     * message, as a status's does. {@code ref} alone when there is no card here.
     */
    public boolean recommend(byte[] pk, byte[] ref, Card card, String note) {
        if (!writer(pk) || ref.length != 6) {
            return false;
        }
        local.atomically(() -> {
            if (card != null && Arrays.equals(card.ref(), ref)) {
                cards.keep(card, false);
            }
            List<String> cut = Msg.split(note.trim(), 1, Msg.ITEM - 6); // within one item, its ref with it
            chats.queue(pk, Msg.BOOK, Msg.book(ref, cut.isEmpty() ? "" : cut.get(0)));
        });
        return true;
    }

    /**
     * A reaction to the friend {@code pk}: {@code target} {@link Msg#YOURS} (their message {@code n}), {@link Msg#MINE}
     * (my message {@code n}) or {@link Msg#YOUR_BOOK} (their book {@code ref} from the feed); an empty {@code emoji}
     * takes it back. The latest per target counts.
     */
    public boolean react(byte[] pk, int target, long n, byte[] ref, String emoji) {
        if (!writer(pk) || (target == Msg.YOUR_BOOK ? ref == null || ref.length != 6 : n < 1)) {
            return false;
        }
        chats.queue(pk, Msg.REACTION, Msg.reaction(target, n, ref, emoji.trim()));
        return true;
    }

    /**
     * «Удалить у себя» (message row {@code id}), or with a negative id «Очистить переписку»: the rows go, the numbers
     * stay; what was not acknowledged yet is withdrawn too, so the next batch takes it off the store.
     */
    public void forget(byte[] pk, long id) {
        local.atomically(() -> local.forget(pk, id));
    }

    /** What {@code pk}'s app is known to read: {@link Msg#FEATURE} from a status or a message of theirs; 0 unknown. */
    public int features(byte[] pk) {
        return chats.features(pk);
    }

    /** When something last went to or came from {@code pk} (Unix ms, 0 not since start); any friend for null. */
    public long talked(byte[] pk) {
        return chats.talked(pk);
    }

    /** The greeting of {@code pk}'s LINK to me as stored; "" for none, or one that does not open. */
    public String greeting(byte[] pk) {
        TrObject theirs = local.object(TrObject.stream(pk, Link.TYPE, keys.shortId));
        Identity from = local.identity(pk);
        try {
            return theirs == null || from == null ? "" : Link.open(theirs, keys, from).greeting;
        } catch (TrException e) {
            return "";
        }
    }

    /**
     * Whether the store answered the last round: while it does not, a chat's window is cut to what a DHT record
     * carries ({@link #dhtMessage}), the record then being the only way out; so is one whose message of mine has
     * waited 30 minutes for its acknowledgement, whatever the store does (the friend may reach only the DHT).
     */
    public void reachable(boolean reached) {
        chats.offline = !reached;
    }

    /**
     * The MSG my DHT record carries (320 bytes at most, the chats in turn): any chat's while the store is out of
     * reach, else only one whose message (mine, or theirs I acknowledged) has waited 30 minutes; never from an
     * install that only reads or before my own stream was read again; null otherwise.
     */
    public TrObject dhtMessage() {
        return chatOpen() ? chats.forDht() : null;
    }

    /** My DHT record went out: the next chat's MSG goes in it next time. */
    public void dhtRotate() {
        chats.dhtNext();
    }

    private boolean writer(byte[] pk) {
        Peer p = local.peer(pk);
        return p != null && p.relation() == Peer.FRIEND && local.identity(pk) != null;
    }

    /**
     * The chat fence (the owner's choice, «Ждать подтверждения»), apart from {@link #passive}: my messages are
     * numbered, sealed and put in my DHT record only by an install that is not passive, is not held ({@link #HELD}: no
     * status of another install of mine with an event within 30 minutes, after the last «Использовать здесь»), has
     * caught up, and has read its own stream anew since the gate was armed. When the 30 minutes are over, the fence
     * opens only through that read (persisted, done by a round). Two installs can both write only in a genuine overlap
     * within those 30 minutes; then a message may be lost or sent twice (the friend keeps one per number).
     */
    boolean chatOpen() {
        return num(PASSIVE, 0) == 0 && num(HELD, 0) == 0 && num(CATCHUP, 0) == 0 && num(MSG_GATE, 0) == 0;
    }

    /** Whether my messages wait for the fence: this install passive, or held after another install was there. */
    public boolean chatHeld() {
        return num(PASSIVE, 0) != 0 || num(HELD, 0) != 0;
    }

    /** Hides their request as it stands; a newer one shows again. */
    public void decline(byte[] pk) {
        friends.decline(pk);
    }

    /** Ends the friendship or the request: my LINK says no, and what they shared is forgotten. */
    public void remove(byte[] pk) {
        friends.remove(pk);
    }

    public void rename(byte[] pk, String alias) {
        friends.rename(pk, alias);
    }

    public void nick(String nick) {
        local.atomically(() -> {
            local.value(NICK, Bytes.utf8(Bytes.cut(nick.trim(), Identity.MAX_NICK)));
            put(RENAMED, 1);
        });
    }

    /**
     * Pins the project's key ({@link Manifest}): its objects are verified by it, its IDENTITY known or not, and are
     * subscribed to where the catalogue is not read. Null, or all zeros, pins none.
     */
    public void project(byte[] pk) {
        project = pk == null || Arrays.equals(pk, new byte[pk.length]) ? null : pk.clone();
    }

    /**
     * «Показывать всем, что я слушаю» (with «Показывать, что я слушаю»): each status goes out open too (PUBLIC);
     * switched off, one open status saying "left" goes, then nothing.
     */
    public void open(boolean on) {
        if ((num(PUBLIC, 0) != 0) != on) {
            local.atomically(() -> {
                put(PUBLIC, on ? 1 : 0);
                put(PUBLIC_LEFT, on ? 0 : 1);
            });
        }
    }

    /** «Сейчас в сети» is on screen ({@code on}): the open network is read even on a metered network. */
    public void around(boolean on) {
        around = on;
    }

    /** Whether I let the relay copy me into the window on Yandex Disk; null while not decided (then not). */
    public Boolean mirrored() {
        return local.value(MIRROR) == null ? null : num(MIRROR, 0) != 0;
    }

    /** My consent to be copied into the window, carried by my IDENTITY ({@code caps 0x8000}): sealed again. */
    public void mirrored(boolean on) {
        if (!Boolean.valueOf(on).equals(mirrored())) {
            local.atomically(() -> {
                put(MIRROR, on ? 1 : 0);
                put(RENAMED, 1);
            });
        }
    }

    /**
     * The consent's default, on, where the window may be used: only once a first catch-up has read what I published,
     * so a restored install takes my name and my choice from my IDENTITY rather than overriding them.
     */
    public void mirroredByDefault() {
        if (mirrored() == null && num(REREAD, 0) != 0 && num(CATCHUP, 0) == 0) {
            mirrored(true);
        }
    }

    /** Revokes the add code: the next number with a secret. */
    public void newCode() {
        put(CODE, keys.codeNumber(code() + 1));
    }

    /**
     * «Использовать здесь»: leaves the passive mode another install's newer status put this one in. Its status goes at
     * once, but nothing of the chats until my own stream has been read again ({@link #MSG_GATE}): what the other
     * install wrote is merged first, never overwritten from this one's older view. A status of the other one after
     * this makes this one passive again.
     */
    public void takeOver() {
        local.atomically(() -> {
            put(PASSIVE, 0);
            put(HELD, 0);
            put(TAKEN, minute()); // what the other install did up to now holds nothing any more
            gate();
        });
    }

    /** Nothing of the chats goes out until my own stream is read from 0 again, in an answer the store finished. */
    private void gate() {
        put(MSG_GATE, 1);
        local.cursor(Wire.Sub.OWNER, keys.shortId, 0);
    }

    /**
     * This install was restored from a backup: read the store before publishing anything. The status the backup holds
     * is looked at too: the store may give the very same, which then is never read as new.
     */
    public void restored() {
        local.atomically(() -> {
            rewind(true, true);
            TrObject status = local.object(TrObject.stream(keys.pk, Status.TYPE, Bytes.NONE));
            if (status != null) {
                observe(status);
            }
        });
    }

    /**
     * A status of mine, verified, whatever its version and whether it replaces the one held: from another install
     * (another number), with an event after my last takeover, it holds my chats while that event is under 30 minutes
     * old ({@link #HELD}). It never makes this install passive by itself: that is {@link #PASSIVE}'s, as in 8.6.
     */
    private void observe(TrObject o) {
        try {
            Status st = Status.open(o, Keys.GROUP_EPOCH, keys.group(Keys.GROUP_EPOCH));
            byte[] at = Field.find(st.fields, Status.INSTALL);
            long event = o.ver - st.dt;
            if (at == null || Arrays.equals(at, install) || event <= num(TAKEN, -1)) {
                return;
            }
            put(OTHER_AT, Math.max(num(OTHER_AT, 0), event));
            if (minute() - event < FENCE) {
                put(HELD, 1);
            }
        } catch (TrException e) {
            // not a status of this app's
        }
    }

    /**
     * Reads every subscription from 0 again; with {@code catchUp} publishing nothing until done (a restore, another
     * store, a store gone back), else publishing as ever (the weekly re-read, an orphan lost); with {@code known}, the
     * store is taken to have lost what it had: my objects go again, and the cards I name are asked about again.
     */
    private void rewind(boolean known, boolean catchUp) {
        local.forgetCursors();
        if (known) {
            local.forgetKnown();
            for (byte[] ref : mine()) {
                byte[] card = local.card(ref);
                if (card != null) {
                    local.card(ref, card, false);
                }
            }
        }
        if (catchUp) {
            put(CATCHUP, 1);
            put(MSG_GATE, 1);
        }
        holds.clear();
    }

    /** The refs I name myself: my status's book and the entries of my pages. */
    private List<byte[]> mine() {
        List<byte[]> refs = new ArrayList<>();
        try {
            TrObject status = local.object(TrObject.stream(keys.pk, Status.TYPE, Bytes.NONE));
            if (status != null) {
                refs.add(Status.open(status, Keys.GROUP_EPOCH, keys.group(Keys.GROUP_EPOCH)).book);
            }
        } catch (TrException e) {
            // not a status of this app's
        }
        refs.addAll(shelves.refs());
        return refs;
    }

    // ---- what the screens show ----

    public String nick() {
        byte[] nick = local.value(NICK);
        return nick == null ? "" : Bytes.text(nick);
    }

    /** The code number in use; its secret is never 0. */
    public int code() {
        return (int) num(CODE, 0);
    }

    /**
     * Whether this install only reads (8.6's meaning, unchanged): another install of mine published a newer status;
     * only «Использовать здесь» ({@link #takeOver}) ends it.
     */
    public boolean passive() {
        return num(PASSIVE, 0) != 0;
    }

    /** Whether the store took my IDENTITY. */
    public boolean registered() {
        String me = TrObject.stream(keys.pk, Identity.TYPE, Bytes.NONE);
        return local.object(me) != null && !local.unknown(Collections.singletonList(keys.pk)).containsKey(me);
    }

    /** Whether the last round ended caught up: the store had nothing more to give, and nothing of mine waits. */
    public boolean caughtUp() {
        return !more && !unpublished();
    }

    /**
     * Whether something of mine waits to be published or to reach the store; an object the store refused for a day
     * ({@link #REFUSED}) no longer counts, a newer version of it does.
     */
    public boolean unpublished() {
        if (local.value(STATUS) != null || num(RENAMED, 0) != 0 || shelves.pending()
                || !local.unknownCards().isEmpty()) {
            return true;
        }
        long minute = minute();
        for (Map.Entry<String, TrObject> e : local.unknown(Collections.singletonList(keys.pk)).entrySet()) {
            if (!e.getValue().expired(minute) && num(REFUSED + e.getKey(), -1) != e.getValue().ver) {
                return true; // an expired one goes nowhere any more
            }
        }
        for (Peer p : local.peers()) {
            if (p.dirty) {
                return true;
            }
        }
        return chats.pending();
    }

    // ---- the store ----

    /**
     * One round against the store. SYNC first, until it has nothing more to give and nothing is left to send: it
     * reads, and publishes my IDENTITY, LINKs and STATUS (whose book's card goes just before it, the STATUS waiting
     * one round at most when that fails). Then the cards my pages name, then my pages in further calls: a page never
     * goes before its cards, and when they fail only the pages wait. At most 8 calls of SYNC; a failed one ends the
     * round, whatever was applied before it stays. Last, the cards of what friends listen to.
     */
    public void round(Transport t, boolean metered) throws IOException {
        try {
            long wall = clock.getAsLong() / 1000;
            if (wall - num(REREAD, 0) > WEEK) { // catches a store rolled back under the same id
                local.atomically(() -> {
                    put(REREAD, wall);
                    rewind(true, false);
                });
            }
            if (!metered && num(FULL, 0) != 0 && wall - num(FULL_AT, 0) > DAY) { // an orphan was lost: read it all
                local.atomically(() -> {
                    put(FULL, 0);
                    put(FULL_AT, wall);
                    rewind(false, false);
                });
            }
            confirmed = false; // no answer of this round yet: nothing of the chats in the first request
            if (!reconciled) { // what was kept while this one did not read, before anything is sealed
                applying(chats::reconcile);
                reconciled = true;
            }
            Exchange x = new Exchange();
            if (writable()) {
                x.status = statusCard(t);
                seal(x.status);
            }
            exchange(t, metered, x, false);
            if (writable()) {
                boolean put;
                try {
                    cards.put(t, local.unknownCards());
                    put = true;
                } catch (IOException | TrException e) {
                    put = false; // the pages wait for their cards
                }
                for (int again = 0; put && again < 2; again++) { // twice: pages a rebase gives back go again
                    sealPages();
                    if (pick(x.wanted, x.sent, 0, true).isEmpty()) {
                        break;
                    }
                    exchange(t, metered, x, true);
                }
            }
        } catch (TrException e) {
            throw new IOException(e);
        }
        try {
            cards.friends(t);
        } catch (IOException e) {
            // tried again next round
        }
    }

    /** What the SYNC calls of one round share. */
    private static final class Exchange {
        final Set<String> sent = new HashSet<>();
        final Set<String> retried = new HashSet<>();
        Set<String> behind = Collections.emptySet();
        List<byte[]> wanted = Collections.emptyList();
        int calls;
        /** Whether the status may go this round: its card went, or it waited a round already. */
        boolean status = true;
    }

    /** SYNC calls until the store has nothing more to give and nothing is left to send; my pages only with {@code pages}. */
    private void exchange(Transport t, boolean metered, Exchange x, boolean pages) throws IOException, TrException {
        while (x.calls++ < CALLS) {
            List<Wire.Sub> subs = rotate(subscriptions(metered), x.behind);
            Map<String, TrObject> send = writable() ? pick(x.wanted, x.sent, Wire.sync(
                    Collections.<TrObject>emptyList(), subs).length, pages) : Collections.<String, TrObject>emptyMap();
            List<TrObject> objects = new ArrayList<>(send.values());
            Wire.Synced a = Wire.parseSync(t.call(Wire.sync(objects, subs)), subs.size());
            more = a.more;
            Set<String> sent = new HashSet<>(x.sent); // what an attempt changes in memory, put back for the next
            Set<String> retried = new HashSet<>(x.retried);
            Map<String, long[]> held = holds();
            applying(() -> absorb(a, subs, new ArrayList<>(send.keySet()), objects, x.sent,
                    x.retried), () -> {
                        x.sent.clear();
                        x.sent.addAll(sent);
                        x.retried.clear();
                        x.retried.addAll(retried);
                        holds.clear();
                        for (Map.Entry<String, long[]> e : held.entrySet()) {
                            holds.put(e.getKey(), e.getValue().clone()); // the next attempt may change them
                        }
                    });
            x.wanted = a.wanted;
            x.behind = a.more ? behind(a, subs) : Collections.<String>emptySet();
            if (writable()) {
                seal(x.status); // what the answer called for (an accepted code, a withdrawal), or a catch-up held
            }
            if (!a.more && num(CATCHUP, 0) == 0 && (!writable() || pick(x.wanted, x.sent, 0, pages).isEmpty())) {
                break;
            }
        }
    }

    /**
     * Puts the card of the book my status draft names before the status goes; false when that failed and the status
     * is to wait for it, which it does one round at most.
     */
    private boolean statusCard(Transport t) {
        try {
            byte[] draft = local.value(STATUS);
            Set<String> named = chats.recommended(); // a recommendation's card goes first too
            if (draft != null) {
                named.add(Bytes.hex(Status.decode(draft).book));
            }
            List<byte[]> put = new ArrayList<>();
            for (byte[] unknown : named.isEmpty() ? Collections.<byte[]>emptyList() : local.unknownCards()) {
                if (named.contains(Bytes.hex(Card.parse(unknown).ref()))) {
                    put.add(unknown);
                }
            }
            if (!put.isEmpty()) {
                cards.put(t, put);
            }
            statusWaited = false;
            return true;
        } catch (IOException | TrException e) {
            statusWaited = !statusWaited;
            return !statusWaited;
        }
    }

    private static String key(Wire.Sub s) {
        return s.kind + Bytes.hex(s.sid);
    }

    /**
     * The subscriptions an answer cut short or did not reach: below its highest cursor, the bound of a fully served
     * one. They go first in the next request, so no peer waits behind a busy one.
     */
    private static Set<String> behind(Wire.Synced a, List<Wire.Sub> subs) {
        long top = 0;
        for (long c : a.cursors) {
            top = Math.max(top, c);
        }
        Set<String> out = new HashSet<>();
        for (int i = 0; i < subs.size(); i++) {
            if (a.cursors.get(i) < top) {
                out.add(key(subs.get(i)));
            }
        }
        return out;
    }

    private static List<Wire.Sub> rotate(List<Wire.Sub> subs, Set<String> first) {
        List<Wire.Sub> out = new ArrayList<>();
        for (Wire.Sub s : subs) {
            if (first.contains(key(s))) {
                out.add(s);
            }
        }
        for (Wire.Sub s : subs) {
            if (!first.contains(key(s))) {
                out.add(s);
            }
        }
        return out;
    }

    /**
     * Adds the owner of {@code code} named {@code nick} (any case): finds them by the code's tag, sends my LINK with
     * the code's secret; ALREADY only for a friend (my pending request goes again, with this code).
     */
    public Added add(Transport t, String nick, String code) throws IOException {
        return add(t, nick, code, "");
    }

    /** The same, my request carrying {@code greeting} ({@link Link#MAX_GREETING} bytes at most). */
    public Added add(Transport t, String nick, String code, String greeting) throws IOException {
        AddCode c;
        try {
            c = AddCode.parse(code);
        } catch (TrException e) {
            return Added.BAD_CODE;
        }
        String name = nick.trim();
        if (c.matches(keys.pk) && name.equalsIgnoreCase(nick())) {
            return Added.SELF;
        }
        TrObject match = null;
        Identity id = null;
        for (TrObject o : find(t, Wire.BY_ID, c.prefix())) {
            Identity candidate = identityOf(o);
            if (candidate != null && c.matches(candidate.pk) && candidate.nick.equalsIgnoreCase(name)) {
                if (id != null && !Arrays.equals(id.pk, candidate.pk)) {
                    return Added.NOT_FOUND; // two of that name and tag: none to choose
                }
                id = candidate;
                match = o;
            }
        }
        if (id == null) {
            return Added.NOT_FOUND;
        }
        if (Arrays.equals(id.pk, keys.pk)) {
            return Added.SELF;
        }
        TrObject found = match;
        byte[] pk = id.pk;
        Added[] out = {Added.DONE};
        applying(() -> {
            accept(found);
            out[0] = friends.ask(pk, c.secret);
            if (out[0] == Added.DONE && !greeting.trim().isEmpty()) {
                friends.greet(pk, greeting);
            }
            chats.reread(pk);
        });
        return out[0];
    }

    /** People whose nickname starts with {@code prefix}, any case; they join the catalogue, so they can be asked. */
    public List<Identity> search(Transport t, String prefix) throws IOException {
        byte[] q = Bytes.utf8(Bytes.cut(prefix.trim(), Wire.NICK_START));
        List<Identity> out = new ArrayList<>();
        if (q.length == 0) {
            return out;
        }
        List<TrObject> found = find(t, Wire.BY_NICK, q);
        applying(() -> {
            out.clear();
            for (TrObject o : found) {
                Identity id = identityOf(o);
                if (id != null && !Arrays.equals(id.pk, keys.pk)) {
                    accept(o);
                    out.add(id);
                }
            }
        });
        return out;
    }

    /** Whether window file {@code name}, which its folder's listing gives the MD5 {@code md5}, changed since it was read. */
    public boolean stale(String name, String md5) {
        byte[] had = local.value(WINDOW + name);
        return had == null || !Bytes.text(had).equalsIgnoreCase(md5);
    }

    /**
     * Applies a file of the window (friends-network.md 5.2) in one transaction: its objects as those of a SYNC answer
     * (verified, the newer kept, understood; IDENTITY first), no cursor touched, known to my relay only when the file
     * is a copy of it; a card shard {@code c<digit>.bin}'s cards of that digit into the cache (one cached with as many
     * fields stays), as known to the relay: its own, and too many to be pushed back from a phone. Nothing is
     * published through it. False when the file is not one (its MD5 differs, it is too large or does not parse): its
     * MD5 is then not kept, so it is read again once it changes.
     */
    public boolean window(String name, byte[] file, String md5) {
        Window w;
        try {
            w = Window.read(file, md5);
        } catch (TrException e) {
            return false;
        }
        boolean mine = Arrays.equals(w.relay, local.value(RELAY));
        int digit = name.matches("c[0-9a-f]\\.bin") ? Character.digit(name.charAt(1), 16) : -1;
        applying(() -> {
            copies(w.objects, mine);
            for (Card card : w.cards) {
                if ((card.ref()[0] >> 4 & 15) == digit) {
                    cards.keep(card, true);
                }
            }
            local.value(WINDOW + name, Bytes.utf8(md5.toLowerCase(java.util.Locale.ROOT)));
        });
        return true;
    }

    /**
     * Applies a friend's record read from the DHT (ANDROID.md 9.3), whose signature the lookup checked against the key
     * looked for: its objects as those of a SYNC answer (verified each, unknown owners kept as orphans, the newer
     * kept), none known to my relay, so the next round passes on what it lacks. False when it is no record.
     */
    public boolean dht(Dht.Item item) {
        List<TrObject> objects;
        try {
            objects = Dht.objects(item.v);
        } catch (TrException e) {
            return false;
        }
        applying(() -> copies(objects, false));
        return true;
    }

    /** Takes in objects another store holds (IDENTITY first); known to my relay only when {@code known}. */
    private void copies(List<TrObject> objects, boolean known) {
        copy = !known;
        try {
            for (TrObject o : ordered(objects)) {
                accept(o);
            }
        } finally {
            copy = false;
        }
    }

    /**
     * IDENTITY first (the keys), then LINK (who is a friend), then the rest: a message never comes before the
     * friendship of the same answer that lets it be read, nor after the withdrawal that forbids it.
     */
    private static List<TrObject> ordered(List<TrObject> objects) {
        List<TrObject> out = new ArrayList<>();
        for (int rank = 0; rank < 3; rank++) {
            for (TrObject o : objects) {
                if ((o.type == Identity.TYPE ? 0 : o.type == Link.TYPE ? 1 : 2) == rank) {
                    out.add(o);
                }
            }
        }
        return out;
    }

    private List<TrObject> find(Transport t, int mode, byte[] query) throws IOException {
        try {
            return Wire.parseFind(t.call(Wire.find(mode, query))).objects;
        } catch (TrException e) {
            throw new IOException(e);
        }
    }

    private boolean writable() {
        return num(PASSIVE, 0) == 0 && num(CATCHUP, 0) == 0 && local.value(POW) != null;
    }

    /** Mine and my inbox first, then the people I have a friendship state with, then the open network. */
    private List<Wire.Sub> subscriptions(boolean metered) {
        Map<String, Wire.Sub> subs = new LinkedHashMap<>();
        sub(subs, Wire.Sub.OWNER, keys.shortId);
        sub(subs, Wire.Sub.INBOX, keys.shortId);
        for (Peer p : local.peers()) {
            if (p.relation() != Peer.NONE && subs.size() < Wire.MAX_SUBS - 1) {
                sub(subs, Wire.Sub.OWNER, TrObject.shortId(p.pk));
            }
        }
        byte[] seek = value(SEEK);
        for (int i = 0; i < seek.length && subs.size() < Wire.MAX_SUBS - 1; i += 6) {
            sub(subs, Wire.Sub.OWNER, Arrays.copyOfRange(seek, i, i + 6));
        }
        if ((!metered || around) && num(CATCHUP, 0) == 0) {
            sub(subs, Wire.Sub.ALL, new byte[6]);
        } else if (project != null) {
            sub(subs, Wire.Sub.OWNER, TrObject.shortId(project)); // the project's list of entries all the same
        }
        return new ArrayList<>(subs.values());
    }

    private void sub(Map<String, Wire.Sub> subs, int kind, byte[] sid) {
        subs.put(kind + Bytes.hex(sid), new Wire.Sub(kind, sid, local.cursor(kind, sid)));
    }

    /**
     * What to send next, within a request of {@code base} bytes without objects: the identities the store asked
     * for, then mine, my other objects, then my friends' identities, statuses and LINKs to me; none sent this round
     * already, none resting after a refusal.
     */
    private Map<String, TrObject> pick(List<byte[]> wanted, Set<String> sent, int base, boolean pages) {
        List<Map.Entry<String, TrObject>> order = new ArrayList<>();
        for (byte[] sid : wanted) {
            for (Identity id : local.identities(sid)) {
                String s = TrObject.stream(id.pk, Identity.TYPE, Bytes.NONE);
                TrObject o = local.object(s);
                if (o != null) {
                    order.add(new AbstractMap.SimpleEntry<>(s, o));
                }
            }
        }
        List<byte[]> owners = new ArrayList<>();
        owners.add(keys.pk);
        for (Peer p : local.peers()) {
            if (p.relation() == Peer.FRIEND) {
                owners.add(p.pk);
            }
        }
        if (project != null) {
            owners.add(project); // its list of entries reaches a store that lacks it
        }
        String me = Bytes.hex(keys.pk);
        List<Map.Entry<String, TrObject>> rest = new ArrayList<>(local.unknown(owners).entrySet());
        Collections.sort(rest, (x, y) -> Integer.compare(rank(x, me), rank(y, me)));
        for (Map.Entry<String, TrObject> e : rest) {
            TrObject o = e.getValue();
            if (e.getKey().startsWith(me) || o.type == Identity.TYPE || o.type == Status.TYPE
                    || o.type == Link.TYPE && Arrays.equals(o.key, keys.shortId)
                    || o.type == Msg.TYPE // a friend's message to anyone, as their DHT record had it
                    || o.type == Manifest.TYPE && e.getKey().startsWith(Bytes.hex(project))) {
                order.add(e);
            }
        }
        Map<String, TrObject> out = new LinkedHashMap<>();
        long now = now();
        long minute = TrObject.minute(now);
        int size = base;
        for (Map.Entry<String, TrObject> e : order) {
            String s = e.getKey();
            TrObject o = e.getValue();
            if (out.size() == Wire.MAX_OBJECTS || out.containsKey(s) || sent.contains(s + ' ' + o.ver)
                    || held(s, o.ver, now) || o.expired(minute) || !pages && o.type == Shelf.TYPE && s.startsWith(me)
                    || o.type == Msg.TYPE && s.startsWith(me) && (!confirmed || !chatOpen())) {
                continue; // my pages go after their cards
            }
            if (base == 0 || size + o.raw.length <= Wire.MAX_REQUEST) {
                out.put(s, o);
                size += o.raw.length;
            }
        }
        return out;
    }

    /** 0 my IDENTITY, 1 mine, 2 others' IDENTITY, 3 others'. */
    private static int rank(Map.Entry<String, TrObject> e, String me) {
        return (e.getKey().startsWith(me) ? 0 : 2) + (e.getValue().type == Identity.TYPE ? 0 : 1);
    }

    /** The refusals' rests as they are, copied. */
    private Map<String, long[]> holds() {
        Map<String, long[]> out = new HashMap<>();
        for (Map.Entry<String, long[]> e : holds.entrySet()) {
            out.put(e.getKey(), e.getValue().clone());
        }
        return out;
    }

    /** Whether {@code stream} at {@code ver}, or its owner, rests after a refusal; a newer version never does. */
    private boolean held(String stream, long ver, long now) {
        long[] h = holds.get(stream);
        long[] owner = holds.get(stream.substring(0, 64));
        return h != null && h[0] > now && ver <= h[2] || owner != null && owner[0] > now;
    }

    /** {@code key} at {@code ver} rests after a refusal: an hour, six, then a day; true once it is the day. */
    private boolean hold(String key, long ver) {
        long[] h = holds.get(key);
        h = h == null || h[2] < ver ? new long[] {0, 0, ver} : h;
        int step = (int) Math.min(h[1]++, HOLDS.length - 1);
        h[0] = now() + HOLDS[step];
        holds.put(key, h);
        return step == HOLDS.length - 1;
    }

    /** Applies one SYNC answer; in the caller's transaction, so objects and cursors are stored together. */
    private void absorb(Wire.Synced a, List<Wire.Sub> subs, List<String> streams, List<TrObject> objects,
            Set<String> sent, Set<String> retried) {
        byte[] relay = local.value(RELAY);
        boolean reset = relay != null && !Arrays.equals(relay, a.relay);
        for (int i = 0; i < subs.size(); i++) {
            reset |= a.cursors.get(i) < subs.get(i).cursor; // the store went back: it lost what came after
        }
        if (reset) {
            rewind(true, true);
        }
        local.value(RELAY, a.relay);
        put(OFFSET, a.time - clock.getAsLong() / 1000); // versions follow the store's clock, as it judges them
        long storeMinute = TrObject.minute(a.time);
        boolean ahead = false;
        Set<String> asked = new HashSet<>();
        Set<String> carried = new HashSet<>();
        for (byte[] sid : a.wanted) {
            asked.add(Bytes.hex(sid));
        }
        for (TrObject o : objects) {
            if (o.type == Identity.TYPE) {
                carried.add(Bytes.hex(o.owner));
            }
        }
        for (int i = 0; i < objects.size(); i++) {
            TrObject o = objects.get(i);
            String s = streams.get(i);
            sent.add(s + ' ' + o.ver);
            boolean mine = s.startsWith(Bytes.hex(keys.pk));
            if ((a.accepted >>> i & 1) != 0) {
                local.known(s, o.ver);
                if (mine) {
                    put(ACKED, Math.max(num(ACKED, 0), o.ver));
                    if (local.value(REFUSED + s) != null) {
                        local.value(REFUSED + s, null);
                    }
                    if (o.type == Msg.TYPE) {
                        chats.accepted(o); // ✓
                    }
                }
            } else if (mine && o.ver > storeMinute + 60) {
                ahead = true; // refused as from the future: my counter ran ahead of the store's clock
            } else if (asked.contains(Bytes.hex(o.owner)) && !carried.contains(Bytes.hex(o.owner)) && retried.add(s)) {
                sent.remove(s + ' ' + o.ver); // once more, after its owner's IDENTITY
            } else if (hold(o.type == Identity.TYPE ? s.substring(0, 64) : s, o.ver) && mine) {
                put(REFUSED + s, o.ver); // refused for a day now (a quota): it no longer counts as waiting
            }
        }
        if (ahead) {
            rebase(storeMinute);
        }
        for (TrObject o : ordered(a.objects)) {
            accept(o);
        }
        if (!reset) {
            confirmed = true; // the store this round talks to is the one known: my messages may go to it
            boolean own = !a.more; // whether this answer read my own stream to its end, whatever else it holds
            boolean past = false;
            for (int i = 0; i < subs.size(); i++) {
                Wire.Sub s = subs.get(i);
                local.cursor(s.kind, s.sid, a.cursors.get(i));
                if (past && a.cursors.get(i) > s.cursor) {
                    own = true; // the store serves in order: one after mine was reached, so mine was served in full
                }
                past |= s.kind == Wire.Sub.OWNER && Arrays.equals(s.sid, keys.shortId);
            }
            if (!a.more && num(CATCHUP, 0) != 0) {
                caughtUp.run(); // first: if it fails, the catch-up repeats
                put(CATCHUP, 0);
            }
            if (own && num(CATCHUP, 0) == 0 && num(MSG_GATE, 0) != 0) { // my own stream read in full again
                put(MSG_GATE, 0);
                chats.reconcile(); // what it holds, before anything of the chats is sealed
            } else if (chats.late) { // a message that looked too far ahead on an unconfirmed clock: judged again now
                chats.reconcile();
            }
            if (num(HELD, 0) != 0 && minute() - num(OTHER_AT, 0) >= FENCE) {
                put(HELD, 0); // 30 quiet minutes, on the store's clock: my own stream is read anew before any chat
                gate();
            }
        }
    }

    /**
     * My counter ran more than an hour ahead of the store, which refuses such versions: it goes back to the store's
     * minute (never below a version of mine the store took), and what it refused is sealed again from what it said.
     */
    private void rebase(long storeMinute) {
        put(VER, Math.max(storeMinute, num(ACKED, 0)));
        String me = Bytes.hex(keys.pk);
        holds.keySet().removeIf(k -> k.startsWith(me));
        for (Map.Entry<String, TrObject> e : local.unknown(Collections.singletonList(keys.pk)).entrySet()) {
            TrObject o = e.getValue();
            try {
                if (o.ver <= num(VER, 0)) {
                    continue; // within reach: it goes as it is
                } else if (o.type == Msg.TYPE) {
                    chats.reseal(e.getKey()); // its window as it now is
                } else if (o.type == Identity.TYPE) {
                    put(RENAMED, 1);
                } else if (o.type == Status.TYPE && local.value(STATUS) == null) {
                    Status s = Status.open(o, Keys.GROUP_EPOCH, keys.group(Keys.GROUP_EPOCH));
                    local.value(STATUS, new Status(s.state, s.speed, s.left, s.book, s.pos, 0,
                            Collections.<Field>emptyList()).encode());
                    put(EVENT, clock.getAsLong() / 1000);
                } else if (o.type == Link.TYPE) {
                    for (Identity to : local.identities(o.key)) {
                        friends.again(o, to);
                    }
                } else if (o.type == Shelf.TYPE) {
                    shelves.reseal(o);
                }
            } catch (TrException refused) {
                // not one this app sealed: it stays refused
            }
        }
    }

    /** Takes in an object as the store holds it: verified, the newer of its stream kept, then understood. */
    private void accept(TrObject o) {
        if (o.expired(minute())) {
            return;
        }
        byte[] pk;
        if (o.type == Identity.TYPE && o.key.length == 0) {
            Identity id = identityOf(o);
            if (id == null) {
                return;
            }
            pk = id.pk;
        } else if ((pk = signer(o)) == null) {
            if (local.orphan(o)) { // its owner's key may come later; one that had to go is read again
                put(FULL, 1);
            }
            return;
        } else if (o.type == Manifest.TYPE && Arrays.equals(pk, project) && !Manifest.valid(o)) {
            return; // an invalid list never replaces the one held
        }
        String s = o.stream(pk);
        TrObject have = local.object(s);
        boolean mine = Arrays.equals(pk, keys.pk);
        if (mine && o.type == Status.TYPE) {
            observe(o); // another install's, whatever replaces what: its event may hold my chats
        }
        boolean again = have != null && Arrays.equals(o.raw, have.raw) && revisit(o.raw); // an older app's quarantine
        if (have != null && !o.newerThan(have) && !draftOfMine(s, have, o) && !again) {
            if (!copy && (o.ver < have.ver || Arrays.equals(o.raw, have.raw))) {
                local.known(s, o.ver);
            } else if (!copy) {
                local.object(s, pk, have, false); // the same version, other bytes: the store does not have mine
            }
            if (mine && o.type == Msg.TYPE && !Arrays.equals(o.raw, have.raw) && !quarantined(o.raw)) {
                understood(o, () -> chats.adoptOlder(o, o.ver == have.ver)); // what an older window holds is kept
            }
            return;
        }
        local.object(s, pk, o, !copy);
        if (!quarantined(o.raw)) { // a quarantined one is kept and passed on, never read
            understood(o, () -> interpret(o, pk));
            if (again) {
                revisited(Bytes.hex(Bytes.sha256(o.raw)));
            }
        }
    }

    /** One step of reading what may be someone's {@code o}. */
    interface Reading {
        void read() throws TrException;
    }

    /**
     * Reads {@code o} by {@code r}: what it cannot understand (a TrException, or anything else not of the storage)
     * makes it {@link Poisoned}, so its answer is undone, it is quarantined and the answer read again without it.
     */
    static void understood(TrObject o, Reading r) {
        try {
            r.read();
        } catch (StorageException | Poisoned e) {
            throw e;
        } catch (TrException | RuntimeException e) {
            throw new Poisoned(o.raw, e);
        }
    }

    /**
     * During a catch-up, the store's copy of one of my streams, at my version or later, replaces what I hold of it
     * unsent: a restored backup's draft never wins over what another install of mine published.
     */
    private boolean draftOfMine(String s, TrObject have, TrObject o) {
        return o.ver >= have.ver && !Arrays.equals(o.raw, have.raw) && num(CATCHUP, 0) != 0
                && s.startsWith(Bytes.hex(keys.pk)) && local.unknown(Collections.singletonList(keys.pk)).containsKey(s);
    }

    private byte[] signer(TrObject o) {
        if (Arrays.equals(o.owner, keys.shortId) && o.signedBy(keys.pk)) {
            return keys.pk;
        }
        if (project != null && Arrays.equals(o.owner, TrObject.shortId(project)) && o.signedBy(project)) {
            return project;
        }
        for (Identity id : local.identities(o.owner)) {
            if (o.signedBy(id.pk)) {
                return id.pk;
            }
        }
        return null;
    }

    private void interpret(TrObject o, byte[] pk) throws TrException {
        boolean mine = Arrays.equals(pk, keys.pk);
        if (mine) {
            put(VER, Math.max(num(VER, 0), o.ver)); // my own from another install or a backup: never reuse it
            put(ACKED, Math.max(num(ACKED, 0), o.ver));
        }
        if (o.type == Identity.TYPE && o.key.length == 0) {
            Identity id = Identity.of(o);
            local.identity(id);
            if (mine && num(RENAMED, 0) == 0) {
                local.value(NICK, Bytes.utf8(id.nick));
                put(MIRROR, (id.caps & Identity.CAPS_MIRROR) != 0 ? 1 : 0); // the consent as I last published it
            } else if (!mine) {
                for (TrObject orphan : local.orphans(o.owner)) {
                    accept(orphan);
                }
                TrObject sent = local.object(TrObject.stream(keys.pk, Link.TYPE, o.owner));
                if (sent != null && unseek(o.owner)) {
                    friends.adopt(sent, id);
                    chats.reread(id.pk);
                }
                chats.adoptStored(id); // my message to them, from the store before their key
            }
        } else if (o.type == Link.TYPE && mine) {
            List<Identity> to = local.identities(o.key);
            if (to.isEmpty()) {
                seek(o.key);
            }
            for (Identity id : to) {
                friends.adopt(o, id);
                chats.reread(id.pk);
            }
        } else if (o.type == Link.TYPE && Arrays.equals(o.key, keys.shortId) && local.identity(pk) != null) {
            friends.incoming(o, local.identity(pk));
            chats.reread(pk); // a friend now: what they wrote before is read
        } else if (o.type == Msg.TYPE && mine) {
            chats.adopt(o); // another install's, or what a backup missed: merged before anything is sealed
        } else if (o.type == Msg.TYPE && Arrays.equals(o.key, keys.shortId)) {
            chats.receive(o, pk);
        } else if (o.type == Status.TYPE && mine) {
            byte[] at = Field.find(Status.open(o, Keys.GROUP_EPOCH, keys.group(Keys.GROUP_EPOCH)).fields,
                    Status.INSTALL);
            if (at != null && !Arrays.equals(at, install)) {
                put(PASSIVE, 1); // another install of mine published after this one: it alone writes (8.6)
            }
        } else if (o.type == Status.TYPE) {
            Peer p = local.peer(pk);
            if (p != null && friends.hear(p, o)) {
                local.peer(p);
            }
        } else if (o.type == Shelf.TYPE && !mine) {
            Peer p = local.peer(pk);
            if (p != null) {
                shelves.read(p, o);
            }
        } else if (o.type == Shelf.TYPE) {
            shelves.adopted();
        }
    }

    /**
     * The version of a new batch; -1 when none may be sealed: no proof of work yet, or the counter too far ahead of
     * the clock (beyond what the store takes, it goes back first: waiting for the clock would take hours).
     */
    private long version() {
        long now = now();
        if (num(VER, 0) - TrObject.minute(now) > 60) {
            rebase(TrObject.minute(now));
        }
        long counter = num(VER, 0);
        return local.value(POW) == null || counter - TrObject.minute(now) > AHEAD ? -1
                : TrObject.nextVersion(counter, now);
    }

    /**
     * Seals what waits to be published as one batch: one version, distinct salts. IDENTITY when new or renamed,
     * my LINKs that changed (a request with its greeting), the status unless it waits for its card ({@code status}
     * false), and the chats that are due ({@link ChatSync}). Chats alone wait for their turn
     * ({@link ChatSync#mayAlone}); with anything else they always ride along, and they never hold anything else back.
     */
    private void seal(boolean status) throws TrException {
        long ver = version();
        if (ver < 0) {
            return;
        }
        byte[] pow = local.value(POW);
        Map<String, TrObject> batch = new LinkedHashMap<>();
        Set<String> salts = new HashSet<>();
        Identity me = null;
        String self = TrObject.stream(keys.pk, Identity.TYPE, Bytes.NONE);
        if (num(RENAMED, 0) != 0 || local.object(self) == null) {
            me = new Identity(keys.pk, keys.xpk, num(MIRROR, 0) != 0 ? Identity.CAPS_MIRROR : 0, nick(),
                    Collections.singletonList(new Field(Identity.POW, pow)));
            batch.put(self, me.sign(keys, ver));
        }
        List<Peer> links = new ArrayList<>();
        for (Peer p : local.peers()) {
            Identity to = p.dirty ? local.identity(p.pk) : null;
            if (to != null) {
                Link link = p.out ? new Link(Keys.GROUP_EPOCH, keys.group(Keys.GROUP_EPOCH), p.code,
                        friends.greeting(p.pk)) : Link.NO;
                batch.put(TrObject.stream(keys.pk, Link.TYPE, TrObject.shortId(p.pk)),
                        link.seal(keys, to, ver, salt(salts)));
                links.add(p);
            }
        }
        byte[] draft = status ? local.value(STATUS) : null;
        String open = TrObject.stream(keys.pk, Status.PUBLIC, Bytes.NONE);
        List<Field> install = Arrays.asList(new Field(Status.INSTALL, this.install),
                new Field(Status.FEATURES, new byte[] {Msg.FEATURE})); // what this app reads, in every status
        if (draft != null) {
            try {
                Status d = Status.decode(draft);
                long dt = ver - TrObject.minute(num(EVENT, 0) + num(OFFSET, 0));
                Status s = new Status(d.state, d.speed, d.left, d.book, d.pos, (int) Math.max(0, Math.min(255, dt)),
                        install);
                batch.put(TrObject.stream(keys.pk, Status.TYPE, Bytes.NONE), s.seal(keys, ver, salt(salts)));
                if (num(PUBLIC, 0) != 0) {
                    batch.put(open, s.open(keys, ver)); // the same status, open to all, in the same batch
                }
            } catch (TrException | IllegalArgumentException e) {
                local.value(STATUS, null); // not one of ours: dropped rather than blocking every batch
            }
        }
        boolean left = num(PUBLIC_LEFT, 0) != 0 && !batch.containsKey(open);
        if (left) { // switched off: one open status saying "left", then nothing; it expires by itself
            batch.put(open, new Status(Status.IDLE, 5, true, new byte[6], 0, 0, install).open(keys, ver));
        }
        boolean alone = batch.isEmpty();
        ChatSync.Batch chat = !chatOpen() || alone && !chats.mayAlone(num(VER, 0)) ? new ChatSync.Batch()
                : chats.seal(ver, () -> salt(salts), alone); // the chat fence closed: none sealed, none numbered
        batch.putAll(chat.objects);
        if (batch.isEmpty()) {
            return;
        }
        Identity identity = me;
        boolean sealedStatus = draft != null;
        local.atomically(() -> {
            store(batch, ver);
            for (Peer p : links) {
                p.dirty = false;
                p.outVer = ver;
                p.code = 0;
                local.peer(p);
                friends.greet(p.pk, ""); // said: a later LINK to them is an answer, not this request
            }
            for (Runnable w : chat.writes) {
                w.run();
            }
            if (identity != null) {
                local.identity(identity);
            }
            put(RENAMED, 0);
            if (sealedStatus) {
                local.value(STATUS, null);
            }
            if (left) {
                put(PUBLIC_LEFT, 0);
            }
        });
    }

    private void store(Map<String, TrObject> batch, long ver) {
        for (Map.Entry<String, TrObject> e : batch.entrySet()) {
            local.object(e.getKey(), keys.pk, e.getValue(), false);
        }
        put(VER, ver);
    }

    /**
     * Seals my pages as one publication of their own (one version, distinct salts): those a rebase gives back as
     * they were, then the fewest pages that make my lists what the app wants.
     */
    private void sealPages() throws TrException {
        if (!shelves.pending()) {
            return;
        }
        long ver = version();
        if (ver < 0) {
            return;
        }
        Map<String, TrObject> batch = new LinkedHashMap<>();
        Set<String> salts = new HashSet<>();
        for (Map.Entry<Integer, Map<Integer, List<Shelf.Entry>>> list : shelves.take().entrySet()) {
            for (Map.Entry<Integer, List<Shelf.Entry>> page : list.getValue().entrySet()) {
                batch.put(TrObject.stream(keys.pk, Shelf.TYPE, Shelf.key(list.getKey(), page.getKey())),
                        Shelf.seal(keys, list.getKey(), page.getKey(), page.getValue(), ver, salt(salts)));
            }
        }
        if (!batch.isEmpty()) {
            local.atomically(() -> store(batch, ver));
        }
    }

    private byte[] salt(Set<String> used) {
        byte[] salt = new byte[4];
        do {
            random.nextBytes(salt);
        } while (!used.add(Bytes.hex(salt)));
        return salt;
    }

    /**
     * Fetches the cards of {@code refs} not cached yet (CARDS with their bodies, deflate allowed, paged by what the
     * store went through), each kept only if it hashes to a ref asked for; how many came. A ref the store had no
     * card for is not asked again for 10 minutes.
     */
    public int fetch(Transport t, Collection<byte[]> refs) throws IOException {
        return cards.fetch(t, refs);
    }

    private static Identity identityOf(TrObject o) {
        try {
            return Identity.of(o);
        } catch (TrException e) {
            return null;
        }
    }

    private void seek(byte[] sid) {
        byte[] seek = value(SEEK);
        if (!contains(seek, sid)) {
            byte[] more = Bytes.cat(seek, sid);
            local.value(SEEK, Arrays.copyOfRange(more, Math.max(0, more.length - 6 * SEEKS), more.length));
        }
    }

    private boolean unseek(byte[] sid) {
        byte[] seek = value(SEEK);
        Bytes.Writer rest = new Bytes.Writer();
        for (int i = 0; i < seek.length; i += 6) {
            byte[] s = Arrays.copyOfRange(seek, i, i + 6);
            if (!Arrays.equals(s, sid)) {
                rest.put(s);
            }
        }
        local.value(SEEK, rest.size() == 0 ? null : rest.toByteArray());
        return rest.size() < seek.length;
    }

    private static boolean contains(byte[] seek, byte[] sid) {
        for (int i = 0; i < seek.length; i += 6) {
            if (Arrays.equals(Arrays.copyOfRange(seek, i, i + 6), sid)) {
                return true;
            }
        }
        return false;
    }

    private byte[] value(String key) {
        byte[] v = local.value(key);
        return v == null ? Bytes.NONE : v;
    }

    long num(String key, long otherwise) {
        return number(local, key, otherwise);
    }

    /** A number setting of {@code local}. */
    static long number(Local local, String key, long otherwise) {
        byte[] v = local.value(key);
        return v == null || v.length != 8 ? otherwise : ByteBuffer.wrap(v).getLong();
    }

    void put(String key, long value) {
        local.value(key, ByteBuffer.allocate(8).putLong(value).array());
    }

    /** Now on the store's clock (the device's, corrected by the offset the last answer showed), Unix seconds. */
    public long now() {
        return clock.getAsLong() / 1000 + num(OFFSET, 0);
    }

    private long minute() {
        return TrObject.minute(now());
    }
}
