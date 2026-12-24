package com.fanok.audiobooks.friends.ui;

import com.fanok.audiobooks.diagnostics.Diag;
import com.fanok.audiobooks.diagnostics.FriendAction;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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
import io.reactivex.disposables.CompositeDisposable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Сеть друзей → В сети: the participants who show it to all, one row each, on the app's own book rows: under
 * the title who and how ("Алиса · ваш друг · слушает, 37 % · как у вас"); how many listen openly over them, and, while
 * I do not show myself, the offer to. A tap opens the book; a long press offers it as a friend's book is offered, and
 * a request to be friends (or the answer to theirs) as long as the network says there is none.
 */
public final class AroundFragment extends FriendsScreen {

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
    private final CompositeDisposable work = new CompositeDisposable();
    private final ActivityResultLauncher<Intent> search = FriendsSection.search(this);
    /** The listeners on screen by their rows' keys. */
    private final Map<String, Friends.Around> listeners = new HashMap<>();

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FriendsListBinding b = FriendsListBinding.inflate(inflater, container, false);
        binding = b;
        FriendsSection.install(this, FriendsSection.AROUND);
        BooksListAddapter bookRows = new BooksListAddapter();
        bookRows.showMarks(BookMarks.enabled(requireContext())); // a book of mine already is marked
        MixedRows mixed = new MixedRows(bookRows, new CreditsAdapter((row, longClick) -> {
        }));
        bookRows.setListener((view, position) -> {
            MixedRows.Item item = mixed.item(position);
            if (item != null && item.book != null && !FriendsSection.isPlaceholder(item.book)) {
                Diag.friendAction(FriendAction.AROUND_OPEN_BOOK); FriendsSection.openBook(this, item.book);
            }
        });
        bookRows.setLongListener((view, position) -> { Diag.friendAction(FriendAction.AROUND_OPEN_MENU); showSheet(mixed.item(position)); });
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
        b.takeOver.setOnClickListener(v -> {
            Diag.friendAction(FriendAction.AROUND_TAKE_OVER);
            if (Friends.me().listening) {
                Friends.setOpen(true);
            } else {
                FriendsSection.show(this, FriendsSection.PROFILE, false); // where it is switched on
            }
        });
        return b.getRoot();
    }

    @Override
    public void onStart() {
        FriendsSection.around(true);
        super.onStart();
    }

    @Override
    public void onStop() {
        FriendsSection.around(false);
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        work.clear();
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
        Context context = requireContext();
        Friends.Profile me = Friends.me();
        StatusStrip.bind(b.strip, false);
        b.status.setText(getString(R.string.friends_around_open, Friends.net().open));
        // the offer to show myself, or what has to be on first
        b.passive.setVisibility(Friends.joined() && !(me.open && me.listening) ? View.VISIBLE : View.GONE);
        b.passiveText.setText(me.listening ? R.string.friends_around_invite : R.string.friends_around_listening_off);
        b.takeOver.setText(me.listening ? R.string.friends_around_show_me : R.string.friends_section_profile);
        // one row a listener (never me: the module leaves my own key out), the newest first
        List<MixedRows.Item> items = new ArrayList<>();
        listeners.clear();
        for (Friends.Around a : Friends.around()) {
            if (a.book != null && !FriendsSection.visible(context, a.book)) {
                continue;
            }
            String key = a.id + ' ' + a.ref;
            listeners.put(key, a);
            items.add(MixedRows.Item.book(key, a.book == null ? FriendsSection.placeholder(context, a.ref)
                    : FriendsSection.pojo(a.book), FriendsTexts.around(context, a), a.book == null ? a.ref : null, a.id));
        }
        rows.submit(items);
        boolean empty = items.isEmpty() && Friends.joined(); // not before the network has read its data
        FriendsSection.empty(b, empty, R.string.friends_around_empty, 0, null, 0, null);
        ListFocus.afterSectionUpdate(b.list, this); // opened from the TV's side menu: its first row
        window.schedule();
    }

    /**
     * The book's sheet, with a request to be friends for someone the network knows no relation with, or the answer to
     * theirs: {@code request} is the same for both and does nothing twice, so a request can always be sent again.
     */
    private void showSheet(@Nullable MixedRows.Item item) {
        Friends.Around a = item == null ? null : listeners.get(item.key);
        if (a == null || item.book == null || FriendsSection.isPlaceholder(item.book) || books == null) {
            return;
        }
        if (sheet != null) {
            sheet.dismiss();
        }
        int extra = a.relation == Friends.Relation.NONE ? R.string.friends_request_friend
                : a.relation == Friends.Relation.INCOMING ? R.string.friends_accept_request : 0;
        boolean asking = a.relation == Friends.Relation.NONE;
        sheet = FriendBooks.sheet(this, item.book, search, work::add, books::reloadStatuses, extra, () -> {
            Diag.friendAction(FriendAction.AROUND_REQUEST_OR_ACCEPT); Friends.request(a.id);
            if (asking) {
                FriendsSection.say(this, getString(R.string.friends_request_sent));
            }
        });
    }
}
