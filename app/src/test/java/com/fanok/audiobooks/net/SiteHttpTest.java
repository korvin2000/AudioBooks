package com.fanok.audiobooks.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import com.fanok.audiobooks.CookesExeption;
import com.fanok.audiobooks.search.Provider;
import org.jsoup.Connection;
import org.jsoup.HttpStatusException;
import org.jsoup.UnsupportedMimeTypeException;
import org.junit.Test;

public class SiteHttpTest {

    @Test
    public void anXhrCarriesAnXhrsFetchMetadataNotANavigations() {
        String page = "https://audioknigi.pro/audioknigi/72583-koscheevo-carstvo.html";
        Connection.Request xhr = SiteHttp.xhr("https://audioknigi.pro/engine/ajax/controller.php?mod=a&id=1", page)
                .request();
        assertEquals("XMLHttpRequest", xhr.header("X-Requested-With"));
        assertEquals(page, xhr.header("Referer"));
        SiteHttp.asXhrIfAjax(xhr);
        assertEquals("same-origin", xhr.header("Sec-Fetch-Site"));
        assertEquals("cors", xhr.header("Sec-Fetch-Mode"));
        assertEquals("empty", xhr.header("Sec-Fetch-Dest"));
        assertEquals("*/*", xhr.header("Accept"));
        assertFalse(xhr.hasHeader("Sec-Fetch-User"));
        assertFalse(xhr.hasHeader("Upgrade-Insecure-Requests"));
        assertTrue(xhr.hasHeader("Sec-Ch-Ua")); // still the same browser

        Connection.Request other = SiteHttp.connect("https://s5.vozknig.com/list.json").referrer(page)
                .header("X-Requested-With", "XMLHttpRequest").request();
        SiteHttp.asXhrIfAjax(other);
        assertEquals("cross-site", other.header("Sec-Fetch-Site"));

        Connection.Request navigation = SiteHttp.connect(page).request();
        SiteHttp.asXhrIfAjax(navigation);
        assertEquals("navigate", navigation.header("Sec-Fetch-Mode"));
        assertEquals("?1", navigation.header("Sec-Fetch-User"));
    }

