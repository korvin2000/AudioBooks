package com.fanok.audiobooks.friends.ui;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.BooksListAddapter;
import com.fanok.audiobooks.databinding.FriendsPickBinding;
import com.fanok.audiobooks.databinding.FriendsPickRowBinding;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.model.BooksDBModel;
import com.fanok.audiobooks.activity.LoadBook;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.StorageUtil;
import com.fanok.audiobooks.service.MediaPlayerService;
import com.fanok.audiobooks.util.RussianResources;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.snackbar.Snackbar;
import io.reactivex.Single;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The two sheets a book is advised with (friends_pick). «Посоветовать книгу» of a chat ({@link #books}): a book of
 * mine to pick, the one playing first, then the favourites and the history. «Посоветовать другу» of the book's
 * screen ({@link #friends}): the friends to tick (several may be), a note, «Посоветовать»; each gets the book in
 * their chat, and a line at the bottom says to whom it went. Rows are targets of 56 dp that take a remote's focus; a
 * friend's row says whether it is ticked.
 */
public final class RecommendSheet {

    /** How many of the favourites and of the history are offered, the newest first. */
    private static final int OFFERED = 50;

    private RecommendSheet() {
    }

    /** «Посоветовать другу» makes sense: the user is in the network (the sheet says the rest). */
    public static boolean available() {
        return Friends.me().phase == Friends.Phase.READY;
    }

    /**
     * «Посоветовать другу»: {@code book} to the friends ticked, with a note; {@code anchor} is where the line that
     * says how it went shows.
     */
    public static void friends(@NonNull Context context, @NonNull View anchor, @NonNull BookPOJO book) {
        if (book.getUrl() == null) {
            return;
        }
        FriendsPickBinding b = FriendsPickBinding.inflate(LayoutInflater.from(context));
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        dialog.setContentView(b.getRoot());
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED); // the button under the list in sight
        dialog.getBehavior().setSkipCollapsed(true);
        Window window = dialog.getWindow();
        if (window != null) { // the keyboard of the note lifts the sheet, «Посоветовать» with it; the list gives way
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        b.pickTitle.setText(R.string.friends_recommend_friend);
        List<Friends.Person> people = new ArrayList<>();
        for (Friends.Person p : FriendsSection.people()) {
            if (p.relation == Friends.Relation.FRIEND) {
                people.add(p);
            }
        }
        boolean passive = Friends.me().passive; // this install only reads
        if (people.isEmpty() || passive) {
            b.pickSub.setText(passive ? R.string.friends_pick_passive : R.string.friends_pick_no_friends);
            b.pickList.setVisibility(View.GONE);
            dialog.show();
            return;
        }
        b.pickSub.setText(book.getName());
        Set<String> ticked = new LinkedHashSet<>();
        if (people.size() == 1) {
            ticked.add(people.get(0).id);
        }
        b.pickNoteLayout.setVisibility(View.VISIBLE);
        b.pickSend.setVisibility(View.VISIBLE);
        Runnable check = () -> {
            String note = String.valueOf(b.pickNote.getText()).trim();
            boolean tooLong = !note.isEmpty() && Friends.textParts(note) > 1; // a note is one part
            b.pickNoteLayout.setError(tooLong ? context.getString(R.string.friends_pick_note_long) : null);
            b.pickSend.setEnabled(!ticked.isEmpty() && !tooLong);
        };
        long now = System.currentTimeMillis();
        b.pickList.setLayoutManager(new LinearLayoutManager(context));
        b.pickList.setItemAnimator(null); // a tick turns in its row: a remote's focus stays on it
        b.pickList.setAdapter(new Rows(new ArrayList<>(people), ticked, now, item -> check.run()));
        b.pickNote.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                check.run();
            }
        });
        check.run();
        b.pickSend.setOnClickListener(v -> {
            String note = String.valueOf(b.pickNote.getText()).trim();
            String first = "";
            for (Friends.Person p : people) {
                if (ticked.contains(p.id)) {
                    Friends.recommend(p.id, book.getUrl(), book, note);
                    first = first.isEmpty() ? p.name : first;
                }
            }
            dialog.dismiss();
            int n = ticked.size();
            if (anchor.isAttachedToWindow()) {
                Snackbar bar = Snackbar.make(anchor, n == 1 ? context.getString(R.string.friends_recommended_one, first)
                        : RussianResources.of(context).getQuantityString(R.plurals.friends_recommended, n, n),
                        Snackbar.LENGTH_LONG);
                bar.show();
            }
        });
        dialog.show();
    }

    /**
     * «Посоветовать книгу»: my books read off the main thread ({@code work} keeps the reading), then a tap on one
     * gives it to {@code picked} and closes the sheet.
     */
    @NonNull
    static BottomSheetDialog books(@NonNull Fragment owner, @NonNull Consumer<Disposable> work,
            @NonNull Consumer<BookPOJO> picked) {
        Context context = owner.requireContext();
        FriendsPickBinding b = FriendsPickBinding.inflate(owner.getLayoutInflater());
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        dialog.setContentView(b.getRoot());
        b.pickTitle.setText(R.string.friends_recommend_book);
        b.pickSub.setText(R.string.friends_card_loading);
        b.pickList.setLayoutManager(new LinearLayoutManager(context));
        Context app = context.getApplicationContext();
        BookPOJO playing = MediaPlayerService.currentBook();
        work.accept(Single.fromCallable(() -> mine(app, playing))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(items -> {
                    if (!dialog.isShowing() || owner.getView() == null) {
                        return;
                    }
                    b.pickSub.setText(items.isEmpty() ? context.getString(R.string.friends_pick_no_books) : "");
                    b.pickSub.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                    b.pickList.setAdapter(new Rows(items, null, 0, item -> {
                        dialog.dismiss();
                        if (owner.getView() != null && item instanceof BookPOJO) {
                            picked.accept((BookPOJO) item);
                        }
                    }));
                }, e -> b.pickSub.setText(R.string.friends_pick_no_books)));
        dialog.show();
        return dialog;
    }

    /**
     * My books to advise, each once: the one playing (else the one played last) under «Слушаю сейчас», the newest
     * favourites, the newest of the history; a site's collection is no book. Headings are strings among them.
     */
    @NonNull
    private static List<Object> mine(@NonNull Context app, @Nullable BookPOJO playing) {
        BooksDBModel db = new BooksDBModel(app);
        List<Object> out = new ArrayList<>();
        Set<String> urls = new HashSet<>();
        BookPOJO current = playing;
        if (current == null) {
            String last = new StorageUtil(app).loadLastPlayedUrl();
            current = last == null ? null : db.getSomewhere(last);
        }
        List<BookPOJO> now = new ArrayList<>();
        if (current != null) {
            now.add(current);
        }
        section(out, urls, app.getString(R.string.friends_pick_current), now);
        section(out, urls, app.getString(R.string.friends_list_favorites), db.getAllFavorite());
        section(out, urls, app.getString(R.string.friends_list_history), db.getAllHistory());
        return out;
    }

    private static void section(@NonNull List<Object> out, @NonNull Set<String> urls, @NonNull String heading,
            @NonNull List<BookPOJO> books) {
        int at = out.size();
        for (BookPOJO book : books) {
            String url = book.getUrl();
            if (out.size() - at < OFFERED && url != null && !url.isEmpty() && book.getName() != null
                    && !LoadBook.opensAsListing(url) && urls.add(url)) {
                out.add(book);
            }
        }
        if (out.size() > at) {
            out.add(at, heading);
        }
    }

    /** The rows of a sheet: headings (strings), books, friends with their ticks ({@code ticked} null: none). */
    private static final class Rows extends RecyclerView.Adapter<Rows.Holder> {
        private final List<?> items;
        @Nullable
        private final Set<String> ticked;
        private final long now;
        private final Consumer<Object> tapped;

        Rows(@NonNull List<?> items, @Nullable Set<String> ticked, long now, @NonNull Consumer<Object> tapped) {
            this.items = items;
            this.ticked = ticked;
            this.now = now;
            this.tapped = tapped;
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(FriendsPickRowBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            Object item = items.get(position);
            FriendsPickRowBinding row = holder.row;
            Context context = row.getRoot().getContext();
            boolean heading = item instanceof String;
            row.pickRow.setClickable(!heading);
            row.pickRow.setFocusable(!heading);
            ViewCompat.setAccessibilityHeading(row.pickName, heading);
            row.pickCover.setVisibility(item instanceof BookPOJO ? View.VISIBLE : View.GONE);
            row.pickAvatar.setVisibility(item instanceof Friends.Person ? View.VISIBLE : View.GONE);
            row.pickCheck.setVisibility(item instanceof Friends.Person ? View.VISIBLE : View.GONE);
            row.pickLine.setVisibility(heading ? View.GONE : View.VISIBLE);
            row.pickName.setTextColor(FriendsSection.color(context, heading ? R.attr.hrefColor
                    : R.attr.colorPrimaryText));
            ViewCompat.setStateDescription(row.pickRow, null);
            if (heading) {
                row.pickName.setText((String) item);
            } else if (item instanceof BookPOJO) {
                BookPOJO book = (BookPOJO) item;
                row.pickName.setText(book.getName());
                row.pickLine.setText(book.getAutor());
                row.pickLine.setVisibility(book.getAutor() == null || book.getAutor().isEmpty() ? View.GONE
                        : View.VISIBLE);
                BooksListAddapter.loadCover(row.pickCover, book, book.getPhoto());
            } else {
                Friends.Person p = (Friends.Person) item;
                boolean on = ticked != null && ticked.contains(p.id);
                FriendsSection.avatar(row.pickAvatar, p.id, p.name);
                row.pickName.setText(p.name);
                row.pickLine.setText(FriendsTexts.presence(context, p, now));
                row.pickCheck.setChecked(on);
                // the tick is the row's: said with it, not a target of its own
                ViewCompat.setStateDescription(row.pickRow, context.getString(on ? R.string.friends_pick_ticked
                        : R.string.friends_pick_unticked));
            }
        }

        final class Holder extends RecyclerView.ViewHolder {
            final FriendsPickRowBinding row;

            Holder(@NonNull FriendsPickRowBinding row) {
                super(row.getRoot());
                this.row = row;
                row.pickRow.setOnClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    Object item = position < 0 || position >= items.size() ? null : items.get(position);
                    if (item instanceof Friends.Person && ticked != null) {
                        String id = ((Friends.Person) item).id;
                        if (!ticked.remove(id)) {
                            ticked.add(id);
                        }
                        notifyItemChanged(position);
                    }
                    if (item != null && !(item instanceof String)) {
                        tapped.accept(item);
                    }
                });
            }
        }
    }
}
