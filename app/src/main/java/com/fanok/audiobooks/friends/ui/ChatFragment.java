package com.fanok.audiobooks.friends.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.view.MenuProvider;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.databinding.FriendsChatBinding;
import com.fanok.audiobooks.fragment.FavoritesSwitcher;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.util.RussianDates;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.snackbar.Snackbar;
import io.reactivex.disposables.CompositeDisposable;

/**
 * A chat with a friend, over the section (tag {@code chat:<id>}; Back and the toolbar's arrow leave it). The toolbar's
 * title is the friend, under it where they are («слушает «Дюна»», «был(а) 2 ч назад»): a tap opens their screen. The
 * messages are {@link ChatAdapter}'s; an older page is read as the top comes near. While the chat shows, the network
 * keeps it lively ({@link Friends#setChatVisible}) and the friend's messages on screen are read
 * ({@link Friends#markRead}); a new one is read aloud. A tap or a long press on a message offers the reactions,
 * «Скопировать» and «Удалить у себя». The field keeps its text as the chat's draft; «Посоветовать книгу» picks a book
 * of mine, what is typed going with it as its note. The strip and the line under it say when there is no connection
 * («отправим, когда появится»), when another device of mine publishes (this one only reads) and when the friend's app
 * cannot read messages yet. The menu opens the friend's screen and clears the chat. A friend removed, the chat leaves.
 */
public final class ChatFragment extends FriendsScreen {

    private static final String ARG_ID = "id";
    private static final String STATE_PAGES = "pages";
    /** A text shorter than this is one part whatever it holds: counted only beyond. */
    private static final int COUNT_FROM = 100;
    /** The chat on screen now (main thread): one opened over another stays the one the network knows of. */
    @Nullable
    private static String visible;

    @Nullable
    private FriendsChatBinding binding;
    @Nullable
    private ChatAdapter adapter;
    @Nullable
    private LinearLayoutManager layout;
    @Nullable
    private CardWindow window;
    @Nullable
    private BottomSheetDialog sheet;
    private final CompositeDisposable work = new CompositeDisposable();
    /** The pages of the chat asked for ({@link ChatRows#older}). */
    private int pages = 1;
    /** The messages shown when the last page was asked for, and how many pages in a row added none to them. */
    private int askedWith;
    private int emptyPages;
    /** The draft is in the field (or the field restored its own text). */
    private boolean draftLoaded;
    /** The next messages are shown from the newest: the chat just opened, or I just wrote. */
    private boolean toEnd;
    /** As an update comes in: the list's end was in sight, and how many messages it had. */
    private boolean atEnd;
    private int shownBefore;
    /** Up to which row the friend's messages were told as read; the newest of theirs told aloud (-1: none yet). */
    private long readUpTo;
    private long announced = -1;
    /** The name the title was put up with. */
    private String titled = "";

