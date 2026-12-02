package com.fanok.audiobooks.friends.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fanok.audiobooks.friends.Friends.Listening;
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
        assertTrue(FriendsTexts.nameFits("абвгдежзийкл")); // 12 Cyrillic letters: 24 bytes
        assertFalse(FriendsTexts.nameFits("абвгдежзийклм"));
        assertTrue(FriendsTexts.nameTooLong("абвгдежзийклм"));
        assertTrue(FriendsTexts.nameFits("abcdefghijklmnopqrstuvwx"));
        assertTrue(FriendsTexts.nameTooLong("abcdefghijklmnopqrstuvwxy"));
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
}
