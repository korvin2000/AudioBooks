package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A field {@code type 1 ‖ length varint ‖ value} closing an IDENTITY or STATUS. Fields keep their order, and a type
 * this app does not know is kept as it came, so a newer app's fields survive an older one.
 */
public final class Field {

    public final int type;
    public final byte[] value;

    public Field(int type, byte[] value) {
        if (type < 0 || type > 255) {
            throw new IllegalArgumentException("field type " + type);
        }
        this.type = type;
        this.value = value;
    }

    /** The value of the first field of {@code type}, or null. */
    public static byte[] find(List<Field> fields, int type) {
        for (Field f : fields) {
            if (f.type == type) {
                return f.value;
            }
        }
        return null;
    }

    /** Fields to the end of {@code r}. */
    static List<Field> readAll(Bytes.Reader r) throws TrException {
        List<Field> out = new ArrayList<>();
        while (!r.done()) {
            out.add(new Field(r.u8(), r.take(r.varint())));
        }
        return Collections.unmodifiableList(out);
    }

    static Bytes.Writer writeAll(Bytes.Writer w, List<Field> fields) {
        for (Field f : fields) {
            w.u8(f.type).chunk(f.value);
        }
        return w;
    }
}
