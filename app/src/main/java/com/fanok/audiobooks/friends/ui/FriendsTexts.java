package com.fanok.audiobooks.friends.ui;

import android.content.Context;
import android.content.res.Resources;
import android.text.format.DateUtils;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.util.RussianDates;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Collections;
import java.util.Locale;
import java.util.TimeZone;

/**
 * What the section says of a person and of the connection. As in SourceTexts, the rules are pure functions that take
 * their words as arguments, so JVM tests check them without resources; the {@code Context} forms only fetch the words.
 */
final class FriendsTexts {

    /** A friend not heard of this long is "давно не был(а)" and sinks to the bottom of the list. */
    static final long SILENT_MS = 30L * 24 * 60 * 60_000;
    static final long DAY_MS = 24L * 60 * 60_000;
    /** A name of the network: 1…24 bytes of UTF-8. */
    static final int NAME_BYTES = 24;
    private static final String SEP = " · ";
    private static final Locale RUSSIAN = new Locale("ru");

    /** What a person's state line tells. */
    enum Line { PLAYING, PLAYING_UNKNOWN, PAUSED, FINISHED, ONLINE, SEEN, NEVER, SILENT }

    private FriendsTexts() {
    }

    /**
     * Pure: what to tell of someone {@code listening} so, {@code online} or last heard of at {@code lastSeen} (0 never),
     * with the card of the book here ({@code book}) or not. A book is told only while they are in the network: an old
     * status says when they were there.
     */
    @NonNull
    static Line line(@NonNull Friends.Listening listening, boolean online, long lastSeen, boolean book, long now) {
        if (online) {
            switch (listening) {
                case PLAYING:
                    return book ? Line.PLAYING : Line.PLAYING_UNKNOWN;
                case PAUSED:
                    return book ? Line.PAUSED : Line.ONLINE;
                case FINISHED:
                    return book ? Line.FINISHED : Line.ONLINE;
                default:
                    return Line.ONLINE;
            }
        }
        return lastSeen <= 0 ? Line.NEVER : now - lastSeen >= SILENT_MS ? Line.SILENT : Line.SEEN;
    }

    /** Pure: a friend who sinks to the bottom of the list: out of the network for {@link #SILENT_MS}. */
    static boolean silent(@NonNull Friends.Person p, long now) {
        return p.relation == Friends.Relation.FRIEND
                && line(p.listening, p.online, p.lastSeen, false, now) == Line.SILENT;
    }

    /**
     * Pure: how long ago {@code at} was in {@code zone}: {@code units} are "только что" (under a minute, or ahead of the
     * clock), minutes, hours of today, "вчера", a date of this year (day, month) and an older one (day, month, year);
     * {@code months} the twelve short names.
     */
    @NonNull
    static String ago(long at, long now, @NonNull TimeZone zone, @NonNull String[] units, @NonNull String[] months) {
        long minutes = (now - at) / 60_000;
        if (minutes < 1) {
            return units[0];
        }
        if (minutes < 60) {
            return String.format(RUSSIAN, units[1], minutes);
        }
        Calendar day = Calendar.getInstance(zone, RUSSIAN);
        day.setTimeInMillis(now);
        int year = day.get(Calendar.YEAR);
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        if (at >= day.getTimeInMillis()) {
            return String.format(RUSSIAN, units[2], minutes / 60);
        }
        day.add(Calendar.DAY_OF_MONTH, -1);
        if (at >= day.getTimeInMillis()) {
            return units[3];
        }
        day.setTimeInMillis(at);
        int date = day.get(Calendar.DAY_OF_MONTH);
        String month = months[day.get(Calendar.MONTH)];
        return day.get(Calendar.YEAR) == year ? String.format(RUSSIAN, units[4], date, month)
                : String.format(RUSSIAN, units[5], date, month, day.get(Calendar.YEAR));
    }

    /**
     * Pure: the calendar day of {@code at}, in days since 1970: a list's day (a UTC midnight) as it is written, any
     * other time as it is in {@code zone}.
     */
    static long dayOf(long at, @NonNull TimeZone zone) {
        return at % DAY_MS == 0 ? at / DAY_MS : Math.floorDiv(at + zone.getOffset(at), DAY_MS);
    }

    /**
     * Pure: the day of {@code at} told on {@code now}'s day in {@code zone}: {@code words} are "сегодня" (or ahead of the
     * clock), "вчера", a date of this year (day, month) and an older one (day, month, year); not {@code relative}, the
     * date always. {@code months} are the twelve short names.
     */
    @NonNull
    static String day(long at, long now, @NonNull TimeZone zone, @NonNull String[] words, @NonNull String[] months,
            boolean relative) {
        long day = dayOf(at, zone);
        long today = Math.floorDiv(now + zone.getOffset(now), DAY_MS);
        if (relative && day >= today) {
            return words[0];
        }
        if (relative && day == today - 1) {
            return words[1];
        }
        Calendar date = Calendar.getInstance(TimeZone.getTimeZone("UTC"), RUSSIAN);
        date.setTimeInMillis(today * DAY_MS);
        int thisYear = date.get(Calendar.YEAR);
        date.setTimeInMillis(day * DAY_MS);
        String month = months[date.get(Calendar.MONTH)];
        return date.get(Calendar.YEAR) == thisYear
                ? String.format(RUSSIAN, words[2], date.get(Calendar.DAY_OF_MONTH), month)
                : String.format(RUSSIAN, words[3], date.get(Calendar.DAY_OF_MONTH), month, date.get(Calendar.YEAR));
    }

