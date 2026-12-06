package com.fanok.audiobooks.friends.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.function.IntFunction;
import org.junit.Test;

/** The «Сеть друзей» badge: requests and unread messages counted, news a dot, the spoken breakdown. */
public class FriendsBadgeTest {

    private static final IntFunction<String> REQUESTS = n -> n + (n == 1 ? " заявка" : n < 5 ? " заявки" : " заявок");
    private static final IntFunction<String> UNREAD = n -> n + " непрочитанных";

    private static String said(FriendsBadge b) {
        return b.describe(REQUESTS, UNREAD, "новое в ленте");
    }

    @Test
    public void requestsAndMessagesAddUpInTheCount() {
        FriendsBadge b = new FriendsBadge(2, 3, true);
        assertEquals("5", b.count());
        assertFalse(b.dot());
        assertTrue(b.waiting());
        assertEquals("2 заявки, 3 непрочитанных", said(b)); // news not named beside what waits
        assertEquals("9+", new FriendsBadge(4, 8, false).count());
    }

    @Test
    public void eachPartIsNamedAlone() {
        assertEquals("1 заявка", said(new FriendsBadge(1, 0, false)));
        assertEquals("7 непрочитанных", said(new FriendsBadge(0, 7, false)));
    }

    @Test
    public void newsAloneIsADotWithoutACount() {
        FriendsBadge b = new FriendsBadge(0, 0, true);
        assertEquals("", b.count());
        assertTrue(b.dot());
        assertFalse(b.waiting());
        assertEquals("новое в ленте", said(b));
    }

    @Test
    public void nothingIsNothing() {
        FriendsBadge b = new FriendsBadge(0, -1, false);
        assertEquals("", b.count());
        assertFalse(b.dot());
        assertFalse(b.waiting());
        assertEquals("", said(b));
    }
}
