package com.fanok.audiobooks.friends.ui;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.TooltipCompat;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.databinding.FriendsProfileBinding;
import com.fanok.audiobooks.fragment.FavoritesSwitcher;
import com.fanok.audiobooks.friends.Friends;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Сеть друзей → Мой профиль: the name (changed in a dialog), the tag and the add code («Скопировать», «Сменить код»),
 * whether the network is on, what friends see (what I listen to, my four lists), and the state of the connection with
 * «Проверить связь».
 */
public final class ProfileFragment extends FriendsScreen {

    @Nullable
    private FriendsProfileBinding binding;
    /** The switches of the lists friends see, by list ({@link Friends#FAVORITES}…). */
    private final CompoundButton[] shares = new CompoundButton[4];
    private final CompoundButton.OnCheckedChangeListener switched = (view, on) -> {
        if (view.getId() == R.id.enabled) {
            Friends.setEnabled(on);
        } else if (view.getId() == R.id.listening) {
            Friends.setShowListening(on);
        } else if (view.getId() == R.id.openAll) {
            Friends.setOpen(on);
        } else if (view.getId() == R.id.mirror) {
            Friends.setMirrored(on);
        } else if (view.getId() == R.id.dht) {
            Friends.setDht(on);
        } else {
            for (int list = 0; list < shares.length; list++) {
                if (shares[list] == view) {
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
        b.me.meCopy.setOnClickListener(v -> FriendsSection.copyMe(requireContext()));
        b.me.meShare.setOnClickListener(v -> FriendsSection.share(requireContext()));
        b.me.meEditName.setOnClickListener(v -> FriendsSection.askName(requireContext(), R.string.friends_edit_name,
                Friends.me().nick, Friends.me().tag, 0, nick -> {
                    if (!nick.isEmpty()) {
                        Friends.setNick(nick);
                    }
                }));
        b.me.meNewCode.setOnClickListener(v -> new AlertDialog.Builder(requireContext())
                .setTitle(R.string.friends_new_code)
                .setMessage(R.string.friends_new_code_confirm)
                .setPositiveButton(R.string.friends_new_code, (d, which) -> Friends.newCode())
                .setNegativeButton(R.string.cancel, null)
                .show());
        b.checkNow.setOnClickListener(v -> Friends.checkNow());
        shares[Friends.HISTORY] = b.shareHistory;
        shares[Friends.FAVORITES] = b.shareFavorites;
        shares[Friends.AUTHORS] = b.shareAuthors;
        shares[Friends.NARRATORS] = b.shareNarrators;
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        FavoritesSwitcher.uninstall(this);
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
        Friends.Net net = Friends.net();
        b.me.meName.setText(me.nick);
        b.me.meTag.setText(me.tag.isEmpty() ? "" : getString(R.string.friends_tag, me.tag));
        b.me.meCode.setText(me.code);
        b.me.meCopy.setEnabled(!me.code.isEmpty());
        b.me.meShare.setEnabled(!me.invite.isEmpty());
        set(b.enabled, me.enabled);
        set(b.listening, me.listening);
        b.listening.setEnabled(me.enabled);
        set(b.openAll, me.open);
        b.openAll.setEnabled(me.enabled && me.listening);
        for (int list = 0; list < shares.length; list++) {
            set(shares[list], me.shared(list));
            shares[list].setEnabled(me.enabled);
        }
        set(b.mirror, me.mirrored);
        b.mirror.setEnabled(me.enabled);
        set(b.dht, me.dht);
        b.dht.setEnabled(me.enabled);
        b.checkNow.setEnabled(me.enabled && !net.checking);
        b.checkNow.setText(net.checking ? R.string.friends_checking : R.string.friends_check_now);
        String unknown = getString(R.string.friends_net_unknown);
        List<String> lines = new ArrayList<>();
        lines.add(getString(R.string.friends_net_members, net.members < 0 ? unknown : String.valueOf(net.members)));
        lines.add(getString(R.string.friends_net_online, net.online < 0 ? unknown : String.valueOf(net.online)));
        lines.add(net.synced <= 0 ? getString(R.string.friends_net_never)
                : getString(R.string.friends_net_synced, FriendsTexts.time(net.synced)));
        lines.add(net.route == null ? getString(R.string.friends_net_no_route)
                : getString(R.string.friends_net_route, net.route));
        if (net.unpublished) {
            lines.add(getString(R.string.friends_net_unsent));
        }
        if (net.checking) {
            lines.add(getString(R.string.friends_checking));
        } else {
            for (Friends.Reach r : net.reach) {
                lines.add(FriendsTexts.reach(requireContext(), r, System.currentTimeMillis()));
            }
            if (net.checked > 0) {
                lines.add(getString(net.partial ? R.string.friends_reach_checked_partly : R.string.friends_reach_checked,
                        FriendsTexts.time(net.checked)));
            }
        }
        b.net.setText(TextUtils.join("\n", lines));
    }

    /** The switch as the network says, without telling it back. */
    private void set(@NonNull CompoundButton view, boolean on) {
        view.setOnCheckedChangeListener(null);
        view.setChecked(on);
        view.setOnCheckedChangeListener(switched);
    }
}
