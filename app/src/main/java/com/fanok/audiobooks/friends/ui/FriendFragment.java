package com.fanok.audiobooks.friends.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.MenuProvider;
import androidx.lifecycle.Lifecycle;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.BookMarks;
import com.fanok.audiobooks.adapter.BooksListAddapter;
import com.fanok.audiobooks.databinding.FragmentFavoriteBinding;
import com.fanok.audiobooks.fragment.FavoritesSwitcher;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.model.FavoritePeople;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.snackbar.Snackbar;
import io.reactivex.disposables.CompositeDisposable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A friend, over the section: their lists, which the toolbar's title switches as Избранное's does («История ·
 * Избранное · Авторы · Чтецы», the one chosen last remembered), the friend and where they are under it. The first row
 * is their book now, on the app's book row as the rest («Слушает сейчас · 37 %»); then the app's book rows (a book of
 * mine marked as the catalog marks it) or its people rows, a quiet row for each card still on its way. A long press
 * offers what can be done with a row; «Написать» on the toolbar opens the chat; the menu renames and removes the
 * friend (gone at once, with «Отменить»), and adds all their favourites to mine.
 */
public final class FriendFragment extends FriendsScreen {

    private static final String ARG_ID = "id";
    private static final String PREF_LIST = "friends_list";
    /** The switcher's lists in its order, with their names and icons. */
    private static final int[] LISTS = {Friends.HISTORY, Friends.FAVORITES, Friends.AUTHORS, Friends.NARRATORS};
    private static final int[] TITLES = {R.string.friends_list_history, R.string.friends_list_favorites,
            R.string.friends_list_authors, R.string.friends_list_narrators};
    private static final int[] ICONS = {R.drawable.ic_menu_history, R.drawable.ic_menu_favorite,
            R.drawable.ic_menu_autor, R.drawable.ic_menu_artist};

    @Nullable
    private FragmentFavoriteBinding binding;
    @Nullable
    private BooksListAddapter books;
    @Nullable
    private CreditsAdapter credits;
    @Nullable
    private Footer footer;
    @Nullable
    private CardWindow window;
    @Nullable
    private BottomSheetDialog sheet;
    private final CompositeDisposable work = new CompositeDisposable();
    private final ActivityResultLauncher<Intent> search = FriendsSection.search(this);
    /** The list on screen ({@link Friends#HISTORY}…). */
    private int shown;
    /** By position: the ref of a row still without its card, else null. */
    private final List<String> waiting = new ArrayList<>();
    /** «Добавить всё в избранное» waits for the cards it asked for: the next redraw goes on with it. */
    private boolean addingAll;

    @NonNull
    static FriendFragment newInstance(@NonNull String id) {
        FriendFragment fragment = new FriendFragment();
        Bundle args = new Bundle();
        args.putString(ARG_ID, id);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FragmentFavoriteBinding b = FragmentFavoriteBinding.inflate(inflater, container, false);
        binding = b;
        Context context = requireContext();
        shown = PreferenceManager.getDefaultSharedPreferences(context).getInt(PREF_LIST, Friends.HISTORY);
        installSwitcher();
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                MenuItem write = menu.add(Menu.NONE, R.id.friends_write, Menu.NONE, R.string.friends_write)
                        .setIcon(R.drawable.ic_friends_chat);
                write.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                Consts.setColorPrimeriTextInIconItemMenu(write, requireContext());
                menu.add(Menu.NONE, R.id.friends_add_all, Menu.NONE, R.string.friends_add_all);
                menu.add(Menu.NONE, R.id.friends_rename, Menu.NONE, R.string.friends_rename);
                menu.add(Menu.NONE, R.id.friends_remove, Menu.NONE, R.string.friends_remove);
            }

