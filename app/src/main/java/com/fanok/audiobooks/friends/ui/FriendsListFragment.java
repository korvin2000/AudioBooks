package com.fanok.audiobooks.friends.ui;

import com.fanok.audiobooks.diagnostics.Diag;
import com.fanok.audiobooks.diagnostics.FriendAction;

import android.annotation.SuppressLint;
import android.content.Context;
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
import androidx.appcompat.widget.PopupMenu;
import androidx.core.view.MenuProvider;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.adapter.ListFocus;
import com.fanok.audiobooks.databinding.FriendsListBinding;
import com.fanok.audiobooks.friends.Friends;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.ArrayList;
import java.util.List;

/**
 * Сеть друзей → Друзья: the status strip while something is wrong with the connection, else who is in the network;
 * then the requests to answer (the greeting under the name; a tap tells more), the friends whose chats have something
 * unread, those listening now, those with a chat (the newest first), the rest, my requests, and the friends long
 * silent last ({@link FriendsOrder}). A tap opens a friend, «Написать» their chat; «⋮», a long press or a TV remote's
 * menu key offer to write, rename, remove; «+» adds a friend. A request declined or taken back and a friend removed go
 * at once, with «Отменить» for a few seconds.
 */
public final class FriendsListFragment extends FriendsScreen {

