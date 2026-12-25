package com.fanok.audiobooks.presenter;

import static android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import com.arellomobile.mvp.InjectViewState;
import com.arellomobile.mvp.MvpPresenter;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.fragment.AboutFragment;
import com.fanok.audiobooks.fragment.BooksFragment;
import com.fanok.audiobooks.fragment.FavoriteFragment;
import com.fanok.audiobooks.fragment.FavoritesSwitcher;
import com.fanok.audiobooks.fragment.SettingsFragment;
import com.fanok.audiobooks.fragment.SourcesFragment;
import com.fanok.audiobooks.friends.ui.FriendsSection;
import com.fanok.audiobooks.interface_pacatge.main.MainView;
import com.fanok.audiobooks.model.BooksDBModel;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.service.MediaPlayerService;

@InjectViewState
public class MainPresenter extends MvpPresenter<MainView> implements
        com.fanok.audiobooks.interface_pacatge.main.MainPresenter {

    private static final String TAG = "MainPresenter";
    /** The settings link's url for the settings' «Панель книги» (the book screen's "Настройки панели…"). */
    private static final String BOOK_TOOLBAR = "book_toolbar";

    private final Context mContext;

    public MainPresenter(@NonNull Context context) {
        mContext = context;
    }

    /** Opens a drawer section of the selected source at {@code url}; a source without the section says so. */
    private boolean openSection(String url, int title, int modelId, String tag) {
        if (url == null) {
            getViewState().showToast(R.string.section_not_available);
            return false;
        }
        getViewState().showFragment(BooksFragment.newInstance(url, title, modelId), tag);
        return true;
    }

    /** A section the app starts on: a source without it (the start screen, a source switch) starts on its books. */
    private void startSection(Provider source, String url, int title, int modelId, String tag) {
        if (source != null && !openSection(url, title, modelId, tag)) {
            openAudiobooks(source);
        }
    }

    private void openAudiobooks(Provider source) {
        openSection(source.index, R.string.menu_audiobooks, Consts.MODEL_BOOKS, "audioBook");
    }

    @Override
    public void onItemSelected(int id) {
        if (id == R.id.nav_sources || id == R.id.layout_nav_sources) {
            // every site, not a section of the selected one
            getViewState().showFragment(new SourcesFragment(), SourcesFragment.TAG);
            return;
        }
        if (id == R.id.nav_friends || id == R.id.layout_nav_friends) {
            // the friends network needs no source either: the sub-section chosen last, or its first entry
            getViewState().showFragment(FriendsSection.open(mContext), FriendsSection.TAG);
            return;
        }
        if (id == R.id.nav_search || id == R.id.layout_nav_search) {
            // the active sources, as the search of "Аудиокниги" asks them
            getViewState().showSearch();
            return;
        }
        Provider source = Provider.current();
        if (source == null) {
            return;
        }
        if (id == R.id.nav_audiobooks || id == R.id.layout_nav_audiobooks) {
            openAudiobooks(source);
        } else if (id == R.id.nav_genre || id == R.id.layout_nav_genre) {
            openSection(source.sections, R.string.menu_genre, Consts.MODEL_GENRE, "genre");
        } else if (id == R.id.nav_autor || id == R.id.layout_nav_autor) {
            openSection(source.authors, R.string.menu_autor, Consts.MODEL_AUTOR, "autor");
        } else if (id == R.id.nav_artist || id == R.id.layout_nav_artist) {
            openSection(source.performers, R.string.menu_artist, Consts.MODEL_ARTIST, "artist");
        } else if (id == R.id.nav_favorite || id == R.id.layout_nav_favorite) {
            // the list chosen last: books, authors or readers
            getViewState().showFragment(FavoritesSwitcher.remembered(mContext), FavoritesSwitcher.TAG);

        } else if (id == R.id.nav_history || id == R.id.layout_nav_history) {
            Fragment fragment = FavoriteFragment.newInstance(R.string.menu_history,
                    Consts.TABLE_HISTORY);
            getViewState().showFragment(fragment, "history");

        } else if (id == R.id.nav_settings || id == R.id.layout_nav_settings) {
            getViewState().showFragment(new SettingsFragment(), "settings");


        } else if (id == R.id.nav_about || id == R.id.layout_nav_about) {
            getViewState().showFragment(new AboutFragment(), "about");
        } else if (id == R.id.nav_saved || id == R.id.layout_nav_saved) {
            Fragment fragment = FavoriteFragment.newInstance(R.string.menu_saved,
                    Consts.TABLE_SAVED);
            getViewState().showFragment(fragment, "saved");
        } else if (id == R.id.nav_now_playing || id == R.id.layout_nav_now_playing) {
            // the activity opens it, so parental control can ask for the PIN on screen
            BookPOJO book = MediaPlayerService.playedBook();
            if (book != null) {
                getViewState().showBooksActivity(book);
            }
        }
    }

    @Override
    public void onDestroy() {

    }

    /**
     * The section «Категория по умолчанию» ({@code pref_start_screen}) names. The list stores «Загруженные» as 7, the
     * settings' number, which is no choice of it: the stored value stays (it is synced too) and is read as meant.
     */
    public static int startScreen(@NonNull String stored) {
        int fragmentID = Integer.parseInt(stored);
        return fragmentID == Consts.FRAGMENT_SETTINGS ? Consts.FRAGMENT_SAVED : fragmentID;
    }

    @Override
    public void startFragment(int fragmentID, String url) {

        if (url.isEmpty()) {
            startFragment(fragmentID, false);
            return;
        }

        Fragment fragment;

        switch (fragmentID) {
            case Consts.FRAGMENT_AUDIOBOOK:
                fragment = BooksFragment.newInstance(url,
                        R.string.menu_audiobooks, Consts.MODEL_BOOKS);
                getViewState().showFragment(fragment, "audioBook");
                break;
            case Consts.FRAGMENT_GENRE:
                fragment = BooksFragment.newInstance(url,
                        R.string.menu_genre, Consts.MODEL_GENRE);
                getViewState().showFragment(fragment, "genre");
                break;
            case Consts.FRAGMENT_AUTOR:
                fragment = BooksFragment.newInstance(url,
                        R.string.menu_autor, Consts.MODEL_AUTOR);
                getViewState().showFragment(fragment, "autor");
                break;
            case Consts.FRAGMENT_ARTIST:
                fragment = BooksFragment.newInstance(
                        url, R.string.menu_artist, Consts.MODEL_ARTIST);
                getViewState().showFragment(fragment, "artist");
                break;
            case Consts.FRAGMENT_SETTINGS:
                if (BOOK_TOOLBAR.equals(url)) {
                    // alone on this screen, opened over the book: Back returns to the book
                    getViewState().showFragment(SettingsFragment.withRoot(BOOK_TOOLBAR), "settings:" + BOOK_TOOLBAR);
                } else {
                    startFragment(fragmentID, false);
                }
                break;
            case Consts.FRAGMENT_FAVORITE:
            case Consts.FRAGMENT_HISTORY:
            case Consts.FRAGMENT_SAVED:
                startFragment(fragmentID, false);
                break;
        }
    }

    @Override
    public void startFragment(int fragmentID, boolean b) {
        System.out.println(getViewState());
        Provider source = Provider.current();
        Fragment fragment;
        if (fragmentID == Consts.FRAGMENT_AUDIOBOOK) {
            if (source != null) {
                openAudiobooks(source);
            }
        } else if (fragmentID == Consts.FRAGMENT_GENRE) {
            startSection(source, source == null ? null : source.sections, R.string.menu_genre, Consts.MODEL_GENRE,
                    "genre");
        } else if (fragmentID == Consts.FRAGMENT_AUTOR) {
            startSection(source, source == null ? null : source.authors, R.string.menu_autor, Consts.MODEL_AUTOR,
                    "autor");
        } else if (fragmentID == Consts.FRAGMENT_ARTIST) {
            startSection(source, source == null ? null : source.performers, R.string.menu_artist,
                    Consts.MODEL_ARTIST, "artist");
        } else if (fragmentID == Consts.FRAGMENT_FAVORITE) {
            getViewState().showFragment(FavoritesSwitcher.remembered(mContext), FavoritesSwitcher.TAG);

        } else if (fragmentID == Consts.FRAGMENT_HISTORY) {
            fragment = FavoriteFragment.newInstance(R.string.menu_history,
                    Consts.TABLE_HISTORY);
            getViewState().showFragment(fragment, "history");
        } else if (fragmentID == Consts.FRAGMENT_SAVED) {
            fragment = FavoriteFragment.newInstance(R.string.menu_saved,
                    Consts.TABLE_SAVED);
            getViewState().showFragment(fragment, "saved");
        } else if (fragmentID == Consts.LAST_BOOK) {
            if (source != null) {
                openAudiobooks(source);
            }
            if (!b) {
                BooksDBModel booksDBModel = new BooksDBModel(mContext);
                BookPOJO bookPOJO = booksDBModel.getHistory();
                getViewState().showBooksActivity(bookPOJO);
            }
        } else if (fragmentID == Consts.FRAGMENT_SETTINGS) {
            getViewState().showFragment(new SettingsFragment(), "settings");
        }
    }

    @Override
    public void openSettingsOptimizeBattery(@NonNull DialogInterface dialogInterface) {
        try {
            getViewState().openActivity(
                    new Intent(ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (ActivityNotFoundException e) {
            getViewState().setBattaryOptimizeDisenbled(true);
        }
    }
}
