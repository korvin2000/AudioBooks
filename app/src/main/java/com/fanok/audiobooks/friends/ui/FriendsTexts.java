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
import com.fanok.audiobooks.util.RussianResources;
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
    /** A name of the network: 1…48 bytes of UTF-8 (Identity.MAX_NICK), 24 Cyrillic letters. */
    static final int NAME_BYTES = 48;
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

    /** Pure: a friend listening now, who comes first of the friends. */
    static boolean playing(@NonNull Friends.Person p) {
        return p.relation == Friends.Relation.FRIEND && p.online && p.listening == Friends.Listening.PLAYING;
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

    /** Pure: {@code name} fits the network (1…48 bytes of UTF-8 once trimmed); an empty one does not. */
    static boolean nameFits(@NonNull String name) {
        int bytes = name.trim().getBytes(StandardCharsets.UTF_8).length;
        return bytes > 0 && bytes <= NAME_BYTES;
    }

    /** Pure: longer than the network takes: what the name field says so of. */
    static boolean nameTooLong(@NonNull String name) {
        return name.trim().getBytes(StandardCharsets.UTF_8).length > NAME_BYTES;
    }

    /**
     * Pure: the line under an entry of a friend's list, {@code when} its day (null: unknown, it was there before they
     * joined): "в избранном с 12 мар" (the favourite books, authors and narrators), "слушал(а) вчера, 37 %",
     * "дослушал(а) вчера", or the percent alone (the history); {@code w} are the words of friends_shelf.
     */
    @NonNull
    static String shelf(int list, @Nullable String when, int pct, @NonNull String[] w) {
        if (list != Friends.HISTORY) {
            return when == null ? "" : format(w[0], when);
        }
        if (when == null) {
            return pct < 0 ? "" : format(w[4], pct);
        }
        return pct >= 100 ? format(w[2], when) : percent(format(w[1], when), pct, w[3]);
    }

    /**
     * Pure: an item of «Что слушают друзья», {@code when} the day of LISTENED (null: unknown): "Алиса · начал(а)
     * слушать", "· слушает, 37 %", "· слушал(а) вчера, 80 %", "· дослушал(а)", "· добавил(а) в избранное", "·
     * добавил(а) в избранные авторы" (or чтецы, by {@code list}), then " · как у вас" when I have it too; {@code w}
     * are the words of friends_event.
     */
    @NonNull
    static String event(@NonNull Friends.Happened happened, int list, @NonNull String name, @Nullable String when,
            int pct, boolean shared, @NonNull String[] w) {
        String text;
        switch (happened) {
            case STARTED:
                text = format(w[0], name);
                break;
            case LISTENING:
                text = percent(format(w[1], name), pct, w[8]);
                break;
            case LISTENED:
                text = percent(when == null ? format(w[3], name) : format(w[2], name, when), pct, w[8]);
                break;
            case FINISHED:
                text = format(w[4], name);
                break;
            case FAVORITE:
                text = format(w[5], name);
                break;
            default:
                text = format(list == Friends.NARRATORS ? w[7] : w[6], name);
        }
        return shared ? format(w[9], text) : text;
    }

    /**
     * Pure: the note of a friend's book now, the first row of their screen: "Слушает сейчас · 37 %", "На паузе",
     * "Дослушал(а)", or, out of the network ({@code ago}: since their status), "Слушал(а) 2 ч назад · 37 %"; {@code w}
     * are the words of friends_now.
     */
    @NonNull
    static String current(@NonNull Friends.Listening listening, boolean online, @NonNull String ago, int pct,
            @NonNull String[] w) {
        if (listening == Friends.Listening.FINISHED) {
            return w[2];
        }
        String text = !online ? format(w[3], ago) : listening == Friends.Listening.PAUSED ? w[1] : w[0];
        return percent(text, pct, w[4]);
    }

    /**
     * Pure: a listener of «Сейчас в сети»: "Алиса · слушает, 37 %", "· на паузе, 37 %", "· дослушал(а)"; a relation
     * as the network tells it right after the name, before what an ellipsis may take: "Алиса · ваш друг · слушает,
     * 37 %", "· заявка отправлена ·", "· хочет дружить с вами ·"; then " · как у вас". {@code w} are the words of
     * friends_around.
     */
    @NonNull
    static String around(@NonNull String name, @NonNull Friends.Listening state, int pct,
            @NonNull Friends.Relation relation, boolean shared, @NonNull String[] w) {
        String doing = state == Friends.Listening.FINISHED ? w[2]
                : percent(state == Friends.Listening.PAUSED ? w[1] : w[0], pct, w[3]);
        String related = relation == Friends.Relation.FRIEND ? w[4] : relation == Friends.Relation.OUTGOING ? w[5]
                : relation == Friends.Relation.INCOMING ? w[6] : null;
        String text = related == null ? format(w[7], name, doing) : format(w[8], name, related, doing);
        return shared ? format(w[9], text) : text;
    }

    /** Pure: a count as the drawer's badge and the switcher say it: nothing for none, "3", at most "9+". */
    @NonNull
    static String unread(int n) {
        return n <= 0 ? "" : n > 9 ? "9+" : String.valueOf(n);
    }

    /** Pure: {@code text} with its percent through {@code pattern} ("%1$s, %2$d %"), or alone when it is unknown. */
    @NonNull
    private static String percent(@NonNull String text, int pct, @NonNull String pattern) {
        return pct < 0 ? text : format(pattern, text, pct);
    }

    @NonNull
    private static String format(@NonNull String pattern, Object... args) {
        return String.format(RUSSIAN, pattern, args);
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
     * The row's second line: "слушает: Дюна — 37 %", "в сети", "был(а) 2 ч назад", "заявка отправлена, ждём ответа" (a
     * request with their code waits for their app only, and says so)…; {@code book} is the card shown (null when
     * there is none, or parental control keeps it back).
     */
    @NonNull
    static String state(@NonNull Context context, @NonNull Friends.Person p, @Nullable Friends.Book book, long now) {
        if (p.relation == Friends.Relation.INCOMING) {
            return context.getString(R.string.friends_incoming);
        }
        if (p.relation == Friends.Relation.OUTGOING) {
            return context.getString(p.coded ? R.string.friends_outgoing_code : R.string.friends_outgoing);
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

    /**
     * A listener of «Сейчас в сети» as a person's row tells them: "слушает: Дюна — 37 %", "на паузе: …", "дослушал(а):
     * …", without the card here "слушает книгу"; after "заявка отправлена, ждём ответа" for one I have asked.
     */
    @NonNull
    static String listener(@NonNull Context context, @NonNull Friends.Around a, @Nullable Friends.Book book) {
        String doing = book == null ? context.getString(R.string.friends_playing_unknown)
                : a.state == Friends.Listening.FINISHED ? context.getString(R.string.friends_finished, book.title)
                : context.getString(a.state == Friends.Listening.PAUSED ? R.string.friends_paused
                        : R.string.friends_playing, titled(context, book, a.pct));
        return a.relation == Friends.Relation.OUTGOING ? join(context.getString(R.string.friends_outgoing), doing)
                : doing;
    }

    /** "в сети", "был(а) вчера", "ещё не был(а) в сети", "давно не был(а)". */
    @NonNull
    static String presence(@NonNull Context context, @NonNull Friends.Person p, long now) {
        return presence(line(p.listening, p.online, p.lastSeen, false, now), ago(context, p.lastSeen, now),
                context.getResources().getStringArray(R.array.friends_presence));
    }

    /**
     * Pure: where someone is, by their {@link #line}: "в сети", "был(а) 2 ч назад" ({@code ago}), "ещё не был(а) в
     * сети", "давно не был(а)"; {@code w} are the words of friends_presence.
     */
    @NonNull
    static String presence(@NonNull Line line, @NonNull String ago, @NonNull String[] w) {
        switch (line) {
            case SEEN:
                return format(w[1], ago);
            case NEVER:
                return w[2];
            case SILENT:
                return w[3];
            default:
                return w[0];
        }
    }

    /** Pure: the subtitle of a friend's screen: "Алиса · в сети", "Алиса · был(а) 2 ч назад". */
    @NonNull
    static String subtitle(@NonNull String name, @NonNull Line line, @NonNull String ago, @NonNull String[] w) {
        return join(name, presence(line, ago, w));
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

    /** The line under a book of a friend's list ({@link #shelf(int, String, int, String[])}). */
    @NonNull
    static String shelf(@NonNull Context context, @NonNull Friends.Entry e, long now) {
        String when = e.day == 0 ? null : day(context, e.day, now, e.list == Friends.HISTORY);
        return shelf(e.list, when, e.pct, context.getResources().getStringArray(R.array.friends_shelf));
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
        return join(sites.toString(), shelf(context, e, now));
    }

    /** An item of «Что слушают друзья» ({@link #event(Friends.Happened, int, String, String, int, boolean, String[])}). */
    @NonNull
    static String event(@NonNull Context context, @NonNull Friends.Event e, long now) {
        return event(e.happened, e.list, e.name == null ? "" : e.name, e.at == 0 ? null : day(context, e.at, now, true),
                e.pct, e.shared, context.getResources().getStringArray(R.array.friends_event));
    }

    /** The note of {@code p}'s book now ({@link #current(Friends.Listening, boolean, String, int, String[])}). */
    @NonNull
    static String current(@NonNull Context context, @NonNull Friends.Person p, long now) {
        return current(p.listening, p.online, ago(context, p.lastSeen, now), p.percent,
                context.getResources().getStringArray(R.array.friends_now));
    }

    /** A listener of «Сейчас в сети» ({@link #around(String, Friends.Listening, int, Friends.Relation, boolean,
     * String[])}). */
    @NonNull
    static String around(@NonNull Context context, @NonNull Friends.Around a) {
        return around(a.name, a.state, a.pct, a.relation, a.shared,
                context.getResources().getStringArray(R.array.friends_around));
    }

    /** The subtitle of a friend's screen: "Алиса · в сети", "Алиса · был(а) 2 ч назад", "Алиса · давно не был(а)". */
    @NonNull
    static String subtitle(@NonNull Context context, @NonNull Friends.Person p, long now) {
        return subtitle(p.name, line(p.listening, p.online, p.lastSeen, false, now), ago(context, p.lastSeen, now),
                context.getResources().getStringArray(R.array.friends_presence));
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
     * A line of the reachability map: «Узел — 0,07 с», «Дверь — нет ответа, 12 мин назад», «Яндекс Диск — работает,
     * 1,1 с», «Яндекс Диск — список есть, файлы не скачиваются», «Яндекс Диск — запрещено в этом регионе», «DHT — 12
     * узлов, ваша запись на месте», «DHT — 12 узлов, записи пока нет», «DHT — не отвечает в этой сети», «DHT — в
     * мобильной сети только по кнопке», «DHT — выключено», «… — не проверялось»; what was seen over 5 minutes ago says
     * how long ago.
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
            case MANUAL:
                return context.getString(R.string.friends_reach_manual, r.label);
            case UNCHECKED:
                return context.getString(R.string.friends_reach_unchecked, r.label);
            case PARTIAL:
                line = context.getString(R.string.friends_reach_partial, r.label);
                break;
            case FAILED:
                line = context.getString(dht ? R.string.friends_reach_dht_failed : R.string.friends_reach_failed,
                        r.label);
                break;
            default:
                // the Russian plural rules whatever the device's language (1 узел, 2–4 узла, 5–20 узлов, 21 узел)
                line = dht ? RussianResources.of(context).getQuantityString(R.plurals.friends_reach_dht, r.nodes,
                        r.label, r.nodes) : r.ms < 0 ? context.getString(R.string.friends_reach_answers, r.label)
                        : context.getString(r.kind == Friends.Reach.Kind.WINDOW ? R.string.friends_reach_window
                                : R.string.friends_reach_ok, r.label, seconds(r.ms));
                line = !dht || r.record < 0 ? line : line + ", " + context.getString(r.record > 0
                        ? R.string.friends_reach_record : R.string.friends_reach_no_record);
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
