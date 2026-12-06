package com.fanok.audiobooks.friends.ui;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.databinding.FriendsNetBinding;
import com.fanok.audiobooks.friends.Friends;
import java.util.ArrayList;
import java.util.List;

/**
 * Профиль → Сеть → «Подробнее», over the section: what the profile's one line stands for. The state of the connection
 * (the participants, the last exchange, the way it went, every way to the network as it last fared) with «Проверить
 * связь»; the spare ways, each a switch that says what it gives away (the copy on Yandex Disk, the DHT); and the
 * switch that takes this phone out of the network.
 */
public final class NetFragment extends FriendsScreen {

    @Nullable
    private FriendsNetBinding binding;
    private final CompoundButton.OnCheckedChangeListener switched = (view, on) -> {
        if (view.getId() == R.id.enabled) {
            Friends.setEnabled(on);
        } else if (view.getId() == R.id.mirror) {
            Friends.setMirrored(on);
        } else if (view.getId() == R.id.dht) {
            Friends.setDht(on);
        }
    };

    @Override
    boolean pushed() {
        return true;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FriendsNetBinding b = FriendsNetBinding.inflate(inflater, container, false);
        binding = b;
        requireActivity().setTitle(R.string.friends_net_more_title);
        b.checkNow.setOnClickListener(v -> Friends.checkNow());
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override
    void render() {
        FriendsNetBinding b = binding;
        if (b == null) {
            return;
        }
        Friends.Profile me = Friends.me();
        Friends.Net net = Friends.net();
        set(b.enabled, me.enabled);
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
        String text = TextUtils.join("\n", lines);
        if (!text.contentEquals(b.net.getText())) { // a live region: read when it changes, not every minute
            b.net.setText(text);
        }
    }

    /** The switch as the network says, without telling it back. */
    private void set(@NonNull CompoundButton view, boolean on) {
        view.setOnCheckedChangeListener(null);
        view.setChecked(on);
        view.setOnCheckedChangeListener(switched);
    }
}
