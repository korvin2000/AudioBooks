package com.fanok.audiobooks.friends.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * The cards' traffic with the store (friends-network.md 4.3, 4.5): mine go after asking which it lacks, as few
 * requests as fit; friends' are fetched when asked for, kept only for the ref they hash to, and a ref the store has no
 * card for is not asked again for 10 minutes. Part of {@link Sync}, on its thread.
 */
final class CardSync {

    private static final int CALLS = 8;
    private static final long MISSING_MS = 10 * 60_000;

    private final Sync.Local local;
    private final LongSupplier clock;
    /** Refs the store had no card for, until when (Unix ms): not asked again before. */
    private final Map<String, Long> missing = new HashMap<>();

    CardSync(Sync.Local local, LongSupplier clock) {
        this.local = local;
        this.clock = clock;
    }

    /** Caches {@code card} unless the one cached for its ref has as many non-empty fields. */
    void keep(Card card, boolean known) {
        byte[] have = local.card(card.ref());
        try {
            if (have == null || Card.parse(have).filled() < card.filled()) {
                local.card(card.ref(), card.raw, known);
            }
        } catch (TrException e) {
            local.card(card.ref(), card.raw, known); // a cached card is framed: this does not happen
        }
    }

    /**
     * Of {@code raws}, cards I name that the store is not known to have: it is asked which it lacks (no bodies, up to
     * 600 refs a request); only those go, deflated, as many to a request as fit in 4096 bytes. A card counts as known
     * once the store said it had it or took the request that carried it; one that cannot go even alone is set aside
     * as known too, never to be tried again.
     */
    void put(Sync.Transport t, List<byte[]> raws) throws IOException, TrException {
        Map<String, byte[]> cards = new LinkedHashMap<>();
        for (byte[] raw : raws) {
            cards.put(Bytes.hex(Card.parse(raw).ref()), raw);
        }
        List<byte[]> refs = new ArrayList<>();
        for (String ref : cards.keySet()) {
            refs.add(hex(ref));
        }
        List<byte[]> lacking = new ArrayList<>();
        for (int i = 0; i < refs.size(); ) {
            List<byte[]> ask = refs.subList(i, Math.min(refs.size(), i + 600));
            Wire.Cards a = Wire.parseCards(t.call(Wire.cards(0, ask, Collections.<byte[]>emptyList())), ask.size());
            Set<String> gone = new HashSet<>();
            for (byte[] ref : a.missing) {
                lacking.add(cards.get(Bytes.hex(ref)));
                gone.add(Bytes.hex(ref));
            }
            List<byte[]> had = new ArrayList<>();
            for (byte[] ref : ask.subList(0, (int) a.done)) {
                if (!gone.contains(Bytes.hex(ref))) {
                    had.add(cards.get(Bytes.hex(ref)));
                }
            }
            known(had);
            i += (int) a.done;
        }
        List<byte[]> batch = new ArrayList<>();
        byte[] fits = null;
        for (byte[] card : lacking) {
            batch.add(card);
            byte[] trial = request(batch);
            if (trial != null) {
                fits = trial;
                continue;
            }
            batch.remove(batch.size() - 1);
            if (!batch.isEmpty()) { // what fitted goes; this one starts the next
                Wire.parseCards(t.call(fits), 0);
                known(batch);
                batch.clear();
                batch.add(card);
                fits = request(batch);
            }
            if (fits == null) { // too big even alone
                known(Collections.singletonList(card));
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            Wire.parseCards(t.call(fits), 0);
            known(batch);
        }
    }

    /** The CARDS request that puts {@code batch}, deflated; null when it does not fit in one. */
    private static byte[] request(List<byte[]> batch) {
        try {
            return batch.size() > Wire.MAX_CARDS ? null
                    : Wire.cards(Wire.DEFLATED, Collections.<byte[]>emptyList(), batch);
        } catch (TrException e) {
            return null; // over 4096 bytes deflated, or 32 KB before
        }
    }

    private void known(List<byte[]> cards) {
        local.atomically(() -> {
            for (byte[] raw : cards) {
                try {
                    local.card(Card.parse(raw).ref(), raw, true);
                } catch (TrException e) {
                    // framed before it was kept
                }
            }
        });
    }

    /** Fetches the cards of the books my friends' statuses name. */
    void friends(Sync.Transport t) throws IOException {
        List<byte[]> refs = new ArrayList<>();
        for (Peer p : local.peers()) {
            if (p.statusVer != 0 && !Arrays.equals(p.book, new byte[6])) {
                refs.add(p.book);
            }
        }
        fetch(t, refs);
    }

    /**
     * Fetches the cards of {@code refs} not cached yet (CARDS with their bodies, deflate allowed, paged by what the
     * store went through), each kept only if it hashes to a ref asked for; how many came. A ref the store had no
     * card for is not asked again for 10 minutes.
     */
    int fetch(Sync.Transport t, Collection<byte[]> refs) throws IOException {
        long now = clock.getAsLong();
        missing.values().removeIf(until -> until <= now);
        Map<String, byte[]> asked = new LinkedHashMap<>();
        for (byte[] ref : refs) {
            if (ref.length == 6 && !missing.containsKey(Bytes.hex(ref)) && local.card(ref) == null) {
                asked.put(Bytes.hex(ref), ref);
            }
        }
        List<byte[]> want = new ArrayList<>(asked.values());
        int[] came = {0};
        try {
            for (int i = 0, calls = 0; i < want.size() && calls < CALLS; calls++) {
                List<byte[]> ask = want.subList(i, Math.min(want.size(), i + 600));
                Wire.Cards a = Wire.parseCards(t.call(Wire.cards(Wire.BODIES | Wire.MAY_DEFLATE, ask,
                        Collections.<byte[]>emptyList())), ask.size());
                local.atomically(() -> {
                    for (byte[] raw : a.cards) {
                        try {
                            Card card = Card.parse(raw);
                            if (asked.containsKey(Bytes.hex(card.ref()))) { // a card counts only for its own ref
                                keep(card, true);
                                came[0]++;
                            }
                        } catch (TrException e) {
                            // framed by the parser already
                        }
                    }
                });
                for (byte[] ref : a.missing) {
                    missing.put(Bytes.hex(ref), now + MISSING_MS);
                }
                i += (int) a.done;
            }
        } catch (TrException e) {
            throw new IOException(e);
        }
        return came[0];
    }

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }
}
