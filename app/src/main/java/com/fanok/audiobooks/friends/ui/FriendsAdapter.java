package com.fanok.audiobooks.friends.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.databinding.FriendsItemBinding;
import com.fanok.audiobooks.friends.Friends;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The rows of Друзья: requests to answer with the icons «Принять» / «Отклонить» and the greeting under the name (a tap
 * on the row tells more); friends, each with where they are, the chat's last message or draft, «Написать» counting what
 * is unread, and «⋮»; my requests with «⋮» to take them back. What «⋮» and a long press offer, TalkBack has as the
 * row's own actions. A row is a name; the tag ("#K3F9") shows only where two rows bear the same one. Ids are stable,
 * so a redraw (every change, every minute) or a new order keeps a TV remote's focus on its row.
 */
final class FriendsAdapter extends RecyclerView.Adapter<FriendsAdapter.Holder> {

    /** OPEN: a friend's screen; DETAILS: a request's sheet; MENU: «⋮», anchored to the view that comes with it. */
    enum Action { OPEN, DETAILS, MENU, ACCEPT, DECLINE, CHAT, RENAME, REMOVE }

    interface Listener {
        void onRow(@NonNull Friends.Person person, @NonNull Action action, @NonNull View anchor);
    }

    private final List<Friends.Person> mPeople = new ArrayList<>();
    /** The names more than one row bears. */
    private final Set<String> mShared = new HashSet<>();
    private final Listener mListener;
    private long mNow;

    FriendsAdapter(@NonNull Listener listener) {
        mListener = listener;
        setHasStableIds(true);
    }

    @SuppressLint("NotifyDataSetChanged") // a handful of rows, matched by id
    void setItems(@NonNull List<Friends.Person> people, long now) {
        mPeople.clear();
        mPeople.addAll(people);
        mShared.clear();
        Set<String> names = new HashSet<>();
        for (Friends.Person p : people) {
            if (!names.add(p.name)) {
                mShared.add(p.name);
            }
        }
        mNow = now;
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        return mPeople.get(position).id.hashCode();
    }

