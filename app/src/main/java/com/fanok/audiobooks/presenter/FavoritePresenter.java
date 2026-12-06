package com.fanok.audiobooks.presenter;


import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.preference.PreferenceManager;
import com.arellomobile.mvp.InjectViewState;
import com.arellomobile.mvp.MvpPresenter;
import com.fanok.audiobooks.App;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.fragment.BooksFragment;
import com.fanok.audiobooks.interface_pacatge.favorite.FavoriteView;
import com.fanok.audiobooks.model.AudioDBModel;
import com.fanok.audiobooks.model.AudioListDBModel;
import com.fanok.audiobooks.model.BooksDBModel;
import com.fanok.audiobooks.model.FavoriteModel;
import com.fanok.audiobooks.model.HistoryFilter;
import com.fanok.audiobooks.model.ListeningProgress;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.StorageUtil;
import com.fanok.audiobooks.search.GenrePicks;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.search.SourceLibrary;
import com.fanok.audiobooks.service.Checkpoint;
import com.fanok.audiobooks.util.DownloadStorageHelper;
import io.reactivex.Observable;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.schedulers.Schedulers;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.jetbrains.annotations.NotNull;

@InjectViewState
@OptIn(markerClass = UnstableApi.class)
public class FavoritePresenter
 extends MvpPresenter<FavoriteView> implements
        com.fanok.audiobooks.interface_pacatge.favorite.FavoritePresenter {

    public static final int NOT_SAVED = FavoriteModel.NOT_SAVED;

    public static final int SAVED = FavoriteModel.SAVED;

    public static final int SAVED_ALL = FavoriteModel.SAVED_ALL;


    private ArrayList<BookPOJO> books;

    private ArrayList<BookPOJO> flter = null;

    private BooksDBModel mBooksDBModel;

    private FavoriteModel mFavoriteModel;

    private final ArrayList<BookPOJO> filterSearch;

    /** The collection last given to the list: every row action resolves its position there. */
    @Nullable
    private ArrayList<BookPOJO> shown;

    private final int table;

    private boolean isLoading = false;

    private String mQuery = "";

    private Context mContext;

    /**
     * The order picked in the toolbar (its menu id), kept for every load; 0 = the setting's. Загруженные keep their
     * own, remembered ({@link #PREF_SORT_SAVED}).
     */
    private int sortId;

    /** The order of Загруженные, its stored value: «По дате прослушивания» until another is picked there. */
    private static final String PREF_SORT_SAVED = "pref_sort_saved";
    /** The orders by menu id and by stored value (R.array.settings_sort_values, and «listened»). */
    private static final int[] SORT_IDS = {R.id.date, R.id.name, R.id.genre, R.id.autor, R.id.artist, R.id.series,
            R.id.saved, R.id.listened};
    private static final int[] SORT_VALUES = {R.string.sort_value_date, R.string.sort_value_name,
            R.string.sort_value_genre, R.string.sort_value_autor, R.string.sort_value_artist,
            R.string.sort_value_series, R.string.sort_value_saved, R.string.sort_value_listened};

    private boolean scanScheduled = false;

    private boolean isFilterSaved;

    /** The site the list is narrowed to (the source filter), or null. */
    @Nullable
    private Provider source;

    /** The source filter's last offer: each value shown, with its site. */
    private final Map<String, Provider> sourceChoices = new HashMap<>();

    /** The book hidden by the last swipe, until the undo offer ends. */
    @Nullable
    private BookPOJO pendingRemoval;
    private int pendingRemovalIndex;
    /** The hidden book was in {@link #flter}: the undo puts it back there too. */
    private boolean pendingRemovalFiltered;

    private final CompositeDisposable disposables = new CompositeDisposable();


    public FavoritePresenter(int table) {
        this(table, null);
    }

    /** The list {@code table}, narrowed to {@code source} from the start (a source card's counter). */
    public FavoritePresenter(int table, @Nullable Provider source) {
        filterSearch = new ArrayList<>();
        this.table = table;
        this.source = source;
    }


    @Override
    public void loadBooks() {
        if (table == Consts.TABLE_SAVED && mContext != null && !scanScheduled) {
            scanScheduled = true;
            // the list is read now, and once more with what the scan of the download folder imported
            DownloadStorageHelper.scanAndImportDownloadedBooks(mContext, () -> {
                scanScheduled = false;
                if (mContext == null || pendingRemoval != null) {
                    return; // a reload would end the undo offer on screen: the next opening reads what was imported
                }
                if (isLoading) { // a read begun before the scan ended may miss its books
                    disposables.clear();
                    isLoading = false;
                }
                loadBooksInternal();
            });
        }
        loadBooksInternal();
    }

    private void loadBooksInternal() {
        if (isLoading || mFavoriteModel == null) {
            return;
        }
        commitRemove();
        getViewState().showError(false);
        getViewState().showProgres(true);
        isLoading = true;
        Observable<ArrayList<BookPOJO>> load = table == Consts.TABLE_HISTORY && mContext != null
                ? mFavoriteModel.getHistory(HistoryFilter.status(mContext),
                        HistoryFilter.since(HistoryFilter.period(mContext), System.currentTimeMillis()))
                : mFavoriteModel.getBooks(table);
        disposables.add(load
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(bookPOJOS -> {
                    books = bookPOJOS;
                    onBooksLoaded();
                }, e -> {
                    isLoading = false;
                    getViewState().showProgres(false);
                    getViewState().showError(true);
                }));
    }

    /** The history's status or period changed: a load still on its way has the old ones, it gives way. */
    public void reloadHistory() {
        disposables.clear();
        isLoading = false;
        loadBooks();
    }

    private void onBooksLoaded() {
        if (source != null) {
            flter = null; // the site's books as they are now, new ones included (bySource)
        }
        // every load keeps the order: the one picked in the toolbar, else the setting's; the filter follows books
        if (mContext != null && table != Consts.TABLE_HISTORY) {
            SharedPreferences pref = PreferenceManager.getDefaultSharedPreferences(mContext);
            String sort = pref.getString("pref_sort_favorite", mContext.getString(R.string.sort_value_date));
            boolean bySaved = sortId != 0 ? sortId == R.id.saved
                    : mContext.getString(R.string.sort_value_saved).equals(sort);
            if (bySaved && table != Consts.TABLE_SAVED) {
                // the "saved" order needs the download state of every book: one worker pass, then sort
                sortBySavedState(books, this::showLoaded);
                return;
            }
            // the date order compares equal: the sort is stable, the rows keep the database's order
            books.sort(sortId != 0 ? getComparator(sortId) : getComparator(sort));
        }
        showLoaded();
    }

    /** The loaded books on screen, narrowed again by the filter or the source in force. */
    private void showLoaded() {
        if (flter != null) {
            ArrayList<BookPOJO> newFilter = new ArrayList<>();
            for (BookPOJO bookPOJO : books) {
                for (BookPOJO filterPojo : flter) {
                    if (filterPojo.getUrl().equals(bookPOJO.getUrl())) {
                        newFilter.add(bookPOJO);
                    }
                }
            }
            flter = newFilter;
            finishLoad(flter);
            return;
        }
        finishLoad(bySource());
    }

    /** The loaded books, or only those of {@link #source} (the source filter), its title the subtitle. */
    private ArrayList<BookPOJO> bySource() {
        if (source == null) {
            return books;
        }
        flter = SourceLibrary.only(books, BookPOJO::getUrl, source);
        getViewState().setSubTitle(source.title);
        return flter;
    }

    private void finishLoad(ArrayList<BookPOJO> list) {
        show(list);
        getViewState().showProgres(false);
        getViewState().updateFilter();
        isLoading = false;
    }

    @Override
    public void onCreate(Context context) {
        if (mContext != null) {
            return; // the presenter outlives the view; models are made once
        }
        mContext = context;
        mBooksDBModel = new BooksDBModel(context);
        mFavoriteModel = new FavoriteModel(context);
        if (table == Consts.TABLE_SAVED) {
            sortId = sortIdOf(PreferenceManager.getDefaultSharedPreferences(context)
                    .getString(PREF_SORT_SAVED, context.getString(R.string.sort_value_listened)));
        }
    }

    /** The order picked in the toolbar; Загруженные remember it. */
    private void pickSort(int id) {
        sortId = id;
        if (table == Consts.TABLE_SAVED && mContext != null) {
            for (int i = 0; i < SORT_IDS.length; i++) {
                if (SORT_IDS[i] == id) {
                    PreferenceManager.getDefaultSharedPreferences(mContext).edit()
                            .putString(PREF_SORT_SAVED, mContext.getString(SORT_VALUES[i])).apply();
                }
            }
        }
    }

    /** The menu id of a stored order; the date's for an unknown one. */
    private int sortIdOf(@Nullable String value) {
        for (int i = 0; i < SORT_IDS.length; i++) {
            if (mContext.getString(SORT_VALUES[i]).equals(value)) {
                return SORT_IDS[i];
            }
        }
        return R.id.date;
    }


    @Override
    public void detachView(FavoriteView view) {
        // the undo offer leaves with the view; the deletion the user asked for still happens
        commitRemove();
        super.detachView(view);
    }

    @Override
    public void onDestroy() {
        commitRemove();
        disposables.dispose();
        if (mBooksDBModel != null) {
            mBooksDBModel.closeDB();
        }
        if (mFavoriteModel != null) {
            mFavoriteModel.closeDB();
        }
        mContext = null;
        super.onDestroy();
    }

    /** Gives {@code list} to the list on screen; the row actions resolve against it ({@link #bookAt}). */
    private void show(@NonNull ArrayList<BookPOJO> list) {
        shown = list;
        getViewState().showData(list);
    }

    @Nullable
    private BookPOJO bookAt(int position) {
        List<BookPOJO> list = shown;
        if (list == null || position < 0 || position >= list.size()) {
            return null;
        }
        return list.get(position);
    }

    @Override
    public void onBookItemClick(int position) {
        BookPOJO book = bookAt(position);
        if (book != null) {
            open(book);
        }
    }

    /** A book opens its page; a site's collection kept from the search is a list of books: its listing opens. */
    public void open(@NonNull BookPOJO book) {
        Provider provider = Provider.ofUrl(book.getUrl());
        if (provider != null && provider.parser.opensAsListing(book.getUrl())) {
            openListing(book.getUrl(), book.getName(), "collectionBooks");
        } else {
            getViewState().showBooksActivity(book);
        }
    }

    /** A listing chosen elsewhere (an author, series or collection of the search) opens as from the catalog. */
    public void openListing(@NonNull String url, String title, @NonNull String tag) {
        getViewState().showFragment(BooksFragment.newInstance(url, R.string.menu_audiobooks, title,
                Consts.MODEL_BOOKS), tag);
    }

    @Override
    public void onBookItemLongClick(int position) {
        BookPOJO book = bookAt(position);
        if (book != null) {
            getViewState().showBookMenu(book);
        }
    }

    @Override
    public void onMenuGenre(@NonNull String url, String title) {
        GenrePicks.record(App.getInstance(), title);
        getViewState().showFragment(BooksFragment.newInstance(url, R.string.menu_audiobooks, title,
                Consts.MODEL_BOOKS), "genreBooks");
    }

    @Override
    public void onMenuAutor(@NonNull String url, String title) {
        if (!url.isEmpty()) {
            getViewState().showFragment(BooksFragment.newInstance(url, R.string.menu_audiobooks, title,
                    Consts.MODEL_BOOKS), "autorBooks");
        }
    }

    @Override
    public void onMenuArtist(@NonNull String url, String title) {
        getViewState().showFragment(BooksFragment.newInstance(url, R.string.menu_audiobooks, title,
                Consts.MODEL_BOOKS), "artistBooks");
    }

    @Override
    public void onMenuSeries(@NonNull String url, String title) {
        // stored as the catalog opens it (with the site's paging suffix); only a Knigavuhe book page's lacks it
        String listing = Provider.ofUrl(url) == Provider.KNIGAVUHE && !url.contains("?") ? url + "?page=" : url;
        getViewState().showFragment(BooksFragment.newInstance(listing, R.string.menu_audiobooks, title,
                Consts.MODEL_BOOKS), "seriesBooks");
    }

    /** Hides the book at {@code position}; it is deleted only when the undo offer ends (UI-10). */
    @Override
    public void onRemove(int position) {
        BookPOJO book = bookAt(position);
        if (book != null) {
            onRemove(book);
        }
    }

    @Override
    public void onRemove(@NonNull BookPOJO book) {
        if (books == null || !books.contains(book)) {
            return;
        }
        commitRemove();
        pendingRemoval = book;
        pendingRemovalIndex = books.indexOf(book);
        pendingRemovalFiltered = flter != null && flter.contains(book);
        books.remove(book);
        if (flter != null) {
            flter.remove(book);
        }
        filterSearch.remove(book);
        ArrayList<BookPOJO> list = shown == null ? books : shown;
        list.remove(book);
        show(list);
        getViewState().showUndoRemove(book);
    }

    @Override
    public void undoRemove() {
        BookPOJO book = pendingRemoval;
        if (book == null) {
            return;
        }
        pendingRemoval = null;
        // back into the whole list; the filter is made again from it, in its order (flter follows books)
        int index = Math.min(Math.max(pendingRemovalIndex, 0), books.size());
        books.add(index, book);
        if (flter != null) {
            List<BookPOJO> members = new ArrayList<>(flter);
            if (pendingRemovalFiltered) {
                members.add(book);
            }
            flter = SourceLibrary.among(books, members);
        }
        onSearch(mQuery);
    }

    /** Ends the undo offer of {@code book}; a newer swipe's book is not this offer's to delete. */
    public void commitRemove(@NonNull BookPOJO book) {
        if (pendingRemoval == book) {
            commitRemove();
        }
    }

    /** The order picked in the toolbar (its menu id), or 0 while the setting's is in force. */
    public int getSortId() {
        return sortId;
    }

    @Override
    public void commitRemove() {
        final BookPOJO book = pendingRemoval;
        if (book == null || mContext == null) {
            pendingRemoval = null;
            return;
        }
        pendingRemoval = null;
        final Context app = mContext.getApplicationContext();
        if (table == Consts.TABLE_SAVED) {
            if (book.getUrl() != null) {
                // rows and the recorded copies, on the storage worker
                DownloadStorageHelper.removeBooks(app, Collections.singletonList(book.getUrl()),
                        (removed, total, failed) -> {
                            if (failed > 0) {
                                android.widget.Toast.makeText(app, app.getString(R.string.remove_partial, removed, total, failed),
                                        android.widget.Toast.LENGTH_LONG).show();
                                loadBooksInternal();
                            }
                        });
            }
            return;
        }
        // a row only: not behind an export or a scan on the storage worker, a reload meanwhile would show it again
        Schedulers.io().scheduleDirect(() -> {
            BooksDBModel booksDBModel = new BooksDBModel(app);
            if (table == Consts.TABLE_FAVORITE) {
                booksDBModel.removeFavorite(book);
            } else if (table == Consts.TABLE_HISTORY) {
                booksDBModel.removeHistory(book);
                AudioDBModel audioDBModel = new AudioDBModel(app);
                audioDBModel.remove(book.getUrl());
                audioDBModel.closeDB();
            }
            booksDBModel.closeDB();
        });
    }

    /**
     * Empties the whole list, rows off the main thread; the toolbar asked and the user confirmed. The history, every
     * status of which shows a part of it («Вся история» leaves out the books only viewed), loses only the books shown.
     */
    @Override
    public void clearAll() {
        if (mContext == null) {
            return;
        }
        if (table == Consts.TABLE_HISTORY) {
            clearShown();
            return;
        }
        // a load or a filter still on its way would bring the old rows back; the swiped book goes with the rest
        disposables.clear();
        isLoading = false;
        pendingRemoval = null;
        books = new ArrayList<>();
        flter = null;
        isFilterSaved = false;
        source = null;
        getViewState().setSubTitle("");
        getViewState().showProgres(false);
        onSearch(mQuery);
        // the tables as they are once the deletion ran, whatever was read meanwhile
        clearTable(mContext.getApplicationContext(), table, () -> {
            if (mContext != null) {
                loadBooks();
            }
        });
    }

    /**
     * Writes the book's position at its end off the main thread (not disposable: a reload must not cut the write short),
     * then reads the list again: its ring shows 100%, the history moves it to «Прослушал».
     */
    @Override
    public void onMarkListened(@NonNull BookPOJO book) {
        final String url = book.getUrl();
        if (mContext == null || url == null) {
            return;
        }
        final Context app = mContext.getApplicationContext();
        Schedulers.io().scheduleDirect(() -> {
            AudioListDBModel chapters = new AudioListDBModel(app);
            AudioDBModel position = new AudioDBModel(app);
            boolean marked;
            try {
                marked = ListeningProgress.markListened(chapters, position, url);
            } catch (RuntimeException e) {
                marked = false;
            } finally {
                position.closeDB();
                chapters.closeDB();
            }
            final boolean done = marked;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (mContext == null) {
                    return;
                }
                getViewState().showToast(done ? R.string.mark_listened_done : R.string.mark_listened_unknown);
                if (done) {
                    reloadHistory(); // any list: a load on its way read the old position
                }
            });
        });
    }

    /** The books on screen leave the history with their listening positions, as a swipe removes one. */
    private void clearShown() {
        commitRemove(); // the swiped book goes now; it is no longer in the list
        final List<BookPOJO> gone = shown == null ? new ArrayList<>() : new ArrayList<>(shown);
        disposables.clear();
        isLoading = false;
        if (books != null) {
            books.removeAll(gone);
        }
        if (flter != null) {
            flter.removeAll(gone);
        }
        getViewState().showProgres(false);
        onSearch(mQuery);
        final Context app = mContext.getApplicationContext();
        Schedulers.io().scheduleDirect(() -> {
            BooksDBModel booksDBModel = new BooksDBModel(app);
            AudioDBModel audioDBModel = new AudioDBModel(app);
            for (BookPOJO book : gone) {
                booksDBModel.removeHistory(book);
                audioDBModel.remove(book.getUrl());
            }
            audioDBModel.closeDB();
            booksDBModel.closeDB();
            new Handler(Looper.getMainLooper()).post(() -> {
                if (mContext != null) {
                    reloadHistory(); // a filter picked meanwhile may have read the books before they went
                }
            });
        });
    }

    /**
     * Favorites, or history with its listening positions (as the settings' "Очистить" does), off the main thread
     * (rows only: not queued behind the storage worker's exports and scans); {@code then} runs on the main thread
     * afterwards.
     */
    public static void clearTable(@NonNull Context app, int table, @Nullable Runnable then) {
        Schedulers.io().scheduleDirect(() -> {
            BooksDBModel booksDBModel = new BooksDBModel(app);
            if (table == Consts.TABLE_FAVORITE) {
                booksDBModel.clearFavorite();
            } else if (table == Consts.TABLE_HISTORY) {
                booksDBModel.clearHistory();
                AudioDBModel audioDBModel = new AudioDBModel(app);
                audioDBModel.clearAll();
                audioDBModel.closeDB();
            }
            booksDBModel.closeDB();
            if (then != null) {
                new Handler(Looper.getMainLooper()).post(then);
            }
        });
    }

    @Override
    public void onSearch(String qery) {
        mQuery = qery == null ? "" : qery;
        filterSearch.clear();
        List<BookPOJO> source = flter != null ? flter : books;
        if (source != null) {
            for (BookPOJO book : source) {
                if (book.getName().toLowerCase().contains(mQuery.toLowerCase())) {
                    filterSearch.add(book);
                }
            }
        }
        show(filterSearch);
    }

    @Override
    public void onOptionsItemSelected(int id) {
        if (id == R.id.filter || id == R.id.order) {
            return;
        }
        if (books == null) {
            for (int sort : SORT_IDS) {
                if (sort == id) {
                    pickSort(id); // the first load, still on its way, sorts by it
                }
            }
            return;
        }
        if (id == R.id.genre_filter || id == R.id.autor_filter ||
                id == R.id.artist_filter || id == R.id.series_filter) {
            loadFilterValues(id);
        } else if (id == R.id.source_filter) {
            offerSources();
        } else if (id == R.id.date || id == R.id.listened) {
            pickSort(id); // the list read again keeps the database's order where these compare equal
            loadBooks();
        } else if (id == R.id.saved_filter) {
            if (!isFilterSaved) {
                final ArrayList<BookPOJO> all = new ArrayList<>(books);
                withSavedStates(all, states -> {
                    ArrayList<BookPOJO> saved = new ArrayList<>();
                    for (BookPOJO bookPOJO : all) {
                        Integer state = states.get(bookPOJO.getUrl());
                        if (state != null && state != NOT_SAVED) {
                            saved.add(bookPOJO);
                        }
                    }
                    flter = saved;
                    isFilterSaved = true;
                    source = null;
                    getViewState().setSubTitle(mContext.getString(R.string.menu_saved));
                    onSearch(mQuery);
                });
            } else {
                getViewState().setSubTitle("");
                flter = null;
                isFilterSaved = false;
                source = null;
                onSearch(mQuery);
            }
        } else if (id == R.id.saved) {
            pickSort(id);
            sortBySavedState(books, () -> {
                reorderFilter();
                onSearch(mQuery);
            });
        } else {
            if (id == R.id.name || id == R.id.genre || id == R.id.autor || id == R.id.artist || id == R.id.series) {
                pickSort(id); // not the search item, which comes here too
            }
            books.sort(getComparator(id));
            reorderFilter();
            onSearch(mQuery);
        }
    }

    /** A sort orders the whole list; the filter keeps its books in that order, so an undo can make it again. */
    private void reorderFilter() {
        if (flter != null) {
            flter = SourceLibrary.among(books, flter);
        }
    }

    private interface StatesCallback {
        void onStates(@NonNull Map<String, Integer> states);
    }

    private void withSavedStates(@NonNull List<BookPOJO> list, @NonNull StatesCallback callback) {
        if (mFavoriteModel == null) {
            return;
        }
        getViewState().showProgres(true);
        disposables.add(mFavoriteModel.savedStates(list)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(states -> {
                    getViewState().showProgres(false);
                    callback.onStates(states);
                }, e -> {
                    isLoading = false; // a load waiting for the "saved" order ends here; the next one tries again
                    getViewState().showProgres(false);
                    getViewState().showToast(R.string.error_load_data);
                }));
    }

    /** Sorts {@code list} in place by the precomputed download state, most complete first, then {@code then}. */
    private void sortBySavedState(@NonNull ArrayList<BookPOJO> list, @NonNull Runnable then) {
        withSavedStates(list, states -> {
            list.sort((a, b) -> Integer.compare(stateOf(states, b), stateOf(states, a)));
            then.run();
        });
    }

    private static int stateOf(@NonNull Map<String, Integer> states, @NonNull BookPOJO book) {
        Integer state = states.get(book.getUrl());
        return state == null ? NOT_SAVED : state;
    }

    /** The sites of the listed books, each with its number of books there, most first. */
    private void offerSources() {
        if (mContext == null) {
            return;
        }
        List<String> urls = new ArrayList<>();
        for (BookPOJO book : books) {
            urls.add(book.getUrl());
        }
        sourceChoices.clear();
        ArrayList<String> values = new ArrayList<>();
        for (Map.Entry<Provider, Integer> site : SourceLibrary.sites(urls).entrySet()) {
            String value = mContext.getString(R.string.sources_filter_value, site.getKey().title, site.getValue());
            sourceChoices.put(value, site.getKey());
            values.add(value);
        }
        if (!values.isEmpty()) {
            getViewState().showFilterValues(R.id.source_filter, values);
        }
    }

    private void loadFilterValues(final int id) {
        final Callable<ArrayList<String>> query;
        if (id == R.id.genre_filter) {
            query = () -> mBooksDBModel.getGenre(table);
        } else if (id == R.id.autor_filter) {
            query = () -> mBooksDBModel.getAutors(table);
        } else if (id == R.id.artist_filter) {
            query = () -> mBooksDBModel.getArtists(table);
        } else {
            query = () -> mBooksDBModel.getSeries(table);
        }
        disposables.add(io.reactivex.Single.fromCallable(query)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(values -> {
                    if (!values.isEmpty()) {
                        getViewState().showFilterValues(id, values);
                    }
                }, e -> getViewState().showToast(R.string.error_load_data)));
    }

    @Override
    public void onFilterSelected(int filterId, String value) {
        if (books == null) {
            return;
        }
        isFilterSaved = false; // every choice below replaces or clears the filter
        if (value == null) {
            getViewState().setSubTitle("");
            flter = null;
            source = null;
            onSearch(mQuery);
            return;
        }
        if (filterId == R.id.source_filter) {
            source = sourceChoices.get(value);
            flter = null;
            bySource();
            onSearch(mQuery);
            return;
        }
        source = null;
        getViewState().setSubTitle(value);
        ArrayList<BookPOJO> filter = new ArrayList<>();
        for (BookPOJO book : books) {
            String text;
            if (filterId == R.id.genre_filter) {
                text = book.getGenre();
            } else if (filterId == R.id.autor_filter) {
                text = book.getAutor();
            } else if (filterId == R.id.artist_filter) {
                text = book.getArtist();
            } else if (filterId == R.id.series_filter) {
                text = book.getSeries();
            } else {
                return;
            }
            if (value.equals(text)) {
                filter.add(book);
            }
        }
        flter = filter;
        onSearch(mQuery);
    }

    private Comparator<BookPOJO> getComparator(@NotNull String sort) {
        return getComparator(sortIdOf(sort));
    }

    private interface Field {
        String of(BookPOJO book);
    }

    /** Orders by one text field; books without it go last. */
    private static Comparator<BookPOJO> byField(@NonNull Field field) {
        return (bookPOJO, t1) -> {
            String a = field.of(bookPOJO);
            String b = field.of(t1);
            boolean aEmpty = a == null || a.isEmpty();
            boolean bEmpty = b == null || b.isEmpty();
            if (aEmpty && bEmpty) {
                return 0;
            } else if (aEmpty) {
                return 1;
            } else if (bEmpty) {
                return -1;
            }
            return a.compareTo(b);
        };
    }

    private Comparator<BookPOJO> getComparator(int sort) {
        if (sort == R.id.name) {
            return byField(BookPOJO::getName);
        } else if (sort == R.id.genre) {
            return byField(BookPOJO::getGenre);
        } else if (sort == R.id.autor) {
            return byField(BookPOJO::getAutor);
        } else if (sort == R.id.artist) {
            return byField(BookPOJO::getArtist);
        } else if (sort == R.id.series) {
            return byField(BookPOJO::getSeries);
        } else if (sort == R.id.listened && mContext != null) {
            return byListened(new StorageUtil(mContext));
        } else {
            return (bookPOJO, t1) -> 0;
        }
    }

    /**
     * The book listened to last first: when it was last heard (StorageUtil.loadPlayedAt); a book not heard since that
     * is kept, by when the player last reached a new place in it other than the very start (its checkpoint). The books
     * never played keep their order (the date added), after the others.
     */
    private static Comparator<BookPOJO> byListened(@NonNull StorageUtil storage) {
        Map<String, Long> at = new HashMap<>();
        return (a, b) -> Long.compare(listenedAt(storage, at, b), listenedAt(storage, at, a));
    }

    private static long listenedAt(@NonNull StorageUtil storage, @NonNull Map<String, Long> known,
            @NonNull BookPOJO book) {
        String url = book.getUrl();
        if (url == null) {
            return 0;
        }
        Long at = known.get(url);
        if (at == null) {
            at = storage.loadPlayedAt(url);
            if (at < 0) {
                Checkpoint checkpoint = storage.loadCheckpoint(url);
                boolean played = checkpoint != null && (checkpoint.chapterIndex > 0 || checkpoint.positionMs > 0);
                at = played ? checkpoint.at : 0;
            }
            known.put(url, at);
        }
        return at;
    }
}
