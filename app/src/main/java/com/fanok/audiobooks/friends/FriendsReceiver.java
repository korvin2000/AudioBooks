package com.fanok.audiobooks.friends;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.core.app.RemoteInput;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The buttons of the friends' notifications ({@link Alerts}): «Принять», «Отклонить», «Прочитано» and the reply typed
 * in the shade. Explicit and not exported. The state is checked again and the action written through the module's
 * thread (durable before any network); then one round tells the store, the process kept alive for it ({@code goAsync},
 * 8 s at most: a user's action, not a background wake-up), and the notification is drawn anew from the database.
 */
public final class FriendsReceiver extends BroadcastReceiver {

    /** The most a cold process is kept for the round after an action. */
    private static final long KEEP_MS = 8_000;

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        String id = intent.getStringExtra(Alerts.EXTRA_PEER);
        if (action == null || id == null || id.isEmpty()) {
            return;
        }
        String text = "";
        if (Alerts.ACTION_REPLY.equals(action)) {
            Bundle input = RemoteInput.getResultsFromIntent(intent);
            CharSequence typed = input == null ? null : input.getCharSequence(Alerts.KEY_REPLY);
            text = typed == null ? "" : typed.toString().trim();
        }
        PendingResult result = goAsync();
        AtomicBoolean finished = new AtomicBoolean();
        Handler main = new Handler(Looper.getMainLooper());
        Runnable finish = () -> {
            if (finished.compareAndSet(false, true)) {
                main.removeCallbacksAndMessages(null);
                result.finish();
            }
        };
        main.postDelayed(finish, KEEP_MS);
        // «Прочитано» and a reply read only what the notification showed: a message that came since stays unread
        Friends.fromNotification(action, id, text, intent.getLongExtra(Alerts.EXTRA_UPTO, 0), finish);
    }
}
