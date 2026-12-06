package com.fanok.audiobooks.activity;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.presenter.SleepTimerPresenter;
import com.fanok.audiobooks.service.MediaPlayerService;
import java.util.Date;

/**
 * The sleep timer on a TV, in place of SleepTimerActivity, whose modes and options are a phone's: one countdown,
 * «[−] 30 мин [+]», 5 minutes a press, as the speed dialog is there. Off, minus and plus set the time and «Запустить»
 * starts it; running, it shows the time left and minus and plus move it at once. «Сброс» (bottom left) turns it off.
 * No button closes it: the remote's Back does.
 */
final class SleepTimerDialog {

    private static final int STEP = 5;
    private static final long STEP_MS = STEP * 60_000L;
    private static final int DEFAULT = 30;
    private static final int MAX = 23 * 60 + 55;
    /**
     * After a press, the service's states sent before it heard the press are not the timer's any more (a finish is
     * told by the shared flag instead: the service clears it before it sends one).
     */
    private static final long QUIET_MS = 1500;

    private final Context context;
    private final SharedPreferences prefs;
    private final TextView value;
    private final TextView caption;
    private final View up;
    private Button startButton;
    /** Off: the countdown to start. Running: the time left, rounded up. */
    private int minutes;
    private boolean running;
    /** Running: the time left as the service last told it, or set by a press; -1 until the service told it. */
    private long remainingMs = -1;
    private long quietUntil;

    private SleepTimerDialog(@NonNull Context context, @NonNull View content) {
        this.context = context;
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        value = content.findViewById(R.id.stepValue);
        caption = content.findViewById(R.id.stepCaption);
        caption.setVisibility(View.VISIBLE);
        up = content.findViewById(R.id.stepUp);
        View down = content.findViewById(R.id.stepDown);
        up.setContentDescription(context.getString(R.string.sleep_timer_longer));
        down.setContentDescription(context.getString(R.string.sleep_timer_shorter));
        up.setOnClickListener(v -> step(1));
        down.setOnClickListener(v -> step(-1));
        running = SleepTimerPresenter.isTimerStarted();
        minutes = Math.max(STEP, Math.min(MAX, SleepTimerPresenter.lastMinutes(prefs) / STEP * STEP));
    }

    /** Shows the timer; the screen dismisses it when it stops (its receiver goes with it). */
    @NonNull
    static AlertDialog show(@NonNull Context context) {
        View content = LayoutInflater.from(context).inflate(R.layout.dialog_stepper, null);
        SleepTimerDialog timer = new SleepTimerDialog(context, content);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                // just after a press only the state it set counts: one sent before the service heard it does not
                boolean quiet = SystemClock.elapsedRealtime() < timer.quietUntil;
                long time = intent.getLongExtra("time", 0);
                if (SleepTimerActivity.bradcast_FinishTimer.equals(intent.getAction())) {
                    // the service turned it off first; a finish of a timer reset here and started again since is old
                    if (!SleepTimerPresenter.isTimerStarted()) {
                        timer.off(false);
                    }
                } else if (SleepTimerPresenter.isTimerStarted() // a tick sent before a reset comes after it
                        && (!quiet || Math.abs(time - timer.remainingMs) < 30_000)) {
                    timer.onState(time, intent.getLongExtra("endAt", 0), intent.getBooleanExtra("paused", false));
                }
            }
        };
        IntentFilter filter = new IntentFilter(SleepTimerActivity.bradcast_UpdateTimer);
        filter.addAction(SleepTimerActivity.bradcast_FinishTimer);
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setIcon(R.drawable.ic_timer)
                .setTitle(R.string.sleep_timer)
                .setView(content)
                .setPositiveButton(R.string.sleep_timer_start, null)
                .setNeutralButton(R.string.sleep_timer_reset, null)
                .setOnDismissListener(d -> context.unregisterReceiver(receiver))
                .create();
        dialog.setOnShowListener(d -> {
            // the buttons act and the dialog stays: Back closes it
            timer.startButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            timer.startButton.setOnClickListener(v -> timer.start());
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> timer.off(true));
            timer.bind();
            if (timer.running) {
                timer.send(new Intent(SleepTimerActivity.Broadcast_UPDATE_TIMER_START)); // the service tells the rest
            }
        });
        dialog.show();
        return dialog;
    }

    /**
     * Minus or plus: off, the countdown to start moves by 5 minutes; running, the time left does, and the timer counts
     * from it at once. Minus never lengthens it, nor takes it under a minute.
     */
    private void step(int direction) {
        if (!running) {
            minutes = Math.max(STEP, Math.min(MAX, minutes + direction * STEP));
            bind();
            return;
        }
        long next = remainingMs + direction * STEP_MS;
        if (remainingMs < 0 || next < 60_000L || next > MAX * 60_000L) {
            return; // the time left is not known yet, or would leave the range
        }
        remainingMs = next;
        minutes = (int) ((next + 59_999) / 60_000);
        quietUntil = SystemClock.elapsedRealtime() + QUIET_MS;
        // to the millisecond, and the last duration set stays the one to start with next time
        send(SleepTimerPresenter.quickStart(prefs).putExtra("time", next));
        bind();
    }

    private void start() {
        if (!MediaPlayerService.isRunning() || MediaPlayerService.currentBookUrl() == null) {
            Toast.makeText(context, R.string.sleep_timer_no_playback, Toast.LENGTH_LONG).show();
            return;
        }
        running = true;
        remainingMs = minutes * 60_000L;
        quietUntil = SystemClock.elapsedRealtime() + QUIET_MS;
        SleepTimerPresenter.setTimerStarted(true);
        send(SleepTimerPresenter.countdown(prefs, minutes));
        caption.setText(null); // the service's reply says when it stops, or that it waits for the book to play
        bind();
        up.requestFocus(); // «Запустить» goes away under the remote's focus
    }

    /** The timer ended ({@code reset} false) or «Сброс» turned it off: back to 30 minutes. */
    private void off(boolean reset) {
        if (reset && running) {
            SleepTimerPresenter.setTimerStarted(false);
            send(new Intent(SleepTimerPresenter.Broadcast_SleepTimer).putExtra("start", false));
        }
        running = false;
        remainingMs = -1;
        minutes = DEFAULT;
        bind();
    }

    /** The service's state of a running timer: the minutes left, rounded up, and when it stops. */
    private void onState(long remainingMs, long endAt, boolean paused) {
        running = true;
        if (remainingMs > 0) {
            this.remainingMs = remainingMs;
            minutes = (int) Math.max(1, (remainingMs + 59_999) / 60_000);
        }
        caption.setText(paused ? context.getString(R.string.sleep_timer_paused) : endAt > 0
                ? context.getString(R.string.sleep_timer_stops_at, DateFormat.getTimeFormat(context).format(new Date(endAt)))
                : null);
        bind();
    }

    private void bind() {
        value.setText(running && remainingMs < 0 ? "…" : context.getString(R.string.sleep_timer_duration_m, minutes));
        if (!running) {
            caption.setText(R.string.sleep_timer_off_toast);
        }
        if (startButton != null) {
            startButton.setVisibility(running ? View.GONE : View.VISIBLE);
        }
    }

    private void send(@NonNull Intent intent) {
        context.sendBroadcast(intent.setPackage(context.getPackageName()));
    }
}
