package com.fanok.audiobooks.friends.core;

/**
 * The friendship rules of friends-network.md 3 and 13, on the peers of the local state: what the user does to a
 * friendship (a request, an answer, a removal), and what LINKs and statuses do to it as they come. Part of
 * {@link Sync}, on its thread; my LINKs are sealed by its batches.
 */
final class Friendships {

    private final Sync.Local local;
    private final Keys keys;
    private final ShelfSync shelves;
    private final ChatSync chats;

    Friendships(Sync.Local local, Keys keys, ShelfSync shelves, ChatSync chats) {
        this.local = local;
        this.keys = keys;
        this.shelves = shelves;
        this.chats = chats;
    }

    /** Asks {@code pk} to be friends, or accepts their request. */
    void befriend(byte[] pk) {
        change(pk, p -> {
            p.out = true;
            p.dirty = true;
        });
    }

    /** Hides their request as it stands; a newer one shows again. */
    void decline(byte[] pk) {
        change(pk, p -> p.declined = p.inVer);
    }

    /** Ends the friendship or the request: my LINK says no, and what they shared is forgotten. */
    void remove(byte[] pk) {
        change(pk, p -> {
            p.out = false;
            p.code = 0;
            p.dirty = p.outVer != 0; // a LINK never sealed has nothing to withdraw
            p.declined = p.inVer;
            p.forget();
            local.forgetEntries(p.pk);
        });
    }

    void rename(byte[] pk, String alias) {
        change(pk, p -> p.alias = alias == null ? "" : alias.trim());
    }

    /**
     * The person a code found ({@code pk}, in the catalogue now): my LINK with the code's secret; ALREADY only for a
     * friend (my pending request goes again, with this code: a corrected one counts). In the caller's transaction.
     */
    Sync.Added ask(byte[] pk, int secret) {
        Peer p = peer(pk);
        if (p.relation() == Peer.FRIEND) {
            return Sync.Added.ALREADY;
        }
        p.out = true;
        p.dirty = true;
        p.code = secret;
        local.peer(p);
        reapply(pk);
        return Sync.Added.DONE;
    }

    private interface Edit {
        void apply(Peer p);
    }

    private void change(byte[] pk, Edit edit) {
        if (local.identity(pk) == null) {
            return;
        }
        local.atomically(() -> {
            Peer p = peer(pk);
            edit.apply(p);
            local.peer(p);
            reapply(pk);
        });
    }

    /**
     * Asked again after a removal they have not seen yet: their LINK, unchanged and so never coming again, still
     * says yes; it is read again from the stored object, so the friendship has their key.
     */
    private void reapply(byte[] pk) {
        Peer p = local.peer(pk);
        TrObject theirs = local.object(TrObject.stream(pk, Link.TYPE, keys.shortId));
        Identity from = local.identity(pk);
        if (p != null && p.out && p.group == null && theirs != null && from != null) {
            try {
                incoming(theirs, from);
            } catch (TrException e) {
                // not a link that opens: there is no key to take
            }
        }
    }

    /** The greeting my next LINK to {@code pk} carries ("" for none), kept until it is sealed. */
    void greet(byte[] pk, String greeting) {
        String g = Bytes.cut(greeting == null ? "" : greeting.trim(), Link.MAX_GREETING);
        local.value(Sync.GREET + Bytes.hex(pk), g.isEmpty() ? null : Bytes.utf8(g));
    }

    /** The greeting my next LINK to {@code pk} carries. */
    String greeting(byte[] pk) {
        byte[] g = local.value(Sync.GREET + Bytes.hex(pk));
        return g == null ? "" : Bytes.text(g);
    }

    Peer peer(byte[] pk) {
        Peer p = local.peer(pk);
        return p != null ? p : new Peer(pk);
    }

    /** My own LINK to {@code to}, from the store: the friendship as I left it, not published again. */
    void adopt(TrObject o, Identity to) {
        try {
            Link link = Link.sent(o, keys, to);
            Peer p = peer(to.pk);
            if (!p.dirty && o.ver >= p.outVer) {
                p.out = link.yes;
                p.outVer = o.ver;
                local.peer(p);
            }
        } catch (TrException e) {
            // another identity under the same ShortID
        }
    }

    /**
     * My LINK to {@code to} the store refused for its version (a clock rebase): what it said is to be sealed again,
     * unless a newer intent (a withdrawal, a new request) waits already, which is sealed as it is.
     */
    void again(TrObject o, Identity to) throws TrException {
        Peer p = peer(to.pk);
        if (!p.dirty) {
            Link link = Link.sent(o, keys, to);
            p.out = link.yes;
            p.code = link.code;
            p.dirty = true;
            local.peer(p);
            greet(to.pk, link.greeting); // said again as it was
        }
    }

    /** Their LINK to me: their key, and the friendship rules of friends-network.md 13. */
    void incoming(TrObject o, Identity from) throws TrException {
        Link link = Link.open(o, keys, from);
        Peer p = peer(from.pk);
        p.in = link.yes;
        p.inVer = o.ver;
        if (link.yes) {
            p.epoch = link.epoch;
            p.group = link.group;
            TrObject status = local.object(TrObject.stream(from.pk, Status.TYPE, Bytes.NONE));
            if (status != null) {
                hear(p, status);
            }
            shelves.readAll(p);
            int code = (int) Sync.number(local, Sync.CODE, 0);
            if (!p.out && link.code != 0 && link.code == keys.codeSecret(code)) {
                p.out = true; // they typed my current code: that is my consent
                p.dirty = true;
            }
        } else {
            p.forget();
            local.forgetEntries(from.pk);
            if (p.out && !p.dirty && o.ver > p.outVer) {
                p.out = false; // they ended it after my yes: mine goes too
                p.dirty = true;
            }
        }
        local.peer(p);
    }

    /** Reads their STATUS with their group key; false when there is none or it does not open. */
    boolean hear(Peer p, TrObject o) {
        if (p.group == null) {
            return false;
        }
        try {
            Status s = Status.open(o, p.epoch, p.group);
            p.statusVer = o.ver;
            p.state = s.state;
            p.book = s.book;
            p.pos = s.pos;
            p.left = s.left;
            p.at = TrObject.EPOCH + (o.ver - s.dt) * 60;
            byte[] features = Field.find(s.fields, Status.FEATURES);
            chats.features(p.pk, features != null && features.length == 1 ? features[0] & 0xff : 0);
            return true;
        } catch (TrException e) {
            return false;
        }
    }
}
