package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The chats ({@link Msg}, friends-network.md 13): what I write is numbered while the writer fence is open, else once it
 * opens ({@link #number}; one that collides with another install's message is unnumbered again), and waits in my rows
 * until a batch seals it, my MSG to a friend always holding the oldest of mine they have not acknowledged (strictly in
 * order: the head never goes by age, as a cumulative acknowledgement would then cover what never came), and what a
 * friend's MSG to me brings is kept once, in the transaction of its answer. Whether a chat is to be sealed is one
 * rule of what I want said against what my object on hand says ({@link #due}). My own MSG from the store (another
 * install of mine, a backup restored) is merged message by message ({@link #adopt}). Part of {@link Sync}, on its
 * thread.
 */
final class ChatSync {

    /**
     * A chat-only batch: as often as every 5 s while the counter runs at most 10 minutes ahead, then one a minute,
     * none from 15 ahead (chats then ride with the statuses): 15 minutes stay for STATUS and LINK below the 30 a
     * version may run ahead at all.
     */
    private static final long LEAD = 10, CAP = 15, EVERY_MS = 5_000;
    /** An object with messages is sealed again with less than 4 days to live. */
    private static final long REFRESH = 4 * 24 * 60;
    /** Ids and acknowledgements reach a day past the store's clock at most: further is garbage, never kept. */
    private static final long AHEAD_S = 24 * 3600;
    /** What a DHT record carries of a chat: one MSG within 320 bytes, its plaintext within 228 (92 of framing). */
    static final int DHT = 320, DHT_WINDOW = DHT - 92;
    /**
     * A chat whose oldest message of mine still waits for its acknowledgement this long ({@link Msg.Row#at}), or whose
     * friend still carries a message I acknowledged written this long ago, goes by my DHT record too, the store
     * answering or not: the friend may reach only the DHT (the owner's decisions, F18).
     */
    static final long WAITS_MS = 30 * 60_000L;
    /** An item's framing in a window at most: id 5 ‖ kind 1 ‖ length 2; a plaintext's own: fmt 1 ‖ ack 5 ‖ count 1. */
    private static final int ITEM_HEAD = 8, HEAD = 7;
    /**
     * By "msg:" and a stream: the first 8 bytes of the SHA-256 of the MSG object last read or sealed in it, either
     * way; a stored object that differs (kept by an older app, or while this one was not running) is read again.
     */
    static final String SEEN = "msg:";
    /**
     * Older windows of mine put off as too far ahead on the clock ({@link #late}), raw, each a chunk: no stream keeps
     * them (the store's newer one is), so they are kept here till {@link #reconcile} can read them, 8 at most.
     */
    static final String DEFERRED = "msg_late";
    private static final int DEFERRED_MAX = 8;

    private final Sync.Local local;
    private final Keys keys;
    /** Unix ms; store seconds. */
    private final LongSupplier clock;
    private final LongSupplier now;
    /** The writer fence is open ({@link Sync#chatOpen}); an object is quarantined ({@link Sync#quarantined}). */
    private final BooleanSupplier open;
    private final Predicate<byte[]> quarantined;
    /** Objects opened, by stream: the bytes and what they said. */
    private final Map<String, Object[]> opened = new HashMap<>();
    /** My streams a clock rebase gave back: sealed again whatever they say. */
    private final Set<String> reseal = new HashSet<>();
    /** When something last went to or came from a friend (Unix ms), by key in hex. */
    private final Map<String, Long> talked = new HashMap<>();
    /** When a chat was last sealed (Unix ms), and the store minute of the last chat-only batch. */
    private long sealedAt = Long.MIN_VALUE / 2;
    private long aloneMinute = Long.MIN_VALUE;
    /** Whose MSG my DHT record carries, in turn. */
    private int dhtTurn;
    /** The store is out of reach: windows fit a DHT record. */
    boolean offline;
    /**
     * A message looked numbered too far ahead on the clock as it was (not yet the store's, or set back): skipped,
     * neither kept nor quarantined, and judged again after the store's next answer ({@link #reconcile}).
     */
    boolean late;

    ChatSync(Sync.Local local, Keys keys, LongSupplier clock, LongSupplier now, BooleanSupplier open,
            Predicate<byte[]> quarantined) {
        this.local = local;
        this.keys = keys;
        this.clock = clock;
        this.now = now;
        this.open = open;
        this.quarantined = quarantined;
    }

    // ---- what the user does ----

    /** Queues {@code parts} of one text to {@code pk}, numbered in order. */
    void send(byte[] pk, List<String> parts) {
        long at = clock.getAsLong();
        local.atomically(() -> {
            for (int i = 0; i < parts.size(); i++) {
                queue(pk, i < parts.size() - 1 ? Msg.PART : Msg.TEXT, Msg.text(parts.get(i)), at);
            }
        });
    }

    /** Queues one item of {@code kind}. */
    void queue(byte[] pk, int kind, byte[] data) {
        local.atomically(() -> queue(pk, kind, data, clock.getAsLong()));
    }

    /**
     * Its number now, for good ({@code max(last + 1, store seconds)}), while the writer fence is open: a backup that
     * holds it, and the store that has it from another install, agree on it, so it is never sent twice under two
     * numbers. With the fence closed (a restore catching up, another install active lately) it waits unnumbered
     * ({@code n} 0, ⏱): {@link #number} gives it one once my own stream to that friend has been read and has set the
     * floor. Accepted limit (the owner's decision): a backup taken while one waited unnumbered, restored after the
     * original install sent it, sends it again under another number: the friend may get it twice. There is no
     * mitigation (two messages alike, «ок» and «ок», are two messages): a rare duplicate, never a loss.
     */
    private void queue(byte[] pk, int kind, byte[] data, long at) {
        Msg.Counters c = counters(pk);
        long n = 0;
        if (open.getAsBoolean()) {
            number(pk, c); // what waited behind the fence first: numbers go in the order written
            n = next(c);
        }
        local.counters(pk, c);
        local.message(new Msg.Row(0, pk, true, n, kind, data, at, Msg.QUEUED, 0));
        talked.put(Bytes.hex(pk), at);
    }

    /**
     * A new number of mine, above every number known of mine (the last given, the adopted ones, the friend's
     * acknowledgement) and not behind the store's clock; the counters keep it.
     */
    private long next(Msg.Counters c) {
        c.lastN = Math.max(Math.max(c.lastN, c.ackOut) + 1, second());
        return c.lastN;
    }

    /** The messages that waited unnumbered behind the fence get their numbers, in the order written. */
    private void number() {
        for (byte[] pk : local.chats()) {
            Msg.Counters c = counters(pk);
            if (number(pk, c)) {
                local.counters(pk, c);
            }
        }
    }

    /** The unnumbered of the chat with {@code pk} numbered in the order written, above the floor; whether any was. */
    private boolean number(byte[] pk, Msg.Counters c) {
        boolean any = false;
        for (Msg.Row r : local.outbox(pk)) {
            if (r.n == 0) {
                r.n = next(c);
                local.update(r);
                any = true;
            }
        }
        return any;
    }

    /**
     * Idempotent: every numbered message of mine to {@code pk} up to the acknowledgement held is delivered (✓✓), but
     * a withdrawn or retired one, which stays as it is; an acknowledgement seen before still counts.
     */
    private void settle(byte[] pk, Msg.Counters c) {
        if (c.ackOut > 0) {
            local.delivered(pk, c.ackOut);
        }
    }

    /** The refs (hex) of the books I recommend in messages not sealed yet: their cards go to the store first. */
    Set<String> recommended() {
        Set<String> out = new HashSet<>();
        for (byte[] pk : local.chats()) {
            for (Msg.Row r : local.outbox(pk)) {
                if (r.kind == Msg.BOOK && r.ver == 0 && r.body.length >= 6) {
                    out.add(Bytes.hex(Arrays.copyOf(r.body, 6)));
                }
            }
        }
        return out;
    }

    /** When something last went to or came from {@code pk} (Unix ms, 0 never); any friend for null. */
    long talked(byte[] pk) {
        if (pk != null) {
            Long at = talked.get(Bytes.hex(pk));
            return at == null ? 0 : at;
        }
        long last = 0;
        for (long at : talked.values()) {
            last = Math.max(last, at);
        }
        return last;
    }

    // ---- what comes ----

    /**
     * A friend's MSG to me ({@code o}, verified as {@code pk}'s): read whole and checked first (ids and the
     * acknowledgement within a day of the clock), then the items above what I had kept, my acknowledged ones
     * marked, in the caller's transaction. From someone who is no friend nothing is read: the object stays, and is
     * read again once they are ({@link #reread}).
     */
    void receive(TrObject o, byte[] pk) throws TrException {
        Peer p = local.peer(pk);
        Identity from = local.identity(pk);
        if (p == null || p.relation() != Peer.FRIEND || from == null || !Arrays.equals(o.key, keys.shortId)) {
            return;
        }
        Msg.Body b = Msg.open(o, keys.msgFrom(pk, from.xpk));
        if (!inTime(b)) {
            late = true; // the clock may be wrong, not the message: no quarantine, no mark, judged again later
            return;
        }
        Msg.Counters c = counters(pk);
        long wall = clock.getAsLong();
        long top = c.ackIn;
        for (Msg.Item i : b.items) {
            if (i.id > c.ackIn) {
                local.message(new Msg.Row(0, pk, false, i.id, i.kind, i.data, Math.min(wall, ms(i.id)), Msg.UNREAD,
                        o.ver));
                top = Math.max(top, i.id);
                talked.put(Bytes.hex(pk), wall);
            }
        }
        c.ackIn = top;
        c.feat |= Msg.FEATURE; // they wrote: their app reads messages
        c.ackOut = Math.max(c.ackOut, b.ack);
        settle(pk, c);
        c.lastN = Math.max(c.lastN, b.ack); // a restored install of mine numbers on from what they had
        local.counters(pk, c);
        mark(o.stream(pk), o);
    }

    /**
     * Whether ids and the acknowledgement are within a day past the clock: further would run the numbers out. It
     * depends on the clock, so a failure is no proof of garbage (the clock may not be the store's yet, or set back).
     */
    private boolean inTime(Msg.Body b) {
        long top = second() + AHEAD_S;
        if (b.ack > top) {
            return false;
        }
        for (Msg.Item i : b.items) {
            if (i.id > top) {
                return false;
            }
        }
        return true;
    }

    /** My own MSG from the store (another install of mine, or what a restored backup missed): {@link #merge}d. */
    void adopt(TrObject o) throws TrException {
        adopt(o, true, true);
    }

    /**
     * My own MSG from the store not newer than what I hold (a draft of mine not sent, of a higher version; or the
     * other side of a tie at one version): its messages are merged all the same, never lost; but an older window
     * leaving one out says nothing of it, so none retires. Where it gives one of my numbers another message, mine
     * goes again under a new number when that window is older ({@code tie} false: the friend may have read it);
     * at one version mine won the tie and stays. The next batch publishes the merged window above both versions.
     */
    void adoptOlder(TrObject o, boolean tie) throws TrException {
        adopt(o, false, !tie);
    }

    private void adopt(TrObject o, boolean newer, boolean yield) throws TrException {
        for (Identity to : local.identities(o.key)) {
            Msg.Body b;
            try {
                b = Msg.open(o, keys.msgTo(to.pk, to.xpk));
            } catch (TrException e) {
                continue; // another identity under the same ShortID
            }
            if (!inTime(b)) {
                late = true;
                if (!newer) {
                    defer(o.raw); // no stream holds it: lost unless kept until the clock is right
                }
                return;
            }
            merge(to.pk, o.ver, b, newer, yield);
            if (newer) {
                mark(o.stream(keys.pk), o);
            }
            return;
        }
    }

    /**
     * Another install's window, sealed in {@code ver}, into my rows, message by message. A number I hold with the
     * same message: it is the store's too (one I only queued becomes MIRRORED). A number I hold with another message:
     * two installs wrote at once and the store kept theirs, so mine goes again under a new number (queued, whatever
     * it said before) and theirs is kept beside it. A number I lack: theirs, kept MIRRORED (DELIVERED when the friend
     * acknowledged it already). Then a MIRRORED message an earlier window of theirs held and this newer one leaves out
     * (where it would still be) was acknowledged, or withdrawn there: DELIVERED, or RETIRED until an acknowledgement
     * says which. What only this install wrote never goes so.
     */
    private void merge(byte[] pk, long ver, Msg.Body b, boolean retire, boolean yield) {
        Msg.Counters c = counters(pk);
        Set<Long> held = new HashSet<>();
        long top = 0;
        int size = HEAD;
        for (Msg.Item i : b.items) {
            held.add(i.id);
            top = Math.max(top, i.id);
            size += ITEM_HEAD + i.data.length;
        }
        c.lastN = Math.max(c.lastN, top);
        long wall = clock.getAsLong();
        for (Msg.Item i : b.items) {
            Msg.Row r = local.message(pk, true, i.id);
            if (r != null && r.kind == i.kind && Arrays.equals(r.body, i.data)) {
                if (r.state < Msg.DELIVERED && r.ver < ver) {
                    r.ver = ver;
                    r.state = r.state == Msg.QUEUED ? Msg.MIRRORED : r.state;
                    local.update(r);
                }
                continue;
            }
            if (r != null && (!yield || r.state == Msg.WITHDRAWN || r.state == Msg.RETIRED)) {
                continue; // mine won the tie at this version; or a deletion, which keeps its number for good
            }
            if (r != null) { // the store chose the other install's: mine is not there, it goes again, numbered
                r.n = 0; // only once the whole floor is known (every page read, the fence open), in the order written
                r.state = Msg.QUEUED;
                r.ver = 0;
                local.update(r);
            } // one I lack is kept even when acknowledged already: the other install's message, as it went
            local.message(new Msg.Row(0, pk, true, i.id, i.kind, i.data, Math.min(wall, ms(i.id)),
                    i.id <= c.ackOut ? Msg.DELIVERED : Msg.MIRRORED, ver));
        }
        for (Msg.Row r : retire ? local.outbox(pk) : Collections.<Msg.Row>emptyList()) {
            boolean gone = b.items.isEmpty() || r.n < top
                    || b.items.size() < Msg.ITEMS && size + ITEM_HEAD + r.body.length <= DHT_WINDOW;
            if (r.state == Msg.MIRRORED && r.ver < ver && !held.contains(r.n) && r.n > c.ackOut && gone) {
                r.state = Msg.RETIRED; // left out there: unseen here, for good
                local.update(r);
            }
        }
        settle(pk, c); // an acknowledged one, whatever the windows said
        local.counters(pk, c);
    }

    /** Reads stored {@code o} by {@code r} unless quarantined; what it cannot understand makes it Sync.Poisoned. */
    private void read(TrObject o, Sync.Reading r) {
        if (!quarantined.test(o.raw)) {
            Sync.understood(o, r);
        }
    }

    /** My stored MSG to the owner of {@code id}, whose key has just come: adopted now. */
    void adoptStored(Identity id) {
        TrObject o = local.object(mine(id.pk));
        if (o != null && !o.expired(minute())) {
            read(o, () -> adopt(o));
        }
    }

    /** Their stored MSG to me, read again: they have just become a friend, or the app learned to read it. */
    void reread(byte[] pk) {
        TrObject o = local.object(theirs(pk));
        if (o != null && !o.expired(minute())) {
            read(o, () -> receive(o, pk));
        }
    }

    /**
     * Every stored MSG, mine and my friends' to me, whose object is not the one last read in its stream ({@link
     * #SEEN}) is read now: kept by an older app (an update, or one gone back to and returned from), or while this one
     * was not reading. At the first round and after a catch-up, before anything of the chats is sealed.
     */
    void reconcile() {
        late = false; // set again by what still looks too far ahead
        boolean done = false;
        try {
            long minute = minute();
            List<byte[]> put = deferred();
            if (!put.isEmpty()) {
                local.value(DEFERRED, null); // what is still too far ahead is put off again
            }
            for (byte[] raw : put) {
                TrObject o;
                try {
                    o = TrObject.parse(raw);
                } catch (TrException e) {
                    continue; // kept by this app, whole: never so
                }
                TrObject have = local.object(o.stream(keys.pk));
                if (!o.expired(minute)) {
                    read(o, () -> adopt(o, false, have == null || have.ver != o.ver));
                }
            }
            for (Map.Entry<String, TrObject> e : local.objects(keys.pk, Msg.TYPE).entrySet()) {
                TrObject o = e.getValue();
                if (!seen(e.getKey(), o) && !o.expired(minute)) {
                    read(o, () -> adopt(o));
                }
            }
            for (Peer p : local.peers()) {
                String s = theirs(p.pk);
                TrObject o = p.relation() == Peer.FRIEND ? local.object(s) : null;
                if (o != null && !seen(s, o)) {
                    reread(p.pk);
                }
            }
            done = true;
        } finally {
            late |= !done; // undone with its answer: judged again when the answer is
        }
    }

    /** The older windows of mine put off for the clock ({@link #DEFERRED}), the first put off first. */
    List<byte[]> deferred() {
        List<byte[]> out = new ArrayList<>();
        byte[] v = local.value(DEFERRED);
        Bytes.Reader r = new Bytes.Reader(v == null ? Bytes.NONE : v);
        try {
            while (!r.done()) {
                out.add(r.take(r.varint()));
            }
        } catch (TrException e) {
            // cut short: what was read stands
        }
        return out;
    }

    private void defer(byte[] raw) {
        List<byte[]> put = deferred();
        for (byte[] d : put) {
            if (Arrays.equals(d, raw)) {
                return;
            }
        }
        put.add(raw);
        Bytes.Writer w = new Bytes.Writer();
        for (byte[] d : put.subList(Math.max(0, put.size() - DEFERRED_MAX), put.size())) {
            w.chunk(d);
        }
        local.value(DEFERRED, w.toByteArray());
    }

    private boolean seen(String stream, TrObject o) {
        return Arrays.equals(local.value(SEEN + stream), tag(o));
    }

    private void mark(String stream, TrObject o) {
        local.value(SEEN + stream, tag(o));
    }

    /** What {@link #SEEN} keeps of {@code o}: the first 8 bytes of its SHA-256. */
    private static byte[] tag(TrObject o) {
        return Arrays.copyOf(Bytes.sha256(o.raw), 8);
    }

    /** My MSG stream to {@code pk}. */
    private String mine(byte[] pk) {
        return TrObject.stream(keys.pk, Msg.TYPE, TrObject.shortId(pk));
    }

    /** {@code pk}'s MSG stream to me. */
    private String theirs(byte[] pk) {
        return TrObject.stream(pk, Msg.TYPE, keys.shortId);
    }

    /** {@code pk}'s status says what their app reads: kept, never taken back (a message of theirs says it too). */
    void features(byte[] pk, int bits) {
        Msg.Counters c = local.counters(pk);
        if ((bits & Msg.FEATURE) != 0 && (c == null || (c.feat & Msg.FEATURE) == 0)) {
            c = c == null ? new Msg.Counters() : c;
            c.feat |= Msg.FEATURE;
            local.counters(pk, c);
        }
    }

    /** What {@code pk}'s app is known to read ({@link Msg#FEATURE}), 0 not known. */
    int features(byte[] pk) {
        Msg.Counters c = local.counters(pk);
        return c == null ? 0 : c.feat;
    }

    /** The store took my MSG {@code o}: what it carried, queued still, is sent (✓). */
    void accepted(TrObject o) {
        for (Identity to : local.identities(o.key)) {
            local.accepted(to.pk, o.ver);
        }
    }

    /** My MSG of {@code stream} was refused for its version: sealed again, whatever it says. */
    void reseal(String stream) {
        reseal.add(stream);
    }

    // ---- what goes out ----

    /** Whether some chat is to be sealed. */
    boolean pending() {
        long minute = minute();
        for (byte[] pk : local.chats()) {
            if (due(pk, minute)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a batch of chats alone may be sealed now, the counter at {@code counter}: every 5 s while it runs at
     * most 10 minutes ahead of the store's clock, then once a clock minute, not from 15 ahead: the shared counter
     * never runs away from STATUS and LINK. In memory: a restart, or a clock set back, lets one go at once.
     */
    boolean mayAlone(long counter) {
        long wall = clock.getAsLong();
        long minute = minute();
        long lead = counter - minute;
        return (wall - sealedAt >= EVERY_MS || wall < sealedAt)
                && (lead <= LEAD || lead < CAP && minute != aloneMinute);
    }

    /** The MSG objects of one batch, and the writes that go with them (in the batch's transaction). */
    static final class Batch {
        final Map<String, TrObject> objects = new LinkedHashMap<>();
        final List<Runnable> writes = new ArrayList<>();
    }

    /**
     * Seals every chat that is due, in version {@code ver} with salts from {@code salts}; {@code alone}: no other
     * object goes in this batch. A chat that cannot be sealed (a key that does not work) is left out.
     */
    Batch seal(long ver, Supplier<byte[]> salts, boolean alone) {
        local.atomically(this::number); // the fence is open: what waited unnumbered is numbered now
        Batch batch = new Batch();
        long minute = minute();
        for (byte[] pk : local.chats()) {
            Msg.Counters c = local.counters(pk);
            if (c != null) {
                local.atomically(() -> settle(pk, c)); // an acknowledgement seen earlier still counts
            }
            if (!due(pk, minute)) {
                continue;
            }
            try {
                seal(pk, ver, salts.get(), batch);
            } catch (TrException e) {
                java.util.logging.Logger.getLogger("Friends").warning("chat not sealed: " + e);
            }
        }
        if (!batch.objects.isEmpty()) {
            sealedAt = clock.getAsLong();
            aloneMinute = alone ? minute : aloneMinute;
        }
        return batch;
    }

    private void seal(byte[] pk, long ver, byte[] salt, Batch batch) throws TrException {
        Identity to = local.identity(pk);
        byte[] key = keys.msgTo(to.pk, to.xpk);
        byte[] sid = TrObject.shortId(pk);
        String stream = TrObject.stream(keys.pk, Msg.TYPE, sid);
        Msg.Counters c = counters(pk);
        List<Msg.Row> box = friend(pk) ? local.outbox(pk) : Collections.<Msg.Row>emptyList();
        boolean small = small(pk, box);
        List<Msg.Row> window = window(box, small);
        for (int k = window.size(); ; k--) {
            List<Msg.Item> items = new ArrayList<>();
            for (Msg.Row r : window.subList(0, k)) {
                items.add(new Msg.Item(r.n, r.kind, r.body));
            }
            TrObject o;
            try {
                o = Msg.seal(keys, sid, key, ver, salt, Msg.encode(c.ackIn, items));
            } catch (TrException e) {
                if (k > 1) {
                    continue; // over 600 bytes once signed: the last item waits
                }
                throw e;
            }
            if (small && o.raw.length > DHT && k > 1) {
                continue; // a record carries it only within 320 bytes
            }
            List<Msg.Row> sent = window.subList(0, k);
            batch.objects.put(stream, o);
            batch.writes.add(() -> {
                for (Msg.Row r : sent) {
                    r.ver = ver;
                    r.state = r.state == Msg.MIRRORED ? Msg.SENT : r.state; // mine to say now
                    local.update(r);
                }
                mark(stream, o);
                reseal.remove(stream);
            });
            return;
        }
    }

    /**
     * The rule (pure on what is kept): a chat is sealed when the window I want differs from what my object on hand
     * says (number, kind and bytes of each message); when it emptied and the object still carries messages (so none
     * stays on the store once read); when my acknowledgement lags messages their object still carries; when a
     * window with messages has under 4 days to live. Otherwise the object is left to expire. Someone who is no
     * friend gets an empty window: one clearing version, then nothing.
     */
    private boolean due(byte[] pk, long minute) {
        Identity to = local.identity(pk);
        if (to == null) {
            return false;
        }
        String stream = mine(pk);
        if (reseal.contains(stream)) {
            return true;
        }
        boolean friend = friend(pk);
        List<Msg.Row> box = friend ? local.outbox(pk) : Collections.<Msg.Row>emptyList();
        List<Msg.Row> window = window(box, friend && small(pk, box));
        TrObject said = local.object(stream);
        said = said == null || said.expired(minute) ? null : said;
        Msg.Body was = said == null ? null : open(said, keys.pk, to, true);
        boolean carries = said != null && (was == null || !was.items.isEmpty());
        if (window.isEmpty() ? carries : said == null || was == null || !same(window, was.items)) {
            return true;
        }
        if (friend && lags(pk, to, counters(pk).ackIn, was == null ? 0 : was.ack, minute)) {
            return true;
        }
        return !window.isEmpty() && said.expiry() - minute < REFRESH;
    }

    /** Whether their object to me carries messages I have and have not acknowledged in what I said. */
    private boolean lags(byte[] pk, Identity from, long ackIn, long said, long minute) {
        TrObject theirs = local.object(theirs(pk));
        Msg.Body b = theirs == null || theirs.expired(minute) ? null : open(theirs, pk, from, false);
        for (Msg.Item i : b == null ? Collections.<Msg.Item>emptyList() : b.items) {
            if (i.id > said && i.id <= ackIn) {
                return true;
            }
        }
        return false;
    }

    private static boolean same(List<Msg.Row> window, List<Msg.Item> items) {
        if (window.size() != items.size()) {
            return false;
        }
        for (int i = 0; i < items.size(); i++) {
            Msg.Row r = window.get(i);
            Msg.Item x = items.get(i);
            if (r.n != x.id || r.kind != x.kind || !Arrays.equals(r.body, x.data)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The window of {@code box} (my unacknowledged messages to a friend, in order): the oldest of them, 8 at most and
     * within the plaintext's room by their framing at its most (so it never depends on the numbers given), the first
     * always; the room a DHT record's when {@code small} ({@link #small}).
     */
    private List<Msg.Row> window(List<Msg.Row> box, boolean small) {
        int room = small ? DHT_WINDOW : Msg.WINDOW;
        List<Msg.Row> out = new ArrayList<>();
        int size = HEAD;
        for (Msg.Row r : box) {
            int add = ITEM_HEAD + r.body.length;
            if (out.size() == Msg.ITEMS || !out.isEmpty() && size + add > room) {
                break;
            }
            out.add(r);
            size += add;
        }
        return out;
    }

    /**
     * Whether the chat with {@code pk} goes by my DHT record, its window cut to what the record carries: the store is
     * out of reach, or the oldest of my messages in {@code box} has waited {@link #WAITS_MS} for its acknowledgement,
     * or their object I hold still carries a message of theirs I acknowledged, written that long ago (my
     * acknowledgement has not reached them: they may read only the DHT); till that is over.
     */
    private boolean small(byte[] pk, List<Msg.Row> box) {
        if (offline) {
            return true;
        }
        long old = clock.getAsLong() - WAITS_MS;
        for (Msg.Row r : box) {
            if (r.at <= old) {
                return true;
            }
        }
        Identity from = local.identity(pk);
        TrObject theirs = from == null ? null : local.object(theirs(pk));
        Msg.Body b = theirs == null || theirs.expired(minute()) ? null : open(theirs, pk, from, false);
        long ackIn = counters(pk).ackIn, written = now.getAsLong() * 1000 - WAITS_MS; // ids: store seconds
        for (Msg.Item i : b == null ? Collections.<Msg.Item>emptyList() : b.items) {
            if (i.id <= ackIn && ms(i.id) <= written) {
                return true;
            }
        }
        return false;
    }

    /**
     * The one MSG my DHT record carries: the objects that fit 320 bytes signed, with messages or acknowledging only (a
     * reader on the DHT alone moves on by them too), of every chat while the store is out of reach, else of the chats
     * whose message or acknowledgement has waited long ({@link #small}); in turn ({@link #dhtNext}). A chat whose first message does not
     * fit is left to the store and the window. Null for none.
     */
    TrObject forDht() {
        long minute = minute();
        TreeMap<String, TrObject> ready = new TreeMap<>(); // a stable turn
        for (byte[] pk : local.chats()) {
            Identity to = local.identity(pk);
            String s = mine(pk);
            TrObject o = to == null || !friend(pk) || !small(pk, local.outbox(pk)) ? null : local.object(s);
            if (o != null && !o.expired(minute) && o.raw.length <= DHT && open(o, keys.pk, to, true) != null) {
                ready.put(s, o);
            }
        }
        List<TrObject> turn = new ArrayList<>(ready.values());
        return turn.isEmpty() ? null : turn.get(Math.floorMod(dhtTurn, turn.size()));
    }

    /** My record went out: the next chat's turn. */
    void dhtNext() {
        dhtTurn++;
    }

    /** {@code o} opened, mine to {@code other} or theirs to me; null when it does not read. Kept per stream. */
    private Msg.Body open(TrObject o, byte[] owner, Identity other, boolean mine) {
        String stream = o.stream(owner);
        Object[] had = opened.get(stream);
        if (had != null && Arrays.equals((byte[]) had[0], o.raw)) {
            return (Msg.Body) had[1];
        }
        Msg.Body b;
        try {
            b = Msg.open(o, mine ? keys.msgTo(other.pk, other.xpk) : keys.msgFrom(other.pk, other.xpk));
        } catch (TrException e) {
            b = null;
        }
        opened.put(stream, new Object[] {o.raw, b});
        return b;
    }

    private boolean friend(byte[] pk) {
        Peer p = local.peer(pk);
        return p != null && p.relation() == Peer.FRIEND;
    }

    private Msg.Counters counters(byte[] pk) {
        Msg.Counters c = local.counters(pk);
        return c == null ? new Msg.Counters() : c;
    }

    private long minute() {
        return TrObject.minute(now.getAsLong());
    }

    /** Seconds from {@link TrObject#EPOCH} on the store's clock: what a new id is at least. */
    private long second() {
        return now.getAsLong() - TrObject.EPOCH;
    }

    /** The epoch ms an id stands for: ids are seconds from {@link TrObject#EPOCH} at the latest. */
    private static long ms(long id) {
        return id > (Long.MAX_VALUE / 1000) - TrObject.EPOCH ? Long.MAX_VALUE : (TrObject.EPOCH + id) * 1000;
    }
}
