package com.fanok.audiobooks.activity;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.util.Consumer;

import com.bumptech.glide.Glide;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.Url;
import com.fanok.audiobooks.fragment.SourceTexts;
import com.fanok.audiobooks.search.BookAvailability;
import com.fanok.audiobooks.search.BookAvailability.State;
import com.fanok.audiobooks.search.SearchGrouper;
import com.fanok.audiobooks.search.SearchGrouper.Narration;
import com.fanok.audiobooks.search.SearchGrouper.Offer;
import com.fanok.audiobooks.search.SourceInfo;
import com.fanok.audiobooks.util.RussianResources;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.Disposable;
import io.reactivex.disposables.Disposables;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The recordings of one work, numbered, each with the sites that carry it; a site opens its card, at any moment. While
 * it is open the sites are asked whether the book still plays there ({@link BookAvailability}): each row tells its
 * answer as it comes, those where it does not go below the others ({@link BookAvailability.Board}). «Проверить снова»
 * asks all of them once more.
 */
final class NarrationsDialog {

    private static final String TAG = "NarrationsDialog";
    /** Fill of a recording's number in the accent colour, faint enough for the text in every theme (22 %). */
    private static final int FILL_ALPHA = 56;
    /** A touch this soon after the rows moved was meant for the row that stood there. */
    private static final long MOVED_MS = 400;

    private final Activity activity;
    private final BookAvailability.Board board;
    private final Map<Object, View> views = new HashMap<>();
    /** The cards from the top down, as laid out. */
    private List<Offer> order = new ArrayList<>();
    private final LinearLayout list;
    private final TextView summary;
    private final AlertDialog dialog;
    private final int accent;
    private final int muted;
    private long movedAt;
    private Disposable checking = Disposables.disposed();

