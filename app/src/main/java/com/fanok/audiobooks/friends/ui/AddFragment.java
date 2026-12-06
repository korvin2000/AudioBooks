package com.fanok.audiobooks.friends.ui;

import android.content.Context;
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
import androidx.appcompat.widget.TooltipCompat;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.databinding.FriendsAddBinding;
import com.fanok.audiobooks.databinding.FriendsItemBinding;
import com.fanok.audiobooks.databinding.FriendsOutcomeBinding;
import com.fanok.audiobooks.friends.Friends;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Сеть друзей → Добавить друга, over the section («+» of Друзья, the empty lists' button): the adds that waited for a
 * connection, each a line to put away; one's own name and code to tell; a friend's name and code under one button
 * (with a code it adds them, and says what came of it in plain words; without one it searches by the name, and the
 * people found get a request they decide on), and «пара слов о себе» that goes with every request sent from here (64
 * bytes of UTF-8, counted as it is typed); then the participants who are no friends yet, those in the network first,
 * each with a request to send: "в сети", "был(а) 2 ч назад", or what they listen to when they show it to all.
 */
public final class AddFragment extends FriendsScreen {

    @Nullable
    private FriendsAddBinding binding;
    /** An add or a search is under way: the button waits for its answer. */
    private boolean busy;
    /** What the participants' rows were built from: built again only when it changes, so a row keeps its focus. */
    private String membersShown = "";
    /** What the lines of the adds that waited were built from. */
    private String outcomesShown = "";
    /** The people found, with their rows: each row follows its person's relation as it changes ({@link #answers}). */
    private final List<Friends.Person> asking = new ArrayList<>();
    private final List<FriendsItemBinding> askingRows = new ArrayList<>();
    /** When each card was last asked for (epoch ms): one that did not come is asked for again a minute later. */
    private final Map<String, Long> asked = new HashMap<>();

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        FriendsAddBinding b = FriendsAddBinding.inflate(inflater, container, false);
        binding = b;
        busy = false;
        membersShown = "";
        outcomesShown = "";
        asking.clear();
        askingRows.clear();
        requireActivity().setTitle(R.string.friends_section_add);
        b.meCopy.setOnClickListener(v -> FriendsSection.copyMe(requireContext()));
        b.meShare.setOnClickListener(v -> FriendsSection.share(requireContext()));
        TooltipCompat.setTooltipText(b.meCopy, getText(R.string.friends_copy));
        TooltipCompat.setTooltipText(b.meShare, getText(R.string.friends_share));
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
        b.greetingLayout.setLengthCounter(text -> text == null ? 0 : FriendsTexts.bytes(text.toString()));
        b.greeting.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) { // no further than the request carries
                int fits = FriendsTexts.fit(s.toString(), FriendsTexts.GREETING_BYTES).length();
                if (fits < s.length()) {
                    s.delete(fits, s.length());
                }
            }
        });
        b.greeting.setOnEditorActionListener((v, action, event) -> action == EditorInfo.IME_ACTION_DONE && submit());
        b.add.setOnClickListener(v -> submit());
        updateAdd();
        return b.getRoot();
    }

    @Override
    boolean pushed() {
        return true;
    }

    @Override
    public void onStart() {
        FriendsSection.around(true);
        super.onStart();
    }

    @Override
    public void onStop() {
        FriendsSection.around(false);
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override
    void render() {
        FriendsAddBinding b = binding;
        if (b == null) {
            return;
        }
        outcomes(b);
        answers();
        Friends.Profile me = Friends.me();
        b.meName.setText(me.nick);
        b.meCode.setText(me.code);
        b.meCopy.setEnabled(!me.code.isEmpty());
        b.meShare.setEnabled(!me.invite.isEmpty());
        Context context = requireContext();
        long now = System.currentTimeMillis();
        List<Friends.Person> members = Friends.members();
        Map<String, Friends.Around> listening = new HashMap<>(); // those who show what they listen to
        for (Friends.Around a : Friends.around()) {
            listening.put(a.id, a);
        }
        b.membersNote.setText(members.isEmpty() ? R.string.friends_add_members_empty
                : R.string.friends_add_members_note);
        b.membersMore.setVisibility(members.size() > Friends.MEMBERS ? View.VISIBLE : View.GONE);
        members = members.subList(0, Math.min(members.size(), Friends.MEMBERS));
        StringBuilder shown = new StringBuilder();
        List<String> lines = new ArrayList<>();
        List<String> wanted = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Set<String> shared = new HashSet<>(); // the names two of them bear: those rows keep their tag
        for (Friends.Person p : members) {
            Friends.Around a = listening.get(p.id);
            Friends.Book book = a == null ? null : book(context, a);
            lines.add(a == null || p.relation != Friends.Relation.NONE // a request says what it waits for
                    ? FriendsTexts.state(context, p, null, now) : FriendsTexts.listener(context, a, book));
            shown.append(p.id).append(p.name).append(p.relation).append(lines.get(lines.size() - 1))
                    .append(FriendsSection.hidden(p.id)) // a request just declined: its buttons go
                    .append(book == null ? "" : book.url).append('\n'); // the book a tap opens, too
            Long last = a == null || a.book != null ? null : asked.get(a.ref);
            if (a != null && a.book == null && (last == null || now - last > 60_000)) {
                asked.put(a.ref, now);
                wanted.add(a.ref);
            }
            if (!names.add(p.name)) {
                shared.add(p.name);
            }
        }
        if (!wanted.isEmpty()) {
            Friends.resolve(wanted);
        }
        if (!shown.toString().equals(membersShown)) {
            membersShown = shown.toString();
            b.members.removeAllViews();
            for (int i = 0; i < members.size(); i++) {
                Friends.Person p = members.get(i);
                showMember(p, listening.get(p.id), lines.get(i), now, shared.contains(p.name));
            }
        }
    }

    /**
     * The adds by code that waited for a connection, each in a line: one still waiting says so, one that ended says
     * how, and has «Скрыть». Built again only when they change, so a line keeps its focus.
     */
    private void outcomes(@NonNull FriendsAddBinding b) {
        List<Friends.AddOutcome> outcomes = Friends.addOutcomes();
        StringBuilder shown = new StringBuilder();
        for (Friends.AddOutcome o : outcomes) {
            shown.append(o.code).append(o.added).append(o.nick).append('\n');
        }
        if (shown.toString().equals(outcomesShown)) {
            return;
        }
        outcomesShown = shown.toString();
        b.outcomes.removeAllViews();
        String[] words = getResources().getStringArray(R.array.friends_outcome);
        for (Friends.AddOutcome o : outcomes) {
            FriendsOutcomeBinding row = FriendsOutcomeBinding.inflate(getLayoutInflater(), b.outcomes, true);
            row.outcomeText.setText(String.format(java.util.Locale.ROOT, words[o.added.ordinal()], o.nick, o.code));
            // one still waiting is tried again by itself: nothing to put away yet
            row.outcomeDismiss.setVisibility(o.added == Friends.Added.QUEUED ? View.GONE : View.VISIBLE);
            TooltipCompat.setTooltipText(row.outcomeDismiss, getText(R.string.friends_outcome_dismiss));
            row.outcomeDismiss.setOnClickListener(v -> Friends.dismissAddOutcome(o.code));
        }
    }

    /** «Пара слов о себе» as typed: what every request sent from here carries. */
    @NonNull
    private String greeting() {
        return binding == null ? "" : text(binding.greeting.getText());
    }

    /** The card of {@code a}'s book to show: none while it is on its way, or parental control keeps it back. */
    @Nullable
    private static Friends.Book book(@NonNull Context context, @NonNull Friends.Around a) {
        return a.book != null && FriendsSection.visible(context, a.book) ? a.book : null;
    }

    /** With a code the button adds, without one it searches by the name. */
    private void updateAdd() {
        if (binding != null) {
            binding.add.setText(text(binding.code.getText()).isEmpty() ? R.string.friends_find_by_name
                    : R.string.friends_add);
            binding.add.setEnabled(!busy && !text(binding.friendName.getText()).isEmpty());
        }
    }

    private boolean submit() {
        FriendsAddBinding b = binding;
        if (b == null || !b.add.isEnabled()) {
            return false;
        }
        String name = text(b.friendName.getText());
        String code = text(b.code.getText());
        busy = true;
        updateAdd();
        b.result.setVisibility(View.GONE);
        b.found.removeAllViews();
        asking.clear();
        askingRows.clear();
        if (code.isEmpty()) {
            Friends.search(name, people -> done(b, people == null ? R.string.friends_find_offline
                    : binding == b && showFound(people) ? 0 : R.string.friends_find_nobody, false));
        } else {
            Friends.add(name, code, greeting(), added -> done(b, said(added),
                    added == Friends.Added.DONE || added == Friends.Added.QUEUED));
        }
        return true;
    }

    /**
     * The add or the search of the view {@code from} answered: what to say of it (0 nothing), the fields emptied
     * when it is done with them. An answer for a view that is gone is nobody's: the one there now has its own.
     */
    private void done(@NonNull FriendsAddBinding from, int said, boolean clear) {
        if (binding != from) {
            return;
        }
        busy = false;
        if (said != 0) {
            binding.result.setText(said);
        }
        binding.result.setVisibility(said != 0 ? View.VISIBLE : View.GONE);
        if (clear) {
            binding.friendName.setText(null);
            binding.code.setText(null);
        }
        updateAdd();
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

    /**
     * The people found, but me, each with the tag that tells people of one name apart: a request for those with none
     * yet, an answer for those who asked. False when there is nobody to show.
     */
    private boolean showFound(@NonNull List<Friends.Person> people) {
        Friends.Profile me = Friends.me();
        LinearLayout found = binding.found;
        long now = System.currentTimeMillis();
        for (Friends.Person p : people) {
            if (p.tag.equals(me.tag) && p.name.equals(me.nick)) {
                continue;
            }
            FriendsItemBinding row = row(found);
            FriendsAdapter.bind(row, p, now, true);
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
                    Friends.request(p.id, greeting());
                    asked(row, R.string.friends_outgoing);
                });
            } else if (p.relation == Friends.Relation.INCOMING) {
                row.first.setOnClickListener(v -> {
                    Friends.accept(p.id);
                    row.state.setText(R.string.friends_already); // its buttons go with the request
                });
                row.second.setOnClickListener(v -> FriendsSection.later(this, p,
                        getString(R.string.friends_declined, p.name)));
            }
            asking.add(p);
            askingRows.add(row);
        }
        answers();
        return found.getChildCount() > 0;
    }

    /**
     * The rows of the people found, as things are now: a friend already (the request accepted, here or anywhere) or
     * a request of mine on its way says so; the answers («Принять», «Отклонить») of one who asked are there while
     * their request still waits and nothing was done about it, gone while a decline of it may still be taken back
     * (wherever it was tapped: here, among the participants, in Друзья) and once it is answered. The participants'
     * rows go by the same state ({@link FriendsSection#hidden}). One this phone knows nothing of stays as drawn.
     */
    private void answers() {
        Map<String, Friends.Relation> now = new HashMap<>();
        for (Friends.Person p : Friends.people()) {
            now.put(p.id, p.relation);
        }
        for (int i = 0; i < asking.size(); i++) {
            Friends.Person found = asking.get(i);
            FriendsItemBinding row = askingRows.get(i);
            Friends.Relation relation = now.get(found.id);
            if (relation == Friends.Relation.FRIEND) {
                asked(row, R.string.friends_already);
            } else if (relation == Friends.Relation.OUTGOING) {
                asked(row, R.string.friends_outgoing);
            } else if (found.relation == Friends.Relation.INCOMING) { // drawn with its answers
                boolean waits = relation == Friends.Relation.INCOMING && !FriendsSection.hidden(found.id);
                row.first.setVisibility(waits ? View.VISIBLE : View.GONE);
                row.second.setVisibility(waits ? View.VISIBLE : View.GONE);
            }
        }
    }

    /**
     * A participant who is no friend yet: where they are ({@code line}; of one who shows it to all, what they listen
     * to, and a tap opens the book), and a request to send, or the answer to theirs. What the tap does comes back with
     * the network's next change.
     */
    private void showMember(@NonNull Friends.Person p, @Nullable Friends.Around a, @NonNull String line, long now,
            boolean tagged) {
        FriendsItemBinding row = row(binding.members);
        Friends.Book book = a == null ? null : book(requireContext(), a);
        FriendsAdapter.bind(row, p, now, tagged);
        row.state.setText(line);
        row.row.setLongClickable(false);
        row.row.setClickable(book != null);
        row.row.setFocusable(book != null);
        if (book != null) {
            row.row.setOnClickListener(v -> FriendsSection.openBook(this, FriendsSection.pojo(book)));
        }
        if (p.relation == Friends.Relation.NONE) {
            FriendsAdapter.action(row.first, R.drawable.ic_account_plus, R.string.friends_request);
            row.first.setVisibility(View.VISIBLE);
            row.first.setOnClickListener(v -> {
                Friends.request(p.id, greeting());
                row.first.setVisibility(View.GONE);
                FriendsSection.say(this, getString(R.string.friends_request_sent));
            });
        } else if (p.relation == Friends.Relation.INCOMING) {
            boolean answered = FriendsSection.hidden(p.id); // declined a moment ago: «Отменить» is still offered
            row.first.setVisibility(answered ? View.GONE : View.VISIBLE);
            row.second.setVisibility(answered ? View.GONE : View.VISIBLE);
            row.first.setOnClickListener(v -> Friends.accept(p.id));
            row.second.setOnClickListener(v -> FriendsSection.later(this, p,
                    getString(R.string.friends_declined, p.name)));
        }
    }

    /** A new row of friends_item at the end of {@code rows}, spaced as the lists' rows are. */
    @NonNull
    private FriendsItemBinding row(@NonNull LinearLayout rows) {
        FriendsItemBinding row = FriendsItemBinding.inflate(getLayoutInflater(), rows, false);
        int margin = getResources().getDimensionPixelSize(R.dimen.recycler_item_margin);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) row.getRoot().getLayoutParams();
        params.setMargins(margin, margin, margin, 0);
        rows.addView(row.getRoot(), params);
        return row;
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
