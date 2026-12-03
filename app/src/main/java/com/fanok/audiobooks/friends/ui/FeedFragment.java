package com.fanok.audiobooks.friends.ui;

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
import com.fanok.audiobooks.databinding.FragmentFavoriteBinding;
import com.fanok.audiobooks.fragment.FavoritesSwitcher;
import com.fanok.audiobooks.friends.Friends;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Сеть друзей → Что слушают друзья: what the friends started, listen to, listened to, finished and added to their
 * favourites, newest first: the app's own book rows, under each title who and what ("Алиса · слушает, 37 % · как у
 * вас"), and the app's people rows for an author or a narrator they added, all in one list ({@link MixedRows}). A book
 * or a person several friends have is one row, the newest one's line with "и ещё N"; a card on its way is a quiet row
 * until it comes. A tap opens the book or finds the person's books; a long press, the friend. Shown, the feed is seen.
 */
public final class FeedFragment extends FriendsScreen {

    @Nullable
    private FragmentFavoriteBinding binding;
    @Nullable
    private BooksListAddapter books;
    @Nullable
    private MixedRows rows;
    @Nullable
    private CardWindow window;
    private final ActivityResultLauncher<Intent> search = FriendsSection.search(this);

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FragmentFavoriteBinding b = FragmentFavoriteBinding.inflate(inflater, container, false);
        binding = b;
        FriendsSection.install(this, FriendsSection.FEED);
        BooksListAddapter bookRows = new BooksListAddapter();
        bookRows.showMarks(BookMarks.enabled(requireContext())); // a book of mine already is marked
        CreditsAdapter people = new CreditsAdapter((row, longClick) -> {
            if (longClick && row.person != null) {
                FriendsSection.showFriend(this, row.person);
            } else if (!longClick && row.credit != null) {
                FriendsSection.findPerson(this, search, row.kind, row.credit.name);
            }
        });
        MixedRows mixed = new MixedRows(bookRows, people);
        bookRows.setListener((view, position) -> { // positions in the whole list
            MixedRows.Item item = mixed.item(position);
            if (item != null && item.book != null && !FriendsSection.isPlaceholder(item.book)) {
                FriendsSection.openBook(this, item.book);
            }
        });
        bookRows.setLongListener((view, position) -> {
            MixedRows.Item item = mixed.item(position);
            if (item != null) {
                FriendsSection.showFriend(this, item.who);
            }
        });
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
        b.placeholder.placeholderText.setText(R.string.friends_feed_empty);
        b.placeholder.placeholderRetry.setText(R.string.friends_section_add);
        b.placeholder.placeholderRetry.setOnClickListener(v -> FriendsSection.show(this, FriendsSection.ADD, false));
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        if (window != null) {
            window.stop();
        }
        if (books != null) {
            books.close();
        }
        books = null;
        rows = null;
        window = null;
        FavoritesSwitcher.uninstall(this);
        binding = null;
        super.onDestroyView();
    }

    @Override
    void render() {
        FragmentFavoriteBinding b = binding;
        if (b == null || rows == null || window == null) {
            return;
        }
        if (Friends.fresh() > 0) {
            Friends.seenFeed(); // what came while it shows is seen
        }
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
        for (Map.Entry<String, List<Friends.Event>> one : byRef.entrySet()) {
            List<Friends.Event> events = one.getValue();
            Friends.Event newest = events.get(0);
            String line = FriendsTexts.event(context, newest, now);
            line = events.size() == 1 ? line : getString(R.string.friends_feed_more, line, events.size() - 1);
            if (newest.happened == Friends.Happened.FOLLOWED) {
                items.add(MixedRows.Item.person("p" + one.getKey(), new CreditsAdapter.Row(newest.ref, newest.credit,
                        CreditsAdapter.kind(newest.list), line, newest.person), newest.person));
            } else if (newest.book == null || FriendsSection.visible(context, newest.book)) {
                items.add(MixedRows.Item.book("b" + one.getKey(), newest.book == null
                                ? FriendsSection.placeholder(newest.ref) : FriendsSection.pojo(newest.book), line,
                        newest.book == null ? newest.ref : null, newest.person));
            }
        }
        rows.submit(items);
        boolean empty = items.isEmpty() && Friends.joined(); // not before the network has read its data
        b.placeholder.getRoot().setVisibility(empty ? View.VISIBLE : View.GONE);
        b.placeholder.placeholderRetry.setVisibility(empty && !hasFriends() ? View.VISIBLE : View.GONE);
        ListFocus.afterSectionUpdate(b.list, this); // opened from the TV's side menu: its first row
        window.schedule();
    }

    private static boolean hasFriends() {
        for (Friends.Person p : Friends.people()) {
            if (p.relation == Friends.Relation.FRIEND) {
                return true;
            }
        }
        return false;
    }
}
