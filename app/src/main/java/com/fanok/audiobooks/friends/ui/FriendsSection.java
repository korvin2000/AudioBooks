package com.fanok.audiobooks.friends.ui;

import android.app.Activity;
import android.app.SearchManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.GridSpacingItemDecoration;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.activity.MainActivity;
import com.fanok.audiobooks.activity.SearchableActivity;
import com.fanok.audiobooks.databinding.FriendsNameDialogBinding;
import com.fanok.audiobooks.fragment.BooksFragment;
import com.fanok.audiobooks.fragment.FavoritesSwitcher;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.policy.ParentalControl;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.navigation.NavigationView;
import java.util.function.Consumer;

/**
 * «Сеть друзей» in the app: one drawer entry, its five sub-sections switched by the toolbar's title as in Избранное
 * ({@link FavoritesSwitcher}), the one chosen last remembered; until the user has joined, the first entry. The rest are
 * what the screens share: the dialogs, the avatar, a friend's book.
 */
public final class FriendsSection {

    /** The tag every sub-section is shown under: switching keeps the back stack as it is. */
    public static final String TAG = "friends";
    /** A friend's screen, pushed over the section. */
    static final String FRIEND = "friend";
    /** The sub-sections; the numbers are the remembered ones, the switcher shows them in {@link #ORDER}. */
    static final int FRIENDS = 0, FEED = 1, ADD = 2, PROFILE = 3, AROUND = 4;
    private static final int[] ORDER = {FRIENDS, FEED, AROUND, ADD, PROFILE};
    private static final int[] TITLES = {R.string.friends_section_friends, R.string.friends_section_feed,
            R.string.friends_section_add, R.string.friends_section_profile, R.string.friends_section_around};
    /** The sub-section chosen last; written once the user has joined, so its absence also means "never joined here". */
    private static final String PREF = "friends_section";
    /** The address of a book row waiting for its card ({@link #placeholder}): no site's. */
    private static final String PLACEHOLDER = "friends-card:";
    /** The avatars' colours: DefaultCover's muted hues, each readable with white on every theme's background. */
    private static final int[] AVATARS = {0xFF5E6D83, 0xFF8A6B60, 0xFF547874, 0xFF7E6783, 0xFF6A7C5A, 0xFF86626B,
            0xFF6E6A8A, 0xFF86785B};

    /** The screens showing the open listeners now (main thread): two meet while one sub-section replaces another. */
    private static int around;

    private FriendsSection() {
    }

    /** A screen that shows the open listeners is started or stopped: while any is, the open network is read. */
    static void around(boolean shown) {
        around += shown ? 1 : -1;
        Friends.setAroundVisible(around > 0);
    }

    /**
     * The drawer's way in: Друзья while a request waits for an answer, else the sub-section chosen last; the first entry
     * (or its progress) until the user is in.
     */
    @NonNull
    public static Fragment open(@NonNull Context context) {
        return Friends.me().phase != Friends.Phase.READY ? new JoinFragment()
                : create(requests() > 0 ? FRIENDS : remembered(context));
    }

    /**
     * The drawer's counter: the friend requests waiting for an answer, else what is new in the feed, at most "9+";
     * empty for neither.
     */
    @NonNull
    public static String badge() {
        int requests = requests();
        return FriendsTexts.unread(requests > 0 ? requests : Friends.fresh());
    }

    /** The friend requests waiting for an answer. */
    static int requests() {
        int n = 0;
        for (Friends.Person p : Friends.people()) {
            n += p.relation == Friends.Relation.INCOMING ? 1 : 0;
        }
        return n;
    }

