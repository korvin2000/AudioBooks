package com.fanok.audiobooks.friends.ui;

import com.fanok.audiobooks.diagnostics.Diag;
import com.fanok.audiobooks.diagnostics.FriendAction;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.BookMarks;
import com.fanok.audiobooks.adapter.BooksListAddapter;
import com.fanok.audiobooks.adapter.ListFocus;
import com.fanok.audiobooks.databinding.FriendsListBinding;
import com.fanok.audiobooks.friends.Friends;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.snackbar.Snackbar;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Сеть друзей → Лента: what the friends started, listen to, listened to, finished and added to their favourites,
 * newest first: the app's own book rows, under each title who and what ("Алиса · слушает, 37 % · как у вас"), and the
 * app's people rows for an author or a narrator they added, all in one list ({@link MixedRows}). A book or a person
 * several friends have is one row, the newest one's line with "и ещё N"; a card on its way is a quiet row
 * («Загружается…») until it comes. A tap opens the book or finds the person's books. A long press on a book (a TV
 * remote's menu key, TalkBack's «Действия») offers a reaction to it: with several friends in the row, first whose
 * book it is, then the emoji; and the friends' screens. Shown, the feed is seen.
 */
public final class FeedFragment extends FriendsScreen {

    @Nullable
    private FriendsListBinding binding;
    @Nullable
    private BooksListAddapter books;
    @Nullable
    private MixedRows rows;
    @Nullable
    private CardWindow window;
    @Nullable
    private BottomSheetDialog sheet;
    private final ActivityResultLauncher<Intent> search = FriendsSection.search(this);
    /** The friends' items behind each book row, by the row's key, the newest first. */
    private final Map<String, List<Friends.Event>> shown = new HashMap<>();

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FriendsListBinding b = FriendsListBinding.inflate(inflater, container, false);
        binding = b;
        FriendsSection.install(this, FriendsSection.FEED);
        b.status.setVisibility(View.GONE);
        BooksListAddapter bookRows = new BooksListAddapter();
        bookRows.showMarks(BookMarks.enabled(requireContext())); // a book of mine already is marked
        CreditsAdapter people = new CreditsAdapter((row, longClick) -> {
            if (longClick && row.person != null) {
                Diag.friendAction(FriendAction.FEED_OPEN_PERSON); FriendsSection.showFriend(this, row.person);
            } else if (!longClick && row.credit != null) {
                Diag.friendAction(FriendAction.FEED_SEARCH_CREDIT); FriendsSection.findPerson(this, search, row.kind, row.credit.name);
            }
        });
        MixedRows mixed = new MixedRows(bookRows, people);
        bookRows.setListener((view, position) -> { // positions in the whole list
            MixedRows.Item item = mixed.item(position);
            if (item != null && item.book != null && !FriendsSection.isPlaceholder(item.book)) {
                Diag.friendAction(FriendAction.FEED_OPEN_BOOK); FriendsSection.openBook(this, item.book);
            }
        });
        bookRows.setLongListener((view, position) -> { Diag.friendAction(FriendAction.FEED_OPEN_MENU); showSheet(mixed.item(position)); });
        books = bookRows;
        rows = mixed;
        b.list.setAdapter(mixed);
        b.list.setItemAnimator(null); // a card that comes takes its quiet row's place without a fade
        FriendsSection.columns(b.list);
        FriendsSection.menuKey(b.list);
        window = new CardWindow(b.list, position -> {
            MixedRows.Item item = mixed.item(position);
            return item == null ? null : item.waiting;
        });
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        if (sheet != null) {
            sheet.dismiss();
            sheet = null;
        }
        if (window != null) {
            window.stop();
        }
        if (books != null) {
            books.close();
        }
        books = null;
        rows = null;
        window = null;
        binding = null;
        super.onDestroyView();
    }

    @Override
    void render() {
        FriendsListBinding b = binding;
        if (b == null || rows == null || window == null) {
            return;
        }
        if (Friends.fresh() > 0) {
            Friends.seenFeed(); // what came while it shows is seen
        }
        StatusStrip.bind(b.strip, false);
        Context context = requireContext();
        long now = System.currentTimeMillis();
        // the feed is newest first, one item a friend and a book or person: each one's items, newest first
        Map<String, List<Friends.Event>> byRef = new LinkedHashMap<>();
        for (Friends.Event e : Friends.feed()) {
            List<Friends.Event> events = byRef.get(e.ref);
            if (events == null) {
                byRef.put(e.ref, events = new ArrayList<>());
            }
            events.add(e);
        }
        List<MixedRows.Item> items = new ArrayList<>();
        shown.clear();
        for (Map.Entry<String, List<Friends.Event>> one : byRef.entrySet()) {
            List<Friends.Event> events = one.getValue();
            Friends.Event newest = events.get(0);
            String line = FriendsTexts.event(context, newest, now);
            line = events.size() == 1 ? line : getString(R.string.friends_feed_more, line, events.size() - 1);
            if (newest.happened == Friends.Happened.FOLLOWED) {
                items.add(MixedRows.Item.person("p" + one.getKey(), new CreditsAdapter.Row(newest.ref, newest.credit,
                        CreditsAdapter.kind(newest.list), line, newest.person), newest.person));
            } else if (newest.book == null || FriendsSection.visible(context, newest.book)) {
                shown.put("b" + one.getKey(), events);
                items.add(MixedRows.Item.book("b" + one.getKey(), newest.book == null
                                ? FriendsSection.placeholder(context, newest.ref) : FriendsSection.pojo(newest.book),
                        line, newest.book == null ? newest.ref : null, newest.person));
            }
        }
        rows.submit(items);
        boolean empty = items.isEmpty() && Friends.joined(); // not before the network has read its data
        boolean alone = !FriendsSection.hasFriends(); // nobody to hear of yet: what to do about it
        FriendsSection.empty(b, empty, R.string.friends_feed_empty, alone ? R.string.friends_section_add : 0,
                () -> { Diag.friendAction(FriendAction.FEED_ADD); FriendsSection.showAdd(this); }, alone ? R.string.friends_share_code : 0,
                () -> { Diag.friendAction(FriendAction.FEED_SHARE); FriendsSection.share(requireContext()); });
        ListFocus.afterSectionUpdate(b.list, this); // opened from the TV's side menu: its first row
        window.schedule();
    }

    /**
     * A book row's actions: the reactions in a row when one friend is behind it, else a row for each friend that
     * leads to them; each friend's screen; the book itself.
     */
    @SuppressLint("InflateParams")
    private void showSheet(@Nullable MixedRows.Item item) {
        List<Friends.Event> events = item == null ? null : shown.get(item.key);
        if (events == null || item.book == null || binding == null) {
            return;
        }
        Map<String, Friends.Event> friends = new LinkedHashMap<>(); // one each, the newest item of theirs
        for (Friends.Event e : events) {
            if (!friends.containsKey(e.person)) {
                friends.put(e.person, e);
            }
        }
        ViewGroup actions = open(item.book.getName(), item.line);
        BottomSheetDialog dialog = sheet;
        if (dialog == null) {
            return;
        }
        boolean reacts = !Friends.me().passive; // an install that only reads sends nothing
        for (Friends.Event e : friends.values()) {
            if (reacts && friends.size() == 1) {
                actions.addView(FriendsSection.reactions(requireContext(), "", emoji -> {
                    dialog.dismiss();
                    react(e, emoji);
                }));
            } else if (reacts) {
                FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_star_outline,
                        getString(R.string.friends_feed_react, e.name), () -> { Diag.friendAction(FriendAction.FEED_PICK_REACTION); showReactions(e, item.book.getName()); });
            }
        }
        for (Friends.Event e : friends.values()) {
            FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_menu_friends,
                    getString(R.string.friends_feed_open_friend, e.name),
                    () -> { Diag.friendAction(FriendAction.FEED_OPEN_PERSON); FriendsSection.showFriend(this, e.person); });
        }
        if (!FriendsSection.isPlaceholder(item.book)) {
            FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_open_in_new, getString(R.string.open),
                    () -> { Diag.friendAction(FriendAction.FEED_OPEN_BOOK); FriendsSection.openBook(this, item.book); });
        }
        dialog.show();
    }

    /** The second step for a row several friends are behind: the reactions for the one chosen. */
    private void showReactions(@NonNull Friends.Event e, @Nullable String title) {
        ViewGroup actions = open(title, getString(R.string.friends_feed_react, e.name));
        BottomSheetDialog dialog = sheet;
        if (dialog == null) {
            return;
        }
        actions.addView(FriendsSection.reactions(requireContext(), "", emoji -> {
            dialog.dismiss();
            react(e, emoji);
        }));
        dialog.show();
    }

    /** A new sheet in place of the one open, {@code title} and {@code line} on top; its rows go into what it returns. */
    @SuppressLint("InflateParams")
    @NonNull
    private ViewGroup open(@Nullable String title, @NonNull String line) {
        if (sheet != null) {
            sheet.dismiss();
        }
        View layout = getLayoutInflater().inflate(R.layout.bottom_sheet_person_menu, null);
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        dialog.setContentView(layout);
        sheet = dialog;
        dialog.setOnDismissListener(d -> {
            if (sheet == dialog) {
                sheet = null;
            }
        });
        ((TextView) layout.findViewById(R.id.personName)).setText(title);
        ((TextView) layout.findViewById(R.id.personDesc)).setText(line);
        return layout.findViewById(R.id.personActions);
    }

    /** The reaction goes to the friend's chat; said at the bottom, with «Отменить» that takes it back. */
    private void react(@NonNull Friends.Event e, @NonNull String emoji) {
        if (emoji.isEmpty() || getView() == null) {
            return;
        }
        Diag.friendAction(FriendAction.FEED_SEND_REACTION); Friends.reactToBook(e.person, e.ref, emoji);
        Snackbar bar = FriendsSection.snack(getActivity(), getString(R.string.friends_feed_reacted, emoji, e.name));
        if (bar != null) {
            bar.setAction(R.string.friends_undo, v -> { Diag.friendAction(FriendAction.FEED_UNDO_REACTION); Friends.reactToBook(e.person, e.ref, ""); }).show();
        }
    }
}
