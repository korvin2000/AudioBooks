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
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.databinding.FriendsItemBinding;
import com.fanok.audiobooks.friends.Friends;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The rows of Друзья: requests to answer with the icons «Принять» / «Отклонить», friends, my requests. A row is a name;
 * the tag ("#K3F9") shows only where two rows bear the same one. Ids are stable, so a redraw (every change, every
 * minute) keeps a TV remote's focus on its row.
 */
final class FriendsAdapter extends RecyclerView.Adapter<FriendsAdapter.Holder> {

    enum Action { OPEN, MENU, ACCEPT, DECLINE }

    interface Listener {
        void onRow(@NonNull Friends.Person person, @NonNull Action action);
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
        bind(holder.binding, p, mNow, mShared.contains(p.name));
    }

    /**
     * A person's row: also a search result's, whose buttons its owner sets; {@code tagged}: with the tag after the
     * name, which tells people of one name apart.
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

        Holder(@NonNull FriendsItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            binding.row.setOnClickListener(v -> act(person() != null
                    && person().relation == Friends.Relation.FRIEND ? Action.OPEN : Action.MENU));
            binding.row.setOnLongClickListener(v -> act(Action.MENU));
            // a TV remote: the menu key opens the row's menu, as a long press does
            binding.row.setOnKeyListener((v, keyCode, event) -> keyCode == KeyEvent.KEYCODE_MENU
                    && (event.getAction() != KeyEvent.ACTION_UP || act(Action.MENU)));
            binding.first.setOnClickListener(v -> act(Action.ACCEPT));
            binding.second.setOnClickListener(v -> act(Action.DECLINE));
        }

        @Nullable
        private Friends.Person person() {
            int position = getBindingAdapterPosition();
            return position >= 0 && position < mPeople.size() ? mPeople.get(position) : null;
        }

        private boolean act(@NonNull Action action) {
            Friends.Person p = person();
            if (p != null) {
                mListener.onRow(p, action);
            }
            return true;
        }
    }
}
