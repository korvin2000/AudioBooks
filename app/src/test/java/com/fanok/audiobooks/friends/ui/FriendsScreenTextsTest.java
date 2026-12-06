package com.fanok.audiobooks.friends.ui;

import static org.junit.Assert.assertEquals;

import com.fanok.audiobooks.friends.Friends.Kind;
import com.fanok.audiobooks.friends.ui.FriendsTexts.Line;
import com.fanok.audiobooks.friends.ui.FriendsTexts.Strip;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

/**
 * What the 8.7 screens say, with the words of strings_friends.xml: a chat's line under a friend, «пара слов о себе»
 * within its 64 bytes, the status strip, the profile's one line of the connection, where a friend is under a chat's
 * title.
 */
public class FriendsScreenTextsTest {

    // the words of strings_friends.xml, as the app has them
    private static final String[] PREVIEW = {"Черновик: %1$s", "Вы: %1$s", "совет: «%1$s»", "совет книги",
            "%1$s на книгу «%2$s»", "%1$s на книгу", "сообщение для новой версии приложения"};
    private static final String[] NET = {"Сеть друзей выключена", "Ещё не обновлялось", "Связь есть · обновлено %1$s",
            "Нет связи · обновлено %1$s", "Нет связи — подключимся автоматически"};
    private static final String[] PRESENCE = {"в сети", "был(а) %1$s", "ещё не был(а) в сети", "давно не был(а)"};

    private static String preview(Kind kind, boolean mine, String text, String title, String draft) {
        return FriendsTexts.preview(kind, mine, text, title, draft, PREVIEW);
    }

    @Test
    public void theLastMessageUnderAFriend() {
        assertEquals("", preview(null, false, "", null, ""));
        assertEquals("привет", preview(Kind.TEXT, false, "привет", null, ""));
        assertEquals("Вы: привет", preview(Kind.TEXT, true, "привет", null, ""));
        assertEquals("в две строки и с пробелами", preview(Kind.TEXT, false, "  в две\n\nстроки   и с\tпробелами ", null, ""));
        assertEquals("совет: «Дюна»", preview(Kind.BOOK, false, "послушайте", "Дюна", ""));
        assertEquals("Вы: совет книги", preview(Kind.BOOK, true, "", null, ""));
        assertEquals("совет книги", preview(Kind.BOOK, false, "", "", ""));
        assertEquals("👍 на книгу «Дюна»", preview(Kind.BOOK_REACTION, false, "👍", "Дюна", ""));
        assertEquals("Вы: 👍 на книгу", preview(Kind.BOOK_REACTION, true, "👍", null, ""));
        assertEquals("сообщение для новой версии приложения", preview(Kind.UPDATE, false, "", null, ""));
    }

    @Test
    public void myDraftComesBeforeTheLastMessage() {
        assertEquals("Черновик: не забыть", preview(Kind.TEXT, false, "привет", null, " не забыть\n"));
        assertEquals("Черновик: а", preview(null, false, "", null, "а"));
        assertEquals("привет", preview(Kind.TEXT, false, "привет", null, "  \n ")); // an empty draft is none
    }

