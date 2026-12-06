package com.fanok.audiobooks.friends;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.app.NotificationChannelCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.PendingIntentCompat;
import androidx.core.app.Person;
import androidx.core.app.RemoteInput;
import androidx.core.content.ContextCompat;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.activity.MainActivity;
import com.fanok.audiobooks.friends.core.Msg;
import com.fanok.audiobooks.util.RussianResources;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * The friends network's system notifications (plan 8.7 §6): three channels made when first needed, a notification per
 * request, per chat (MessagingStyle, rebuilt from the unread rows every time), per new friendship, per friend's new
 * book and per failed add, each under a tag of its own. A tap opens MainActivity straight (no trampoline) with
 * {@link #EXTRA_TARGET} and {@link #EXTRA_PEER}; the buttons go to {@link FriendsReceiver}. While notifications are
 * off, a request or a message waits for MainActivity's Snackbar ({@link #takeInApp}). Any thread.
 */
public final class Alerts {

    /** MainActivity's extras: where a tap leads ({@link #TARGET_REQUESTS}…) and whose. */
    public static final String EXTRA_TARGET = "friends_target", EXTRA_PEER = "friends_peer";
    /** On a chat's buttons: the newest row its notification shows; «Прочитано» reads up to it, no further. */
    static final String EXTRA_UPTO = "friends_upto";
    /**
     * The friends list (requests on top); a chat (for now the friend's screen: FriendsSection.openChat); a friend's
     * screen; «Добавить друга».
     */
    public static final String TARGET_REQUESTS = "requests", TARGET_CHAT = "chat", TARGET_FRIEND = "friend",
            TARGET_ADD = "add";
    static final String ACTION_ACCEPT = "com.fanok.audiobooks.friends.ACCEPT",
            ACTION_DECLINE = "com.fanok.audiobooks.friends.DECLINE", ACTION_READ = "com.fanok.audiobooks.friends.READ",
            ACTION_REPLY = "com.fanok.audiobooks.friends.REPLY";
    static final String KEY_REPLY = "friends_reply";
    public static final String CH_REQUESTS = "friends_requests", CH_MESSAGES = "friends_messages",
            CH_LISTENING = "friends_listening";
    private static final String GROUP = "friends_chats";
    private static final String TAG_CHAT = "friends:chat:", TAG_REQUEST = "friends:req:", TAG_FRIEND = "friends:rel:",
            TAG_PLAY = "friends:play:", TAG_ADD = "friends:add:", TAG_SUMMARY = "friends:chats";
    /** Every notification here goes by its tag; the id is one for all. */
    private static final int ID = 7301;
    /** A chat shows its newest lines; a summary from this many chats on. */
    private static final int LINES = 8, SUMMARY_FROM = 4;
    private static final long IN_APP_MS = 2 * 60_000;
    private static final String TAG = "Friends";

    /**
     * Whether notifications reach the user: GRANTED; CAN_ASK (Android 13+, the system may still ask); DENIED (asked,
     * no longer asked: the settings); CHANNEL_BLOCKED (the requests' or messages' channel is off); APP_BLOCKED.
     */
    public enum Permission { GRANTED, CAN_ASK, DENIED, CHANNEL_BLOCKED, APP_BLOCKED }

    /** A notice that could not be posted, for MainActivity's Snackbar: its text, where «Открыть» leads, when. */
    public static final class InApp {
        public final String text;
        public final String target;
        public final String id;
        final long at;

        InApp(String text, String target, String id, long at) {
            this.text = text;
            this.target = target;
            this.id = id;
            this.at = at;
        }
    }

    /** A line of a chat's notification. */
    static final class Line {
        final CharSequence text;
        final long at;

        Line(CharSequence text, long at) {
            this.text = text;
            this.at = at;
        }
    }

    private static final AtomicReference<InApp> IN_APP = new AtomicReference<>();

    private Alerts() {
    }

    // ---- the permission ----

    /**
     * The state as {@code activity} sees it; {@code systemAsked}: the system's own question was put once (not just
     * the app's explanation skipped), so a refusal without "ask again" is DENIED.
     */
    @NonNull
    public static Permission permission(@NonNull Activity activity, boolean systemAsked) {
        if (!granted(activity)) {
            return !systemAsked || activity.shouldShowRequestPermissionRationale(
                    Manifest.permission.POST_NOTIFICATIONS) ? Permission.CAN_ASK : Permission.DENIED;
        }
        if (!NotificationManagerCompat.from(activity).areNotificationsEnabled()) {
            return Permission.APP_BLOCKED;
        }
        return blockedChannel(activity) != null ? Permission.CHANNEL_BLOCKED : Permission.GRANTED;
    }

    /** The requests' or messages' channel the user switched off, null for none. */
    @Nullable
    private static String blockedChannel(@NonNull Context context) {
        NotificationManagerCompat nm = NotificationManagerCompat.from(context);
        for (String id : new String[] {CH_REQUESTS, CH_MESSAGES}) {
            NotificationChannelCompat ch = nm.getNotificationChannelCompat(id);
            if (ch != null && ch.getImportance() == NotificationManagerCompat.IMPORTANCE_NONE) {
                return id;
            }
        }
        return null;
    }

    /** The system's settings where {@code state} is mended: the channel switched off, else the app's notifications. */
    public static void openSettings(@NonNull Context context, @NonNull Permission state) {
        String pkg = context.getPackageName();
        String channel = state == Permission.CHANNEL_BLOCKED ? blockedChannel(context) : null;
        Intent intent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent = channel != null ? new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, channel) : new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
        } else {
            intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null));
        }
        try {
            context.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            try {
                context.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", pkg, null)));
            } catch (ActivityNotFoundException ignored) {
                Log.w(TAG, "no settings screen", e);
            }
        }
    }

    /** What could not be posted in the last two minutes, once; null for nothing. */
    @Nullable
    public static InApp takeInApp() {
        InApp n = IN_APP.getAndSet(null);
        return n == null || System.currentTimeMillis() - n.at > IN_APP_MS ? null : n;
    }

    // ---- the channels ----

    /** Makes channel {@code id} once (Android 8+; below it there are none). */
    static void channel(@NonNull Context context, @NonNull String id) {
        NotificationManagerCompat nm = NotificationManagerCompat.from(context);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || nm.getNotificationChannelCompat(id) != null) {
            return;
        }
        boolean listening = CH_LISTENING.equals(id);
        int name = CH_REQUESTS.equals(id) ? R.string.friends_channel_requests : listening
                ? R.string.friends_channel_listening : R.string.friends_channel_messages;
        int desc = CH_REQUESTS.equals(id) ? R.string.friends_channel_requests_desc : listening
                ? R.string.friends_channel_listening_desc : R.string.friends_channel_messages_desc;
        nm.createNotificationChannel(new NotificationChannelCompat.Builder(id, listening
                ? NotificationManagerCompat.IMPORTANCE_LOW : NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(name)).setDescription(context.getString(desc)).build());
    }

    /** Whether the app may post notifications at all (Android 13 asks for it). */
    private static boolean granted(@NonNull Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Whether something posted in {@code channel} reaches the user. */
    private static boolean allowed(@NonNull Context context, @NonNull String channel) {
        if (!granted(context)) {
            return false;
        }
        NotificationManagerCompat nm = NotificationManagerCompat.from(context);
        NotificationChannelCompat ch = nm.getNotificationChannelCompat(channel);
        return nm.areNotificationsEnabled() && (ch == null || ch.getImportance()
                != NotificationManagerCompat.IMPORTANCE_NONE);
    }

    @SuppressLint("MissingPermission") // allowed() checks it
    private static void show(@NonNull Context context, @NonNull String tag, @NonNull String channel,
            @NonNull NotificationCompat.Builder b, @Nullable InApp fallback) {
        channel(context, channel);
        if (!allowed(context, channel)) {
            if (fallback != null) {
                IN_APP.set(fallback);
            }
            return;
        }
        try {
            NotificationManagerCompat.from(context).notify(tag, ID, b.build());
        } catch (RuntimeException e) { // a revoked permission meanwhile, a vendor's refusal
            Log.w(TAG, "not notified", e);
        }
    }

    private static void cancel(@NonNull Context context, @NonNull String tag) {
        NotificationManagerCompat.from(context).cancel(tag, ID);
    }

    // ---- the intents ----

    /**
     * A tap: MainActivity itself with the target (Android 12+ forbids a trampoline), on top of its task or brought
     * to it; the data makes each target's intent distinct.
     */
    @NonNull
    static PendingIntent open(@NonNull Context context, @NonNull String target, @NonNull String id) {
        Intent intent = new Intent(context, MainActivity.class)
                .setData(Uri.parse("friends://" + target + "/" + Uri.encode(id)))
                .putExtra(EXTRA_TARGET, target).putExtra(EXTRA_PEER, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntentCompat.getActivity(context, code(target, id), intent,
                PendingIntent.FLAG_UPDATE_CURRENT, false);
        if (pi == null) {
            throw new IllegalStateException("no PendingIntent");
        }
        return pi;
    }

    /** A button: {@link FriendsReceiver}, explicit and not exported; mutable for the reply's RemoteInput only. */
    @NonNull
    private static PendingIntent button(@NonNull Context context, @NonNull String action, @NonNull String id) {
        return button(context, action, id, 0);
    }

    /** The same carrying {@code upTo}, the newest row the notification shows ({@link #EXTRA_UPTO}). */
    @NonNull
    private static PendingIntent button(@NonNull Context context, @NonNull String action, @NonNull String id,
            long upTo) {
        Intent intent = new Intent(action).setClass(context, FriendsReceiver.class) // upTo in the data too: distinct
                .setData(Uri.parse("friends://" + Notices.actionPath(action, Uri.encode(id), upTo)))
                .putExtra(EXTRA_PEER, id).putExtra(EXTRA_UPTO, upTo);
        PendingIntent pi = PendingIntentCompat.getBroadcast(context, code(action, id), intent,
                PendingIntent.FLAG_UPDATE_CURRENT, ACTION_REPLY.equals(action));
        if (pi == null) {
            throw new IllegalStateException("no PendingIntent");
        }
        return pi;
    }

    /** A request code of each action and person. */
    private static int code(@NonNull String what, @NonNull String id) {
        return 31 * id.hashCode() + what.hashCode();
    }

    @NonNull
    private static NotificationCompat.Builder base(@NonNull Context context, @NonNull String channel,
            @NonNull PendingIntent tap) {
        return new NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification_friends)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setShowWhen(true);
    }

    // ---- what is posted ----

    /** «Алиса хочет добавить вас в друзья» with «Принять» / «Отклонить»; the greeting quoted below. */
    static void request(@NonNull Context context, @NonNull String id, @NonNull String name, @NonNull String greeting) {
        String text = context.getString(R.string.friends_notify_request, name);
        String big = greeting.isEmpty() ? text
                : text + "\n" + context.getString(R.string.friends_notify_greeting, greeting);
        NotificationCompat.Builder b = base(context, CH_REQUESTS, open(context, TARGET_REQUESTS, id))
                .setContentTitle(context.getString(R.string.friends_notify_request_title))
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(big))
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .addAction(R.drawable.ic_check, context.getString(R.string.friends_accept),
                        button(context, ACTION_ACCEPT, id))
                .addAction(R.drawable.ic_notification_close, context.getString(R.string.friends_decline),
                        button(context, ACTION_DECLINE, id));
        show(context, TAG_REQUEST + id, CH_REQUESTS, b,
                new InApp(text, TARGET_REQUESTS, id, System.currentTimeMillis()));
    }

    /** «Алиса теперь ваш друг» with «Написать»; a tap opens the friend. */
    static void friend(@NonNull Context context, @NonNull String id, @NonNull String name) {
        NotificationCompat.Builder b = base(context, CH_REQUESTS, open(context, TARGET_FRIEND, id))
                .setContentTitle(context.getString(R.string.friends_notify_friend, name))
                .setContentText(context.getString(R.string.friends_notify_friend_text))
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .addAction(R.drawable.ic_notification_friends, context.getString(R.string.friends_notify_write),
                        open(context, TARGET_CHAT, id));
        show(context, TAG_FRIEND + id, CH_REQUESTS, b, null);
    }

    /**
     * The chat with {@code id} as its unread {@code lines} are (none: it goes): one notification per chat,
     * MessagingStyle, the text hidden on a locked screen, «Ответить» ({@code canReply}) and «Прочитано»; sounding
     * only when {@code alert}. {@code upTo}: the newest row among them, which its buttons read up to.
     */
    static void chat(@NonNull Context context, @NonNull String id, @NonNull String name, @NonNull List<Line> lines,
            long upTo, boolean alert, boolean canReply) {
        if (lines.isEmpty()) {
            cancelChat(context, id);
            return;
        }
        Person me = new Person.Builder().setName(context.getString(R.string.friends_notify_me)).build();
        Person friend = new Person.Builder().setName(name).setKey(id).build();
        NotificationCompat.MessagingStyle style = new NotificationCompat.MessagingStyle(me);
        for (Line l : lines.subList(Math.max(0, lines.size() - LINES), lines.size())) {
            style.addMessage(l.text, l.at, friend);
        }
        Line last = lines.get(lines.size() - 1);
        String count = RussianResources.of(context).getQuantityString(R.plurals.friends_notify_new, lines.size(),
                lines.size());
        Notification hidden = base(context, CH_MESSAGES, open(context, TARGET_CHAT, id))
                .setContentTitle(context.getString(R.string.menu_friends))
                .setContentText(count)
                .build();
        NotificationCompat.Builder b = base(context, CH_MESSAGES, open(context, TARGET_CHAT, id))
                .setStyle(style)
                .setContentTitle(name)
                .setContentText(last.text)
                .setWhen(last.at)
                .setNumber(lines.size())
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(hidden)
                .setGroup(GROUP)
                .setOnlyAlertOnce(false)
                .setSilent(!alert);
        if (canReply) {
            RemoteInput input = new RemoteInput.Builder(KEY_REPLY)
                    .setLabel(context.getString(R.string.friends_notify_reply_hint)).build();
            b.addAction(new NotificationCompat.Action.Builder(R.drawable.ic_notification_friends,
                    context.getString(R.string.friends_notify_reply), button(context, ACTION_REPLY, id, upTo))
                    .addRemoteInput(input)
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                    .setShowsUserInterface(false)
                    .build());
        }
        b.addAction(new NotificationCompat.Action.Builder(R.drawable.ic_check,
                context.getString(R.string.friends_notify_read), button(context, ACTION_READ, id, upTo))
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .setShowsUserInterface(false)
                .build());
        show(context, TAG_CHAT + id, CH_MESSAGES, b, alert ? new InApp(context.getString(
                R.string.friends_notify_message, name), TARGET_CHAT, id, System.currentTimeMillis()) : null);
        summary(context);
    }

    /** A friend started a new book: quiet, in its own low channel. */
    static void listening(@NonNull Context context, @NonNull String id, @NonNull String name, @Nullable String title) {
        NotificationCompat.Builder b = base(context, CH_LISTENING, open(context, TARGET_FRIEND, id))
                .setContentTitle(name)
                .setContentText(title == null || title.isEmpty()
                        ? context.getString(R.string.friends_notify_listening_unknown)
                        : context.getString(R.string.friends_notify_listening, title))
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setSilent(true);
        show(context, TAG_PLAY + id, CH_LISTENING, b, null);
    }

    /** An add that waited for a connection and then failed: why; a tap opens «Добавить друга». */
    static void addFailed(@NonNull Context context, @NonNull Friends.AddOutcome a) {
        @StringRes int why = a.added == Friends.Added.SELF ? R.string.friends_notify_add_self
                : a.added == Friends.Added.BAD_CODE ? R.string.friends_notify_add_bad_code
                : R.string.friends_notify_add_not_found;
        NotificationCompat.Builder b = base(context, CH_REQUESTS, open(context, TARGET_ADD, a.code))
                .setContentTitle(context.getString(R.string.friends_notify_add_title, a.nick))
                .setContentText(context.getString(why, a.code))
                .setCategory(NotificationCompat.CATEGORY_STATUS);
        show(context, TAG_ADD + a.code, CH_REQUESTS, b, null);
    }

    /** The chat's notification goes (opened, read, cleared), and the summary when too few are left. */
    static void cancelChat(@NonNull Context context, @NonNull String id) {
        cancel(context, TAG_CHAT + id);
        summary(context);
    }

    /** The requests' notifications go: the list is on screen. */
    static void cancelRequests(@NonNull Context context) {
        for (String tag : shown(context, TAG_REQUEST)) {
            cancel(context, tag);
        }
    }

    /**
     * What shows and no longer holds goes: a request no longer waiting ({@code incoming}: those that do), a chat
     * without unread rows ({@code unread}: the chats that have some).
     */
    static void reconcile(@NonNull Context context, @NonNull Collection<String> incoming,
            @NonNull Collection<String> unread) {
        boolean chats = false;
        for (String tag : shown(context, "friends:")) {
            if (tag.startsWith(TAG_REQUEST) && !incoming.contains(tag.substring(TAG_REQUEST.length()))
                    || tag.startsWith(TAG_CHAT) && !unread.contains(tag.substring(TAG_CHAT.length()))) {
                cancel(context, tag);
                chats |= tag.startsWith(TAG_CHAT);
            }
        }
        if (chats) {
            summary(context);
        }
    }

    /** One summary over the chats while more than three show; quiet, the chats sound themselves. */
    private static void summary(@NonNull Context context) {
        int chats = shown(context, TAG_CHAT).size();
        if (chats < SUMMARY_FROM) {
            cancel(context, TAG_SUMMARY);
            return;
        }
        String text = RussianResources.of(context).getQuantityString(R.plurals.friends_notify_chats, chats, chats);
        NotificationCompat.Builder b = base(context, CH_MESSAGES, open(context, TARGET_REQUESTS, ""))
                .setContentTitle(context.getString(R.string.menu_friends))
                .setContentText(text)
                .setStyle(new NotificationCompat.InboxStyle().setSummaryText(text))
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setSilent(true);
        show(context, TAG_SUMMARY, CH_MESSAGES, b, null);
    }

    /** The tags of this app's notifications showing now that start with {@code prefix}. */
    @NonNull
    private static List<String> shown(@NonNull Context context, @NonNull String prefix) {
        List<String> out = new ArrayList<>();
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        try {
            for (StatusBarNotification s : nm == null ? new StatusBarNotification[0] : nm.getActiveNotifications()) {
                if (s.getTag() != null && s.getTag().startsWith(prefix) && !TAG_SUMMARY.equals(s.getTag())) {
                    out.add(s.getTag());
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "active notifications", e);
        }
        return out;
    }

    /**
     * A chat's unread rows as its notification's lines: texts glued from their parts, a book recommended (its title
     * when {@code books} knows it), a reaction to my message or my book, what a later app wrote; oldest first.
     */
    @NonNull
    static List<Line> lines(@NonNull Context context, @NonNull List<Msg.Row> rows,
            @NonNull Function<String, Friends.Book> books) {
        List<Line> out = new ArrayList<>();
        for (Friends.Message m : Chats.messages(rows)) {
            if (m.mine) {
                continue;
            }
            String text;
            switch (m.kind) {
                case TEXT:
                    text = m.text;
                    break;
                case BOOK:
                    Friends.Book book = m.ref == null ? null : books.apply(m.ref);
                    text = book == null || book.title == null || book.title.isEmpty()
                            ? context.getString(R.string.friends_notify_book)
                            : context.getString(R.string.friends_notify_book_titled, book.title);
                    text = m.text.isEmpty() ? text : text + "\n" + m.text;
                    break;
                case BOOK_REACTION:
                    text = context.getString(R.string.friends_notify_book_reaction, m.text);
                    break;
                default:
                    text = context.getString(R.string.friends_notify_update);
            }
            out.add(new Line(text, m.at));
        }
        for (Msg.Row r : rows) { // a reaction to a message of mine: that message is not among these rows
            Msg.Reaction x = r.kind == Msg.REACTION ? Msg.Reaction.of(r.body) : null;
            if (x != null && x.target == Msg.YOURS && !x.emoji.isEmpty()) {
                out.add(new Line(context.getString(R.string.friends_notify_reaction, x.emoji), r.at));
            }
        }
        Collections.sort(out, Comparator.comparingLong(l -> l.at));
        return out;
    }
}
