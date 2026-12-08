package com.fanok.audiobooks.friends;

import com.fanok.audiobooks.friends.core.Manifest;
import java.net.URI;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;

/**
 * The ways to the store and how they fared (friends-network.md 5.4, ANDROID.md 7): every address through every way
 * out, the one that last worked on this network first; a failed one rests 30 s · 2^n, at most 30 min, ±20 %; a 429
 * rests them all. Plain Java, so it is tested on the JVM; not thread-safe (the module's thread).
 */
final class Routes {

    /** The node itself, and its Cloudflare door: always tried, before the doors INFO names. */
    static final String RELAY = "https://www.abc-guitars.com/data/relay/t.php";
    static final String DOOR = "https://tropa-sync.pages.dev/";
    static final int DOORS = 8;
    private static final long FIRST_REST_MS = 30_000, LAST_REST_MS = 30 * 60_000;
    /** A route not used for this long on a network is probed. */
    static final long PROBE_MS = 30 * 60_000;
    /** Yandex's own domains: a download may be redirected within them; a door on them is Yandex, gated as it is. */
    static final String[] YANDEX = {"yandex.net", "yandex.ru", "yandex.com", "yandexcloud.net", "yadi.sk"};

    /** An address through a way out: the device's own route ({@code via} "") or the app's proxy (its label). */
    static final class Route {
        final String url;
        final String via;

        Route(String url, String via) {
            this.url = url;
            this.via = via;
        }

        String id() {
            return via.isEmpty() ? url : via + ' ' + url;
        }

        boolean door() {
            return !RELAY.equals(url);
        }

        /** What the profile says it went through. */
        String label() {
            return !via.isEmpty() ? "прокси" : door() ? "дверь" : "узел";
        }
    }

    /**
     * How a way to a store last fared on network {@code net}: when (ms, by the clock its keeper uses), how many
     * answered (1 or 0; for the DHT, its nodes), in how many ms (-1 unknown). The relay's routes, the window's listing
     * and the DHT's lookups keep one each, and the map reads them alike.
     */
    static final class Seen {
        final String net;
        final long at;
        final int n;
        final long ms;

        Seen(String net, long at, int n, long ms) {
            this.net = net;
            this.at = at;
            this.n = n;
            this.ms = ms;
        }

        /** Whether {@code s} is of network {@code net}: another network's says nothing of this one. */
        static boolean on(Seen s, String net) {
            return s != null && s.net.equals(net);
        }

        /** Whether {@code s} is of {@code net} and less than 30 minutes old at {@code now}: no probe there yet. */
        static boolean recent(Seen s, String net, long now) {
            return on(s, net) && now - s.at < PROBE_MS;
        }
    }

    /**
     * Pure: of two ways' marks, what one line of the map says for both (the proxy in use and its spares): an answer
     * over a failure, else the later; null for neither tried.
     */
    static Seen better(Seen a, Seen b) {
        if (a == null || b == null) {
            return a == null ? b : a;
        }
        return (a.n != 0) != (b.n != 0) ? (a.n != 0 ? a : b) : b.at > a.at ? b : a;
    }

    private final Random random;
    /** By network and route: when it last answered (epoch ms), and whether it needed the lenient TLS of 14.1. */
    private final Map<String, Long> answered = new HashMap<>();
    private final Map<String, Boolean> lenient = new HashMap<>();
    /** By route: until when it rests and its failures in a row; until when the store asked all to wait. Rests are on
     *  a monotonic clock (ms), which a changed wall clock cannot stretch. */
    private final Map<String, long[]> rest = new HashMap<>();
    private long pausedUntil;
    /** By network and route, in this process: how the last attempt fared, as it ended (epoch ms). */
    private final Map<String, Seen> seen = new HashMap<>();

    Routes(Random random) {
        this.random = random;
    }

    /** What the database remembers of a route on a network. */
    void remember(String net, String id, long ok, boolean needsLenient) {
        answered.put(net + '|' + id, ok);
        lenient.put(net + '|' + id, needsLenient);
    }