    /** Pure: {@code name} fits the network (1…24 bytes of UTF-8 once trimmed); an empty one does not. */
    static boolean nameFits(@NonNull String name) {
        int bytes = name.trim().getBytes(StandardCharsets.UTF_8).length;
        return bytes > 0 && bytes <= NAME_BYTES;
    }

    /** Pure: longer than the network takes: what the name field says so of. */
    static boolean nameTooLong(@NonNull String name) {
        return name.trim().getBytes(StandardCharsets.UTF_8).length > NAME_BYTES;
    }

    // ---------------------------------------------------------------- with the words of the resources

    /** "5 мин назад", "вчера", "12 мар". */
    @NonNull
    static String ago(@NonNull Context context, long at, long now) {
        Resources res = context.getResources();
        return ago(at, now, TimeZone.getDefault(), res.getStringArray(R.array.friends_ago),
                res.getStringArray(R.array.friends_months));
    }

    /**
     * The row's second line: "слушает: Дюна — 37 %", "в сети", "был(а) 2 ч назад", "заявка отправлена"…; {@code book} is
     * the card shown (null when there is none, or parental control keeps it back).
     */
    @NonNull
    static String state(@NonNull Context context, @NonNull Friends.Person p, @Nullable Friends.Book book, long now) {
        if (p.relation == Friends.Relation.INCOMING) {
            return context.getString(R.string.friends_incoming);
        }
        if (p.relation == Friends.Relation.OUTGOING) {
            return context.getString(R.string.friends_outgoing);
        }
        switch (line(p.listening, p.online, p.lastSeen, book != null, now)) {
            case PLAYING:
                return context.getString(R.string.friends_playing, titled(context, book, p.percent));
            case PAUSED:
                return context.getString(R.string.friends_paused, titled(context, book, p.percent));
            case FINISHED:
                return context.getString(R.string.friends_finished, book.title);
            case PLAYING_UNKNOWN:
                return context.getString(R.string.friends_playing_unknown);
            default:
                return presence(context, p, now);
        }
    }

    /** "в сети", "был(а) вчера", "ещё не был(а) в сети", "давно не был(а)". */
    @NonNull
    static String presence(@NonNull Context context, @NonNull Friends.Person p, long now) {
        switch (line(p.listening, p.online, p.lastSeen, false, now)) {
            case NEVER:
                return context.getString(R.string.friends_never);
            case SILENT:
                return context.getString(R.string.friends_silent);
            case SEEN:
                return context.getString(R.string.friends_seen, ago(context, p.lastSeen, now));
            default:
                return context.getString(R.string.friends_online);
        }
    }

    /** "Дюна — 37 %", or the title alone when how far is unknown. */
    @NonNull
    private static String titled(@NonNull Context context, @NonNull Friends.Book book, int percent) {
        return percent < 0 ? book.title : context.getString(R.string.friends_title_percent, book.title, percent);
    }

    /** "сегодня", "вчера", "12 мар" ({@code relative}), or always the date: "12 мар", "30 дек 2025". */
    @NonNull
    static String day(@NonNull Context context, long at, long now, boolean relative) {
        Resources res = context.getResources();
        return day(at, now, TimeZone.getDefault(), res.getStringArray(R.array.friends_day),
                res.getStringArray(R.array.friends_months), relative);
    }

    /**
     * The line under a book of a friend's list: "слушал(а) вчера, 37 %", "дослушал(а) 12 мар" (the history), "в
     * избранном с 12 мар" (the favourites).
     */
    @NonNull
    static String shelf(@NonNull Context context, @NonNull Friends.Entry e, long now) {
        if (e.list == Friends.FAVORITES) {
            return context.getString(R.string.friends_shelf_since, day(context, e.day, now, false));
        }
        String when = day(context, e.day, now, true);
        if (e.pct >= 100) {
            return context.getString(R.string.friends_shelf_finished, when);
        }
        String text = context.getString(R.string.friends_shelf_listened, when);
        return e.pct < 0 ? text : context.getString(R.string.friends_feed_percent, text, e.pct);
    }

    /** "Акнига, Книга в ухе · в избранном с 12 мар": a friend's author's or narrator's sites, and since when. */
    @NonNull
    static String credit(@NonNull Context context, @NonNull Friends.Entry e, long now) {
        StringBuilder sites = new StringBuilder();
        for (String url : e.credit == null ? Collections.<String>emptyList() : e.credit.urls) {
            Provider site = Provider.ofUrl(url);
            if (site != null && sites.indexOf(site.title) < 0) {
                sites.append(sites.length() > 0 ? ", " : "").append(site.title);
            }
        }
        return join(sites.toString(), context.getString(R.string.friends_shelf_since, day(context, e.day, now, false)));
    }

