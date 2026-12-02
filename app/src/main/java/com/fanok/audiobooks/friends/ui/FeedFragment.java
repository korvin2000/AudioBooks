package com.fanok.audiobooks.friends.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.BookMarks;
import com.fanok.audiobooks.adapter.BooksListAddapter;
import com.fanok.audiobooks.adapter.ListFocus;
import com.fanok.audiobooks.databinding.FragmentFavoriteBinding;
import com.fanok.audiobooks.fragment.FavoritesSwitcher;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.pojo.BookPOJO;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Сеть друзей → Что слушают друзья: what the friends listen to, listened to and added to their favourites, newest
 * first, on the app's own book rows, under each title who and what ("Алиса · слушает, 37 %") in place of the genre.
 * A book several friends have is one row, its line the newest one's with "и ещё N"; a card on its way is a quiet row
 * until it comes. A tap opens the book as any list does; a long press, the friend.
 */
public final class FeedFragment extends FriendsScreen {

    @Nullable
    private FragmentFavoriteBinding binding;
    @Nullable
    private BooksListAddapter adapter;
    @Nullable
    private CardWindow window;
    /** By row: the friend its line is about; the ref of a row still without its card, else null. */
    private final List<String> friends = new ArrayList<>();
    private final List<String> waiting = new ArrayList<>();

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FragmentFavoriteBinding b = FragmentFavoriteBinding.inflate(inflater, container, false);
        binding = b;
        FriendsSection.install(this, FriendsSection.FEED);
        BooksListAddapter books = new BooksListAddapter();
        books.showMarks(BookMarks.enabled(requireContext())); // a book of mine already is marked
        books.setListener((view, position) -> {
            BookPOJO book = books.getItem(position);
            if (!FriendsSection.isPlaceholder(book)) {
                FriendsSection.openBook(this, book);
            }
        });
        books.setLongListener((view, position) -> {
            if (position >= 0 && position < friends.size()) {
                FriendsSection.showFriend(this, friends.get(position));
            }
        });
        adapter = books;
        b.list.setAdapter(books);
        b.list.setItemAnimator(null); // a card that comes takes its quiet row's place without a fade
        FriendsSection.columns(b.list);
        window = new CardWindow(b.list, position -> position >= 0 && position < waiting.size()
                ? waiting.get(position) : null);
        b.placeholder.placeholderText.setText(R.string.friends_feed_empty);
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        if (adapter != null) {
            adapter.close();
        }
        adapter = null;
        window = null;
        FavoritesSwitcher.uninstall(this);
        binding = null;
        super.onDestroyView();
    }

    @Override
    void render() {
        FragmentFavoriteBinding b = binding;
        if (b == null || adapter == null || window == null) {
            return;
        }
        Context context = requireContext();
        long now = System.currentTimeMillis();
        Set<String> online = new HashSet<>();
        for (Friends.Person p : Friends.people()) {
            if (p.online) {
                online.add(p.id);
            }
        }
        // the feed is newest first, one item a friend and a book: a book's items, newest first, by its ref
        Map<String, List<Friends.Event>> byBook = new LinkedHashMap<>();
        for (Friends.Event e : Friends.feed()) {
            List<Friends.Event> events = byBook.get(e.ref);
            if (events == null) {
                byBook.put(e.ref, events = new ArrayList<>());
            }
            events.add(e);
        }
        ArrayList<BookPOJO> books = new ArrayList<>();
        Map<String, String> notes = new HashMap<>();
        friends.clear();
        waiting.clear();
        for (List<Friends.Event> events : byBook.values()) {
            Friends.Event newest = events.get(0);
            if (newest.book != null && !FriendsSection.visible(context, newest.book)) {
                continue;
            }
            BookPOJO book = newest.book == null ? FriendsSection.placeholder(newest.ref)
                    : FriendsSection.pojo(newest.book);
            if (notes.containsKey(book.getUrl())) {
                continue; // one row a book, as the app's lists have it
            }
            String line = FriendsTexts.event(context, newest, online.contains(newest.person), now);
            notes.put(book.getUrl(), events.size() == 1 ? line
                    : getString(R.string.friends_feed_more, line, events.size() - 1));
            books.add(book);
            friends.add(newest.person);
            waiting.add(newest.book == null ? newest.ref : null);
        }
        adapter.submit(books, null, notes, null);
        boolean empty = books.isEmpty() && Friends.joined(); // not before the network has read its data
        b.placeholder.getRoot().setVisibility(empty ? View.VISIBLE : View.GONE);
        ListFocus.afterSectionUpdate(b.list, this); // opened from the TV's side menu: its first row
        window.schedule();
    }
}
