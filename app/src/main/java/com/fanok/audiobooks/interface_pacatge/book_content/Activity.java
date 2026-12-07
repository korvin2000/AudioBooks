package com.fanok.audiobooks.interface_pacatge.book_content;


import android.content.Intent;
import androidx.annotation.NonNull;
import com.arellomobile.mvp.MvpView;
import com.arellomobile.mvp.viewstate.strategy.AddToEndSingleStrategy;
import com.arellomobile.mvp.viewstate.strategy.OneExecutionStateStrategy;
import com.arellomobile.mvp.viewstate.strategy.SingleStateStrategy;
import com.arellomobile.mvp.viewstate.strategy.SkipStrategy;
import com.arellomobile.mvp.viewstate.strategy.StateStrategyType;
import com.fanok.audiobooks.pojo.AudioPOJO;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.OtherArtistPOJO;
import java.util.ArrayList;

public interface Activity extends MvpView {
    @StateStrategyType(SingleStateStrategy.class)
    void setTabPostion(String title);

    @StateStrategyType(SkipStrategy.class)
    void refreshActivity();

    @StateStrategyType(SkipStrategy.class)
    void shareTextUrl();

    @StateStrategyType(SkipStrategy.class)
    void addToMainScreen(BookPOJO bookPOJO);


    void showProgres(boolean b);

    /** {@code chaptersTotal}: chapters the book has, more than {@code data} when only downloaded ones are listed. */
    @StateStrategyType(AddToEndSingleStrategy.class)
    void showData(ArrayList<AudioPOJO> data, String url, int chaptersTotal);

    void showTitle(@NonNull String name);

    @StateStrategyType(AddToEndSingleStrategy.class)
    void updateTime(int timeCurent, int timeEnd, int buffered);

    /** Another book keeps playing while this one opens: the hint on holding play and the seek buttons, once ever. */
    @StateStrategyType(OneExecutionStateStrategy.class)
    void showSwitchBookHint();

    @StateStrategyType(AddToEndSingleStrategy.class)
    void setTimeEnd(int timeEnd);

    @StateStrategyType(AddToEndSingleStrategy.class)
    void setImageDrawable(int id);

    @StateStrategyType(AddToEndSingleStrategy.class)
    void setSelected(int id, String name);

    @StateStrategyType(SkipStrategy.class)
    void broadcastSend(@NonNull Intent intent);

    @StateStrategyType(SkipStrategy.class)
    void activityStart(@NonNull Intent intent);

    @StateStrategyType(AddToEndSingleStrategy.class)
    void stateCollapsed();

    @StateStrategyType(AddToEndSingleStrategy.class)
    void stateExpanded();

    @StateStrategyType(AddToEndSingleStrategy.class)
    void showOtherSource();

    /** Shows the other-narrators tab with {@code artists}, never empty. */
    @StateStrategyType(AddToEndSingleStrategy.class)
    void showOtherArtist(@NonNull ArrayList<OtherArtistPOJO> artists);

    @StateStrategyType(AddToEndSingleStrategy.class)
    void stateElse();

    /**
     * The speed was changed (the speed dialog's OK or Стандарт, a TV's minus / plus): the toolbar item and player
     * button show it.
     */
    @StateStrategyType(SkipStrategy.class)
    void showSpeed(float speed);

    @StateStrategyType(SkipStrategy.class)
    void showRatingDialog();

    @StateStrategyType(SkipStrategy.class)
    void showToast(int id);

    @StateStrategyType(SkipStrategy.class)
    void showToast(String s);

    /**
     * The chapters could not be loaded: {@code message} in a dialog with «Повторить» and «Найти в других источниках»,
     * and the full {@code report} (the exception with its stack trace) it can copy unless the user turned the reports
     * off. A null {@code report}: the site says the book is gone (taken down, only a video or a sold fragment),
     * nothing to retry; {@code fragment}: the sold book's trial can be listened to («Слушать фрагмент»).
     */
    @StateStrategyType(OneExecutionStateStrategy.class)
    void showLoadError(String message, @androidx.annotation.Nullable String report, boolean fragment);

    /** The book's site refused the app with its browser check: «Пройти» (passed, the book loads again), offered once. */
    @StateStrategyType(OneExecutionStateStrategy.class)
    void showSiteCheckOffer(@NonNull com.fanok.audiobooks.search.Provider site);

    /** A notice that must be read: shown long, and on the next attach when the screen was stopped. */
    @StateStrategyType(OneExecutionStateStrategy.class)
    void showLongToast(int id);

    @StateStrategyType(SkipStrategy.class)
    void updateAdapter();

    @StateStrategyType(SkipStrategy.class)
    void startMainActivity(int fragmentId);
}
