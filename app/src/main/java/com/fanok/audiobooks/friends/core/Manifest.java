package com.fanok.audiobooks.friends.core;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The project's signed list of entries (MANIFEST, type 7, flags 0x3C, no key; relay/manifest.py): {@code 0x01 ‖ n
 * varint ‖ (kind 1 ‖ length varint ‖ UTF-8) × n}, kind 1 a relay's or door's {@code https://} address, kind 2 a
 * public Yandex Disk folder of the window; 16 entries of 200 bytes at most. It travels as any object; only one the
 * project's pinned key signed counts ({@link Sync#project}), the newest by the usual rule, and only when every entry
 * checks out ({@link #valid}): an invalid newer one never replaces the one held. Kinds not known here are passed over.
 */
public final class Manifest {

    public static final int TYPE = 7, FLAGS = 0x3C;
    public static final int DOOR = 1, WINDOW = 2;
    private static final int ENTRIES = 16, TEXT = 200;
    /** The hosts of Yandex Disk's public links. */
    private static final List<String> DISK = Arrays.asList("yadi.sk", "disk.yandex.ru", "disk.yandex.com");

    private Manifest() {
    }

    /** One entry: its kind and its text. */
    public static final class Entry {
        public final int kind;
        public final String text;

        public Entry(int kind, String text) {
            this.kind = kind;
            this.text = text;
        }
    }

    /** The entries of a manifest's body, read strictly; a {@link TrException} when it is not one. */
    public static List<Entry> parse(byte[] body) throws TrException {
        return TrException.reading(() -> parseStrictly(body));
    }

    private static List<Entry> parseStrictly(byte[] body) throws TrException {
        Bytes.Reader r = new Bytes.Reader(body);
        if (r.u8() != 1) {
            throw new TrException("another manifest version");
        }
        long n = r.varint();
        if (n > ENTRIES) {
            throw new TrException("too many entries");
        }
        List<Entry> out = new ArrayList<>();
        for (; n > 0; n--) {
            int kind = r.u8();
            long length = r.varint();
            if (length > TEXT) {
                throw new TrException("entry too long");
            }
            byte[] text = r.take(length);
            if (kind == DOOR || kind == WINDOW) {
                try {
                    out.add(new Entry(kind, StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(text))
                            .toString()));
                } catch (CharacterCodingException e) {
                    throw new TrException("not UTF-8");
                }
            }
        }
        r.end();
        return out;
    }

    /**
     * Whether {@code o} is a manifest to keep: its flags and no key, its body read, every door an https address on a
     * host name and every folder a Yandex Disk public link.
     */
    public static boolean valid(TrObject o) {
        try {
            if (o.type != TYPE || o.flags != FLAGS || o.key.length != 0) {
                return false;
            }
            for (Entry e : parse(o.body)) {
                if (e.kind == DOOR ? !door(e.text) : !folder(e.text)) {
                    return false;
                }
            }
            return true;
        } catch (TrException e) {
            return false;
        }
    }

    /** The entries of the newest manifest {@code local} holds of {@code project}; none when there is none or no key. */
    public static List<Entry> entries(Sync.Local local, byte[] project) {
        TrObject o = project == null ? null : local.object(TrObject.stream(project, TYPE, Bytes.NONE));
        try {
            return o == null ? Collections.<Entry>emptyList() : parse(o.body);
        } catch (TrException e) {
            return Collections.emptyList();
        }
    }

    /** A host name as compared: lower case, without the trailing dot of a fully qualified name. */
    public static String host(String host) {
        String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
        return h.endsWith(".") ? h.substring(0, h.length() - 1) : h;
    }

    /** A door: https, a host name (no address, no port, no login), nothing else. */
    public static boolean door(String s) {
        URI u = uri(s);
        String host = u == null ? null : u.getHost();
        return u != null && host != null && u.getPort() == -1 && u.getUserInfo() == null
                && host(host).indexOf('.') > 0 && !host.contains(":") && !host(host).matches("[0-9.]+");
    }

    /** A Yandex Disk public link: https on one of its hosts, {@code /d/<id>} or {@code /i/<id>}, nothing more. */
    public static boolean folder(String s) {
        URI u = uri(s);
        return u != null && u.getHost() != null && DISK.contains(host(u.getHost())) && u.getPort() == -1
                && u.getUserInfo() == null && u.getRawQuery() == null && u.getRawFragment() == null
                && u.getRawPath() != null && u.getRawPath().matches("/[di]/[A-Za-z0-9_-]+/?");
    }

    private static URI uri(String s) {
        try {
            URI u = new URI(s);
            return "https".equals(u.getScheme()) ? u : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }
}
