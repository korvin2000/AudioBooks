package com.fanok.audiobooks.friends.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.friends.Friends.Happened;
import com.fanok.audiobooks.friends.Friends.Listening;
import com.fanok.audiobooks.friends.Friends.Relation;
import com.fanok.audiobooks.friends.ui.FriendsTexts.Line;
import java.util.Calendar;
import java.util.TimeZone;
import org.junit.Test;

/** The state line and "был(а) …" of the friends' screens, with the words of strings_friends.xml. */
public class FriendsTextsTest {

    private static final TimeZone ZONE = TimeZone.getTimeZone("Europe/Moscow");
    private static final String[] UNITS = {"только что", "%1$d мин назад", "%1$d ч назад", "вчера", "%1$d %2$s",
            "%1$d %2$s %3$d"};
    private static final String[] MONTHS = {"янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт",
            "ноя", "дек"};
    private static final long MINUTE = 60_000, HOUR = 60 * MINUTE, DAY = 24 * HOUR;

    private static long at(int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance(ZONE);
        c.clear();
        c.set(year, month - 1, day, hour, minute);
        return c.getTimeInMillis();
    }

    private static String ago(long then, long now) {
        return FriendsTexts.ago(then, now, ZONE, UNITS, MONTHS);
    }

    @Test
    public void agoInTheLargestUnitOfToday() {
        long now = at(2026, 12, 2, 15, 0);
        assertEquals("только что", ago(now - 30_000, now));
        assertEquals("только что", ago(now + 5 * MINUTE, now)); // a friend's clock ahead of mine
        assertEquals("5 мин назад", ago(now - 5 * MINUTE, now));
        assertEquals("59 мин назад", ago(now - 59 * MINUTE - 59_000, now));
        assertEquals("2 ч назад", ago(now - 2 * HOUR - 10 * MINUTE, now));
        assertEquals("15 ч назад", ago(at(2026, 12, 2, 0, 0), now));
    }

    @Test
    public void yesterdayAndOlderByTheCalendar() {
        long justAfterMidnight = at(2026, 12, 2, 1, 0);
        assertEquals("вчера", ago(at(2026, 12, 1, 23, 30), justAfterMidnight)); // 1.5 h ago, but yesterday
        assertEquals("вчера", ago(at(2026, 12, 1, 0, 0), justAfterMidnight));
        assertEquals("30 ноя", ago(at(2026, 11, 30, 23, 59), justAfterMidnight));
        assertEquals("12 мар", ago(at(2026, 3, 12, 10, 0), justAfterMidnight));
        assertEquals("1 мая", ago(at(2026, 5, 1, 10, 0), justAfterMidnight));
        assertEquals("вчера", ago(at(2025, 12, 31, 22, 0), at(2026, 1, 1, 9, 0)));
        assertEquals("30 дек 2025", ago(at(2025, 12, 30, 22, 0), at(2026, 1, 1, 9, 0)));
    }

    @Test
    public void aBookIsToldWhileInTheNetwork() {
        long now = at(2026, 12, 2, 15, 0);
        assertEquals(Line.PLAYING, FriendsTexts.line(Listening.PLAYING, true, now, true, now));
        assertEquals(Line.PLAYING_UNKNOWN, FriendsTexts.line(Listening.PLAYING, true, now, false, now));
        assertEquals(Line.PAUSED, FriendsTexts.line(Listening.PAUSED, true, now, true, now));
        assertEquals(Line.ONLINE, FriendsTexts.line(Listening.PAUSED, true, now, false, now));
        assertEquals(Line.FINISHED, FriendsTexts.line(Listening.FINISHED, true, now, true, now));
        assertEquals(Line.ONLINE, FriendsTexts.line(Listening.NONE, true, now, false, now));
        // out of the network, an old status says when they were there, not what they played
        assertEquals(Line.SEEN, FriendsTexts.line(Listening.PLAYING, false, now - 2 * HOUR, true, now));
    }

