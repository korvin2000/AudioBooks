package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import org.junit.Test;

/** The order routes are tried in, how long a failed one rests, and which doors and TLS failures count. */
public class RoutesTest {

    private static final List<String> URLS = Arrays.asList(Routes.RELAY, Routes.DOOR, "https://door.example/");
    private static final List<String> VIAS = Arrays.asList("", "socks5://p:1080");

    private static List<String> ids(List<Routes.Route> routes) {
        List<String> out = new ArrayList<>();
        for (Routes.Route r : routes) {
            out.add(r.id());
        }
        return out;
    }

    @Test
    public void theLastToAnswerOnThisNetworkGoesFirst() {
        Routes routes = new Routes(new Random(1));
        List<Routes.Route> first = routes.order(URLS, VIAS, "w", 0);
        assertEquals(Arrays.asList(Routes.RELAY, Routes.DOOR, "https://door.example/", "socks5://p:1080 "
                + Routes.RELAY, "socks5://p:1080 " + Routes.DOOR, "socks5://p:1080 https://door.example/"), ids(first));
        assertEquals("узел", first.get(0).label());
        assertEquals("дверь", first.get(1).label());
        assertEquals("прокси", first.get(3).label());
        routes.answered(first.get(4), "w", 1000);
        routes.answered(first.get(1), "w", 2000);
        List<String> now = ids(routes.order(URLS, VIAS, "w", 3000));
        assertEquals(Arrays.asList(Routes.DOOR, "socks5://p:1080 " + Routes.DOOR, Routes.RELAY), now.subList(0, 3));
        assertEquals(ids(first), ids(routes.order(URLS, VIAS, "m:25001", 3000))); // another network: its own order
    }

    @Test
    public void aFailedRouteRestsLongerEachTimeUpToHalfAnHour() {
        Routes routes = new Routes(new Random(7));
        Routes.Route relay = routes.order(URLS, VIAS, "w", 0).get(0);
        long[] expected = {30_000, 60_000, 120_000, 240_000, 480_000, 960_000, 1_800_000, 1_800_000};
        long now = 0;
        for (long base : expected) {
            routes.failed(relay, now);
            assertFalse(ids(routes.order(URLS, VIAS, "w", now)).contains(Routes.RELAY));
            assertTrue(ids(routes.order(URLS, VIAS, "w", now)).contains(Routes.DOOR)); // the others go on
            long until = now;
            while (!ids(routes.order(URLS, VIAS, "w", until)).contains(Routes.RELAY)) {
                until += 1000;
            }
            long rest = until - now;
            assertTrue(base + ": " + rest, rest >= base * 0.8 - 1000 && rest <= base * 1.2 + 1000);
            now = until;
        }
        routes.answered(relay, "w", now);
        routes.failed(relay, now);
        long until = now;
        while (!ids(routes.order(URLS, VIAS, "w", until)).contains(Routes.RELAY)) {
            until += 1000;
        }
        assertTrue(until - now <= 36_000); // an answer starts the count again
    }

    @Test
    public void aPauseHoldsEveryRouteAndANewNetworkFreesTheFailed() {
        Routes routes = new Routes(new Random(3));
        routes.pause(120_000);
        assertTrue(routes.order(URLS, VIAS, "w", 119_999).isEmpty());
        assertEquals(6, routes.order(URLS, VIAS, "w", 120_000).size());
        for (Routes.Route r : routes.order(URLS, VIAS, "w", 120_000)) {
            routes.failed(r, 120_000);
        }
        assertTrue(routes.order(URLS, VIAS, "w", 121_000).isEmpty());
        routes.networkChanged();
        assertEquals(6, routes.order(URLS, VIAS, "w", 121_000).size());
    }

    @Test
    public void lenientIsRememberedPerNetwork() {
        Routes routes = new Routes(new Random(3));
        Routes.Route door = routes.order(URLS, VIAS, "w", 0).get(1);
        routes.needsLenient(door, "w");
        assertTrue(routes.lenient(door, "w"));
        assertFalse(routes.lenient(door, "m:25001"));
        Routes again = new Routes(new Random(3));
        again.remember("w", door.id(), 5, true);
        assertTrue(again.lenient(door, "w"));
        assertEquals(Routes.DOOR, again.order(URLS, VIAS, "w", 10).get(0).url);
    }

