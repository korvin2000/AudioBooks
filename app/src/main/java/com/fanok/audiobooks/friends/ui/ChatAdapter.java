package com.fanok.audiobooks.friends.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.BooksListAddapter;
import com.fanok.audiobooks.databinding.FriendsBubbleBinding;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.util.RussianDates;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * The rows of a chat, oldest first: a day's heading over its messages, then the bubbles: theirs at the start on the
 * cards' colour, mine at the end on a quarter of the friends' accent over the screen's background (colorPrimaryText
 * reads on both in the light, dark and black themes); one side's messages a few minutes apart sit close
 * ({@link ChatRows}). A text (a long one's parts already one); a book advised, as its cover, title and author with
 * «Открыть» and «В избранное», «Загружается…» until its card comes; a reaction to a book of the feed as a line; what
 * a later app wrote as «Обновите приложение…». Under it the reactions of both sides, the time and, for mine, ⏱ / ✓ /
 * ✓✓. A bubble takes a tap, a long press, a remote's focus (a ring in the accent) and its menu key; all it shows is
 * read aloud as one sentence, its mark in words («в очереди», «отправлено», «доставлено»); a book parental control
 * keeps back is named nowhere (the bubble, what is read aloud, copied or announced). Rows are keyed by their
 * message, so an update moves only what changed and the scroll stays; an update is read from the facade, laid out and
 * compared off the main thread, and only the newest one is put on screen ({@link #submit}).
 */
final class ChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    interface Listener {
        /** A tap, a long press or the menu key on a message: its actions. */
        void onMessage(@NonNull Friends.Message message);

        void onOpen(@NonNull Friends.Book book);

        void onFavorite(@NonNull Friends.Book book);

        /** TalkBack's own actions of a message. */
        void onCopy(@NonNull Friends.Message message);

        void onDelete(@NonNull Friends.Message message);
    }

    private static final String TAG = "ChatAdapter";
    private static final int DAY = 0, MESSAGE = 1;
    /** Where the chats' rows are prepared: one thread, so updates are worked through in the order they were asked. */
    private static final Executor WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "friends-chat-rows");
        thread.setDaemon(true);
        return thread;
    });
    private static final int[] DELIVERY = {R.drawable.ic_clock, R.drawable.ic_check, R.drawable.ic_check_all};

    /** A row: a day's heading ({@code message} null) or a message; {@code shown} is all it draws from. */
    private static final class Row {
        final long id;
        @Nullable
        final Friends.Message message;
        final long at;
        final boolean head;
        final String shown;

        Row(long id, @Nullable Friends.Message message, long at, boolean head, String shown) {
            this.id = id;
            this.message = message;
            this.at = at;
            this.head = head;
            this.shown = shown;
        }
    }

    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private List<Row> rows = new ArrayList<>();
    private int messages;
    /** One of the friend's messages on screen is unread: only then is "read up to" worked out as the list scrolls. */
    private boolean unread;
    private String friend = "";
    private long now;
    /** The update asked for last (main thread): an older one that comes in after it is dropped. */
    private int asked;
    private boolean closed;

    ChatAdapter(@NonNull Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    /**
     * The chat anew: {@code source} gives its messages in the order they came (the facade's getter, which attaches
     * the cards); it is called, the rows are laid out and compared with those on screen on a worker, and the result is
     * put on screen on the main thread between {@code before} (what the list looks like now: is its end in sight?)
     * and {@code after} (scroll, read, announce). Of several updates under way only the one asked for last is put on
     * screen: each is compared with the rows on screen when it was asked, and those change only here. {@code name}
     * is the friend's, {@code at} the time the days are told from.
     */
    void submit(@NonNull Supplier<List<Friends.Message>> source, @NonNull String name, long at,
            @NonNull Runnable before, @NonNull Runnable after) {
        int mine = ++asked;
        List<Row> shown = rows;
        WORKER.execute(() -> {
            List<Friends.Message> list;
            List<Row> next;
            DiffUtil.DiffResult diff;
            try {
                list = source.get();
                next = rows(list, name, at);
                diff = DiffUtil.calculateDiff(new Change(shown, next), false);
            } catch (RuntimeException e) {
                Log.w(TAG, "chat not laid out", e);
                return;
            }
            boolean anyUnread = false;
            for (Friends.Message m : list) {
                anyUnread |= m.unread && !m.mine;
            }
            boolean has = anyUnread;
            main.post(() -> {
                if (mine != asked || closed) {
                    return; // a newer one is on its way, from the same rows; or the view went
                }
                before.run();
                friend = name;
                now = at;
                rows = next;
                messages = list.size();
                unread = has;
                diff.dispatchUpdatesTo(this);
                after.run();
            });
        });
    }

    /** The view goes: what is still on its way is not put on screen. */
    void close() {
        closed = true;
    }

    /** Pure of the screen: the rows of {@code list}, a day's heading wherever the day changes ({@link ChatRows}). */
    @NonNull
    private static List<Row> rows(@NonNull List<Friends.Message> list, @NonNull String name, long at) {
        TimeZone zone = TimeZone.getDefault();
        long[] times = new long[list.size()];
        boolean[] mine = new boolean[list.size()];
        for (int i = 0; i < times.length; i++) {
            times[i] = list.get(i).at;
            mine[i] = list.get(i).mine;
        }
        int[] flags = ChatRows.layout(times, mine, zone);
        long today = ChatRows.day(at, zone);
        List<Row> next = new ArrayList<>();
        for (int i = 0; i < flags.length; i++) {
            Friends.Message m = list.get(i);
            if ((flags[i] & ChatRows.DAY) != 0) {
                long day = ChatRows.day(m.at, zone);
                // keyed by the message it stands over: a day may have several headings (a late message between);
                // told from today: «Сегодня» becomes «Вчера» at midnight
                next.add(new Row(-1 - m.id, null, m.at, false, day + "|" + (today - day)));
            }
            boolean head = (flags[i] & ChatRows.HEAD) != 0;
            Friends.Book b = m.book;
            next.add(new Row(m.id, m, m.at, head, head + "|" + m.kind + "|" + m.text + "|" + m.delivery + "|"
                    + m.partial + "|" + m.myReaction + "|" + m.theirReaction + "|" + m.unread + "|" + name + "|"
                    + (b == null ? "" : b.url + "|" + b.title + "|" + b.author + "|" + b.cover + "|" + b.genre)));
        }
        return next;
    }

    /** What changed between the rows on screen and the new ones: by their keys, then by what they draw from. */
    private static final class Change extends DiffUtil.Callback {
        private final List<Row> before;
        private final List<Row> next;

        Change(List<Row> before, List<Row> next) {
            this.before = before;
            this.next = next;
        }

        @Override
        public int getOldListSize() {
            return before.size();
        }

        @Override
        public int getNewListSize() {
            return next.size();
        }

        @Override
        public boolean areItemsTheSame(int o, int n) {
            return before.get(o).id == next.get(n).id;
        }

        @Override
        public boolean areContentsTheSame(int o, int n) {
            return before.get(o).shown.equals(next.get(n).shown);
        }
    }

    /** How many messages there are (the headings left out). */
    int messages() {
        return messages;
    }

    /** The id of the oldest message here; 0 for none. */
    long oldest() {
        for (Row row : rows) {
            if (row.message != null) {
                return row.message.id;
            }
        }
        return 0;
    }

    /** The newest message of the friend's; null for none. */
    @Nullable
    Friends.Message newestTheirs() {
        for (int i = rows.size() - 1; i >= 0; i--) {
            Friends.Message m = rows.get(i).message;
            if (m != null && !m.mine) {
                return m;
            }
        }
        return null;
    }

    /** The row up to which the friend's messages on screen are read ({@link ChatRows#readUpTo}); 0 for none unread. */
    long readUpTo(int lastVisible) {
        if (!unread) {
            return 0;
        }
        int n = rows.size();
        long[] last = new long[n];
        boolean[] mine = new boolean[n];
        boolean[] unread = new boolean[n];
        for (int i = 0; i < n; i++) {
            Friends.Message m = rows.get(i).message;
            last[i] = m == null ? 0 : m.last;
            mine[i] = m == null || m.mine;
            unread[i] = m != null && m.unread;
        }
        return ChatRows.readUpTo(last, mine, unread, lastVisible);
    }

    /** The ref of the book at {@code position} still without its card (what {@link CardWindow} asks for); else null. */
    @Nullable
    String waiting(int position) {
        Friends.Message m = position >= 0 && position < rows.size() ? rows.get(position).message : null;
        return m != null && m.ref != null && m.book == null
                && (m.kind == Friends.Kind.BOOK || m.kind == Friends.Kind.BOOK_REACTION) ? m.ref : null;
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    @Override
    public long getItemId(int position) {
        return rows.get(position).id;
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).message == null ? DAY : MESSAGE;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == DAY) {
            return new RecyclerView.ViewHolder(inflater.inflate(R.layout.friends_chat_day, parent, false)) {
            };
        }
        return new Bubble(FriendsBubbleBinding.inflate(inflater, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Row row = rows.get(position);
        if (row.message == null) {
            ((TextView) holder.itemView).setText(FriendsTexts.chatDay(holder.itemView.getContext(), row.at, now));
        } else {
            ((Bubble) holder).bind(row.message, row.head);
        }
    }

    /**
     * What a message says in words, for all that tells it without its bubble (TalkBack, a new message read aloud,
     * the actions' sheet, «Скопировать»): its text, the book advised, the reaction to a book, «Обновите
     * приложение…». A book parental control keeps back ({@link FriendsSection#visible}) is not named here either.
     */
    @NonNull
    static String body(@NonNull Context context, @NonNull Friends.Message m) {
        boolean kept = m.book != null && !FriendsSection.visible(context, m.book);
        String title = m.book == null || kept ? "" : m.book.title;
        switch (m.kind) {
            case BOOK:
                String book = kept ? context.getString(R.string.friends_chat_book_hidden)
                        : title.isEmpty() ? context.getString(R.string.friends_notify_book)
                        : context.getString(R.string.friends_chat_desc_book, title);
                return FriendsTexts.join(book, m.text);
            case BOOK_REACTION:
                String[] w = context.getResources().getStringArray(R.array.friends_chat_book_reaction);
                int i = (m.mine ? 0 : 2) + (title.isEmpty() ? 1 : 0);
                return String.format(Locale.ROOT, w[i], m.text, title);
            case UPDATE:
                return context.getString(R.string.friends_chat_update);
            default:
                return m.partial ? context.getString(R.string.friends_chat_partial, m.text) : m.text;
        }
    }

    private final class Bubble extends RecyclerView.ViewHolder {
        private final FriendsBubbleBinding b;
        private final GradientDrawable shape = new GradientDrawable();
        private final int ring;
        private final int stroke;
        private final int theirs;
        private final int mine;
        private final int side;
        private final int edge;
        private final int near;
        private final int apart;
        @Nullable
        private Friends.Message message;

        Bubble(@NonNull FriendsBubbleBinding binding) {
            super(binding.getRoot());
            b = binding;
            Context context = b.getRoot().getContext();
            float dp = context.getResources().getDisplayMetrics().density;
            int accent = FriendsSection.color(context, R.attr.hrefColor);
            ring = accent;
            stroke = Math.round(2 * dp);
            theirs = FriendsSection.color(context, R.attr.backgroundItem);
            mine = ColorUtils.blendARGB(FriendsSection.color(context, R.attr.backgraundColor), accent, 0.26f);
            side = Math.round(56 * dp);
            edge = Math.round(8 * dp);
            near = Math.round(1 * dp);
            apart = Math.round(6 * dp);
            shape.setCornerRadius(14 * dp);
            b.bubble.setBackground(shape);
            b.bubble.setOnClickListener(v -> act());
            b.bubble.setOnLongClickListener(v -> act());
            // a TV remote: the menu key opens the message's actions, as a long press does
            b.bubble.setOnKeyListener((v, keyCode, event) -> keyCode == KeyEvent.KEYCODE_MENU
                    && (event.getAction() != KeyEvent.ACTION_UP || act()));
            b.bubble.setOnFocusChangeListener((v, focused) -> shape.setStroke(focused ? stroke : 0, ring));
            b.bookOpen.setOnClickListener(v -> {
                if (message != null && message.book != null) {
                    listener.onOpen(message.book);
                }
            });
            b.bookFavorite.setOnClickListener(v -> {
                if (message != null && message.book != null) {
                    listener.onFavorite(message.book);
                }
            });
            // TalkBack: the tap is named, and what the sheet offers is there without it
            ViewCompat.replaceAccessibilityAction(b.bubble,
                    AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                    context.getString(R.string.friends_chat_actions), null);
            ViewCompat.addAccessibilityAction(b.bubble, context.getString(R.string.friends_copy), (v, args) -> {
                if (message != null) {
                    listener.onCopy(message);
                }
                return true;
            });
            ViewCompat.addAccessibilityAction(b.bubble, context.getString(R.string.friends_chat_delete), (v, args) -> {
                if (message != null) {
                    listener.onDelete(message);
                }
                return true;
            });
        }

        private boolean act() {
            if (message != null) {
                listener.onMessage(message);
            }
            return true;
        }

        void bind(@NonNull Friends.Message m, boolean head) {
            message = m;
            Context context = b.getRoot().getContext();
            // the side: mine at the end, theirs at the start, never the row's whole width
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) b.bubble.getLayoutParams();
            params.gravity = m.mine ? Gravity.END : Gravity.START;
            b.bubble.setLayoutParams(params);
            b.bubbleRow.setPaddingRelative(m.mine ? side : edge, head ? apart : near, m.mine ? edge : side,
                    b.bubbleRow.getPaddingBottom());
            shape.setColor(m.mine ? mine : theirs);
            shape.setStroke(b.bubble.isFocused() ? stroke : 0, ring);

            boolean isBook = m.kind == Friends.Kind.BOOK;
            Friends.Book book = isBook ? m.book : null;
            boolean visible = book != null && FriendsSection.visible(context, book);
            b.bookBlock.setVisibility(isBook ? View.VISIBLE : View.GONE);
            b.bookActions.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (isBook) {
                b.bookTitle.setText(book == null ? context.getString(R.string.friends_card_loading)
                        : visible ? book.title : context.getString(R.string.friends_chat_book_hidden));
                b.bookAuthor.setText(visible ? book.author : "");
                b.bookAuthor.setVisibility(visible && book.author != null && !book.author.isEmpty() ? View.VISIBLE
                        : View.GONE);
                // the cover as every list shows it; the default one until the card comes
                BooksListAddapter.loadCover(b.cover, visible ? FriendsSection.pojo(book)
                        : FriendsSection.placeholder(context, String.valueOf(m.ref)), visible ? book.cover : null);
            }
            String text = isBook ? m.text : body(context, m);
            b.text.setText(text);
            b.text.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
            b.text.setTypeface(null, m.kind == Friends.Kind.UPDATE ? android.graphics.Typeface.ITALIC
                    : android.graphics.Typeface.NORMAL);
            String reactions = FriendsTexts.join(m.theirReaction, m.myReaction).replace(" · ", " ");
            b.reactions.setText(reactions);
            b.reactions.setVisibility(reactions.isEmpty() ? View.GONE : View.VISIBLE);
            String time = RussianDates.time(m.at);
            b.time.setText(time);
            String[] marks = context.getResources().getStringArray(R.array.friends_delivery);
            int mark = m.mine && m.delivery != null ? m.delivery.ordinal() : -1;
            b.delivery.setVisibility(mark < 0 ? View.GONE : View.VISIBLE);
            if (mark >= 0) {
                b.delivery.setImageResource(DELIVERY[mark]);
            }
            // one sentence for TalkBack: who, when, what; how far it went; the reactions
            String said = context.getString(R.string.friends_chat_desc,
                    m.mine ? context.getString(R.string.friends_notify_me) : friend, time, body(context, m));
            b.bubble.setContentDescription(FriendsTexts.join(said, mark < 0 ? null : marks[mark],
                    m.myReaction.isEmpty() ? null
                            : context.getString(R.string.friends_chat_desc_my_reaction, m.myReaction),
                    m.theirReaction.isEmpty() ? null
                            : context.getString(R.string.friends_chat_desc_their_reaction, m.theirReaction)));
        }
    }
}