    @Test
    public void silentForThirtyDaysSinks() {
        long now = at(2026, 12, 2, 15, 0);
        assertEquals(Line.NEVER, FriendsTexts.line(Listening.NONE, false, 0, false, now));
        assertEquals(Line.SEEN, FriendsTexts.line(Listening.NONE, false, now - 29 * DAY, false, now));
        assertEquals(Line.SILENT, FriendsTexts.line(Listening.NONE, false, now - 30 * DAY, false, now));
        assertEquals(Line.SILENT, FriendsTexts.line(Listening.PAUSED, false, now - 90 * DAY, true, now));
    }

    @Test
    public void namesCountBytesNotCharacters() {
        assertTrue(FriendsTexts.nameFits("Алиса"));
        assertTrue(FriendsTexts.nameFits("  Алиса  "));
        assertFalse(FriendsTexts.nameFits(""));
        assertFalse(FriendsTexts.nameFits("   "));
        assertTrue(FriendsTexts.nameFits("абвгдежзийклмнопрстуфхцч")); // 24 Cyrillic letters: 48 bytes
        assertFalse(FriendsTexts.nameFits("абвгдежзийклмнопрстуфхцчш"));
        assertTrue(FriendsTexts.nameTooLong("абвгдежзийклмнопрстуфхцчш"));
        assertTrue(FriendsTexts.nameFits("abcdefghijklmnopqrstuvwxabcdefghijklmnopqrstuvwx"));
        assertTrue(FriendsTexts.nameTooLong("abcdefghijklmnopqrstuvwxabcdefghijklmnopqrstuvwxy"));
        assertEquals(com.fanok.audiobooks.friends.core.Identity.MAX_NICK, FriendsTexts.NAME_BYTES);
        assertFalse(FriendsTexts.nameTooLong(""));
    }

    private static final String[] DAYS = {"сегодня", "вчера", "%1$d %2$s", "%1$d %2$s %3$d"};

