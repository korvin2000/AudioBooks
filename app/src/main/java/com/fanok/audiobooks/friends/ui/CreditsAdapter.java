package com.fanok.audiobooks.friends.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;
import com.fanok.audiobooks.FontScale;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.friends.Friends;
import com.fanok.audiobooks.model.FavoritePeople;
import java.util.ArrayList;
import java.util.List;

/**
 * A friend's favourite authors or narrators on the app's people row (genre_recycler_item, as Избранное → Авторы shows
 * them): the name, the sites and since when; the star, lit, when the person is a favourite of mine too. A person
 * whose card has not come yet is the same row, empty. Redrawn in place while the people stay, so neither the scroll
 * nor a TV remote's focus moves.
 */
final class CreditsAdapter extends RecyclerView.Adapter<CreditsAdapter.Holder> {

    interface Listener {
        void onRow(@NonNull Friends.Entry entry, boolean longClick);
    }

    private final List<Friends.Entry> mEntries = new ArrayList<>();
    private final Listener mListener;
    /** FavoritePeople.AUTHOR or READER. */
    private int mKind;
    private long mNow;

    CreditsAdapter(@NonNull Listener listener) {
        mListener = listener;
    }

    @SuppressLint("NotifyDataSetChanged") // other people: a new list
    void setItems(@NonNull List<Friends.Entry> entries, int kind, long now) {
        boolean same = kind == mKind && entries.size() == mEntries.size();
        for (int i = 0; same && i < entries.size(); i++) {
            same = entries.get(i).ref.equals(mEntries.get(i).ref);
        }
        mEntries.clear();
        mEntries.addAll(entries);
        mKind = kind;
        mNow = now;
        if (same) {
            notifyItemRangeChanged(0, mEntries.size());
        } else {
            notifyDataSetChanged();
        }
    }

    @Override
    public int getItemCount() {
        return mEntries.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View row = LayoutInflater.from(parent.getContext()).inflate(R.layout.genre_recycler_item, parent, false);
        FontScale.grow(row);
        return new Holder(row);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        Friends.Entry entry = mEntries.get(position);
        Friends.Credit credit = entry.credit;
        Context context = holder.itemView.getContext();
        holder.name.setText(credit == null ? "" : credit.name);
        holder.desc.setText(credit == null ? "" : FriendsTexts.credit(context, entry, mNow));
        boolean mine = credit != null && FavoritePeople.get(context).has(mKind, credit.name);
        holder.star.setVisibility(mine ? View.VISIBLE : View.GONE);
    }

    final class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView desc;
        /** A favourite of mine as well: the lit star of the app's people lists, a mark here, not a button. */
        final View star;

        Holder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.name);
            desc = itemView.findViewById(R.id.desc);
            star = itemView.findViewById(R.id.star);
            star.setActivated(true);
            star.setClickable(false);
            star.setFocusable(false);
            star.setContentDescription(itemView.getContext().getString(R.string.friends_in_favorite));
            itemView.findViewById(R.id.reting).setVisibility(View.GONE);
            itemView.setOnClickListener(v -> act(false));
            itemView.setOnLongClickListener(v -> act(true));
            // a TV remote: the menu key opens the row's menu, as a long press does
            itemView.setOnKeyListener((v, keyCode, event) -> keyCode == KeyEvent.KEYCODE_MENU
                    && (event.getAction() != KeyEvent.ACTION_UP || act(true)));
        }

        private boolean act(boolean longClick) {
            int position = getBindingAdapterPosition();
            Friends.Entry entry = position >= 0 && position < mEntries.size() ? mEntries.get(position) : null;
            if (entry != null && entry.credit != null) {
                mListener.onRow(entry, longClick);
            }
            return true;
        }
    }

    /** The app's person kind of a friend's list: their authors or their narrators. */
    static int kind(int list) {
        return list == Friends.NARRATORS ? FavoritePeople.READER : FavoritePeople.AUTHOR;
    }

    @Nullable
    Friends.Entry entry(int position) {
        return position >= 0 && position < mEntries.size() ? mEntries.get(position) : null;
    }
}
