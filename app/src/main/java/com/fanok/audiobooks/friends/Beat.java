package com.fanok.audiobooks.friends;

/**
 * When the status goes out (friends-network.md 4.7): 30 s after what it says changed, the last change only (a
 * repeat, such as the player's checkpoint every 10 s, restarts nothing), and on a heartbeat ({@link Rhythm#beat})
 * while the user is present, whatever is pending; and once the book has moved on from the percent the last status
 * told ({@link #at}), no sooner after that status than the caller says: a friend sees the progress move, not a
 * heartbeat later. Times are a monotonic clock's milliseconds. Plain Java; the module's thread.
 */
final class Beat {

    private static final long SETTLE_MS = 30_000;

    /** What the last status said, and what the next one will say while it settles (null none). */
    private String shown;
    private String pending;
    /** When the pending one is due (0 none) and the presence heartbeat (0: at once). */
    private long settled;
    private long heartbeat;
    /** How far the book was in the last status (-1 unknown), when that went out, and when its move is due (0 none). */
    private int told = -1;
    private long toldAt;
    private long moved;

    /** {@code state} was seen at {@code now}. */
    void saw(String state, long now) {
        if (state.equals(pending)) {
            return;
        }
        if (state.equals(shown)) {
            pending = null; // back to what was said: nothing to say
            settled = 0;
        } else {
            pending = state;
            settled = now + SETTLE_MS;
            moved = 0; // the change says the percent too, once it has settled
        }
    }

    /** What is true needs no status: a process started in the background, or the module switched on again. */
    void quiet(String state) {
        shown = state;
        pending = null;
        settled = 0;
    }

    /** {@code state} is to be said at the next chance, said before or not (the user changed what it shows). */
    void soon(String state, long now) {
        shown = null;
        pending = state;
        settled = now;
    }

    /**
     * The playing book is {@code percent} far (-1 unknown) at {@code now}: another percent than the last status told
     * is said {@code every} ms after that status at the earliest, the same one is nothing to say. While a change
     * settles it waits for that: a moved percent never says a state before its 30 s.
     */
    void at(int percent, long now, long every) {
        moved = percent == told || pending != null ? 0 : Math.max(now, toldAt + every);
    }

    /** Whether to publish at {@code now}; {@code present}: the app in front or a book playing. */
    boolean due(long now, boolean present) {
        return settled != 0 && now >= settled || moved != 0 && now >= moved || present && now >= heartbeat;
    }

    /** Published at {@code now}, the book {@code percent} far; the heartbeat in {@code every} ms ({@link Rhythm#beat}). */
    void published(String state, int percent, long now, long every) {
        quiet(state);
        heartbeat = now + every;
        told = percent;
        toldAt = now;
        moved = 0;
    }

    /** How long until the next publication; {@link Long#MAX_VALUE} for none. */
    long next(long now, boolean present) {
        long at = Math.min(Math.min(settled != 0 ? settled : Long.MAX_VALUE, moved != 0 ? moved : Long.MAX_VALUE),
                present ? heartbeat : Long.MAX_VALUE);
        return at == Long.MAX_VALUE ? at : Math.max(0, at - now);
    }
}