    NarrationsDialog(@NonNull Activity activity, @Nullable String title, @NonNull List<Narration> narrations,
            @NonNull Consumer<String> open) {
        this.activity = activity;
        board = new BookAvailability.Board(narrations);
        accent = color(R.attr.hrefColor);
        muted = color(R.attr.subTextColor);
        LayoutInflater inflater = activity.getLayoutInflater();
        View head = inflater.inflate(R.layout.search_narrations_title, null);
        ((TextView) head.findViewById(R.id.narrationsTitle)).setText(
                title == null ? activity.getString(R.string.search_narrations_title) : title);
        int sites = SearchGrouper.sites(board.offers);
        ((TextView) head.findViewById(R.id.narrationsSubtitle)).setText(
                plural(R.plurals.search_narrations, narrations.size()) + " " + plural(R.plurals.search_on_sites, sites));
        summary = head.findViewById(R.id.narrationsState);
        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, 0, dp(8));
        for (Narration n : narrations) {
            views.put(n, inflater.inflate(R.layout.search_narration_header, list, false));
            for (Offer o : n.offers) {
                View row = siteRow(inflater, o);
                row.setOnClickListener(v -> {
                    if (SystemClock.uptimeMillis() - movedAt >= MOVED_MS) {
                        dismiss();
                        open.accept(o.url());
                    }
                });
                views.put(o, row);
            }
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);
        dialog = new MaterialAlertDialogBuilder(activity)
                .setCustomTitle(head)
                .setView(scroll)
                .setNeutralButton(R.string.availability_again, null)
                .setNegativeButton(R.string.close, null)
                .setOnDismissListener(d -> checking.dispose())
                .create();
    }

    void show() {
        check(false);
        arrange();
        movedAt = 0; // the first layout moved nothing
        dialog.show();
        // set here, not in the builder: a press leaves the list open
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> check(true));
    }

    /** Closes the list, which ends its check. */
    void dismiss() {
        dialog.dismiss();
    }

    boolean isShowing() {
        return dialog.isShowing();
    }

    /** A card of the work, by which the list is found again. */
    String url() {
        return board.offers.get(0).url();
    }

    /** Asks the sites not known yet, {@code again} all of them; offline nothing is asked and the rows say nothing. */
    private void check(boolean again) {
        if (!checking.isDisposed()) {
            return;
        }
        if (Consts.isOffline(activity)) {
            if (again) {
                Toast.makeText(activity, R.string.availability_offline, Toast.LENGTH_SHORT).show();
            }
            return;
        }
        List<Offer> asked = board.start(again);
        for (Offer o : board.offers) {
            showState(o);
        }
        showSummary();
        checking = BookAvailability.check(asked)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(checked -> {
                    board.put(checked);
                    for (Offer o : board.offers) {
                        showState(o);
                    }
                    showSummary();
                    arrange();
                }, e -> Log.e(TAG, "check", e));
    }

    /** Lays the rows out in the board's order, unless they stand so; a TV remote's focus stays on its row. */
    private void arrange() {
        List<Narration> recordings = board.narrations();
        List<Offer> now = new ArrayList<>();
        for (Narration n : recordings) {
            now.addAll(board.offers(n));
        }
        if (now.equals(order)) {
            return;
        }
        order = now;
        movedAt = SystemClock.uptimeMillis();
        View focused = list.getFocusedChild();
        list.removeAllViews();
        for (int i = 0; i < recordings.size(); i++) {
            Narration n = recordings.get(i);
            if (i > 0) {
                list.addView(divider(dp(24))); // a full line parts the recordings, a short one the sites of one
            }
            View header = views.get(n);
            bindHeader(header, n, i + 1);
            list.addView(header);
            boolean first = true;
            for (Offer o : board.offers(n)) {
                if (!first) {
                    list.addView(divider(dp(64))); // under the site names, past the icons
                }
                first = false;
                list.addView(views.get(o));
            }
        }
        if (focused != null) {
            focused.requestFocus();
        }
    }

    /** A recording: its number, reader, and what is known of it. */
    private void bindHeader(View header, Narration n, int number) {
        TextView badgeText = header.findViewById(R.id.narrationNumber);
        badgeText.setText(String.valueOf(number));
        badgeText.setTextColor(accent);
        GradientDrawable badge = new GradientDrawable();
        badge.setShape(GradientDrawable.OVAL);
        badge.setColor(ColorUtils.setAlphaComponent(accent, FILL_ALPHA));
        badgeText.setBackground(badge);
        String reader = n.best.book.getArtist();
        reader = reader == null || reader.trim().isEmpty() ? activity.getString(R.string.search_reader_unknown)
                : reader.trim();
        ((TextView) header.findViewById(R.id.narrationReader)).setText(reader);
        List<String> facts = new ArrayList<>();
        String time = timeOf(n.offers);
        if (!time.isEmpty()) {
            facts.add(time);
        }
        if (!n.edition.isEmpty()) {
            facts.add(n.edition);
        }
        if (n.sites() > 1) {
            facts.add(plural(R.plurals.search_sites, n.sites()));
        }
        TextView factsLine = header.findViewById(R.id.narrationFacts);
        factsLine.setText(TextUtils.join(" · ", facts));
        factsLine.setVisibility(facts.isEmpty() ? View.GONE : View.VISIBLE);
        header.setContentDescription(activity.getString(R.string.search_narration_spoken, number, reader)
                + (facts.isEmpty() ? "" : ", " + TextUtils.join(", ", facts)));
    }

    /** A site of a recording: its icon (its letter until the icon is drawn), name and the card's own length. */
    private View siteRow(LayoutInflater inflater, Offer o) {
        View row = inflater.inflate(R.layout.search_narration_site, list, false);
        String name = o.source != null ? o.source.title : Url.hostOf(o.url());
        TextView letter = row.findViewById(R.id.siteLetter);
        letter.setText(o.source != null ? SourceTexts.letter(o.source) : "");
        letter.setBackground(SourceTexts.rounded(accent, dp(7)));
        ImageView icon = row.findViewById(R.id.siteIcon);
        if (o.source != null) {
            Glide.with(icon).load(SourceInfo.uri(o.source, SourceInfo.ICON)).into(icon);
        }
        ((TextView) row.findViewById(R.id.siteName)).setText(name);
        String time = Consts.formatTimeDisplay(o.book.getTime());
        TextView length = row.findViewById(R.id.siteTime);
        length.setText(time);
        length.setVisibility(time.isEmpty() ? View.GONE : View.VISIBLE);
        row.setTag(time.isEmpty() ? name : name + ", " + time);
        row.setContentDescription((String) row.getTag());
        return row;
    }

    /** What the site answered, under its name: the chapters it plays, or why it does not. */
    private void showState(Offer o) {
        BookAvailability.Result r = board.of(o);
        View row = views.get(o);
        if (r == null || r == row.getTag(R.id.siteState)) {
            return;
        }
        row.setTag(R.id.siteState, r);
        boolean available = r.state == State.AVAILABLE;
        String text = available ? plural(R.plurals.download_chapters_count, r.chapters)
                : activity.getString(r.state == State.CHECKING ? R.string.sources_checking : r.why);
        Drawable mark = available ? AppCompatResources.getDrawable(activity, R.drawable.ic_check) : null;
        if (mark != null) {
            mark = mark.mutate();
            mark.setTint(accent);
            mark.setBounds(0, 0, dp(16), dp(16));
        }
        TextView line = row.findViewById(R.id.siteState);
        line.setText(text);
        line.setTextColor(available ? accent : muted);
        line.setCompoundDrawablesRelative(mark, null, null, null);
        line.setVisibility(View.VISIBLE);
        row.setAlpha(r.state == State.UNAVAILABLE ? 0.5f : 1f);
        row.setContentDescription(row.getTag() + ", " + text);
    }

    private void showSummary() {
        Map<State, Integer> sites = board.sites();
        int all = SearchGrouper.sites(board.offers);
        int left = sites.get(State.CHECKING);
        int available = sites.get(State.AVAILABLE);
        int unknown = sites.get(State.UNKNOWN);
        // the outcome is spoken, not each step to it
        summary.setAccessibilityLiveRegion(left > 0 ? View.ACCESSIBILITY_LIVE_REGION_NONE
                : View.ACCESSIBILITY_LIVE_REGION_POLITE);
        summary.setText(left > 0 ? activity.getString(R.string.availability_checking, all - left, all)
                : available > 0 ? activity.getString(R.string.availability_sites, available, all)
                : unknown > 0 ? activity.getString(R.string.availability_none_known, unknown)
                : activity.getString(R.string.availability_none));
        summary.setTextColor(left == 0 && available > 0 ? accent : muted);
        summary.setVisibility(View.VISIBLE);
    }

    /** The first known length of {@code offers} (the best card first); empty when none says. */
    private static String timeOf(List<Offer> offers) {
        for (Offer o : offers) {
            String time = Consts.formatTimeDisplay(o.book.getTime());
            if (!time.isEmpty()) {
                return time;
            }
        }
        return "";
    }

    /** A 1dp line from {@code start} to 24dp before the end. */
    private View divider(int start) {
        View line = new View(activity);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(1)));
        lp.setMarginStart(start);
        lp.setMarginEnd(dp(24));
        line.setLayoutParams(lp);
        line.setBackgroundColor(ColorUtils.setAlphaComponent(muted, 64));
        return line;
    }

    private String plural(int id, int n) {
        Resources res = RussianResources.of(activity);
        return res.getQuantityString(id, n, n);
    }

    private int dp(int dp) {
        return Math.round(dp * activity.getResources().getDisplayMetrics().density);
    }

    private int color(int attr) {
        TypedValue value = new TypedValue();
        activity.getTheme().resolveAttribute(attr, value, true);
        return value.resourceId != 0 ? ContextCompat.getColor(activity, value.resourceId) : value.data;
    }
}
