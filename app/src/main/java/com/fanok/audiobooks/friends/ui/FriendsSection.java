package com.fanok.audiobooks.friends.ui;

import android.app.Activity;
import android.app.SearchManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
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
import android.widget.CompoundButton;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.AttrRes;
import androidx.annotation.ColorInt;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.GridSpacingItemDecoration;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.activity.MainActivity;
import com.fanok.audiobooks.activity.SearchableActivity;
import com.fanok.audiobooks.databinding.FriendsListBinding;
import com.fanok.audiobooks.databinding.FriendsNameDialogBinding;
import com.fanok.audiobooks.fragment.BooksFragment;
import com.fanok.audiobooks.friends.Alerts;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.policy.ParentalControl;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.util.RussianResources;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.navigation.NavigationView;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.tabs.TabLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * «Сеть друзей» in the app: one drawer entry, its four sub-sections on tabs under the toolbar (Друзья · Лента · В сети
 * · Профиль, counting what waits there), the one chosen last remembered; until the user has joined, the first entry.
 * Over them go a friend's screen, a chat, «Добавить друга» and the connection's details. The rest are what the screens
 * share: the dialogs, the avatar, a friend's book, the line at the bottom that says what was done and takes it back.
 */
public final class FriendsSection {

    /** The tag every sub-section is shown under: switching keeps the back stack as it is. */
    public static final String TAG = "friends";
    /** A friend's screen, pushed over the section: this and the friend's id. */
    static final String FRIEND = "friend:";
    /** A second copy of it, over that friend's chat, while the first is further down the way back. */
    private static final String OVER = "+";
    /** The friends list a notification leads to over a screen of the section (a chat): Back returns to that screen. */
    private static final String REQUESTS = "friends_requests";
    /** A chat's screen, pushed over the section: this and the friend's id. */
    static final String CHAT = "chat:";
    /** «Добавить друга» and the connection's details, pushed over the section. */
    private static final String ADD = "friends_add", NET = "friends_net";
    /**
     * The sub-sections; the numbers are the remembered ones (2 was «Добавить друга», a sub-section before the tabs:
     * remembered, it opens Друзья), the tabs show them in {@link #ORDER} under {@link #TITLES}.
     */
    static final int FRIENDS = 0, FEED = 1, PROFILE = 3, AROUND = 4;
    private static final int[] ORDER = {FRIENDS, FEED, AROUND, PROFILE};
    private static final int[] TITLES = {R.string.friends_tab_friends, R.string.friends_tab_feed,
            R.string.friends_tab_around, R.string.friends_tab_profile};
    /** How long a person just declined or removed stays out of sight once that was sent to the network. */
    private static final long HIDDEN_MS = 10_000;
    /** The sub-section chosen last; written once the user has joined, so its absence also means "never joined here". */
    private static final String PREF = "friends_section";
    /** The address of a book row waiting for its card ({@link #placeholder}): no site's. */
    private static final String PLACEHOLDER = "friends-card:";
    /** The avatars' colours: DefaultCover's muted hues, each readable with white on every theme's background. */
    private static final int[] AVATARS = {0xFF5E6D83, 0xFF8A6B60, 0xFF547874, 0xFF7E6783, 0xFF6A7C5A, 0xFF86626B,
            0xFF6E6A8A, 0xFF86785B};

