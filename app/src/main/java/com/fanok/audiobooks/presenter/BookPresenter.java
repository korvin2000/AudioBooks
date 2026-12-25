package com.fanok.audiobooks.presenter;

import static com.fanok.audiobooks.util.DownloadUtil.getDownloadManager;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.IBinder;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.offline.Download;
import androidx.media3.exoplayer.offline.DownloadIndex;
import androidx.media3.exoplayer.offline.DownloadManager;
import androidx.preference.PreferenceManager;
import com.arellomobile.mvp.InjectViewState;
import com.arellomobile.mvp.MvpPresenter;
import com.fanok.audiobooks.BookRemovedException;
import com.fanok.audiobooks.FragmentOnlyException;
import com.fanok.audiobooks.NoAudioException;
import com.fanok.audiobooks.VideoOnlyException;
import com.fanok.audiobooks.CookesExeption;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.policy.DefaultCover;
import com.fanok.audiobooks.policy.EmbeddedCover;
import com.fanok.audiobooks.EncodingExeption;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.Url;
import com.fanok.audiobooks.activity.ActivityCookies;
import com.fanok.audiobooks.activity.CarModeActivity;
import com.fanok.audiobooks.activity.SleepTimerActivity;
import com.fanok.audiobooks.adapter.ListFocus;
import com.fanok.audiobooks.search.BookAvailability;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.interface_pacatge.book_content.Activity;
import com.fanok.audiobooks.interface_pacatge.book_content.ActivityPresenter;
import com.fanok.audiobooks.interface_pacatge.book_content.AudioModelInterfece;
import com.fanok.audiobooks.model.AudioDBModel;
import com.fanok.audiobooks.model.AudioListDBModel;
import com.fanok.audiobooks.model.AudioModel;
import com.fanok.audiobooks.model.BookmarkRules;
import com.fanok.audiobooks.model.BooksDBModel;
import com.fanok.audiobooks.model.OtherArtistModel;
import com.fanok.audiobooks.model.OtherSourceModel;
import com.fanok.audiobooks.net.RateLimitedException;
import com.fanok.audiobooks.pojo.AudioListPOJO;
import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.OtherArtistPOJO;
import com.fanok.audiobooks.pojo.StorageUtil;
import com.fanok.audiobooks.room.BookmarkEntity;
import com.fanok.audiobooks.service.Checkpoint;
import com.fanok.audiobooks.service.MediaPlayerService;
import com.fanok.audiobooks.service.PlaybackSettings;
import com.fanok.audiobooks.util.BookProgress;
import com.fanok.audiobooks.util.DownloadUtil;
import com.fanok.audiobooks.util.ErrorReport;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import io.reactivex.Observer;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;


@InjectViewState
public class BookPresenter extends MvpPresenter<Activity> implements ActivityPresenter {
    private static final String TAG = "BookPresenter";

    public static final String Broadcast_PLAY_PREVIOUS = "PlayPriveos";
    public static final String Broadcast_PLAY_NEXT = "PlayNext";
    /** Toggles: the play/pause button and the PLAY_PAUSE key. */
    public static final String Broadcast_PLAY = "Play";
    /** The PLAY key: plays, never pauses. */
    public static final String Broadcast_RESUME = "Resume";
    /** The PAUSE key: pauses, never plays. */
    public static final String Broadcast_PAUSE = "Pause";
    public static final String Broadcast_SEEK_TO = "SeekTo";
    /** Back to where the last jump started (MediaPlayerService.undoSeek). */
    public static final String Broadcast_SEEK_UNDO = "SeekUndo";
    /**
     * Marks the place the player is at, in the book of the extra "url" only (MediaPlayerService.addBookmark); the
     * service answers with BookActivity.Broadcast_BOOKMARK_ADDED.
     */
    public static final String Broadcast_ADD_BOOKMARK = "AddBookmark";
    public static final String Broadcast_SEEK_NEXT_30 = "SeekToNext30";

    public static final String Broadcast_SEEK_PREVIOUS_10 = "SeekToPrevious10";

    public static final String Broadcast_SHOW_TITLE = "SHOW_TITLE";

    public static final String Broadcast_SET_SPEED = "SET_SPEED";

    public static final String Broadcast_Equalizer = "Equalizer";

    private final BookPOJO mBookPOJO;

    private AudioDBModel mAudioDBModel;

    private AudioListDBModel mAudioListDBModel;

    private final OtherSourceModel mOtherSourceModel;

    private AudioModelInterfece mAudioModel;

    private ArrayList<AudioPOJO> mAudioPOJO;

    /** Index of each chapter of {@link #mAudioPOJO} in the book's full list when it is the offline subset, else null. */
    private int[] mOrdinals;

    /** The playing chapter's index in the book's full list while the player holds this book, else -1. */
    private int mPlayingChapter = -1;

    /** Legacy last-chapter title, shown until the chapter list is loaded; never used to resume. */
    private String last = "";

    private BooksDBModel mBooksDBModel;

    private final CompositeDisposable mDisposables = new CompositeDisposable();

    private static float speed = 1;

    /** The speed dialog's minus / plus on a TV: 0.05x a press, from PlaybackSettings.MIN_SPEED to MAX_SPEED. */
    private static final int SPEED_STEPS_PER_UNIT = 20;
    /**
     * A touch screen's finer grid, 0.01x, one for both its controls: the slider and the minus / plus beside the speed,
     * which reach any hundredth a finger cannot hit on the slider.
     */
    private static final int FINE_STEPS_PER_UNIT = 100;
    /** A D-pad press on the slider: 0.25x. */
    private static final int SPEED_KEY_STEPS = 25;

    /** The open speed dialog, or null; it belongs to the current screen and goes with it. */
    private AlertDialog mSpeedDialog;

    private boolean mIsOfflineFallback = false;

    /** The list shown is a sold book's fragment ({@link #playFragment}): played as a sample, never downloaded. */
    private boolean mIsSample = false;

    private Throwable mLastError = null;

    /** Numbers the chapter loads: an offline result is dropped once a newer load started or the screen is gone. */
    private int mAudioLoadId;

    /** The chapter load and the other-readers lookup under way: a repeated {@link #getAudio} replaces them. */
    private Disposable mAudioLoad;
    private Disposable mOtherArtistLoad;
    /** The chapter load whose «На других сайтах» lookup was started: one per load, after its chapters came. */
    private int mOtherSourcesLoad;
    /** The chapter load during which this screen last handed the book to the player (a tap, Play, a resume). */
    private int mHandedLoad;

    private final ServiceConnection serviceConnection;

    //the context the service was bound through; unbinding must use the very same one
    private Context bindContext;

