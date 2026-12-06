package com.fanok.audiobooks.friends;

/**
 * How often the module goes out, by the network's size (the owner's wish, 02.12.2026): while it is small (50 online
 * or fewer, or not known) the section is kept lively, the relay's cost being nothing at that size. Data Saver,
 * battery saver and metered networks hold traffic back as before; the 30 s settling of a status stays. Plain Java.
 */
final class Rhythm {

    private static final long MINUTE = 60_000, SMALL = 50, BUSY_REST = MINUTE;
    private static final int BUSY_CALLS = 2;
    /** A chat is lively this long after its last message on screen; the app in front, after any message. */
    static final long CHATTING_MS = 2 * MINUTE, TALKING_MS = 10 * MINUTE;
    private static final long TALK = 30_000;
    static final Rhythm LIVELY = new Rhythm(20_000, 2 * MINUTE, 5 * MINUTE, 5 * MINUTE, 10 * MINUTE, 5 * MINUTE,
            MINUTE, 10_000);
    static final Rhythm CALM = new Rhythm(30_000, 5 * MINUTE, 5 * MINUTE, 20 * MINUTE, 20 * MINUTE, 10 * MINUTE,
            2 * MINUTE, 20_000);

    /** A round: the section on screen, the app in front elsewhere, a book playing in the background. */
    final long visible;
    final long front;
    final long playing;
    /** The status said again while a book plays, while the app is merely in front. */
    final long beatPlaying;
    final long beatFront;
    /** The library read again while a book plays: the playing book's history entry follows it so often. */
    final long listPlaying;
    /** The status said again once the playing book's percent has moved: no sooner after the last one. */
    final long progress;
    /** A round while a chat on screen had a message within {@link #CHATTING_MS}. */
    final long chat;

    private Rhythm(long visible, long front, long playing, long beatPlaying, long beatFront, long listPlaying,
            long progress, long chat) {
        this.chat = chat;
        this.visible = visible;
        this.front = front;
        this.playing = playing;
        this.beatPlaying = beatPlaying;
        this.beatFront = beatFront;
        this.listPlaying = listPlaying;
        this.progress = progress;
    }

    /**
     * How long after a status the playing book's moved percent may be said: {@code thrifty} (Data Saver or battery
     * saver in the background, where there is no heartbeat at all), every 5 minutes at most.
     */
    long progress(boolean thrifty) {
        return thrifty ? 5 * MINUTE : progress;
    }

    /**
     * Pure: whether a step last taken at {@code at} (0 never) is due again at {@code now}, {@code every} ms later: the
     * one shape of every cool-down here (a fallback's reads, the DHT's puts, «Проверить связь»).
     */
    static boolean due(long now, long at, long every) {
        return at == 0 || now - at >= every;
    }

    /** Pure: the rhythm for a network with {@code online} participants online now (-1 not known: small). */
    static Rhythm of(long online) {
        return online > SMALL ? CALM : LIVELY;
    }

    /** The time to the next round; {@code playing}: a book plays and may use the network. None: MAX_VALUE. */
    long round(boolean visible, boolean front, boolean playing) {
        return visible && front ? this.visible : front ? this.front : playing ? this.playing : Long.MAX_VALUE;
    }

    /**
     * The same after a round that ended {@code caughtUp} or not, having made {@code calls} to the relay: the lively
     * pace only after one that caught up, and a busy round (over 2 calls) rests a minute at least, for the relay's
     * limits.
     */
    long round(boolean visible, boolean front, boolean playing, boolean caughtUp, int calls) {
        return round(visible, front, playing, caughtUp, calls, false, false);
    }

    /**
     * The same with the chats: {@code chatting}, a chat on screen with a message within 2 minutes, goes every 10 s
     * (20 s calm); {@code talking}, the app in front with a message within 10 minutes, every 30 s at least.
     */
    long round(boolean visible, boolean front, boolean playing, boolean caughtUp, int calls, boolean chatting,
            boolean talking) {
        Rhythm r = caughtUp ? this : CALM;
        long next = r.round(visible, front, playing);
        if (front && chatting) {
            next = Math.min(next, r.chat);
        } else if (front && talking) {
            next = Math.min(next, TALK);
        }
        return calls > BUSY_CALLS ? Math.max(next, BUSY_REST) : next;
    }

    /** The status's heartbeat: while a book plays, else while the app is in front. */
    long beat(boolean playing) {
        return playing ? beatPlaying : beatFront;
    }
}
