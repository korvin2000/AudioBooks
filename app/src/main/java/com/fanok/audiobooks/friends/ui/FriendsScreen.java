package com.fanok.audiobooks.friends.ui;

import android.os.Handler;
import android.os.Looper;
import androidx.fragment.app.Fragment;
import com.fanok.audiobooks.activity.MainActivity;
import com.fanok.audiobooks.friends.Friends;

/**
 * A screen of «Сеть друзей»: drawn from the network's snapshot while it is started, again on every change and once a
 * minute (the "5 мин назад" texts); while any is started, the network knows the section is on screen. A screen pushed
 * over the section ({@link #pushed}) turns the toolbar's icon into a back arrow while it shows.
 */
abstract class FriendsScreen extends Fragment {

    private static final long MINUTE_MS = 60_000;
    /** The section's screens started (main thread): two meet while one sub-section replaces another. */
    private static int started;
    /** Those of them pushed over the section: two meet while a chat opens over a friend's screen. */
    private static int pushedStarted;
    private static long shownSince;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable changed = this::changed;
    private final Runnable minute = new Runnable() {
        @Override
        public void run() {
            changed();
            handler.postDelayed(this, MINUTE_MS);
        }
    };

    /** When the section came on screen (epoch ms): its first round is under way for a while. */
    static long shownSince() {
        return shownSince;
    }

    /** Draws the screen from {@link Friends}' getters; called with the view there. */
    abstract void render();

    /** A screen over the section (a friend, a chat, «Добавить друга»): Back and the toolbar's arrow leave it. */
    boolean pushed() {
        return false;
    }

    /** Draws the screen again in {@code ms}, if it is still started. */
    void renderIn(long ms) {
        handler.postDelayed(changed, ms);
    }

    private void changed() {
        if (getView() != null) {
            render();
            FriendsSection.counters(this); // the tabs' texts, when this screen has them
            FriendsSection.befriended(this);
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        if (started++ == 0) {
            shownSince = System.currentTimeMillis();
            Friends.setVisible(true);
        }
        if (pushed() && pushedStarted++ == 0) {
            upArrow(true);
        }
        Friends.addListener(changed);
        handler.postDelayed(minute, MINUTE_MS);
        changed();
    }

    @Override
    public void onResume() {
        super.onResume();
        FriendsSection.highlight(this);
    }

    @Override
    public void onDestroyView() {
        FriendsSection.uninstall(this); // the tabs, when this screen still has them
        super.onDestroyView();
    }

    @Override
    public void onStop() {
        Friends.removeListener(changed);
        handler.removeCallbacksAndMessages(null);
        if (pushed() && --pushedStarted == 0) {
            upArrow(false);
        }
        if (--started == 0) {
            Friends.setVisible(false);
            FriendsSection.left();
        }
        super.onStop();
    }

    private void upArrow(boolean up) {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).setUpArrow(up);
        }
    }
}
