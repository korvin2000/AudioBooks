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
 * Authors and narrators of the section on the app's people row (genre_recycler_item, as Избранное → Авторы shows
 * them): the name and a line about them; the star, lit, when the person is a favourite of mine too. A person whose
 * card has not come yet is the same row, empty. Redrawn in place while the people stay, so neither the scroll nor a
 * TV remote's focus moves.
 */
final class CreditsAdapter extends RecyclerView.Adapter<CreditsAdapter.Holder> {

    /** A row: the card's ref and the card once here, the app's person kind, the line, the friend it is about. */
    static final class Row {
        final String ref;
        @Nullable
        final Friends.Credit credit;
        final int kind;
        final String line;
        @Nullable
        final String person;

        Row(@NonNull String ref, @Nullable Friends.Credit credit, int kind, @NonNull String line,
                @Nullable String person) {
            this.ref = ref;
            this.credit = credit;
            this.kind = kind;
            this.line = line;
            this.person = person;
        }
    }

    interface Listener {
        void onRow(@NonNull Row row, boolean longClick);
    }

    private final List<Row> mRows = new ArrayList<>();
    private final Listener mListener;

    CreditsAdapter(@NonNull Listener listener) {
        mListener = listener;
    }

    @SuppressLint("NotifyDataSetChanged") // other people: a new list
    void setItems(@NonNull List<Row> rows) {
        boolean same = rows.size() == mRows.size();
        for (int i = 0; same && i < rows.size(); i++) {
            same = rows.get(i).ref.equals(mRows.get(i).ref);
        }
        mRows.clear();
        mRows.addAll(rows);
        if (same) {
            notifyItemRangeChanged(0, mRows.size());
        } else {
            notifyDataSetChanged();
        }
    }

    @Override
    public int getItemCount() {
        return mRows.size();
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
        Row row = mRows.get(position);
        holder.row = row; // what a tap acts on, wherever the row stands (MixedRows binds it among books)
        Context context = holder.itemView.getContext();
        holder.name.setText(row.credit == null ? context.getString(R.string.friends_card_loading)
                : row.credit.name);
        holder.desc.setText(row.credit == null ? "" : row.line);
        boolean mine = row.credit != null && FavoritePeople.get(context).has(row.kind, row.credit.name);
        holder.star.setVisibility(mine ? View.VISIBLE : View.GONE);
    }

    final class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView desc;
        /** A favourite of mine as well: the lit star of the app's people lists, a mark here, not a button. */
        final View star;
        @Nullable
        Row row;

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
            if (row != null && row.credit != null && getBindingAdapterPosition() != RecyclerView.NO_POSITION) {
                mListener.onRow(row, longClick);
            }
            return true;
        }
    }

    /** The app's person kind of a list ({@link Friends#AUTHORS} or {@link Friends#NARRATORS}). */
    static int kind(int list) {
        return list == Friends.NARRATORS ? FavoritePeople.READER : FavoritePeople.AUTHOR;
    }
}
