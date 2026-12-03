package com.fanok.audiobooks.friends.ui;

import android.os.SystemClock;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.friends.Friends;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Asks the network for the cards a list shows without yet: of the rows on screen and about a screen ahead, at most
 * four times a second however it scrolls or redraws, each card at most once a minute. The rows come back through the
 * facade's listener.
 */
final class CardWindow extends RecyclerView.OnScrollListener {

    /** The ref of the row at an adapter position still without its card; null for any other row. */
    interface Refs {
        @Nullable
        String waiting(int position);
    }

    private static final long EVERY_MS = 250, AGAIN_MS = 60_000;

    private final RecyclerView list;
    private final Refs refs;
    private final Map<String, Long> asked = new HashMap<>();
    private final Runnable ask = this::ask;
    private boolean posted;

    CardWindow(@NonNull RecyclerView list, @NonNull Refs refs) {
        this.list = list;
        this.refs = refs;
        list.addOnScrollListener(this);
    }

    /** The list's view goes: no more looks at it. */
    void stop() {
        list.removeOnScrollListener(this);
        list.removeCallbacks(ask);
        posted = false;
    }

    /** Scrolled, or laid out anew (RecyclerView says so with no movement). */
    @Override
    public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
        schedule();
    }

    /** Looks at the window a moment later: the scrolls and redraws meanwhile wait for that one look. */
    void schedule() {
        if (!posted) {
            posted = true;
            list.postDelayed(ask, EVERY_MS);
        }
    }

    private void ask() {
        posted = false;
        RecyclerView.LayoutManager manager = list.getLayoutManager();
        if (!(manager instanceof LinearLayoutManager)) {
            return;
        }
        int first = ((LinearLayoutManager) manager).findFirstVisibleItemPosition();
        int last = ((LinearLayoutManager) manager).findLastVisibleItemPosition();
        if (first < 0) {
            return; // not laid out yet: the layout calls back
        }
        long now = SystemClock.elapsedRealtime();
        List<String> wanted = new ArrayList<>();
        for (int i = first; i <= last + (last - first + 1); i++) {
            String ref = refs.waiting(i);
            Long at = ref == null ? null : asked.get(ref);
            if (ref != null && (at == null || now - at >= AGAIN_MS)) {
                asked.put(ref, now);
                wanted.add(ref);
            }
        }
        if (!wanted.isEmpty()) {
            Friends.resolve(wanted);
        }
    }
}
