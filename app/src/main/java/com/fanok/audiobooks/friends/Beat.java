package com.fanok.audiobooks.friends;

/**
 * When the status goes out (friends-network.md 4.7): 30 s after what it says changed, the last change only (a
 * repeat, such as the player's checkpoint every 10 s, restarts nothing), and every 20 min while the user is present,
 * whatever is pending. Times are a monotonic clock's milliseconds. Plain Java; the module's thread.
 */
final class Beat {

    static final long SETTLE_MS = 30_000, PRESENCE_MS = 20 * 60_000;

    /** What the last status said, and what the next one will say while it settles (null none). */
    private String shown;
    private String pending;
    /** When the pending one is due (0 none) and the presence heartbeat (0: at once). */
    private long settled;
    private long heartbeat;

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

    /** Whether to publish at {@code now}; {@code present}: the app in front or a book playing. */
    boolean due(long now, boolean present) {
        return settled != 0 && now >= settled || present && now >= heartbeat;
    }

    void published(String state, long now) {
        published(state, now, PRESENCE_MS);
    }

    /** Published at {@code now}; the heartbeat in {@code every} ms ({@link Rhythm#beat}). */
    void published(String state, long now, long every) {
        quiet(state);
        heartbeat = now + every;
    }

    /** How long until the next publication; {@link Long#MAX_VALUE} for none. */
    long next(long now, boolean present) {
        long at = Math.min(settled != 0 ? settled : Long.MAX_VALUE, present ? heartbeat : Long.MAX_VALUE);
        return at == Long.MAX_VALUE ? at : Math.max(0, at - now);
    }
}
