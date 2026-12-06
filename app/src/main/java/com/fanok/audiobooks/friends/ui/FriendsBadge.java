package com.fanok.audiobooks.friends.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.TypedValue;
import androidx.annotation.NonNull;
import androidx.appcompat.graphics.drawable.DrawerArrowDrawable;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.util.RussianResources;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * The «Сеть друзей» badge (plan 8.7 §7.7): what waits for the user, requests and unread messages, counted in the
 * accent («9+» at most) with a spoken breakdown («2 заявки, 3 непрочитанных сообщения»); what is new in the feed
 * only a dot. The drawer shows the count or the dot, the side menu of a tablet or TV its text («Сеть друзей · 2»,
 * «Сеть друзей •»), and the phone's hamburger a dot ({@link Arrow}) while something waits.
 */
public final class FriendsBadge {

    public final int requests;
    public final int unread;
    /** Something new in the feed. */
    public final boolean news;

    FriendsBadge(int requests, int unread, boolean news) {
        this.requests = Math.max(0, requests);
        this.unread = Math.max(0, unread);
        this.news = news;
    }

    /** As the network is now. */
    @NonNull
    public static FriendsBadge now() {
        return new FriendsBadge(FriendsSection.requests(), Friends.unread(), Friends.fresh() > 0);
    }

    /** The count in the accent: "" for nothing waiting, else up to "9+". */
    @NonNull
    public String count() {
        return FriendsTexts.unread(requests + unread);
    }

    /** Only news: a dot, no count. */
    public boolean dot() {
        return requests + unread == 0 && news;
    }

    /** Something waits for an answer or a reading: the hamburger's dot. */
    public boolean waiting() {
        return requests + unread > 0;
    }

    /** The side menu's text: «Сеть друзей · 2», «Сеть друзей •» or the name alone. */
    @NonNull
    public String side(@NonNull Context context) {
        String name = context.getString(R.string.menu_friends);
        return !count().isEmpty() ? context.getString(R.string.friends_counted, name, count())
                : dot() ? context.getString(R.string.friends_badge_dot, name) : name;
    }

    /** What TalkBack says: «Сеть друзей: 2 заявки, 3 непрочитанных сообщения»; the name alone for nothing. */
    @NonNull
    public String description(@NonNull Context context) {
        return description(context, context.getString(R.string.menu_friends));
    }

    /** The same, said of {@code name} (a tab's) in place of the section's. */
    @NonNull
    String description(@NonNull Context context, @NonNull String name) {
        android.content.res.Resources ru = RussianResources.of(context);
        String parts = describe(n -> ru.getQuantityString(R.plurals.friends_badge_requests, n, n),
                n -> ru.getQuantityString(R.plurals.friends_badge_unread, n, n),
                context.getString(R.string.friends_badge_news));
        return parts.isEmpty() ? name : context.getString(R.string.friends_badge_desc, name, parts);
    }

    /** Pure: the breakdown from the plurals given, ", " between; news named only when nothing else is. */
    @NonNull
    String describe(@NonNull IntFunction<String> requestsText, @NonNull IntFunction<String> unreadText,
            @NonNull String newsText) {
        List<String> parts = new ArrayList<>();
        if (requests > 0) {
            parts.add(requestsText.apply(requests));
        }
        if (unread > 0) {
            parts.add(unreadText.apply(unread));
        }
        if (parts.isEmpty() && news) {
            parts.add(newsText);
        }
        return String.join(", ", parts);
    }

    /** The drawer's hamburger with a dot in the friends' accent at its top end while {@link #setDot} says so. */
    public static final class Arrow extends DrawerArrowDrawable {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float radius;
        private boolean dot;

        public Arrow(@NonNull Context context) {
            super(context);
            TypedValue accent = new TypedValue();
            paint.setColor(context.getTheme().resolveAttribute(R.attr.hrefColor, accent, true)
                    && accent.type >= TypedValue.TYPE_FIRST_COLOR_INT && accent.type <= TypedValue.TYPE_LAST_COLOR_INT
                    ? accent.data : 0xFFE53935);
            radius = 3.5f * context.getResources().getDisplayMetrics().density;
        }

        public void setDot(boolean on) {
            if (dot != on) {
                dot = on;
                invalidateSelf();
            }
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            super.draw(canvas);
            if (dot && getProgress() < 0.5f) { // the hamburger, not the arrow it turns into
                Rect b = getBounds();
                boolean rtl = getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_RTL;
                float x = rtl ? b.left + radius : b.right - radius;
                canvas.drawCircle(x, b.top + radius, radius, paint);
            }
        }
    }
}
