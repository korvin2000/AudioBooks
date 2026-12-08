package com.fanok.audiobooks.presenter;


import android.util.Log;
import androidx.annotation.NonNull;
import com.arellomobile.mvp.InjectViewState;
import com.arellomobile.mvp.MvpPresenter;
import com.fanok.audiobooks.App;
import com.fanok.audiobooks.BookRemovedException;
import com.fanok.audiobooks.BookUnavailableException;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.CookesExeption;
import com.fanok.audiobooks.FragmentOnlyException;
import com.fanok.audiobooks.NoAudioException;
import com.fanok.audiobooks.VideoOnlyException;
import com.fanok.audiobooks.net.RateLimitedException;
import com.fanok.audiobooks.net.SiteHttp;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.interface_pacatge.book_content.Description;
import com.fanok.audiobooks.interface_pacatge.book_content.DescriptionModel;
import com.fanok.audiobooks.interface_pacatge.book_content.DescriptionPresenter;
import com.fanok.audiobooks.model.BookDescriptionModel;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.DescriptionPOJO;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.schedulers.Schedulers;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import org.jsoup.HttpStatusException;

@InjectViewState
public class BookDescriptionPresenter extends MvpPresenter<Description> implements
        DescriptionPresenter {

    private static final String TAG = "BookDescriptionPresente";

    private final CompositeDisposable mDisposables = new CompositeDisposable();

    private boolean isLoading = false;

    private boolean mBooksLoading = false;

    private boolean mBooksLoaded = false;

    private final BookPOJO mBookPOJO;

    private DescriptionPOJO mDescriptionPOJO;

    private final DescriptionModel mModelDescription;

    public BookDescriptionPresenter(@NonNull BookPOJO bookPOJO) {
        mModelDescription = new BookDescriptionModel(bookPOJO.getUrl());
        mBookPOJO = bookPOJO;
    }

    @Override
    protected void onFirstViewAttach() {
        super.onFirstViewAttach();
        loadDescription();
        loadBooks();
    }

    @Override
    public void attachView(Description view) {
        super.attachView(view);
        // onDestroy() also runs from the fragment's onDestroyView(): restart whatever it cancelled
        if (!isLoading && mDescriptionPOJO == null) {
            loadDescription();
        }
        if (!mBooksLoading && !mBooksLoaded) {
            loadBooks();
        }
    }

    @Override
    public void onDestroy() {
        mDisposables.clear();
        isLoading = false;
        mBooksLoading = false;
    }

    @Override
    public void loadDescription() {
        getViewState().showProgress(true);
        getData();
    }

    private void getData() {
        if (!isLoading) {
            isLoading = true;
            mDisposables.add(mModelDescription.getDescription()
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(this::showDescription, this::onDescriptionError));
        }
    }

    /**
     * Offline (no network at all) or with the site out of reach (no internet on the network, no answer, down for a
     * while) a failed load is no error to report when a description was saved: it shows quietly. Without its text a
     * short hint tells what is missing (offline) or the failure is told. Any other failure keeps its message, with the
     * saved description as a fallback.
     */
    private void onDescriptionError(Throwable e) {
        Log.w(TAG, "description not loaded", e);
        boolean offline = e instanceof IOException && Consts.isOffline(App.getInstance());
        int message = errorMessage(e);
        boolean unreachable = offline || message == R.string.error_site_unreachable
                || message == R.string.error_site_no_answer || message == R.string.error_site_unavailable;
        DescriptionPOJO fallback = mBookPOJO.getDescriptionPOJO();
        mDisposables.add(mModelDescription.getSavedDescription()
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(saved -> {
                            boolean text = saved.getDescription() != null && !saved.getDescription().isEmpty();
                            if (offline && !text) {
                                getViewState().showToast(R.string.offline_description);
                            } else if (!unreachable || !text) {
                                tell(e);
                            }
                            showDescription(saved);
                        },
                        error -> {
                            tell(e);
                            showDescription(fallback);
                        },
                        () -> {
                            if (offline) {
                                getViewState().showToast(R.string.offline_description);
                            } else {
                                tell(e);
                            }
                            showDescription(fallback);
                        }));
    }

    /** The failure's message; a site that refused the app but lets a browser in offers its check instead. */
    private void tell(Throwable e) {
        Throwable cause = e instanceof UncheckedIOException && e.getCause() != null ? e.getCause() : e;
        com.fanok.audiobooks.search.Provider site = com.fanok.audiobooks.search.Provider.ofUrl(mBookPOJO.getUrl());
        if (cause instanceof CookesExeption && com.fanok.audiobooks.activity.ActivityCookies.passes(site)) {
            getViewState().showSiteCheckOffer(site);
        } else {
            getViewState().showToast(errorMessage(e));
        }
    }

    private void showDescription(DescriptionPOJO descriptionPOJO) {
        mDescriptionPOJO = descriptionPOJO;
        getViewState().showDescription(mDescriptionPOJO);
        getViewState().showProgress(false);
        isLoading = false;
    }

    /**
     * The message for a failed load, shared with the chapter-load dialog: no network ({@code null}: nothing was asked),
     * a site challenge ({@link CookesExeption}), a rate limit, a book taken down, told only as a video or a sold
     * fragment or not played now, no answer in time, a site down for a while (502/503/504), a book page that is no more
     * (404/410), another HTTP error ({@code HttpStatusException}) or other network failure ({@link IOException}), an
     * unsupported source, a page that is not what the site served before ({@link IllegalStateException}). jsoup's
     * {@link UncheckedIOException} is told by its cause.
     */
    public static int errorMessage(Throwable error) {
        Throwable e = error instanceof UncheckedIOException && error.getCause() != null ? error.getCause() : error;
        if (e == null) {
            return R.string.error_no_network;
        }
        if (e instanceof CookesExeption) {
            return CookesExeption.messageFor(e.getMessage());
        }
        if (e instanceof RateLimitedException) {
            return R.string.site_rate_limited;
        }
        if (e instanceof BookUnavailableException) {
            return R.string.book_unavailable;
        }
        if (e instanceof VideoOnlyException) {
            return R.string.book_video_only;
        }
        if (e instanceof FragmentOnlyException) {
            return R.string.book_fragment_only;
        }
        if (e instanceof NoAudioException) {
            return R.string.book_no_audio;
        }
        if (e instanceof BookRemovedException) {
            return R.string.book_taken_down;
        }
        if (e instanceof UnknownHostException || e instanceof ConnectException) {
            return R.string.error_site_unreachable; // no internet, or the site is down or blocked
        }
        if (e instanceof SocketTimeoutException || e instanceof SocketException) {
            return R.string.error_site_no_answer;
        }
        if (e instanceof HttpStatusException && SiteHttp.isUnavailable(((HttpStatusException) e).getStatusCode())) {
            return R.string.error_site_unavailable; // 502/503/504: down or overloaded for a while
        }
        int status = e instanceof HttpStatusException ? ((HttpStatusException) e).getStatusCode() : 0;
        if (status == 404 || status == 410) {
            return R.string.error_book_gone; // the book's page or its audio list is no more (aknigi24 deletes so)
        }
        if (e instanceof IOException) {
            return R.string.error_load_data;
        }
        if (e instanceof IllegalArgumentException) {
            return R.string.worong_data_sorce;
        }
        if (e instanceof IllegalStateException) {
            return R.string.error_site_changed;
        }
        return R.string.error_display_data;
    }

    private void loadBooks() {
        mBooksLoading = true;
        mDisposables.add(mModelDescription.getBooks()
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(bookPOJOS -> {
                    mBooksLoading = false;
                    mBooksLoaded = true;
                    getViewState().showOtherBooks(bookPOJOS);
                }, e -> {
                    mBooksLoading = false;
                    mBooksLoaded = true;
                    Log.d(TAG, "other books not loaded: " + e);
                    getViewState().showOtherBooksLine(false);
                }));
    }


}
