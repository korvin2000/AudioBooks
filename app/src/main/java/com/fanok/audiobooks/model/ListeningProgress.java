package com.fanok.audiobooks.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.pojo.AudioListPOJO;
import java.util.List;

/**
 * How much of a book was listened to: the ring on its card (BooksListAddapter) and the history's status
 * (HistoryFilter) come from this one calculation.
 */
public final class ListeningProgress {

    /**
     * Under this many seconds of the book left, its last percent counts as listened: the sites' chapter lengths and
     * the player's positions differ by seconds, so a book played to its end would otherwise stay at 99%.
     */
    static final int END_SLACK_SECONDS = 60;

    /**
     * The book was never played, only its page opened (no position, or the very start of its first chapter, which
     * the player once recorded for a book it only loaded): no ring, and in the history it is among «Просмотренные»,
     * not the books listened to.
     */
    public static final int NOT_STARTED = -2;

    private ListeningProgress() {
    }

    /**
     * The percent listened: the chapters before {@code lastChapter} plus {@code seconds} into it, out of all of them.
     * A chapter of unknown length (0: the site gives none and the player has not played it yet) counts as long as
     * the known ones on average, and the chapter being listened to as at least {@code seconds}.
     * {@link #NOT_STARTED} when no chapter was played ({@code lastChapter} null, or the first chapter at 0); -1 (no
     * ring) when there are no chapters or {@code lastChapter} is not among them (renamed or reloaded chapters); 0 when
     * the chapter has no title or no chapter's length is known; 100 when under {@link #END_SLACK_SECONDS} are left.
     */
    public static int percent(@NonNull List<AudioListPOJO> chapters, @Nullable String lastChapter, int seconds) {
        if (lastChapter == null) {
            return NOT_STARTED;
        }
        if (chapters.isEmpty()) {
            return -1;
        }
        if (lastChapter.isEmpty()) {
            return 0;
        }
        if (seconds == 0 && lastChapter.equals(chapters.get(0).getAudioName())) {
            return NOT_STARTED;
        }
        int known = 0;
        long knownTotal = 0;
        for (AudioListPOJO chapter : chapters) {
            if (chapter.getTime() > 0) {
                known++;
                knownTotal += chapter.getTime();
            }
        }
        long unknownLength = known > 0 ? knownTotal / known : 0;
        long current = 0;
        long total = 0;
        boolean found = false;
        for (AudioListPOJO chapter : chapters) {
            long length = chapter.getTime() > 0 ? chapter.getTime() : unknownLength;
            if (!found) {
                if (lastChapter.equals(chapter.getAudioName())) {
                    found = true;
                    length = Math.max(length, seconds);
                    current += seconds;
                } else {
                    current += length;
                }
            }
            total += length;
        }
        if (!found) {
            return -1;
        }
        if (known == 0 || total == 0) {
            return 0;
        }
        long left = total - current;
        if (seconds > 0 && left <= END_SLACK_SECONDS && left * 100 < total) {
            return 100;
        }
        return (int) (current * 100 / total);
    }

    /** The percent of the book {@code url} from its stored chapters and position; reads the database. */
    public static int of(@NonNull AudioListDBModel chapters, @NonNull AudioDBModel position, @NonNull String url) {
        return !position.isset(url) ? NOT_STARTED
                : percent(chapters.get(url), position.getName(url), position.getTime(url));
    }

    /**
     * Marks the book {@code url} listened to («Отметить прослушанной»): its position goes to the end of its last
     * chapter, in one write, so it counts as 100% until it is played again. False when that cannot be told: no
     * chapters stored, no chapter's length known, or the last chapter's title is not its own (the place is a title).
     * Reads and writes the database.
     */
    public static boolean markListened(@NonNull AudioListDBModel chapters, @NonNull AudioDBModel position,
            @NonNull String url) {
        List<AudioListPOJO> list = chapters.get(url);
        if (list.isEmpty()) {
            return false;
        }
        int known = 0;
        long knownTotal = 0;
        for (AudioListPOJO chapter : list) {
            if (chapter.getTime() > 0) {
                known++;
                knownTotal += chapter.getTime();
            }
        }
        AudioListPOJO last = list.get(list.size() - 1);
        String name = last.getAudioName();
        int end = last.getTime() > 0 ? last.getTime() : known > 0 ? (int) (knownTotal / known) : 0;
        if (end <= 0 || name == null || name.isEmpty()) {
            return false;
        }
        for (int i = 0; i < list.size() - 1; i++) {
            if (name.equals(list.get(i).getAudioName())) {
                return false; // percent() would take the earlier chapter of that title
            }
        }
        position.add(url, name, end);
        return true;
    }
}