    private Context mContext;

    private boolean error = false;

    private SharedPreferences pref;

    private ArrayList<OtherArtistPOJO> mOtherArtistPOJOS;

    /** The other narrators are being loaded or were loaded; the description asks on every show. */
    private boolean mOtherArtistsRequested = false;

    private int state = BottomSheetBehavior.STATE_COLLAPSED;

    public int getState() {
        return state;
    }

    public BookPresenter(@NonNull BookPOJO bookPOJO, @NonNull Context context) {
        mBookPOJO = bookPOJO;
        mBooksDBModel = new BooksDBModel(context);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    mBooksDBModel.addHistory(mBookPOJO);
                } catch (Exception ignored) {}
            }
        }).start();
        mAudioDBModel = new AudioDBModel(context);
        mAudioModel = new AudioModel(context);
        mAudioListDBModel = new AudioListDBModel(context);
        mOtherSourceModel = new OtherSourceModel();
        pref = PreferenceManager.getDefaultSharedPreferences(context);
        mContext = context;

        //commands go through MediaPlayerService.start and broadcasts; the binding only ties the service to this screen
        serviceConnection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
            }
        };
    }

    public ArrayList<OtherArtistPOJO> getOtherArtistPOJOS() {
        return mOtherArtistPOJOS;
    }

    /** Loads the book's other narrations once; their tab is shown only when there is at least one. */
    public void loadOtherArtists() {
        if (mOtherArtistsRequested) {
            return;
        }
        mOtherArtistsRequested = true;
        mDisposables.add(new OtherArtistModel().getOtherArtist(mBookPOJO)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(artists -> {
                    if (!artists.isEmpty()) {
                        getViewState().showOtherArtist(artists);
                    }
                }, e -> {
                    Log.d(TAG, "other narrators not loaded: " + e.getMessage());
                    mOtherArtistsRequested = false; // the next description show tries again
                }));
    }

    /** Other narrations found elsewhere (the description's own search): shown once, no load repeats them. */
    public void otherArtistsLoaded(@NonNull ArrayList<OtherArtistPOJO> artists) {
        if (mOtherArtistsRequested || artists.isEmpty()) {
            return;
        }
        mOtherArtistsRequested = true;
        getViewState().showOtherArtist(artists);
    }

    public static void setSpeedWithoutBroadcast(float value) {
        speed = PlaybackSettings.clampSpeed(value);
    }

    public static float getSpeed() {
        return speed;
    }

    private void setSpeed(float value) {
        value = PlaybackSettings.clampSpeed(value);
        speed = value;
        new StorageUtil(mContext).storeSpeed(value);
        playAtSpeed(value);
        getViewState().showSpeed(value);
    }

    /** "1,5×", "1×", "0,25×": the speed as the book's toolbar and menu show it. */
    public static String speedText(float value) {
        int hundredths = Math.round(PlaybackSettings.clampSpeed(value) * 100);
        int fraction = hundredths % 100;
        String text = String.valueOf(hundredths / 100);
        if (fraction != 0) {
            text += "," + (fraction % 10 == 0 ? String.valueOf(fraction / 10) : (fraction < 10 ? "0" : "") + fraction);
        }
        return text + "×";
    }

    /** The speed dialog's slider position of {@code value} (0.01x a position). */
    static int speedStep(float value) {
        return Math.round((PlaybackSettings.clampSpeed(value) - PlaybackSettings.MIN_SPEED) * FINE_STEPS_PER_UNIT);
    }

    /** The speed at a slider position, rounded to hundredths. */
    static float speedAt(int step) {
        float value = PlaybackSettings.MIN_SPEED + (float) step / FINE_STEPS_PER_UNIT;
        return PlaybackSettings.clampSpeed(Math.round(value * 100) / 100f);
    }

    /** {@link #speedStepped(float, int, int)} on a TV's 0.05x grid. */
    static float speedStepped(float value, int direction) {
        return speedStepped(value, direction, SPEED_STEPS_PER_UNIT);
    }

    /**
     * The speed one press of the dialog's minus ({@code direction} -1) or plus (+1) away: the next step of the grid of
     * {@code perUnit} steps a unit strictly below or above (at 0.05x 1,25× goes to 1,2× or 1,3×; 1,23× from a media
     * controller to 1,2× or 1,25×), within the player's range. A speed off a step only by float rounding counts as on
     * it; the result is always a whole step, no drift.
     */
    static float speedStepped(float value, int direction, int perUnit) {
        double steps = PlaybackSettings.clampSpeed(value) * (double) perUnit;
        int next = direction > 0 ? (int) Math.floor(steps + 1e-3) + 1 : (int) Math.ceil(steps - 1e-3) - 1;
        return PlaybackSettings.clampSpeed(next / (float) perUnit);
    }

    /** Plays at this speed without keeping it: the speed dialog's slider lets it be heard before OK. */
    private void playAtSpeed(float value) {
        Intent intent = new Intent(Broadcast_SET_SPEED);
        intent.putExtra("speed", PlaybackSettings.clampSpeed(value));
        getViewState().broadcastSend(intent);
    }

    @Override
    protected void onFirstViewAttach() {
        super.onFirstViewAttach();
        if (mAudioDBModel.isset(mBookPOJO.getUrl())) {
            last = mAudioDBModel.getName(mBookPOJO.getUrl());
        }

        if (!MediaPlayerService.isPlay()) {
            if (!last.isEmpty()) {
                getViewState().showTitle(last);
            }
        } else {
            getViewState().setImageDrawable(R.drawable.ic_pause);
            Intent broadcastIntent = new Intent(Broadcast_SHOW_TITLE);
            getViewState().broadcastSend(broadcastIntent);
        }
        getAudio();
    }

    /** The favourite items follow BookActivity's BookFavorites, which reads the book's state off the main thread. */
    @Override
    public void onCreateOptionsMenu(Menu menu) {
    }

    @Override
    public void onStop() {
        //the service binding is released in unbindPlayerService() when the screen is really finished:
        //unbinding on every stop (rotation, opening another screen) would release a paused player
    }

    @Override
    public void onCreate(final Context context) {
        if (mBooksDBModel == null || mContext == null) {
            mBooksDBModel = new BooksDBModel(context);
        }
        if (mAudioDBModel == null || mContext == null) {
            mAudioDBModel = new AudioDBModel(context);
        }
        if (mAudioModel == null || mContext == null) {
            mAudioModel = new AudioModel(context);
        }
        if (mAudioListDBModel == null || mContext == null) {
            mAudioListDBModel = new AudioListDBModel(context);
        }
        if (pref == null || mContext == null) {
            pref = PreferenceManager.getDefaultSharedPreferences(context);
        }
        mContext = context;
    }

    @Override
    public void onItemSelected(View view, int position) {
        if (mAudioPOJO != null && position >= 0 && position < mAudioPOJO.size()) {
            last = mAudioPOJO.get(position).getName();
            getViewState().showTitle(last);
            playAudio(position, 0, true);
        }
    }

    @Override
    public void onOptionsMenuItemSelected(MenuItem item) {
        //the favourite items and the speed are BookActivity's (BookFavorites, buttonSpeedClick)
        int itemId = item.getItemId();
        if (itemId == R.id.refresh) {
            getViewState().refreshActivity();
        } else if (itemId == R.id.share) {
            getViewState().shareTextUrl();
        } else if (itemId == R.id.addMainScreen) {
            getViewState().addToMainScreen(mBookPOJO);
        } else if (itemId == R.id.openSite) {
            Intent browserIntent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse(Provider.webUrl(mBookPOJO.getUrl())));
            getViewState().activityStart(browserIntent);
        } else if (itemId == R.id.sleep_timer) {
            Intent sleepIntent = new Intent(mContext, SleepTimerActivity.class);
            getViewState().activityStart(sleepIntent);
        } else if (itemId == R.id.car_mode) {
            //it drives the player, so the player must hold a book (this screen loads its own into it)
            if (MediaPlayerService.currentBook() == null) {
                getViewState().showToast(R.string.car_mode_no_book);
            } else {
                getViewState().activityStart(new Intent(mContext, CarModeActivity.class));
            }
        } else if (itemId == R.id.equalizer) {
            Intent breadCast = new Intent(Broadcast_Equalizer);
            getViewState().broadcastSend(breadCast);
        } else if (itemId == R.id.settings) {
            getViewState().startMainActivity(Consts.FRAGMENT_SETTINGS);
        }
    }

    /** Called by Moxy when the screen is gone for good; playback is the service's business and goes on. */
    @Override
    public void onDestroy() {
        mAudioLoadId++; // an offline load still running finds nothing to hand its chapters to
        mDisposables.dispose();
        unbindPlayerService();
        mAudioDBModel.closeDB();
        mAudioListDBModel.closeDB();
        mBooksDBModel.closeDB();
        super.onDestroy();
    }

    private void onCompleteAudio() {
        if (mAudioPOJO != null && !mAudioPOJO.isEmpty()) {
            if (mAudioPOJO.size() == 1 && mAudioPOJO.get(0).getUrl() != null && mAudioPOJO.get(0).getUrl().isEmpty()) {
                getViewState().showToast(mAudioPOJO.get(0).getName());
                return;
            }
            Log.d(TAG, "onComplete");
            if (!error && !mIsOfflineFallback) {
                mAudioListDBModel.syncChapters(mBookPOJO, mAudioPOJO);
            }

            String restoring = MediaPlayerService.restoringBookUrl();
            if (mBookPOJO.getUrl().equals(MediaPlayerService.currentBookUrl())
                    || mBookPOJO.getUrl().equals(restoring)) {
                //the player already holds this book (e.g. opened from the notification), or reads it from the
                //database to play («Слушать последнюю книгу» at start): show it, never restart it
                getViewState().broadcastSend(new Intent(Broadcast_SHOW_TITLE));
                getViewState().showProgres(false);
                return;
            }

            Checkpoint checkpoint = resumePoint();
            int curentTrack = checkpoint.chapterIndex;
            AudioPOJO pojo = mAudioPOJO.get(curentTrack);
            Checkpoint saved = new StorageUtil(mContext.getApplicationContext()).loadCheckpoint(mBookPOJO.getUrl());
            if (mOrdinals != null && saved != null
                    && (curentTrack >= mOrdinals.length || mOrdinals[curentTrack] != saved.chapterIndex)) {
                getViewState().showLongToast(R.string.resume_not_held); //told, not silently replaced
            }
            //another book plays, or is read from the database to play
            boolean otherPlays = MediaPlayerService.isPlay() || restoring != null;
            if (!otherPlays) {
                getViewState().showTitle(pojo.getName());
            }

            boolean keepOtherBook = pref.getBoolean("reproductionPref", true) && otherPlays;
            if (!keepOtherBook) {
                //one command; autoplay decides the intent, nothing toggles afterwards
                playAudio(curentTrack, checkpoint.positionMs, pref.getBoolean("autoPlayPref", false));
            } else {
                //play now toggles the other book: say once how to switch to this one
                getViewState().showSwitchBookHint();
            }
            getViewState().setSelected(curentTrack, pojo.getName());

            getViewState().showProgres(false);
        }
    }

    /** Where to resume this book: its checkpoint, mapped onto the loaded (possibly offline) chapter list. */
    private Checkpoint resumePoint() {
        String url = mBookPOJO.getUrl();
        Checkpoint saved = new StorageUtil(mContext.getApplicationContext()).loadCheckpoint(url);
        if (saved == null) {
            return new Checkpoint(url, 0, 0);
        }
        if (mOrdinals == null) {
            return saved.clampTo(mAudioPOJO.size());
        }
        int nearest = 0;
        for (int i = 0; i < mOrdinals.length; i++) {
            if (mOrdinals[i] == saved.chapterIndex) {
                return new Checkpoint(url, i, saved.positionMs);
            }
            if (mOrdinals[i] < saved.chapterIndex) {
                nearest = i;
            }
        }
        //the chapter has no offline copy: the nearest one before it that has, from its beginning (else the first)
        return new Checkpoint(url, nearest, 0);
    }

    /**
     * A TV gets minus and plus buttons (a remote moves a slider in big jumps), and each press keeps the speed at once:
     * «Закрыть», back or a tap outside only close. A touch screen gets them too, finer, over the slider: the speed is
     * heard while it changes, only OK keeps it, and Cancel, back or a tap outside return to the speed the dialog
     * opened with.
     */
    @Override
    public void buttonSpeedClick(View view) {

        final boolean tv = ListFocus.isTv(view.getContext());
        final float initial = speed;
        final float[] chosen = {speed};
        final boolean[] confirmed = {tv}; // a TV kept every press already: closing has nothing to undo
        dismissSpeedDialog();

        final AlertDialog.Builder popDialog = new AlertDialog.Builder(view.getContext());
        popDialog.setIcon(R.drawable.ic_speedometer);
        popDialog.setTitle(view.getContext().getString(R.string.title_set_speed_popup));
        popDialog.setView(speedStepper(view.getContext(), tv, chosen));

        if (tv) {
            popDialog.setPositiveButton(R.string.close, null);
        } else {
            popDialog.setPositiveButton(R.string.ok,
                    (dialog, which) -> {
                        confirmed[0] = true;
                        if (chosen[0] != speed) {
                            setSpeed(chosen[0]);
                        }
                        dialog.dismiss();
                    });
            popDialog.setNegativeButton(R.string.cancel, null);
        }
        // bottom left: back to 1x and close; always set, a previewed speed must not keep playing
        popDialog.setNeutralButton(R.string.speed_standard, (dialog, which) -> {
            confirmed[0] = true;
            setSpeed(1f);
        });
        popDialog.setOnDismissListener(dialog -> {
            mSpeedDialog = null;
            if (!confirmed[0]) {
                playAtSpeed(initial);
            }
        });

        mSpeedDialog = popDialog.show();
    }

    /**
     * The speed dialog's minus, speed and plus. On a TV a press moves the speed by 0.05x and keeps it, from the speed
     * kept now (a media controller may have changed it while the dialog is open). On a touch screen a press moves it by
     * 0.01x and the slider under it by any hundredth: both play {@code chosen[0]} without keeping it.
     */
    private View speedStepper(Context context, boolean tv, final float[] chosen) {
        final View content = LayoutInflater.from(context).inflate(R.layout.dialog_stepper, null);
        final TextView value = content.findViewById(R.id.stepValue);
        final View down = content.findViewById(R.id.stepDown);
        final View up = content.findViewById(R.id.stepUp);
        down.setContentDescription(context.getString(tv ? R.string.speed_down : R.string.speed_down_fine));
        up.setContentDescription(context.getString(tv ? R.string.speed_up : R.string.speed_up_fine));
        value.setText(speedText(chosen[0]));
        // never disabled at an end: a focused button that turns disabled sends a TV remote's focus elsewhere
        if (tv) {
            View.OnClickListener step = button -> {
                setSpeed(speedStepped(speed, button == up ? 1 : -1));
                value.setText(speedText(speed));
            };
            down.setOnClickListener(step);
            up.setOnClickListener(step);
            return content;
        }
        final SeekBar seek = content.findViewById(R.id.stepSlider);
        seek.setVisibility(View.VISIBLE);
        //no SeekBar.setMin below API 26: position 0 is PlaybackSettings.MIN_SPEED, the end MAX_SPEED
        seek.setMax(speedStep(PlaybackSettings.MAX_SPEED));
        seek.setKeyProgressIncrement(SPEED_KEY_STEPS);
        seek.setProgress(speedStep(chosen[0]));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) { // the buttons move it too, after setting chosen[0] themselves
                    chosen[0] = speedAt(progress);
                    value.setText(speedText(chosen[0]));
                    playAtSpeed(chosen[0]);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {

            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {

            }
        });
        View.OnClickListener step = button -> {
            chosen[0] = speedStepped(chosen[0], button == up ? 1 : -1, FINE_STEPS_PER_UNIT);
            value.setText(speedText(chosen[0]));
            seek.setProgress(speedStep(chosen[0]));
            playAtSpeed(chosen[0]);
        };
        down.setOnClickListener(step);
        up.setOnClickListener(step);
        return content;
    }

    /** Closes the speed dialog as a cancel would (the screen is going): an unconfirmed speed is not kept playing. */
    public void dismissSpeedDialog() {
        if (mSpeedDialog != null) {
            mSpeedDialog.dismiss();
        }
    }


    @Override
    public void buttomPreviousClick(View view) {
        if (mAudioPOJO != null && !mAudioPOJO.isEmpty()) {
            Intent broadcastIntent = new Intent(Broadcast_PLAY_PREVIOUS);
            getViewState().broadcastSend(broadcastIntent);
        }
    }

    @Override
    public void buttomPlayClick(View view) {
        if (MediaPlayerService.currentBookUrl() == null) {
            //no book in the player: start this one playing, from where it was left
            if (mAudioPOJO != null && !mAudioPOJO.isEmpty()) {
                Checkpoint checkpoint = resumePoint();
                playAudio(checkpoint.chapterIndex, checkpoint.positionMs, true);
            }
            return;
        }
        Intent broadcastIntent = new Intent(Broadcast_PLAY);
        getViewState().broadcastSend(broadcastIntent);
    }

    /** Whether the player holds another book than this loaded one, so holding play may switch to this one. */
    @Override
    public boolean canSwitchToThisBook() {
        String playing = MediaPlayerService.currentBookUrl();
        return playing != null && !playing.equals(mBookPOJO.getUrl()) && mAudioPOJO != null && !mAudioPOJO.isEmpty();
    }

    /** Replaces the other book in the player with this one, started where it was left, as a normal start does. */
    @Override
    public void switchToThisBook() {
        if (!canSwitchToThisBook()) {
            return;
        }
        Checkpoint checkpoint = resumePoint();
        AudioPOJO pojo = mAudioPOJO.get(checkpoint.chapterIndex);
        getViewState().showTitle(pojo.getName());
        getViewState().setSelected(checkpoint.chapterIndex, pojo.getName());
        playAudio(checkpoint.chapterIndex, checkpoint.positionMs, true);
    }

    @Override
    public void seekBy(long deltaMs) {
        Intent broadcastIntent = new Intent(deltaMs < 0 ? Broadcast_SEEK_PREVIOUS_10 : Broadcast_SEEK_NEXT_30);
        broadcastIntent.putExtra("ms", Math.abs(deltaMs));
        getViewState().broadcastSend(broadcastIntent);
    }

    @Override
    public void seekChange(int progress) {
        Intent broadcastIntent = new Intent(Broadcast_SEEK_TO);
        broadcastIntent.putExtra("postion", progress);
        getViewState().broadcastSend(broadcastIntent);
    }

    @Override
    public void buttomNextClick(View view) {
        if (mAudioPOJO != null && !mAudioPOJO.isEmpty()) {
            Intent broadcastIntent = new Intent(Broadcast_PLAY_NEXT);
            getViewState().broadcastSend(broadcastIntent);
        }

    }

    @Override
    public void setImageDrawable(int id) {
        getViewState().setImageDrawable(id);
    }

    /** The player's progress; while it plays this book, also the description's time line (BookProgress). */
    @Override
    public void updateTime(int timeCurrent, int timeEnd, int buffered) {
        getViewState().updateTime(timeCurrent, timeEnd, buffered);
        if (mPlayingChapter >= 0 && playsThisBook()) {
            BookProgress.position(mBookPOJO.getUrl(), mPlayingChapter, timeCurrent);
        }
    }

    /** The player's chapter: when it is this book's, the progress that follows is in it. */
    @Override
    public void setSelected(int pos, @NonNull String name) {
        if (playsThisBook()) { // another book's chapter of the same number and name is not this one's
            getViewState().setSelected(pos, name);
        }
        mPlayingChapter = playsThisBook() && mAudioPOJO != null && pos >= 0 && pos < mAudioPOJO.size()
                && name.equals(mAudioPOJO.get(pos).getName()) ? ordinal(mOrdinals, pos) : -1;
    }

    private boolean playsThisBook() {
        return mBookPOJO.getUrl() != null && mBookPOJO.getUrl().equals(MediaPlayerService.currentBookUrl());
    }

    /** The index in the book's full list of chapter {@code index} of a list that is the subset {@code ordinals}, or all. */
    static int ordinal(@Nullable int[] ordinals, int index) {
        return ordinals != null && index < ordinals.length ? ordinals[index] : index;
    }

    /** The chapters' lengths in seconds (0 = unknown), in their order. */
    public static int[] secondsOf(@NonNull List<AudioPOJO> chapters) {
        int[] seconds = new int[chapters.size()];
        for (int i = 0; i < seconds.length; i++) {
            seconds[i] = chapters.get(i).getTime();
        }
        return seconds;
    }

    /** The book's chapter lengths, in its full list's order, for the description's time line. */
    private void feedChapters(@NonNull int[] seconds) {
        if (seconds.length > 0 && mBookPOJO.getUrl() != null) {
            BookProgress.chapters(mBookPOJO.getUrl(), seconds);
        }
    }

    /** The player's chapter title: shown only while it plays this book, as {@link #setSelected}. */
    @Override
    public void showTitle(@NonNull String title) {
        if (playsThisBook()) { // another book's chapter would replace this one's place
            getViewState().showTitle(title);
        }
    }

    @Override
    public void stateCollapsed() {
        state = BottomSheetBehavior.STATE_COLLAPSED;
        getViewState().stateCollapsed();
    }

    @Override
    public void stateExpanded() {
        state = BottomSheetBehavior.STATE_EXPANDED;
        getViewState().stateExpanded();
    }

    @Override
    public void stateElse() {
        getViewState().stateElse();
    }

    @UnstableApi
    @Override
    public void dowland(HashSet<String> data) {
        if (mAudioPOJO == null || mIsSample) return; // a fragment is none of the book's chapters
        DownloadUtil.addDownloads(mContext, mBookPOJO, mAudioPOJO, data);
    }
    @UnstableApi
    @Override
    public void delete(HashSet<String> data) {
        if (data == null || data.isEmpty() || mBookPOJO == null || mBookPOJO.getUrl() == null || mIsSample) return;

        final boolean isImported = mBookPOJO.getUrl().contains("/imported/");
        com.fanok.audiobooks.util.DownloadStorageHelper.deleteChapters(mContext, mBookPOJO.getUrl(), new HashSet<>(data),
                (deleted, total) -> {
                    getViewState().showToast(mContext.getString(R.string.delete_result, deleted, total));
                    if (isImported || mIsOfflineFallback) {
                        getAudio();
                    } else {
                        getViewState().updateAdapter();
                    }
                });
    }

    @Override
    public void getAudio() {
        error = false;
        mIsOfflineFallback = false;
        mIsSample = false;
        mLastError = null;
        final int load = ++mAudioLoadId;
        if (mOtherArtistLoad != null) {
            mDisposables.remove(mOtherArtistLoad); // the earlier load's lookup leaves the new load's requests room
            mOtherArtistLoad = null;
        }
        if (mAudioLoad != null) {
            mDisposables.remove(mAudioLoad); // disposes it: the earlier load says nothing more
            mAudioLoad = null;
        }
        getViewState().showProgres(true);

        // For imported/local books — skip network, load from DB directly
        if (mBookPOJO.getUrl() != null && mBookPOJO.getUrl().contains("/imported/")) {
            try {
                ArrayList<AudioListPOJO> list = mAudioListDBModel.get(mBookPOJO.getUrl());
                ArrayList<AudioPOJO> audioPOJOS = new ArrayList<>();
                if (list != null) {
                    for (AudioListPOJO pojo : list) {
                        AudioPOJO audioPOJO = new AudioPOJO();
                        audioPOJO.setName(pojo.getAudioName());
                        audioPOJO.setBookName(pojo.getBookName() != null ? pojo.getBookName() : "");
                        audioPOJO.setUrl(pojo.getAudioUrl() != null ? pojo.getAudioUrl() : "");
                        audioPOJO.setTime(pojo.getTime());
                        audioPOJO.setTimeStart(pojo.getTimeStart());
                        audioPOJO.setTimeFinish(pojo.getTimeEnd());
                        audioPOJOS.add(audioPOJO);
                    }
                }
                mAudioPOJO = audioPOJOS;
                mOrdinals = null;
                feedChapters(secondsOf(mAudioPOJO));
                getViewState().showData(mAudioPOJO, mBookPOJO.getUrl(), mAudioPOJO.size());
                getViewState().showProgres(false);
                error = false;
                onCompleteAudio();
            } catch (Exception e) {
                Log.e(TAG, "getAudio: imported book error", e);
                getViewState().showProgres(false);
                getViewState().showToast("Ошибка загрузки импортированной книги: " + e.getMessage());
            }
            return;
        }
        // its site's covers are never requested: the one in its audio, at once from the chapters kept for it (online,
        // offline or after a failed page alike); its page's first chapter follows in onNext
        EmbeddedCover.fetch(mContext, mBookPOJO.getUrl(), null);
        // a book whose every chapter is downloaded plays from them at once, the site's list follows quietly; any
        // other book asks its site first and falls back to what is held (offline: at once)
        boolean online = Consts.isNetworkAvailable(mContext);
        // online the site's list follows (fetchAudio), and «На других сайтах» after it (findOnOtherSites)
        new Thread(() -> loadOfflineLocalAudioSync(load, online), "offline-fallback-thread").start();
    }

    /**
     * «На других сайтах», once per chapter load and only after the book's own list came or failed: its searches do
     * not compete with the book's page and playlist. The tab shows at the first site found and grows with the rest.
     */
    private void findOnOtherSites(int load) {
        if (load != mAudioLoadId || load == mOtherSourcesLoad) {
            return;
        }
        mOtherSourcesLoad = load;
        mOtherSourceModel.getOtherArtist(mBookPOJO)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(new Observer<ArrayList<OtherArtistPOJO>>() {
                    @Override
                    public void onComplete() {
                    }

                    @Override
                    public void onError(@NotNull Throwable e) {
                        Log.d(TAG, String.valueOf(e.getMessage()));
                    }

                    @Override
                    public void onNext(@NotNull ArrayList<OtherArtistPOJO> bookPOJOS) {
                        mOtherArtistPOJOS = bookPOJOS;
                        if (!bookPOJOS.isEmpty()) {
                            getViewState().showOtherSource(); // the tab once, its list replaced as more come
                        }
                    }

                    @Override
                    public void onSubscribe(@NotNull Disposable d) {
                        mOtherArtistLoad = replace(mOtherArtistLoad, d);
                    }
                });
    }

    /** {@code next} tracked in place of {@code previous}, which is cancelled when still running. */
    private Disposable replace(Disposable previous, Disposable next) {
        if (previous != null) {
            mDisposables.remove(previous); // removes and disposes it
        }
        mDisposables.add(next);
        return next;
    }

    /** What a chapter load shows while its site's list comes ({@link #fetchAudio}): nothing held, the site's first. */
    private static final int SITE_FIRST = 0;
    /** Every chapter held and handed to the player: the site's list replaces them only when it adds chapters. */
    private static final int WHOLE_HELD = 1;
    /** Some chapters held and handed to the player at the book's place: the site's list adds the rest. */
    private static final int PART_HELD = 2;
    /** Some held and listed, the book's place in another: handed to the player with the site's list or its failure. */
    private static final int PART_LISTED = 3;

    @OptIn(markerClass = UnstableApi.class)
    /**
     * The book's chapters from its site, while {@code shown} (SITE_FIRST ... PART_LISTED) is listed. Held chapters
     * listed stay on a failure, without a second look at the disk; the site's list that replaces them goes to a player
     * holding them in place ({@link MediaPlayerService#offerList}).
     */
    private void fetchAudio(int load, int shown) {
        mAudioModel.getAudio(mBookPOJO.getUrl())
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(new Observer<ArrayList<AudioPOJO>>() {
                    private boolean kept;

                    @Override
                    public void onComplete() {
                        if (load == mAudioLoadId) {
                            if (shown == SITE_FIRST || (shown == PART_LISTED && mHandedLoad != load)) {
                                // the book's place, unless a held chapter was chosen meanwhile
                                onCompleteAudio();
                            } else if (!kept) {
                                mAudioListDBModel.syncChapters(mBookPOJO, mAudioPOJO);
                            }
                        }
                        findOnOtherSites(load); // the book is handed to the player first
                    }
                    @UnstableApi
                    @Override
                    public void onError(@NotNull Throwable e) {
                        Log.e(TAG, "getAudio network error: ", e);
                        BookAvailability.learn(mBookPOJO.getUrl(), BookAvailability.failed(e));
                        findOnOtherSites(load); // a book the site sells or removed is still sought elsewhere
                        if (shown == WHOLE_HELD || load != mAudioLoadId) {
                            return;
                        }
                        mLastError = e;
                        if (shown == SITE_FIRST) {
                            new Thread(() -> loadOfflineLocalAudioSync(load, false), "offline-fallback-thread").start();
                            return;
                        }
                        tellPartial(); // the held chapters listed stay
                        if (shown == PART_LISTED && mHandedLoad != load) {
                            onCompleteAudio(); // the nearest held place, said
                        }
                    }

                    @Override
                    public void onNext(@NotNull ArrayList<AudioPOJO> bookPOJOS) {
                        BookAvailability.learn(mBookPOJO.getUrl(), BookAvailability.loaded(bookPOJOS.size()));
                        if (load != mAudioLoadId) {
                            return;
                        }
                        if (shown != SITE_FIRST && keepsHeld(mAudioPOJO, mOrdinals, bookPOJOS, shown == WHOLE_HELD,
                                playsThisBook() || mHandedLoad == load)) {
                            kept = true; // the held chapters listed stay, as the player has them
                            return;
                        }
                        mIsOfflineFallback = false;
                        mIsSample = false;
                        mAudioPOJO = bookPOJOS;
                        mOrdinals = null;
                        if (DefaultCover.replaces(mBookPOJO.getUrl()) && !bookPOJOS.isEmpty()) {
                            // its site's covers are never requested: the one in its audio, in the background
                            EmbeddedCover.fetch(mContext, mBookPOJO.getUrl(), bookPOJOS.get(0).getUrl());
                        }
                        feedChapters(secondsOf(mAudioPOJO));
                        getViewState().showData(mAudioPOJO, mBookPOJO.getUrl(), mAudioPOJO.size());
                        error = false;
                        // a player holding the held chapters goes on in this list; the chapter it plays is marked here
                        MediaPlayerService.offerList(mContext.getApplicationContext(), mBookPOJO.getUrl(), mAudioPOJO);
                        if (mPlayingChapter >= 0 && mPlayingChapter < mAudioPOJO.size()) {
                            getViewState().setSelected(mPlayingChapter, mAudioPOJO.get(mPlayingChapter).getName());
                        }
                        if (playsThisBook()) {
                            getViewState().broadcastSend(new Intent(Broadcast_SHOW_TITLE));
                        }
                    }

                    @Override
                    public void onSubscribe(@NotNull Disposable d) {
                        mAudioLoad = replace(mAudioLoad, d);
                    }
                });
    }

    /**
     * Whether the held chapters listed ({@code held}, at {@code ordinals} of the book's list) stay rather than the
     * site's list: a whole book unless the site adds chapters at its end (the same ones, or ones changed in place,
     * stay as the player has them); a partly downloaded one when the site lists just the chapters held, or, while the
     * player has them ({@code playerHas}), when some held chapter is not named so at its place there: the player could
     * not go on in that list, and screen and player must show one list.
     */
    static boolean keepsHeld(@NonNull List<AudioPOJO> held, @Nullable int[] ordinals, @NonNull List<AudioPOJO> site,
            boolean whole, boolean playerHas) {
        if (whole) {
            return !appended(held, site);
        }
        boolean same = site.size() == held.size();
        boolean fits = true;
        for (int i = 0; i < held.size(); i++) {
            String name = held.get(i).getName();
            int at = ordinal(ordinals, i);
            same = same && java.util.Objects.equals(name, site.get(i).getName());
            fits = fits && at < site.size() && java.util.Objects.equals(name, site.get(at).getName());
        }
        return same || (playerHas && !fits);
    }

    /** Whether {@code site} is {@code held} with chapters added at its end, the held ones in place by name. */
    private static boolean appended(@Nullable List<AudioPOJO> held, @NonNull List<AudioPOJO> site) {
        if (held == null || site.size() <= held.size()) {
            return false;
        }
        for (int i = 0; i < held.size(); i++) {
            if (!java.util.Objects.equals(held.get(i).getName(), site.get(i).getName())) {
                return false;
            }
        }
        return true;
    }

    @OptIn(markerClass = UnstableApi.class)
    private void loadOfflineLocalAudioSync(int load, boolean siteFollows) {
        ArrayList<AudioPOJO> localAudio = new ArrayList<>();
        ArrayList<Integer> localOrdinals = new ArrayList<>();

        boolean foundSaved = false;
        int rowsTotal = 0;
        int[] rowSeconds = new int[0];
        if (mBookPOJO != null && mBookPOJO.getUrl() != null) {
            try {
                java.util.List<com.fanok.audiobooks.room.BooksAudioEntity> savedList = mAudioListDBModel.getRows(mBookPOJO.getUrl());
                //rows kept only for their export (ordinal below -1, sorted first) are no chapter of the book's list:
                //online they are left out (the site's list follows), offline listed past its end
                int listRows = 0;
                for (com.fanok.audiobooks.room.BooksAudioEntity row : savedList) {
                    if (row.ordinal >= -1) listRows++;
                }
                rowsTotal = siteFollows ? listRows : savedList.size();
                //every listed chapter's length, held or not, at its place: the time line counts the whole book
                rowSeconds = new int[listRows];
                int listed = 0;
                int past = listRows;
                if (!savedList.isEmpty()) {
                    DownloadIndex downloadIndex = null;
                    try {
                        downloadIndex = getDownloadManager().getDownloadIndex();
                    } catch (Exception ignored) {}

                    java.util.List<com.fanok.audiobooks.download.DownloadIds.Entry> entries =
                            DownloadUtil.entriesOf(mBookPOJO.getUrl(), savedList);
                    for (int j = 0; j < savedList.size(); j++) {
                        com.fanok.audiobooks.room.BooksAudioEntity row = savedList.get(j);
                        //the chapter's index in the full list: its recorded ordinal (rows from before it: their place)
                        int ordinal;
                        if (row.ordinal < -1) {
                            if (siteFollows) continue;
                            ordinal = past++;
                        } else {
                            ordinal = row.ordinal >= 0 ? row.ordinal : listed;
                            listed++;
                            if (ordinal < listRows) rowSeconds[ordinal] = row.time;
                        }
                        // Only the chapter's own row identifies its copy: the recorded export, its own local
                        // file, or the completed Media3 download of its remote URL.
                        String resolvedUrl = com.fanok.audiobooks.util.DownloadStorageHelper.localCopyOf(mContext, row);
                        if (resolvedUrl == null && downloadIndex != null
                                && com.fanok.audiobooks.util.DeletionPlanner.isRemote(row.urlAudio)) {
                            Download download = DownloadUtil.find(downloadIndex, entries.get(j), row.urlAudio);
                            if (download != null && download.state == Download.STATE_COMPLETED) resolvedUrl = row.urlAudio;
                        }

                        if (resolvedUrl != null) {
                            // an exported copy is exactly its chapter: the stream's clipping no longer applies
                            boolean ownCopy = resolvedUrl.equals(row.localUri);
                            AudioPOJO audioPOJO = new AudioPOJO();
                            audioPOJO.setName(row.nameAudio);
                            audioPOJO.setBookName(row.booksName);
                            audioPOJO.setUrl(resolvedUrl);
                            audioPOJO.setTime(row.time);
                            audioPOJO.setTimeStart(ownCopy ? -1 : row.timeStart);
                            audioPOJO.setTimeFinish(ownCopy ? -1 : row.timeEnd);
                            localAudio.add(audioPOJO);
                            localOrdinals.add(ordinal);
                        }
                    }

                    if (!localAudio.isEmpty()) {
                        foundSaved = true;
                    }
                }
            } catch (Exception ex) {
                Log.w(TAG, "getAudio: offline fallback failed", ex);
            }
        }
        final boolean finalFoundSaved = foundSaved;
        final int finalRowsTotal = rowsTotal;
        final int[] finalRowSeconds = rowSeconds;
        final ArrayList<AudioPOJO> finalLocalAudio = localAudio;
        final int[] finalOrdinals = new int[localOrdinals.size()];
        for (int i = 0; i < finalOrdinals.length; i++) {
            finalOrdinals[i] = localOrdinals.get(i);
        }

        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                if (load != mAudioLoadId) {
                    return; // the screen is gone, or a newer load replaced this one
                }
                boolean whole = finalRowsTotal > 0 && finalLocalAudio.size() == finalRowsTotal;
                if (siteFollows && finalLocalAudio.isEmpty()) {
                    fetchAudio(load, SITE_FIRST); // nothing is downloaded: the site's list first
                    return;
                }
                mIsOfflineFallback = true;
                mIsSample = false;
                mAudioPOJO = finalLocalAudio;
                mOrdinals = finalOrdinals;
                feedChapters(finalRowSeconds);
                // only the held chapters are listed: the book's status counts them against all its saved rows
                getViewState().showData(mAudioPOJO, mBookPOJO.getUrl(), finalRowsTotal);
                getViewState().showProgres(false);
                if (!finalLocalAudio.isEmpty()) {
                    error = false;
                    // listed and playable at once, the site's list adds the rest; a book whose place is in a chapter
                    // not held waits for it (or its failure) to be handed to the player at that place
                    boolean handNow = !siteFollows || whole || handsHeldAtOnce(finalOrdinals);
                    if (handNow) {
                        tellPartial();
                        onCompleteAudio();
                    }
                    if (siteFollows) {
                        fetchAudio(load, whole ? WHOLE_HELD : handNow ? PART_HELD : PART_LISTED);
                    }
                } else if (mLastError instanceof BookRemovedException) {
                    // taken down, only a video or a sold fragment: told in the dialog that offers the other sources
                    getViewState().showLoadError(mContext.getString(BookDescriptionPresenter.errorMessage(mLastError)),
                            null, fragmentOf(mLastError) != null);
                    error = true;
                } else if (mLastError instanceof CookesExeption
                        && ActivityCookies.passes(Provider.ofUrl(mBookPOJO.getUrl()))) {
                    // the site's browser check, not a broken book: «Пройти», as the description offers
                    getViewState().showSiteCheckOffer(Provider.ofUrl(mBookPOJO.getUrl()));
                    error = true;
                } else {
                    String errDetail = mLastError != null ? (" (" + mLastError.getClass().getSimpleName() + (mLastError.getMessage() != null ? ": " + mLastError.getMessage() : "") + ")") : "";
                    // what failed, told as on the description screen (no answer, site changed, no network ...);
                    // a rate limit (429) is a wait, not an error of the book: how long, when the site said
                    String head = mLastError instanceof RateLimitedException
                            && ((RateLimitedException) mLastError).retryAfterSeconds > 0
                            ? mContext.getString(R.string.site_rate_limited_after, Url.hostOf(mBookPOJO.getUrl()),
                                    ((RateLimitedException) mLastError).retryAfterSeconds)
                            : mContext.getString(BookDescriptionPresenter.errorMessage(mLastError));
                    getViewState().showLoadError(head + errDetail, ErrorReport.of(mLastError, mBookPOJO.getUrl()), false);
                    error = true;
                }
            }
        });
    }

    /** The held chapters of a book its site took down, or has only as a video or a sold fragment, still play: said. */
    private void tellPartial() {
        if (mLastError instanceof BookRemovedException) {
            getViewState().showLongToast(mLastError instanceof VideoOnlyException
                    ? R.string.book_video_only_partial : mLastError instanceof FragmentOnlyException
                    ? R.string.book_fragment_only_partial : mLastError instanceof NoAudioException
                    ? R.string.book_no_audio_partial : R.string.book_taken_down_partial);
        }
    }

    /**
     * Whether a partly downloaded book goes to the player before its site's list: its place (the first chapter, never
     * played) is in a held chapter, or the player has or restores the book already and is not moved by a load.
     */
    private boolean handsHeldAtOnce(@NonNull int[] ordinals) {
        String url = mBookPOJO.getUrl();
        if (url.equals(MediaPlayerService.currentBookUrl()) || url.equals(MediaPlayerService.restoringBookUrl())) {
            return true;
        }
        Checkpoint saved = new StorageUtil(mContext.getApplicationContext()).loadCheckpoint(url);
        int place = saved == null ? 0 : saved.chapterIndex;
        for (int ordinal : ordinals) {
            if (ordinal == place) {
                return true;
            }
        }
        return false;
    }

    /** The trial of a sold book the last load found, null when there is none to listen to. */
    @Nullable
    private static ArrayList<AudioPOJO> fragmentOf(@Nullable Throwable error) {
        ArrayList<AudioPOJO> fragment = error instanceof FragmentOnlyException
                ? ((FragmentOnlyException) error).fragment : null;
        return fragment == null || fragment.isEmpty() ? null : fragment;
    }

    /**
     * «Слушать фрагмент»: the sold book's trial as its chapter list, played as the chapters held offline are: never
     * stored as the book's list (the whole book is not this), one chapter named «Фрагмент».
     */
    public void playFragment() {
        ArrayList<AudioPOJO> fragment = fragmentOf(mLastError);
        if (fragment == null || mBookPOJO == null) {
            return;
        }
        if (fragment.size() == 1) {
            fragment.get(0).setName(mContext.getString(R.string.book_fragment_chapter));
        }
        mIsOfflineFallback = true;
        mIsSample = true; // the player stores no place, length or mark of it under the book
        mAudioPOJO = fragment;
        mOrdinals = null;
        feedChapters(secondsOf(mAudioPOJO));
        getViewState().showData(mAudioPOJO, mBookPOJO.getUrl(), mAudioPOJO.size());
        error = false;
        String name = fragment.get(0).getName();
        getViewState().showTitle(name);
        playAudio(0, 0, true); // asked for: it plays at once, from its start
        getViewState().setSelected(0, name);
        getViewState().showProgres(false);
    }

    /** Binds through the application context; {@link #unbindPlayerService()} releases it through the same one. */
    private void bindPlayerService(Intent playerIntent) {
        if (bindContext != null) {
            return; //already bound: a single binding, released exactly once
        }
        Context app = mContext.getApplicationContext();
        app.bindService(playerIntent, serviceConnection, Context.BIND_AUTO_CREATE);
        bindContext = app;
    }

    /** Releases the binding made by {@link #playAudio}; safe to call any number of times. */
    private void unbindPlayerService() {
        Context app = bindContext;
        if (app == null) {
            return;
        }
        bindContext = null;
        try {
            app.unbindService(serviceConnection);
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "service was not bound", e);
        }
    }

    /**
     * Goes to a mark of this book in one command: its chapter found again in the list as loaded now (offline, the
     * downloaded chapters only), at its position; playing when the player plays or a jump resumes playback
     * ("seekToPausePref"), else paused there. A chapter not in the list is said, not guessed: false then.
     */
    public boolean goToBookmark(@NonNull BookmarkEntity mark) {
        if (mAudioPOJO == null || mAudioPOJO.isEmpty()) {
            getViewState().showToast(R.string.bookmark_not_loaded);
            return false;
        }
        List<String> names = new ArrayList<>(mAudioPOJO.size());
        for (AudioPOJO chapter : mAudioPOJO) {
            names.add(chapter.getName());
        }
        int index = BookmarkRules.resolve(names, mOrdinals, mark.chapterIndex, mark.chapterName);
        if (index < 0) {
            //an offline list holds the downloaded chapters only
            getViewState().showToast(mOrdinals != null ? R.string.bookmark_not_downloaded
                    : R.string.bookmark_chapter_gone);
            return false;
        }
        last = names.get(index);
        getViewState().showTitle(last);
        return playAudio(index, mark.positionMs,
                MediaPlayerService.isPlay() || pref.getBoolean("seekToPausePref", true), true);
    }

    /** Hands the book to the player in one command: this chapter, this position, this intent. */
    private void playAudio(int audioIndex, long positionMs, boolean play) {
        playAudio(audioIndex, positionMs, play, false);
    }

    /**
     * @param exact a place the listener chose (a bookmark), played from exactly, never rewound as a resume is
     * @return whether the player took the command
     */
    private boolean playAudio(int audioIndex, long positionMs, boolean play, boolean exact) {
        if (mAudioPOJO == null || audioIndex < 0 || audioIndex >= mAudioPOJO.size()) {
            return false;
        }
        String url = mAudioPOJO.get(audioIndex).getUrl();
        if (url == null || url.isEmpty()) {
            getViewState().showToast(mAudioPOJO.get(audioIndex).getName());
            return false;
        }
        try {
            MediaPlayerService.start(mContext, new MediaPlayerService.Request(mBookPOJO, mBookPOJO.getUrl(),
                    mAudioPOJO, mOrdinals, audioIndex, positionMs, play, exact, mIsSample));
        } catch (RuntimeException e) {
            Log.e(TAG, "Failed to start the player", e);
            return false;
        }
        mHandedLoad = mAudioLoadId;
        bindPlayerService(new Intent(mContext, MediaPlayerService.class));
        return true;
    }
}
