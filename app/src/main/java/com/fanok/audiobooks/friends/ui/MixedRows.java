package com.fanok.audiobooks.friends.ui;

import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.BooksListAddapter;
import com.fanok.audiobooks.pojo.BookPOJO;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One list of the app's book rows and people rows in any order (the feed, «Сейчас в сети»), each row keyed so an update
 * moves, adds and changes rows in place: the scroll and a TV remote's focus stay. Each kind is drawn by the app's own
 * code: the book rows by one {@link BooksListAddapter} (the layout of the user's choice, the cover, the marks of my
 * own books), the people rows by {@link CreditsAdapter}. The line under a title is the row's own, and may take two
 * lines here, so a status with its percent and "и ещё N" are not cut.
 */
final class MixedRows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    /** A row: a book's with its line, or a person's; {@code key} names it across updates. */
    static final class Item {
        final String key;
        @Nullable
        final BookPOJO book;
        @Nullable
        final CreditsAdapter.Row person;
        final String line;
        /** The ref of a row still without its card, else null. */
        @Nullable
        final String waiting;
        /** Who the row is about: a friend, a listener (their id). */
        final String who;

        private Item(String key, @Nullable BookPOJO book, @Nullable CreditsAdapter.Row person, String line,
                @Nullable String waiting, String who) {
            this.key = key;
            this.book = book;
            this.person = person;
            this.line = line;
            this.waiting = waiting;
            this.who = who;
        }

        static Item book(@NonNull String key, @NonNull BookPOJO book, @NonNull String line, @Nullable String waiting,
                @NonNull String who) {
            return new Item(key, book, null, line, waiting, who);
        }

        static Item person(@NonNull String key, @NonNull CreditsAdapter.Row person, @NonNull String who) {
            return new Item(key, null, person, person.line, person.credit == null ? person.ref : null, who);
        }

        /** What the row shows: the same, the row stays as it is. */
        private String shown() {
            if (person != null) {
                return person.kind + "|" + (person.credit == null ? "" : person.credit.name) + "|" + line;
            }
            BookPOJO b = book;
            return b == null ? line : b.getUrl() + "|" + b.getName() + "|" + b.getPhoto() + "|" + b.getAutor() + "|"
                    + b.getArtist() + "|" + b.getGenre() + "|" + line;
        }
    }

    private static final int BOOK = 0, PERSON = 1;

    private final BooksListAddapter books;
    private final CreditsAdapter people;
    /** The book rows' adapter seen raw: its holder's class is its own. */
    @SuppressWarnings("rawtypes")
    private final RecyclerView.Adapter binder;
    private List<Item> items = new ArrayList<>();
    /** By position, the row's place among its kind; by place, the position of each book row and each person row. */
    private int[] place = new int[0];
    private int[] bookRows = new int[0];
    private int[] personRows = new int[0];
    private final Map<String, Long> ids = new HashMap<>();
    /** The two take a new list: what they tell meanwhile is told here by the diff of the whole. */
    private boolean taking;

    MixedRows(@NonNull BooksListAddapter books, @NonNull CreditsAdapter people) {
        this.books = books;
        this.people = people;
        binder = books;
        setHasStableIds(true);
        // what they tell later (a cover read, the marks of my books loaded) is told at the row's place in the list
        books.registerAdapterDataObserver(new Forward(true));
        people.registerAdapterDataObserver(new Forward(false));
    }

    @Nullable
    Item item(int position) {
        return position >= 0 && position < items.size() ? items.get(position) : null;
    }

    /** The rows anew: the two adapters take their parts, the list moves only what changed. */
    void submit(@NonNull List<Item> next) {
        ArrayList<BookPOJO> bookList = new ArrayList<>();
        List<CreditsAdapter.Row> personList = new ArrayList<>();
        int[] places = new int[next.size()];
        List<Integer> bookAt = new ArrayList<>();
        List<Integer> personAt = new ArrayList<>();
        for (int i = 0; i < next.size(); i++) {
            Item item = next.get(i);
            if (item.book != null) {
                places[i] = bookList.size();
                bookList.add(item.book);
                bookAt.add(i);
            } else if (item.person != null) {
                places[i] = personList.size();
                personList.add(item.person);
                personAt.add(i);
            }
        }
        taking = true;
        books.submit(bookList, null, null, null);
        people.setItems(personList);
        taking = false;
        List<Item> before = items;
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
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
                return before.get(o).key.equals(next.get(n).key);
            }

            @Override
            public boolean areContentsTheSame(int o, int n) {
                return before.get(o).shown().equals(next.get(n).shown());
            }
        });
        items = new ArrayList<>(next);
        place = places;
        bookRows = toArray(bookAt);
        personRows = toArray(personAt);
        diff.dispatchUpdatesTo(this);
    }

    private static int[] toArray(List<Integer> list) {
        int[] out = new int[list.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = list.get(i);
        }
        return out;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @Override
    public long getItemId(int position) {
        String key = items.get(position).key;
        Long id = ids.get(key);
        if (id == null) {
            ids.put(key, id = (long) ids.size());
        }
        return id;
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position).book != null ? BOOK : PERSON;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == PERSON) {
            return people.onCreateViewHolder(parent, 0);
        }
        RecyclerView.ViewHolder holder = (RecyclerView.ViewHolder) binder.onCreateViewHolder(parent, 0);
        TextView line = holder.itemView.findViewById(R.id.genre);
        if (line != null) { // here a status with its percent, or "и ещё N", is not cut: two lines
            line.setSingleLine(false);
            line.setMaxLines(2);
            line.setEllipsize(TextUtils.TruncateAt.END);
        }
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        onBindViewHolder(holder, position, new ArrayList<>());
    }

    @SuppressWarnings("unchecked")
    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position, @NonNull List<Object> payloads) {
        Item item = items.get(position);
        if (holder instanceof CreditsAdapter.Holder) {
            people.onBindViewHolder((CreditsAdapter.Holder) holder, place[position]);
            return;
        }
        binder.onBindViewHolder(holder, place[position], payloads);
        TextView line = holder.itemView.findViewById(R.id.genre); // the row's own line, in place of the genre
        if (line != null) {
            line.setText(item.line);
            line.setVisibility(item.line.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    public void onViewAttachedToWindow(@NonNull RecyclerView.ViewHolder holder) {
        if (!(holder instanceof CreditsAdapter.Holder)) {
            binder.onViewAttachedToWindow(holder); // a book row asks for its cover read from its audio
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    public void onViewDetachedFromWindow(@NonNull RecyclerView.ViewHolder holder) {
        if (!(holder instanceof CreditsAdapter.Holder)) {
            binder.onViewDetachedFromWindow(holder);
        }
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        books.onAttachedToRecyclerView(recyclerView);
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        books.onDetachedFromRecyclerView(recyclerView);
    }

    /** What one of the two tells of its rows by their place, told of the rows at their positions. */
    private final class Forward extends RecyclerView.AdapterDataObserver {
        private final boolean book;

        Forward(boolean book) {
            this.book = book;
        }

        @Override
        public void onItemRangeChanged(int start, int count) {
            onItemRangeChanged(start, count, null);
        }

        @Override
        public void onItemRangeChanged(int start, int count, @Nullable Object payload) {
            int[] rows = book ? bookRows : personRows;
            for (int i = start; !taking && i < start + count && i < rows.length; i++) {
                notifyItemChanged(rows[i], payload);
            }
        }
    }
}
