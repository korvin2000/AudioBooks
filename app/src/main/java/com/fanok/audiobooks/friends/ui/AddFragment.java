package com.fanok.audiobooks.friends.ui;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.databinding.FriendsAddBinding;
import com.fanok.audiobooks.databinding.FriendsItemBinding;
import com.fanok.audiobooks.fragment.FavoritesSwitcher;
import com.fanok.audiobooks.friends.Friends;
import java.util.List;

/**
 * Сеть друзей → Добавить друга: one's own name and code to tell; a friend's name and code, and what came of adding
 * them in plain words; a search by name, whose people get a request they decide on.
 */
public final class AddFragment extends FriendsScreen {

    @Nullable
    private FriendsAddBinding binding;
    /** An add is under way: the button waits for its answer. */
    private boolean adding;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FriendsAddBinding b = FriendsAddBinding.inflate(inflater, container, false);
        binding = b;
        adding = false;
        FriendsSection.install(this, FriendsSection.ADD);
        b.me.meCopy.setOnClickListener(v -> FriendsSection.copyMe(requireContext()));
        b.me.meShare.setOnClickListener(v -> FriendsSection.share(requireContext()));
        b.code.addTextChangedListener(new CodeField(b.friendName));
        CodeField.splitInto(b.friendName, b.code);
        TextWatcher typed = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateAdd();
            }
        };
        b.friendName.addTextChangedListener(typed);
        b.code.addTextChangedListener(typed);
        b.code.setOnEditorActionListener((v, action, event) -> action == EditorInfo.IME_ACTION_DONE && add());
        b.add.setOnClickListener(v -> add());
        b.find.setOnClickListener(v -> find());
        b.findName.setOnEditorActionListener((v, action, event) -> action == EditorInfo.IME_ACTION_SEARCH && find());
        updateAdd();
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        FavoritesSwitcher.uninstall(this);
        binding = null;
        super.onDestroyView();
    }

    @Override
    void render() {
        if (binding == null) {
            return;
        }
        Friends.Profile me = Friends.me();
        binding.me.meName.setText(me.nick);
        binding.me.meTag.setText(me.tag.isEmpty() ? "" : getString(R.string.friends_tag, me.tag));
        binding.me.meCode.setText(me.code);
        binding.me.meCopy.setEnabled(!me.code.isEmpty());
        binding.me.meShare.setEnabled(!me.invite.isEmpty());
    }

    private void updateAdd() {
        if (binding != null) {
            binding.add.setEnabled(!adding && !text(binding.friendName.getText()).isEmpty()
                    && !text(binding.code.getText()).isEmpty());
        }
    }

    private boolean add() {
        FriendsAddBinding b = binding;
        if (b == null || !b.add.isEnabled()) {
            return false;
        }
        adding = true;
        updateAdd();
        b.result.setVisibility(View.GONE);
        Friends.add(text(b.friendName.getText()), text(b.code.getText()), added -> {
            adding = false;
            if (binding == null) {
                return;
            }
            binding.result.setText(said(added));
            binding.result.setVisibility(View.VISIBLE);
            if (added == Friends.Added.DONE || added == Friends.Added.QUEUED) {
                binding.friendName.setText(null);
                binding.code.setText(null);
            }
            updateAdd();
        });
        return true;
    }

    private static int said(@NonNull Friends.Added added) {
        switch (added) {
            case DONE:
                return R.string.friends_added_done;
            case QUEUED:
                return R.string.friends_added_queued;
            case BAD_CODE:
                return R.string.friends_added_bad_code;
            case SELF:
                return R.string.friends_added_self;
            case ALREADY:
                return R.string.friends_added_already;
            default:
                return R.string.friends_added_not_found;
        }
    }

    private boolean find() {
        FriendsAddBinding b = binding;
        String prefix = b == null ? "" : text(b.findName.getText());
        if (b == null || prefix.isEmpty() || !b.find.isEnabled()) {
            return false;
        }
        b.find.setEnabled(false);
        b.findResult.setVisibility(View.GONE);
        b.found.removeAllViews();
        Friends.search(prefix, people -> {
            if (binding == null) {
                return;
            }
            binding.find.setEnabled(true);
            if (people == null || people.isEmpty()) {
                binding.findResult.setText(people == null ? R.string.friends_find_offline
                        : R.string.friends_find_nobody);
                binding.findResult.setVisibility(View.VISIBLE);
            } else {
                showFound(people);
            }
        });
        return true;
    }

    /** The people found, but me: a request for those with none yet, an answer for those who asked. */
    private void showFound(@NonNull List<Friends.Person> people) {
        Friends.Profile me = Friends.me();
        int margin = getResources().getDimensionPixelSize(R.dimen.recycler_item_margin);
        long now = System.currentTimeMillis();
        for (Friends.Person p : people) {
            if (p.tag.equals(me.tag) && p.name.equals(me.nick)) {
                continue;
            }
            FriendsItemBinding row = FriendsItemBinding.inflate(getLayoutInflater(), binding.found, false);
            FriendsAdapter.bind(row, p, now);
            row.row.setClickable(false);
            row.row.setLongClickable(false);
            row.row.setFocusable(false);
            if (p.relation == Friends.Relation.FRIEND) {
                row.state.setText(R.string.friends_already);
            } else if (p.relation == Friends.Relation.NONE) {
                row.state.setVisibility(View.GONE);
                FriendsAdapter.action(row.first, R.drawable.ic_account_plus, R.string.friends_request);
                row.first.setVisibility(View.VISIBLE);
                row.first.setOnClickListener(v -> {
                    Friends.request(p.id);
                    asked(row, R.string.friends_outgoing);
                });
            } else if (p.relation == Friends.Relation.INCOMING) {
                row.first.setOnClickListener(v -> {
                    Friends.accept(p.id);
                    asked(row, R.string.friends_already);
                });
                row.second.setOnClickListener(v -> {
                    Friends.decline(p.id);
                    binding.found.removeView(row.getRoot());
                });
            }
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) row.getRoot().getLayoutParams();
            params.setMargins(margin, margin, margin, 0);
            binding.found.addView(row.getRoot(), params);
        }
        if (binding.found.getChildCount() == 0) {
            binding.findResult.setText(R.string.friends_find_nobody);
            binding.findResult.setVisibility(View.VISIBLE);
        }
    }

    /** The row of someone just asked or answered: what it is now, its buttons gone. */
    private static void asked(@NonNull FriendsItemBinding row, int state) {
        row.state.setText(state);
        row.state.setVisibility(View.VISIBLE);
        row.first.setVisibility(View.GONE);
        row.second.setVisibility(View.GONE);
    }

    @NonNull
    private static String text(@Nullable CharSequence text) {
        return text == null ? "" : text.toString().trim();
    }
}
