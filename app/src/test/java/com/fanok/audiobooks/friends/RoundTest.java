package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import org.junit.Test;

/** «Проверить связь», the TR/1 request's headers and the pace of the rounds: the pure rules. */
public class RoundTest {

    @Test
    public void aTr1RequestAsksForNoCompressionAndOkHttpAddsNone() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            String url = "http://127.0.0.1:" + server.getLocalPort() + "/t.php";
            assertEquals("identity", Relay.request(url, new byte[] {1}).header("Accept-Encoding"));
            assertEquals("tropa/1", Relay.request(url, new byte[] {1}).header("User-Agent"));
            List<String> headers = new ArrayList<>();
            Thread peer = new Thread(() -> {
                try (Socket s = server.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(),
                            StandardCharsets.ISO_8859_1));
                    for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                        headers.add(line.toLowerCase(java.util.Locale.ROOT));
                    }
                    OutputStream out = s.getOutputStream();
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                } catch (java.io.IOException e) {
                    throw new IllegalStateException(e);
                }
            });
            peer.start();
            OkHttpClient client = new OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build();
            try (Response r = client.newCall(Relay.request(url, new byte[] {1})).execute()) {
                assertEquals(200, r.code());
            }
            peer.join(5000);
            assertTrue(headers.toString(), headers.contains("accept-encoding: identity"));
            for (String h : headers) {
                assertFalse(h, h.startsWith("accept-encoding:") && h.contains("gzip"));
            }
        }
    }

    @Test
    public void aCheckOnceAMinuteWithTheStepsAllowedHere() {
        long now = 10_000_000;
        assertTrue(Rhythm.due(now, 0, Engine.CHECK_EVERY_MS));
        assertFalse(Rhythm.due(now, now - 59_000, Engine.CHECK_EVERY_MS));
        assertTrue(Rhythm.due(now, now - 60_000, Engine.CHECK_EVERY_MS));
        assertEquals(Arrays.asList(Engine.Check.ROUND, Engine.Check.ROUTES, Engine.Check.WINDOW, Engine.Check.DHT),
                Engine.checks(true, true));
        assertEquals(Arrays.asList(Engine.Check.ROUND, Engine.Check.ROUTES, Engine.Check.DHT),
                Engine.checks(false, true)); // Yandex forbidden here
        assertEquals(Arrays.asList(Engine.Check.ROUND, Engine.Check.ROUTES), Engine.checks(false, false)); // DHT off
    }

    private static final long HOUR = 3_600_000;
    private static final int TODAY = 330;
    private final long wall = Friends.day(TODAY) + 15 * HOUR; // today, 15:00

    @Test
    public void aCheckLeavesTheLinesOfItsSkippedStepsNotChecked() {
        java.util.Set<Engine.Check> skipped = java.util.EnumSet.of(Engine.Check.DHT);
        long from = wall - 40_000;
        Friends.Reach dht = new Friends.Reach(Friends.Reach.Kind.DHT, "DHT", Friends.Reach.State.OK, -1, wall - HOUR,
                12, 1);
        assertEquals(Friends.Reach.State.UNCHECKED, Engine.unchecked(dht, skipped, from).state);
        Friends.Reach since = new Friends.Reach(Friends.Reach.Kind.DHT, "DHT", Friends.Reach.State.OK, -1, wall, 12, 1);
        assertEquals(Friends.Reach.State.OK, Engine.unchecked(since, skipped, from).state); // told of since
        Friends.Reach node = new Friends.Reach(Friends.Reach.Kind.STORE, "Узел", Friends.Reach.State.OK, 80,
                wall - HOUR, -1, -1);
        assertEquals(Friends.Reach.State.OK, Engine.unchecked(node, skipped, from).state); // its step ran
        Friends.Reach off = new Friends.Reach(Friends.Reach.Kind.DHT, "DHT", Friends.Reach.State.OFF, -1, 0, -1, -1);
        assertEquals(Friends.Reach.State.OFF, Engine.unchecked(off, skipped, from).state);
    }

    @Test
    public void aBusyOrUnfinishedRoundSlowsThePace() {
        Rhythm small = Rhythm.of(10);
        assertEquals(20_000, small.round(true, true, false, true, 2)); // caught up: lively
        assertEquals(30_000, small.round(true, true, false, false, 2)); // more to come: the calm pace
        assertEquals(60_000, small.round(true, true, false, true, 3)); // a busy round: a minute at least
        assertEquals(2 * 60_000, small.round(false, true, false, true, 5));
        assertEquals(Long.MAX_VALUE, small.round(false, false, false, true, 9));
    }

    @Test
    public void aSmallNetworkIsKeptLively() {
        assertEquals(20_000, Rhythm.of(-1).visible); // not known: small
        assertEquals(20_000, Rhythm.of(50).visible);
        assertEquals(30_000, Rhythm.of(51).visible);
        Rhythm small = Rhythm.of(10);
        assertEquals(20_000, small.round(true, true, false));
        assertEquals(2 * 60_000, small.round(false, true, false));
        assertEquals(5 * 60_000, small.round(false, false, true));
        assertEquals(Long.MAX_VALUE, small.round(false, false, false));
        assertEquals(5 * 60_000, small.beat(true));
        assertEquals(10 * 60_000, small.beat(false));
        assertEquals(5 * 60_000, small.listPlaying);
        Rhythm large = Rhythm.of(51);
        assertEquals(5 * 60_000, large.round(false, true, false));
        assertEquals(5 * 60_000, large.round(false, false, true));
        assertEquals(20 * 60_000, large.beat(true));
        assertEquals(20 * 60_000, large.beat(false));
        assertEquals(10 * 60_000, large.listPlaying);
    }

    @Test
    public void eachChangeOfTheTablesStartsOneRound() {
        String before = "";
        int rounds = 0;
        for (String polled : new String[] {"15|1:1|2:2|3:3", "15|1:1|2:2|3:3", "15|2:2|2:2|3:3", "15|2:2|2:2|3:3",
                "15|2:2|3:3|3:3"}) {
            rounds += Library.moved(polled, before) ? 1 : 0;
            before = polled;
        }
        assertEquals(2, rounds); // the first poll only sets what the next ones are compared with
    }


    @Test
    public void anInvitationIsPlainText() {
        Friends.Profile me = new Friends.Profile("Алиса", "K3F9", "K3F9-T7QA", Friends.Phase.READY, false, true, true,
                15, false, true, false);
        assertEquals("Я в „Аудиокнигах“: Алиса, код K3F9-T7QA. Добавьте меня в разделе „Сеть друзей“.", me.invite);
    }
}
