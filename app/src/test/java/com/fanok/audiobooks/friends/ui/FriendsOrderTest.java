package com.fanok.audiobooks.friends.ui;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The order of Друзья: requests, unread chats, listening now, chats, the rest, my requests, the long silent. */
public class FriendsOrderTest {

    @Test
    public void theGroupByWhatThereIsToSeeFirst() {
        assertEquals(FriendsOrder.REQUEST, FriendsOrder.group(true, false, 0, false, false, false));
        assertEquals(FriendsOrder.MINE, FriendsOrder.group(false, false, 0, false, false, false));
        assertEquals(FriendsOrder.UNREAD, FriendsOrder.group(false, true, 2, true, true, true));
        assertEquals(FriendsOrder.PLAYING, FriendsOrder.group(false, true, 0, true, true, false));
        assertEquals(FriendsOrder.CHAT, FriendsOrder.group(false, true, 0, false, true, true)); // a chat keeps a silent friend up
        assertEquals(FriendsOrder.SILENT, FriendsOrder.group(false, true, 0, false, false, true));
        assertEquals(FriendsOrder.FRIEND, FriendsOrder.group(false, true, 0, false, false, false));
    }

    @Test
    public void groupsInOrderAndChatsNewestFirst() {
        int[] group = {FriendsOrder.FRIEND, FriendsOrder.CHAT, FriendsOrder.SILENT, FriendsOrder.UNREAD,
                FriendsOrder.REQUEST, FriendsOrder.CHAT, FriendsOrder.MINE, FriendsOrder.PLAYING, FriendsOrder.UNREAD,
                FriendsOrder.FRIEND};
        long[] at = {0, 100, 0, 50, 0, 300, 0, 900, 70, 0};
        // the request; the unread, newest first; the one listening; the chats, newest first; the rest as they came;
        // my request; the silent one
        assertArrayEquals(new int[] {4, 8, 3, 7, 5, 1, 0, 9, 6, 2}, FriendsOrder.order(group, at));
    }

    @Test
    public void equalsStayAsTheNetworkGaveThem() {
        int[] group = {FriendsOrder.CHAT, FriendsOrder.CHAT, FriendsOrder.REQUEST, FriendsOrder.REQUEST,
                FriendsOrder.PLAYING, FriendsOrder.PLAYING};
        long[] at = {5, 5, 9, 1, 1, 9}; // only chats are told apart by time
        assertArrayEquals(new int[] {2, 3, 4, 5, 0, 1}, FriendsOrder.order(group, at));
        assertArrayEquals(new int[0], FriendsOrder.order(new int[0], new long[0]));
    }
}
