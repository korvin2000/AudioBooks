package com.fanok.audiobooks.friends.ui;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.MenuProvider;
import androidx.lifecycle.Lifecycle;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.ListFocus;
import com.fanok.audiobooks.databinding.FriendsListBinding;
import com.fanok.audiobooks.fragment.FavoritesSwitcher;
import com.fanok.audiobooks.friends.Friends;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.ArrayList;
import java.util.List;

/**
 * Сеть друзей → Друзья: the status line, the banner of an install that only reads, then the requests to answer, the
 * friends (in the network first, then the most recently seen), my requests, and the friends long silent last. A tap
 * opens a friend, a long press (or a TV remote's menu key) offers to rename or remove; «+» adds a friend.
 */
public final class FriendsListFragment extends FriendsScreen {

    @Nullable
    private FriendsListBinding binding;
    @Nullable
    private FriendsAdapter adapter;
    @Nullable
    private BottomSheetDialog sheet;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FriendsListBinding b = FriendsListBinding.inflate(inflater, container, false);
        binding = b;
        FriendsSection.install(this, FriendsSection.FRIENDS);
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                MenuItem add = menu.add(Menu.NONE, R.id.friends_add, Menu.NONE, R.string.friends_section_add)
                        .setIcon(R.drawable.ic_account_plus);
                add.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                Consts.setColorPrimeriTextInIconItemMenu(add, requireContext());
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                if (item.getItemId() != R.id.friends_add) {
                    return false;
                }
                FriendsSection.show(FriendsListFragment.this, FriendsSection.ADD, false);
                return true;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
        adapter = new FriendsAdapter((person, action) -> {
            switch (action) {
                case OPEN:
                    FriendsSection.showFriend(this, person.id);
                    break;
                case ACCEPT:
                    Friends.accept(person.id);
                    break;
                case DECLINE:
                    Friends.decline(person.id);
                    break;
                default:
                    showSheet(person);
            }
        });
        b.list.setAdapter(adapter);
        FriendsSection.columns(b.list);
        b.takeOver.setOnClickListener(v -> Friends.takeOver());
        b.placeholder.placeholderText.setText(R.string.friends_empty);
        b.placeholder.placeholderRetry.setText(R.string.friends_section_add);
        b.placeholder.placeholderRetry.setOnClickListener(v -> FriendsSection.show(this, FriendsSection.ADD, false));
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        if (sheet != null) {
            sheet.dismiss();
            sheet = null;
        }
        FavoritesSwitcher.uninstall(this);
        adapter = null;
        binding = null;
        super.onDestroyView();
    }

    @Override
    void render() {
        FriendsListBinding b = binding;
        if (b == null || adapter == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Friends.Profile me = Friends.me();
        b.status.setText(FriendsTexts.status(requireContext(), me, Friends.net()));
        b.passive.setVisibility(me.passive ? View.VISIBLE : View.GONE);
        // as the network orders them (requests, friends in the network first, mine), but the friends listening now
        // right after the requests, and those long silent at the end
        List<Friends.Person> people = new ArrayList<>();
        List<Friends.Person> playing = new ArrayList<>();
        List<Friends.Person> silent = new ArrayList<>();
        for (Friends.Person p : Friends.people()) {
            (FriendsTexts.silent(p, now) ? silent : FriendsTexts.playing(p) ? playing : people).add(p);
        }
        int requests = 0;
        while (requests < people.size() && people.get(requests).relation == Friends.Relation.INCOMING) {
            requests++;
        }
        people.addAll(requests, playing);
        people.addAll(silent);
        adapter.setItems(people, now);
        boolean empty = people.isEmpty() && Friends.joined(); // not before the network has read its data
        b.placeholder.getRoot().setVisibility(empty ? View.VISIBLE : View.GONE);
        b.placeholder.placeholderRetry.setVisibility(empty ? View.VISIBLE : View.GONE);
        ListFocus.afterSectionUpdate(b.list, this); // opened from the TV's side menu: its first row
    }

    /** A friend's menu: rename, remove; my request's: take it back. */
    @SuppressLint("InflateParams")
    private void showSheet(@NonNull Friends.Person person) {
        if (person.relation == Friends.Relation.INCOMING) {
            return; // answered by its buttons
        }
        if (sheet != null) {
            sheet.dismiss();
        }
        View layout = getLayoutInflater().inflate(R.layout.bottom_sheet_person_menu, null);
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        dialog.setContentView(layout);
        sheet = dialog;
        dialog.setOnDismissListener(d -> {
            if (sheet == dialog) {
                sheet = null;
            }
        });
        ((TextView) layout.findViewById(R.id.personName)).setText(person.name);
        ((TextView) layout.findViewById(R.id.personDesc)).setText(
                getString(R.string.friends_tag, person.tag));
        ViewGroup actions = layout.findViewById(R.id.personActions);
        if (person.relation == Friends.Relation.FRIEND) {
            FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_menu_autor,
                    getString(R.string.friends_rename), () -> FriendsSection.rename(requireContext(), person));
            FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_minus_circle,
                    getString(R.string.friends_remove), () -> FriendsSection.remove(requireContext(), person, null));
        } else {
            FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_minus_circle,
                    getString(R.string.friends_cancel_request), () -> Friends.remove(person.id));
        }
        dialog.show();
    }
}