    @Override
    public int getItemCount() {
        return mPeople.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(FriendsItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        Friends.Person p = mPeople.get(position);
        FriendsItemBinding row = holder.binding;
        Context context = row.getRoot().getContext();
        bind(row, p, mNow, mShared.contains(p.name));
        boolean friend = p.relation == Friends.Relation.FRIEND;
        boolean incoming = p.relation == Friends.Relation.INCOMING;
        // a request tells more on a tap; its buttons answer it
        row.row.setClickable(true);
        row.row.setFocusable(true);
        row.row.setLongClickable(!incoming);
        Friends.Dialog dialog = friend ? Friends.dialog(p.id) : null;
        String preview = dialog != null ? FriendsTexts.preview(context, dialog)
                : incoming && !p.greeting.trim().isEmpty()
                        ? context.getString(R.string.friends_notify_greeting, p.greeting.trim()) : "";
        row.preview.setText(preview);
        row.preview.setVisibility(preview.isEmpty() ? View.GONE : View.VISIBLE);
        row.chatBox.setVisibility(friend ? View.VISIBLE : View.GONE);
        row.more.setVisibility(incoming ? View.GONE : View.VISIBLE);
        row.more.setContentDescription(context.getString(R.string.friends_more_desc, p.name));
        TooltipCompat.setTooltipText(row.more, context.getText(R.string.friends_more));
        int unread = dialog == null ? 0 : dialog.unread;
        row.unread.setText(FriendsTexts.unread(unread));
        row.unread.setVisibility(unread > 0 ? View.VISIBLE : View.GONE);
        row.chat.setContentDescription(unread > 0 ? context.getString(R.string.friends_write_unread, p.name,
                FriendsSection.unreadSpoken(context, unread)) : context.getString(R.string.friends_write_to, p.name));
        TooltipCompat.setTooltipText(row.chat, context.getText(R.string.friends_write));
        holder.actions(p);
    }

    /**
     * A person's row: also a search result's or a participant's, whose buttons its owner sets; {@code tagged}: with
     * the tag after the name, which tells people of one name apart. The chat's parts are a friend's row's only.
     */
    static void bind(@NonNull FriendsItemBinding row, @NonNull Friends.Person p, long now, boolean tagged) {
        Context context = row.getRoot().getContext();
        FriendsSection.avatar(row.avatar, p.id, p.name);
        row.name.setText(p.name);
        row.tag.setText(context.getString(R.string.friends_tag, p.tag));
        row.tag.setVisibility(tagged ? View.VISIBLE : View.GONE);
        row.state.setText(FriendsTexts.state(context, p, FriendsSection.book(context, p), now));
        boolean incoming = p.relation == Friends.Relation.INCOMING;
        row.first.setVisibility(incoming ? View.VISIBLE : View.GONE);
        row.second.setVisibility(incoming ? View.VISIBLE : View.GONE);
        action(row.first, R.drawable.ic_check, R.string.friends_accept);
        action(row.second, R.drawable.ic_close, R.string.friends_decline);
        row.preview.setVisibility(View.GONE);
        row.chatBox.setVisibility(View.GONE);
        row.more.setVisibility(View.GONE);
        // a request is answered by its buttons; the row itself takes no focus then
        row.row.setClickable(!incoming);
        row.row.setLongClickable(!incoming);
        row.row.setFocusable(!incoming);
    }

    /** A row's icon button: what it does is read aloud, and shown on a long press or a hover. */
    static void action(@NonNull ImageButton button, int icon, int label) {
        CharSequence text = button.getContext().getText(label);
        button.setImageResource(icon);
        button.setContentDescription(text);
        TooltipCompat.setTooltipText(button, text);
    }

    final class Holder extends RecyclerView.ViewHolder {
        final FriendsItemBinding binding;
        /** TalkBack's actions of the row as it is bound now. */
        private final List<Integer> mActions = new ArrayList<>();

        Holder(@NonNull FriendsItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            binding.row.setOnClickListener(v -> {
                Friends.Person p = person();
                act(p == null || p.relation == Friends.Relation.FRIEND ? Action.OPEN
                        : p.relation == Friends.Relation.INCOMING ? Action.DETAILS : Action.MENU, binding.more);
            });
            binding.row.setOnLongClickListener(v -> act(Action.MENU, binding.more));
            // a TV remote: the menu key opens the row's menu, as a long press does
            binding.row.setOnKeyListener((v, keyCode, event) -> keyCode == KeyEvent.KEYCODE_MENU
                    && (event.getAction() != KeyEvent.ACTION_UP || act(Action.MENU, binding.more)));
            binding.first.setOnClickListener(v -> act(Action.ACCEPT, v));
            binding.second.setOnClickListener(v -> act(Action.DECLINE, v));
            binding.chat.setOnClickListener(v -> act(Action.CHAT, v));
            binding.more.setOnClickListener(v -> act(Action.MENU, v));
        }

        /** What «⋮» offers for {@code p}, as the row's own actions for TalkBack. */
        void actions(@NonNull Friends.Person p) {
            View row = binding.row;
            for (int id : mActions) {
                ViewCompat.removeAccessibilityAction(row, id);
            }
            mActions.clear();
            if (p.relation == Friends.Relation.FRIEND) {
                add(R.string.friends_write, Action.CHAT);
                add(R.string.friends_rename, Action.RENAME);
                add(R.string.friends_remove, Action.REMOVE);
            } else if (p.relation == Friends.Relation.OUTGOING) {
                add(R.string.friends_cancel_request, Action.REMOVE);
            } else {
                add(R.string.friends_accept, Action.ACCEPT);
                add(R.string.friends_decline, Action.DECLINE);
            }
        }

        private void add(int label, @NonNull Action action) {
            mActions.add(ViewCompat.addAccessibilityAction(binding.row, binding.row.getContext().getString(label),
                    (view, arguments) -> act(action, binding.more)));
        }

        @Nullable
        private Friends.Person person() {
            int position = getBindingAdapterPosition();
            return position >= 0 && position < mPeople.size() ? mPeople.get(position) : null;
        }

        private boolean act(@NonNull Action action, @NonNull View anchor) {
            Friends.Person p = person();
            if (p != null) {
                mListener.onRow(p, action, anchor);
            }
            return true;
        }
    }
}