    @Nullable
    private FriendsListBinding binding;
    @Nullable
    private FriendsAdapter adapter;
    @Nullable
    private BottomSheetDialog sheet;
    @Nullable
    private PopupMenu popup;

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
                add.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                Consts.setColorPrimeriTextInIconItemMenu(add, requireContext());
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                if (item.getItemId() != R.id.friends_add) {
                    return false;
                }
                Diag.friendAction(FriendAction.LIST_ADD);
                FriendsSection.showAdd(FriendsListFragment.this);
                return true;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
        adapter = new FriendsAdapter(this::onRow);
        b.list.setAdapter(adapter);
        FriendsSection.columns(b.list);
        return b.getRoot();
    }

    @Override
    public void onStart() {
        super.onStart();
        Friends.setRequestsVisible(true); // the requests are on screen: none is notified meanwhile
    }

    @Override
    public void onStop() {
        Friends.setRequestsVisible(false);
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        if (sheet != null) {
            sheet.dismiss();
            sheet = null;
        }
        if (popup != null) {
            popup.dismiss();
            popup = null;
        }
        adapter = null;
        binding = null;
        super.onDestroyView();
    }

    private void onRow(@NonNull Friends.Person person, @NonNull FriendsAdapter.Action action, @NonNull View anchor) {
        switch (action) {
            case OPEN:
                Diag.friendAction(FriendAction.LIST_OPEN_PROFILE);
                FriendsSection.showFriend(this, person.id);
                break;
            case CHAT:
                Diag.friendAction(FriendAction.LIST_OPEN_CHAT);
                FriendsSection.showChat(this, person.id);
                break;
            case ACCEPT:
                Diag.friendAction(FriendAction.LIST_ACCEPT_REQUEST);
                Friends.accept(person.id); // «Алиса теперь ваш друг · Написать» comes with the friendship
                break;
            case DECLINE:
                Diag.friendAction(FriendAction.LIST_DECLINE_REQUEST);
                FriendsSection.later(this, person, getString(R.string.friends_declined, person.name));
                break;
            case DETAILS:
                Diag.friendAction(FriendAction.LIST_REQUEST_DETAILS);
                showRequest(person);
                break;
            case RENAME:
                Diag.friendAction(FriendAction.LIST_RENAME);
                FriendsSection.rename(requireContext(), person);
                break;
            case REMOVE:
                Diag.friendAction(FriendAction.LIST_REMOVE_OR_CANCEL);
                remove(person);
                break;
            default:
                Diag.friendAction(FriendAction.LIST_OPEN_MENU);
                showMenu(person, anchor);
        }
    }

    /** A friend goes from the friends, my request is taken back: at once, with «Отменить». */
    private void remove(@NonNull Friends.Person person) {
        if (person.relation == Friends.Relation.FRIEND) {
            FriendsSection.remove(this, person);
        } else if (person.relation == Friends.Relation.OUTGOING) {
            FriendsSection.later(this, person, getString(R.string.friends_request_cancelled, person.name));
        }
    }

    @Override
    void render() {
        FriendsListBinding b = binding;
        if (b == null || adapter == null) {
            return;
        }
        Context context = requireContext();
        long now = System.currentTimeMillis();
        StatusStrip.bind(b.strip, false);
        b.status.setText(FriendsTexts.status(context, Friends.me(), Friends.net()));
        b.status.setVisibility(b.strip.getRoot().getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        NotifyCard.bind(this, b.notifyCard, () -> renderIn(0));
        List<Friends.Person> all = FriendsSection.people();
        int[] group = new int[all.size()];
        long[] at = new long[all.size()];
        for (int i = 0; i < group.length; i++) {
            Friends.Person p = all.get(i);
            boolean friend = p.relation == Friends.Relation.FRIEND;
            Friends.Dialog dialog = friend ? Friends.dialog(p.id) : null;
            group[i] = FriendsOrder.group(p.relation == Friends.Relation.INCOMING, friend,
                    dialog == null ? 0 : dialog.unread, FriendsTexts.playing(p),
                    dialog != null && (dialog.last != null || !dialog.draft.trim().isEmpty()),
                    FriendsTexts.silent(p, now));
            at[i] = dialog == null || dialog.last == null ? 0 : dialog.last.at;
        }
        List<Friends.Person> people = new ArrayList<>();
        for (int position : FriendsOrder.order(group, at)) {
            people.add(all.get(position));
        }
        // a remote's focus stays on its row, and on its button there, wherever the new order puts it
        View focused = b.list.getFocusedChild();
        long focusedRow = focused == null ? RecyclerView.NO_ID : b.list.getChildItemId(focused);
        View inRow = focused == null ? null : focused.findFocus();
        int focusedView = inRow == null ? View.NO_ID : inRow.getId();
        adapter.setItems(people, now);
        if (focusedRow != RecyclerView.NO_ID) {
            b.list.post(() -> refocus(b, focusedRow, focusedView));
        }
        boolean empty = people.isEmpty() && Friends.joined(); // not before the network has read its data
        FriendsSection.empty(b, empty, R.string.friends_empty, R.string.friends_section_add,
                () -> { Diag.friendAction(FriendAction.LIST_ADD); FriendsSection.showAdd(this); }, R.string.friends_share_code,
                () -> { Diag.friendAction(FriendAction.LIST_SHARE); FriendsSection.share(requireContext()); });
        ListFocus.afterSectionUpdate(b.list, this); // opened from the TV's side menu: its first row
    }

    /** The row {@code id} takes the focus back, on the view it had, if the redraw dropped it. */
    private void refocus(@NonNull FriendsListBinding b, long id, int viewId) {
        if (binding != b || b.list.getFocusedChild() != null || sheet != null) {
            return;
        }
        View current = requireActivity().getCurrentFocus();
        RecyclerView.ViewHolder row = b.list.findViewHolderForItemId(id);
        if (row == null || current != null && current != b.list) {
            return; // the remote moved on meanwhile
        }
        View view = viewId == View.NO_ID ? null : row.itemView.findViewById(viewId);
        if (view == null || !view.isShown() || !view.isFocusable()) {
            view = row.itemView.findViewById(R.id.row);
        }
        view.requestFocus();
    }

    /** «⋮» of a friend: write, open, rename, remove; of my request: take it back. */
    private void showMenu(@NonNull Friends.Person person, @NonNull View anchor) {
        if (person.relation == Friends.Relation.INCOMING || !anchor.isAttachedToWindow()) {
            return; // answered by its buttons
        }
        if (popup != null) {
            popup.dismiss();
        }
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        popup = menu;
        if (person.relation == Friends.Relation.FRIEND) {
            menu.getMenu().add(Menu.NONE, R.id.friends_write, Menu.NONE, R.string.friends_write);
            menu.getMenu().add(Menu.NONE, R.id.friends_open_friend, Menu.NONE, R.string.friends_open_page);
            menu.getMenu().add(Menu.NONE, R.id.friends_rename, Menu.NONE, R.string.friends_rename);
            menu.getMenu().add(Menu.NONE, R.id.friends_remove, Menu.NONE, R.string.friends_remove);
        } else {
            menu.getMenu().add(Menu.NONE, R.id.friends_remove, Menu.NONE, R.string.friends_cancel_request);
        }
        menu.setOnMenuItemClickListener(item -> {
            if (binding == null) {
                return false;
            }
            int id = item.getItemId();
            onRow(person, id == R.id.friends_write ? FriendsAdapter.Action.CHAT
                    : id == R.id.friends_open_friend ? FriendsAdapter.Action.OPEN
                    : id == R.id.friends_rename ? FriendsAdapter.Action.RENAME : FriendsAdapter.Action.REMOVE, anchor);
            return true;
        });
        menu.setOnDismissListener(m -> {
            if (popup == m) {
                popup = null;
            }
        });
        menu.show();
    }

    /** A request in full: who, the greeting whole, and the two answers. */
    @SuppressLint("InflateParams")
    private void showRequest(@NonNull Friends.Person person) {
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
        ((TextView) layout.findViewById(R.id.personName)).setText(
                FriendsTexts.join(person.name, getString(R.string.friends_tag, person.tag)));
        TextView about = layout.findViewById(R.id.personDesc);
        String greeting = person.greeting.trim();
        about.setMaxLines(6);
        about.setText(greeting.isEmpty() ? getString(R.string.friends_incoming)
                : getString(R.string.friends_incoming) + "\n" + getString(R.string.friends_notify_greeting, greeting));
        ViewGroup actions = layout.findViewById(R.id.personActions);
        FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_check_circle_outline,
                getString(R.string.friends_accept), () -> { Diag.friendAction(FriendAction.LIST_ACCEPT_REQUEST); Friends.accept(person.id); });
        FriendsSection.sheetRow(this, dialog, actions, R.drawable.ic_close, getString(R.string.friends_decline),
                () -> { Diag.friendAction(FriendAction.LIST_DECLINE_REQUEST); FriendsSection.later(this, person, getString(R.string.friends_declined, person.name)); });
        dialog.show();
    }
}