    /**
     * The routes to try on {@code net} at {@code now} (the monotonic clock), in order; empty while the store asked
     * to wait or all rest.
     */
    List<Route> order(List<String> urls, List<String> vias, String net, long now) {
        List<Route> out = new ArrayList<>();
        if (now < pausedUntil) {
            return out;
        }
        for (String via : vias) {
            for (String url : urls) {
                long[] r = rest.get(new Route(url, via).id());
                if (r == null || r[0] <= now) {
                    out.add(new Route(url, via));
                }
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(last(b, net), last(a, net))); // stable: the given order next
        return out;
    }

    private long last(Route r, String net) {
        Long t = answered.get(net + '|' + r.id());
        return t == null ? 0 : t;
    }

    /** {@code r} answered at {@code wall} (epoch ms, kept by the database to order the routes of {@code net}). */
    void answered(Route r, String net, long wall) {
        answered.put(net + '|' + r.id(), wall);
        rest.remove(r.id());
    }

    /** {@code r} failed at {@code now} (the monotonic clock): it rests. */
    void failed(Route r, long now) {
        long[] f = rest.get(r.id());
        f = f == null ? new long[2] : f;
        long ms = Math.min(LAST_REST_MS, FIRST_REST_MS << Math.min(f[1]++, 16));
        f[0] = now + (long) (ms * (0.8 + 0.4 * random.nextDouble()));
        rest.put(r.id(), f);
    }

    /** Whether the store asked every route to wait until after {@code now} (the monotonic clock). */
    boolean paused(long now) {
        return now < pausedUntil;
    }

    /**
     * HTTP 429 through a proxy: the store holds back that proxy's address, not mine, so {@code r} alone rests until
     * {@code until} (the monotonic clock), its count of failures unchanged.
     */
    void rest(Route r, long until) {
        long[] f = rest.get(r.id());
        f = f == null ? new long[2] : f;
        f[0] = Math.max(f[0], until);
        rest.put(r.id(), f);
    }

    /** HTTP 429: the store asks every route to wait. */
    void pause(long until) {
        pausedUntil = Math.max(pausedUntil, until);
    }

    /** Another network, or the user asks: what failed may work now. */
    void networkChanged() {
        rest.clear();
    }

    /** An attempt of {@code r} on {@code net} ended at {@code wall}: answered or not, in {@code ms} (-1 unknown). */
    void seen(Route r, String net, long wall, boolean ok, long ms) {
        seen.put(net + '|' + r.id(), new Seen(net, wall, ok ? 1 : 0, ms));
    }

    /** How {@code r} last fared on {@code net}, in this process or, answered, in one before; null never tried. */
    Seen seen(Route r, String net) {
        Seen s = seen.get(net + '|' + r.id());
        Long ok = answered.get(net + '|' + r.id());
        return s != null ? s : ok != null ? new Seen(net, ok, 1, -1) : null;
    }

    /**
     * Pure: the routes to probe on {@code net} at {@code wall}, each address through each way out not used
     * there for 30 minutes.
     */
    List<Route> probe(List<String> urls, List<String> vias, String net, long wall) {
        List<Route> out = new ArrayList<>();
        for (String via : vias) {
            for (String url : urls) {
                if (!Seen.recent(seen(new Route(url, via), net), net, wall)) {
                    out.add(new Route(url, via));
                }
            }
        }
        return out;
    }

    boolean lenient(Route r, String net) {
        return Boolean.TRUE.equals(lenient.get(net + '|' + r.id()));
    }

    void needsLenient(Route r, String net) {
        lenient.put(net + '|' + r.id(), true);
    }

    /** A door INFO or the project's list may name: https, a host name (no address, no port, no login), nothing else. */
    static boolean door(String s) {
        return Manifest.door(s);
    }

    /**
     * The doors of {@code entries} (the MANIFEST's and INFO's, {@code ydisk:} windows among them) to use:
     * valid, distinct, other than the two built in, at most {@link #DOORS}; one on a Yandex host only where Yandex
     * may be used ({@code yandex}).
     */
    static List<String> doors(List<String> entries, boolean yandex) {
        List<String> out = new ArrayList<>();
        for (String e : entries) {
            if (door(e) && !RELAY.equals(e) && !DOOR.equals(e) && !out.contains(e) && out.size() < DOORS
                    && (yandex || !yandex(URI.create(e).getHost(), true))) {
                out.add(e);
            }
        }
        return out;
    }

    /**
     * Whether {@code host} is Yandex's: under one of its domains, or ({@code bare}) one of them itself; compared in
     * lower case, a trailing dot dropped.
     */
    static boolean yandex(String host, boolean bare) {
        String h = Manifest.host(host);
        for (String domain : YANDEX) {
            if (h.endsWith("." + domain) || bare && h.equals(domain)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether {@code e} is a failed check of the certificate or of the host name, as opposed to a TLS failure of
     * another kind: only that one is retried with the lenient client (friends-network.md 14.1).
     */
    static boolean certificate(Throwable e) {
        if (e instanceof SSLPeerUnverifiedException) {
            return true;
        }
        for (Throwable c = e instanceof SSLHandshakeException ? e.getCause() : null; c != null; c = c.getCause()) {
            if (c instanceof CertificateException || c instanceof CertPathValidatorException) {
                return true;
            }
        }
        return false;
    }
}
