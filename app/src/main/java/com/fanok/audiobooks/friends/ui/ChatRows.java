package com.fanok.audiobooks.friends.ui;

import androidx.annotation.NonNull;
import java.util.TimeZone;

/**
 * How a chat's messages are laid out and read, as pure rules over plain values (JVM tests check them): where a day's
 * heading goes, which messages open a group (one side's messages a few minutes apart sit close), when an older page
 * is asked for, and up to which row the messages on screen count as read. The messages come in the order they came
 * to this phone (the facade's, by their rows), the parts of a long text one message already: so the store's pages,
 * "read up to a row" and the list agree, and a message written long ago that comes only now is at the bottom, under
 * a heading of its own day.
 */
final class ChatRows {

    /** A day's heading goes before the message. */
    static final int DAY = 1;
    /** The message opens a group: the other side's, a new day's, or after a pause. */
    static final int HEAD = 2;
    /** One side's messages this close together are one group. */
    static final long GROUP_MS = 5 * 60_000;
    /** An older page is asked for with this many messages left above the first one on screen. */
    static final int NEAR_TOP = 5;
    /** Pages in a row that add no message to show (reactions only) asked for at once, no more. */
    static final int EMPTY_PAGES = 20;

    private ChatRows() {
    }

    /** Pure: the calendar day of {@code at} in {@code zone}, in days since 1970. */
    static long day(long at, @NonNull TimeZone zone) {
        return Math.floorDiv(at + zone.getOffset(at), FriendsTexts.DAY_MS);
    }

    /**
     * Pure: for each message in the order they came ({@code at}: when it was written, {@code mine}: whose),
     * {@link #DAY} and {@link #HEAD} as they hold. A heading goes wherever the day is another than the message
     * above has: a late message of yesterday gets «Вчера» over it, and the one after it «Сегодня» again. Within a
     * day a time out of order (a clock set back) opens a group, no second heading.
     */
    @NonNull
    static int[] layout(@NonNull long[] at, @NonNull boolean[] mine, @NonNull TimeZone zone) {
        int[] flags = new int[at.length];
        for (int i = 0; i < at.length; i++) {
            boolean day = i == 0 || day(at[i], zone) != day(at[i - 1], zone);
            boolean head = day || mine[i] != mine[i - 1] || Math.abs(at[i] - at[i - 1]) >= GROUP_MS;
            flags[i] = (day ? DAY : 0) | (head ? HEAD : 0);
        }
        return flags;
    }

    /**
     * Pure: whether to ask for an older page, only while the pages asked for are in and came full ({@code more},
     * {@code Friends.chatHasMore}): at once when the last of them added no message to show ({@code empty}: how many
     * such pages in a row, reactions only, the newest page too), {@link #EMPTY_PAGES} at most, so older history is
     * reached with nothing on screen to scroll; else when the first message on screen ({@code first}, -1 not laid
     * out) is within {@link #NEAR_TOP} of the oldest one of the {@code count} here.
     */
    static boolean older(int first, int count, boolean more, int empty) {
        if (!more) {
            return false;
        }
        return empty > 0 ? empty <= EMPTY_PAGES : count > 0 && first >= 0 && first <= NEAR_TOP;
    }

    /**
     * Pure: the row up to which the friend's messages count as read: the newest row ({@code last}) of their unread
     * messages among those up to the last one on screen ({@code visible}: its index); 0 when none of them is unread.
     * The messages are in the order of their newest rows, so every one below the screen has a later row and stays
     * unread.
     */
    static long readUpTo(@NonNull long[] last, @NonNull boolean[] mine, @NonNull boolean[] unread, int visible) {
        long upTo = 0;
        for (int i = 0; i < last.length && i <= visible; i++) {
            if (!mine[i] && unread[i]) {
                upTo = Math.max(upTo, last[i]);
            }
        }
        return upTo;
    }
}
