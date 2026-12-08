package com.fanok.audiobooks.friends;

import android.os.SystemClock;
import android.util.Log;
import com.fanok.audiobooks.friends.core.Manifest;
import com.fanok.audiobooks.friends.core.Sync;
import com.fanok.audiobooks.friends.core.Window;
import com.fanok.audiobooks.region.Region;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The window (friends-network.md 5.2; ANDROID.md 7.6, 8): the relay's read-only copy in a public Yandex Disk folder,
 * read without an account when the relay cannot be reached. One listing gives every file's MD5; a file is downloaded
 * only when its MD5 changed (the folder's daily download limit), through its own link, redirected only within
 * Yandex, at most 4 MB; what it carries goes through the same checks as the relay's answers ({@link Sync#window}).
 * A run reads {@code base.bin}, {@code now.bin} and my inbox {@code p<my ShortID's first digit>.bin}, then the list
 * shards of my friends and the card shards of the refs wanted, as they are after those; one that is refused is not
 * read again until it changes. A run has 40 s by one clock, every attempt, redirect and retry within it, 20 s a file;
 * on a metered network 1 MiB. Whether Yandex may be used is asked before every request and redirect. Never written
 * to. The clients are {@link Relay}'s: its ways out, its lenient TLS of 14.1 for this anonymous read. The module's
 * thread only.
 */
final class DiskWindow {

    /** The folder built in; INFO names others as {@code ydisk:<link>}, the project's list as entries of kind 2. */
    static final String SEED = "https://yadi.sk/d/vO438kWzx4qVWQ";
    /** What the screens say an exchange through it was. */
    static final String LABEL = "Яндекс Диск · только чтение";
    /**
     * A run's time in all, a file's at most; what a run may read on a metered network; once the relay could not be
     * reached, a run every 5 minutes at most.
     */
    static final long RUN_MS = 40_000, FILE_MS = 20_000, METERED = 1 << 20, EVERY_MS = 5 * 60_000;
    private static final String TAG = "Friends";
    private static final String API = "https://cloud-api.yandex.net/v1/disk/public/resources";
    /** The largest listing and file read. */
    private static final int LISTING = 256 * 1024, FILE = Window.MAX;

    /** What a run needs, asked once the shared files are in: my friends' ShortIDs, the refs of the cards wanted. */
    interface Needs {
        Collection<byte[]> friends();

        Collection<byte[]> refs();
    }

    /** What became of a file a run needed: read, the same as before, not in the folder, or not had. */
    enum Fate { APPLIED, UNCHANGED, MISSING, FAILED }

    private final Relay relay;
    private final Db db;
    private final BooleanSupplier allowed;
    /** When a run last went out (elapsedRealtime), 0 never. */
    long readAt;
    /** Whether my inbox shard came in the last run ({@link #inbox(Fate)}); false before any. */
    boolean inbox;
    /** The last listing, as it ended (epoch ms); whether a download on its network came (1), failed (0), or none (-1). */
    private Routes.Seen listing;
    private int fetched = -1;
    /** Files refused as malformed, by their MD5: not read again until it changes. */
    private final Map<String, String> refused = new HashMap<>();
    /** This run's end (elapsedRealtime) and the bytes it may still read. */
    private long deadline;
    private long budget;

    DiskWindow(Relay relay, Db db, BooleanSupplier allowed) {
        this.relay = relay;
        this.db = db;
        this.allowed = allowed;
    }

    /**
     * Pure (ANDROID.md 7.6): Yandex may be used when the app's region is known and is not Ukraine, and neither the
     * SIM's nor the network's country is Ukraine. An empty country is unknown, no reason to refuse by itself.
     */
    static boolean allowed(Region region, String sim, String network) {
        return region != null && region != Region.UKRAINE && !"ua".equalsIgnoreCase(trim(sim))
                && !"ua".equalsIgnoreCase(trim(network));
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    /** Pure: the hosts a download may be redirected to, Yandex's own. */
    static boolean yandex(String host) {
        return Routes.yandex(host, false);
    }

    /** Pure: the shard of {@code kind} ('l' lists, 'c' cards, 'p' inbox) an id or ref falls in, by its first digit. */
    static String shard(char kind, byte[] id) {
        return String.valueOf(kind) + Character.forDigit(id[0] >> 4 & 15, 16) + ".bin";
    }

    /** Pure: the time a request may still take at {@code now} by the end {@code until}; ≤ 0 when it is up. */
    static long left(long until, long now) {
        return until - now;
    }

    /** Pure: the end of one file's download started at {@code now} within a run ending at {@code deadline}. */
    static long fileEnd(long deadline, long now) {
        return Math.min(deadline, now + FILE_MS);
    }

    /** Pure: whether a file listed at {@code md5} is downloaded: changed since applied, and not refused at that MD5. */
    static boolean wanted(String md5, boolean stale, String refused) {
        return stale && !md5.equals(refused);
    }

    /**
     * Pure: a file not taken is refused at its listed MD5 only when it is what the listing named ({@code md5} its
     * bytes' own) and still does not parse; a body that differs (cut, or changed since listed) is read again next run.
     */
    static boolean malformed(byte[] bytes, String md5) {
        return Window.md5(bytes).equalsIgnoreCase(md5);
    }

    /** Pure: a run helped when one file it needed was read or found unchanged; else the next folder, then the DHT. */
    static boolean useful(Collection<Fate> fates) {
        return fates.contains(Fate.APPLIED) || fates.contains(Fate.UNCHANGED);
    }

    /** Pure: my inbox shard is as it should be: read, unchanged, or no such file (nothing for me there). */
    static boolean inbox(Fate fate) {
        return fate != Fate.FAILED;
    }

    /**
     * Pure: whether the window is all a fallback needs: it helped ({@code useful}) and my inbox shard came
     * ({@code inbox}); an unchanged mirror file says nothing of the messages my inbox holds.
     */
    static boolean enough(boolean useful, boolean inbox) {
        return useful && inbox;
    }

    /**
     * Reads the window at {@code now} on {@code network}: {@code base.bin}, {@code now.bin} and my inbox shard
     * ({@code me}: my ShortID), then the list shards of my friends and the card shards of the refs wanted, as they are
     * after those; folder after folder until one helps. Stops early when {@code stop} says something new waits.
     * Whether it helped; an {@link IOException} when Yandex may not be used here.
     */
    boolean read(Sync sync, byte[] me, Needs needs, long now, String network, boolean metered, BooleanSupplier stop)
            throws IOException {
        if (!allowed.getAsBoolean()) {
            throw new IOException("Yandex is not used here");
        }
        deadline = now + RUN_MS;
        budget = metered ? METERED : Long.MAX_VALUE;
        for (String folder : folders()) {
            if (stop.getAsBoolean() || left(deadline, SystemClock.elapsedRealtime()) <= 0) {
                break;
            }
            Map<String, String[]> files;
            try {
                readAt = now; // a request went out
                files = list(folder, deadline, network);
            } catch (IOException e) {
                Log.i(TAG, "window: " + folder + ": " + e);
                continue;
            }
            List<Fate> fates = new ArrayList<>();
            for (String name : new String[] {"base.bin", "now.bin", shard('p', me)}) { // the identities first
                fates.add(apply(sync, files, name, stop));
            }
            inbox = inbox(fates.get(2));
            Set<String> shards = new LinkedHashSet<>();
            for (byte[] sid : needs.friends()) { // new friends may have come with those
                shards.add(shard('l', sid));
            }
            for (byte[] ref : needs.refs()) {
                shards.add(shard('c', ref));
            }
            for (String shard : shards) {
                fates.add(apply(sync, files, shard, stop));
            }
            if (useful(fates)) {
                return true;
            }
        }
        return false;
    }

    /** Probes the window: one listing by {@code until}, unless one was made here in the last 30 minutes. */
    void probe(long until, String network) {
        if (allowed.getAsBoolean() && !Routes.Seen.recent(listing, network, System.currentTimeMillis())
                && left(until, SystemClock.elapsedRealtime()) > 0) {
            try {
                list(folders().get(0), until, network);
            } catch (IOException e) {
                Log.i(TAG, "window probe: " + e);
            }
        }
    }

    /**
     * Pure: the window's line in the map on a network: forbidden in this region, nothing listed there yet ({@code here}
     * false: another network's listing says nothing of this one), or how its last listing went.
     */
    static Friends.Reach.State state(boolean allowed, boolean here, boolean listed, int fetched) {
        return !allowed ? Friends.Reach.State.NOT_ALLOWED : !here ? Friends.Reach.State.NOT_TRIED
                : !listed ? Friends.Reach.State.FAILED
                        : fetched == 0 ? Friends.Reach.State.PARTIAL : Friends.Reach.State.OK;
    }

    /** The window in the reachability map on {@code network}: forbidden here, not tried, or how it last went. */
    Friends.Reach reach(String network) {
        boolean here = Routes.Seen.on(listing, network);
        boolean listed = here && listing.n != 0;
        return new Friends.Reach(Friends.Reach.Kind.WINDOW, "Яндекс Диск",
                state(allowed.getAsBoolean(), here, listed, fetched), listed ? listing.ms : -1, here ? listing.at : 0,
                -1, -1);
    }

    /**
     * «Проверить связь»: the first folder's listing and a real download of {@code now.bin} by {@code until}, applied
     * when it changed, else only read through to see it parses. Whether it was checked: not when Yandex may not be used
     * here, there is no {@code now.bin} to try, or the time ran out before its download.
     */
    boolean check(Sync sync, String network, long until) {
        if (!allowed.getAsBoolean()) {
            return false;
        }
        deadline = until;
        budget = Long.MAX_VALUE;
        try {
            String[] file = list(folders().get(0), until, network).get("now.bin");
            if (file == null || left(deadline, SystemClock.elapsedRealtime()) <= 0) {
                return false;
            } else if (sync.stale("now.bin", file[0])) {
                apply(sync, Collections.singletonMap("now.bin", file), "now.bin", () -> false);
            } else {
                Window.read(get(file[1], true, FILE, fileEnd(deadline, SystemClock.elapsedRealtime())), file[0]);
                fetched = 1;
            }
        } catch (IOException | com.fanok.audiobooks.friends.core.TrException e) {
            fetched = listing != null && listing.n != 0 ? 0 : fetched; // listed: its file did not come
            Log.i(TAG, "window check: " + e);
        }
        return true;
    }

    /** The folders: those of the project's list and of INFO that are Yandex Disk public links, then the one built in. */
    private List<String> folders() {
        Set<String> out = new LinkedHashSet<>();
        for (Manifest.Entry e : Manifest.entries(db, Project.key())) {
            if (e.kind == Manifest.WINDOW && Manifest.folder(e.text)) {
                out.add(e.text);
            }
        }
        byte[] doors = db.value("doors");
        for (String d : doors == null ? new String[0] : new String(doors, StandardCharsets.UTF_8).split("\n")) {
            if (d.startsWith("ydisk:") && Manifest.folder(d.substring("ydisk:".length()).trim())) {
                out.add(d.substring("ydisk:".length()).trim());
            }
        }
        out.add(SEED);
        return new ArrayList<>(out);
    }

    /** The folder's files: name → {md5, download link, size or ""}; how it went is kept for the map. */
    private Map<String, String[]> list(String folder, long until, String network) throws IOException {
        String url = API + "?public_key=" + URLEncoder.encode(folder, "UTF-8") + "&limit=100&fields="
                + "_embedded.items.name,_embedded.items.md5,_embedded.items.file,_embedded.items.size";
        long started = SystemClock.elapsedRealtime();
        fetched = Routes.Seen.on(listing, network) ? fetched : -1; // another network: its downloads say nothing here
        boolean listed = false;
        try {
            Map<String, String[]> files = new HashMap<>();
            JSONObject embedded = new JSONObject(new String(get(url, false, LISTING, fileEnd(until, started)),
                    StandardCharsets.UTF_8)).optJSONObject("_embedded");
            JSONArray items = embedded == null ? null : embedded.optJSONArray("items");
            for (int i = 0; items != null && i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                String name = item.optString("name");
                String md5 = item.optString("md5");
                String file = item.optString("file");
                if (!name.isEmpty() && !md5.isEmpty() && !file.isEmpty()) {
                    files.put(name, new String[] {md5.toLowerCase(Locale.ROOT), file, item.optString("size")});
                }
            }
            listed = true;
            return files;
        } catch (JSONException e) {
            throw new IOException("not a folder listing", e);
        } finally {
            listing = new Routes.Seen(network, System.currentTimeMillis(), listed ? 1 : 0,
                    listed ? SystemClock.elapsedRealtime() - started : -1);
        }
    }

    /** Reads file {@code name} when it changed since applied and was not refused at its MD5: what became of it. */
    private Fate apply(Sync sync, Map<String, String[]> files, String name, BooleanSupplier stop) {
        String[] file = files.get(name);
        if (file == null) {
            return Fate.MISSING; // a file missing from the folder is empty
        }
        if (!wanted(file[0], sync.stale(name, file[0]), refused.get(name))) {
            return sync.stale(name, file[0]) ? Fate.FAILED : Fate.UNCHANGED;
        }
        long size = file[2].matches("[0-9]{1,10}") ? Long.parseLong(file[2]) : -1;
        long now = SystemClock.elapsedRealtime();
        if (stop.getAsBoolean() || left(deadline, now) <= 0 || size > budget || size > FILE) {
            if (size > FILE) {
                refuse(name, file[0]);
            }
            return Fate.FAILED; // the next run goes on
        }
        try {
            byte[] bytes = get(file[1], true, (int) Math.min(FILE, budget), fileEnd(deadline, now));
            fetched = 1;
            budget -= bytes.length;
            if (sync.window(name, bytes, file[0])) {
                return Fate.APPLIED;
            }
            if (malformed(bytes, file[0])) {
                refuse(name, file[0]);
            } else {
                Log.i(TAG, "window: " + name + " differs from the listing"); // cut or changed under it: read again
            }
        } catch (TooLarge e) {
            fetched = 1;
            if (e.max >= FILE && size < 0) { // listed within bounds, the body is another version: read again
                refuse(name, file[0]);
            } else {
                budget = 0; // over what is left of a metered run: it stops here
            }
        } catch (IOException e) {
            fetched = 0;
            Log.i(TAG, "window: " + name + ": " + e);
        }
        return Fate.FAILED;
    }

    private void refuse(String name, String md5) {
        Log.i(TAG, "window: " + name + " refused"); // read again once it changes
        refused.put(name, md5);
    }

    /** A file over its bound. */
    private static final class TooLarge extends IOException {
        final int max;

        TooLarge(int max) {
            super("over " + max + " bytes");
            this.max = max;
        }
    }

    /**
     * {@code url} through the ways out in turn, each once more without checking the certificate when only that
     * failed (friends-network.md 14.1: the read is anonymous, and what it carries is signed or checked by its ref);
     * every attempt by {@code until}, and only while Yandex may be used here.
     */
    private byte[] get(String url, boolean download, int max, long until) throws IOException {
        IOException last = new IOException("no way out");
        for (String via : relay.vias()) {
            for (boolean lenient : new boolean[] {false, true}) {
                try {
                    return fetch(relay.client(url, via, lenient), url, download, max, until);
                } catch (TooLarge e) {
                    throw e;
                } catch (IOException e) {
                    last = e;
                    if (lenient || !Routes.certificate(e)) {
                        break;
                    }
                }
            }
        }
        throw last;
    }

    /**
     * One GET by {@code until}; a download follows redirects within Yandex only, a listing none. Before every request
     * the gate is asked again and the time left taken as the request's own.
     */
    private byte[] fetch(OkHttpClient client, String url, boolean download, int max, long until) throws IOException {
        HttpUrl at = HttpUrl.parse(url);
        for (int hop = 0; hop < 5 && at != null; hop++) {
            long ms = left(until, SystemClock.elapsedRealtime());
            if (ms <= 0) {
                throw new IOException("the time is up");
            }
            if (!allowed.getAsBoolean()) {
                throw new IOException("Yandex is not used here");
            }
            if (download && (!at.isHttps() || !yandex(at.host()))) {
                throw new IOException("not a Yandex download: " + at.host());
            }
            OkHttpClient c = client.newBuilder().callTimeout(ms, TimeUnit.MILLISECONDS).build();
            Request request = new Request.Builder().url(at).header("User-Agent", "tropa/1")
                    .header("Accept", download ? "*/*" : "application/json").build();
            try (Response r = c.newCall(request).execute()) {
                if (download && r.isRedirect()) {
                    String to = r.header("Location");
                    at = to == null ? null : at.resolve(to);
                    continue;
                }
                if (r.code() != 200) {
                    throw new IOException("HTTP " + r.code());
                }
                return read(r.body().byteStream(), max);
            }
        }
        throw new IOException("redirected too often, or nowhere");
    }

    private static byte[] read(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
            if (out.size() > max) {
                throw new TooLarge(max);
            }
        }
        return out.toByteArray();
    }
}
