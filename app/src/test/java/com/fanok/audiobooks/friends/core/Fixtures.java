package com.fanok.audiobooks.friends.core;

import java.util.Arrays;
import java.util.List;

/** What the relay and the owner's tools write, for the tests: window files and the project's list of entries. */
final class Fixtures {

    private Fixtures() {
    }

    /** An objects file of the window ({@code base.bin}, {@code now.bin}, a list or inbox shard). */
    static byte[] objects(byte[] relay, long top, List<TrObject> objects) {
        Bytes.Writer w = head(Window.OBJECTS, relay).varint(top).varint(objects.size());
        for (TrObject o : objects) {
            w.put(o.raw);
        }
        return w.toByteArray();
    }

    /** A card shard of the window, deflated or not. */
    static byte[] cards(byte[] relay, boolean deflate, List<byte[]> cards) {
        Bytes.Writer payload = new Bytes.Writer();
        for (byte[] card : cards) {
            payload.chunk(card);
        }
        byte[] p = deflate ? Wire.deflate(payload.toByteArray()) : payload.toByteArray();
        return head(Window.CARDS, relay).u8(deflate ? 1 : 0).varint(cards.size()).put(p).toByteArray();
    }

    private static Bytes.Writer head(int version, byte[] relay) {
        return new Bytes.Writer().u8('W').u8(version).put(Window.NET).put(relay);
    }

    /** A MANIFEST's body, as relay/manifest.py writes it. */
    static byte[] body(Manifest.Entry... entries) {
        return body(Arrays.asList(entries));
    }

    static byte[] body(List<Manifest.Entry> entries) {
        Bytes.Writer w = new Bytes.Writer().u8(1).varint(entries.size());
        for (Manifest.Entry e : entries) {
            w.u8(e.kind).chunk(Bytes.utf8(e.text));
        }
        return w.toByteArray();
    }
}
