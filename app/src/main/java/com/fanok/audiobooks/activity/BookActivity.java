package com.fanok.audiobooks.activity;

import static android.view.KeyEvent.KEYCODE_MEDIA_PLAY;
import static android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
import static com.fanok.audiobooks.Consts.handleUserInput;
import static com.fanok.audiobooks.Consts.isServiceRunning;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_SEEK_UNDO;
import static com.fanok.audiobooks.presenter.BookPresenter.Broadcast_SHOW_TITLE;
import static com.fanok.audiobooks.service.MediaPlayerService.countAudioWereShowingRatingPopUp;

import com.fanok.audiobooks.FontScale;
import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.app.SearchManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.util.Log;
import android.util.Xml;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatSeekBar;
import androidx.appcompat.widget.Toolbar;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.media3.common.util.UnstableApi;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.alimuzaffar.lib.pin.PinEntryEditText;
import com.arellomobile.mvp.MvpAppCompatActivity;
import com.arellomobile.mvp.presenter.InjectPresenter;
import com.arellomobile.mvp.presenter.ProvidePresenter;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.TvSeekBar;
import com.fanok.audiobooks.Url;
import com.fanok.audiobooks.adapter.AudioAdapter;
import com.fanok.audiobooks.adapter.BooksListAddapter;
import com.fanok.audiobooks.adapter.ListFocus;
import com.fanok.audiobooks.download.DownloadStatus;
import com.fanok.audiobooks.download.DownloadStatusText;
import com.fanok.audiobooks.adapter.SectionsPagerAdapter;
import com.fanok.audiobooks.interface_pacatge.book_content.Activity;
import com.fanok.audiobooks.model.FavoritePeople;
import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.OtherArtistPOJO;
import com.fanok.audiobooks.pojo.StorageUtil;
import com.fanok.audiobooks.policy.DefaultCover;
import com.fanok.audiobooks.policy.EmbeddedCover;
import com.fanok.audiobooks.fragment.DescriptionBookFragment;
import com.fanok.audiobooks.policy.OwnCover;
import com.fanok.audiobooks.policy.ParentalControl;
import com.fanok.audiobooks.presenter.BookPresenter;
import com.fanok.audiobooks.service.Checkpoint;
import com.fanok.audiobooks.service.MediaPlayerService;
import com.fanok.audiobooks.service.SeekStep;
import com.fanok.audiobooks.util.BookProgress;
import com.fanok.audiobooks.util.ChapterText;
import com.fanok.audiobooks.util.CoverCorners;
import com.fanok.audiobooks.util.DownloadStorageHelper;
import com.fanok.audiobooks.util.RemainingTime;
import com.fanok.audiobooks.util.SeekUndo;
import com.fanok.audiobooks.android_equalizer.DialogEqualizerFragment;
import com.google.android.gms.tasks.Task;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.google.android.play.core.review.ReviewInfo;
import com.google.android.play.core.review.ReviewManager;
import com.google.android.play.core.review.ReviewManagerFactory;
import com.google.gson.GsonBuilder;
import com.squareup.picasso.Picasso;
import com.squareup.picasso.Target;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.xmlpull.v1.XmlPullParser;

public class BookActivity extends MvpAppCompatActivity implements Activity {