    @Test
    public void doorsAreHttpsHostNamesOnly() {
        List<String> entries = new ArrayList<>(Arrays.asList("https://a.example/", "ydisk:https://yadi.sk/d/x",
                "http://b.example/", "https://1.2.3.4/", "https://[::1]/", "https://c.example:8443/",
                "https://u@d.example/", "https://localhost/", Routes.DOOR, "https://a.example/"));
        for (int i = 0; i < 10; i++) {
            entries.add("https://n" + i + ".example/t");
        }
        List<String> doors = Routes.doors(entries, true);
        assertEquals("https://a.example/", doors.get(0));
        assertEquals("https://n0.example/t", doors.get(1));
        assertEquals(Routes.DOORS, doors.size());
        assertTrue(Routes.doors(Collections.singletonList("not a url"), true).isEmpty());
    }

    @Test
    public void aDoorOnYandexIsUsedOnlyWhereYandexMayBe() {
        List<String> entries = Arrays.asList("https://d5d.apigw.yandexcloud.net/t", "https://yandex.ru/door",
                "https://functions.YANDEX.net/x", "https://YADI.SK./door", "https://notyandex.ru/t",
                "https://door.example/");
        assertEquals(entries, Routes.doors(entries, true));
        assertEquals(Arrays.asList("https://notyandex.ru/t", "https://door.example/"), Routes.doors(entries, false));
        assertTrue(Routes.yandex("downloader.disk.yandex.ru", false));
        assertFalse(Routes.yandex("yandex.ru", false)); // no download host by itself
        assertTrue(Routes.yandex("yandex.ru", true));
    }

    @Test
    public void routesNotUsedForHalfAnHourAreProbed() {
        Routes routes = new Routes(new Random(1));
        long wall = 10_000_000;
        Routes.Route relay = new Routes.Route(Routes.RELAY, "");
        Routes.Route door = new Routes.Route(Routes.DOOR, "");
        routes.seen(relay, "w:1", wall - 60_000, true, 80); // used a minute ago
        routes.seen(door, "w:1", wall - Routes.PROBE_MS, false, -1); // tried half an hour ago
        routes.remember("w:1", new Routes.Route(Routes.RELAY, "proxy").id(), wall - 5 * 60_000, false);
        List<String> urls = Arrays.asList(Routes.RELAY, Routes.DOOR);
        List<String> vias = Arrays.asList("", "proxy");
        assertEquals(Arrays.asList(Routes.DOOR, "proxy " + Routes.DOOR), ids(routes.probe(urls, vias, "w:1", wall)));
        assertEquals(4, routes.probe(urls, vias, "m:25001", wall).size()); // another network: all of them
        assertEquals(80, routes.seen(relay, "w:1")[2]);
        assertEquals(-1, routes.seen(new Routes.Route(Routes.RELAY, "proxy"), "w:1")[2]); // a past process's success
    }

    @Test
    public void aProbeIsForTheMapAndNeverRestsARoute() {
        Routes routes = new Routes(new Random(1));
        List<String> urls = Arrays.asList(Routes.RELAY, Routes.DOOR);
        List<String> vias = Collections.singletonList("");
        Routes.Route relay = new Routes.Route(Routes.RELAY, "");
        routes.seen(relay, "w:1", 5_000, false, -1); // what a probe records of an INFO that failed or a 429
        assertEquals(0, routes.seen(relay, "w:1")[1]);
        assertEquals(Arrays.asList(Routes.RELAY, Routes.DOOR), ids(routes.order(urls, vias, "w:1", 10)));
        routes.failed(relay, 10); // a round's failure does rest it
        assertEquals(Collections.singletonList(Routes.DOOR), ids(routes.order(urls, vias, "w:1", 20)));
    }

    @Test
    public void onlyACertificateOrHostNameFailureIsRetriedLeniently() {
        assertTrue(Routes.certificate(new SSLPeerUnverifiedException("Hostname x not verified")));
        SSLHandshakeException anchor = new SSLHandshakeException("handshake");
        anchor.initCause(new CertificateException(new CertPathValidatorException("Trust anchor not found")));
        assertTrue(Routes.certificate(anchor));
        SSLHandshakeException other = new SSLHandshakeException("connection reset");
        assertFalse(Routes.certificate(other));
        assertFalse(Routes.certificate(new IOException(new CertificateException())));
    }
}
