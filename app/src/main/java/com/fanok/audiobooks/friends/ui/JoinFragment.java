package com.fanok.audiobooks.friends.ui;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.databinding.FriendsJoinBinding;
import com.fanok.audiobooks.friends.Friends;

/**
 * The first entry: what is seen by whom, the name, «Показывать всем, что я слушаю» (on unless the user switches it
 * off, and said so in plain words), «Подключиться»; then the code being made and the registration,
 * and once the user is in, the section (on Добавить друга the first time). It is also the way in while the network
 * has not read its data yet (switched off, it reads them only when the section opens).
 */
public final class JoinFragment extends FriendsScreen {

    /** How long a user who joined here waits for the network's data before the form shows. */
    private static final long LOADING_MS = 3000;

    @Nullable
    private FriendsJoinBinding binding;
    private boolean leaving;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FriendsJoinBinding b = FriendsJoinBinding.inflate(inflater, container, false);
        binding = b;
        leaving = false;
        requireActivity().setTitle(R.string.menu_friends);
        b.name.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                check();
            }
        });
        b.name.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE && b.join.isEnabled()) {
                join();
                return true;
            }
            return false;
        });
        b.join.setOnClickListener(v -> join());
        check();
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    private void check() {
        if (binding == null) {
            return;
        }
        String name = String.valueOf(binding.name.getText());
        binding.nameLayout.setError(FriendsTexts.nameTooLong(name) ? getString(R.string.friends_name_too_long) : null);
        binding.join.setEnabled(FriendsTexts.nameFits(name));
    }

    private void join() {
        if (binding != null && binding.join.isEnabled()) {
            Friends.join(String.valueOf(binding.name.getText()).trim(), binding.openAll.isChecked());
            binding.join.setEnabled(false); // the phases follow
        }
    }

    @Override
    void render() {
        FriendsJoinBinding b = binding;
        Friends.Phase phase = Friends.me().phase;
        if (b == null || leaving) {
            return;
        }
        if (phase == Friends.Phase.READY) {
            // the first time on Друзья, whose empty list offers «Добавить друга» and «Поделиться кодом»; posted:
            // this may run inside the fragment manager's own work
            leaving = true;
            boolean first = !FriendsSection.joinedHere(requireContext());
            int section = first ? FriendsSection.FRIENDS : FriendsSection.remembered(requireContext());
            if (first) {
                FriendsSection.remember(requireContext(), FriendsSection.FRIENDS); // the drawer's default from now on
            }
            b.getRoot().post(() -> {
                FriendsSection.show(this, section, false);
                leaving = false; // still here if the switch was refused (the state saved): the next start tries again
            });
            return;
        }
        long now = System.currentTimeMillis();
        boolean loading = phase == Friends.Phase.NONE && FriendsSection.joinedHere(requireContext())
                && now - shownSince() < LOADING_MS;
        if (loading) {
            renderIn(LOADING_MS);
        }
        Friends.Net net = Friends.net(); // "no connection" once a round failed to reach the network
        boolean waiting = loading || phase != Friends.Phase.NONE;
        b.about.setVisibility(loading ? View.GONE : View.VISIBLE);
        b.form.setVisibility(waiting ? View.GONE : View.VISIBLE);
        b.progress.setVisibility(waiting ? View.VISIBLE : View.GONE);
        b.phase.setText(phase == Friends.Phase.CREATING ? getString(R.string.friends_join_creating)
                : phase != Friends.Phase.REGISTERING ? ""
                : getString(net.reached || net.tried <= 0 ? R.string.friends_join_registering
                        : R.string.friends_join_offline));
        if (!waiting) {
            check();
        }
    }
}
