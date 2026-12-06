package com.fanok.audiobooks.friends.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.BooksListAddapter;
import com.fanok.audiobooks.model.BooksDBModel;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.util.RussianResources;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.snackbar.Snackbar;
import io.reactivex.Completable;
import io.reactivex.Single;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * What the section's screens do with someone's book in my library: whether it is a favourite of mine, into the
 * favourites one by one (its full page when it loads, else the card; a favourite already there stays as it is) or all
 * at once (the cards, in one go), and the app's long-press sheet of a book.
 */
final class FriendBooks {

    private static final String TAG = "FriendBooks";
    /** How long one book's «В избранное» waits for its page before it keeps the card's fields. */
    private static final long PAGE_S = 15;

    private FriendBooks() {
    }

    /** Whether {@code url} is among my favourites, read off the main thread; {@code done} on it. */
    @NonNull
    static Disposable inFavorite(@NonNull Context context, @NonNull String url, @NonNull Consumer<Boolean> done) {
        Context app = context.getApplicationContext();
        return Single.fromCallable(() -> new BooksDBModel(app).inFavorite(url))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(done::accept, e -> done.accept(false));
    }

    /**
     * {@code card} into my favourites as its page describes it when that loads in time, else as the card; never over
     * a favourite I already have, which may say more. {@code done} hears whether it is a favourite now.
     */
    @NonNull
    static Disposable addFavorite(@NonNull Context context, @NonNull BookPOJO card, @NonNull Consumer<Boolean> done) {
        Context app = context.getApplicationContext();
        return BookPOJO.getDescription(card.getUrl())
                .subscribeOn(Schedulers.io())
                .timeout(PAGE_S, TimeUnit.SECONDS)
                .first(card)
                .onErrorReturnItem(card) // a site that does not open here, or a page too slow
                .observeOn(Schedulers.io())
                .map(page -> {
                    BooksDBModel db = new BooksDBModel(app);
                    if (!db.inFavorite(card.getUrl()) && !db.inFavorite(page.getUrl())) {
                        db.addFavorite(page);
                    }
                    return true;
                })
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(done::accept, e -> done.accept(false));
    }

    /**
     * «Добавить всё в избранное» of {@code cards} (newest first, those parental control hides already left out): asks,
     * naming how many are not mine yet, then adds those in one transaction, the oldest first so the newest ends on
     * top, and says how many it added. {@code added} runs after it.
     */
    @SuppressLint("CheckResult") // short work on the app's context: the screen may go meanwhile
    static void addAll(@NonNull Fragment owner, @NonNull List<BookPOJO> cards, @NonNull Runnable added) {
        Context app = owner.requireContext().getApplicationContext();
        Single.fromCallable(() -> {
                    BooksDBModel db = new BooksDBModel(app);
                    List<BookPOJO> missing = new ArrayList<>();
                    for (int i = cards.size() - 1; i >= 0; i--) {
                        if (!db.inFavorite(cards.get(i).getUrl())) {
                            missing.add(cards.get(i));
                        }
                    }
                    return missing;
                })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(missing -> {
                    Context context = owner.getContext();
                    if (context == null || owner.getView() == null) {
                        return;
                    }
                    if (missing.isEmpty()) {
                        FriendsSection.say(owner, context.getString(R.string.friends_add_all_none));
                        return;
                    }
                    int n = missing.size();
                    new AlertDialog.Builder(context)
                            .setTitle(R.string.friends_add_all)
                            .setMessage(RussianResources.of(context).getQuantityString(R.plurals.friends_add_all_confirm,
                                    n, n))
                            .setPositiveButton(R.string.friends_add, (d, which) -> Completable
                                    .fromAction(() -> new BooksDBModel(app).addFavorites(missing))
                                    .subscribeOn(Schedulers.io())
                                    .observeOn(AndroidSchedulers.mainThread())
                                    .subscribe(() -> {
                                        if (owner.getView() != null) {
                                            FriendsSection.say(owner, app.getString(R.string.friends_add_all_done, n));
                                        }
                                        added.run();
                                    }, e -> Log.w(TAG, "favourites not added", e)))
                            .setNegativeButton(R.string.cancel, null)
                            .show();
                }, e -> Log.w(TAG, "favourites not read", e));
    }

    /**
     * The app's long-press sheet of a book (bootom_sheet_books_menu), with what makes sense for a friend's book:
     * «Открыть», «Добавить в избранное» (then {@code favorited}) or «Уже в избранном», «Найти в других источниках»
     * through {@code search}; and {@code extra} with its {@code action} when there is one (0: none).
     */
    @SuppressLint("InflateParams")
    @NonNull
    static BottomSheetDialog sheet(@NonNull Fragment owner, @NonNull BookPOJO book,
            @NonNull ActivityResultLauncher<Intent> search, @NonNull Consumer<Disposable> work,
            @NonNull Runnable favorited, @StringRes int extra, @Nullable Runnable action) {
        Context context = owner.requireContext();
        Runnable open = () -> FriendsSection.openBook(owner, book);
        Runnable favorite = () -> work.accept(addFavorite(context, book, in -> {
            if (in && owner.getView() != null) {
                Snackbar.make(owner.requireView(), R.string.book_desc_book_on, Snackbar.LENGTH_SHORT).show();
                favorited.run();
            }
        }));
        Runnable elsewhere = () -> FriendsSection.findTitle(owner, search, book.getName());
        View layout = owner.getLayoutInflater().inflate(R.layout.bootom_sheet_books_menu, null);
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        dialog.setContentView(layout);
        BooksListAddapter.loadCover(layout.findViewById(R.id.imageView), book, book.getPhoto());
        ((TextView) layout.findViewById(R.id.title)).setText(book.getName());
        TextView author = layout.findViewById(R.id.authorName);
        author.setText(book.getAutor());
        author.setVisibility(book.getAutor() == null ? View.GONE : View.VISIBLE);
        // the card knows no pages of the genre, the people or the series
        for (int id : new int[] {R.id.removeFavorite, R.id.genre, R.id.author, R.id.artist, R.id.series}) {
            layout.findViewById(id).setVisibility(View.GONE);
        }
        TextView opens = layout.findViewById(R.id.open);
        opens.setOnClickListener(v -> {
            dialog.dismiss();
            open.run();
        });
        TextView add = layout.findViewById(R.id.addFavorite);
        add.setEnabled(false);
        work.accept(inFavorite(context, book.getUrl(), in -> {
            add.setText(in ? R.string.friends_in_favorite : R.string.add_to_favorite);
            add.setEnabled(!in);
        }));
        add.setOnClickListener(v -> {
            dialog.dismiss();
            favorite.run();
        });
        ViewGroup rows = (ViewGroup) opens.getParent();
        TextView find = (TextView) owner.getLayoutInflater().inflate(R.layout.bottom_sheet_person_row, rows, false);
        find.setText(R.string.friends_find_elsewhere);
        find.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_magnify, 0, 0, 0);
        find.setOnClickListener(v -> {
            dialog.dismiss();
            elsewhere.run();
        });
        rows.addView(find, rows.indexOfChild(add) + 1);
        if (extra != 0 && action != null) {
            FriendsSection.sheetRow(owner, dialog, rows, R.drawable.ic_menu_friends, context.getString(extra), action);
        }
        dialog.show();
        return dialog;
    }
}
