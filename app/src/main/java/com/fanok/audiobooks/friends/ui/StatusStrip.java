package com.fanok.audiobooks.friends.ui;

import android.view.View;
import androidx.annotation.NonNull;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.databinding.FriendsStatusStripBinding;
import com.fanok.audiobooks.friends.Friends;

/**
 * The one status strip of the section's screens (friends_status_strip), by {@link FriendsTexts#strip}: the network
 * switched off («Включить»), another install of mine publishing («Использовать здесь»), no connection or only
 * receiving («Повторить»: every way to the network is tried again, {@link Friends#checkNow}); gone while all is well
 * and until the network has read its data.
 */
final class StatusStrip {

    private StatusStrip() {
    }

    /** Shows or hides {@code strip} as things are now; {@code chat}: said as a chat needs it («отправим, когда появится»). */
    static void bind(@NonNull FriendsStatusStripBinding strip, boolean chat) {
        Friends.Profile me = Friends.me();
        Friends.Net net = Friends.net();
        boolean window = false; // a way that only reads (the window on Yandex Disk, the DHT) still answers
        for (Friends.Reach r : net.reach) {
            window |= r.kind != Friends.Reach.Kind.STORE && r.state == Friends.Reach.State.OK;
        }
        FriendsTexts.Strip state = me.phase != Friends.Phase.READY ? FriendsTexts.Strip.NONE
                : FriendsTexts.strip(me.enabled, chat ? Friends.chatHeld() : me.passive, net.reached, net.tried,
                window); // a chat says so as long as its messages wait, passive or held
        strip.getRoot().setVisibility(state == FriendsTexts.Strip.NONE ? View.GONE : View.VISIBLE);
        strip.stripAction.setEnabled(true);
        switch (state) {
            case OFF:
                set(strip, R.string.friends_status_off, R.string.friends_strip_enable);
                strip.stripAction.setOnClickListener(v -> Friends.setEnabled(true));
                break;
            case OTHER_DEVICE: // in a chat: my messages wait (the writer fence), ⏱ until here or quiet there
                set(strip, chat ? R.string.friends_chat_held : R.string.friends_passive, R.string.friends_take_over);
                strip.stripAction.setOnClickListener(v -> Friends.useHere());
                break;
            case OFFLINE:
            case RECEIVE_ONLY:
                set(strip, state == FriendsTexts.Strip.RECEIVE_ONLY ? R.string.friends_strip_receive
                        : chat ? R.string.friends_strip_offline_chat : R.string.friends_strip_offline,
                        net.checking ? R.string.friends_strip_checking : R.string.friends_strip_retry);
                strip.stripAction.setEnabled(!net.checking);
                strip.stripAction.setOnClickListener(v -> Friends.checkNow());
                break;
            default:
        }
    }

    /** The texts, set only when they change: a live region reads a change aloud, not every redraw. */
    private static void set(@NonNull FriendsStatusStripBinding strip, int text, int action) {
        CharSequence said = strip.getRoot().getContext().getText(text);
        if (!said.toString().contentEquals(strip.stripText.getText())) {
            strip.stripText.setText(said);
        }
        CharSequence does = strip.getRoot().getContext().getText(action);
        if (!does.toString().contentEquals(strip.stripAction.getText())) {
            strip.stripAction.setText(does);
        }
    }
}