    @Test
    public void aLongTextIsCutByCharactersNotInsideOne() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            text.append("😀");
        }
        String shown = preview(Kind.TEXT, false, text.toString(), null, "");
        assertEquals(FriendsTexts.PREVIEW, shown.codePointCount(0, shown.length()));
        assertEquals("…", shown.substring(shown.length() - 1));
        assertEquals(text.substring(0, 2 * (FriendsTexts.PREVIEW - 1)), shown.substring(0, shown.length() - 1));
        assertEquals("ровно", FriendsTexts.oneLine("ровно", 5));
        assertEquals("ровн…", FriendsTexts.oneLine("ровно шесть", 5));
        assertEquals("а б…", FriendsTexts.oneLine("а б в г д", 5)); // no space before the ellipsis
    }

    @Test
    public void theGreetingFitsItsBytes() {
        assertEquals(0, FriendsTexts.bytes(""));
        assertEquals(5, FriendsTexts.bytes("hello"));
        assertEquals(12, FriendsTexts.bytes("привет")); // two bytes a Cyrillic letter
        assertEquals(4, FriendsTexts.bytes("😀"));
        assertEquals("hello", FriendsTexts.fit("hello", 64));
        assertEquals("hel", FriendsTexts.fit("hello", 3));
        assertEquals("при", FriendsTexts.fit("привет", 7)); // the fourth letter would be half in
        assertEquals("a", FriendsTexts.fit("a😀b", 4)); // the pair whole, or not at all
        assertEquals("a😀", FriendsTexts.fit("a😀b", 5));
        assertEquals("", FriendsTexts.fit("я", 1));
        assertEquals("€", FriendsTexts.fit("€€", 5)); // three bytes each
        // 64 bytes: 32 Cyrillic letters, never a byte more, whatever is typed
        StringBuilder typed = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            typed.append(i % 7 == 0 ? "😀" : i % 3 == 0 ? "z" : "я");
        }
        String fit = FriendsTexts.fit(typed.toString(), FriendsTexts.GREETING_BYTES);
        assertEquals(true, fit.getBytes(StandardCharsets.UTF_8).length <= FriendsTexts.GREETING_BYTES);
        assertEquals(true, typed.toString().startsWith(fit));
        assertEquals(fit, new String(fit.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)); // well formed
        assertEquals(32, FriendsTexts.fit(new String(new char[50]).replace('\0', 'я'), 64).length());
    }

    @Test
    public void theStripTellsTheFirstThingWrong() {
        assertEquals(Strip.NONE, FriendsTexts.strip(true, false, true, 1000, false));
        assertEquals(Strip.NONE, FriendsTexts.strip(true, false, false, 0, false)); // no round yet: nothing to say
        assertEquals(Strip.OFFLINE, FriendsTexts.strip(true, false, false, 1000, false));
        assertEquals(Strip.RECEIVE_ONLY, FriendsTexts.strip(true, false, false, 1000, true));
        assertEquals(Strip.NONE, FriendsTexts.strip(true, false, true, 1000, true));
        assertEquals(Strip.OTHER_DEVICE, FriendsTexts.strip(true, true, false, 1000, true));
        assertEquals(Strip.OTHER_DEVICE, FriendsTexts.strip(true, true, true, 1000, false));
        assertEquals(Strip.OFF, FriendsTexts.strip(false, true, false, 1000, true));
    }

    @Test
    public void theConnectionInOnePlainLine() {
        assertEquals("Сеть друзей выключена", FriendsTexts.net(false, true, 9, 9, "12:04", NET));
        assertEquals("Ещё не обновлялось", FriendsTexts.net(true, false, 0, 0, "", NET));
        assertEquals("Нет связи — подключимся автоматически", FriendsTexts.net(true, false, 9, 0, "", NET));
        assertEquals("Связь есть · обновлено 12:04", FriendsTexts.net(true, true, 9, 5, "12:04", NET));
        assertEquals("Связь есть · обновлено 12:04", FriendsTexts.net(true, false, 0, 5, "12:04", NET)); // not tried since
        assertEquals("Нет связи · обновлено 12:04", FriendsTexts.net(true, false, 9, 5, "12:04", NET));
    }

    @Test
    public void aChatsDayHeadingIsTheLocalDayEvenAtUtcMidnight() {
        String[] day = {"сегодня", "вчера", "%1$d %2$s", "%1$d %2$s %3$d"};
        String[] months = {"янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек"};
        java.util.TimeZone newYork = java.util.TimeZone.getTimeZone("America/New_York");
        java.util.TimeZone moscow = java.util.TimeZone.getTimeZone("Europe/Moscow");
        long midnight = 20_793L * 86_400_000; // 6 December 2026, 00:00 UTC exactly: 19:00 of the 5th in New York
        long noon = midnight + 17 * 3_600_000L; // 12:00 of the 6th there
        assertEquals("Вчера", FriendsTexts.chatDay(midnight, noon, newYork, day, months));
        assertEquals("Сегодня", FriendsTexts.chatDay(midnight + 6 * 3_600_000L, noon, newYork, day, months));
        assertEquals("Сегодня", FriendsTexts.chatDay(midnight, midnight + 3_600_000L, moscow, day, months));
        assertEquals("5 дек", FriendsTexts.chatDay(midnight - 86_400_000L, midnight + 2 * 86_400_000L, moscow, day, months));
        // the heading names the day the grouping uses, whatever the moment
        assertEquals(ChatRows.day(noon, newYork) - 1, ChatRows.day(midnight, newYork));
        // a list's day (a UTC midnight by design) is still told as written: the shelf's rule is not the chat's
        assertEquals("сегодня", FriendsTexts.day(midnight, noon, newYork, day, months, true));
    }

    @Test
    public void whereAFriendIsUnderTheChatsTitle() {
        String listening = "слушает «%1$s»";
        assertEquals("слушает «Дюна»", FriendsTexts.chatPresence(Line.PLAYING, "Дюна", "", PRESENCE, listening));
        assertEquals("в сети", FriendsTexts.chatPresence(Line.PLAYING, null, "", PRESENCE, listening));
        assertEquals("в сети", FriendsTexts.chatPresence(Line.PLAYING_UNKNOWN, null, "", PRESENCE, listening));
        assertEquals("в сети", FriendsTexts.chatPresence(Line.PAUSED, "Дюна", "", PRESENCE, listening));
        assertEquals("был(а) 2 ч назад", FriendsTexts.chatPresence(Line.SEEN, "Дюна", "2 ч назад", PRESENCE, listening));
        assertEquals("давно не был(а)", FriendsTexts.chatPresence(Line.SILENT, null, "", PRESENCE, listening));
        assertEquals("ещё не был(а) в сети", FriendsTexts.chatPresence(Line.NEVER, null, "", PRESENCE, listening));
    }
}
