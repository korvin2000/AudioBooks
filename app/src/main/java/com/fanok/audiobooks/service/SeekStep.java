package com.fanok.audiobooks.service;

import android.content.Context;
import android.widget.ImageView;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;
import com.fanok.audiobooks.R;

/**
 * A step of rewind/forward, its setting and the icons that show it. {@link #SINGLE}, the "seek_step" setting (10,
 * 20, 30 or 45 s; 30 by default), is the step of a single button each way: the notification and the headset and car
 * keys seek by it too. {@link #SHORT} and {@link #LONG} are the steps of a pair of buttons each way.
 */
public final class SeekStep {

    public static final String PREF = "seek_step";

    public static final SeekStep SINGLE = new SeekStep(PREF, new int[] {10, 20, 30, 45}, 2,
            new int[] {R.drawable.ic_rewind_10, R.drawable.ic_rewind_20, R.drawable.ic_rewind_30,
                    R.drawable.ic_rewind_45},
            new int[] {R.drawable.ic_fast_forward_10, R.drawable.ic_fast_forward_20, R.drawable.ic_fast_forward_30,
                    R.drawable.ic_fast_forward_45});

    public static final SeekStep SHORT = new SeekStep("seek_step_short", new int[] {5, 10, 15, 20}, 1,
            new int[] {R.drawable.ic_rewind_5, R.drawable.ic_rewind_10, R.drawable.ic_rewind_15,
                    R.drawable.ic_rewind_20},
            new int[] {R.drawable.ic_fast_forward_5, R.drawable.ic_fast_forward_10, R.drawable.ic_fast_forward_15,
                    R.drawable.ic_fast_forward_20});

    public static final SeekStep LONG = new SeekStep("seek_step_long", new int[] {30, 45, 60, 90}, 2,
            new int[] {R.drawable.ic_rewind_30, R.drawable.ic_rewind_45, R.drawable.ic_rewind_60,
                    R.drawable.ic_rewind_90},
            new int[] {R.drawable.ic_fast_forward_30, R.drawable.ic_fast_forward_45, R.drawable.ic_fast_forward_60,
                    R.drawable.ic_fast_forward_90});

    /** The notification's icons, of the {@link #SINGLE} step. */
    private static final int[] NOTIFICATION_REWIND = {R.drawable.ic_notification_rewind_10,
            R.drawable.ic_notification_rewind_20, R.drawable.ic_notification_rewind_30,
            R.drawable.ic_notification_rewind_45};
    private static final int[] NOTIFICATION_FORWARD = {R.drawable.ic_notification_fast_forward_10,
            R.drawable.ic_notification_fast_forward_20, R.drawable.ic_notification_fast_forward_30,
            R.drawable.ic_notification_fast_forward_45};

    private final String key;
    private final int[] values;
    private final int defaultIndex;
    private final int[] rewind;
    private final int[] forward;

    private SeekStep(String key, int[] values, int defaultIndex, int[] rewind, int[] forward) {
        this.key = key;
        this.values = values;
        this.defaultIndex = defaultIndex;
        this.rewind = rewind;
        this.forward = forward;
    }

    /** The position of the setting in {@link #values}; anything unknown is the default. */
    private int index(@NonNull Context context) {
        String value = PreferenceManager.getDefaultSharedPreferences(context).getString(key, null);
        for (int i = 0; i < values.length; i++) {
            if (String.valueOf(values[i]).equals(value)) {
                return i;
            }
        }
        return defaultIndex;
    }

    public long millis(@NonNull Context context) {
        return values[index(context)] * 1000L;
    }

    @DrawableRes
    public int icon(@NonNull Context context, boolean forward) {
        return (forward ? this.forward : rewind)[index(context)];
    }

    @NonNull
    public String label(@NonNull Context context, boolean forward) {
        return context.getString(forward ? R.string.seek_forward_n : R.string.seek_back_n, values[index(context)]);
    }

    /** Shows the step on a rewind/forward button: its icon and, for a screen reader, its length. */
    public void show(@NonNull ImageView button, boolean forward) {
        button.setImageResource(icon(button.getContext(), forward));
        button.setContentDescription(label(button.getContext(), forward));
    }

    @DrawableRes
    public static int notificationIcon(@NonNull Context context, boolean forward) {
        return (forward ? NOTIFICATION_FORWARD : NOTIFICATION_REWIND)[SINGLE.index(context)];
    }
}