    static boolean joinedHere(@NonNull Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context).contains(PREF);
    }

    static int remembered(@NonNull Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context).getInt(PREF, FRIENDS);
    }

    @NonNull
    private static Fragment create(int section) {
        switch (section) {
            case FEED:
                return new FeedFragment();
            case AROUND:
                return new AroundFragment();
            case ADD:
                return new AddFragment();
            case PROFILE:
                return new ProfileFragment();
            default:
                return new FriendsListFragment();
        }
    }

    /** {@code section} in place of the screen on top, under the same tag; {@code remember}: the drawer opens it next. */
    static void show(@Nullable Fragment from, int section, boolean remember) {
        MainActivity activity = from != null && from.getActivity() instanceof MainActivity
                ? (MainActivity) from.getActivity() : null;
        if (activity == null) {
            return;
        }
        if (remember) {
            remember(activity, section);
        }
        activity.switchFavorites(create(section));
    }

    /** The sub-section the drawer opens next. */
    static void remember(@NonNull Context context, int section) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putInt(PREF, section).apply();
    }

    /**
     * The title of {@code owner}, the sub-section {@code section}: "Друзья ⌄", a menu of the five, Друзья counting the
     * requests to answer and Что слушают друзья what is new.
     */
    static void install(@NonNull Fragment owner, int section) {
        Context context = owner.requireContext();
        owner.requireActivity().setTitle(R.string.menu_friends);
        String name = context.getString(TITLES[section]);
        FavoritesSwitcher.install(owner, R.drawable.ic_menu_friends, name,
                context.getString(R.string.friends_switcher_desc, name), (activity, anchor, arrow) -> {
                    String[] names = new String[ORDER.length];
                    int checked = 0;
                    for (int i = 0; i < ORDER.length; i++) {
                        String count = FriendsTexts.unread(ORDER[i] == FRIENDS ? requests()
                                : ORDER[i] == FEED ? Friends.fresh() : 0);
                        names[i] = activity.getString(TITLES[ORDER[i]]);
                        names[i] = count.isEmpty() ? names[i]
                                : activity.getString(R.string.friends_counted, names[i], count);
                        checked = ORDER[i] == section ? i : checked;
                    }
                    FavoritesSwitcher.choose(activity, anchor, arrow, names, checked, chosen -> {
                        if (ORDER[chosen] != section && owner.getView() != null) {
                            show(owner, ORDER[chosen], true);
                        }
                    });
                });
    }

    /** The drawer, or the side menu of a tablet or TV, marks the section as the one on screen. */
    static void highlight(@NonNull Fragment screen) {
        MainActivity activity = screen.getActivity() instanceof MainActivity ? (MainActivity) screen.getActivity() : null;
        if (activity == null) {
            return;
        }
        NavigationView navigation = activity.getNavigationView();
        if (navigation != null) {
            navigation.setCheckedItem(R.id.nav_friends);
        } else {
            activity.highlightNav(R.id.layout_nav_friends);
        }
    }

    /** A friend's screen over the section; Back returns to it. */
    static void showFriend(@NonNull Fragment from, @NonNull String id) {
        if (from.getActivity() instanceof MainActivity) {
            ((MainActivity) from.getActivity()).showFragment(FriendFragment.newInstance(id), FRIEND);
        }
    }

    /** The columns of the app's lists (Избранное's books and people): 1 or 2 on a phone, 2 or 3 on a tablet. */
    static int columns(@NonNull Context context) {
        boolean portrait = context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        return context.getResources().getInteger(R.integer.isTablet) > 0 ? (portrait ? 2 : 3) : (portrait ? 1 : 2);
    }

    /** {@code list} in the {@link #columns} of the app's lists, spaced as they are. */
    static void columns(@NonNull RecyclerView list) {
        Context context = list.getContext();
        int columns = columns(context);
        list.setLayoutManager(columns == 1 ? new LinearLayoutManager(context) : new GridLayoutManager(context, columns));
        list.addItemDecoration(new GridSpacingItemDecoration(columns,
                (int) context.getResources().getDimension(R.dimen.recycler_item_margin), true));
    }

    /** The round avatar: the first letter of {@code name} on a colour of {@code id}'s own. */
    static void avatar(@NonNull TextView view, @NonNull String id, @NonNull String name) {
        String trimmed = name.trim();
        view.setText(trimmed.isEmpty() ? "?"
                : new String(Character.toChars(Character.toUpperCase(trimmed.codePointAt(0)))));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(AVATARS[(id.hashCode() & Integer.MAX_VALUE) % AVATARS.length]);
        view.setBackground(circle);
    }

    /** The card of {@code p}'s book to show: none while parental control is on and the card names no genre. */
    @Nullable
    static Friends.Book book(@NonNull Context context, @NonNull Friends.Person p) {
        return p.book != null && visible(context, p.book) ? p.book : null;
    }

    /** A card the lists may show: a book with its page and title, and a genre while parental control is on. */
    static boolean visible(@NonNull Context context, @NonNull Friends.Book book) {
        return book.url != null && !book.url.isEmpty() && book.title != null && !book.title.isEmpty()
                && (book.genre != null && !book.genre.isEmpty() || !ParentalControl.isEnabled(context));
    }

    /**
     * The quiet row of a book whose card has not come yet: the app's book row, its default cover and no title, under
     * an address of its own (no site's), so it opens nothing and its real row replaces it.
     */
    @NonNull
    static BookPOJO placeholder(@NonNull String ref) {
        BookPOJO pojo = new BookPOJO();
        pojo.setUrl(PLACEHOLDER + ref);
        pojo.setName("");
        return pojo;
    }

    static boolean isPlaceholder(@Nullable BookPOJO book) {
        return book == null || book.getUrl() == null || book.getUrl().startsWith(PLACEHOLDER);
    }

    /** The card as the app's book: what the lists show and the book screen opens. */
    @NonNull
    static BookPOJO pojo(@NonNull Friends.Book book) {
        BookPOJO pojo = new BookPOJO();
        pojo.setUrl(book.url);
        pojo.setName(book.title);
        pojo.setAutor(book.author);
        pojo.setArtist(book.narrator);
        pojo.setPhoto(book.cover);
        pojo.setGenre(book.genre);
        return pojo;
    }

    /** Opens {@code book} as every list does (a site's collection as its listing; parental control asks its PIN). */
    static void openBook(@NonNull Fragment from, @NonNull BookPOJO book) {
        if (from.getActivity() instanceof MainActivity) {
            ((MainActivity) from.getActivity()).showBooksActivity(book);
        }
    }

    /**
     * The app's search for {@code owner} (registered with it, so in its field's initializer): what it finds opens as
     * it does from Избранное, an author, series or collection chosen there as its listing.
     */
    @NonNull
    static ActivityResultLauncher<Intent> search(@NonNull Fragment owner) {
        return owner.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            Intent data = result.getData();
            String url = data == null ? null : data.getStringExtra("url");
            if (result.getResultCode() == Activity.RESULT_OK && url != null
                    && owner.getActivity() instanceof MainActivity) {
                String tag = data.getStringExtra("tag");
                ((MainActivity) owner.getActivity()).showFragment(BooksFragment.newInstance(url,
                        R.string.menu_audiobooks, data.getStringExtra("name"), Consts.MODEL_BOOKS),
                        tag == null ? "searchebleBooks" : tag);
            }
        });
    }

    /** «Найти в других источниках»: the app's search by the title, for a book whose site does not open here. */
    static void findTitle(@NonNull Fragment owner, @NonNull ActivityResultLauncher<Intent> search,
            @NonNull String title) {
        search.launch(new Intent(owner.requireContext(), SearchableActivity.class)
                .setAction(Intent.ACTION_SEARCH)
                .putExtra(SearchManager.QUERY, title)
                .putExtra(Consts.ARG_MODEL, Consts.MODEL_BOOKS));
    }

    /** A person's books on every site, as a tap on a favourite author ({@code kind}) or narrator of mine finds them. */
    static void findPerson(@NonNull Fragment owner, @NonNull ActivityResultLauncher<Intent> search, int kind,
            @NonNull String name) {
        search.launch(SearchableActivity.personIntent(owner.requireContext(), kind, name));
    }

    /** A TV remote's menu key on a book row of {@code list} opens its menu, as a long press does. */
    static void menuKey(@NonNull RecyclerView list) {
        list.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View row) {
                View body = row.findViewById(R.id.contentConteiner); // what takes the clicks of the app's book row
                if (body != null) {
                    body.setOnKeyListener((v, keyCode, event) -> keyCode == KeyEvent.KEYCODE_MENU
                            && (event.getAction() != KeyEvent.ACTION_UP || v.performLongClick()));
                }
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View row) {
            }
        });
    }

    /** «Поделиться»: the invitation, my name and code in words, through the system's share sheet. */
    static void share(@NonNull Context context) {
        String invite = Friends.me().invite;
        if (!invite.isEmpty()) {
            context.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, invite), context.getString(R.string.friends_share)));
        }
    }

    /** «Имя КОД» to the clipboard: what a friend types in Добавить друга. */
    static void copyMe(@NonNull Context context) {
        Friends.Profile me = Friends.me();
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || me.code.isEmpty()) {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.friends_me_title),
                me.nick + " " + me.code));
        // Android 13+ confirms a copy itself
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * A name in a dialog, {@code initial} in its field, {@code tag} after it ("#K3F9"): «Имя слишком длинное» past 48
     * bytes, and an empty one only where {@code helper} says what it does (a friend's own name back).
     */
    static void askName(@NonNull Context context, @StringRes int title, @NonNull String initial, @NonNull String tag,
            @StringRes int helper, @NonNull Consumer<String> done) {
        FriendsNameDialogBinding binding = FriendsNameDialogBinding.inflate(LayoutInflater.from(context));
        binding.name.setText(initial);
        binding.name.setSelection(binding.name.length());
        binding.nameLayout.setSuffixText(tag.isEmpty() ? null : context.getString(R.string.friends_tag, tag));
        if (helper != 0) {
            binding.nameLayout.setHelperText(context.getString(helper));
        }
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(title)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.ok, (d, which) -> done.accept(binding.name.getText() == null ? ""
                        : binding.name.getText().toString().trim()))
                .setNegativeButton(R.string.cancel, null)
                .show();
        Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        TextWatcher check = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                boolean tooLong = FriendsTexts.nameTooLong(s.toString());
                binding.nameLayout.setError(tooLong ? context.getString(R.string.friends_name_too_long) : null);
                ok.setEnabled(!tooLong && (helper != 0 || FriendsTexts.nameFits(s.toString())));
            }
        };
        binding.name.addTextChangedListener(check);
        check.afterTextChanged(binding.name.getText());
    }

    /**
     * A row of a person's long-press sheet (bottom_sheet_person_menu), as the favourite people's sheet has them: it
     * closes the sheet and runs {@code action} while {@code owner} still shows; {@code action} null, it only tells.
     */
    static void sheetRow(@NonNull Fragment owner, @NonNull BottomSheetDialog sheet, @NonNull ViewGroup rows,
            @DrawableRes int icon, @NonNull String text, @Nullable Runnable action) {
        TextView view = (TextView) owner.getLayoutInflater().inflate(R.layout.bottom_sheet_person_row, rows, false);
        view.setText(text);
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        if (action == null) {
            view.setEnabled(false);
        } else {
            view.setOnClickListener(v -> {
                sheet.dismiss();
                if (owner.getView() != null) {
                    action.run();
                }
            });
        }
        rows.addView(view);
    }

    /** "Переименовать": a name of my own for {@code p}; an empty one brings their own back. */
    static void rename(@NonNull Context context, @NonNull Friends.Person p) {
        askName(context, R.string.friends_rename, p.name, p.tag, R.string.friends_rename_helper,
                alias -> Friends.rename(p.id, alias));
    }

    /** "Удалить из друзей", asked first; {@code after} runs once it is done. */
    static void remove(@NonNull Context context, @NonNull Friends.Person p, @Nullable Runnable after) {
        new AlertDialog.Builder(context)
                .setTitle(R.string.friends_remove)
                .setMessage(context.getString(R.string.friends_remove_confirm, p.name))
                .setPositiveButton(R.string.remove, (d, which) -> {
                    Friends.remove(p.id);
                    if (after != null) {
                        after.run();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