            @Override
            public void onPrepareMenu(@NonNull Menu menu) {
                menu.findItem(R.id.friends_add_all).setVisible(shown == Friends.FAVORITES);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                Friends.Person p = person();
                int id = item.getItemId();
                if (p == null || id != R.id.friends_rename && id != R.id.friends_remove && id != R.id.friends_add_all
                        && id != R.id.friends_write) {
                    return false;
                }
                if (id == R.id.friends_write) {
                    FriendsSection.showChat(FriendFragment.this, p.id);
                } else if (id == R.id.friends_add_all) {
                    addAll();
                } else if (id == R.id.friends_rename) {
                    FriendsSection.rename(requireContext(), p);
                } else {
                    FriendsSection.remove(FriendFragment.this, p); // out of sight at once: the screen leaves
                }
                return true;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        BooksListAddapter bookRows = new BooksListAddapter();
        bookRows.showMarks(BookMarks.enabled(context)); // a book of mine is marked as in the catalog
        bookRows.setListener((view, position) -> {
            BookPOJO book = bookRows.getItem(position);
            if (!FriendsSection.isPlaceholder(book)) {
                FriendsSection.openBook(this, book);
            }
        });
        bookRows.setLongListener((view, position) -> {
            BookPOJO book = bookRows.getItem(position);
            if (!FriendsSection.isPlaceholder(book)) {
                if (sheet != null) {
                    sheet.dismiss();
                }
                sheet = FriendBooks.sheet(this, book, search, work::add, bookRows::reloadStatuses, 0, null);
            }
        });
        books = bookRows;
        credits = new CreditsAdapter((row, longClick) -> {
            if (longClick) {
                showSheet(row);
            } else if (row.credit != null) {
                FriendsSection.findPerson(this, search, row.kind, row.credit.name);
            }
        });
        footer = new Footer();
        b.list.setAdapter(new ConcatAdapter(bookRows, credits, footer));
        b.list.setItemAnimator(null); // a card that comes takes its quiet row's place without a fade
        FriendsSection.columns(b.list);
        if (b.list.getLayoutManager() instanceof GridLayoutManager) { // the footer across the columns
            GridLayoutManager grid = (GridLayoutManager) b.list.getLayoutManager();
            grid.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override
                public int getSpanSize(int position) {
                    return footer != null && footer.shown && position == grid.getItemCount() - 1
                            ? grid.getSpanCount() : 1;
                }
            });
        }
        FriendsSection.menuKey(b.list);
        window = new CardWindow(b.list, position -> position >= 0 && position < waiting.size()
                ? waiting.get(position) : null);
        b.placeholder.placeholderText.setText(R.string.friends_list_empty);
        return b.getRoot();
    }

    /** Pushed over the section: the toolbar's icon is a back arrow while this screen is the one shown. */
    @Override
    boolean pushed() {
        return true;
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
        FavoritesSwitcher.uninstall(this);
        books = null;
        credits = null;
        footer = null;
        window = null;
        binding = null;
        super.onDestroyView();
    }

    @NonNull
    private String id() {
        return String.valueOf(requireArguments().getString(ARG_ID));
    }

    @Nullable
    private Friends.Person person() {
        return FriendsSection.person(id()); // none once removed, though «Отменить» is still offered
    }

    /** The title: the list on screen ("История ⌄", the friend under it), a menu of the four with their sizes. */
    private void installSwitcher() {
        int index = index(shown);
        String name = getString(TITLES[index]);
        FavoritesSwitcher.install(this, ICONS[index], name, getString(R.string.friends_lists_desc, name),
                (activity, anchor, arrow) -> {
                    String[] names = new String[LISTS.length];
                    for (int i = 0; i < names.length; i++) {
                        names[i] = activity.getString(R.string.favorites_list_count, activity.getString(TITLES[i]),
                                Friends.count(id(), LISTS[i]));
                    }
                    FavoritesSwitcher.choose(activity, anchor, arrow, names, index, chosen -> {
                        if (binding != null && LISTS[chosen] != shown) {
                            show(LISTS[chosen]);
                        }
                    });
                });
    }

    private static int index(int list) {
        for (int i = 0; i < LISTS.length; i++) {
            if (LISTS[i] == list) {
                return i;
            }
        }
        return 0;
    }

    /** Another of the friend's lists, from its top; it is the one shown next time. */
    private void show(int list) {
        shown = list;
        PreferenceManager.getDefaultSharedPreferences(requireContext()).edit().putInt(PREF_LIST, list).apply();
        installSwitcher();
        requireActivity().invalidateMenu();
        render();
        if (binding != null) {
            binding.list.scrollToPosition(0);
        }
    }

    @Override
    void render() {
        FragmentFavoriteBinding b = binding;
        if (b == null || books == null || credits == null || window == null) {
            return;
        }
        Friends.Person p = person();
        if (p == null || p.relation != Friends.Relation.FRIEND) {
            if (Friends.joined()) { // removed here or by them: back to the list
                b.getRoot().post(() -> {
                    if (isResumed() && !getParentFragmentManager().isStateSaved()) {
                        getParentFragmentManager().popBackStack();
                    }
                });
            }
            return;
        }
        Context context = requireContext();
        long now = System.currentTimeMillis();
        FavoritesSwitcher.setSubtitle(this, FriendsTexts.subtitle(context, p, now));
        ArrayList<BookPOJO> bookRows = new ArrayList<>();
        Map<String, String> notes = new HashMap<>();
        Set<String> urls = new HashSet<>();
        List<CreditsAdapter.Row> people = new ArrayList<>();
        waiting.clear();
        Friends.Book current = FriendsSection.book(context, p);
        if (current != null) { // their book now, first, as the lists' rows are
            BookPOJO book = FriendsSection.pojo(current);
            bookRows.add(book);
            notes.put(book.getUrl(), FriendsTexts.current(context, p, now));
            urls.add(book.getUrl());
            waiting.add(null);
        }
        List<Friends.Entry> entries = Friends.shelf(p.id, shown);
        boolean credit = shown == Friends.AUTHORS || shown == Friends.NARRATORS;
        for (Friends.Entry e : entries) {
            if (credit) {
                people.add(new CreditsAdapter.Row(e.ref, e.credit, CreditsAdapter.kind(shown),
                        FriendsTexts.credit(context, e, now), null));
            } else if (e.book == null || FriendsSection.visible(context, e.book)) {
                BookPOJO book = e.book == null ? FriendsSection.placeholder(context, e.ref)
                        : FriendsSection.pojo(e.book);
                if (urls.add(book.getUrl())) { // one row a book, as the app's lists have it
                    bookRows.add(book);
                    notes.put(book.getUrl(), FriendsTexts.shelf(context, e, now));
                    waiting.add(e.book == null ? e.ref : null);
                }
            }
        }
        for (CreditsAdapter.Row row : people) {
            waiting.add(row.credit == null ? row.ref : null);
        }
        books.submit(bookRows, null, notes, null);
        credits.setItems(people);
        // empty as it is drawn: nothing at all, the list's placeholder; their book now over no rows, a quiet footer
        int listed = bookRows.size() + people.size() - (current == null ? 0 : 1);
        boolean known = Friends.joined(); // not before the network has read its data
        b.placeholder.getRoot().setVisibility(known && listed == 0 && current == null ? View.VISIBLE : View.GONE);
        if (footer != null) {
            footer.show(known && listed == 0 && current != null);
        }
        window.schedule();
        if (addingAll) { // the cards «Добавить всё в избранное» asked for came, or never will
            addingAll = false;
            addAllCards();
        }
    }

    /** An author's or a narrator's menu: their books; into my favourite people, unless they are there. */
    @SuppressLint("InflateParams")
    private void showSheet(@NonNull CreditsAdapter.Row row) {
        Friends.Credit credit = row.credit;
        if (credit == null) {
            return;
        }
        if (sheet != null) {
            sheet.dismiss();
        }
        View layout = getLayoutInflater().inflate(R.layout.bottom_sheet_person_menu, null);
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        dialog.setContentView(layout);
        sheet = dialog;
        ((TextView) layout.findViewById(R.id.personName)).setText(credit.name);
        ((TextView) layout.findViewById(R.id.personDesc)).setText(row.line);
        ViewGroup actions = layout.findViewById(R.id.personActions);
        FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_magnify, getString(R.string.open),
                () -> FriendsSection.findPerson(this, search, row.kind, credit.name));
        FavoritePeople people = FavoritePeople.get(requireContext());
        if (people.has(row.kind, credit.name)) {
            FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_star_toggle_on,
                    getString(R.string.friends_in_favorite), null);
        } else {
            String add = getString(row.kind == FavoritePeople.READER ? R.string.friends_to_favorite_narrators
                    : R.string.friends_to_favorite_authors);
            FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_star_outline, add, () -> {
                // the first of their pages as the app adds one; the others learnt as the search learns them
                people.add(row.kind, credit.name, credit.urls.isEmpty() ? null : credit.urls.get(0));
                for (int i = 1; i < credit.urls.size(); i++) {
                    people.learnUrl(row.kind, credit.name, credit.urls.get(i));
                }
                Snackbar.make(requireView(), getString(R.string.book_fav_added, credit.name), Snackbar.LENGTH_SHORT)
                        .show();
                render(); // its star
            });
        }
        dialog.show();
    }

    /** «Добавить всё в избранное»: the cards of the whole list asked for first; the next redraw goes on with it. */
    private void addAll() {
        List<String> missing = new ArrayList<>();
        for (Friends.Entry e : Friends.shelf(id(), Friends.FAVORITES)) {
            if (e.book == null) {
                missing.add(e.ref);
            }
        }
        if (missing.isEmpty()) {
            addAllCards();
        } else {
            addingAll = true;
            Friends.resolve(missing);
        }
    }

    /** The cards here, those parental control lets show, into my favourites at once. */
    private void addAllCards() {
        Context context = requireContext();
        List<BookPOJO> cards = new ArrayList<>();
        Set<String> urls = new HashSet<>();
        for (Friends.Entry e : Friends.shelf(id(), Friends.FAVORITES)) {
            if (e.book != null && FriendsSection.visible(context, e.book) && urls.add(e.book.url)) {
                cards.add(FriendsSection.pojo(e.book));
            }
        }
        FriendBooks.addAll(this, cards, () -> {
            if (books != null) {
                books.reloadStatuses(); // the marks of the books added
            }
        });
    }

    /** «В этом списке пока пусто» under the friend's book now, as a last row: the screen is not empty. */
    private static final class Footer extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        boolean shown;

        void show(boolean shown) {
            if (shown != this.shown) {
                this.shown = shown;
                if (shown) {
                    notifyItemInserted(0);
                } else {
                    notifyItemRemoved(0);
                }
            }
        }

        @Override
        public int getItemCount() {
            return shown ? 1 : 0;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new RecyclerView.ViewHolder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.friends_footer, parent, false)) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        }
    }
}
