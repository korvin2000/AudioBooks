package com.fanok.audiobooks.friends.ui;

import android.content.Context;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;
import com.fanok.audiobooks.activity.MainActivity;
import com.fanok.audiobooks.databinding.FriendsNotifyCardBinding;
import com.fanok.audiobooks.friends.Alerts;
import com.fanok.audiobooks.friends.Friends;

/**
 * The inline card «Включите уведомления, чтобы узнавать о заявках и сообщениях» (friends_notify_card): no dialog at
 * start, it shows in the section once a first request or message came while notifications do not reach the user.
 * «Включить» puts the system's question while it may be put, else opens the settings (MainActivity); «Не сейчас»
 * puts the card away for a week.
 */
final class NotifyCard {

    private static final String LATER = "friends_notify_later";
    private static final long LATER_MS = 7 * 24 * 3600_000L;

    private NotifyCard() {
    }

    /** Shows or hides {@code card} on {@code owner}'s screen; {@code redraw} draws the screen again after an answer. */
    static void bind(@NonNull Fragment owner, @NonNull FriendsNotifyCardBinding card, @NonNull Runnable redraw) {
        MainActivity activity = owner.getActivity() instanceof MainActivity ? (MainActivity) owner.getActivity() : null;
        boolean show = activity != null && wanted() && !later(activity)
                && activity.notificationState() != Alerts.Permission.GRANTED;
        card.getRoot().setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) {
            return;
        }
        card.notifyEnable.setOnClickListener(v -> activity.enableNotifications(redraw));
        card.notifyLater.setOnClickListener(v -> {
            PreferenceManager.getDefaultSharedPreferences(v.getContext()).edit()
                    .putLong(LATER, System.currentTimeMillis()).apply();
            redraw.run();
        });
    }

    /** A request or a message of a friend's came: notifications are worth having. */
    private static boolean wanted() {
        if (FriendsSection.requests() > 0 || Friends.unread() > 0) {
            return true;
        }
        for (Friends.Person p : Friends.people()) {
            Friends.Message last = p.relation == Friends.Relation.FRIEND ? Friends.dialog(p.id).last : null;
            if (last != null && !last.mine) {
                return true;
            }
        }
        return false;
    }

    private static boolean later(@NonNull Context context) {
        long at = PreferenceManager.getDefaultSharedPreferences(context).getLong(LATER, 0);
        long now = System.currentTimeMillis();
        return at != 0 && now - at < LATER_MS && now >= at;
    }
}
