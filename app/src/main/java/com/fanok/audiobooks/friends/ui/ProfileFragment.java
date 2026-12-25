package com.fanok.audiobooks.friends.ui;

import com.fanok.audiobooks.diagnostics.Diag;
import com.fanok.audiobooks.diagnostics.FriendAction;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.TooltipCompat;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.activity.MainActivity;
import com.fanok.audiobooks.databinding.FriendsProfileBinding;
import com.fanok.audiobooks.friends.Alerts;
import com.fanok.audiobooks.friends.Friends;
import java.util.Arrays;

/**
 * Сеть друзей → Профиль, in four groups. «Я»: the name (changed in a dialog) and the add code («Скопировать»,
 * «Поделиться», «Сменить код»). «Что видят друзья»: what I listen to, to friends and to all, and my four lists, each
 * switch with what it means in a line. «Уведомления»: their state, a tap mends it, and «друг начал слушать». «Сеть»:
 * the connection in one plain line («Связь есть · обновлено 12:04»); the ways to the network, «Проверить связь», the
 * spare ways and switching the network off are on «Подробнее» ({@link NetFragment}).
 */
public final class ProfileFragment extends FriendsScreen {

    /** The notifications' state as {@link Alerts.Permission} orders them. */
    private static final int[] NOTIFY = {R.string.friends_notify_state_on, R.string.friends_notify_state_ask,
            R.string.friends_notify_state_denied, R.string.friends_notify_state_channel,
            R.string.friends_notify_state_app};

    @Nullable
    private FriendsProfileBinding binding;
    /** The switches of the lists friends see, by list ({@link Friends#FAVORITES}…). */
    private final CompoundButton[] shares = new CompoundButton[4];
    private final CompoundButton.OnCheckedChangeListener switched = (view, on) -> {
        if (view.getId() == R.id.listening) {
            Diag.friendAction(FriendAction.PROFILE_LISTENING, on);
            Friends.setShowListening(on);
        } else if (view.getId() == R.id.openAll) {
            Diag.friendAction(FriendAction.PROFILE_OPEN_ALL, on);
            Friends.setOpen(on);
        } else if (view.getId() == R.id.notifyListening) {
            Diag.friendAction(FriendAction.PROFILE_NOTIFY_LISTENING, on);
            Friends.setNotifyListening(on);
        } else {
            for (int list = 0; list < shares.length; list++) {
                if (shares[list] == view) {
                    FriendAction selected = list == Friends.HISTORY ? FriendAction.PROFILE_SHARE_HISTORY
                            : list == Friends.FAVORITES ? FriendAction.PROFILE_SHARE_FAVORITES
                            : list == Friends.AUTHORS ? FriendAction.PROFILE_SHARE_AUTHORS : FriendAction.PROFILE_SHARE_NARRATORS;
                    Diag.friendAction(selected, on);
                    Friends.setShared(list, on);
                }
            }
        }
    };

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FriendsProfileBinding b = FriendsProfileBinding.inflate(inflater, container, false);
        binding = b;
        FriendsSection.install(this, FriendsSection.PROFILE);
        b.me.meEditName.setVisibility(View.VISIBLE);
        TooltipCompat.setTooltipText(b.me.meEditName, getText(R.string.friends_edit_name));
        b.me.meNewCode.setVisibility(View.VISIBLE);
        b.me.meCopy.setOnClickListener(v -> { Diag.friendAction(FriendAction.PROFILE_COPY_CODE); FriendsSection.copyMe(requireContext()); });
        b.me.meShare.setOnClickListener(v -> { Diag.friendAction(FriendAction.PROFILE_SHARE_CODE); FriendsSection.share(requireContext()); });
        b.me.meEditName.setOnClickListener(v -> { Diag.friendAction(FriendAction.PROFILE_EDIT_NAME); FriendsSection.askName(requireContext(), R.string.friends_edit_name,
                Friends.me().nick, Friends.me().tag, 0, nick -> {
                    if (!nick.isEmpty()) {
                        Friends.setNick(nick);
                    }
                }); });
        b.me.meNewCode.setOnClickListener(v -> { Diag.friendAction(FriendAction.PROFILE_NEW_CODE_DIALOG); new AlertDialog.Builder(requireContext())
                .setTitle(R.string.friends_new_code)
                .setMessage(R.string.friends_new_code_confirm)
                .setPositiveButton(R.string.friends_new_code, (d, which) -> { Diag.friendAction(FriendAction.PROFILE_NEW_CODE_CONFIRM); Friends.newCode(); })
                .setNegativeButton(R.string.cancel, null)
                .show(); });
        b.netMore.setOnClickListener(v -> { Diag.friendAction(FriendAction.PROFILE_NETWORK_DETAILS); FriendsSection.showNet(this); });
        b.notifyState.setOnClickListener(v -> {
            Diag.friendAction(FriendAction.PROFILE_NOTIFICATION_PERMISSION);
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).enableNotifications(() -> renderIn(0));
            }
        });
        shares[Friends.HISTORY] = b.shareHistory;
        shares[Friends.FAVORITES] = b.shareFavorites;
        shares[Friends.AUTHORS] = b.shareAuthors;
        shares[Friends.NARRATORS] = b.shareNarrators;
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        Arrays.fill(shares, null);
        binding = null;
        super.onDestroyView();
    }

    @Override
    void render() {
        FriendsProfileBinding b = binding;
        if (b == null) {
            return;
        }
        Friends.Profile me = Friends.me();
        b.me.meName.setText(me.nick);
        b.me.meCode.setText(me.code);
        b.me.meCopy.setEnabled(!me.code.isEmpty());
        b.me.meShare.setEnabled(!me.invite.isEmpty());
        FriendsSection.setQuietly(b.listening, me.listening, switched);
        b.listening.setEnabled(me.enabled);
        FriendsSection.setQuietly(b.openAll, me.open, switched);
        b.openAll.setEnabled(me.enabled && me.listening);
        for (int list = 0; list < shares.length; list++) {
            FriendsSection.setQuietly(shares[list], me.shared(list), switched);
            shares[list].setEnabled(me.enabled);
        }
        Alerts.Permission notify = getActivity() instanceof MainActivity
                ? ((MainActivity) getActivity()).notificationState() : Alerts.Permission.GRANTED;
        b.notifyState.setText(NOTIFY[notify.ordinal()]);
        b.notifyState.setClickable(notify != Alerts.Permission.GRANTED);
        FriendsSection.setQuietly(b.notifyListening, Friends.notifyListening(), switched);
        b.net.setText(FriendsTexts.net(requireContext(), me, Friends.net()));
    }
}
