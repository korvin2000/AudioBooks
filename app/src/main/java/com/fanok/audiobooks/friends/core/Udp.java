package com.fanok.audiobooks.friends.core;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * One UDP socket as {@link Lookup.Net} (ANDROID.md 9.6): IPv4 datagrams only; one that fills the buffer is taken as
 * cut short and dropped. The DHT's routers too, and their resolution, which blocks: never on the module's thread.
 */
public final class Udp implements Lookup.Net, AutoCloseable {

    /** The DHT's well-known routers. */
    public static final String[] ROUTERS = {"router.bittorrent.com:6881", "dht.transmissionbt.com:6881",
            "router.utorrent.com:6881", "dht.libtorrent.org:25401"};

    private final DatagramSocket socket = new DatagramSocket();
    private final byte[] buffer = new byte[2048];
    private final LongSupplier clock;

    /** A socket on {@code clock} (monotonic ms). */
    public Udp(LongSupplier clock) throws IOException {
        this.clock = clock;
    }

    /** The routers' IPv4 addresses, those that resolve: it blocks on the resolver. */
    public static List<Dht.Node> routers() {
        List<Dht.Node> out = new ArrayList<>();
        for (String router : ROUTERS) {
            int colon = router.indexOf(':');
            try {
                for (InetAddress a : InetAddress.getAllByName(router.substring(0, colon))) {
                    if (a instanceof Inet4Address) {
                        out.add(new Dht.Node(null, ByteBuffer.allocate(6).put(a.getAddress())
                                .putShort((short) Integer.parseInt(router.substring(colon + 1))).array()));
                        break;
                    }
                }
            } catch (IOException e) {
                // a filtered network's resolver: the nodes kept carry
            }
        }
        return out;
    }

    @Override
    public long now() {
        return clock.getAsLong();
    }

    @Override
    public void send(byte[] to, byte[] packet) throws IOException {
        socket.send(new DatagramPacket(packet, packet.length, InetAddress.getByAddress(Arrays.copyOf(to, 4)),
                (to[4] & 0xff) << 8 | to[5] & 0xff));
    }

    @Override
    public byte[][] receive(long until) throws IOException {
        for (long left = until - now(); left > 0; left = until - now()) {
            socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, left));
            DatagramPacket p = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(p);
            } catch (SocketTimeoutException e) {
                return null;
            }
            if (p.getAddress() instanceof Inet4Address && p.getLength() < buffer.length) {
                return new byte[][] {ByteBuffer.allocate(6).put(p.getAddress().getAddress())
                        .putShort((short) p.getPort()).array(),
                        Arrays.copyOfRange(p.getData(), p.getOffset(), p.getOffset() + p.getLength())};
            }
        }
        return null;
    }

    @Override
    public void close() {
        socket.close();
    }
}