    /** A list's day as the facade gives it: the UTC midnight of that date. */
    private static long listDay(int year, int month, int day) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(year, month - 1, day);
        return c.getTimeInMillis();
    }

    private static String day(long at, long now, TimeZone zone, boolean relative) {
        return FriendsTexts.day(at, now, zone, DAYS, MONTHS, relative);
    }

    @Test
    public void aListsDayIsItsDateInEveryZone() {
        TimeZone west = TimeZone.getTimeZone("America/New_York");
        long day = listDay(2026, 3, 12);
        // the UTC midnight is 11 March 19:00 in New York: still the 12th, as the friend's list says
        assertEquals(FriendsTexts.dayOf(day, ZONE), FriendsTexts.dayOf(day, west));
        assertEquals("12 мар", day(day, at(2026, 12, 2, 15, 0), west, true));
        // any other time is the day where I am
        assertEquals(FriendsTexts.dayOf(at(2026, 12, 2, 1, 0), ZONE) - 1,
                FriendsTexts.dayOf(at(2026, 12, 2, 1, 0), west));
    }

    @Test
    public void historyDaysAreRelativeFavouriteDatesAreNot() {
        long now = at(2026, 12, 2, 0, 30); // just after midnight in Moscow
        assertEquals("сегодня", day(listDay(2026, 12, 2), now, ZONE, true));
        assertEquals("вчера", day(listDay(2026, 12, 1), now, ZONE, true));
        assertEquals("30 ноя", day(listDay(2026, 11, 30), now, ZONE, true));
        assertEquals("сегодня", day(listDay(2026, 12, 3), now, ZONE, true)); // a friend's clock ahead of mine
        assertEquals("2 дек", day(listDay(2026, 12, 2), now, ZONE, false));
        assertEquals("1 дек", day(listDay(2026, 12, 1), now, ZONE, false));
        assertEquals("31 дек 2025", day(listDay(2025, 12, 31), at(2026, 1, 2, 10, 0), ZONE, true));
        // a status's time: the day it is here
        assertEquals("вчера", day(at(2026, 12, 1, 23, 50), now, ZONE, true));
    }

    // the words of strings_friends.xml, as the app has them
    private static final String[] EVENT = {"%1$s · начал(а) слушать", "%1$s · слушает", "%1$s · слушал(а) %2$s",
            "%1$s · слушал(а)", "%1$s · дослушал(а)", "%1$s · добавил(а) в избранное",
            "%1$s · добавил(а) в избранные авторы", "%1$s · добавил(а) в избранные чтецы", "%1$s, %2$d %%",
            "%1$s · как у вас"};
    private static final String[] SHELF = {"в избранном с %1$s", "слушал(а) %1$s", "дослушал(а) %1$s", "%1$s, %2$d %%",
            "%1$d %%"};
    private static final String[] NOW = {"Слушает сейчас", "На паузе", "Дослушал(а)", "Слушал(а) %1$s",
            "%1$s · %2$d %%"};
    private static final String[] AROUND = {"слушает", "на паузе", "дослушал(а)", "%1$s, %2$d %%", "ваш друг",
            "заявка отправлена", "хочет дружить с вами", "%1$s · %2$s", "%1$s · %2$s · %3$s", "%1$s · как у вас"};
    private static final String[] PRESENCE = {"в сети", "был(а) %1$s", "ещё не был(а) в сети", "давно не был(а)"};

    private static String event(Happened happened, int list, String when, int pct, boolean shared) {
        return FriendsTexts.event(happened, list, "Алиса", when, pct, shared, EVENT);
    }

    @Test
    public void everyKindOfTheFeedInPlainWords() {
        assertEquals("Алиса · начал(а) слушать", event(Happened.STARTED, -1, null, 3, false));
        assertEquals("Алиса · слушает, 37 %", event(Happened.LISTENING, -1, null, 37, false));
        assertEquals("Алиса · слушает", event(Happened.LISTENING, -1, null, -1, false));
        assertEquals("Алиса · слушал(а) вчера, 80 %", event(Happened.LISTENED, Friends.HISTORY, "вчера", 80, false));
        assertEquals("Алиса · слушал(а), 80 %", event(Happened.LISTENED, Friends.HISTORY, null, 80, false));
        assertEquals("Алиса · дослушал(а)", event(Happened.FINISHED, Friends.HISTORY, "вчера", 100, false));
        assertEquals("Алиса · добавил(а) в избранное", event(Happened.FAVORITE, Friends.FAVORITES, "вчера", -1, false));
        assertEquals("Алиса · добавил(а) в избранные авторы", event(Happened.FOLLOWED, Friends.AUTHORS, null, -1, false));
        assertEquals("Алиса · добавил(а) в избранные чтецы", event(Happened.FOLLOWED, Friends.NARRATORS, null, -1, false));
        // the same book or person in my library too
        assertEquals("Алиса · слушает, 37 % · как у вас", event(Happened.LISTENING, -1, null, 37, true));
        assertEquals("Алиса · добавил(а) в избранное · как у вас", event(Happened.FAVORITE, Friends.FAVORITES, null, -1,
                true));
    }

    @Test
    public void anEntryWithoutADaySaysNoDate() {
        assertEquals("", FriendsTexts.shelf(Friends.FAVORITES, null, -1, SHELF));
        assertEquals("", FriendsTexts.shelf(Friends.FAVORITES, null, 40, SHELF));
        assertEquals("40 %", FriendsTexts.shelf(Friends.HISTORY, null, 40, SHELF)); // the history keeps its percent
        assertEquals("", FriendsTexts.shelf(Friends.HISTORY, null, -1, SHELF));
        assertEquals("в избранном с 12 мар", FriendsTexts.shelf(Friends.FAVORITES, "12 мар", -1, SHELF));
        assertEquals("слушал(а) вчера, 37 %", FriendsTexts.shelf(Friends.HISTORY, "вчера", 37, SHELF));
        assertEquals("слушал(а) вчера", FriendsTexts.shelf(Friends.HISTORY, "вчера", -1, SHELF));
        assertEquals("дослушал(а) 12 мар", FriendsTexts.shelf(Friends.HISTORY, "12 мар", 100, SHELF));
    }

    @Test
    public void theFriendsBookNowLeadsTheirScreen() {
        assertEquals("Слушает сейчас · 37 %", FriendsTexts.current(Listening.PLAYING, true, "2 ч назад", 37, NOW));
        assertEquals("На паузе · 37 %", FriendsTexts.current(Listening.PAUSED, true, "2 ч назад", 37, NOW));
        assertEquals("Дослушал(а)", FriendsTexts.current(Listening.FINISHED, true, "2 ч назад", 100, NOW));
        // a status older than the network's 25 minutes
        assertEquals("Слушал(а) 2 ч назад · 37 %", FriendsTexts.current(Listening.PLAYING, false, "2 ч назад", 37, NOW));
        assertEquals("Слушал(а) вчера", FriendsTexts.current(Listening.PAUSED, false, "вчера", -1, NOW));
    }

    @Test
    public void theSubtitleSaysWhereTheFriendIs() {
        assertEquals("Алиса · в сети", FriendsTexts.subtitle("Алиса", Line.ONLINE, "", PRESENCE));
        assertEquals("Алиса · был(а) 2 ч назад", FriendsTexts.subtitle("Алиса", Line.SEEN, "2 ч назад", PRESENCE));
        assertEquals("Алиса · давно не был(а)", FriendsTexts.subtitle("Алиса", Line.SILENT, "12 мар", PRESENCE));
        assertEquals("Алиса · ещё не был(а) в сети", FriendsTexts.subtitle("Алиса", Line.NEVER, "", PRESENCE));
    }

    private static String around(Listening state, int pct, Relation relation, boolean shared) {
        return FriendsTexts.around("Алиса", state, pct, relation, shared, AROUND);
    }

    @Test
    public void everyListenerAndHowTheyAreToMe() {
        assertEquals("Алиса · слушает, 37 %", around(Listening.PLAYING, 37, Relation.NONE, false));
        assertEquals("Алиса · на паузе, 37 %", around(Listening.PAUSED, 37, Relation.NONE, false));
        assertEquals("Алиса · дослушал(а)", around(Listening.FINISHED, 100, Relation.NONE, false));
        // the relation as the network tells it, right after the name: the line's end is what an ellipsis may take
        assertEquals("Алиса · ваш друг · слушает, 37 %", around(Listening.PLAYING, 37, Relation.FRIEND, false));
        assertEquals("Алиса · заявка отправлена · на паузе, 5 %", around(Listening.PAUSED, 5, Relation.OUTGOING,
                false));
        assertEquals("Алиса · хочет дружить с вами · слушает", around(Listening.PLAYING, -1, Relation.INCOMING, false));
        assertEquals("Алиса · ваш друг · слушает, 37 % · как у вас", around(Listening.PLAYING, 37, Relation.FRIEND,
                true));
    }

    @Test
    public void theRelationIsNeverCutEvenAfterTheLongestName() {
        // 24 Cyrillic letters are about the 48 bytes a name may have; the row's two lines hold about 38 characters
        // each on a 1080-px phone (296 dp beside the cover, 14 sp): the relation ends well inside the second
        String name = "Александра Константинова";
        assertEquals(47, name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        for (Relation relation : new Relation[] {Relation.FRIEND, Relation.OUTGOING, Relation.INCOMING}) {
            String line = FriendsTexts.around(name, Listening.PLAYING, 62, relation, true, AROUND);
            int end = line.indexOf(" · ", name.length() + 3);
            assertTrue(line, end > 0 && end <= 60);
        }
    }

    @Test
    public void everyListSaysItsOwnDay() {
        // the history tells when they listened; the favourites, authors and narrators since when they have them
        assertEquals("слушал(а) вчера, 37 %", FriendsTexts.shelf(Friends.HISTORY, "вчера", 37, SHELF));
        assertEquals("в избранном с 28 ноя", FriendsTexts.shelf(Friends.FAVORITES, "28 ноя", -1, SHELF));
        assertEquals("в избранном с 28 ноя", FriendsTexts.shelf(Friends.AUTHORS, "28 ноя", -1, SHELF));
        assertEquals("в избранном с 28 ноя", FriendsTexts.shelf(Friends.NARRATORS, "28 ноя", 40, SHELF));
        assertEquals("", FriendsTexts.shelf(Friends.AUTHORS, null, -1, SHELF)); // day 0: nothing
        assertEquals("", FriendsTexts.shelf(Friends.NARRATORS, null, 40, SHELF));
    }

    @Test
    public void theBadgeIsCalm() {
        assertEquals("", FriendsTexts.unread(0));
        assertEquals("3", FriendsTexts.unread(3));
        assertEquals("9", FriendsTexts.unread(9));
        assertEquals("9+", FriendsTexts.unread(10));
        assertEquals("9+", FriendsTexts.unread(93));
    }
}
