package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assume.assumeTrue;

import java.util.List;
import org.junit.Test;

/**
 * The real BitTorrent DHT, when {@code FRIENDS_DHT=1}: a record of a throw-away key is put in from one socket and read
 * back from a fresh one with another node id, through the app's own {@link Udp}. It prints what each step cost.
 */
public class DhtLiveTest {

    /** Truly random: a throw-away key of its own on every run, as the DHT keeps records for hours. */
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    private static byte[] random(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    private static Udp udp() throws java.io.IOException {
        return new Udp(() -> System.nanoTime() / 1_000_000);
    }

    private static String stats(String what, Lookup l) {
        return String.format("dht: %s: %d ms, %d packets out, %d in, %d bytes, %d answered, %d tokens, %d dropped, %s",
                what, l.ms, l.sent, l.received, l.bytes, l.answered.size(), l.tokens.size(), l.dropped,
                l.item == null ? "no record" : "record seq " + l.item.seq + " (" + l.item.v.length + " B)");
    }

    @Test
    public void aRecordGoesInAndComesBackFromAnotherSocket() throws Exception {
        assumeTrue("set FRIENDS_DHT=1", "1".equals(System.getenv("FRIENDS_DHT")));
        Keys keys = new Keys(random(32));
        long minute = TrObject.minute(System.currentTimeMillis() / 1000);
        TrObject status = TrObject.sign(keys, Status.TYPE, Status.FLAGS, Bytes.NONE, minute, random(40));
        Dht.Item item = Dht.Item.sign(keys, Dht.SALT, minute, Bytes.cat(new byte[] {1}, status.raw));
        List<Dht.Node> routers = Udp.routers();
        System.out.println("dht: " + routers.size() + " routers resolve; record " + item.v.length + " B");

        long started = System.nanoTime();
        try (Udp a = udp()) {
            Lookup put = Lookup.get(a, random(20), keys.pk, Dht.SALT, routers);
            System.out.println(stats("lookup before the put", put));
            assumeTrue("no DHT node answered: UDP is blocked on this network", put.heard);
            int sent = put.sent;
            int stored = put.put(a, random(20), item, Long.MAX_VALUE);
            System.out.println("dht: put to " + put.tokens.size() + " nodes, " + stored + " stored it, "
                    + (put.sent - sent) + " packets, " + (System.nanoTime() - started) / 1_000_000 + " ms in all");
        }
        Lookup got = null;
        for (int attempt = 1; attempt <= 2 && (got == null || got.item == null); attempt++) {
            try (Udp b = udp()) {
                got = Lookup.get(b, random(20), keys.pk, Dht.SALT, routers);
                System.out.println(stats("read back from a fresh socket, attempt " + attempt, got));
            }
        }
        assertNotNull("the record was not found again", got.item);
        assertEquals(item.seq, got.item.seq);
        assertArrayEquals(item.v, got.item.v);
        assertEquals(status.raw.length, Dht.objects(got.item.v).get(0).raw.length);
    }
}
