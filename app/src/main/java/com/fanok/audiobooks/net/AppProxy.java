package com.fanok.audiobooks.net;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.fanok.audiobooks.App;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.region.AppRegion;
import com.fanok.audiobooks.region.RegionCheck;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.search.SourceInfo;
import com.fanok.audiobooks.search.Sources;

import io.reactivex.Single;
import io.reactivex.schedulers.Schedulers;

import java.io.IOException;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The "Прокси" setting ({@link #PREF_MODE}): off (the device's network settings), the built-in proxy ("Свой прокси",
 * {@link ProxyConfig}: the build's server until the user sets another), or the automatic mode, where {@link ProxyFinder} supplies a verified public proxy. Installed once as
 * the process-wide {@link ProxySelector}, so every HTTP path (site pages through SiteHttp, audio and downloads through
 * OkHttp, covers) follows the setting without per-request code. The route is chosen per host: a source set to go
 * direct ({@link #PREF_DIRECT}) bypasses the proxy, with its subdomains and {@code SourceParser.hosts()}; any other
 * host (a shared CDN) follows the mode. A source's route is the user's ({@link #PREF_MANUAL}) or else the default of
 * the user's region ({@link #applyRegionDefaults}): direct where the site works, through the proxy where it is blocked.
 * The built-in proxy's login is handed only to its own host:port (a SOCKS handshake through {@link Authenticator}, an
 * HTTP proxy's 407 through {@link #proxyLogin}), never to a public proxy or a site that asks for authentication.
 */
public final class AppProxy {

    /** The settings entry. Older versions stored the on/off switch here as a boolean; {@link #readMode} migrates it. */
    public static final String PREF = "pref_proxy";
    public static final String PREF_MODE = "pref_proxy_mode";
    public static final String MODE_OFF = "off";
    public static final String MODE_BUILTIN = "builtin";
    public static final String MODE_AUTO = "auto";
    /**
     * The sources that bypass the proxy: a set of {@code Provider.prefValue}. Absent or empty, every source takes the
     * proxy (as before the setting existed), and so does a source added later.
     */
    public static final String PREF_DIRECT = "pref_proxy_direct";
    /**
     * The sources whose route the user chose by hand: a set of {@code Provider.prefValue}; the region's defaults
     * ({@link #applyRegionDefaults}) leave them be. Absent (before the region defaults existed), the direct ones count
     * as hand-set: the default was "through the proxy", so a direct source was the user's choice.
     */
    public static final String PREF_MANUAL = "pref_proxy_manual";

    private static volatile String mode = MODE_OFF;
    private static volatile ProxyFinder finder;
    private static volatile Set<String> direct = Collections.emptySet();
    /** Strong reference: SharedPreferences keeps its listeners weakly. */
    private static SharedPreferences.OnSharedPreferenceChangeListener listener;
    /** The platform's selector, which ours defers to for anything it does not route. */
    private static ProxySelector system;
    /** The built-in proxy ("Свой прокси") and its route; the selectors read them on every request. */
    private static volatile ProxyConfig custom = ProxyConfig.builtIn();
    private static volatile List<Proxy> customRoute = Collections.singletonList(custom.toProxy());
    /** A server the "Свой прокси" dialog is checking: it gets its own login for that one request. */
    private static volatile ProxyConfig testing;
    /** The catalog site setting: the automatic proxy must reach the selected site. */
    private static final String PREF_SOURCE = "sorce_books";

    private AppProxy() {
    }

    /** True when the built-in proxy has a server; without one the built-in mode is inert. */
    public static boolean configured() {
        return custom.usable();
    }

    /** The built-in proxy's server ("Свой прокси"). */
    @NonNull
    public static ProxyConfig custom() {
        return custom;
    }

    /** Stores the built-in proxy's server and routes through it from the next connection; null restores the build's. */
    public static void setCustom(@NonNull SharedPreferences prefs, @Nullable ProxyConfig config) {
        if (config == null) {
            ProxyConfig.reset(prefs);
            config = ProxyConfig.builtIn();
        } else {
            config.save(prefs);
        }
        boolean changed = !config.equals(custom);
        custom = config;
        customRoute = Collections.singletonList(config.toProxy());
        if (changed && MODE_BUILTIN.equals(mode)) {
            routeChanged();
        }
    }

    /** {@link #MODE_OFF}, {@link #MODE_BUILTIN} or {@link #MODE_AUTO}. */
    @NonNull
    public static String mode() {
        return mode;
    }

    /** Call once, before the first HTTP client is built (OkHttp captures the default selector at construction). */
    public static void install(@NonNull Context context) {
        if (listener != null) {
            // once per process. The read also keeps the field: R8 removed it while it was only written, and the
            // listener, held by SharedPreferences weakly, went with the first GC (route changes stopped applying)
            return;
        }
        SharedPreferences prefs = prefs(context);
        mode = readMode(prefs);
        direct = readDirect(prefs);
        custom = ProxyConfig.read(prefs);
        customRoute = Collections.singletonList(custom.toProxy());
        finder = ProxyFinder.get(context);
        listener = (p, key) -> {
            if (PREF_MODE.equals(key)) {
                applyMode(readMode(p));
            } else if (PREF_DIRECT.equals(key)) {
                Set<String> before = direct;
                direct = readDirect(p);
                routeChanged(); // a pooled connection keeps the route it was opened with
                ProxyFinder f = finder;
                String selected = selectedSource(p);
                if (MODE_AUTO.equals(mode) && f != null && !java.util.Objects.equals(
                        ProxyFinder.targetOf(selected, before), ProxyFinder.targetOf(selected, direct))) {
                    f.recheckSite(); // the proxy is now compared on another site
                }
            } else if ((PREF_SOURCE.equals(key) || Sources.PREF.equals(key) || Sources.PREF_DISABLED.equals(key))
                    && MODE_AUTO.equals(mode)) {
                // the proxy in use is compared on the new site; a spare it serves instead takes the lead
                ProxyFinder f = finder;
                if (f != null) {
                    f.recheckSite();
                }
            }
        };
        prefs.registerOnSharedPreferenceChangeListener(listener);
        system = ProxySelector.getDefault();
        installSelector();
        Authenticator.setDefault(new ProxyOnlyAuthenticator(AppProxy::loginFor));
        if (MODE_AUTO.equals(mode)) {
            finder.recheckCurrent();
        }
    }

    /**
     * Installs a new instance of our selector. The shared OkHttp client keeps the one it was built with, which reads
     * the same state; site pages (HttpURLConnection) take the current default for each connection, and their pool
     * reuses a connection only for the selector it was opened with, so a new instance after a change of route keeps a
     * page from going out on a pooled connection of the old route.
     */
    private static void installSelector() {
        ProxySelector.setDefault(new Selector(system,
                () -> route(mode, configured(), customRoute, AppProxy::autoProxies), AppProxy::proxied,
                AppProxy::reportTransportFailure));
    }

    /**
     * New requests take another way out (the mode, the direct set, the built-in proxy's server, the automatic proxy in
     * use, the device's network or VPN): idle pooled connections of the old one go, a new selector keeps the pages off
     * them, and the sites' rate limits, which held for the old address, are forgotten.
     */
    public static void routeChanged() {
        newRoute();
        SiteHttp.clearLimits(host -> true);
    }

    /**
     * The automatic proxy in use changed (the finder's switch): as {@link #routeChanged}, but only the rate limits of
     * the hosts that take it are forgotten; a host on the device's route keeps its wait. Another mode: no host's.
     */
    static void autoProxyChanged() {
        newRoute();
        if (MODE_AUTO.equals(mode)) {
            SiteHttp.clearLimits(AppProxy::proxied);
        }
    }

    private static void newRoute() {
        App.evictConnections();
        if (listener != null) { // installed; before that the platform's selector stays
            installSelector();
        }
    }

    /** Stores and applies a mode; the automatic mode starts a search when no proxy is verified yet. */
    public static void setMode(@NonNull Context context, @NonNull String newMode) {
        String value = normalize(newMode);
        if (finder == null) {
            finder = ProxyFinder.get(context);
        }
        prefs(context).edit().putString(PREF_MODE, value).apply();
        applyMode(value);
    }

    private static void applyMode(@NonNull String value) {
        String before = mode;
        mode = value;
        if (!value.equals(before)) {
            routeChanged(); // no pooled connection of the old route (direct or another proxy) carries the next request
        }
        ProxyFinder f = finder;
        if (MODE_AUTO.equals(value) && f != null) {
            f.ensureProxy();
        }
    }

    private static SharedPreferences prefs(@NonNull Context context) {
        return context.getSharedPreferences(context.getPackageName() + "_preferences", Context.MODE_PRIVATE);
    }

    /**
     * The stored mode. Migration: the old boolean switch ({@link #PREF}) on becomes {@link #MODE_BUILTIN} once and the
     * old key is removed. DATA-12: an older version stored that key as a string; such a value means "off". A wrongly
     * typed or unknown mode is "off" as well.
     */
    @NonNull
    static String readMode(@NonNull SharedPreferences prefs) {
        if (prefs.contains(PREF)) {
            boolean on;
            try {
                on = prefs.getBoolean(PREF, false);
            } catch (ClassCastException e) {
                on = false;
            }
            SharedPreferences.Editor editor = prefs.edit().remove(PREF);
            if (on && !prefs.contains(PREF_MODE)) {
                editor.putString(PREF_MODE, MODE_BUILTIN);
            }
            editor.apply();
        }
        try {
            return normalize(prefs.getString(PREF_MODE, MODE_OFF));
        } catch (ClassCastException e) {
            prefs.edit().remove(PREF_MODE).apply();
            return MODE_OFF;
        }
    }

    @Nullable
    private static String selectedSource(@NonNull SharedPreferences prefs) {
        try {
            return prefs.getString(PREF_SOURCE, null);
        } catch (ClassCastException e) {
            return null;
        }
    }

    /** Stores the user's choice whether {@code provider} goes direct, as hand-set; the listener applies it. */
    public static void setDirect(@NonNull SharedPreferences prefs, @NonNull Provider provider, boolean goesDirect) {
        setRoute(prefs, provider, goesDirect, true);
    }

    /**
     * Stores whether {@code provider} goes direct and whether that is hand-set ({@code manual}; not: the region's
     * defaults may move it), in one write, so one change of route; none when both hold already. A route offer's try
     * that failed puts both back this way.
     */
    public static synchronized void setRoute(@NonNull SharedPreferences prefs, @NonNull Provider provider,
            boolean goesDirect, boolean manual) {
        Set<String> now = new HashSet<>(readDirect(prefs)); // nothing stored reads as an immutable empty set
        Set<String> hand = readManual(prefs);
        boolean routed = goesDirect ? now.add(provider.prefValue) : now.remove(provider.prefValue);
        boolean marked = manual ? hand.add(provider.prefValue) : hand.remove(provider.prefValue);
        if (routed || marked || storedManual(prefs) == null) {
            prefs.edit().putStringSet(PREF_DIRECT, now).putStringSet(PREF_MANUAL, hand).apply();
        }
    }

    /** Every source direct, or every source through the proxy, all hand-set: one write, so one change of route. */
    public static synchronized void setAllDirect(@NonNull SharedPreferences prefs, boolean goDirect) {
        Set<String> now = new HashSet<>();
        Set<String> manual = new HashSet<>();
        for (Provider provider : Provider.values()) {
            manual.add(provider.prefValue);
            if (goDirect) {
                now.add(provider.prefValue);
            }
        }
        prefs.edit().putStringSet(PREF_DIRECT, now).putStringSet(PREF_MANUAL, manual).apply();
    }

    /**
     * The routes of the last region found ({@link AppRegion#last}) for the sources the user did not set by hand: direct
     * where the site's facts ({@link SourceInfo#blockedIn}) say it works, through the proxy where it is blocked; a
     * site nobody measured keeps its route. Nothing before a region is known. One write, and only when something
     * changes, so the listener applies the routes once. Any thread.
     */
    public static void applyRegionDefaults(@NonNull Context context) {
        RegionCheck.Result last = AppRegion.last(context);
        if (last == null || last.region == null || last.source == RegionCheck.Source.NONE) {
            return;
        }
        Map<Provider, Boolean> needsProxy = new EnumMap<>(Provider.class);
        for (Provider provider : Provider.values()) {
            SourceInfo info = SourceInfo.of(context, provider);
            needsProxy.put(provider, info == null ? null : info.blockedIn(last.region));
        }
        applyRegionDefaults(prefs(context), needsProxy);
    }

    /**
     * {@link #regionDirect} stored: {@link #PREF_DIRECT} when it changes and, the first time, {@link #PREF_MANUAL}
     * (the migration), in one write; true when it wrote.
     */
    static synchronized boolean applyRegionDefaults(@NonNull SharedPreferences prefs,
            @NonNull Map<Provider, Boolean> needsProxy) {
        Set<String> direct = readDirect(prefs);
        boolean migrate = storedManual(prefs) == null;
        Set<String> manual = readManual(prefs);
        Set<String> next = regionDirect(direct, manual, needsProxy);
        boolean changed = !next.equals(direct);
        if (!changed && !migrate) {
            return false;
        }
        SharedPreferences.Editor editor = prefs.edit();
        if (changed) {
            editor.putStringSet(PREF_DIRECT, next);
        }
        if (migrate) {
            editor.putStringSet(PREF_MANUAL, manual);
        }
        editor.apply();
        return true;
    }

    /**
     * Pure: the direct sources after the region's defaults. A source in {@code manual} keeps its route; any other goes
     * direct when {@code needsProxy} says FALSE, takes the proxy when TRUE, and keeps its route when it says null or
     * nothing (unknown).
     */
    @NonNull
    static Set<String> regionDirect(@NonNull Set<String> direct, @NonNull Set<String> manual,
            @NonNull Map<Provider, Boolean> needsProxy) {
        Set<String> next = new HashSet<>(direct);
        for (Map.Entry<Provider, Boolean> entry : needsProxy.entrySet()) {
            String site = entry.getKey().prefValue;
            Boolean blocked = entry.getValue();
            if (blocked == null || manual.contains(site)) {
                continue;
            }
            if (blocked) {
                next.remove(site);
            } else {
                next.add(site);
            }
        }
        return next;
    }

    /** True when the user set {@code provider} to go direct; otherwise it takes the proxy when the mode has one. */
    public static boolean isDirect(@NonNull Provider provider) {
        return direct.contains(provider.prefValue);
    }

    /**
     * {@code client} for the audio of a book of {@code provider}: a source set to go direct fetches it the device's
     * own way on every host, as its pages. The per-host route would send a CDN that several sites share (archive.org)
     * through the mode's proxy, which may not serve it: the book page loads and the audio fails.
     */
    @NonNull
    public static okhttp3.OkHttpClient mediaClient(@Nullable Provider provider, @NonNull okhttp3.OkHttpClient client) {
        return provider != null && isDirect(provider) ? onDeviceRoute(client, system) : client;
    }

    /**
     * The routes to the app's own servers (its update check), each once, in this order: the mode's route of
     * {@code client}, the built-in proxy when that is not the mode's, the device's own route when the mode takes a proxy.
     * A blocked server can then be reached around the block, and a proxy that fails it can be bypassed.
     */
    @NonNull
    public static List<okhttp3.OkHttpClient> updateRoutes(@NonNull okhttp3.OkHttpClient client) {
        List<okhttp3.OkHttpClient> routes = new java.util.ArrayList<>();
        routes.add(client);
        if (configured() && !MODE_BUILTIN.equals(mode)) {
            routes.add(client.newBuilder().proxy(custom.toProxy()).build());
        }
        if (proxyUsable()) {
            routes.add(onDeviceRoute(client, system));
        }
        return routes;
    }

    /**
     * The device's own route to {@code url} (the selector before ours: what the phone's browser takes). For a site that
     * is no source (fantlab.ru), which no setting sends direct.
     */
    @NonNull
    public static Proxy deviceProxy(@NonNull String url) {
        ProxySelector device = system;
        try {
            List<Proxy> proxies = device == null ? null : device.select(URI.create(url));
            return proxies == null || proxies.isEmpty() ? Proxy.NO_PROXY : proxies.get(0);
        } catch (IllegalArgumentException e) {
            return Proxy.NO_PROXY;
        }
    }

    /**
     * The proxy the mode carries the sources through now, for a client that builds its own route (the friends
     * network): the built-in one, or the automatic mode's verified proxy; null when the mode is off or has none.
     */
    @Nullable
    public static Proxy inUse() {
        ProxyFinder f = finder;
        return MODE_BUILTIN.equals(mode) && configured() ? custom.toProxy()
                : MODE_AUTO.equals(mode) && f != null ? f.currentProxy() : null;
    }

    /**
     * The automatic mode's verified spares after its proxy in use ({@link ProxyFinder#SPARES_IN_ROUTE} at most), for a
     * client that builds its own route (the friends network) and tries them after {@link #inUse}; never starts a
     * search and never moves the proxy in use. Empty in another mode (a user's own proxy is never replaced).
     */
    @NonNull
    public static List<Proxy> spares() {
        ProxyFinder f = finder;
        List<Proxy> route = MODE_AUTO.equals(mode) && f != null ? f.proxiesNow() : Collections.<Proxy>emptyList();
        return route.size() < 2 ? Collections.<Proxy>emptyList() : route.subList(1, route.size());
    }

    /** {@code client} on the device's own route for every host ({@link #deviceProxy}). */
    @NonNull
    public static okhttp3.OkHttpClient deviceClient(@NonNull okhttp3.OkHttpClient client) {
        return onDeviceRoute(client, system);
    }

    /** {@code client} with the device's own route ({@code device}, the selector before ours) for every host. */
    @NonNull
    static okhttp3.OkHttpClient onDeviceRoute(@NonNull okhttp3.OkHttpClient client, @Nullable ProxySelector device) {
        // no proxies of ours to race here: IPv4 is tried beside a black-holed IPv6 at once (some carriers and VPNs)
        return device != null ? client.newBuilder().proxySelector(device).fastFallback(true).build()
                : client.newBuilder().proxy(Proxy.NO_PROXY).fastFallback(true).build();
    }

    /**
     * True when the mode's proxy can carry a request now: the built-in proxy of a build that has it, or a verified
     * public proxy in the automatic mode. Otherwise "through the proxy" is in fact direct.
     */
    public static boolean proxyUsable() {
        switch (mode) {
            case MODE_BUILTIN:
                return configured();
            case MODE_AUTO:
                return !autoProxies().isEmpty();
            default:
                return false;
        }
    }

    /**
     * The sources whose route the user set by hand: the stored {@link #PREF_MANUAL} set or, before it is stored (or
     * when it is wrongly typed), the direct ones.
     */
    @NonNull
    public static Set<String> readManual(@NonNull SharedPreferences prefs) {
        Set<String> stored = storedManual(prefs);
        return new HashSet<>(stored == null ? readDirect(prefs) : stored);
    }

    /** The stored {@link #PREF_MANUAL} set as it is; null when absent or wrongly typed. */
    @Nullable
    private static Set<String> storedManual(@NonNull SharedPreferences prefs) {
        try {
            return prefs.getStringSet(PREF_MANUAL, null);
        } catch (ClassCastException e) {
            return null;
        }
    }

    /** The stored {@link #PREF_DIRECT} set; a wrongly typed value means none. */
    @NonNull
    public static Set<String> readDirect(@NonNull SharedPreferences prefs) {
        try {
            Set<String> stored = prefs.getStringSet(PREF_DIRECT, null);
            return stored == null ? Collections.<String>emptySet() : new HashSet<>(stored);
        } catch (ClassCastException e) {
            return Collections.emptySet();
        }
    }

    /** True when requests to {@code host} take the proxy route of the mode: any host but one of a direct source's. */
    public static boolean proxied(@Nullable String host) {
        return isProxied(Provider.ofNetworkHost(host), direct);
    }

    /** Pure: an unknown host (null provider) follows the mode; a known one unless its source is in {@code direct}. */
    static boolean isProxied(@Nullable Provider provider, @NonNull Set<String> direct) {
        return provider == null || !direct.contains(provider.prefValue);
    }

    @NonNull
    static String normalize(@Nullable String value) {
        if (MODE_BUILTIN.equals(value) || MODE_AUTO.equals(value)) {
            return value;
        }
        return MODE_OFF;
    }

    /**
     * The proxies for web traffic in {@code mode}, tried in order; empty for the system's choice. The automatic mode
     * offers the proxy in use and its spares, so a client fails over to a spare within the same call.
     */
    @NonNull
    static List<Proxy> route(@NonNull String mode, boolean configured, @NonNull List<Proxy> builtin,
            @NonNull Supplier<List<Proxy>> auto) {
        switch (mode) {
            case MODE_BUILTIN:
                return configured ? builtin : Collections.emptyList();
            case MODE_AUTO:
                List<Proxy> proxies = auto.get();
                return proxies != null ? proxies : Collections.emptyList();
            default:
                return Collections.emptyList();
        }
    }

    @NonNull
    private static List<Proxy> autoProxies() {
        ProxyFinder f = finder;
        return f != null ? f.proxiesForRequest() : Collections.emptyList();
    }

    /**
     * A connection through {@code address} failed (the selector's report), or a call through it failed after it
     * connected (from the shared client's event listener or {@link SiteHttp}: a read timeout, a reset, a cut body;
     * never a site's HTTP answer). A hint the finder confirms by control checks before it moves on; only the proxy in
     * use counts. Never throws.
     */
    public static void reportTransportFailure(@Nullable SocketAddress address, @Nullable IOException failure) {
        try {
            ProxyFinder f = finder;
            if (MODE_AUTO.equals(mode) && f != null) {
                f.reportFailure(address);
            }
        } catch (RuntimeException ignored) {
            // a hint must never break the request that gave it
        }
    }

    /**
     * The address of the automatic proxy in use when a request to {@code host} goes through it, taken before the
     * request for {@link #reportTransportFailure}; null in another mode, for a direct host, or without a verified proxy.
     */
    @Nullable
    static SocketAddress autoProxyFor(@Nullable String host) {
        ProxyFinder f = finder;
        Proxy proxy = MODE_AUTO.equals(mode) && f != null && proxied(host) ? f.currentProxy() : null;
        return proxy != null ? proxy.address() : null;
    }

    /**
     * From the shared client's event listener: a call that was not cancelled could not connect through {@code address}
     * (a refused tunnel or handshake reaches only this). Like a selector report, a hint the finder confirms by control
     * checks before it moves on; the same failure reported by both queues one confirmation.
     */
    public static void reportConnectFailure(@Nullable SocketAddress address, @Nullable IOException failure) {
        ProxyFinder f = finder;
        if (MODE_AUTO.equals(mode) && f != null) {
            f.reportFailure(address, true);
        }
    }

    /**
     * From {@link SiteHttp}: the site at {@code host} refused a request (403, 429). In the automatic mode, when that
     * request went through the proxy, the finder compares the proxy in use with a spare on that site's home page and
     * puts the spare first when only it passes. Never throws.
     */
    public static void reportSuspect(@Nullable String host) {
        try {
            ProxyFinder f = finder;
            if (MODE_AUTO.equals(mode) && f != null && proxied(host)) {
                f.reportSuspect(host);
            }
        } catch (RuntimeException ignored) {
            // a hint must never break the request that gave it
        }
    }

    static Proxy proxy() {
        return custom.toProxy();
    }

    /** The login for the proxy at {@code host}:{@code port}: the built-in one's, or the server being checked; else none. */
    @Nullable
    static PasswordAuthentication loginFor(@Nullable String host, int port) {
        // the server being checked first: the typed login, not a saved one of the same host:port
        for (ProxyConfig config : new ProxyConfig[]{testing, custom}) {
            if (config != null && !config.user.isEmpty() && config.isAt(host, port)) {
                return new PasswordAuthentication(config.user, config.password.toCharArray());
            }
        }
        return null;
    }

    /**
     * OkHttp's answer to an HTTP proxy's 407 (the CONNECT of an https site too): the login, once, and only to the
     * built-in proxy or the server being checked. SOCKS logins go through the {@link Authenticator} instead.
     */
    @Nullable
    public static okhttp3.Request proxyLogin(@Nullable okhttp3.Route route, @NonNull okhttp3.Response response) {
        InetSocketAddress at = proxyOf(route);
        return at == null ? null : withLogin(response, loginFor(at.getHostString(), at.getPort()));
    }

    @Nullable
    private static InetSocketAddress proxyOf(@Nullable okhttp3.Route route) {
        SocketAddress address = route == null ? null : route.proxy().address();
        return address instanceof InetSocketAddress ? (InetSocketAddress) address : null;
    }

    @Nullable
    private static okhttp3.Request withLogin(@NonNull okhttp3.Response response, @Nullable PasswordAuthentication login) {
        if (login == null || response.request().header("Proxy-Authorization") != null) {
            return null; // none, or refused once: asking again would loop
        }
        return response.request().newBuilder()
                .header("Proxy-Authorization",
                        okhttp3.Credentials.basic(login.getUserName(), new String(login.getPassword())))
                .build();
    }

    /**
     * A network interceptor for every client: a proxy login stays only on a plain-http request that goes to an HTTP
     * proxy itself. OkHttp keeps the header on a redirect, which would carry it inside the TLS of an https site (its
     * CONNECT is authenticated apart) or to a direct route.
     */
    @NonNull
    public static okhttp3.Response keepProxyLoginToProxy(@NonNull okhttp3.Interceptor.Chain chain) throws IOException {
        okhttp3.Request request = chain.request();
        if (request.header("Proxy-Authorization") == null) {
            return chain.proceed(request);
        }
        okhttp3.Connection connection = chain.connection();
        boolean toProxy = connection != null && !request.isHttps()
                && connection.route().proxy().type() == Proxy.Type.HTTP;
        return chain.proceed(toProxy ? request : request.newBuilder().removeHeader("Proxy-Authorization").build());
    }

    /** What the "Свой прокси" dialog's check found: the site's HTTP code (0 when none came) and the time taken. */
    public static final class Check {
        public final int code;
        public final long millis;
        @Nullable
        public final IOException failure;

        Check(int code, long millis, @Nullable IOException failure) {
            this.code = code;
            this.millis = millis;
            this.failure = failure;
        }
    }

    /**
     * One request to {@code url} through {@code config} alone (not the saved setting, not the selector), with its
     * login; on an io thread, cancelled with the subscription.
     */
    @NonNull
    public static Single<Check> check(@NonNull ProxyConfig config, @NonNull String url) {
        return Single.<Check>create(emitter -> {
            PasswordAuthentication login = config.user.isEmpty() ? null
                    : new PasswordAuthentication(config.user, config.password.toCharArray());
            okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
                    .proxy(config.toProxy())
                    .proxyAuthenticator((route, response) -> withLogin(response, login)) // the typed login only
                    .addNetworkInterceptor(AppProxy::keepProxyLoginToProxy)
                    .retryOnConnectionFailure(false)
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .callTimeout(20, TimeUnit.SECONDS)
                    .build();
            okhttp3.Call call = client.newCall(new okhttp3.Request.Builder().url(url)
                    .header("User-Agent", Consts.USER_AGENT).build());
            emitter.setCancellable(call::cancel);
            testing = config;
            long start = System.nanoTime();
            try (okhttp3.Response response = call.execute()) {
                emitter.onSuccess(new Check(response.code(), (System.nanoTime() - start) / 1_000_000, null));
            } catch (IOException e) {
                emitter.onSuccess(new Check(0, (System.nanoTime() - start) / 1_000_000, e));
            } finally {
                if (testing == config) {
                    testing = null;
                }
                client.dispatcher().executorService().shutdown();
                client.connectionPool().evictAll();
            }
        }).subscribeOn(Schedulers.io());
    }

    /**
     * Routes web traffic to a host {@code proxied} accepts through the proxies {@code route} names, in order, then the
     * system selector's route; without any, or for another host, defers to the system selector. A failed connection
     * is reported to {@code failed} (never thrown back into the client) and passed on to the system selector.
     */
    static final class Selector extends ProxySelector {
        private final ProxySelector fallback;
        private final Supplier<List<Proxy>> route;
        private final Predicate<String> proxied;
        private final BiConsumer<SocketAddress, IOException> failed;

        Selector(@Nullable ProxySelector fallback, @NonNull Supplier<List<Proxy>> route,
                @NonNull BiConsumer<SocketAddress, IOException> failed) {
            this(fallback, route, host -> true, failed);
        }

        Selector(@Nullable ProxySelector fallback, @NonNull Supplier<List<Proxy>> route,
                @NonNull Predicate<String> proxied, @NonNull BiConsumer<SocketAddress, IOException> failed) {
            this.fallback = fallback;
            this.route = route;
            this.proxied = proxied;
            this.failed = failed;
        }

        @Override
        public List<Proxy> select(URI uri) {
            String scheme = uri == null ? null : uri.getScheme();
            boolean web = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) || "socket".equalsIgnoreCase(scheme);
            if (web && proxied.test(hostOf(uri))) {
                List<Proxy> proxies = route.get();
                if (proxies != null && !proxies.isEmpty()) {
                    // the device's own route last, reached only when every proxy failed to connect: a dead proxy must
                    // not cut off a site that answers directly (access first; the platform's page stack does the same)
                    List<Proxy> all = new java.util.ArrayList<>(proxies);
                    all.addAll(fallback != null ? fallback.select(uri) : Collections.singletonList(Proxy.NO_PROXY));
                    return all;
                }
            }
            return fallback != null ? fallback.select(uri) : Collections.singletonList(Proxy.NO_PROXY);
        }

        /** The host of {@code uri}, lower case and without {@code www.}; null when it has none. */
        @Nullable
        private static String hostOf(@NonNull URI uri) {
            String host = uri.getHost();
            if (host == null) {
                return null;
            }
            host = host.toLowerCase(java.util.Locale.ROOT);
            return host.startsWith("www.") ? host.substring(4) : host;
        }

        @Override
        public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
            try {
                failed.accept(sa, ioe);
            } catch (RuntimeException ignored) {
                // a report must never break the client's own error handling
            }
            if (fallback != null) {
                fallback.connectFailed(uri, sa, ioe);
            }
        }
    }

    /** Answers only the proxy's own challenge (SEC-03: the old global authenticator answered every challenger). */
    static final class ProxyOnlyAuthenticator extends Authenticator {
        private final BiFunction<String, Integer, PasswordAuthentication> login;

        ProxyOnlyAuthenticator(@NonNull BiFunction<String, Integer, PasswordAuthentication> login) {
            this.login = login;
        }

        ProxyOnlyAuthenticator(String host, int port, String user, String password) {
            this((h, p) -> user.isEmpty() || !host.equalsIgnoreCase(h) || p != port ? null
                    : new PasswordAuthentication(user, password.toCharArray()));
        }

        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
            return login.apply(getRequestingHost(), getRequestingPort());
        }
    }
}
