package com.fanok.audiobooks.friends;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import androidx.annotation.NonNull;
import com.fanok.audiobooks.friends.core.Manifest;
import com.fanok.audiobooks.friends.core.Sync;
import com.fanok.audiobooks.friends.core.TrException;
import com.fanok.audiobooks.friends.core.Wire;
import com.fanok.audiobooks.net.AppProxy;
import com.fanok.audiobooks.net.ProxyConfig;
import com.fanok.audiobooks.region.AppRegion;
import com.fanok.audiobooks.region.Region;
import com.fanok.audiobooks.region.RegionCheck;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.ConnectionPool;
import okhttp3.CookieJar;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * The store "node" over HTTPS (friends-network.md 5.4, 14.1; ANDROID.md 5, 7): the node and its doors, each straight
 * and, when the user set one up, through the app's own proxy; the route that last worked on this network first, the
 * next one started when the current has not answered in 3 s, the first well-formed TR/1 answer wins. Its own OkHttp
 * clients: HTTP/1.1, no redirects, no retries, no cookies, {@code User-Agent: tropa/1} and no browser headers. The
 * module's thread only.
 */
final class Relay implements Sync.Transport {

    private static final String TAG = "Friends";
    private static final MediaType BINARY = MediaType.get("application/octet-stream");
    private static final long HEAD_START_MS = 3_000, RACE_MS = 30_000;
    private static final String DOORS = "doors";

    private final Db db;
    private final Context app;
    /** Whether Yandex may be used here, asked whenever a door on a Yandex host is about to be. */
    private final BooleanSupplier yandex;
    private final Routes routes = new Routes(new SecureRandom());
    private final OkHttpClient base = new OkHttpClient.Builder()
            .protocols(Collections.singletonList(Protocol.HTTP_1_1))
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build();
    /** By way out, fresh connections and lenient TLS; dropped, with their connections, when the proxy changes. */
    private final Map<String, OkHttpClient> clients = new HashMap<>();
    /** The app's proxy the clients were built for, null when none is used, and that with the built-in one's login. */
    private Proxy proxy;
    private List<Object> proxyKey;
    /** The ways out through a proxy by label ({@link #proxied}): that proxy, then the automatic mode's spares. */
    private Map<String, Proxy> proxies = Collections.emptyMap();
    private String net = "";
    /** What the last answer came through ("узел", "дверь", "прокси"); calls made, for pacing; the check's end. */
    String label;
    int calls;
    private long deadline = Long.MAX_VALUE;

    Relay(Context app, Db db, BooleanSupplier yandex) {
        this.app = app;
        this.db = db;
        this.yandex = yandex;
        db.routes(routes);
    }

    /** The network calls go out on now; another one lets resting routes try again. */
    void network(String key) {
        if (!key.equals(net)) {
            net = key;
            routes.networkChanged();
        }
    }

    /** The user asked: every route may try again. */
    void retryAll() {
        routes.networkChanged();
    }

    /** INFO: the node's numbers, and the doors it names, kept for the next calls. */
    Wire.Info info() throws IOException {
        try {
            Wire.Info info = Wire.parseInfo(call(Wire.info()));
            db.value(DOORS, TextUtils.join("\n", info.doors).getBytes(StandardCharsets.UTF_8));
            return info;
        } catch (TrException e) {
            throw new IOException(e);
        }
    }

    /** An end no call may pass (elapsedRealtime; MAX_VALUE: none): «Проверить связь»'s one deadline. */
    void until(long end) {
        deadline = end;
    }

    @Override
    public byte[] call(byte[] request) throws IOException {
        calls++;
        if (SystemClock.elapsedRealtime() >= deadline) {
            throw new IOException("the check's time is up");
        }
        List<Routes.Route> order = routes.order(urls(), vias(), net, SystemClock.elapsedRealtime());
        if (order.isEmpty()) {
            throw new IOException("every route rests");
        }
        return race(order, request);
    }

    /**
     * The addresses of the store: the node and its door, built in and never dropped, then the doors of the project's
     * signed list (MANIFEST) and of INFO; one on a Yandex host only where Yandex may be used, asked now.
     */
    List<String> urls() {
        List<String> entries = new ArrayList<>();
        for (Manifest.Entry e : Manifest.entries(db, Project.key())) {
            if (e.kind == Manifest.DOOR) {
                entries.add(e.text);
            }
        }
        byte[] doors = db.value(DOORS);
        if (doors != null) {
            entries.addAll(Arrays.asList(new String(doors, StandardCharsets.UTF_8).split("\n")));
        }
        List<String> urls = new ArrayList<>(Arrays.asList(Routes.RELAY, Routes.DOOR));
        urls.addAll(Routes.doors(entries, yandex.getAsBoolean()));
        return urls;
    }