    /** The screens showing the open listeners now (main thread): two meet while one sub-section replaces another. */
    private static int around;
    /** A tab was chosen with a remote's focus on it: the tabs of the screen coming take the focus back. */
    private static boolean refocus;
    /**
     * What may still be taken back (a request declined or taken back, a friend removed), for every list a person
     * shows in (main thread): they are out of sight at once.
     */
    private static final Pending pending = new Pending();
    /** How each person related to me when a screen of the section last drew (null: not seen yet): {@link #befriended}. */
    @Nullable
    private static Map<String, Friends.Relation> relations;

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
     * Where a notification's tap leads ({@link Alerts#EXTRA_TARGET}, {@link Alerts#EXTRA_PEER}): the friends list
     * with the requests on top, a chat ({@link #openChat}), a friend's screen, «Добавить друга». Nothing of the way
     * back is thrown away: a destination already on screen is left as it is, and any other goes over the screen on
     * top (a chat open stays under the chat a notification leads to), so Back returns to it. Only when the section is
     * nowhere in the way back does the friends list go in first, for Back to lead to from a chat. Until the user is
     * in, the section's first entry.
     */
    public static void route(@NonNull MainActivity activity, @Nullable String target, @Nullable String id) {
        if (Friends.me().phase != Friends.Phase.READY) {
            activity.openSection(R.id.nav_friends);
            return;
        }
        FragmentManager screens = activity.getSupportFragmentManager();
        boolean friend = false;
        for (Friends.Person p : Friends.people()) {
            friend |= p.id.equals(id) && p.relation == Friends.Relation.FRIEND;
        }
        boolean chat = friend && Alerts.TARGET_CHAT.equals(target);
        boolean page = friend && Alerts.TARGET_FRIEND.equals(target);
        boolean add = Alerts.TARGET_ADD.equals(target);
        Fragment top = screens.findFragmentById(R.id.container);
        boolean there = screens.findFragmentByTag(TAG) != null || screens.findFragmentByTag(REQUESTS) != null;
        if (!chat && !page && !add) { // the requests; or someone who is a friend no more
            if (top != null && (TAG.equals(top.getTag()) || REQUESTS.equals(top.getTag()))) {
                if (!(top instanceof FriendsListFragment)) {
                    activity.switchFavorites(create(FRIENDS)); // another tab of the section: Друзья in its place
                }
            } else {
                activity.showFragment(create(FRIENDS), there ? REQUESTS : TAG);
            }
            return;
        }
        if (!there) {
            activity.showFragment(create(FRIENDS), TAG);
            screens.executePendingTransactions();
        }
        if (chat) {
            openChat(activity, id);
        } else if (page) {
            activity.showFragment(FriendFragment.newInstance(id), FRIEND + id);
        } else {
            activity.showFragment(new AddFragment(), ADD);
        }
    }

    /**
     * THE way to a friend's chat (notifications, «Написать»): every chat target goes through here. Its tag names the
     * friend, so the chat already on top is left as it is and an older copy of it leaves the back stack.
     */
    public static void openChat(@NonNull MainActivity activity, @NonNull String id) {
        activity.showFragment(ChatFragment.newInstance(id), CHAT + id);
    }

    /** The chat with {@code id} over the screen {@code from}; Back returns to it. */
    static void showChat(@NonNull Fragment from, @NonNull String id) {
        MainActivity activity = main(from);
        if (activity != null) {
            openChat(activity, id);
        }
    }

    /** «Добавить друга» over the screen {@code from}; Back returns to it. */
    static void showAdd(@NonNull Fragment from) {
        MainActivity activity = main(from);
        if (activity != null) {
            activity.showFragment(new AddFragment(), ADD);
        }
    }

    /** The connection's details («Подробнее» of the profile) over the screen {@code from}. */
    static void showNet(@NonNull Fragment from) {
        MainActivity activity = main(from);
        if (activity != null) {
            activity.showFragment(new NetFragment(), NET);
        }
    }

    /** The app's main screen {@code fragment} is on; null for none (detached, another activity). */
    @Nullable
    private static MainActivity main(@NonNull Fragment fragment) {
        Activity activity = fragment.getActivity();
        return activity instanceof MainActivity ? (MainActivity) activity : null;
    }

    /** Whether {@code screen} belongs to the friends section (a sub-section, a friend's screen, the first entry). */
    public static boolean shows(@Nullable Fragment screen) {
        return screen instanceof FriendsScreen;
    }

    /** The friend requests waiting for an answer. */
    static int requests() {
        int n = 0;
        for (Friends.Person p : people()) {
            n += p.relation == Friends.Relation.INCOMING ? 1 : 0;
        }
        return n;
    }

    /**
     * Friends and requests both ways as the screens show them: without those just declined, taken back or removed
     * ({@link #later}), who are out of sight at once.
     */
    @NonNull
    static List<Friends.Person> people() {
        List<Friends.Person> all = Friends.people();
        if (pending.isEmpty()) {
            return all;
        }
        long now = System.currentTimeMillis();
        Map<String, Friends.Relation> there = new HashMap<>();
        List<Friends.Person> out = new ArrayList<>();
        for (Friends.Person p : all) {
            there.put(p.id, p.relation);
            if (!pending.hides(p.id, p.relation, now)) {
                out.add(p);
            }
        }
        pending.settle(there, now); // done by the network, or not done in time: no longer held back
        return out;
    }

    /** {@code id} was just declined, taken back or removed: out of sight, while «Отменить» may still bring them back. */
    static boolean hidden(@NonNull String id) {
        return pending.has(id, System.currentTimeMillis());
    }

    /** The person {@code id} among {@link #people}; null for none. */
    @Nullable
    static Friends.Person person(@NonNull String id) {
        for (Friends.Person p : people()) {
            if (p.id.equals(id)) {
                return p;
            }
        }
        return null;
    }

    static boolean hasFriends() {
        for (Friends.Person p : people()) {
            if (p.relation == Friends.Relation.FRIEND) {
                return true;
            }
        }
        return false;
    }

    static boolean joinedHere(@NonNull Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context).contains(PREF);
    }

    static int remembered(@NonNull Context context) {
        int section = PreferenceManager.getDefaultSharedPreferences(context).getInt(PREF, FRIENDS);
        return index(section) < 0 ? FRIENDS : section;
    }

    /** The place of {@code section} among the tabs; -1 for none of them. */
    private static int index(int section) {
        for (int i = 0; i < ORDER.length; i++) {
            if (ORDER[i] == section) {
                return i;
            }
        }
        return -1;
    }

    @NonNull
    private static Fragment create(int section) {
        switch (section) {
            case FEED:
                return new FeedFragment();
            case AROUND:
                return new AroundFragment();
            case PROFILE:
                return new ProfileFragment();
            default:
                return new FriendsListFragment();
        }
    }

    /** {@code section} in place of the screen on top, under the same tag; {@code remember}: the drawer opens it next. */
    static void show(@Nullable Fragment from, int section, boolean remember) {
        MainActivity activity = from == null ? null : main(from);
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
     * The tabs for {@code owner}, the sub-section {@code section}, under the toolbar (in the activity's app bar), the
     * toolbar's title the section's name. One row of tabs: the screen coming in takes it over before the one leaving
     * lets it go, so a remote's focus stays on the tab chosen. Друзья counts the requests to answer and the unread
     * messages, Лента what is new in it ({@link #counters}).
     */
    static void install(@NonNull Fragment owner, int section) {
        MainActivity activity = main(owner);
        AppBarLayout bar = activity == null ? null : activity.findViewById(R.id.app_bar);
        if (bar == null) {
            return;
        }
        activity.setTitle(R.string.menu_friends);
        TabLayout found = bar.findViewById(R.id.friendsTabs);
        TabLayout tabs = found != null ? found
                : (TabLayout) LayoutInflater.from(bar.getContext()).inflate(R.layout.friends_tabs, bar, false);
        if (found == null) {
            int text = color(bar.getContext(), R.attr.colorItemMenu);
            tabs.setTabTextColors(ColorUtils.setAlphaComponent(text, 0xB8), text);
            tabs.setTabRippleColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(text, 0x40)));
            for (int ignored : ORDER) {
                tabs.addTab(tabs.newTab(), false);
            }
            bar.addView(tabs);
        }
        tabs.setTag(owner);
        tabs.clearOnTabSelectedListeners();
        TabLayout.Tab chosen = tabs.getTabAt(Math.max(0, index(section)));
        tabs.selectTab(chosen);
        counters(owner);
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                int picked = ORDER[tab.getPosition()];
                if (picked == section) {
                    return;
                }
                boolean focused = tab.view.hasFocus();
                // posted: the tabs are in the middle of telling their listeners
                tabs.post(() -> {
                    if (tabs.getTag() != owner || owner.getView() == null) {
                        return;
                    }
                    refocus = focused;
                    show(owner, picked, true);
                    if (tabs.getTag() == owner) { // refused (the state saved): the tab of the screen still shown
                        refocus = false;
                        tabs.selectTab(chosen);
                    }
                });
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });
        if (refocus && chosen != null) {
            tabs.post(chosen.view::requestFocus);
        }
        refocus = false;
    }

    /** Takes the tabs down if {@code owner} still has them (a screen of the four that came in took them over). */
    static void uninstall(@NonNull Fragment owner) {
        TabLayout tabs = tabs(owner);
        if (tabs != null && tabs.getParent() instanceof ViewGroup) {
            ((ViewGroup) tabs.getParent()).removeView(tabs);
        }
    }

    /** The tabs {@code owner} has; null when it has none. */
    @Nullable
    private static TabLayout tabs(@NonNull Fragment owner) {
        Activity activity = owner.getActivity();
        TabLayout tabs = activity == null ? null : activity.findViewById(R.id.friendsTabs);
        return tabs != null && tabs.getTag() == owner ? tabs : null;
    }

    /**
     * The tabs' texts as things are now, from a screen's redraw: «Друзья 3» (requests and unread messages, spelt out
     * for TalkBack), «Лента 2» (what is new in it).
     */
    static void counters(@NonNull Fragment owner) {
        TabLayout tabs = tabs(owner);
        if (tabs == null) {
            return;
        }
        Context context = tabs.getContext();
        FriendsBadge badge = FriendsBadge.now();
        for (int i = 0; i < ORDER.length && i < tabs.getTabCount(); i++) {
            TabLayout.Tab tab = tabs.getTabAt(i);
            String name = context.getString(TITLES[i]);
            String count = ORDER[i] == FRIENDS ? badge.count() : ORDER[i] == FEED ? FriendsTexts.unread(Friends.fresh())
                    : "";
            String text = count.isEmpty() ? name : context.getString(R.string.friends_tab_counted, name, count);
            String spoken = count.isEmpty() ? name : ORDER[i] == FEED
                    ? context.getString(R.string.friends_tab_feed_news, name)
                    : badge.description(context, name);
            if (tab != null && !text.contentEquals(String.valueOf(tab.getText()))) {
                tab.setText(text);
            }
            if (tab != null && !spoken.contentEquals(String.valueOf(tab.getContentDescription()))) {
                tab.setContentDescription(spoken);
            }
        }
    }

    /** The drawer, or the side menu of a tablet or TV, marks the section as the one on screen. */
    static void highlight(@NonNull Fragment screen) {
        MainActivity activity = main(screen);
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
        MainActivity activity = main(from);
        if (activity != null) {
            activity.showFragment(FriendFragment.newInstance(id), FRIEND + id);
        }
    }

    /**
     * The friend's screen from their chat (its title, its menu). When the chat was opened from that screen («Написать»
     * there) it is right beneath: back to it. Else it goes over the chat, which stays in the way back; a copy of the
     * screen further down stays where it is too (this one goes in under a name of its own, so opening it pops
     * nothing).
     */
    static void showFriendOfChat(@NonNull Fragment chat, @NonNull String id) {
        MainActivity activity = main(chat);
        FragmentManager screens = activity == null ? null : activity.getSupportFragmentManager();
        if (screens == null || screens.isStateSaved()) {
            return;
        }
        String page = FRIEND + id;
        int n = screens.getBackStackEntryCount();
        if (n >= 2 && (CHAT + id).equals(screens.getBackStackEntryAt(n - 1).getName())
                && page.equals(screens.getBackStackEntryAt(n - 2).getName())) {
            screens.popBackStack();
            return;
        }
        activity.showFragment(FriendFragment.newInstance(id), screens.findFragmentByTag(page) == null ? page
                : page + OVER);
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
     * The quiet row of a book whose card has not come yet: the app's book row, its default cover and «Загружается…»
     * for a title, under an address of its own (no site's), so it opens nothing and its real row replaces it.
     */
    @NonNull
    static BookPOJO placeholder(@NonNull Context context, @NonNull String ref) {
        BookPOJO pojo = new BookPOJO();
        pojo.setUrl(PLACEHOLDER + ref);
        pojo.setName(context.getString(R.string.friends_card_loading));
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
        MainActivity activity = main(from);
        if (activity != null) {
            activity.showBooksActivity(book);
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
            MainActivity activity = main(owner);
            if (result.getResultCode() == Activity.RESULT_OK && url != null && activity != null) {
                String tag = data.getStringExtra("tag");
                activity.showFragment(BooksFragment.newInstance(url, R.string.menu_audiobooks,
                        data.getStringExtra("name"), Consts.MODEL_BOOKS), tag == null ? "searchebleBooks" : tag);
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

    /**
     * A TV remote's menu key on a book row of {@code list} opens its menu, as a long press does; TalkBack offers the
     * same as the row's action «Действия».
     */
    static void menuKey(@NonNull RecyclerView list) {
        list.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View row) {
                View body = row.findViewById(R.id.contentConteiner); // what takes the clicks of the app's book row
                if (body != null) {
                    body.setOnKeyListener((v, keyCode, event) -> keyCode == KeyEvent.KEYCODE_MENU
                            && (event.getAction() != KeyEvent.ACTION_UP || v.performLongClick()));
                    // TalkBack names what the long press opens, in its menu of actions
                    ViewCompat.replaceAccessibilityAction(body,
                            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                            body.getContext().getString(R.string.friends_more), null);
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
        if (!me.code.isEmpty()) {
            copy(context, context.getString(R.string.friends_me_title), me.nick + " " + me.code);
        }
    }

    /** {@code text} to the clipboard; «Скопировано» as a toast below Android 13, which confirms a copy itself. */
    static void copy(@NonNull Context context, @NonNull String label, @NonNull String text) {
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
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
        TextWatcher check = afterText(s -> {
            boolean tooLong = FriendsTexts.nameTooLong(s.toString());
            binding.nameLayout.setError(tooLong ? context.getString(R.string.friends_name_too_long) : null);
            ok.setEnabled(!tooLong && (helper != 0 || FriendsTexts.nameFits(s.toString())));
        });
        binding.name.addTextChangedListener(check);
        check.afterTextChanged(binding.name.getText());
    }

    /** A watcher of a field that only cares what it holds once changed. */
    @NonNull
    static TextWatcher afterText(@NonNull Consumer<Editable> changed) {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                changed.accept(s);
            }
        };
    }

    /** The switch {@code view} as the network says, without telling {@code listener} back. */
    static void setQuietly(@NonNull CompoundButton view, boolean on,
            @NonNull CompoundButton.OnCheckedChangeListener listener) {
        view.setOnCheckedChangeListener(null);
        view.setChecked(on);
        view.setOnCheckedChangeListener(listener);
    }

    /**
     * Sets {@code text} on {@code view} only when it differs: a live region reads a change aloud, not every redraw.
     * Whether it was set.
     */
    static boolean setIfChanged(@NonNull TextView view, @NonNull CharSequence text) {
        if (text.toString().contentEquals(view.getText())) {
            return false;
        }
        view.setText(text);
        return true;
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

    /**
     * A line at the bottom of the activity's screen (its Snackbar: read aloud as it shows, the action in the friends'
     * accent on every theme): what came of something the user did. Null when the activity has no screen to put it on.
     */
    @Nullable
    static Snackbar snack(@Nullable Activity activity, @NonNull CharSequence text) {
        View anchor = activity == null ? null : activity.findViewById(R.id.container);
        if (anchor == null) {
            return null;
        }
        Snackbar bar = Snackbar.make(anchor, text, Snackbar.LENGTH_LONG);
        bar.setActionTextColor(color(anchor.getContext(), R.attr.hrefColor));
        return bar;
    }

    /** Says {@code text} at the bottom of the screen of {@code from}. */
    static void say(@Nullable Fragment from, @NonNull CharSequence text) {
        Snackbar bar = snack(from == null ? null : from.getActivity(), text);
        if (bar != null) {
            bar.show();
        }
    }

    /**
     * Declines the request of {@code p}, takes my request to them back, or removes the friend, by what {@code p} is:
     * out of sight at once, {@code said} with «Отменить» at the bottom, and sent to the network when that line goes
     * (by itself, swiped away, pushed out by another, or with its screen). One action a person ({@link Pending}): a
     * second tap on them, in whatever list, does nothing while the first is under way, and a line answers for its
     * own action only. What is sent names the relation it was decided on: the network's thread does nothing if it is
     * another by then ({@link Friends#end}).
     */
    static void later(@NonNull Fragment from, @NonNull Friends.Person p, @NonNull CharSequence said) {
        Activity activity = from.getActivity();
        Pending.Action action = pending.begin(p.id, p.relation, System.currentTimeMillis());
        if (action == null) {
            return; // under way already: its own line offers «Отменить»
        }
        Snackbar bar = snack(activity, said);
        if (bar == null) { // no screen to offer «Отменить» on: done at once
            commit(action);
            return;
        }
        redraw(activity);
        bar.setAction(R.string.friends_undo, v -> {
        }).addCallback(new Snackbar.Callback() {
            @Override
            public void onDismissed(Snackbar transientBottomBar, int event) {
                if (event == DISMISS_EVENT_ACTION) {
                    pending.undo(action);
                } else {
                    commit(action);
                }
                redraw(activity);
            }
        }).show();
    }

    /** {@code action}'s line went without «Отменить»: sent to the network, unless it is too late for it. */
    private static void commit(@NonNull Pending.Action action) {
        if (pending.commit(action, System.currentTimeMillis(), HIDDEN_MS)) {
            Friends.end(action.id, action.was);
        }
    }

    /** The section's screen on top of {@code activity} draws again: who is out of sight changed. */
    private static void redraw(@Nullable Activity activity) {
        Fragment top = activity instanceof MainActivity && !activity.isDestroyed()
                ? ((MainActivity) activity).getSupportFragmentManager().findFragmentById(R.id.container) : null;
        if (top instanceof FriendsScreen && top.getView() != null) {
            ((FriendsScreen) top).renderIn(0);
        }
    }

    /** "Удалить из друзей": gone at once, «Отменить» for a few seconds ({@link #later}). */
    static void remove(@NonNull Fragment from, @NonNull Friends.Person p) {
        later(from, p, from.getString(R.string.friends_removed, p.name));
    }

    /**
     * From every redraw of the section's screens: «Алиса теперь ваш друг» with «Написать» when a request, theirs or
     * mine, became a friendship since the last one (accepted here, by them, by a code, or two requests crossing).
     * The first redraw only remembers how things are.
     */
    static void befriended(@NonNull FriendsScreen screen) {
        if (Friends.me().phase != Friends.Phase.READY) {
            return;
        }
        Map<String, Friends.Relation> now = new HashMap<>();
        Friends.Person made = null;
        for (Friends.Person p : Friends.people()) {
            now.put(p.id, p.relation);
            Friends.Relation was = relations == null ? null : relations.get(p.id);
            if (p.relation == Friends.Relation.FRIEND
                    && (was == Friends.Relation.INCOMING || was == Friends.Relation.OUTGOING)) {
                made = p;
            }
        }
        relations = now;
        Snackbar bar = made == null || !screen.isResumed() ? null
                : snack(screen.getActivity(), screen.getString(R.string.friends_notify_friend, made.name));
        if (bar != null) {
            String id = made.id;
            bar.setAction(R.string.friends_notify_write, v -> {
                if (screen.getView() != null) {
                    showChat(screen, id);
                }
            }).show();
        }
    }

    /** The section left the screen: what happens to the requests meanwhile is the notifications' to tell. */
    static void left() {
        relations = null;
    }

    /** A colour of the theme ({@code attr}: colorPrimaryText, hrefColor…); grey if the theme has none. */
    @ColorInt
    static int color(@NonNull Context context, @AttrRes int attr) {
        TypedValue value = new TypedValue();
        return context.getTheme().resolveAttribute(attr, value, true) && value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT ? value.data : Color.GRAY;
    }

    /**
     * An empty list's text with up to two things to do about it ({@code first}, {@code second}: their names, 0 for
     * none), or, not {@code show}n, nothing.
     */
    static void empty(@NonNull FriendsListBinding b, boolean show, @StringRes int text, @StringRes int first,
            @Nullable Runnable firstAction, @StringRes int second, @Nullable Runnable secondAction) {
        b.empty.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) {
            return;
        }
        b.emptyText.setText(text);
        emptyAction(b.emptyAction, first, firstAction);
        emptyAction(b.emptyAction2, second, secondAction);
    }

    private static void emptyAction(@NonNull Button button, @StringRes int text, @Nullable Runnable action) {
        button.setVisibility(text != 0 && action != null ? View.VISIBLE : View.GONE);
        if (text != 0 && action != null) {
            button.setText(text);
            button.setOnClickListener(v -> action.run());
        }
    }

    /**
     * The six reactions in a row, each a target of 48 dp read aloud by its name; the one given now ({@code current},
     * "" none) is marked, and a tap on it takes it back: {@code picked} gets the emoji, or "" for that.
     */
    @NonNull
    static View reactions(@NonNull Context context, @NonNull String current, @NonNull Consumer<String> picked) {
        String[] emoji = context.getResources().getStringArray(R.array.friends_reactions);
        String[] names = context.getResources().getStringArray(R.array.friends_reaction_names);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        int size = Math.round(48 * context.getResources().getDisplayMetrics().density);
        TypedValue ripple = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        for (int i = 0; i < emoji.length && i < names.length; i++) {
            String one = emoji[i];
            boolean chosen = !current.isEmpty() && plain(current).equals(plain(one));
            TextView button = new TextView(context);
            button.setText(one);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            button.setTextColor(color(context, R.attr.colorPrimaryText));
            button.setGravity(Gravity.CENTER);
            button.setFocusable(true);
            button.setClickable(true);
            Drawable touch = ripple.resourceId == 0 ? null : ContextCompat.getDrawable(context, ripple.resourceId);
            button.setForeground(touch);
            if (chosen) { // marked by more than a colour: said so, too
                button.setBackgroundColor(ColorUtils.setAlphaComponent(color(context, R.attr.hrefColor), 0x55));
                button.setSelected(true);
            }
            button.setContentDescription(chosen ? context.getString(R.string.friends_reaction_chosen, names[i])
                    : names[i]);
            ViewCompat.setAccessibilityDelegate(button, new androidx.core.view.AccessibilityDelegateCompat() {
                @Override
                public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                        @NonNull AccessibilityNodeInfoCompat info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Button.class.getName());
                }
            });
            button.setOnClickListener(v -> picked.accept(chosen ? "" : one));
            row.addView(button, new LinearLayout.LayoutParams(0, size, 1f));
        }
        return row;
    }

    /** An emoji without its presentation selector: the heart with it and without it are one reaction. */
    @NonNull
    private static String plain(@NonNull String emoji) {
        return emoji.replace("\uFE0F", "");
    }

    /** «3 непрочитанных сообщения», by the Russian plural rules whatever the device's language. */
    @NonNull
    static String unreadSpoken(@NonNull Context context, int unread) {
        return RussianResources.of(context).getQuantityString(R.plurals.friends_badge_unread, unread, unread);
    }
}