    @NonNull
    static ChatFragment newInstance(@NonNull String id) {
        ChatFragment fragment = new ChatFragment();
        Bundle args = new Bundle();
        args.putString(ARG_ID, id);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    boolean pushed() {
        return true;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FriendsChatBinding b = FriendsChatBinding.inflate(inflater, container, false);
        binding = b;
        pages = savedInstanceState == null ? Math.max(1, pages) : savedInstanceState.getInt(STATE_PAGES, 1);
        draftLoaded = savedInstanceState != null; // the field restores what was typed
        toEnd = true;
        readUpTo = 0;
        announced = -1;
        titled = "";
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menu.add(Menu.NONE, R.id.friends_open_friend, Menu.NONE, R.string.friends_open_friend);
                menu.add(Menu.NONE, R.id.friends_chat_clear, Menu.NONE, R.string.friends_chat_clear);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                if (item.getItemId() == R.id.friends_open_friend) {
                    FriendsSection.showFriendOfChat(ChatFragment.this, id());
                    return true;
                }
                if (item.getItemId() == R.id.friends_chat_clear) {
                    clear();
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        ChatAdapter rows = new ChatAdapter(new ChatAdapter.Listener() {
            @Override
            public void onMessage(@NonNull Friends.Message message) {
                showSheet(message);
            }

            @Override
            public void onOpen(@NonNull Friends.Book book) {
                FriendsSection.openBook(ChatFragment.this, FriendsSection.pojo(book));
            }

            @Override
            public void onFavorite(@NonNull Friends.Book book) {
                favorite(book);
            }

            @Override
            public void onCopy(@NonNull Friends.Message message) {
                copy(message);
            }

            @Override
            public void onDelete(@NonNull Friends.Message message) {
                delete(message);
            }
        });
        adapter = rows;
        LinearLayoutManager manager = new LinearLayoutManager(requireContext());
        manager.setStackFromEnd(true); // a short chat sits over the field, a long one opens at its newest
        layout = manager;
        b.list.setLayoutManager(manager);
        b.list.setAdapter(rows);
        b.list.setItemAnimator(null); // a message's mark changes without a blink
        b.list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView list, int dx, int dy) {
                seen();
            }
        });
        window = new CardWindow(b.list, rows::waiting);
        b.input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                composer();
            }
        });
        b.send.setOnClickListener(v -> send());
        b.attach.setOnClickListener(v -> pickBook());
        b.emptyAction.setOnClickListener(v -> pickBook());
        TooltipCompat.setTooltipText(b.send, getText(R.string.friends_chat_send));
        TooltipCompat.setTooltipText(b.attach, getText(R.string.friends_recommend_book));
        return b.getRoot();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_PAGES, pages);
    }

    @Override
    public void onStart() {
        super.onStart();
        visible = id();
        Friends.setChatVisible(id()); // lively while it shows; its notification goes
    }

    @Override
    public void onStop() {
        if (id().equals(visible)) { // not when another chat came over this one already
            visible = null;
            Friends.setChatVisible(null);
        }
        if (binding != null && draftLoaded) {
            Friends.setDraft(id(), String.valueOf(binding.input.getText()).trim());
        }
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
        if (adapter != null) {
            adapter.close();
        }
        FavoritesSwitcher.uninstall(this);
        adapter = null;
        layout = null;
        window = null;
        binding = null;
        super.onDestroyView();
    }

    @NonNull
    private String id() {
        return String.valueOf(requireArguments().getString(ARG_ID));
    }

    @Override
    void render() {
        FriendsChatBinding b = binding;
        if (b == null || adapter == null || window == null) {
            return;
        }
        Friends.Person p = FriendsSection.person(id());
        if (p == null || p.relation != Friends.Relation.FRIEND) {
            if (Friends.joined()) { // removed here or by them: back to where the chat was opened from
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
        title(p, FriendsTexts.chatPresence(context, p, FriendsSection.book(context, p), now));
        StatusStrip.bind(b.strip, true);
        Friends.Dialog dialog = Friends.dialog(p.id);
        String old = dialog.oldApp ? getString(R.string.friends_chat_old_app, p.name) : "";
        if (!old.contentEquals(b.oldApp.getText())) {
            b.oldApp.setText(old);
        }
        b.oldApp.setVisibility(dialog.oldApp ? View.VISIBLE : View.GONE);
        if (!draftLoaded) {
            draftLoaded = true;
            if (b.input.length() == 0 && !dialog.draft.isEmpty()) {
                b.input.setText(dialog.draft);
                b.input.setSelection(b.input.length());
            }
        }
        composer();

        // read, laid out and compared off the main thread; put on screen between the two halves below
        String friend = p.id;
        String name = p.name;
        int wanted = pages;
        boolean none = dialog.last == null; // as the list of chats knows it: the page may still be on its way
        ChatAdapter rows = adapter;
        rows.submit(() -> Friends.chat(friend, wanted), name, now, () -> {
            atEnd = toEnd || !b.list.canScrollVertically(1);
            shownBefore = rows.messages();
        }, () -> shown(b, rows, name, none));
    }

    /** An update of the messages is on screen: the newest in sight if it was, the new one read aloud, the seen read. */
    private void shown(@NonNull FriendsChatBinding b, @NonNull ChatAdapter rows, @NonNull String name, boolean none) {
        if (binding != b || adapter != rows || window == null) {
            return;
        }
        if (rows.messages() > shownBefore) {
            toEnd = false;
        }
        if (atEnd && rows.getItemCount() > 0) {
            b.list.scrollToPosition(rows.getItemCount() - 1);
        }
        b.empty.setVisibility(rows.messages() == 0 && none ? View.VISIBLE : View.GONE);
        Friends.Message newest = rows.newestTheirs();
        if (newest != null && announced >= 0 && newest.last > announced && isResumed()) {
            b.list.announceForAccessibility(getString(R.string.friends_chat_incoming, name,
                    ChatAdapter.body(requireContext(), newest)));
        }
        if (rows.messages() > 0 || none) { // the page is in: what comes after it is new
            announced = Math.max(announced, newest == null ? 0 : newest.last);
        }
        window.schedule();
        b.list.post(this::seen);
    }

    /**
     * The friend on the toolbar, where they are under the name; a tap opens their screen (said so to TalkBack, with
     * where they are).
     */
    private void title(@NonNull Friends.Person p, @NonNull String presence) {
        if (!p.name.equals(titled)) {
            titled = p.name;
            FavoritesSwitcher.install(this, R.drawable.ic_friends_chat, p.name, p.name,
                    (activity, anchor, arrow) -> FriendsSection.showFriendOfChat(this, id()));
        }
        if (!FavoritesSwitcher.setSubtitle(this, presence)) {
            return; // another screen has the toolbar now
        }
        View switcher = requireActivity().findViewById(R.id.favoritesSwitcher);
        if (switcher != null && switcher.getTag() == this) {
            View arrow = switcher.findViewById(R.id.favoritesSwitcherArrow);
            arrow.setVisibility(View.GONE); // it opens a screen, not a menu
            String said = getString(R.string.friends_chat_title_desc, p.name, presence);
            if (!said.contentEquals(String.valueOf(switcher.getContentDescription()))) {
                switcher.setContentDescription(said);
            }
        }
    }

    /**
     * What is on screen changed (a scroll, a redraw): the friend's messages shown are read, and near the top an older
     * page is asked for.
     */
    private void seen() {
        FriendsChatBinding b = binding;
        if (b == null || adapter == null || layout == null || !getLifecycle().getCurrentState()
                .isAtLeast(Lifecycle.State.STARTED)) {
            return;
        }
        long upTo = adapter.readUpTo(layout.findLastVisibleItemPosition());
        if (upTo > readUpTo) {
            readUpTo = upTo;
            Friends.markRead(id(), upTo);
        }
        // the headings are few: the first row on screen is near enough the first message on it
        boolean more = Friends.chatHasMore(id(), pages);
        int count = adapter.messages();
        int empty = count > askedWith ? 0 : emptyPages + 1; // the page last asked for came full, adding none to show
        if (ChatRows.older(layout.findFirstVisibleItemPosition(), count, more, empty)) {
            emptyPages = empty;
            askedWith = count;
            pages++;
            renderIn(0); // the redraw asks the facade for it, off the main thread
        }
    }

    /** The field as it is typed in: a long text counts its parts, one too long cannot be sent. */
    private void composer() {
        FriendsChatBinding b = binding;
        if (b == null) {
            return;
        }
        boolean held = Friends.chatHeld(); // written here, it waits ⏱ (the strip offers «Использовать здесь»)
        b.input.setHint(held ? R.string.friends_chat_passive_hint : R.string.friends_notify_reply_hint);
        String text = String.valueOf(b.input.getText()).trim();
        int parts = text.length() < COUNT_FROM ? 1 : Friends.textParts(text);
        boolean tooLong = parts > Friends.MAX_PARTS;
        b.counter.setVisibility(parts > 1 ? View.VISIBLE : View.GONE);
        if (parts > 1) {
            String shown = tooLong ? getString(R.string.friends_chat_too_long)
                    : getString(R.string.friends_chat_parts, parts, Friends.MAX_PARTS);
            if (!shown.contentEquals(b.counter.getText())) { // a live region: said when it changes
                b.counter.setText(shown);
                b.counter.setContentDescription(tooLong ? getString(R.string.friends_chat_too_long_desc)
                        : getString(R.string.friends_chat_parts_desc, parts, Friends.MAX_PARTS));
                b.counter.setTextColor(FriendsSection.color(requireContext(), tooLong ? R.attr.deleteColor
                        : R.attr.subTextColor));
            }
        }
        boolean can = !text.isEmpty() && !tooLong;
        b.send.setEnabled(can);
        b.send.setAlpha(can ? 1f : 0.4f);
    }

    private void send() {
        FriendsChatBinding b = binding;
        if (b == null || !b.send.isEnabled()) {
            return;
        }
        Friends.send(id(), String.valueOf(b.input.getText()).trim());
        b.input.setText("");
        toEnd = true;
    }

    /**
     * «Посоветовать книгу»: a book of mine picked from the one playing, the favourites and the history; what is typed
     * goes with it as its note when it fits one, else stays in the field.
     */
    private void pickBook() {
        if (binding == null) {
            return;
        }
        if (sheet != null) {
            sheet.dismiss();
        }
        sheet = RecommendSheet.books(this, work::add, this::recommend);
    }

    private void recommend(@NonNull BookPOJO book) {
        FriendsChatBinding b = binding;
        if (b == null || book.getUrl() == null) {
            return;
        }
        String typed = String.valueOf(b.input.getText()).trim();
        boolean note = !typed.isEmpty() && Friends.textParts(typed) <= 1;
        Friends.recommend(id(), book.getUrl(), book, note ? typed : "");
        if (note) {
            b.input.setText("");
        }
        toEnd = true;
    }

    private void favorite(@NonNull Friends.Book book) {
        Context context = requireContext();
        work.add(FriendBooks.addFavorite(context, FriendsSection.pojo(book), in -> say(getString(in
                ? R.string.book_desc_book_on : R.string.friends_favorite_failed))));
    }

    /** A line over the field, not on it. */
    private void say(@NonNull CharSequence text) {
        Snackbar bar = binding == null ? null : FriendsSection.snack(getActivity(), text);
        if (bar != null) {
            bar.setAnchorView(binding.composer).show();
        }
    }

    private void copy(@NonNull Friends.Message m) {
        Context context = requireContext();
        FriendsSection.copy(context, getString(R.string.friends_notify_reply_hint),
                m.kind == Friends.Kind.TEXT ? m.text : ChatAdapter.body(context, m));
    }

    private void delete(@NonNull Friends.Message m) {
        Friends.deleteLocal(id(), m.id);
        say(getString(R.string.friends_chat_deleted));
    }

    /** A message's actions: the reactions in a row (mine marked; a tap on it takes it back), copy, delete here. */
    @SuppressLint("InflateParams")
    private void showSheet(@NonNull Friends.Message m) {
        Friends.Person p = FriendsSection.person(id());
        if (binding == null || p == null) {
            return;
        }
        if (sheet != null) {
            sheet.dismiss();
        }
        Context context = requireContext();
        View view = getLayoutInflater().inflate(R.layout.bottom_sheet_person_menu, null);
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        dialog.setContentView(view);
        sheet = dialog;
        dialog.setOnDismissListener(d -> {
            if (sheet == dialog) {
                sheet = null;
            }
        });
        ((TextView) view.findViewById(R.id.personName)).setText(FriendsTexts.join(
                m.mine ? getString(R.string.friends_notify_me) : p.name, RussianDates.time(m.at)));
        TextView what = view.findViewById(R.id.personDesc);
        what.setMaxLines(3);
        what.setText(ChatAdapter.body(context, m));
        ViewGroup actions = view.findViewById(R.id.personActions);
        // a reaction names a message by its number: a text or a book (one written while held waits as ever)
        boolean reacts = m.kind == Friends.Kind.TEXT || m.kind == Friends.Kind.BOOK;
        if (reacts) {
            actions.addView(FriendsSection.reactions(context, m.myReaction, emoji -> {
                dialog.dismiss();
                Friends.react(id(), m.id, emoji);
            }));
        }
        FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_file_copy, getString(R.string.friends_copy),
                () -> copy(m));
        FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_delete,
                getString(R.string.friends_chat_delete), () -> delete(m));
        dialog.show();
    }

    /** «Очистить переписку», asked first: it cannot be taken back. */
    private void clear() {
        Friends.Person p = FriendsSection.person(id());
        if (p == null) {
            return;
        }
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.friends_chat_clear)
                .setMessage(getString(R.string.friends_chat_clear_confirm, p.name))
                .setPositiveButton(R.string.friends_chat_clear_do, (d, which) -> Friends.clearChat(p.id))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
