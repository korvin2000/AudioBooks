package com.fanok.audiobooks.net;

import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.CookesExeption;
import com.fanok.audiobooks.Url;
import com.fanok.audiobooks.search.Provider;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import org.jsoup.Connection;
import org.jsoup.HttpStatusException;
import org.jsoup.Jsoup;
import org.jsoup.UnsupportedMimeTypeException;
import org.jsoup.nodes.Document;

import okhttp3.HttpUrl;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.Proxy;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * The one way to fetch a provider page: shared defaults (user agent, referrer, timeout, bounded body),
 * a per-host cookie jar, platform TLS validation, and classification of challenge/error pages.
 * Challenge pages (Cloudflare, DDoS-Guard, a site's own human check) raise {@link CookesExeption}; 429 raises {@link RateLimitedException}, and a
 * host that said when to come back ({@code Retry-After}) is not asked again before then; other HTTP errors raise
 * {@link HttpStatusException}; parsers therefore never see an error page as content.
 */
public final class SiteHttp {

    public static final int TIMEOUT_MS = 20_000;
    static final int MAX_REDIRECTS = 5;
    public static final int MAX_BODY_BYTES = 4 * 1024 * 1024;
    private static final String REFERRER = "https://www.google.com/";
    /**
     * The page a site sends a visitor to for its own "are you human" check (slushat-knigi.com: a button to press once a
     * day, answered with a cookie). Known by its path: it answers 200 and its title follows the language.
     */
    private static final String HUMAN_CHECK = "/__bgate";
    private static final Map<String, Map<String, String>> JAR = new ConcurrentHashMap<>();
    /** Hosts that answered 429 with a {@code Retry-After}: until when (epoch millis) they are not asked. */
    private static final Map<String, Long> LIMITED_UNTIL = new ConcurrentHashMap<>();
    /** Set while this thread asks for something optional ({@link #optional}). */
    private static final ThreadLocal<Boolean> OPTIONAL = new ThreadLocal<>();

    private SiteHttp() {
    }

    /** A pre-configured connection for callers that need extra cookies, headers or the raw response. */
    public static Connection connect(String url) {
        Provider provider = Provider.ofUrl(url);
        Connection connection = Jsoup.connect(url)
                .referrer(REFERRER)
                .timeout(TIMEOUT_MS)
                .maxBodySize(MAX_BODY_BYTES)
                .ignoreHttpErrors(true);
        asBrowser(connection, userAgentOf(url, provider));
        Map<String, String> cookies = JAR.get(Url.hostOf(url));
        if (cookies != null) {
            connection.cookies(cookies);
        }
        if (provider != null) {
            connection.timeout(provider.parser.timeoutMs());
            // the site's own cookies (a session the user got passing its browser check), to its own host only, never a former one;
            // a newer one the site issued (in the jar) wins
            Map<String, String> own = Url.isHost(url, provider.server)
                    ? provider.parser.cookies() : Collections.<String, String>emptyMap();
            for (Map.Entry<String, String> cookie : own.entrySet()) {
                if (cookies == null || !cookies.containsKey(cookie.getKey())) {
                    connection.cookie(cookie.getKey(), cookie.getValue());
                }
            }
        }
        return connection;
    }

    /**
     * The User-Agent of a request to {@code url}: the one of the browser whose session the site holds
     * ({@link com.fanok.audiobooks.source.SourceParser#userAgent()}: Cloudflare binds its clearance to it), else the
     * app's default ({@link Consts#USER_AGENT}).
     */
    static String userAgentOf(String url, Provider provider) {
        if (provider != null && Url.isHost(url, provider.server)) {
            String own = provider.parser.userAgent();
            if (own != null && !own.isEmpty()) {
                return own;
            }
        }
        return Consts.USER_AGENT;
    }

    /**
     * Tells the site what browser {@code userAgent} is: its {@code User-Agent} and every header that browser sends
     * with a page ({@link BrowserHeaders#page}), replacing any of the same name. A request that claims to be a
     * desktop Chrome without Chrome's {@code Accept}, client hints and {@code Sec-Fetch-*} is what an anti-bot wall
     * looks for.
     */
    public static Connection asBrowser(Connection connection, String userAgent) {
        for (Map.Entry<String, String> header : BrowserHeaders.page(userAgent).entrySet()) {
            connection.header(header.getKey(), header.getValue());
        }
        return connection;
    }

    /**
     * A script's request (an XHR) to a site's AJAX endpoint (a playlist, a token) from the site's page {@code referer}.
     * The adapter says here which kind of request it makes: an endpoint answers only an XHR, while the site's pages
     * must look like a navigation ({@link #connect}). Goes out with {@code X-Requested-With} and an XHR's fetch
     * metadata ({@link #asXhrIfAjax}).
     */
    public static Connection xhr(String url, String referer) {
        return connect(url).referrer(referer).header("X-Requested-With", "XMLHttpRequest");
    }

    /**
     * A request the caller marked as an XHR ({@code X-Requested-With}) is a script's request from the page in its
     * Referer, so it carries an XHR's fetch metadata ({@link BrowserHeaders#xhr}) and {@code Accept}, not the
     * navigation's that {@link #connect} set: a page's endpoint may refuse a navigation to it.
     */
    static void asXhrIfAjax(Connection.Request request) {
        if (request.header("X-Requested-With") == null) {
            return;
        }
        String referrer = request.header("Referer");
        URL url = request.url();
        boolean sameOrigin = false;
        if (referrer != null) {
            try {
                URL from = new URL(referrer);
                sameOrigin = from.getProtocol().equalsIgnoreCase(url.getProtocol())
                        && from.getHost().equalsIgnoreCase(url.getHost())
                        && (from.getPort() < 0 ? from.getDefaultPort() : from.getPort())
                        == (url.getPort() < 0 ? url.getDefaultPort() : url.getPort());
            } catch (java.net.MalformedURLException ignored) {
                // an unreadable Referer: not this origin
            }
        }
        for (String name : BrowserHeaders.NAVIGATION_ONLY) {
            request.removeHeader(name);
        }
        for (Map.Entry<String, String> header : BrowserHeaders.xhr(sameOrigin).entrySet()) {
            request.header(header.getKey(), header.getValue());
        }
        if (BrowserHeaders.isPageAccept(request.header("Accept"))) {
            request.header("Accept", BrowserHeaders.ANY_ACCEPT);
        }
    }

    /** Drops the cookie {@code name} the host of {@code url} issued, so the site's own one (a new session) is sent. */
    public static void forget(String url, String name) {
        Map<String, String> cookies = JAR.get(Url.hostOf(url));
        if (cookies != null) {
            cookies.remove(name);
        }
    }

    /** GET {@code url} and parse it; the document's base URI is the final URL, so {@code absUrl} works. */
    public static Document get(String url) throws IOException {
        return parse(execute(connect(url)));
    }

    /** POST the query of {@code url} as a form to its path (DLE search and sort forms read either). */
    public static Document postForm(String url) throws IOException {
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) {
            throw new IOException("bad url " + url);
        }
        Connection connection = connect(parsed.newBuilder().query(null).build().toString())
                .method(Connection.Method.POST);
        for (String name : parsed.queryParameterNames()) {
            connection.data(name, parsed.queryParameter(name));
        }
        return parse(execute(connection));
    }

    /**
     * Executes a connection built by {@link #connect} and remembers its cookies for the requested host. Jsoup
     * merges cookies across redirects, so after a cross-host redirect nothing is recorded (they cannot be attributed).
     */
    public static Connection.Response execute(Connection connection) throws IOException {
        String url = connection.request().url().toString();
        Provider provider = Provider.ofUrl(url);
        if (provider != null && provider.parser.postsPages() && Url.isHost(url, provider.server)) {
            return executePosted(connection, provider.server);
        }
        return executeOnce(connection);
    }

    /**
     * A site that {@code postsPages} (audioboo.org: its Cloudflare answers every GET with a challenge while POST passes),
     * where Jsoup would re-send a POST as GET when it follows a 301/302/303/308. Its pages are therefore POSTed
     * (DataLife Engine reads the query of a POST too), {@code /page/1/} is dropped up front because the site redirects
     * it, and redirects on {@code server}
     * (never to plain HTTP from HTTPS) are followed by hand with the same POST and form. Any other redirect is an
     * HTTP error.
     */
    static Connection.Response executePosted(Connection connection, String server) throws IOException {
        connection.method(Connection.Method.POST).followRedirects(false);
        connection.url(Url.withoutFirstPage(connection.request().url().toString()));
        for (int hop = 0; ; hop++) {
            Connection.Response response = executeOnce(connection);
            int status = response.statusCode();
            if (status < 300 || status > 399) {
                return response;
            }
            //the redirect's body is not needed, but its connection must be released
            response.bufferUp();
            URL next = redirectTarget(response.url(), response.header("Location"));
            if (next == null || hop >= MAX_REDIRECTS || !sameSite(response.url(), next, server)) {
                throw new HttpStatusException("Redirect not followed", status, response.url().toString());
            }
            connection.url(next);
        }
    }

    /** {@code location} resolved against {@code base}; a bare {@code ?query} keeps the path. Null when unusable. */
    static URL redirectTarget(URL base, String location) {
        if (location == null || location.trim().isEmpty()) {
            return null;
        }
        String target = location.trim();
        if (target.startsWith("?")) {
            target = base.getPath() + target;
        }
        try {
            return new URL(base, target);
        } catch (java.net.MalformedURLException e) {
            return null;
        }
    }

    /** {@code next} is on {@code server}, on the same port or the default one, and not a downgrade from HTTPS. */
    private static boolean sameSite(URL current, URL next, String server) {
        boolean https = "https".equalsIgnoreCase(next.getProtocol());
        if (!https && !next.getProtocol().equalsIgnoreCase(current.getProtocol())) {
            return false;
        }
        int port = next.getPort() < 0 ? next.getDefaultPort() : next.getPort();
        int currentPort = current.getPort() < 0 ? current.getDefaultPort() : current.getPort();
        return Url.isHost(next.toString(), server) && (port == currentPort || port == next.getDefaultPort());
    }

    private static Connection.Response executeOnce(Connection connection) throws IOException {
        String url = connection.request().url().toString();
        String requestedHost = Url.hostOf(url);
        int wait = limitedFor(requestedHost, System.currentTimeMillis());
        if (wait > 0) {
            throw new RateLimitedException(url, wait); // the site asked not to be asked before then
        }
        asXhrIfAjax(connection.request());
        Proxy route = routeOf(connection.request(), AppProxy::isDirect);
        if (route != null) {
            connection.proxy(route);
        }
        // the automatic proxy in use, if it carries this (a request on a route of its own does not take it)
        SocketAddress proxy = route == null ? AppProxy.autoProxyFor(requestedHost) : null;
        boolean optional = OPTIONAL.get() != null;
        Connection.Response response;
        try {
            response = connection.execute();
            if (response.statusCode() == RateLimitedException.STATUS && !optional) { // kept even if the body is then cut
                long answered = System.currentTimeMillis(); // the wait counts from the answer, not from the ask
                limit(requestedHost, Url.hostOf(response.url().toString()),
                        RateLimitedException.retryAfterSeconds(response.header("Retry-After"), answered), answered);
            }
            response.readFully(); // the body too: one cut in transit fails here, where its proxy is known
        } catch (IOException e) {
            if (proxy != null && inTransit(e, Thread.currentThread().isInterrupted())) {
                AppProxy.reportTransportFailure(proxy, e); // a hint the finder confirms by control checks
            }
            throw e;
        }
        if (response.statusCode() == 200 && HUMAN_CHECK.equals(response.url().getPath())
                && requestedHost.equals(Url.hostOf(response.url().toString()))) {
            throw new CookesExeption(url); // the page asked for: the check is passed and verified on it
        }
        if (route == null && (response.statusCode() == 403 || response.statusCode() == 429 && !optional)) {
            // the automatic proxy may be the one refused, by the host that answered (after redirects)
            AppProxy.reportSuspect(Url.hostOf(response.url().toString()));
        }
        Map<String, String> cookies = response.cookies();
        if (!cookies.isEmpty() && requestedHost.equals(Url.hostOf(response.url().toString()))) {
            JAR.computeIfAbsent(requestedHost, k -> new ConcurrentHashMap<>()).putAll(cookies);
        }
        return response;
    }

    /**
     * The proxy {@code request} goes through when it has a route of its own; null when it follows the app's per-host
     * route. Its explicit proxy, else the device's own route ({@link AppProxy#deviceProxy}) for a request that a page
     * of a source set {@code direct} made (its Referer) to a host that is no site's own (a playlist on a CDN several
     * sites share): the per-host route would send it through the mode's proxy, which may not serve it, and the book
     * would have no chapters. The default Referer and a source on the proxy route change nothing.
     */
    static Proxy routeOf(Connection.Request request, Predicate<Provider> direct) {
        if (request.proxy() != null) {
            return request.proxy();
        }
        String url = request.url().toString();
        String referer = request.header("Referer");
        Provider from = referer == null ? null : Provider.ofUrl(referer);
        return from != null && direct.test(from) && Provider.ofNetworkHost(Url.hostOf(url)) == null
                ? AppProxy.deviceProxy(url) : null;
    }

    /**
     * Pure: {@code e} of a request is a failure in transit (no answer, a reset, a body cut by a timeout), which may be
     * the proxy's; not a site's answer ({@link HttpStatusException}, {@link UnsupportedMimeTypeException}) nor a
     * cancelled load ({@code interrupted}, an {@link InterruptedIOException} other than a timeout).
     */
    static boolean inTransit(IOException e, boolean interrupted) {
        return !interrupted && !(e instanceof HttpStatusException) && !(e instanceof UnsupportedMimeTypeException)
                && (!(e instanceof InterruptedIOException) || e instanceof SocketTimeoutException);
    }

    /**
     * The body of a JSON or text answer (a playlist, an XHR), classified like a page: a challenge or HTTP >= 400 is an
     * exception, never content.
     */
    public static String body(Connection connection) throws IOException {
        Connection.Response response = execute(connection.ignoreContentType(true)).bufferUp();
        parse(response);
        return response.body();
    }

    /** A load of one or more requests, made on the caller's thread. */
    public interface Load<T> {
        T get() throws IOException;
    }

    /**
     * {@code load}, which the listener did not ask for (an extra of a page, the check of a found book): its 429 neither
     * makes the host wait nor blames the automatic proxy, so what the listener opens next still goes; it gets its own
     * 429 if the whole host is limited. A wait the host asked for before holds as for any request.
     */
    public static <T> T optional(Load<T> load) throws IOException {
        Boolean outer = OPTIONAL.get();
        OPTIONAL.set(Boolean.TRUE);
        try {
            return load.get();
        } finally {
            if (outer == null) {
                OPTIONAL.remove(); // not the end of a load around this one
            }
        }
    }

    /** {@link #json} of an {@link #optional} extra of a page (a book's similar books). */
    public static JsonPage optionalJson(Connection connection) throws IOException {
        return optional(() -> json(connection));
    }

    /** {@link #json} of a GET of {@code url}. */
    public static JsonPage getJson(String url) throws IOException {
        return json(connect(url));
    }

    /**
     * A JSON answer of {@code connection} (built by {@link #connect}; GET or POST). The body decides, not the
     * Content-Type (sites serve JSON as {@code text/html}): an answer that is no JSON (an anti-bot page with status 200,
     * an error page) is a challenge, an HTTP error or an {@link IOException}, never "no data".
     */
    public static JsonPage json(Connection connection) throws IOException {
        Connection.Response response = execute(connection.ignoreContentType(true)).bufferUp();
        String url = response.url().toString();
        if (response.bodyAsBytes().length >= MAX_BODY_BYTES) {
            throw new IOException("Response larger than " + MAX_BODY_BYTES + " bytes: " + url);
        }
        requireWhole(url);
        String body = response.body();
        if (!looksLikeJson(body)) {
            parse(response); // a challenge or an HTTP error throws its own exception
            throw new IOException("not JSON: " + url);
        }
        throwForStatus(response);
        try {
            return new JsonPage(url, JsonParser.parseString(body));
        } catch (JsonParseException e) {
            throw new IOException("malformed JSON: " + url, e);
        }
    }

    private static final char BOM = 0xFEFF;

    /** Pure: the body starts (after a BOM and blanks) like a JSON object or list. */
    static boolean looksLikeJson(String body) {
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '{' || c == '[') {
                return true;
            }
            if (!Character.isWhitespace(c) && c != BOM) {
                return false;
            }
        }
        return false;
    }

    /**
     * The seconds {@code host} asked not to be asked any more ({@code Retry-After} of its last 429), at {@code nowMs};
     * 0 when it may be asked.
     */
    static int limitedFor(String host, long nowMs) {
        Long until = LIMITED_UNTIL.get(host);
        if (until == null) {
            return 0;
        }
        if (nowMs >= until) {
            LIMITED_UNTIL.remove(host, until);
            return 0;
        }
        return (int) ((until - nowMs + 999) / 1000);
    }

    /**
     * A 429 of {@code requestedHost} (answered by {@code answeredHost}) asking to wait {@code seconds}; 0: no wait. Of
     * answers that cross, the longest wait stands.
     */
    static void limit(String requestedHost, String answeredHost, int seconds, long nowMs) {
        if (seconds <= 0) {
            return;
        }
        long until = nowMs + seconds * 1000L;
        LIMITED_UNTIL.merge(requestedHost, until, Math::max);
        LIMITED_UNTIL.merge(answeredHost, until, Math::max);
    }

    /**
     * Pure: {@code status} says the site cannot answer for now, not what it thinks of the request: its gateway got no
     * answer (502, 504; Cloudflare's 521-524: the origin down or too slow) or it is overloaded or down for maintenance
     * (503; a challenge with that status is told apart first, {@link #parse}). A while later the same request may go
     * through. A 503's {@code Retry-After} is not kept as a 429's is: a maintenance page could shut the host for an hour
     * with a rate limit's words, for the one repeat a chapter load makes.
     */
    public static boolean isUnavailable(int status) {
        return status == 502 || status == 503 || status == 504 || status >= 521 && status <= 524;
    }

    /**
     * The route of the hosts {@code changed} accepts changed ({@link AppProxy#routeChanged}, {@link
     * AppProxy#autoProxyChanged}): a 429 given to the old address may not hold for the new.
     */
    static void clearLimits(Predicate<String> changed) {
        for (String host : LIMITED_UNTIL.keySet()) {
            if (changed.test(host)) {
                LIMITED_UNTIL.remove(host);
            }
        }
    }

    /** Throws for an HTTP error: 429 → {@link RateLimitedException} with its wait, other ≥ 400 → {@link HttpStatusException}. */
    public static void throwForStatus(Connection.Response response) throws HttpStatusException {
        int code = response.statusCode();
        String url = response.url().toString();
        if (code == RateLimitedException.STATUS) {
            throw new RateLimitedException(url,
                    RateLimitedException.retryAfterSeconds(response.header("Retry-After"), System.currentTimeMillis()));
        }
        if (code >= 400) {
            throw new HttpStatusException("HTTP error fetching URL", code, url);
        }
    }

    /** Parses a response or throws: a challenge page → {@link CookesExeption}, HTTP ≥ 400 → {@link #throwForStatus}. */
    public static Document parse(Connection.Response response) throws IOException {
        return parse(response, MAX_BODY_BYTES);
    }

    /** As {@link #parse(Connection.Response)}, for a response fetched with {@code maxBodySize(maxBytes)}. */
    public static Document parse(Connection.Response response, int maxBytes) throws IOException {
        String url = response.url().toString();
        if (response.bodyAsBytes().length >= maxBytes) {
            // Jsoup silently truncates at maxBodySize; a cut page would parse as "no more items", so refuse it.
            throw new IOException("Response larger than " + maxBytes + " bytes: " + url);
        }
        if (response.statusCode() == RateLimitedException.STATUS) {
            throwForStatus(response); // a rate limit, whatever page it comes with: the same request goes through later
        }
        Document document = response.parse();
        requireWhole(url); // after the parse: jsoup reads even buffered bytes through its interruptible stream
        if (isChallenge(response.header("cf-mitigated"), document.title())) {
            throw new CookesExeption(url);
        }
        throwForStatus(response);
        return document;
    }

    /**
     * jsoup ends a body quietly when the reading thread is interrupted (a load disposed mid-page, e.g. its screen
     * closed): what it read is then a cut page — the title there, akniga's player key not — that must never be parsed
     * or shared ({@code BookPages}) as the whole one.
     */
    private static void requireWhole(String url) throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("interrupted reading " + url);
        }
    }

    /**
     * Pure: Cloudflare marks every challenge with {@code cf-mitigated}; older walls are known by title (DDoS-Guard's
     * captcha says "Проверка безопасности" in Russia).
     */
    public static boolean isChallenge(String cfMitigated, String title) {
        if (cfMitigated != null) {
            return true;
        }
        String t = title == null ? "" : title.toLowerCase(Locale.ROOT);
        return t.contains("just a moment") || t.contains("attention required")
                || t.contains("ddos-guard") || t.contains("checking your browser")
                || t.contains("security verification") || t.contains("проверка безопасности");
    }
}