    /** A direct source's playlist on a shared CDN takes the device's route, as its page; nothing else changes. */
    @Test
    public void aDirectSourcesRequestToASharedHostTakesTheDeviceRoute() {
        String cdn = "https://9giiu0g54k8c.redirectto.cc/s01/list.json";
        String book = Provider.AKNIGA.server + "/book";
        Predicate<Provider> direct = p -> p == Provider.AKNIGA;
        assertEquals("the selector is not installed: the device's route is direct", Proxy.NO_PROXY,
                SiteHttp.routeOf(SiteHttp.connect(cdn).referrer(book).request(), direct));
        assertNull("the default Referer", SiteHttp.routeOf(SiteHttp.connect(cdn).request(), direct));
        assertNull("a source on the proxy route: its CDN follows the mode", SiteHttp.routeOf(
                SiteHttp.connect(cdn).referrer(Provider.UKNIG.server + "/book").request(), direct));
        assertNull("a site's own host keeps its per-host route",
                SiteHttp.routeOf(SiteHttp.connect(Provider.UKNIG.server + "/a.json").referrer(book).request(), direct));
        Proxy own = new Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("proxy.example", 1080));
        assertSame("an explicit proxy is kept", own,
                SiteHttp.routeOf(SiteHttp.connect(cdn).referrer(book).proxy(own).request(), direct));
    }

    @Test
    public void challengeIsRecognisedByHeaderOrTitle() {
        assertTrue(SiteHttp.isChallenge("challenge", "Книга"));
        assertTrue(SiteHttp.isChallenge(null, "Just a moment..."));
        assertTrue(SiteHttp.isChallenge(null, "DDoS-Guard"));
        assertTrue(SiteHttp.isChallenge(null, "Attention Required! | Cloudflare"));
        assertTrue(SiteHttp.isChallenge(null, "Security Verification"));
        assertTrue(SiteHttp.isChallenge(null, "Проверка безопасности")); // DDoS-Guard's captcha (akniga, Russia)
    }

    @Test
    public void ordinaryPagesAreNotChallenges() {
        assertFalse(SiteHttp.isChallenge(null, "Аудиокниги слушать онлайн"));
        assertFalse(SiteHttp.isChallenge(null, null));
        assertFalse(SiteHttp.isChallenge(null, ""));
    }

    @Test
    public void onlyAFailureInTransitMayBeTheProxys() {
        assertTrue(SiteHttp.inTransit(new SocketTimeoutException("Read timed out"), false));
        assertTrue(SiteHttp.inTransit(new SocketException("Connection reset"), false));
        assertTrue("a body cut short", SiteHttp.inTransit(new IOException("unexpected end of stream"), false));
        assertFalse("the site answered", SiteHttp.inTransit(new HttpStatusException("HTTP error", 502, "u"), false));
        assertFalse(SiteHttp.inTransit(new RateLimitedException("u", 5), false));
        assertFalse(SiteHttp.inTransit(new UnsupportedMimeTypeException("Unhandled", "image/png", "u"), false));
        assertFalse("a cancelled load", SiteHttp.inTransit(new InterruptedIOException("interrupted"), false));
        assertFalse("a cancelled load", SiteHttp.inTransit(new SocketTimeoutException("Read timed out"), true));
    }

    @Test
    public void postedPagesFollowRedirectsWithTheSamePostAndForm() throws IOException {
        try (PostOnlySite site = new PostOnlySite()) {
            Connection connection = SiteHttp.connect(site.base + "/old/page/1/").data("xsort", "1");
            Connection.Response response = SiteHttp.executePosted(connection, site.base);
            assertEquals(200, response.statusCode());
            assertEquals(site.base + "/new/", response.url().toString());
            assertEquals("Книги", SiteHttp.parse(response).title());
            // page 1 is dropped before the request; the redirect is re-POSTed, never downgraded to GET
            assertEquals(Arrays.asList("POST /old/ xsort=1", "POST /new/ xsort=1"), site.log);
        }
    }

    @Test
    public void aRedirectToTheSitesHumanCheckIsAChallengeOfThePageAsked() throws IOException {
        try (PostOnlySite site = new PostOnlySite()) {
            String asked = site.base + "/gated/?story=1";
            CookesExeption e = assertThrows(CookesExeption.class, () -> SiteHttp.get(asked));
            assertEquals("the check is passed on the page asked, not on the check's own", asked, e.getMessage());
            assertThrows("an endpoint behind the check: not \"not JSON\"", CookesExeption.class,
                    () -> SiteHttp.getJson(asked));
        }
    }

    /** slushat-knigi wants HTTP/2: OkHttp asks its pages; a redirect, the form and the body stay jsoup's. */
    @Test
    public void aSiteThatWantsHttp2IsAskedThroughOkHttpAndEveryOtherAsBefore() throws Exception {
        java.lang.reflect.Field slot = Class.forName("org.jsoup.helper.RequestDispatch")
                .getDeclaredField("clientConstructor");
        slot.setAccessible(true);
        Object jsoups = slot.get(null);
        List<String> throughOkHttp = new CopyOnWriteArrayList<>();
        try (PostOnlySite site = new PostOnlySite()) {
            org.jsoup.helper.OkHttpExecutor.install(new okhttp3.OkHttpClient.Builder()
                    .dns(host -> Arrays.asList(InetAddress.getLoopbackAddress()))
                    .addInterceptor(chain -> {
                        throughOkHttp.add(chain.request().method() + " " + chain.request().url().encodedPath());
                        return chain.proceed(chain.request());
                    }).build());
            String wanting = "http://slushat-knigi.com:" + site.socket.getLocalPort();
            Connection.Response page = SiteHttp.execute(SiteHttp.connect(wanting + "/new/")
                    .method(Connection.Method.POST).data("xsort", "1"));
            assertEquals("Книги", SiteHttp.parse(page).title());
            assertThrows(CookesExeption.class, () -> SiteHttp.get(wanting + "/gated/"));
            assertEquals(Arrays.asList("POST /new/", "GET /gated/", "GET /__bgate"), throughOkHttp);

            Connection.Response other = SiteHttp.execute(SiteHttp.connect(site.base + "/new/")
                    .method(Connection.Method.POST).data("xsort", "1"));
            assertEquals("Книги", SiteHttp.parse(other).title());
            assertEquals("another site: jsoup's own connection", 3, throughOkHttp.size());
            assertEquals("POST /new/ xsort=1", site.log.get(0));
            assertEquals("POST /new/ xsort=1", site.log.get(site.log.size() - 1));
        } finally {
            slot.set(null, jsoups);
        }
    }

    @Test
    public void postedPagesNeverFollowARedirectOffTheSite() throws IOException {
        try (PostOnlySite site = new PostOnlySite()) {
            HttpStatusException e = assertThrows(HttpStatusException.class,
                    () -> SiteHttp.executePosted(SiteHttp.connect(site.base + "/away/"), site.base));
            assertEquals(302, e.getStatusCode());
            assertEquals(1, site.log.size());
        }
    }

    @Test
    public void postedPagesStopAfterFiveRedirectsAndWithoutALocation() throws IOException {
        try (PostOnlySite site = new PostOnlySite()) {
            HttpStatusException loop = assertThrows(HttpStatusException.class,
                    () -> SiteHttp.executePosted(SiteHttp.connect(site.base + "/loop/0/"), site.base));
            assertEquals(302, loop.getStatusCode());
            assertEquals(SiteHttp.MAX_REDIRECTS + 1, site.log.size());
            assertThrows(HttpStatusException.class,
                    () -> SiteHttp.executePosted(SiteHttp.connect(site.base + "/nowhere/"), site.base));
        }
    }

    @Test
    public void aQueryOnlyRedirectKeepsThePath() throws IOException {
        URL base = new URL("https://audioboo.org/index.php?old=1");
        assertEquals("https://audioboo.org/index.php?new=2", SiteHttp.redirectTarget(base, "?new=2").toString());
        assertEquals("https://audioboo.org/", SiteHttp.redirectTarget(base, "/").toString());
        assertEquals("https://audioboo.org/x/", SiteHttp.redirectTarget(base, "https://audioboo.org/x/").toString());
        assertEquals(null, SiteHttp.redirectTarget(base, " "));
    }

    /**
     * A site like audioboo on the loopback: GET is challenged, POST passes, {@code /page/1/} and {@code /old/}
     * redirect. The log shows what was sent: every hop must stay a POST with the form.
     */
    private static final class PostOnlySite implements AutoCloseable {
        private static final String CRLF = "\r\n";
        final List<String> log = new CopyOnWriteArrayList<>();
        final ServerSocket socket = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        final String base = "http://127.0.0.1:" + socket.getLocalPort();

        PostOnlySite() throws IOException {
            new Thread(this::serve).start();
        }

        private void serve() {
            while (!socket.isClosed()) {
                try (Socket client = socket.accept()) {
                    answer(client);
                } catch (IOException e) {
                    return;
                }
            }
        }

        private void answer(Socket client) throws IOException {
            InputStream in = client.getInputStream();
            String[] head = readHead(in).split(CRLF);
            String[] requestLine = head[0].split(" ");
            int length = 0;
            for (String header : head) {
                if (header.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                    length = Integer.parseInt(header.substring("content-length:".length()).trim());
                }
            }
            byte[] body = new byte[length];
            for (int read = 0, n; read < length && (n = in.read(body, read, length - read)) > 0; ) {
                read += n;
            }
            String method = requestLine[0];
            String path = requestLine[1];
            log.add(method + " " + path + " " + new String(body, StandardCharsets.UTF_8));
            String status;
            String location = null;
            String html = "";
            if (path.equals("/old/") || path.endsWith("/page/1/")) {
                status = "301 Moved Permanently";
                location = path.equals("/old/") ? "/new/" : "/";
            } else if (path.equals("/away/")) {
                status = "302 Found";
                location = "http://localhost:1/elsewhere/";
            } else if (path.startsWith("/loop/")) {
                status = "302 Found";
                location = "/loop/" + (Integer.parseInt(path.substring(6, path.length() - 1)) + 1) + "/";
            } else if (path.equals("/nowhere/")) {
                status = "302 Found";
            } else if (path.startsWith("/gated/")) { // slushat-knigi.com without the pass of its human check
                status = "302 Found";
                location = "/__bgate?r=/gated/";
            } else if (path.startsWith("/__bgate")) {
                status = "200 OK";
                html = "<html><head><title>Check</title></head><body><button>I am not a robot</button></body></html>";
            } else if (method.equals("POST")) {
                status = "200 OK";
                html = "<html><head><title>Книги</title></head><body>listing</body></html>";
            } else {
                status = "403 Forbidden";
                html = "<html><head><title>Just a moment...</title></head></html>";
            }
            byte[] out = html.getBytes(StandardCharsets.UTF_8);
            StringBuilder response = new StringBuilder("HTTP/1.1 ").append(status).append(CRLF);
            if (location != null) {
                response.append("Location: ").append(location).append(CRLF);
            }
            response.append("Content-Type: text/html; charset=UTF-8").append(CRLF)
                    .append("Content-Length: ").append(out.length).append(CRLF)
                    .append("Connection: close").append(CRLF).append(CRLF);
            OutputStream os = client.getOutputStream();
            os.write(response.toString().getBytes(StandardCharsets.ISO_8859_1));
            os.write(out);
            os.flush();
        }

        /** The request line and headers, up to the blank line. */
        private static String readHead(InputStream in) throws IOException {
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            String end = CRLF + CRLF;
            int matched = 0;
            for (int b; matched < end.length() && (b = in.read()) >= 0; ) {
                head.write(b);
                matched = b == end.charAt(matched) ? matched + 1 : (b == '\r' ? 1 : 0);
            }
            return new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}