    /** The screen at the chosen font scale (FontScale). */
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(FontScale.wrap(newBase));
    }

    private static final String TAG = "BookActivity";

    public static final String Broadcast_SET_IMAGE = "SetImage";
    public static final String Broadcast_SET_PROGRESS = "SetProgress";
    public static final String Broadcast_SET_SELECTION = "SetSelection";
    public static final String Broadcast_SET_TITLE = "SetTitle";
    public static final String Broadcast_SHOW_RATING = "ShowRating";
    /** The player offers the way back from a jump: "position" and the chapter's "name"; neither ends the offer. */
    public static final String Broadcast_SEEK_UNDO_OFFER = "SeekUndoOffer";
    /** The player stored a mark (BookmarkSheet): its "id", its book's "url", "added" false when the place had one. */
    public static final String Broadcast_BOOKMARK_ADDED = "BookmarkAdded";
    public static final String Broadcast_UPDATE_ADAPTER = "UpdateAdapter";

    public static final String Broadcast_SHOW_EQUALIZER = "ShowEqualizer";


    private static String showingView;
    /** The screen that set {@link #showingView} last: only it clears it, not one destroyed after the next resumed. */
    private static Object sShowingOwner;
    private final Object mShowingToken = new Object();


    private ImageButton mButtonCollapse;
    private LinearLayout mTopButtonsControls;
    private LinearLayout mPlayer;
    private TextView mRadioAll;
    private ImageButton mSelectionClose;
    /** The top row shows how many chapters are chosen, not the playing chapter (bindSelectionBar). */
    private boolean mShowingCount;
    private ImageButton mDelete;
    private ImageButton mDownland;
    /** Under the playing chapter's name: where the book stands ({@link #bindProgress}); none on TV and tablets. */
    @Nullable
    private TextView mNameSub;
    /** Whether that line fits the top row under the name at this font size. */
    private boolean mNameSubFits;
    /** A chapter name's digits and other symbols in the theme's colours ({@link ChapterText#colored}). */
    private int mDigitColor;
    private int mSymbolColor;
    /**
     * The book's block above the chapters (beside them in landscape): cover, title, author, reader and the whole
     * book's progress, shown or hidden by {@link #mCoverToggle}; none on TV and tablets.
     */
    @Nullable
    private View mPlayerBook;
    /** The row under the progress line, and the block and chapters under the row ({@link #liftPlayer}). */
    @Nullable
    private View mPlayerTopRow;
    @Nullable
    private View mPlayerBody;
    @Nullable
    private ImageButton mCoverToggle;
    private ImageView mPlayerCover;
    private ProgressBar mPlayerBookProgress;
    private TextView mPlayerBookProgressText;
    private boolean mPlayerBookShown;
    /** The block's cover was loaded; and the book whose default cover it shows until one is read from its audio. */
    private boolean mPlayerCoverBound;
    @Nullable
    private String mPlayerCoverWanted;
    private final EmbeddedCover.Listener mEmbeddedCover = (key, cover) -> {
        if (EmbeddedCover.isOf(key, mPlayerCoverWanted)) {
            bindPlayerCover();
        }
    };
    /** Where the book was left, read once per start; the playing book's place comes from BookProgress. */
    @Nullable
    private Checkpoint mCheckpoint;
    @Nullable
    private RemainingTime mRemaining;
    @Nullable
    private int[] mRemainingOf;
    private final BookProgress.Listener mBookProgress = bookUrl -> {
        if (bookUrl.equals(this.mBookPOJO.getUrl())) {
            bindProgress();
        }
    };

    public static String getShowingView() {
        return showingView;
    }

    private static final String ARG_BOOK = "arg_book";
    /** Far beyond the system long press (~500 ms), so a slow tap never switches books by accident. */
    private static final long SWITCH_BOOK_HOLD_MS = 2500;
    /** "Кнопки плеера": the collapsed player's rewind/forward and chapter buttons, one of them always on. */
    private static final String PREF_SEEK_BUTTONS = "seekButtonsPref";
    private static final String PREF_CHAPTER_BUTTONS = "chapterButtonsPref";
    /** Its rewind/forward: "smooth" (an icon without the step), "single" or "double" (a short and a long pair). */
    private static final String PREF_SEEK_MODE = "seek_mode";
    /**
     * The collapsed row's paddings, expand button and the chapter name's margin, and a button at its full width
     * (dp); with less room than {@code TOP_TITLE_MIN_DP} left beside the buttons the name gives way to them.
     */
    private static final int TOP_ROW_FIXED_DP = 72;
    private static final int TOP_BUTTON_DP = 56;
    private static final int TOP_TITLE_MIN_DP = 96;
    private static final String PREF_SAFE_NAVIGATION = "safeNavigationPref";
    /** The book's block above the chapters is shown (its toggle in the open player's top row); off by default. */
    private static final String PREF_PLAYER_COVER = "playerCoverPref";
    /** From this font scale the block has no reader line; from the larger one only the title and the author. */
    private static final float PLAYER_BOOK_NO_READER_SCALE = 1.3f;
    private static final float PLAYER_BOOK_COMPACT_SCALE = 1.5f;
    /**
     * Holding rewind/forward scrubs at {@code START_SPEED} times real time, doubling every {@code DOUBLING_MS} up to
     * {@code MAX_SPEED}; a chapter of many hours allows up to {@code MAX_SPEED_LONG}, crossing it in about
     * {@code CROSSING_MS}. The scrub stops {@code END_MARGIN_MS} short of the end, so a release there does not end
     * the chapter.
     */
    private static final double SEEK_HOLD_START_SPEED = 10;
    private static final double SEEK_HOLD_DOUBLING_MS = 1500;
    private static final double SEEK_HOLD_MAX_SPEED = 300;
    private static final double SEEK_HOLD_MAX_SPEED_LONG = 600;
    private static final double SEEK_HOLD_CROSSING_MS = 20_000;
    private static final int SEEK_HOLD_END_MARGIN_MS = 1000;
    /** After a scrub's seek, progress this far from its target and this soon is a tick sent before the seek. */
    private static final long SEEK_COMMIT_SETTLE_MS = 1000;
    private static final int SEEK_COMMIT_TOLERANCE_MS = 1500;
    /** Menu items that can be toolbar icons, in toolbar order, and the setting of each; the favourite pair shares one. */
    private static final int[] TOOLBAR_ITEMS = {R.id.addFavorite, R.id.favoriteAuthor, R.id.favoriteReader, R.id.share,
            R.id.playbackSpeed, R.id.download_delete, R.id.sleep_timer, R.id.car_mode, R.id.equalizer, R.id.bookmarks,
            R.id.settings, R.id.openSite, R.id.addMainScreen, R.id.refresh};
    private static final String[] TOOLBAR_KEYS = {"toolbar_favorite", "toolbar_favorite_author",
            "toolbar_favorite_reader", "toolbar_share", "toolbar_speed", "toolbar_download", "toolbar_sleep_timer",
            "toolbar_car_mode", "toolbar_equalizer", "toolbar_bookmarks", "toolbar_settings", "toolbar_open_site",
            "toolbar_main_screen", "toolbar_refresh"};
    /** The toolbar icons by default, as preferences.xml has them; the other actions stay in the overflow menu. */
    private static final List<String> TOOLBAR_DEFAULT = Arrays.asList("toolbar_favorite", "toolbar_speed",
            "toolbar_download", "toolbar_sleep_timer", "toolbar_car_mode", "toolbar_equalizer", "toolbar_main_screen");
    /** Set once {@link #newToolbarDefaults} ran. */
    private static final String PREF_TOOLBAR_DEFAULTS = "toolbar_defaults_8_5";
    /**
     * Widths in the book toolbar: the back arrow, the overflow; an action icon (styles.xml Widget.App.ActionButton)
     * and the speed as text (action_book_speed) are the dimens' {@link #toolbarWidth}, wider on a wide screen.
     */
    private static final int TOOLBAR_NAV_DP = 56;
    private static final int TOOLBAR_OVERFLOW_DP = 40;
    /** Below this width left by the icons the title and author are not shown at all. */
    private static final int TOOLBAR_TITLE_MIN_DP = 120;
    /** Set once the hint on holding play and the seek buttons was shown; it is shown only once. */
    private static final String PREF_HINT_SWITCH_BOOK = "hint_switch_book_shown";
    /** The toolbar's height from the layout, for when title and author are shown. */
    private int mToolbarHeight;
    private boolean mSwitchHintShowing;
    @InjectPresenter
    BookPresenter mPresenter;
    private TextView mSpeed;
    private RecyclerView mList;
    private TextView mNameCurent;
    private ProgressBar mProgressBar;
    private View mDownloadStatus;
    private TextView mDownloadStatusText;
    private ProgressBar mDownloadStatusBar;
    /** The book's download status as the chapter list last computed it; drives the status row and the menu title. */
    private DownloadStatus mLastDownloadStatus;
    private ImageButton mPreviousTop;
    private ImageButton mPlayTop;
    private ImageButton mNextTop;
    /** The collapsed player's rewind/forward and, outside them, the long pair. */
    private ImageButton mRewindTop;
    private ImageButton mForwardTop;
    private ImageButton mRewindLongTop;
    private ImageButton mForwardLongTop;
    /** The step of the collapsed player's rewind/forward: the single one, or the short one inside the long pair. */
    private SeekStep mTopStep = SeekStep.SINGLE;
    /** The chapter's name in the collapsed row, and whether it gives way to the buttons there (too many of them). */
    private View mPlayerTitle;
    private boolean mTopCompact;
    /** The rewind/forward button being held: it shows its own position meanwhile. */
    @Nullable
    private SeekHold mActiveSeekHold;
    /** The position the last hold sought to, and when. */
    private int mSeekCommitTarget;
    private long mSeekCommitAt;
    private TextView mTimeStart;
    private AppCompatSeekBar mSeekBar;
    private TextView mTimeEnd;
    private ImageButton mRewindLong;
    private ImageButton mRewind;
    private ImageButton mPreviousBottom;
    private ImageButton mPlayBottom;
    private ImageButton mNextBottom;
    private ImageButton mForward;
    private ImageButton mForwardLong;
    private TabLayout tabs;
    private SectionsPagerAdapter sectionsPagerAdapter;
    /** The comments fetch that decides whether their tab shows. */
    private io.reactivex.disposables.Disposable comentsCount;
    private BookPOJO mBookPOJO;
    private BottomSheetBehavior<LinearLayout> bottomSheetBehavior;
    private LinearLayoutManager mLinearLayoutManager;
    private SharedPreferences pref;

    /** The options menu while it exists: its favourite and speed items follow their state in place. */
    @Nullable
    private Menu mMenu;
    /** A remote's focus was on the toolbar's speed text as {@link #rebuildMenu} ran: its new view takes it back. */
    private boolean mSpeedFocused;
    /** The sleep timer of a TV (SleepTimerDialog) while it shows; it goes when the screen stops. */
    @Nullable
    private AlertDialog mSleepTimerDialog;
    /** The book's and its people's favourite state, shared by the toolbar, the ★ tab and the description. */
    private BookFavorites mFavorites;
    private final BookFavorites.Listener mFavoritesListener = this::onBookFavoritesChanged;

    private boolean mNotificationClick;

    @SuppressLint("UnsafeOptInUsageError")
    private AudioAdapter mAudioAdapter;

    /** The cover with the player, while it is open ({@link #showCoverPlayer}); and the poster it was opened with. */
    @Nullable
    private CoverPlayer mCoverPlayer;
    @Nullable
    private String mCoverPoster;
    private static final String STATE_COVER_PLAYER = "coverPlayer";
    private static final String STATE_COVER_POSTER = "coverPoster";
    /** The play buttons' icon as the player last set it: the cover's player opens with it. */
    private int mPlayIcon = R.drawable.ic_play;
    private final BroadcastReceiver setImage = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int id = intent.getIntExtra("id", R.drawable.ic_play);
            mPresenter.setImageDrawable(id);
        }
    };

    private final BroadcastReceiver seekUndoOffer = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            showSeekUndo(intent.getLongExtra("position", 0), intent.getStringExtra("name"));
        }
    };

    /** The offer to take a jump back, while it is on screen. */
    private Snackbar mSeekUndoBar;

    /** «Закладки», made when first opened. */
    @Nullable
    private BookmarkSheet mBookmarks;

    private final BroadcastReceiver showRating = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            showRatingDialog();
        }
    };

    private final BroadcastReceiver setProgress = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int timeCurrent = intent.getIntExtra("timeCurrent", 0);
            int timeEnd = intent.getIntExtra("timeEnd", 0);
            int buffered = intent.getIntExtra("buffered", 0);
            mPresenter.updateTime(timeCurrent, timeEnd, buffered);
        }
    };
    private final BroadcastReceiver setSelectionBroadcast = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int pos = intent.getIntExtra("postion", -1);
            String name = intent.getStringExtra("name");
            if (name != null) {
                mPresenter.setSelected(pos, name);
            }
        }
    };
    private final BroadcastReceiver setTitleBroadcast = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String title = intent.getStringExtra("title");
            if (title != null) {
                mPresenter.showTitle(title);
            }
        }
    };


    /** The player's audio session for an equalizer dialog that arrived while this screen was not resumed, or 0. */
    private int pendingEqualizerSession;

    private final BroadcastReceiver showEqualizer = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int sessionId = intent.getIntExtra("id", 0);
            if (sessionId <= 0) {
                return;
            }
            if (getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) {
                showEqualizer(sessionId);
            } else {
                //a dialog cannot be shown now: onResume shows it
                pendingEqualizerSession = sessionId;
            }
        }
    };

    private void showEqualizer(int sessionId) {
        try {
            DialogEqualizerFragment fragment = DialogEqualizerFragment.newBuilder()
                    .setAudioSessionId(sessionId)
                    .themeColor(ContextCompat.getColor(this, R.color.primaryColorEq))
                    .textColor(ContextCompat.getColor(this, R.color.textColor))
                    .setAccentColor(ContextCompat.getColor(this, R.color.secondaryColor))
                    .build();

            fragment.show(getSupportFragmentManager(), "eq");
        } catch (IllegalStateException ignored) {
        }
    }


    private final BroadcastReceiver updateAdapter = new BroadcastReceiver() {
        @UnstableApi
        @Override
        public void onReceive(Context context, Intent intent) {
            updateAdapter();
        }
    };


    public static void startNewActivity(@NonNull Context context, @NonNull BookPOJO bookPOJO) {
        startNewActivity(context, bookPOJO, false);
    }

    public static void startNewActivity(@NonNull Context context, @NonNull BookPOJO bookPOJO,
            boolean notificationClick) {
        Intent intent = new Intent(context, BookActivity.class);
        intent.putExtra("notificationClick", notificationClick);
        String json = new GsonBuilder().serializeNulls().create().toJson(bookPOJO);
        intent.putExtra(ARG_BOOK, json);
        //one policy for every way in; a "notificationClick" extra is never a reason to skip it
        if (!ParentalControl.isAllowed(context, bookPOJO)) {

            XmlPullParser parser = context.getResources().getXml(R.xml.pin_entry);
            try {
                parser.next();
                parser.nextTag();
            } catch (Exception e) {
                Log.d(TAG, "startNewActivity: ", e);
            }

            AttributeSet attr = Xml.asAttributeSet(parser);
            PinEntryEditText editText = new PinEntryEditText(context, attr);


            AlertDialog.Builder builder = new AlertDialog.Builder(context);
            builder.setTitle(R.string.enter_password)
                    .setCancelable(false)
                    .setView(editText)
                    .setNeutralButton(R.string.cancel, null)
                    .setPositiveButton(R.string.confirm, null);

            AlertDialog dialog = builder.create();
            if (context instanceof LoadBook) {
                // its blank loading screen has nothing else to show, whether the book opens or not
                dialog.setOnDismissListener(d -> ((LoadBook) context).finish());
            }
            dialog.setOnShowListener(dialogInterface -> {
                Objects.requireNonNull(editText.getText()).clear();
                editText.requestFocus();
                Button b = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                b.setEnabled(false);
                b.setOnClickListener(view -> openWithPin(context, editText, dialog, intent));
            });

            editText.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {

                }

                @Override
                public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {

                }

                @Override
                public void afterTextChanged(Editable editable) {
                    int size = Objects.requireNonNull(editText.getText()).toString().length();
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(size == 4);
                }
            });

            editText.setOnPinEnteredListener(str -> openWithPin(context, editText, dialog, intent));

            dialog.show();

        } else {
            context.startActivity(intent);
        }
    }

    /** Opens the book when the PIN is right; otherwise says why not (wrong, or locked for a while). */
    private static void openWithPin(@NonNull Context context, @NonNull PinEntryEditText editText,
            @NonNull AlertDialog dialog, @NonNull Intent intent) {
        ParentalControl.Verdict verdict = ParentalControl.verifyPin(context,
                Objects.requireNonNull(editText.getText()).toString());
        if (verdict.result == ParentalControl.Result.OK) {
            dialog.cancel();
            context.startActivity(intent);
        } else {
            Toast.makeText(context, ParentalControlActivity.pinMessage(context, verdict), Toast.LENGTH_SHORT).show();
            editText.getText().clear();
        }
    }

    /**
     * The player notification's content intent: the book screen from the saved book itself, no page fetch. Single
     * top, so tapping it while this book's screen is on top only brings it forward.
     */
    @NonNull
    public static Intent notificationIntent(@NonNull Context context, @NonNull BookPOJO bookPOJO) {
        Intent intent = new Intent(context, BookActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("notificationClick", true);
        intent.putExtra(ARG_BOOK, new GsonBuilder().serializeNulls().create().toJson(bookPOJO));
        return intent;
    }

    private static void refreshActivity(@NonNull Context context, @NonNull BookPOJO bookPOJO,
            boolean notificationClick) {
        Intent intent = new Intent(context, BookActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        intent.putExtra("notificationClick", notificationClick);
        String json = new GsonBuilder().serializeNulls().create().toJson(bookPOJO);
        intent.putExtra(ARG_BOOK, json);
        context.startActivity(intent);
        ((AppCompatActivity) context).finish();
    }


    @ProvidePresenter
    BookPresenter provideBookPresenter() {
        String json = getIntent().getStringExtra(ARG_BOOK);
        if (json == null) throw new NullPointerException();
        return new BookPresenter(BookPOJO.parceJsonToBookPojo(json), getApplicationContext());
    }

    @UnstableApi
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.d(TAG, "onCreate: called");

        Intent intent = getIntent();
        String json = intent.getStringExtra(ARG_BOOK);
        if (json == null) throw new NullPointerException();
        mBookPOJO = BookPOJO.parceJsonToBookPojo(json);
        mFavorites = new BookFavorites(this, mBookPOJO);
        mFavorites.setOwnCoverAction(this::askOwnCover);
        mFavorites.addListener(mFavoritesListener);

        pref = PreferenceManager
                .getDefaultSharedPreferences(this);

        setContentView(R.layout.activity_book);
        mButtonCollapse = findViewById(R.id.buttonCollapse);
        mTopButtonsControls = findViewById(R.id.topButtonsControls);
        mPlayer = findViewById(R.id.player);
        mRadioAll = findViewById(R.id.radioAll);
        mSelectionClose = findViewById(R.id.selectionClose);
        mDelete = findViewById(R.id.delete);
        mDownland = findViewById(R.id.dowland);
        mSpeed = findViewById(R.id.speed);
        mList = findViewById(R.id.list);
        mNameCurent = findViewById(R.id.name_curent);
        mProgressBar = findViewById(R.id.progressBar);
        mDownloadStatus = findViewById(R.id.downloadStatus);
        mDownloadStatusText = findViewById(R.id.downloadStatusText);
        mDownloadStatusBar = findViewById(R.id.downloadStatusBar);
        if (mDownloadStatus != null) {
            mDownloadStatus.setOnClickListener(view -> ClearSavedActivity.startActivity(this));
        }
        mPreviousTop = findViewById(R.id.previousTop);
        mPlayTop = findViewById(R.id.playTop);
        mNextTop = findViewById(R.id.nextTop);
        mRewindTop = findViewById(R.id.rewindTop);
        mForwardTop = findViewById(R.id.forwardTop);
        mRewindLongTop = findViewById(R.id.rewindLongTop);
        mForwardLongTop = findViewById(R.id.forwardLongTop);
        mPlayerTitle = findViewById(R.id.playerTitle);
        mTimeStart = findViewById(R.id.timeStart);
        mSeekBar = findViewById(R.id.seekBar);
        mTimeEnd = findViewById(R.id.timeEnd);
        mRewindLong = findViewById(R.id.rewindLong);
        mRewind = findViewById(R.id.rewind);
        mPreviousBottom = findViewById(R.id.previousBottom);
        mPlayBottom = findViewById(R.id.playBottom);
        mNextBottom = findViewById(R.id.nextBottom);
        mForward = findViewById(R.id.forward);
        mForwardLong = findViewById(R.id.forwardLong);
        mDigitColor = MaterialColors.getColor(mNameCurent, R.attr.chapterDigitColor);
        mSymbolColor = MaterialColors.getColor(mNameCurent, R.attr.chapterSymbolColor);
        setUpPlayerBook();

        MainActivity.setCloseApp(false);

        mNotificationClick = intent.getBooleanExtra("notificationClick", false);

        String themeName = pref.getString("pref_theme", getString(R.string.theme_dark_value));
        if (themeName.equals(getString(R.string.theme_dark_value))) {
            setTheme(R.style.AppTheme_NoActionBar);
        } else if (themeName.equals(getString(R.string.theme_light_value))) {
            setTheme(R.style.LightAppTheme_NoActionBar);
        } else if (themeName.equals(getString(R.string.theme_black_value))) {
            setTheme(R.style.AppThemeBlack_NoActionBar);
        }

        if (mBookPOJO != null && mBookPOJO.getName() != null) {
            setTitle(mBookPOJO.getName().trim());
        }

        sectionsPagerAdapter = new SectionsPagerAdapter(this, Objects.requireNonNull(mBookPOJO));
        ViewPager2 viewPager = findViewById(R.id.view_pager);
        viewPager.setAdapter(sectionsPagerAdapter);

        tabs = findViewById(R.id.tabs);
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        // the ★ tab is an icon in the colours of the tabs' titles; ОБЗОР before it stays the page shown first
        tabs.setTabIconTint(tabs.getTabTextColors());
        new TabLayoutMediator(tabs, viewPager, (tab, position) -> {
            if (sectionsPagerAdapter.kindAt(position) == SectionsPagerAdapter.FAVORITES) {
                tab.setIcon(favoritesTabIcon());
                tab.setContentDescription(R.string.menu_favorite);
            } else {
                tab.setText(sectionsPagerAdapter.getPageTitle(position));
            }
        }).attach();
        // the comments tab shows only when there are comments; its list reuses this fetch
        comentsCount = com.fanok.audiobooks.model.ComentsModel.shared(mBookPOJO.getUrl(), savedInstanceState == null)
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(comments -> {
                    if (!comments.isEmpty()) {
                        sectionsPagerAdapter.showComents(comments.size());
                    }
                }, e -> Log.d(TAG, "no comments tab: " + e));


        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setHomeButtonEnabled(true);
            actionBar.setDisplayHomeAsUpEnabled(true);
            if (mBookPOJO != null && mBookPOJO.getAutor() != null) {
                actionBar.setSubtitle(mBookPOJO.getAutor().trim());
            }
        }

        if (mButtonCollapse != null && mButtonCollapse.getVisibility() != View.INVISIBLE) {
            mButtonCollapse.setVisibility(View.INVISIBLE);
        }





        // decided by the inflated layout, not the screen size: a tablet in portrait has the phones' bottom sheet too
        ViewGroup.LayoutParams playerParams = mPlayer.getLayoutParams();
        if (playerParams instanceof CoordinatorLayout.LayoutParams
                && ((CoordinatorLayout.LayoutParams) playerParams).getBehavior() instanceof BottomSheetBehavior
                && !ListFocus.isTv()) {
            bottomSheetBehavior = BottomSheetBehavior.from(mPlayer);


            bottomSheetBehavior.addBottomSheetCallback(
                    new BottomSheetBehavior.BottomSheetCallback() {
                        @Override
                        public void onStateChanged(@NonNull View bottomSheet, int newState) {
                            hideSeekUndo(); // it is placed for the sheet as it was
                            if (actionBar != null) {
                                if (BottomSheetBehavior.STATE_COLLAPSED == newState) {
                                    mPresenter.stateCollapsed();
                                }
                            }

                            if (BottomSheetBehavior.STATE_EXPANDED == newState) {
                                if (mPlayer != null && mPlayer.getParent() instanceof View) {
                                    View parent = (View) mPlayer.getParent();
                                    parent.bringToFront();
                                    androidx.core.view.ViewCompat.setZ(parent, 32f);
                                }
                                mPresenter.stateExpanded();
                            } else {
                                mPresenter.stateElse();
                            }
                        }


                        @Override
                        public void onSlide(@NonNull View bottomSheet, float slideOffset) {
                            liftPlayer(slideOffset);
                            float alpha = 1 - slideOffset * 2;
                            if (mTopButtonsControls != null) {
                                mTopButtonsControls.animate().alpha(alpha).setDuration(0);
                            }
                            if (mProgressBar != null) {
                                mProgressBar.animate().alpha(alpha).setDuration(0);
                            }
                            mNameCurent.animate().alpha(alpha).setDuration(0);
                            if (mNameSub != null) {
                                mNameSub.animate().alpha(alpha).setDuration(0);
                            }
                            showTopButtons(alpha > 0.0);
                            mProgressBar.setVisibility(alpha <= 0.0 ? View.INVISIBLE : View.VISIBLE);

                            if (slideOffset > Consts.COLLAPS_BUTTON_VISIBLE) {
                                bindSelectionBar(true);
                                if (mButtonCollapse != null) {
                                    mButtonCollapse.setRotation(0);
                                    mButtonCollapse.setContentDescription(getString(R.string.collapse));
                                }
                                float alphaCollapse = (float) ((slideOffset - Consts.COLLAPS_BUTTON_VISIBLE)
                                        / Consts.COLLAPS_BUTTON_VISIBLE_STEP);
                                for (View view : new View[] {mButtonCollapse, mSelectionClose, mRadioAll, mDownland,
                                        mDelete, mNameCurent, mNameSub, mCoverToggle}) {
                                    if (view != null) {
                                        view.animate().alpha(alphaCollapse).setDuration(0);
                                    }
                                }
                            } else {
                                showExpandHint(Math.max(0, alpha));
                                bindSelectionBar(false);
                            }
                        }
                    });
            mPlayer.setOnClickListener(
                    view -> {
                        if (BottomSheetBehavior.STATE_COLLAPSED == bottomSheetBehavior.getState()) {
                            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                        }
                    });


            mButtonCollapse.setOnClickListener(view -> {
                if (BottomSheetBehavior.STATE_EXPANDED == bottomSheetBehavior.getState()) {
                    bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                } else if (BottomSheetBehavior.STATE_COLLAPSED == bottomSheetBehavior.getState()) {
                    bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                }
            });
            showExpandHint(1);
        }


        // the chapter selection: all <-> none, close, and the actions, which end it
        mRadioAll.setOnClickListener(view -> mAudioAdapter.setAllSelected(!mAudioAdapter.isAllSelected()));
        mSelectionClose.setOnClickListener(view -> mAudioAdapter.endSelection());
        mDownland.setOnClickListener(view -> {
            if (mAudioAdapter.getSelectedItemsSize() > 0) {
                mPresenter.dowland(mAudioAdapter.getSelectedItems());
                mAudioAdapter.endSelection();
            }
        });

        mDelete.setOnClickListener(view -> {
            if (mAudioAdapter != null && mAudioAdapter.getSelectedItemsSize() > 0) {
                final java.util.HashSet<String> chosen = mAudioAdapter.getSelectedItems();
                new AlertDialog.Builder(this)
                        .setTitle("Удаление загрузок")
                        .setMessage("Вы уверены, что хотите удалить выбранные файлы (" + chosen.size() + ")?")
                        .setPositiveButton("ОК", (dialog, which) -> {
                            mPresenter.delete(chosen);
                            mAudioAdapter.endSelection();
                        })
                        .setNegativeButton("Отмена", null)
                        .show();
            }
        });

        mAudioAdapter = new AudioAdapter();
        mAudioAdapter.setBookUrl(mBookPOJO.getUrl());
        mAudioAdapter.setListener((view, position) -> mPresenter.onItemSelected(view, position));
        mAudioAdapter.setStatusListener(this::showDownloadStatus);
        mList.setAdapter(mAudioAdapter);
        mLinearLayoutManager = new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false);
        mList.setLayoutManager(mLinearLayoutManager);
        mAudioAdapter.setSelectedListner(() -> bindSelectionBar(bottomSheetBehavior == null
                || bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_COLLAPSED));


        mSeekBar.setMax(100);
        if (mProgressBar != null) {
            mProgressBar.setMax(100);
        }

        if (mSeekBar instanceof TvSeekBar) {
            // --- Логика для ТВ ---
            // Безопасно приводим тип и устанавливаем кастомный слушатель
            ((TvSeekBar) mSeekBar).setOnSeekBarChangedByUserListener(new TvSeekBar.OnSeekBarChangedByUserListener() {
                @Override
                public void onProgressChangedByUser(TvSeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        // Этот код сработает ОДИН РАЗ, когда фокус уйдет с SeekBar на ТВ
                        mPresenter.seekChange(progress);
                    }
                }
            });
        } else {
            // --- Логика для Телефона ---
            // Если это обычный SeekBar, устанавливаем стандартный слушатель
            mSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    // Можно оставить пустым
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                    // the drag wins over a button held meanwhile
                    if (mActiveSeekHold != null) {
                        mActiveSeekHold.finish(false);
                    }
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    // Этот код сработает, когда пользователь отпустит палец от SeekBar на телефоне
                    mPresenter.seekChange(seekBar.getProgress());
                }
            });
        }


        if (mPlayTop != null) {
            mPlayTop.setOnClickListener(view -> mPresenter.buttomPlayClick(view));
            new SwitchBookHold().attach(mPlayTop);
        }
        //which of these show, and the step and icons of rewind/forward, follow the settings in onResume
        if (mPreviousTop != null) {
            mPreviousTop.setOnClickListener(view -> jumpChapter(view, false));
            mNextTop.setOnClickListener(view -> jumpChapter(view, true));
            bindSeek(mRewindTop, false, null);
            bindSeek(mForwardTop, true, null);
            bindSeek(mRewindLongTop, false, SeekStep.LONG);
            bindSeek(mForwardLongTop, true, SeekStep.LONG);
        }
        bindControls(mRewind, mPreviousBottom, mPlayBottom, mNextBottom, mForward, SeekStep.SHORT);
        bindSeek(mRewindLong, false, SeekStep.LONG);
        bindSeek(mForwardLong, true, SeekStep.LONG);
        mSpeed.setOnClickListener(v -> mPresenter.buttonSpeedClick(v));
        getSystemService(AUDIO_SERVICE);




        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (mAudioAdapter.isSelecting()) {
                    mAudioAdapter.endSelection();
                    return;
                }
                if (bottomSheetBehavior != null
                        && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
                    bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                    return;
                }

                // only a book alone in its task starts the main screen; screens below it are returned to
                if (mNotificationClick && isTaskRoot()) {
                    Intent intent = new Intent(BookActivity.this, MainActivity.class);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    intent.putExtra("notificationClick", true);
                    startActivity(intent);
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                }
            }
        });

        if (savedInstanceState != null && savedInstanceState.getBoolean(STATE_COVER_PLAYER)) {
            showCoverPlayer(savedInstanceState.getString(STATE_COVER_POSTER)); // open before the rotation
        }
    }

    /**
     * The open player's five buttons, rewind/forward by {@code step}: the sheet's bottom row (by the short step, the
     * long pair beside it), or the cover's ({@link #showCoverPlayer}; by the single step).
     */
    private void bindControls(@NonNull View rewind, @NonNull View previous, @NonNull View play, @NonNull View next,
            @NonNull View forward, @NonNull SeekStep step) {
        play.setOnClickListener(view -> mPresenter.buttomPlayClick(view));
        new SwitchBookHold().attach(play);
        previous.setOnClickListener(view -> jumpChapter(view, false));
        next.setOnClickListener(view -> jumpChapter(view, true));
        bindSeek(rewind, false, step);
        bindSeek(forward, true, step);
    }

    /** A tap seeks by {@code step} (null: the collapsed player's own, as set), a hold scrubs ({@link SeekHold}). */
    private void bindSeek(@Nullable View button, boolean forward, @Nullable SeekStep step) {
        if (button == null) {
            return;
        }
        button.setOnClickListener(view -> {
            long ms = (step != null ? step : mTopStep).millis(this);
            mPresenter.seekBy(forward ? ms : -ms);
        });
        new SeekHold(button, forward);
    }

    /**
     * The description's cover was tapped: the cover over the whole screen with the player ({@link CoverPlayer}). It
     * shows the book's own or downloaded cover, else {@code poster} (the description's, larger than the list's), else
     * the list's; its buttons have the sheet's handlers, and what it shows follows the player as the sheet does.
     */
    public void showCoverPlayer(@Nullable String poster) {
        if (mCoverPlayer != null || isFinishing()) {
            return;
        }
        mCoverPoster = poster;
        String local = DownloadStorageHelper.findLocalCoverForBook(this, mBookPOJO);
        String photo = local != null && !local.isEmpty() ? local
                : poster != null && !poster.trim().isEmpty() ? poster : mBookPOJO.getPhoto();
        CoverPlayer cover = new CoverPlayer(this, mBookPOJO, photo);
        bindControls(cover.rewind, cover.previous, cover.play, cover.next, cover.forward, SeekStep.SINGLE);
        cover.setOnKeyListener((dialog, keyCode, event) -> handleUserInput(this, event)); // a remote's media keys
        cover.setOnDismissListener(dialog -> {
            if (mActiveSeekHold != null) {
                mActiveSeekHold.finish(true); // held as it closed: its window took the release with it
            }
            mCoverPlayer = null;
            hideSeekUndo(); // it was shown over the cover
        });
        mCoverPlayer = cover;
        cover.showPlaying(mPlayIcon, getString(mPlayIcon == R.drawable.ic_pause ? R.string.pause : R.string.play));
        if (!mShowingCount) {
            cover.showChapter(mNameCurent.getText());
        }
        bindProgress();
        cover.show();
        broadcastSend(new Intent(Broadcast_SHOW_TITLE)); // the player answers with its chapter, icon and progress
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mCoverPlayer != null) {
            outState.putBoolean(STATE_COVER_PLAYER, true);
            outState.putString(STATE_COVER_POSTER, mCoverPoster);
        }
    }

    @Override
    public void stateCollapsed() {
        showTopButtons(true); // stateElse follows, and shows them too
        if (mProgressBar != null && mProgressBar.getVisibility() != View.VISIBLE) {
            mProgressBar.setVisibility(
                    View.VISIBLE);
        }
        if (bottomSheetBehavior != null) {
            showExpandHint(1);
        } else if (mButtonCollapse != null && mButtonCollapse.getVisibility() != View.INVISIBLE) {
            mButtonCollapse.setVisibility(View.INVISIBLE);
        }

        mAudioAdapter.endSelection();
        bindSelectionBar(false);
        liftPlayer(0);
        broadcastSend(new Intent(Broadcast_SHOW_TITLE));
    }

    @UnstableApi
    @Override
    public void stateExpanded() {
        if (mButtonCollapse != null) {
            mButtonCollapse.setRotation(0);
            mButtonCollapse.setContentDescription(getString(R.string.collapse));
        }
        showTopButtons(false);
        if (mProgressBar != null && mProgressBar.getVisibility() != View.INVISIBLE) {
            mProgressBar.setVisibility(
                    View.INVISIBLE);
        }
        if (mButtonCollapse != null && mButtonCollapse.getVisibility() != View.VISIBLE
                && !mAudioAdapter.isSelecting()) {
            mButtonCollapse.setVisibility(View.VISIBLE);
        }
        bindSelectionBar(true);
        liftPlayer(1);

        int selected = mAudioAdapter.getIndexSelected();
        boolean b = pref.getBoolean("scrollToSelectedPref", false);
        if (selected != -1 && b) {
            mLinearLayoutManager.scrollToPositionWithOffset(selected, 0);
        }

    }

    @Override
    public void stateElse() {
        show(mTopButtonsControls, true); // the chapter's name follows the slide (onSlide), not the drag's start
        if (mProgressBar != null) {
            mProgressBar.setVisibility(View.VISIBLE);
        }
    }

    /**
     * The phones' player: whether the line under the chapter's name fits, and the book's block with its toggle. The
     * block is as the toggle left it last time ({@link #PREF_PLAYER_COVER}), hidden until it is asked for; beside the
     * chapters in landscape, where the list is short; with a large font it keeps to the title and the author, so the
     * list keeps its rows. TV and tablets in landscape have their own player, without these views.
     */
    private void setUpPlayerBook() {
        mNameSub = findViewById(R.id.name_sub);
        mPlayerBook = findViewById(R.id.playerBook);
        mCoverToggle = findViewById(R.id.coverToggle);
        if (mNameSub == null || mPlayerBook == null || mCoverToggle == null) {
            return;
        }
        View row = (View) mNameSub.getParent().getParent();
        int room = getResources().getDimensionPixelSize(R.dimen.player_row_height) - heightOf(mProgressBar)
                - row.getPaddingTop() - row.getPaddingBottom();
        mNameSubFits = heightOf(mNameCurent) + heightOf(mNameSub) <= room;

        mPlayerCover = findViewById(R.id.playerCover);
        if (mPlayerCover != null) {
            CoverCorners.round(mPlayerCover);
        }
        mPlayerBookProgress = findViewById(R.id.playerBookProgress);
        mPlayerBookProgressText = findViewById(R.id.playerBookProgressText);
        float scale = getResources().getConfiguration().fontScale;
        if (scale >= PLAYER_BOOK_COMPACT_SCALE) {
            mPlayerBookProgress = null; // the book's progress is not shown: bindProgress leaves it alone
        }
        bindBookLine(R.id.playerBookTitle, mBookPOJO.getName());
        bindBookLine(R.id.playerBookAuthor, mBookPOJO.getAutor());
        String reader = mBookPOJO.getArtist() == null ? "" : mBookPOJO.getArtist().trim();
        bindBookLine(R.id.playerBookReader, reader.isEmpty() || scale >= PLAYER_BOOK_NO_READER_SCALE ? null
                : getString(R.string.player_reader, reader));
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            ((LinearLayout) findViewById(R.id.playerBody)).setOrientation(LinearLayout.HORIZONTAL);
            ViewGroup.LayoutParams book = mPlayerBook.getLayoutParams();
            book.width = getResources().getDimensionPixelSize(R.dimen.player_book_side_width);
            book.height = ViewGroup.LayoutParams.MATCH_PARENT;
            mPlayerBookProgressText.setMaxLines(2); // the narrow block's line wraps
        }
        mCoverToggle.setOnClickListener(view -> {
            pref.edit().putBoolean(PREF_PLAYER_COVER, !mPlayerBookShown).apply();
            // the list gets shorter under the block: the playing chapter, when in view, stays in view
            int playing = mAudioAdapter.getIndexSelected();
            boolean inView = playing >= mLinearLayoutManager.findFirstVisibleItemPosition()
                    && playing <= mLinearLayoutManager.findLastCompletelyVisibleItemPosition();
            showPlayerBook(!mPlayerBookShown);
            if (mPlayerBookShown && inView) {
                mList.scrollToPosition(playing);
            }
        });
        showPlayerBook(pref.getBoolean(PREF_PLAYER_COVER, false));
        mPlayerTopRow = findViewById(R.id.playerTopRow);
        mPlayerBody = findViewById(R.id.playerBody);
        liftPlayer(0);
    }

    /**
     * The open player hides the progress line, and its place is not left empty: the row moves up into it, and what
     * follows the row starts that much higher (the layout's negative margin). Folded, the row is under the line and
     * the rest under the row. {@code open} is the sheet's slide, 0 folded to 1 open; nothing on TV and tablets.
     */
    private void liftPlayer(float open) {
        if (mPlayerTopRow == null || mPlayerBody == null) {
            return;
        }
        float line = getResources().getDimension(R.dimen.player_progress_line);
        float opened = Math.max(0, Math.min(1, open));
        mPlayerTopRow.setTranslationY(-line * opened);
        mPlayerBody.setTranslationY(line * (1 - opened));
        if (mDownloadStatus != null) {
            mDownloadStatus.setTranslationY(line * (1 - opened));
        }
    }

    /** A text line of the book's block; gone when the book has none. */
    private void bindBookLine(int id, @Nullable String text) {
        TextView line = findViewById(id);
        String shown = text == null ? "" : text.trim();
        line.setText(shown);
        line.setVisibility(shown.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** The book's block and its toggle, in the accent colour while the block shows; the cover loads when first shown. */
    private void showPlayerBook(boolean shown) {
        mPlayerBookShown = shown;
        show(mPlayerBook, shown);
        if (mCoverToggle != null) {
            if (shown) {
                mCoverToggle.setColorFilter(
                        MaterialColors.getColor(mCoverToggle, androidx.appcompat.R.attr.colorAccent));
            } else {
                mCoverToggle.clearColorFilter();
            }
            mCoverToggle.setContentDescription(
                    getString(shown ? R.string.player_cover_hide : R.string.player_cover_show));
        }
        if (shown && !mPlayerCoverBound) {
            bindPlayerCover();
        }
    }

    /**
     * The block's cover, as the lists show it ({@link BooksListAddapter#loadCover}: the parental control's mask, the
     * default cover or the one read from the audio, the list's own image from its cache); a downloaded book's cover
     * file first, as on the description page; a book without any shows its default cover, as in the lists.
     */
    private void bindPlayerCover() {
        if (mPlayerCover == null) {
            return;
        }
        mPlayerCoverBound = true;
        String local = DownloadStorageHelper.findLocalCoverForBook(this, mBookPOJO);
        String photo = local != null && !local.isEmpty() ? local : mBookPOJO.getPhoto();
        show(mPlayerCover, true);
        mPlayerCoverWanted = BooksListAddapter.loadCover(mPlayerCover, mBookPOJO, photo);
    }

    /**
     * Where the book stands, reckoned as the description's time line is ({@link RemainingTime}): the line under the
     * playing chapter's name (the cover player's too) and the block's progress. It follows the progress this screen
     * already receives while the book plays, else its saved place; the views change only when their text does, about
     * once a minute.
     */
    private void bindProgress() {
        String url = mBookPOJO.getUrl();
        if (url == null || mNameSub == null && mCoverPlayer == null) {
            return;
        }
        int[] seconds = BookProgress.seconds(url);
        if (seconds != null && seconds != mRemainingOf) { // evicted lengths: the last known ones stay
            mRemainingOf = seconds;
            mRemaining = new RemainingTime(seconds);
        }
        if (mRemaining == null) {
            return;
        }
        String playing = MediaPlayerService.currentBookUrl();
        boolean other = playing != null && !playing.equals(url); // the name above is that book's chapter, not this one's
        boolean live = url.equals(playing) && BookProgress.chapter(url) >= 0;
        int chapter = live ? BookProgress.chapter(url) : mCheckpoint != null ? mCheckpoint.chapterIndex : -1;
        long position = live ? BookProgress.positionMs(url) : mCheckpoint != null ? mCheckpoint.positionMs : 0;
        RemainingTime.Line line = mRemaining.at(chapter, position, BookPresenter.getSpeed());
        String subtitle = other ? "" : ChapterText.subtitle(line, mRemaining.total());
        if (mCoverPlayer != null) {
            mCoverPlayer.showLine(subtitle);
        }
        if (mNameSub != null && !subtitle.contentEquals(mNameSub.getText())) {
            mNameSub.setText(subtitle);
            show(mNameSub, !mShowingCount && mNameSubFits && !subtitle.isEmpty());
        }
        if (mPlayerBookProgress == null) {
            return;
        }
        String progress = ChapterText.progress(line, mRemaining.total());
        if (!progress.contentEquals(mPlayerBookProgressText.getText())) {
            mPlayerBookProgressText.setText(progress);
            show(mPlayerBookProgress, !progress.isEmpty());
            show(mPlayerBookProgressText, !progress.isEmpty());
        }
        mPlayerBookProgress.setProgress(line.permille);
    }

    /** Shows the view or takes it out of the layout; nothing when it is so already, or absent in this layout. */
    private static void show(@Nullable View view, boolean shown) {
        int visibility = shown ? View.VISIBLE : View.GONE;
        if (view != null && view.getVisibility() != visibility) {
            view.setVisibility(visibility);
        }
    }

    /** The height the view takes for what it shows now, laid out or not. */
    private static int heightOf(@NonNull View view) {
        int unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        view.measure(unspecified, unspecified);
        return view.getMeasuredHeight();
    }

    /** The favourites of this book and its people; the ★ tab, the description and the cover's sheet use it too. */
    @NonNull
    public BookFavorites favorites() {
        return mFavorites;
    }

    /** The book or one of its people was marked or unmarked: the ★ tab's icon and the toolbar's items follow. */
    private void onBookFavoritesChanged() {
        TabLayout.Tab tab = tabs == null ? null
                : tabs.getTabAt(sectionsPagerAdapter.positionOfKind(SectionsPagerAdapter.FAVORITES));
        if (tab != null) {
            tab.setIcon(favoritesTabIcon());
        }
        if (mMenu != null && bindFavoriteItems(mMenu)) {
            rebuildMenu(); //an author or reader item came or went: the toolbar is laid out anew
        }
    }

    /** «Посоветовать другу» as the options menu was built with it (a member of «Сеть друзей» or not). */
    private boolean mRecommendShown;
    /**
     * The friends network changed while this screen shows: its snapshot may only now be read (the app opened on a
     * book), or the user joined. The menu is built anew when that changes whether «Посоветовать другу» is offered.
     */
    private final Runnable mFriendsChanged = () -> {
        if (com.fanok.audiobooks.friends.ui.RecommendSheet.available() != mRecommendShown) {
            rebuildMenu();
        }
    };

    /** invalidateOptionsMenu; a remote's focus on the toolbar's speed text goes to the rebuilt menu's new one. */
    private void rebuildMenu() {
        // left on the old view, the focus would drop to the toolbar's Up arrow
        MenuItem speed = mMenu == null ? null : mMenu.findItem(R.id.playbackSpeed);
        mSpeedFocused = speed != null && speed.getActionView() != null && speed.getActionView().isFocused();
        invalidateOptionsMenu();
    }

    private int favoritesTabIcon() {
        return mFavorites.isBook() ? R.drawable.ic_favorite_remove : R.drawable.ic_favorite_add;
    }

    /**
     * The book's add/remove pair, and the author and reader items: checked (filled icon) when a person of the field
     * is a favourite, hidden when the book names nobody. True when one of these two was shown or hidden.
     */
    private boolean bindFavoriteItems(@NonNull Menu menu) {
        boolean book = mFavorites.isBook();
        menu.findItem(R.id.addFavorite).setVisible(!book);
        menu.findItem(R.id.removeFavorite).setVisible(book);
        return bindPersonItem(menu.findItem(R.id.favoriteAuthor), FavoritePeople.AUTHOR, R.drawable.ic_favorite_author,
                R.drawable.ic_favorite_author_on)
                | bindPersonItem(menu.findItem(R.id.favoriteReader), FavoritePeople.READER,
                R.drawable.ic_favorite_reader, R.drawable.ic_favorite_reader_on);
    }

    private boolean bindPersonItem(@NonNull MenuItem item, int kind, int offIcon, int onIcon) {
        boolean shown = !mFavorites.people(kind).isEmpty();
        boolean changed = item.isVisible() != shown;
        item.setVisible(shown);
        boolean on = mFavorites.any(kind);
        if (item.isChecked() != on) {
            item.setChecked(on);
            item.setIcon(on ? onIcon : offIcon);
        }
        return changed;
    }

    /**
     * The author or reader item: one person is toggled at once, with a snackbar that can undo it; several are listed
     * in the favourites sheet, one row each.
     */
    private void togglePerson(int kind) {
        List<String> people = mFavorites.people(kind);
        if (people.size() > 1) {
            mFavorites.showSheet(this);
            return;
        }
        if (people.isEmpty()) {
            return;
        }
        String name = people.get(0);
        boolean on = mFavorites.toggle(kind, name);
        Snackbar bar = Snackbar.make(findViewById(R.id.view_pager),
                getString(on ? R.string.book_fav_added : R.string.book_fav_removed, name), Snackbar.LENGTH_LONG)
                .setAction(R.string.undo, v -> mFavorites.undo(kind, name));
        //above the collapsed player, which is drawn over the screen's bottom
        if (bottomSheetBehavior != null && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED) {
            bar.setAnchorView(mPlayer);
        }
        bar.show();
    }

    private void hideSeekUndo() {
        if (mSeekUndoBar != null) {
            mSeekUndoBar.dismiss();
            mSeekUndoBar = null;
        }
    }

    /**
     * A jump of the place in this screen's book: «Вернуться на 12:40 · Глава 3» for a few seconds; its action asks
     * the player to go back there. No chapter name: the offer is over.
     */
    private void showSeekUndo(long positionMs, @Nullable String chapterName) {
        hideSeekUndo();
        if (chapterName == null || mBookPOJO == null
                || !TextUtils.equals(mBookPOJO.getUrl(), MediaPlayerService.currentBookUrl())) {
            return;
        }
        String name = ChapterText.shown(chapterName);
        if (!name.isEmpty() && TextUtils.isDigitsOnly(name)) {
            name = getString(R.string.seek_undo_chapter, name);
        }
        //a layout without the sheet (tablet, TV) has the player always open beside the pages
        int state = bottomSheetBehavior == null ? BottomSheetBehavior.STATE_EXPANDED : bottomSheetBehavior.getState();
        boolean open = state != BottomSheetBehavior.STATE_COLLAPSED && state != BottomSheetBehavior.STATE_HIDDEN;
        //the open sheet is drawn in its own layer over the screen: a bar made on the screen would be under it
        View host = mCoverPlayer != null ? mCoverPlayer.controls
                : open && bottomSheetBehavior != null ? mPlayer : findViewById(R.id.view_pager);
        Snackbar bar = Snackbar.make(host,
                getString(R.string.seek_undo, ChapterText.duration((int) (positionMs / 1000)), name),
                (int) SeekUndo.WINDOW_MS)
                .setAction(R.string.seek_undo_action, v -> broadcastSend(new Intent(Broadcast_SEEK_UNDO)));
        if (mCoverPlayer != null) {
            bar.setAnchorView(mCoverPlayer.controls); // over the cover with the player, above its buttons
        } else if (open) {
            //above the open player's seek bar and buttons, which stay free to use meanwhile
            bar.setAnchorView((View) mSeekBar.getParent());
        } else if (state == BottomSheetBehavior.STATE_COLLAPSED) {
            //above the collapsed player, which is drawn over the screen's bottom
            bar.setAnchorView(mPlayer);
        }
        mSeekUndoBar = bar;
        bar.show();
    }

    /** The speed item: "Скорость · 1,5×" in the overflow, the text "1,5×" on the toolbar; opens the speed dialog. */
    private void bindSpeedItem(@NonNull Menu menu) {
        MenuItem item = menu.findItem(R.id.playbackSpeed);
        String speed = BookPresenter.speedText(BookPresenter.getSpeed());
        item.setTitle(getString(R.string.book_toolbar_speed, speed));
        View action = item.getActionView();
        if (action instanceof TextView) {
            ((TextView) action).setText(speed);
            action.setContentDescription(getString(R.string.book_toolbar_speed_desc, speed));
            action.setOnClickListener(v -> mPresenter.buttonSpeedClick(mSpeed));
        }
    }

    /** The player's speed button: the same "1,5×" as the toolbar, opening the speed dialog. */
    private void bindSpeedButton() {
        if (mSpeed == null) {
            return;
        }
        String speed = BookPresenter.speedText(BookPresenter.getSpeed());
        mSpeed.setText(speed);
        mSpeed.setContentDescription(getString(R.string.book_toolbar_speed_desc, speed));
    }

    @Override
    public void showSpeed(float speed) {
        bindSpeedButton();
        if (mMenu != null) {
            bindSpeedItem(mMenu);
        }
        if (mBookPOJO != null && mBookPOJO.getUrl() != null) {
            BookProgress.refresh(mBookPOJO.getUrl()); // the description's time left is at this speed
        }
    }


    public void showSiries() {
        sectionsPagerAdapter.showTab(SectionsPagerAdapter.SERIES);
    }

    @Override
    public void showOtherSource() {
        sectionsPagerAdapter.setArtistPOJO(mPresenter.getOtherArtistPOJOS());
        sectionsPagerAdapter.showTab(SectionsPagerAdapter.OTHER_SOURCE);
    }

    /** The description says other narrations exist: the presenter loads them and shows the tab only if any. */
    public void loadOtherArtist() {
        mPresenter.loadOtherArtists();
    }

    /** The description already found the other narrations: shown through the presenter's view state, not searched again. */
    public void otherArtistsFound(@NonNull ArrayList<OtherArtistPOJO> artists) {
        mPresenter.otherArtistsLoaded(artists);
    }

    @Override
    public void showOtherArtist(@NonNull ArrayList<OtherArtistPOJO> artists) {
        sectionsPagerAdapter.setOtherArtists(artists);
        sectionsPagerAdapter.showTab(SectionsPagerAdapter.OTHER_ARTIST);
    }

    @UnstableApi
    @Override
    public boolean onOptionsItemSelected(MenuItem menuItem) {
        int id = menuItem.getItemId();
        if (id == R.id.addFavorite || id == R.id.removeFavorite) {
            mFavorites.toggleBook();
            return true;
        } else if (id == R.id.favoriteAuthor || id == R.id.favoriteReader) {
            togglePerson(id == R.id.favoriteAuthor ? FavoritePeople.AUTHOR : FavoritePeople.READER);
            return true;
        } else if (id == R.id.playbackSpeed) {
            //the player's own speed button is the dialog's anchor: a view of this screen's theme, not the toolbar's
            mPresenter.buttonSpeedClick(mSpeed);
            return true;
        } else if (id == R.id.sleep_timer && ListFocus.isTv()) {
            // a remote's timer: [−] 30 мин [+] as its speed dialog is; a phone keeps SleepTimerActivity
            dismissSleepTimer();
            mSleepTimerDialog = SleepTimerDialog.show(this);
            return true;
        } else if (id == R.id.recommendFriend) {
            // «Посоветовать другу»: the friends to tick and a note; the line at the bottom says to whom it went
            com.fanok.audiobooks.friends.ui.RecommendSheet.friends(this, findViewById(R.id.view_pager), mBookPOJO);
            return true;
        } else if (id == R.id.bookmarks) {
            if (mBookmarks == null && mBookPOJO.getUrl() != null) {
                mBookmarks = new BookmarkSheet(mBookPOJO.getUrl(), mBookPOJO.getName(), mPresenter::goToBookmark);
            }
            if (mBookmarks != null) {
                mBookmarks.show(this);
            }
            return true;
        }
        if (id == android.R.id.home) {
            if (mNotificationClick && isTaskRoot()) {
                Intent intent = new Intent(this, MainActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                intent.putExtra("notificationClick", true); // as Back does: not a launch, no last book over it
                startActivity(intent);
            } else {
                finish();
            }
        } else if (menuItem.getItemId() == R.id.download_delete) {
            if (bottomSheetBehavior != null &&
                    bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_EXPANDED) {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
            mAudioAdapter.startSelection();
        }

        mPresenter.onOptionsMenuItemSelected(menuItem);
        return (super.onOptionsItemSelected(menuItem));
    }

    /** The player UI listens only while visible; on the way back the service resends chapter, icon and progress. */
    @Override
    protected void onStart() {
        super.onStart();
        registerInternalReceiver(setImage, Broadcast_SET_IMAGE);
        registerInternalReceiver(setProgress, Broadcast_SET_PROGRESS);
        registerInternalReceiver(setSelectionBroadcast, Broadcast_SET_SELECTION);
        registerInternalReceiver(setTitleBroadcast, Broadcast_SET_TITLE);
        registerInternalReceiver(showRating, Broadcast_SHOW_RATING);
        registerInternalReceiver(seekUndoOffer, Broadcast_SEEK_UNDO_OFFER);
        registerInternalReceiver(updateAdapter, Broadcast_UPDATE_ADAPTER);
        registerInternalReceiver(showEqualizer, Broadcast_SHOW_EQUALIZER);
        broadcastSend(new Intent(Broadcast_SHOW_TITLE));
        com.fanok.audiobooks.friends.Friends.addListener(mFriendsChanged);
        mFriendsChanged.run(); // what changed while this screen was away
        if (mAudioAdapter != null) mAudioAdapter.startLive();
        if (mBookPOJO.getUrl() != null) { // the cover player shows it on every layout
            mCheckpoint = new StorageUtil(this).loadCheckpoint(mBookPOJO.getUrl());
            BookProgress.addListener(mBookProgress);
            bindProgress();
            EmbeddedCover.listen(mEmbeddedCover);
            if (mPlayerBookShown && mPlayerCoverWanted != null) {
                bindPlayerCover(); // the cover may have been read from the audio while this screen was away
            }
        }
    }

    @Override
    protected void onStop() {
        com.fanok.audiobooks.friends.Friends.removeListener(mFriendsChanged);
        BookProgress.removeListener(mBookProgress);
        EmbeddedCover.unlisten(mEmbeddedCover);
        if (mAudioAdapter != null) mAudioAdapter.stopLive();
        unregisterReceiver(setImage);
        unregisterReceiver(setProgress);
        unregisterReceiver(setSelectionBroadcast);
        unregisterReceiver(setTitleBroadcast);
        unregisterReceiver(showRating);
        unregisterReceiver(seekUndoOffer);
        hideSeekUndo();
        unregisterReceiver(updateAdapter);
        unregisterReceiver(showEqualizer);
        mPresenter.dismissSpeedDialog();
        dismissSleepTimer();
        mPresenter.onStop();
        super.onStop();
    }

    private void dismissSleepTimer() {
        if (mSleepTimerDialog != null) {
            mSleepTimerDialog.dismiss();
            mSleepTimerDialog = null;
        }
    }

    /** App-internal actions are never exported: other apps must not be able to feed or read the player UI. */
    private void registerInternalReceiver(BroadcastReceiver receiver, String action) {
        ContextCompat.registerReceiver(this, receiver, new IntentFilter(action),
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onDestroy() {
        // a new screen of this same book was resumed first («Обновить», a passed site check): its comments fetch,
        // which replaced this one's under the same URL, must go on
        boolean replaced = sShowingOwner != mShowingToken && Objects.equals(mBookPOJO.getUrl(), showingView);
        if (sShowingOwner == mShowingToken) {
            showingView = "";
            sShowingOwner = null;
        }
        mFavorites.release();
        if (mBookmarks != null) {
            mBookmarks.release();
        }
        comentsCount.dispose();
        if (mCoverPlayer != null) {
            mCoverPlayer.dismiss(); // a rotation: onSaveInstanceState has it opened again
        }
        if (isFinishing() && !replaced) {
            com.fanok.audiobooks.model.ComentsModel.cancel(mBookPOJO.getUrl());
        }
        //Moxy destroys the presenter (and its player binding) when this screen is finished for good
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.book_activity_options_menu, menu);
        mMenu = menu;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            menu.findItem(R.id.addMainScreen).setVisible(false);
        }
        bindFavoriteItems(menu);
        // only a member of «Сеть друзей» has friends to advise a book to
        mRecommendShown = com.fanok.audiobooks.friends.ui.RecommendSheet.available();
        menu.findItem(R.id.recommendFriend).setVisible(mRecommendShown);
        bindSpeedItem(menu);
        View speed = menu.findItem(R.id.playbackSpeed).getActionView();
        if (mSpeedFocused && speed != null) {
            speed.post(speed::requestFocus); // once the rebuilt toolbar holds it, after the old one went
        }
        mSpeedFocused = false;

        mPresenter.onCreateOptionsMenu(menu);
        layoutToolbar(menu);

        return true;
    }

    /**
     * Makes the actions chosen in the settings toolbar icons, as many as fit beside the back arrow; the others stay
     * in the overflow menu, which disappears when it is empty. Title and author take the width left, and are not
     * shown at all when that is too little to read (or when they are not wanted).
     */
    private void layoutToolbar(@NonNull Menu menu) {
        int wanted = 0;
        MenuItem recommend = menu.findItem(R.id.recommendFriend); // never an icon: the overflow menu has it
        boolean others = recommend != null && recommend.isVisible();
        for (int i = 0; i < TOOLBAR_ITEMS.length; i++) {
            MenuItem item = menu.findItem(TOOLBAR_ITEMS[i]);
            //one of the favourite pair is visible, whichever it is
            if (item == null || !item.isVisible() && TOOLBAR_ITEMS[i] != R.id.addFavorite) {
                continue;
            }
            if (onToolbar(TOOLBAR_KEYS[i])) {
                wanted += toolbarWidth(TOOLBAR_ITEMS[i]);
            } else {
                others = true;
            }
        }
        int room = getResources().getConfiguration().screenWidthDp - TOOLBAR_NAV_DP;
        if (wanted > room || others) {
            room -= TOOLBAR_OVERFLOW_DP;
        }
        //the chosen ones in order, each while it still fits
        for (int i = 0; i < TOOLBAR_ITEMS.length; i++) {
            MenuItem item = menu.findItem(TOOLBAR_ITEMS[i]);
            if (item == null || !item.isVisible() && TOOLBAR_ITEMS[i] != R.id.addFavorite) {
                continue;
            }
            boolean icon = onToolbar(TOOLBAR_KEYS[i]) && toolbarWidth(TOOLBAR_ITEMS[i]) <= room;
            if (icon) {
                room -= toolbarWidth(TOOLBAR_ITEMS[i]);
            }
            int action = icon ? MenuItem.SHOW_AS_ACTION_ALWAYS : MenuItem.SHOW_AS_ACTION_NEVER;
            item.setShowAsAction(action);
            if (TOOLBAR_ITEMS[i] == R.id.addFavorite) {
                menu.findItem(R.id.removeFavorite).setShowAsAction(action);
            }
        }
        boolean title = pref.getBoolean("toolbar_title", false) && room >= TOOLBAR_TITLE_MIN_DP;
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayShowTitleEnabled(title);
        }
        // without title and author the bar is only as tall as its icons, not an empty band above the tabs
        Toolbar toolbar = findViewById(R.id.toolbar);
        if (toolbar != null) {
            ViewGroup.LayoutParams params = toolbar.getLayoutParams();
            if (mToolbarHeight == 0) {
                mToolbarHeight = params.height;
            }
            int height = title ? mToolbarHeight : getResources().getDimensionPixelSize(R.dimen.book_toolbar_compact);
            if (params.height != height) {
                params.height = height;
                toolbar.setLayoutParams(params);
            }
        }
    }

    private boolean onToolbar(@NonNull String key) {
        return pref.getBoolean(key, TOOLBAR_DEFAULT.contains(key));
    }

    /**
     * Once, at the start of the app: a toolbar left as the default of 8.4 and before had it (title and author,
     * favourite and share) gets the new default: no title, the icons of {@link #TOOLBAR_DEFAULT}; one the user chose
     * stays as it showed, its keys never stored kept at their old defaults, not the new ones.
     */
    public static void newToolbarDefaults(@NonNull SharedPreferences prefs) {
        if (prefs.getBoolean(PREF_TOOLBAR_DEFAULTS, false)) {
            return;
        }
        boolean title = prefs.getBoolean("toolbar_title", true);
        boolean untouched = title;
        boolean[] shown = new boolean[TOOLBAR_KEYS.length];
        for (int i = 0; i < TOOLBAR_KEYS.length; i++) {
            boolean old = "toolbar_favorite".equals(TOOLBAR_KEYS[i]) || "toolbar_share".equals(TOOLBAR_KEYS[i]);
            shown[i] = prefs.getBoolean(TOOLBAR_KEYS[i], old);
            untouched &= shown[i] == old;
        }
        SharedPreferences.Editor edit = prefs.edit().putBoolean(PREF_TOOLBAR_DEFAULTS, true)
                .putBoolean("toolbar_title", !untouched && title);
        for (int i = 0; i < TOOLBAR_KEYS.length; i++) {
            edit.putBoolean(TOOLBAR_KEYS[i], untouched ? TOOLBAR_DEFAULT.contains(TOOLBAR_KEYS[i]) : shown[i]);
        }
        edit.apply();
    }

    /** The item's width on the toolbar, in dp. */
    private int toolbarWidth(int itemId) {
        float px = getResources().getDimension(itemId == R.id.playbackSpeed ? R.dimen.action_speed_width
                : R.dimen.action_button_width);
        return Math.round(px / getResources().getDisplayMetrics().density);
    }

    /** In the collapsed player the collapse button, turned upwards, shows that the chapter list opens. */
    private void showExpandHint(float alpha) {
        if (mButtonCollapse == null) {
            return;
        }
        mButtonCollapse.setRotation(180);
        mButtonCollapse.setContentDescription(getString(R.string.expand));
        mButtonCollapse.animate().alpha(alpha).setDuration(0);
        mButtonCollapse.setVisibility(View.VISIBLE);
    }

    /**
     * The previous or next chapter. With "Безопасная навигация" on (the default) only after a confirmation: a
     * stray tap would lose the place in what may be a chapter of hours.
     */
    private void jumpChapter(@NonNull View view, boolean next) {
        Runnable jump = () -> {
            if (next) {
                mPresenter.buttomNextClick(view);
            } else {
                mPresenter.buttomPreviousClick(view);
            }
        };
        if (!pref.getBoolean(PREF_SAFE_NAVIGATION, true)) {
            jump.run();
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage(next ? R.string.confirm_next_chapter : R.string.confirm_previous_chapter)
                .setPositiveButton(R.string.go_to, (dialog, which) -> jump.run())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /**
     * The buttons as "Кнопки плеера" sets them; a tap seeks by the step its icon shows. The open player's bottom row
     * has a short and a long pair. The collapsed player has chapters beside play, rewind/forward or both:
     * rewind/forward smooth (no step on the icon, a tap seeks by the single step), by the single step, or by the
     * short one with the long pair outside. Holding any of them scrubs. Too many of them to leave the chapter's name
     * a readable room, they share the row without it.
     */
    private void bindTopSideButtons() {
        SeekStep.SHORT.show(mRewind, false);
        SeekStep.SHORT.show(mForward, true);
        if (mRewindLong != null) {
            SeekStep.LONG.show(mRewindLong, false);
            SeekStep.LONG.show(mForwardLong, true);
        }
        if (mPreviousTop == null) {
            return; // a tablet's or a TV's player is never collapsed
        }
        boolean seek = pref.getBoolean(PREF_SEEK_BUTTONS, true);
        boolean chapters = !seek || pref.getBoolean(PREF_CHAPTER_BUTTONS, false);
        String mode = pref.getString(PREF_SEEK_MODE, "smooth");
        boolean pair = seek && "double".equals(mode);
        mTopStep = pair ? SeekStep.SHORT : SeekStep.SINGLE;
        mTopStep.show(mRewindTop, false);
        mTopStep.show(mForwardTop, true);
        if (!pair && !"single".equals(mode)) {
            mRewindTop.setImageResource(R.drawable.ic_fast_rewind);
            mForwardTop.setImageResource(R.drawable.ic_fast_forward);
        }
        SeekStep.LONG.show(mRewindLongTop, false);
        SeekStep.LONG.show(mForwardLongTop, true);
        show(mPreviousTop, chapters);
        show(mNextTop, chapters);
        show(mRewindTop, seek);
        show(mForwardTop, seek);
        show(mRewindLongTop, pair);
        show(mForwardLongTop, pair);
        int buttons = 1 + (chapters ? 2 : 0) + (seek ? 2 : 0) + (pair ? 2 : 0);
        mTopCompact = getResources().getConfiguration().screenWidthDp - TOP_ROW_FIXED_DP
                - buttons * TOP_BUTTON_DP < TOP_TITLE_MIN_DP;
        for (int i = 0; i < mTopButtonsControls.getChildCount(); i++) {
            if (mTopButtonsControls.getChildAt(i) != mPlayTop) {
                share(mTopButtonsControls.getChildAt(i), mTopCompact);
            }
        }
        share(mTopButtonsControls, mTopCompact);
        showTopButtons(mTopButtonsControls.getVisibility() == View.VISIBLE);
    }

    /** A view of a row that takes its share of the row's width, or only its own. */
    private static void share(@NonNull View view, boolean share) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) view.getLayoutParams();
        params.width = share ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
        params.weight = share ? 1 : 0;
        view.setLayoutParams(params);
    }

    /** The collapsed row's buttons shown or not; in a compact row the chapter's name is shown only without them. */
    private void showTopButtons(boolean shown) {
        if (mTopButtonsControls == null) {
            return;
        }
        show(mTopButtonsControls, shown);
        show(mPlayerTitle, !shown || !mTopCompact);
    }

    @Override
    public void setTabPostion(String title) {
        TabLayout.Tab tab = tabs.getTabAt(sectionsPagerAdapter.positionOf(title));
        if (tab != null) {
            tab.select();
        }
    }

    @Override
    public void refreshActivity() {
        BookActivity.refreshActivity(this, mBookPOJO, mNotificationClick);
    }

    /** «Своя обложка…»: the picked image becomes the book's cover here and in every list. */
    private final androidx.activity.result.ActivityResultLauncher<String> mOwnCoverPick = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.GetContent(), uri -> {
                if (uri != null && mBookPOJO != null) {
                    OwnCover.set(this, mBookPOJO.getUrl(), uri, saved -> {
                        if (saved) {
                            ownCoverChanged();
                        } else {
                            Toast.makeText(this, R.string.own_cover_failed, Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            });

    /** Picks the book's own cover; one already chosen can be replaced or removed. */
    private void askOwnCover() {
        if (OwnCover.of(this, mBookPOJO.getUrl()) == null) {
            mOwnCoverPick.launch("image/*");
            return;
        }
        new AlertDialog.Builder(this)
                .setItems(new CharSequence[]{getString(R.string.own_cover_replace),
                        getString(R.string.own_cover_remove)}, (dialog, which) -> {
                    if (which == 0) {
                        mOwnCoverPick.launch("image/*");
                    } else {
                        OwnCover.clear(this, mBookPOJO.getUrl());
                        ownCoverChanged();
                    }
                })
                .show();
    }

    /** The book's covers on this screen show the own cover chosen or removed. */
    private void ownCoverChanged() {
        mPlayerCoverBound = false;
        if (mPlayerBookShown) {
            bindPlayerCover();
        }
        for (androidx.fragment.app.Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (fragment instanceof DescriptionBookFragment) {
                ((DescriptionBookFragment) fragment).ownCoverChanged();
            }
        }
    }

    /** The browser check of the book's site, which refused the app: passed, the book screen loads again. */
    private final androidx.activity.result.ActivityResultLauncher<Intent> mSiteCheck = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    refreshActivity();
                }
            });
    /** The «Пройти» offer on screen: the description and the chapters fail on the same page, one offer does. */
    @Nullable
    private Snackbar mSiteCheckOffer;

    @Override
    public void showSiteCheckOffer(@NonNull com.fanok.audiobooks.search.Provider site) {
        if (mSiteCheckOffer != null && mSiteCheckOffer.isShownOrQueued()) {
            return;
        }
        mSiteCheckOffer = Snackbar.make(findViewById(R.id.view_pager), getString(R.string.site_check_offer, site.title),
                        Snackbar.LENGTH_INDEFINITE)
                .setAction(R.string.site_check_action, v -> mSiteCheck.launch(ActivityCookies.intent(this, site, mBookPOJO.getUrl(), true)));
        //above the collapsed player, which is drawn over the screen's bottom
        if (bottomSheetBehavior != null && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED) {
            mSiteCheckOffer.setAnchorView(mPlayer);
        }
        mSiteCheckOffer.show();
    }

    @Override
    public void shareTextUrl() {
        BookLinks.show(this, mBookPOJO);
    }


    /** The shortcut's cover load: Picasso holds its target only weakly, a collected one would never deliver. */
    @Nullable
    private Target mShortcutTarget;

    @RequiresApi(api = Build.VERSION_CODES.O)
    @Override
    public void addToMainScreen(BookPOJO pojo) {
        String photo = pojo.getPhoto();
        if (photo == null || photo.trim().isEmpty() || DefaultCover.replaces(photo)) {
            pinShortcut(pojo, null); // no cover, or one that is never requested: the app's icon
            return;
        }
        mShortcutTarget = new Target() {
            @Override
            public void onBitmapLoaded(Bitmap bitmap, Picasso.LoadedFrom from) {
                pinShortcut(pojo, bitmap);
            }

            @Override
            public void onBitmapFailed(Exception e, Drawable errorDrawable) {
                pinShortcut(pojo, null); // offline or a broken cover: the shortcut still comes, with the app's icon
            }

            @Override
            public void onPrepareLoad(Drawable placeHolderDrawable) {

            }
        };
        (photo.startsWith("/") ? Picasso.get().load(new java.io.File(photo)) : Picasso.get().load(photo))
                .into(mShortcutTarget);
    }

    /** The book's shortcut with its cover, or the app's icon when {@code cover} is null; pinned where supported. */
    @RequiresApi(api = Build.VERSION_CODES.O)
    private void pinShortcut(@NonNull BookPOJO pojo, @Nullable Bitmap cover) {
        ShortcutManager shortcutManager = getSystemService(ShortcutManager.class);

        Intent intent = new Intent(getApplicationContext(), LoadBook.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra("url", pojo.getUrl());
        intent.putExtra("notificationClick", true);

        ShortcutInfo shortcut = new ShortcutInfo.Builder(getApplicationContext(),
                pojo.getUrl())
                .setShortLabel(pojo.getName())
                .setLongLabel(pojo.getName())
                .setIcon(cover != null ? Icon.createWithBitmap(cover)
                        : Icon.createWithResource(this, R.mipmap.ic_launcher))
                .setIntent(intent)
                .build();

        if (shortcutManager != null) {
            shortcutManager.setDynamicShortcuts(Collections.singletonList(shortcut));
            if (shortcutManager.isRequestPinShortcutSupported()) {
                ShortcutInfo pinShortcutInfo = new ShortcutInfo
                        .Builder(getApplicationContext(), pojo.getUrl())
                        .build();
                Intent pinnedShortcutCallbackIntent =
                        shortcutManager.createShortcutResultIntent(pinShortcutInfo);


                PendingIntent successCallback = PendingIntent.getBroadcast(
                        getApplicationContext(), 0,
                        pinnedShortcutCallbackIntent, PendingIntent.FLAG_IMMUTABLE);
                shortcutManager.requestPinShortcut(pinShortcutInfo,
                        successCallback.getIntentSender());
            }
        }
    }


    @Override
    public void showToast(int id) {
        Toast.makeText(this, id, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void showToast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void showLoadError(String message, @Nullable String report, boolean fragment) {
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        TextView text = new TextView(this);
        text.setText(message);
        text.setTextIsSelectable(true);
        text.setPadding(pad, pad / 2, pad, 0);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(pad / 2);
        // under the message, always in sight: a third dialog button would stack the three into a scroll of their own
        String title = mBookPOJO == null ? null : mBookPOJO.getName();
        Button find = TextUtils.isEmpty(title) ? null
                : new Button(this, null, androidx.appcompat.R.attr.buttonBarButtonStyle);
        if (find != null) {
            find.setText(R.string.find_elsewhere);
            body.addView(find, lp);
        }
        if (report != null && PreferenceManager.getDefaultSharedPreferences(this).getBoolean("pref_error_reports", true)) {
            // "Скопировать отчёт", then the details
            String full = message + "\n\n" + report;
            Button copy = new Button(this, null, androidx.appcompat.R.attr.borderlessButtonStyle);
            copy.setText(R.string.error_report_copy);
            copy.setOnClickListener(v -> {
                android.content.ClipboardManager clipboard =
                        (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                            getString(R.string.error_report_title), full));
                    showToast(R.string.copied);
                }
            });
            TextView details = new TextView(this);
            details.setText(report);
            details.setTextIsSelectable(true);
            details.setPadding(pad, 0, pad, 0);
            body.addView(copy, lp);
            body.addView(details);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(R.string.error_report_title)
                .setView(scroll)
                .setNegativeButton(R.string.close, null);
        if (report != null) { // a failure that may pass; a book its site took down would not
            builder.setPositiveButton(R.string.retry, (d, which) -> mPresenter.getAudio());
        } else if (fragment) {
            builder.setPositiveButton(R.string.book_fragment_play, (d, which) -> mPresenter.playFragment());
        }
        AlertDialog dialog = builder.show();
        if (find != null) {
            // the app's search by the title, as «Сеть друзей» offers it for a book whose site does not open here
            find.setOnClickListener(v -> {
                dialog.dismiss();
                startActivity(new Intent(this, SearchableActivity.class).setAction(Intent.ACTION_SEARCH)
                        .putExtra(SearchManager.QUERY, title).putExtra(Consts.ARG_MODEL, Consts.MODEL_BOOKS));
            });
        }
    }

    @Override
    public void showLongToast(int id) {
        Toast.makeText(this, id, Toast.LENGTH_LONG).show();
    }

    @UnstableApi
    @Override
    public void updateAdapter() {
        if (mAudioAdapter != null) {
            mAudioAdapter.refresh();
        }
    }

    /**
     * The row above the chapter list: what the book's download is doing (state, chapters, bytes, speed, time left),
     * hidden while nothing is selected for download. Tapping it opens the Downloads screen.
     */
    private void showDownloadStatus(@NonNull DownloadStatus status) {
        mLastDownloadStatus = status;
        if (mDownloadStatus == null) return;
        String line = DownloadStatusText.line(this, status);
        if (line.isEmpty()) {
            mDownloadStatus.setVisibility(View.GONE);
            return;
        }
        mDownloadStatusText.setText(line);
        mDownloadStatusBar.setProgress(status.percent());
        mDownloadStatusBar.setVisibility(status.state == DownloadStatus.COMPLETE ? View.GONE : View.VISIBLE);
        mDownloadStatus.setVisibility(View.VISIBLE);
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem download = menu.findItem(R.id.download_delete);
        if (download != null) {
            String brief = mLastDownloadStatus == null ? null : DownloadStatusText.brief(this, mLastDownloadStatus);
            download.setTitle(brief == null ? getString(R.string.dowland_delete)
                    : getString(R.string.download_menu_status, brief));
        }
        return super.onPrepareOptionsMenu(menu);
    }

    /** "Настройки панели…": the settings open at Оформление → Панель книги, Back walks up to the root. */
    @Override
    public void startMainActivity(int fragmentId) {
        MainActivity.startMainActivity(this, fragmentId, "book_toolbar");
    }


    public void showRatingDialog() {
        new StorageUtil(this).storeShowRating(false);
    }

    @Override
    public void showProgres(boolean b) {

    }

    /** The chapter the name line shows, or will again once the chosen count gives way ({@link #bindSelectionBar}). */
    private CharSequence mChapterShown;

    @Override
    public void showTitle(@NotNull @NonNull String name) {
        CharSequence chapter = ChapterText.colored(name, mDigitColor, mSymbolColor);
        mChapterShown = chapter;
        if (!mShowingCount) {
            mNameCurent.setText(chapter);
        }
        if (mCoverPlayer != null) {
            mCoverPlayer.showChapter(chapter);
        }
    }

    /**
     * The top row of the chapter list while chapters are chosen for download/delete (the Download/Delete menu or a
     * long press): close, all/some/none chosen, "N из M" and download and delete stand in place of the collapse
     * button and the playing chapter. Choosing goes on until it is closed, Back, an action or the sheet collapsing,
     * however many chapters are chosen. {@code shown}: the list is open, not a sheet at its collapsed height.
     */
    private void bindSelectionBar(boolean shown) {
        boolean selecting = shown && mAudioAdapter != null && mAudioAdapter.isSelecting();
        int bar = selecting ? View.VISIBLE : View.GONE;
        for (View view : new View[] {mSelectionClose, mRadioAll, mDownland, mDelete}) {
            if (view != null && view.getVisibility() != bar) {
                view.setVisibility(bar);
            }
        }
        if (mButtonCollapse != null && shown && bottomSheetBehavior != null) {
            mButtonCollapse.setVisibility(selecting ? View.GONE : View.VISIBLE);
        }
        // the block's toggle only over the open list; the line under the name gives way to the chosen count
        show(mCoverToggle, shown && !selecting);
        show(mNameSub, !selecting && mNameSubFits && mNameSub != null && mNameSub.length() > 0);
        if (!selecting) {
            if (mShowingCount) {
                mShowingCount = false;
                if (mChapterShown != null) { // the player answers only for its own book
                    mNameCurent.setText(mChapterShown);
                }
                broadcastSend(new Intent(Broadcast_SHOW_TITLE));
            }
            return;
        }
        int chosen = mAudioAdapter.getSelectedChapters();
        int total = mAudioAdapter.getItemCount();
        mShowingCount = true;
        mNameCurent.setText(getString(R.string.selection_count, chosen, total));
        boolean all = total > 0 && chosen == total;
        mRadioAll.setCompoundDrawablesRelativeWithIntrinsicBounds(all ? R.drawable.ic_check_circle_outline
                : chosen == 0 ? R.drawable.ic_checkbox_blank_circle_outline : R.drawable.ic_selection_partial, 0, 0, 0);
        mRadioAll.setContentDescription(getString(all ? R.string.selection_clear_all : R.string.selection_select_all));
        boolean any = mAudioAdapter.getSelectedItemsSize() > 0;
        for (ImageButton action : new ImageButton[] {mDownland, mDelete}) {
            action.setEnabled(any);
            action.setImageAlpha(any ? 255 : 97);
        }
    }

    @UnstableApi
    @Override
    public void showData(@NonNull ArrayList<AudioPOJO> data, @NonNull String bookUrl, int chaptersTotal) {
        if (mAudioAdapter != null) {
            mAudioAdapter.setData(data, chaptersTotal);
        }
    }

    /**
     * Says once what the hidden gestures do while another book keeps playing: holding play switches the player to
     * this book ({@link SwitchBookHold}), holding a seek button speeds up ({@link SeekHold}). Spent when dismissed, so
     * a rotation that drops the dialog unread does not spend it.
     */
    @Override
    public void showSwitchBookHint() {
        if (mSwitchHintShowing || pref.getBoolean(PREF_HINT_SWITCH_BOOK, false) || isFinishing()) {
            return;
        }
        mSwitchHintShowing = true; // a reload of the chapters while it is open does not stack a second one
        new AlertDialog.Builder(this)
                .setTitle(R.string.hint_switch_book_title)
                .setMessage(R.string.hint_switch_book)
                .setPositiveButton(R.string.got_it, null)
                .setOnDismissListener(dialog -> pref.edit().putBoolean(PREF_HINT_SWITCH_BOOK, true).apply())
                .show();
    }

    @Override
    public void updateTime(int timeCurent, int timeEnd, int buffered) {
        // the chapter played to its end under a hold: the position held belongs to the one before
        if (mActiveSeekHold != null && timeEnd != mSeekBar.getMax()) {
            mActiveSeekHold.finish(false);
        }
        // a hold shows its own position; a tick sent before its seek arrived would jump back for a moment
        if (mActiveSeekHold != null || (SystemClock.uptimeMillis() - mSeekCommitAt < SEEK_COMMIT_SETTLE_MS
                && Math.abs(timeCurent - mSeekCommitTarget) > SEEK_COMMIT_TOLERANCE_MS)) {
            return;
        }
        showTime(timeCurent, timeEnd, buffered);
    }

    private void showTime(int timeCurent, int timeEnd, int buffered) {
        if (mCoverPlayer != null) {
            mCoverPlayer.showTime(timeCurent, timeEnd);
        }
        if (mProgressBar != null) {
            mProgressBar.setMax(timeEnd);
            mProgressBar.setProgress(timeCurent);
            mProgressBar.setSecondaryProgress(buffered);
        }
        mSeekBar.setMax(timeEnd);
        mSeekBar.setProgress(timeCurent);
        mSeekBar.setSecondaryProgress(buffered);

        timeCurent /= 1000;
        timeEnd /= 1000;
        int minutes = timeCurent / 60;
        int seconds = timeCurent % 60;
        String timeString = String.format(Locale.forLanguageTag("UK"), "%02d:%02d", minutes,
                seconds);

        mTimeStart.setText(timeString);

        minutes = timeEnd / 60;
        seconds = timeEnd % 60;
        timeString = String.format(Locale.forLanguageTag("UK"), "%02d:%02d", minutes, seconds);
        mTimeEnd.setText(timeString);
    }

    @Override
    public void setTimeEnd(int timeEnd) {

    }

    @Override
    public void setImageDrawable(int id) {
        String label = getString(id == R.drawable.ic_pause ? R.string.pause : R.string.play);
        mPlayIcon = id;
        if (mCoverPlayer != null) {
            mCoverPlayer.showPlaying(id, label);
        }
        if (mPlayTop != null) {
            mPlayTop.setImageResource(id);
            mPlayTop.setContentDescription(label);
        }
        mPlayBottom.setImageResource(id);
        mPlayBottom.setContentDescription(label);
    }

    @UnstableApi
    @Override
    public void setSelected(int id, String name) {
        if (mAudioAdapter != null) {
            if (id >= 0 && id < mAudioAdapter.getItemCount()) {
                if (mAudioAdapter.getData(id).getName().equals(name)) {
                    mAudioAdapter.setIndexSelected(id);
                }
            }
        }
    }

    @Override
    public void broadcastSend(@NotNull Intent intent) {
        intent.setPackage(getPackageName());
        sendBroadcast(intent);
    }

    @Override
    public void activityStart(@NotNull Intent intent) {
        startActivity(intent);
    }

    @Override
    public Resources.Theme getTheme() {
        Resources.Theme theme = super.getTheme();

        SharedPreferences pref = PreferenceManager
                .getDefaultSharedPreferences(this);

        String themeName = pref.getString("pref_theme", getString(R.string.theme_dark_value));
        if (themeName.equals(getString(R.string.theme_dark_value))) {
            theme.applyStyle(R.style.AppTheme_NoActionBar, true);
        } else if (themeName.equals(getString(R.string.theme_light_value))) {
            theme.applyStyle(R.style.LightAppTheme_NoActionBar, true);
        } else if (themeName.equals(getString(R.string.theme_black_value))) {
            theme.applyStyle(R.style.AppThemeBlack_NoActionBar, true);
        }


        return theme;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        View currentFocus = getCurrentFocus();
        if (currentFocus!=null){
            if(keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                // --- НАЧАЛО ИСПРАВЛЕНИЯ ---
                // Проверяем, является ли текущий сфокусированный View дочерним элементом нашего TabLayout
                if (isTabView(currentFocus)) {
                    // Находим ViewPager2
                    ViewPager2 viewPager = findViewById(R.id.view_pager);
                    if (viewPager != null) {
                        // Получаем текущую позицию ViewPager2
                        int currentItem = viewPager.getCurrentItem();
                        // Получаем адаптер ViewPager2
                        RecyclerView.Adapter adapter = viewPager.getAdapter();

                        // Проверяем, что адаптер - это наш SectionsPagerAdapter
                        if (adapter instanceof SectionsPagerAdapter) {
                            // Получаем ID фрагмента по его позиции
                            long fragmentId = adapter.getItemId(currentItem);
                            // Находим сам фрагмент по его ID
                            Fragment currentFragment = getSupportFragmentManager().findFragmentByTag("f" + fragmentId);

                            // Если фрагмент найден, передаем фокус его корневому View
                            if (currentFragment != null && currentFragment.getView() != null) {
                                currentFragment.getView().requestFocus();
                            }
                        }
                    }
                    // Возвращаем true, т.к. мы обработали событие
                    return true;
                }
            }else if(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (currentFocus.getId()==R.id.genre||currentFocus.getId()==R.id.autorConteiner||currentFocus.getId()==R.id.author||
                        currentFocus.getId()==R.id.artistConteiner||currentFocus.getId()==R.id.artist||currentFocus.getId()==R.id.seriesConteiner||
                        currentFocus.getId()==R.id.series||currentFocus.getId()==R.id.showMore||
                        currentFocus.getId()==R.id.authorLabel||currentFocus.getId()==R.id.artistLabel||
                        currentFocus.getId()==R.id.seriesLabel) {
                    View playerView = findViewById(R.id.player);
                    if (playerView != null) {
                        playerView.requestFocus();
                    }
                }
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    /**
     * Holding a play button (touch, or the D-pad centre / Enter key) for {@link #SWITCH_BOOK_HOLD_MS} while another
     * book plays switches the player to this one; a shorter press stays an ordinary click.
     */
    private final class SwitchBookHold implements View.OnTouchListener, View.OnKeyListener, Runnable {

        private View mButton;

        private boolean mArmed;

        private boolean mFired;

        void attach(@NonNull View button) {
            mButton = button;
            button.setOnTouchListener(this);
            button.setOnKeyListener(this);
        }

        private void arm() {
            disarm();
            mFired = false;
            if (mPresenter.canSwitchToThisBook()) {
                mArmed = true;
                mButton.postDelayed(this, SWITCH_BOOK_HOLD_MS);
            }
        }

        private void disarm() {
            mArmed = false;
            mButton.removeCallbacks(this);
        }

        /** Ends the press; true when the hold fired, so the click that would follow is swallowed. */
        private boolean release() {
            disarm();
            if (!mFired) {
                return false;
            }
            mFired = false;
            mButton.setPressed(false);
            return true;
        }

        @Override
        public void run() {
            boolean armed = mArmed;
            mArmed = false;
            // still held: a press whose release was missed (focus moved, screen left) ends unpressed
            if (!armed || !mButton.isPressed() || !mButton.hasWindowFocus() || !mPresenter.canSwitchToThisBook()) {
                return;
            }
            mFired = true;
            mButton.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            showToast(R.string.switched_to_this_book);
            mPresenter.switchToThisBook();
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    arm();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (event.getX() < 0 || event.getY() < 0 || event.getX() > v.getWidth()
                            || event.getY() > v.getHeight()) {
                        disarm();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    return release();
                default:
                    break;
            }
            return false;
        }

        @Override
        public boolean onKey(View v, int keyCode, KeyEvent event) {
            if (keyCode != KeyEvent.KEYCODE_DPAD_CENTER && keyCode != KeyEvent.KEYCODE_ENTER) {
                return false;
            }
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    arm();
                }
                return mFired;
            }
            return event.getAction() == KeyEvent.ACTION_UP && release();
        }
    }

    /**
     * Holding a rewind/forward button (touch, or the D-pad centre) scrubs the shown position, faster and faster
     * the longer it is held, as hardware players do; the player seeks once, on release, so a stream does not
     * rebuffer on the way. A tap stays the ordinary click.
     */
    private final class SeekHold implements View.OnLongClickListener, View.OnTouchListener, View.OnKeyListener,
            Runnable {

        private final View mButton;

        private final boolean mForward;

        /** The position shown (ms) and the top speed of this hold. */
        private double mPosition;

        private double mMaxSpeed;

        /** The hold's start and its last frame, uptime ms. */
        private long mStart;

        private long mLast;

        private boolean mAtEdge;

        SeekHold(@NonNull View button, boolean forward) {
            mButton = button;
            mForward = forward;
            button.setOnLongClickListener(this);
            button.setOnTouchListener(this);
            button.setOnKeyListener(this);
        }

        /** Any end of the press (a cancel too: the sheet took the gesture) seeks to the position the user saw. */
        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouch(View v, MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                finish(true);
            }
            return false;
        }

        @Override
        public boolean onKey(View v, int keyCode, KeyEvent event) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                finish(true);
            }
            return false;
        }

        @Override
        public boolean onLongClick(View v) {
            int duration = mSeekBar.getMax();
            //no chapter length known yet: nothing to scrub, a tap still seeks
            if (duration <= SEEK_HOLD_END_MARGIN_MS) {
                return false;
            }
            if (mActiveSeekHold != null) {
                mActiveSeekHold.finish(true);
            }
            mActiveSeekHold = this;
            mPosition = mSeekBar.getProgress();
            mMaxSpeed = Math.max(SEEK_HOLD_MAX_SPEED,
                    Math.min(SEEK_HOLD_MAX_SPEED_LONG, duration / SEEK_HOLD_CROSSING_MS));
            mStart = SystemClock.uptimeMillis();
            mLast = mStart;
            mAtEdge = false;
            mButton.postOnAnimation(this);
            return true;
        }

        /** One frame: the position moves by the speed reached so far, times the time since the last frame. */
        @Override
        public void run() {
            if (mActiveSeekHold != this) {
                return;
            }
            //released, slid off, or the screen left while held: the press is over
            if (!mButton.isPressed() || !mButton.hasWindowFocus()) {
                finish(true);
                return;
            }
            long now = SystemClock.uptimeMillis();
            double speed = Math.min(mMaxSpeed,
                    SEEK_HOLD_START_SPEED * Math.pow(2, (now - mStart) / SEEK_HOLD_DOUBLING_MS));
            double next = mPosition + (mForward ? speed : -speed) * (now - mLast);
            mLast = now;
            int end = Math.max(0, mSeekBar.getMax() - SEEK_HOLD_END_MARGIN_MS);
            mPosition = Math.max(0, Math.min(end, next));
            boolean atEdge = next <= 0 || next >= end;
            if (atEdge && !mAtEdge) {
                mButton.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            mAtEdge = atEdge;
            showTime((int) mPosition, mSeekBar.getMax(), mSeekBar.getSecondaryProgress());
            mButton.postOnAnimation(this);
        }

        /** Ends the hold: {@code commit} seeks to the position shown, else the player's own position returns. */
        void finish(boolean commit) {
            if (mActiveSeekHold != this) {
                return;
            }
            mActiveSeekHold = null;
            mButton.removeCallbacks(this);
            if (commit) {
                mSeekCommitTarget = (int) mPosition;
                mSeekCommitAt = SystemClock.uptimeMillis();
                mPresenter.seekChange(mSeekCommitTarget);
                mButton.announceForAccessibility(mTimeStart.getText());
            }
        }
    }

    private boolean isTabView(View view) {
        if (view == null || tabs == null) return false;
        // Каждая вкладка (TabView) является дочерним элементом контейнера внутри TabLayout.
        // Проверяем, совпадает ли родительский View нашего focusedView с контейнером вкладок.
        ViewParent parent = view.getParent();
        // TabLayout содержит дочерний SlidingTabIndicator, который в свою очередь содержит TabView
        return parent != null && parent.getParent() == tabs;
    }

    /** The notification of another book reached this single-top screen: open that book's own screen. */
    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        String json = intent.getStringExtra(ARG_BOOK);
        BookPOJO other = json != null ? BookPOJO.parceJsonToBookPojo(json) : null;
        if (other != null && other.getUrl() != null && !other.getUrl().equals(mBookPOJO.getUrl())) {
            Intent fresh = new Intent(intent);
            fresh.setFlags(intent.getFlags() & ~(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
            startActivity(fresh);
        }
    }

    @UnstableApi
    @Override
    protected void onResume() {
        super.onResume();
        if (pendingEqualizerSession > 0) {
            int sessionId = pendingEqualizerSession;
            pendingEqualizerSession = 0;
            showEqualizer(sessionId);
        }
        showingView = mBookPOJO.getUrl();
        sShowingOwner = mShowingToken;
        mFavorites.refresh(); //the book may have been (un)marked on another screen meanwhile
        bindTopSideButtons();
        rebuildMenu(); //the toolbar settings may have changed meanwhile
        bindSpeedButton(); //the speed may have changed on another book's screen
        View decorView = getWindow().getDecorView();
        int uiOptions = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        decorView.setSystemUiVisibility(uiOptions);
        mAudioAdapter.refresh();

        if (bottomSheetBehavior != null) {
            bottomSheetBehavior.setState(mPresenter.getState());
        } else {
            bindSelectionBar(true);
        }
    }


    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                && (event.getKeyCode() == KEYCODE_MEDIA_PLAY || event.getKeyCode() == KEYCODE_MEDIA_PLAY_PAUSE)
                && !isServiceRunning(getApplicationContext(), MediaPlayerService.class)) {
            mPresenter.buttomPlayClick(mPlayTop);
            return true;
        }
        return handleUserInput(this, event) || super.dispatchKeyEvent(event);
    }


}