    /**
     * The line under a book in Что слушают друзья: "Алиса · слушает, 37 %" ({@code online}: in the network now),
     * "Борис · слушал(а) вчера, 80 %", "Борис · дослушал(а) вчера", "Вера · добавил(а) в избранное 12 мар".
     */
    @NonNull
    static String event(@NonNull Context context, @NonNull Friends.Event e, boolean online, long now) {
        String name = e.name == null ? "" : e.name;
        String when = day(context, e.at, now, true);
        String text;
        if (e.happened == Friends.Happened.FAVORITE) {
            return context.getString(R.string.friends_feed_favorite, name, when);
        } else if (e.happened == Friends.Happened.LISTENING && online) {
            text = context.getString(R.string.friends_feed_playing, name);
        } else if (e.pct >= 100) {
            return context.getString(R.string.friends_feed_finished, name, when);
        } else {
            text = context.getString(R.string.friends_feed_seen, name, when);
        }
        return e.pct < 0 ? text : context.getString(R.string.friends_feed_percent, text, e.pct);
    }

    /**
     * The status line: "В сети сейчас 12 · обновлено 12:04 · через узел", "Нет связи · обновлено 12:04" (the last
     * round did not reach the network), "Ещё не обновлялось", each with "есть неотправленное" when something of mine
     * has not gone out.
     */
    @NonNull
    static String status(@NonNull Context context, @NonNull Friends.Profile me, @NonNull Friends.Net net) {
        if (!me.enabled) {
            return context.getString(R.string.friends_status_off);
        }
        String text;
        if (net.synced <= 0) {
            text = context.getString(R.string.friends_status_never);
        } else {
            String updated = context.getString(R.string.friends_status_updated, time(net.synced));
            text = net.reached || net.tried <= 0
                    ? join(net.online >= 0 ? context.getString(R.string.friends_status_online, (int) net.online) : null,
                    updated, net.route == null ? null : context.getString(R.string.friends_status_route, net.route))
                    : join(context.getString(R.string.friends_status_offline), updated);
        }
        text = net.unpublished ? join(text, context.getString(R.string.friends_status_unsent)) : text;
        return text.substring(0, 1).toUpperCase(RUSSIAN) + text.substring(1);
    }

    /**
     * A line of the reachability map: «Узел — 0,08 с», «Дверь — нет ответа, 12 мин назад», «Яндекс Диск — только
     * чтение, 0,4 с», «DHT — 12 узлов», «DHT — недоступен в этой сети», «… — не проверялось», «Яндекс Диск —
     * запрещено в этом регионе», «DHT — выключено»; what was seen over 5 minutes ago says how long ago.
     */
    @NonNull
    static String reach(@NonNull Context context, @NonNull Friends.Reach r, long now) {
        boolean dht = r.kind == Friends.Reach.Kind.DHT;
        String line;
        switch (r.state) {
            case NOT_ALLOWED:
                return context.getString(R.string.friends_reach_forbidden, r.label);
            case OFF:
                return context.getString(R.string.friends_reach_off, r.label);
            case NOT_TRIED:
                return context.getString(R.string.friends_reach_untried, r.label);
            case FAILED:
                line = context.getString(dht ? R.string.friends_reach_dht_failed : R.string.friends_reach_failed,
                        r.label);
                break;
            default:
                line = dht ? context.getResources().getQuantityString(R.plurals.friends_reach_dht, r.nodes, r.label,
                        r.nodes) : r.ms < 0 ? context.getString(R.string.friends_reach_answers, r.label)
                        : context.getString(r.kind == Friends.Reach.Kind.WINDOW ? R.string.friends_reach_window
                                : R.string.friends_reach_ok, r.label, seconds(r.ms));
        }
        return r.at > 0 && now - r.at > 5 * DateUtils.MINUTE_IN_MILLIS ? line + ", " + ago(context, r.at, now) : line;
    }

    /** Pure: milliseconds as seconds the Russian way, to a hundredth, no trailing zeros: "0,08", "0,4", "12". */
    @NonNull
    static String seconds(long ms) {
        return String.format(Locale.ROOT, "%.2f", ms / 1000.0).replaceAll("\\.?0+$", "").replace('.', ',');
    }

    /** "12:04" today, "11 мар., 12:04" before. */
    @NonNull
    static String time(long at) {
        return DateUtils.isToday(at) ? RussianDates.time(at) : RussianDates.dayAndTime(at);
    }

    /** Pure: the parts that are not empty, with " · " between. */
    @NonNull
    static String join(@Nullable String... parts) {
        StringBuilder text = new StringBuilder();
        for (String part : parts) {
            if (part != null && !part.isEmpty()) {
                text.append(text.length() == 0 ? "" : SEP).append(part);
            }
        }
        return text.toString();
    }
}
