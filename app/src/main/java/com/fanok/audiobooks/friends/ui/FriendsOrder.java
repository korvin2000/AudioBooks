package com.fanok.audiobooks.friends.ui;

import androidx.annotation.NonNull;
import java.util.Arrays;

/**
 * The order of Друзья, as pure rules over plain values (JVM tests check them): the requests to answer on top; then the
 * friends whose chats have something unread, those listening now, those with a chat, the rest; my own requests; and
 * the friends long silent last. Within the chats the newest message first; everywhere else as the network gives them
 * (in the network first, then the most recently seen).
 */
final class FriendsOrder {

    static final int REQUEST = 0, UNREAD = 1, PLAYING = 2, CHAT = 3, FRIEND = 4, MINE = 5, SILENT = 6;

    private FriendsOrder() {
    }

    /**
     * Pure: the group of a person: {@code incoming} a request to answer; not a {@code friend} otherwise, my own
     * request; a friend by what there is to see first: {@code unread} messages, {@code playing} now, {@code chatted}
     * (a message or a draft), {@code silent} for long.
     */
    static int group(boolean incoming, boolean friend, int unread, boolean playing, boolean chatted, boolean silent) {
        if (incoming) {
            return REQUEST;
        }
        if (!friend) {
            return MINE;
        }
        return unread > 0 ? UNREAD : playing ? PLAYING : chatted ? CHAT : silent ? SILENT : FRIEND;
    }

    /**
     * Pure: the positions of the people in the order shown: by {@code group}; within {@link #UNREAD} and {@link #CHAT}
     * the newest last message first ({@code at}: when, 0 none); the rest, and equals, as they came.
     */
    @NonNull
    static int[] order(@NonNull int[] group, @NonNull long[] at) {
        Integer[] positions = new Integer[group.length];
        for (int i = 0; i < positions.length; i++) {
            positions[i] = i;
        }
        Arrays.sort(positions, (a, b) -> {
            if (group[a] != group[b]) {
                return Integer.compare(group[a], group[b]);
            }
            boolean byTime = group[a] == UNREAD || group[a] == CHAT;
            return byTime && at[a] != at[b] ? Long.compare(at[b], at[a]) : Integer.compare(a, b);
        });
        int[] out = new int[positions.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = positions[i];
        }
        return out;
    }
}