    /**
     * Probes: every route not used on this network for 30 minutes ({@code all}: every route, «Проверить
     * связь») gets one INFO, all at once, until {@code until} (the monotonic clock). What each did goes into the map
     * only, never into a route's rest or the order a round tries them in; one still silent at the end was not seen to
     * fail, and is left out. While the store asks all to wait (429) none is called. Whether it ran.
     */
    boolean probe(long until, boolean all) {
        List<String> vias = vias();
        vias = all ? vias : vias.subList(0, Math.min(2, vias.size())); // the spares: by the button or a round's need
        List<Routes.Route> stale = routes.probe(urls(), vias, net, all ? Long.MAX_VALUE : System.currentTimeMillis());
        long now = SystemClock.elapsedRealtime();
        if (until <= now || routes.paused(now)) {
            return false; // not checked: the time is up, or the store asks all to wait
        } else if (stale.isEmpty()) {
            return true;
        }
        byte[] request = Wire.info();
        BlockingQueue<Outcome> outcomes = new LinkedBlockingQueue<>();
        List<Call> calls = new ArrayList<>();
        Map<String, Routes.Route> silent = new HashMap<>();
        try {
            for (Routes.Route r : stale) {
                start(r, false, request, outcomes, calls, silent);
            }
            for (long left; !silent.isEmpty() && (left = until - SystemClock.elapsedRealtime()) > 0; ) {
                Outcome o = outcomes.poll(left, TimeUnit.MILLISECONDS);
                if (o == null) {
                    break;
                } else if (o.retry) {
                    start(o.route, true, request, outcomes, calls, silent);
                } else {
                    silent.remove(o.route.id());
                    routes.seen(o.route, net, System.currentTimeMillis(), o.answer != null, o.ms);
                    if (o.answer == null) {
                        Log.i(TAG, "probe " + o.route.label() + " " + java.net.URI.create(o.route.url).getHost() + ": "
                                + o.error); // why a line of the map says "нет ответа"
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            for (Call c : calls) {
                c.cancel();
            }
        }
        return true;
    }

    /**
     * The reachability map's routes on this network: every address straight and through the proxy, as it last fared;
     * the proxy in use and the automatic mode's spares make one line ({@link Routes#better}).
     */
    List<Friends.Reach> reach() {
        List<Friends.Reach> out = new ArrayList<>();
        List<String> vias = vias();
        for (int way = 0; way < Math.min(2, vias.size()); way++) {
            for (String url : urls()) {
                Routes.Seen s = null;
                for (String via : way == 0 ? vias.subList(0, 1) : vias.subList(1, vias.size())) {
                    s = Routes.better(s, routes.seen(new Routes.Route(url, via), net));
                }
                String name = Routes.RELAY.equals(url) ? "Узел" : Routes.DOOR.equals(url) ? "Дверь"
                        : java.net.URI.create(url).getHost();
                out.add(new Friends.Reach(Friends.Reach.Kind.STORE, way == 0 ? name : name + " через прокси",
                        s == null ? Friends.Reach.State.NOT_TRIED : s.n != 0 ? Friends.Reach.State.OK
                                : Friends.Reach.State.FAILED, s == null ? -1 : s.ms, s == null ? 0 : s.at, -1, -1));
            }
        }
        return out;
    }

    private void succeeded(Outcome o) {
        long wall = System.currentTimeMillis();
        routes.answered(o.route, net, wall);
        routes.seen(o.route, net, wall, true, o.ms);
        if (o.lenient && !routes.lenient(o.route, net)) {
            routes.needsLenient(o.route, net);
        }
        db.route(net, o.route.id(), wall, routes.lenient(o.route, net));
    }

    private void failed(Routes.Route route, long ms) {
        routes.failed(route, SystemClock.elapsedRealtime());
        routes.seen(route, net, System.currentTimeMillis(), false, ms);
    }

    /**
     * The ways out now: the device's own ("") and, while the app takes its sources through a proxy, that proxy (its
     * label): the built-in one, or the automatic mode's verified one, the proxy the user sees working; in the
     * automatic mode its verified spares after it ({@link AppProxy#spares}), tried last, never moving the app's own.
     * The route that answers is remembered as any other, so the next call starts with it.
     */
    List<String> vias() {
        List<String> vias = new ArrayList<>(Collections.singletonList(""));
        Proxy now = AppProxy.inUse();
        List<Object> key = now == null ? null : Arrays.asList(now, AppProxy.custom());
        if (!java.util.Objects.equals(key, proxyKey)) { // another proxy, or the built-in one's login changed
            proxy = now;
            proxyKey = key;
            for (OkHttpClient c : clients.values()) {
                c.connectionPool().evictAll(); // a pooled connection keeps the proxy it was opened through
            }
            clients.clear();
        }
        proxies = proxied(proxy, proxy == null ? Collections.<Proxy>emptyList() : AppProxy.spares());
        vias.addAll(proxies.keySet());
        return vias;
    }

    /** Pure: the ways out through a proxy by label, in order: {@code now}, then the spares of other addresses. */
    static Map<String, Proxy> proxied(Proxy now, List<Proxy> spares) {
        Map<String, Proxy> out = new LinkedHashMap<>();
        if (now != null) {
            out.put(label(now), now);
            for (Proxy p : spares) {
                out.putIfAbsent(label(p), p);
            }
        }
        return out;
    }

    /** {@code type://host:port}, as {@link ProxyConfig#label}: the built-in proxy's routes keep their stored ids. */
    static String label(Proxy proxy) {
        InetSocketAddress at = (InetSocketAddress) proxy.address();
        return (proxy.type() == Proxy.Type.HTTP ? ProxyConfig.TYPE_HTTP : ProxyConfig.TYPE_SOCKS) + "://"
                + at.getHostString() + ":" + at.getPort();
    }

    /** The client this module reads {@code url} with on the way out {@code via} (one of {@link #vias}). */
    OkHttpClient client(String url, String via, boolean lenient) {
        return client(new Routes.Route(url, via), lenient);
    }

    /** An attempt's end: the answer, or why there is none. */
    private static final class Outcome {
        final Routes.Route route;
        final boolean lenient;
        final byte[] answer;
        final IOException error;
        /** Seconds the store asked to wait (429), 0 otherwise. */
        final long wait;
        /** The certificate or host name did not check out: worth one more try with the lenient client. */
        final boolean retry;
        /** How long the attempt took (ms). */
        final long ms;

        Outcome(Routes.Route route, boolean lenient, byte[] answer, IOException error, long wait, boolean retry,
                long started) {
            this.route = route;
            this.lenient = lenient;
            this.answer = answer;
            this.error = error;
            this.wait = wait;
            this.retry = retry;
            ms = SystemClock.elapsedRealtime() - started;
        }
    }

    /**
     * The race (times on the monotonic clock): the first route, then the next whenever the field has been silent
     * for 3 s or one failed; the first good answer wins. At the end of 30 s the routes still silent count as failed,
     * so the next call starts with those not tried yet.
     */
    private byte[] race(List<Routes.Route> order, byte[] request) throws IOException {
        BlockingQueue<Outcome> outcomes = new LinkedBlockingQueue<>();
        List<Call> calls = new ArrayList<>();
        Map<String, Routes.Route> silent = new HashMap<>();
        IOException last = new IOException("no route answered");
        long end = Math.min(deadline, SystemClock.elapsedRealtime() + RACE_MS);
        int next = 0;
        try {
            start(order.get(next++), false, request, outcomes, calls, silent);
            for (long left; !silent.isEmpty() && (left = end - SystemClock.elapsedRealtime()) > 0; ) {
                Outcome o = outcomes.poll(next < order.size() ? Math.min(HEAD_START_MS, left) : left,
                        TimeUnit.MILLISECONDS);
                long now = SystemClock.elapsedRealtime();
                if (o == null || o.answer == null && !o.retry) {
                    if (o != null) {
                        silent.remove(o.route.id());
                        last = o.error;
                        if (o.wait > 0 && o.route.via.isEmpty()) {
                            routes.pause(now + o.wait * 1000); // the store, not this route, asks to wait
                            throw o.error;
                        } else if (o.wait > 0) { // through a proxy: only its address, shared with others, is held
                            routes.rest(o.route, now + o.wait * 1000);
                            routes.seen(o.route, net, System.currentTimeMillis(), false, o.ms);
                        } else {
                            failed(o.route, o.ms);
                        }
                    }
                    if (next < order.size()) { // silent for 3 s, or failed: the next one goes
                        start(order.get(next++), false, request, outcomes, calls, silent);
                    }
                } else if (o.retry) {
                    start(o.route, true, request, outcomes, calls, silent); // 14.1: the same route, once
                } else {
                    succeeded(o);
                    label = o.route.label();
                    return o.answer;
                }
            }
            for (Routes.Route r : silent.values()) {
                failed(r, -1); // no answer in time is a failure too
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted");
        } finally {
            for (Call c : calls) {
                c.cancel(); // the race is over: the others lose
            }
        }
        throw last;
    }

    private void start(Routes.Route route, boolean retry, byte[] request, BlockingQueue<Outcome> outcomes,
            List<Call> calls, Map<String, Routes.Route> silent) {
        silent.put(route.id(), route);
        long started = SystemClock.elapsedRealtime();
        boolean lenient = retry || routes.lenient(route, net);
        Call call = client(route, lenient).newCall(request(route.url, request));
        calls.add(call);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call c, @NonNull IOException e) {
                outcomes.add(new Outcome(route, lenient, null, e, 0, !lenient && Routes.certificate(e), started));
            }

            @Override
            public void onResponse(@NonNull Call c, @NonNull Response response) {
                try (Response r = response) {
                    if (r.code() == 429) {
                        outcomes.add(new Outcome(route, lenient, null, new IOException("HTTP 429"),
                                retryAfter(r.header("Retry-After")), false, started));
                    } else if (r.code() != 200) {
                        outcomes.add(new Outcome(route, lenient, null, new IOException("HTTP " + r.code()), 0, false,
                                started));
                    } else {
                        byte[] answer = read(r.body().byteStream());
                        Wire.check(request, answer); // a portal's page with status 200 is no answer
                        outcomes.add(new Outcome(route, lenient, answer, null, 0, false, started));
                    }
                } catch (IOException e) {
                    outcomes.add(new Outcome(route, lenient, null, e, 0, false, started));
                } catch (TrException | RuntimeException e) {
                    outcomes.add(new Outcome(route, lenient, null, new IOException(e), 0, false, started));
                }
            }
        });
    }

    /**
     * A TR/1 request to {@code url}: {@code User-Agent: tropa/1}, and {@code Accept-Encoding: identity}: the bodies are
     * binary and compact already, and a host's gzip drops the length its early answer relies on. Set by hand, it also
     * keeps OkHttp from asking for gzip itself.
     */
    static Request request(String url, byte[] body) {
        return new Request.Builder().url(url).header("User-Agent", "tropa/1").header("Accept-Encoding", "identity")
                .post(RequestBody.create(body, BINARY)).build();
    }

    private static long retryAfter(String header) {
        try {
            return Math.max(1, Math.min(3600, Long.parseLong(header == null ? "" : header.trim())));
        } catch (NumberFormatException e) {
            return 120; // what the node sends
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
            if (out.size() > Wire.MAX_ANSWER) {
                throw new IOException("answer too large");
            }
        }
        return out.toByteArray();
    }

    /**
     * The client of a route: the device's own way ({@link AppProxy#deviceClient}, never the app's selector) or the
     * app's proxy (the built-in one with its login, or the automatic mode's or one of its spares, without; never the
     * selector, so a failure here never moves the proxy the books play through); for Russia and an unknown region a
     * new connection for every request to a door.
     */
    private OkHttpClient client(Routes.Route route, boolean lenient) {
        RegionCheck.Result region = AppRegion.last(app);
        boolean fresh = route.door() && (region == null || region.source == RegionCheck.Source.NONE
                || region.region == Region.RUSSIA); // Russia, or not known
        String key = route.via + '|' + fresh + '|' + lenient;
        OkHttpClient client = clients.get(key);
        if (client == null) {
            OkHttpClient.Builder b = route.via.isEmpty() ? AppProxy.deviceClient(base).newBuilder()
                    : base.newBuilder().proxy(proxies.getOrDefault(route.via, proxy))
                            .proxyAuthenticator(AppProxy::proxyLogin)
                            .addNetworkInterceptor(AppProxy::keepProxyLoginToProxy);
            if (fresh) {
                b.connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS));
            }
            if (lenient) {
                lenient(b);
            }
            client = b.build();
            clients.put(key, client);
        }
        return client;
    }

    /**
     * friends-network.md 14.1, the owner's decision: when a route fails only because its certificate or host name
     * does not check out (a wrong clock, an intercepting proxy, old roots), it is tried again accepting any. Only
     * here, only for this anonymous exchange: every object is signed and every card checked by its ref, so the
     * contents cannot be forged without TLS either. Nothing else in the app uses this.
     */
    private static void lenient(OkHttpClient.Builder b) {
        try {
            X509TrustManager any = new AnyCertificate();
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(null, new TrustManager[] {any}, null);
            b.sslSocketFactory(tls.getSocketFactory(), any).hostnameVerifier(new AnyHost());
        } catch (GeneralSecurityException e) {
            Log.w(TAG, "no lenient TLS", e);
        }
    }

    @SuppressLint("CustomX509TrustManager") // friends-network.md 14.1, see lenient
    private static final class AnyCertificate implements X509TrustManager {

        @SuppressLint("TrustAllX509TrustManager")
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @SuppressLint("TrustAllX509TrustManager")
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }

    private static final class AnyHost implements HostnameVerifier {

        @SuppressLint("BadHostnameVerifier") // friends-network.md 14.1, see lenient
        @Override
        public boolean verify(String hostname, SSLSession session) {
            return true;
        }
    }
}
