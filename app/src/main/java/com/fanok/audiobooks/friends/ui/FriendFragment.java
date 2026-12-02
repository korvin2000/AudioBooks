package com.fanok.audiobooks.friends.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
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
import com.fanok.audiobooks.activity.MainActivity;
import com.fanok.audiobooks.activity.SearchableActivity;
import com.fanok.audiobooks.adapter.BookMarks;
import com.fanok.audiobooks.adapter.BooksListAddapter;
import com.fanok.audiobooks.databinding.FriendsFriendBinding;
import com.fanok.audiobooks.databinding.FriendsFriendHeadBinding;
import com.fanok.audiobooks.fragment.BooksFragment;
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
 * A friend, over the section: who and when in the network; what they listen to, with «Открыть книгу», «В избранное»
 * and «Найти в других источниках»; then their lists, which the toolbar's title switches as Избранное's does («История
 * · Избранное · Авторы · Чтецы», the one chosen last remembered): the app's book rows (a book of mine marked as the
 * catalog marks it) or its people rows, a quiet row for each card still on its way. A long press offers what can be
 * done with a row; the menu renames and removes the friend, and adds all their favourites to mine.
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
    private FriendsFriendBinding binding;
    @Nullable
    private Head head;
    @Nullable
    private BooksListAddapter books;
    @Nullable
    private CreditsAdapter credits;
    @Nullable
    private CardWindow window;
    @Nullable
    private BottomSheetDialog sheet;
    private final CompositeDisposable work = new CompositeDisposable();
    /** The list on screen ({@link Friends#HISTORY}…) and its rows, by position below the head. */
    private int shown;
    private final List<Friends.Entry> rows = new ArrayList<>();
    /** The book of the card whose place in my favourites its button shows, and that place (null until known). */
    @Nullable
    private String checked;
    @Nullable
    private Boolean cardFavorite;
    /** «Добавить всё в избранное» waits for the cards it asked for: the next redraw goes on with it. */
    private boolean addingAll;

    private final ActivityResultLauncher<Intent> searchLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                Intent data = result.getData();
                String url = data == null ? null : data.getStringExtra("url");
                if (result.getResultCode() == Activity.RESULT_OK && url != null
                        && getActivity() instanceof MainActivity) {
                    // an author, series or collection chosen in the search opens as its listing
                    String tag = data.getStringExtra("tag");
                    ((MainActivity) getActivity()).showFragment(BooksFragment.newInstance(url, R.string.menu_audiobooks,
                            data.getStringExtra("name"), Consts.MODEL_BOOKS), tag == null ? "searchebleBooks" : tag);
                }
            });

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
        FriendsFriendBinding b = FriendsFriendBinding.inflate(inflater, container, false);
        binding = b;
        Context context = requireContext();
        shown = PreferenceManager.getDefaultSharedPreferences(context).getInt(PREF_LIST, Friends.HISTORY);
        installSwitcher();
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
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
                if (p == null || id != R.id.friends_rename && id != R.id.friends_remove && id != R.id.friends_add_all) {
                    return false;
                }
                if (id == R.id.friends_add_all) {
                    addAll();
                } else if (id == R.id.friends_rename) {
                    FriendsSection.rename(requireContext(), p);
                } else {
                    FriendsSection.remove(requireContext(), p, null); // gone from the snapshot, the screen leaves
                }
                return true;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        head = new Head();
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
                showSheet(book);
            }
        });
        books = bookRows;
        credits = new CreditsAdapter((entry, longClick) -> {
            if (longClick) {
                showSheet(entry);
            } else {
                openPerson(entry);
            }
        });
        b.list.setAdapter(new ConcatAdapter(head, bookRows, credits));
        b.list.setItemAnimator(null); // a card that comes takes its quiet row's place without a fade
        int columns = FriendsSection.columns(context);
        GridLayoutManager grid = new GridLayoutManager(context, columns);
        grid.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return position == 0 ? columns : 1;
            }
        });
        b.list.setLayoutManager(grid);
        int spacing = (int) getResources().getDimension(R.dimen.recycler_item_margin);
        b.list.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull Rect out, @NonNull View view, @NonNull RecyclerView parent,
                    @NonNull RecyclerView.State state) {
                int position = parent.getChildAdapterPosition(view) - 1; // the rows under the head, spaced as lists are
                if (position >= 0) {
                    int column = position % columns;
                    out.set(spacing - column * spacing / columns, position < columns ? spacing : 0,
                            (column + 1) * spacing / columns, spacing);
                }
            }
        });
        window = new CardWindow(b.list, position -> {
            Friends.Entry e = position > 0 && position <= rows.size() ? rows.get(position - 1) : null;
            return e != null && e.book == null && e.credit == null ? e.ref : null;
        });
        return b.getRoot();
    }

    @Override
    public void onStart() {
        checked = null; // back from the book's screen: the favourites may have changed there
        super.onStart();
    }

    @Override
    public void onDestroyView() {
        work.clear();
        if (sheet != null) {
            sheet.dismiss();
            sheet = null;
        }
        if (books != null) {
            books.close();
        }
        FavoritesSwitcher.uninstall(this);
        head = null;
        books = null;
        credits = null;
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
        for (Friends.Person p : Friends.people()) {
            if (p.id.equals(id())) {
                return p;
            }
        }
        return null;
    }

    /** The title: the list on screen ("История ⌄", the friend's name under it), a menu of the four with their sizes. */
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
        Friends.Person p = person();
        FavoritesSwitcher.setSubtitle(this, p == null ? null : p.name);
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
        FriendsFriendBinding b = binding;
        if (b == null || head == null || books == null || credits == null || window == null) {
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
        FavoritesSwitcher.setSubtitle(this, p.name);
        rows.clear();
        ArrayList<BookPOJO> bookRows = new ArrayList<>();
        Map<String, String> notes = new HashMap<>();
        Set<String> urls = new HashSet<>();
        boolean people = shown == Friends.AUTHORS || shown == Friends.NARRATORS;
        for (Friends.Entry e : Friends.shelf(p.id, shown)) {
            if (people) {
                rows.add(e);
            } else if (e.book == null || FriendsSection.visible(context, e.book)) {
                BookPOJO book = e.book == null ? FriendsSection.placeholder(e.ref) : FriendsSection.pojo(e.book);
                if (urls.add(book.getUrl())) { // one row a book, as the app's lists have it
                    rows.add(e);
                    bookRows.add(book);
                    notes.put(book.getUrl(), FriendsTexts.shelf(context, e, now));
                }
            }
        }
        books.submit(bookRows, null, notes, null);
        credits.setItems(people ? rows : new ArrayList<>(), CreditsAdapter.kind(shown), now);
        head.notifyItemChanged(0);
        window.schedule();
        if (addingAll) { // the cards «Добавить всё в избранное» asked for came, or never will
            addingAll = false;
            addAllCards();
        }
    }

    /** The head: the friend and the card of what they listen to, redrawn with the rest. */
    private void bindHead(@NonNull FriendsFriendHeadBinding b) {
        Friends.Person p = person();
        if (p == null) {
            return;
        }
        Context context = requireContext();
        long now = System.currentTimeMillis();
        FriendsSection.avatar(b.avatar, p.id, p.name);
        b.name.setText(p.name);
        b.tag.setText(getString(R.string.friends_tag, p.tag));
        b.empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        Friends.Book book = FriendsSection.book(context, p);
        b.presence.setText(book == null && p.online && p.listening == Friends.Listening.PLAYING
                ? getString(R.string.friends_playing_unknown) : FriendsTexts.presence(context, p, now));
        b.card.setVisibility(book == null ? View.GONE : View.VISIBLE);
        if (book == null) {
            return;
        }
        FriendsTexts.Line line = FriendsTexts.line(p.listening, p.online, p.lastSeen, true, now);
        b.cardTitle.setText(line == FriendsTexts.Line.PLAYING ? getString(R.string.friends_now)
                : line == FriendsTexts.Line.PAUSED ? getString(R.string.friends_now_paused)
                : p.listening == Friends.Listening.FINISHED ? getString(R.string.friends_now_finished)
                : getString(R.string.friends_was, FriendsTexts.ago(context, p.lastSeen, now)));
        b.title.setText(book.title);
        showText(b.author, book.author);
        showText(b.narrator, book.narrator);
        b.progressRow.setVisibility(p.percent < 0 ? View.GONE : View.VISIBLE);
        b.progress.setProgress(Math.max(0, p.percent));
        b.percent.setText(getString(R.string.friends_percent, Math.max(0, p.percent)));
        if (!book.url.equals(b.cover.getTag())) { // another book: its cover
            b.cover.setTag(book.url);
            BookPOJO pojo = FriendsSection.pojo(book);
            BooksListAddapter.loadCover(b.cover, pojo, pojo.getPhoto());
        }
        if (!book.url.equals(checked)) { // and whether it is a favourite of mine already
            checked = book.url;
            cardFavorite = null;
            work.add(FriendBooks.inFavorite(context, book.url, in -> {
                cardFavorite = in;
                if (head != null) {
                    head.notifyItemChanged(0);
                }
            }));
        }
        b.favorite.setText(Boolean.TRUE.equals(cardFavorite) ? R.string.friends_in_favorite
                : R.string.friends_to_favorite);
        b.favorite.setEnabled(Boolean.FALSE.equals(cardFavorite));
    }

    private static void showText(@NonNull TextView view, @Nullable String text) {
        view.setText(text);
        view.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** The card's book into my favourites. */
    private void favoriteCard() {
        Friends.Person p = person();
        Friends.Book book = p == null ? null : FriendsSection.book(requireContext(), p);
        if (book != null && head != null) {
            cardFavorite = null; // the button waits
            head.notifyItemChanged(0);
            work.add(FriendBooks.addFavorite(requireContext(), FriendsSection.pojo(book), in -> {
                cardFavorite = in;
                if (head != null) {
                    head.notifyItemChanged(0);
                }
            }));
        }
    }

    /** The app's search by the title, for a book whose site does not open here. */
    private void findElsewhere(@NonNull String title) {
        searchLauncher.launch(new Intent(requireContext(), SearchableActivity.class)
                .setAction(Intent.ACTION_SEARCH)
                .putExtra(SearchManager.QUERY, title)
                .putExtra(Consts.ARG_MODEL, Consts.MODEL_BOOKS));
    }

    /** A person's books on every site, as a tap on a favourite author or narrator of mine finds them. */
    private void openPerson(@NonNull Friends.Entry entry) {
        if (entry.credit != null) {
            searchLauncher.launch(SearchableActivity.personIntent(requireContext(), CreditsAdapter.kind(entry.list),
                    entry.credit.name));
        }
    }

    private void showSheet(@NonNull BookPOJO book) {
        if (sheet != null) {
            sheet.dismiss();
        }
        sheet = FriendBooks.sheet(this, book, () -> FriendsSection.openBook(this, book),
                () -> work.add(FriendBooks.addFavorite(requireContext(), book, in -> {
                    if (in && binding != null && books != null) {
                        Snackbar.make(binding.getRoot(), R.string.book_desc_book_on, Snackbar.LENGTH_SHORT).show();
                        books.reloadStatuses(); // its mark
                    }
                })),
                () -> findElsewhere(book.getName()), work::add);
    }

    /** An author's or a narrator's menu: their books; into my favourite people, unless they are there. */
    @SuppressLint("InflateParams")
    private void showSheet(@NonNull Friends.Entry entry) {
        Friends.Credit credit = entry.credit;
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
        ((TextView) layout.findViewById(R.id.personDesc)).setText(
                FriendsTexts.credit(requireContext(), entry, System.currentTimeMillis()));
        ViewGroup actions = layout.findViewById(R.id.personActions);
        int kind = CreditsAdapter.kind(entry.list);
        FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_magnify, getString(R.string.open),
                () -> openPerson(entry));
        FavoritePeople people = FavoritePeople.get(requireContext());
        if (people.has(kind, credit.name)) {
            FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_star_toggle_on,
                    getString(R.string.friends_in_favorite), null);
        } else {
            String add = getString(kind == FavoritePeople.READER ? R.string.friends_to_favorite_narrators
                    : R.string.friends_to_favorite_authors);
            FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_star_outline, add, () -> {
                // the first of their pages as the app adds one; the others learnt as the search learns them
                people.add(kind, credit.name, credit.urls.isEmpty() ? null : credit.urls.get(0));
                for (int i = 1; i < credit.urls.size(); i++) {
                    people.learnUrl(kind, credit.name, credit.urls.get(i));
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
        List<String> waiting = new ArrayList<>();
        for (Friends.Entry e : Friends.shelf(id(), Friends.FAVORITES)) {
            if (e.book == null) {
                waiting.add(e.ref);
            }
        }
        if (waiting.isEmpty()) {
            addAllCards();
        } else {
            addingAll = true;
            Friends.resolve(waiting);
        }
    }

    /** The cards here, those parental control lets show, into my favourites at once. */
    private void addAllCards() {
        List<Friends.Entry> all = Friends.shelf(id(), Friends.FAVORITES);
        Context context = requireContext();
        List<BookPOJO> cards = new ArrayList<>();
        Set<String> urls = new HashSet<>();
        for (Friends.Entry e : all) {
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

    /** The head as the list's first row; its buttons act on the card of the moment. */
    private final class Head extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        @Override
        public int getItemCount() {
            return 1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            FriendsFriendHeadBinding b = FriendsFriendHeadBinding.inflate(getLayoutInflater(), parent, false);
            b.open.setOnClickListener(v -> {
                Friends.Person p = person();
                Friends.Book book = p == null ? null : FriendsSection.book(requireContext(), p);
                if (book != null) {
                    FriendsSection.openBook(FriendFragment.this, FriendsSection.pojo(book));
                }
            });
            b.favorite.setOnClickListener(v -> favoriteCard());
            b.elsewhere.setOnClickListener(v -> {
                Friends.Person p = person();
                Friends.Book book = p == null ? null : FriendsSection.book(requireContext(), p);
                if (book != null) {
                    findElsewhere(book.title);
                }
            });
            RecyclerView.ViewHolder holder = new RecyclerView.ViewHolder(b.getRoot()) {
            };
            b.getRoot().setTag(b);
            return holder;
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            bindHead((FriendsFriendHeadBinding) holder.itemView.getTag());
        }
    }
}
