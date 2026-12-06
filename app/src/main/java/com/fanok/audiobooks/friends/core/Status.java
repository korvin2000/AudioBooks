package com.fanok.audiobooks.friends.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The plaintext of STATUS (friends-network.md 13): {@code st 1 ‖ book 6 ‖ pos 2 ‖ dt 1 ‖ fields}, st holding the
 * state (bits 7–6), the speed index (5–2), "fields follow" (1) and "left the app" (0). Read strictly, as a wrong key
 * yields garbage: the flag must agree with what follows, and the fields must end with the plaintext.
 */
public final class Status {

    public static final int TYPE = 1;
    /** Friends, everlasting. */
    public static final int FLAGS = 0x7C;
    public static final int IDLE = 0;
    public static final int PLAYING = 1;
    public static final int PAUSED = 2;
    public static final int FINISHED = 3;
    /** Field: the install number, 4 random bytes the backup does not carry. */
    public static final int INSTALL = 0x01;
    /** Field: what this app reads, 1 byte; bit 0 messages v1 ({@link Msg#FEATURE}). Advisory: sending never waits. */
    public static final int FEATURES = 0x02;
    /** The open status (PUBLIC): its type and flags (scope 0, lifetime class 6: 64 minutes); shown 25 minutes. */
    public static final int PUBLIC = 129, PUBLIC_FLAGS = 0x18;
    private static final long SHOWN_MS = 25 * 60_000;

    public final int state;
    /** Speed 0.5 + 0.1 × this index, 0…15. */
    public final int speed;
    public final boolean left;
    /** The ref of the book's card; 6 zero bytes for no book. */
    public final byte[] book;
    /** Where in the book, as a share of it, 0…65535. */
    public final int pos;
    /** Minutes the version runs ahead of the event: it happened at minute ver − dt. */
    public final int dt;
    public final List<Field> fields;

    public Status(int state, int speed, boolean left, byte[] book, int pos, int dt, List<Field> fields) {
        if (state >>> 2 != 0 || speed >>> 4 != 0 || book.length != 6 || pos >>> 16 != 0 || dt >>> 8 != 0) {
            throw new IllegalArgumentException("status out of range");
        }
        this.state = state;
        this.speed = speed;
        this.left = left;
        this.book = book;
        this.pos = pos;
        this.dt = dt;
        this.fields = Collections.unmodifiableList(new ArrayList<>(fields));
    }

    public byte[] encode() {
        int st = state << 6 | speed << 2 | (fields.isEmpty() ? 0 : 2) | (left ? 1 : 0);
        return Field.writeAll(new Bytes.Writer().u8(st).put(book).uint(pos, 2).u8(dt), fields).toByteArray();
    }

    public static Status decode(byte[] plain) throws TrException {
        return TrException.reading(() -> decodeStrictly(plain));
    }

    private static Status decodeStrictly(byte[] plain) throws TrException {
        Bytes.Reader r = new Bytes.Reader(plain);
        int st = r.u8();
        byte[] book = r.take(6);
        int pos = (int) r.uint(2);
        int dt = r.u8();
        List<Field> fields = Field.readAll(r);
        if (fields.isEmpty() == ((st & 2) != 0)) {
            throw new TrException("fields flag");
        }
        return new Status(st >>> 6, st >>> 2 & 15, (st & 1) != 0, book, pos, dt, fields);
    }

    /**
     * The same status open to all (PUBLIC, friends-network.md 13, «Сейчас в сети»): type 129, flags 0x18 (open, 64
     * minutes, no key), its body this plaintext unsealed with only the state, the book, the position and {@code dt}:
     * no speed, no fields (the install number stays among friends); one stream per owner, gone by itself in an hour.
     * A reader takes either shape.
     */
    public TrObject open(Keys keys, long ver) throws TrException {
        return TrObject.sign(keys, PUBLIC, PUBLIC_FLAGS, Bytes.NONE, ver,
                new Status(state, 0, left, book, pos, dt, Collections.<Field>emptyList()).encode());
    }

    /**
     * What an open status shows at wall time {@code wall} (epoch ms): it, or null when it is none, has expired, says
     * "left" or nothing plays (state 0, no book), or its event is over 25 minutes old.
     */
    public static Status shown(TrObject o, long wall) {
        if (o.type != PUBLIC || o.key.length != 0 || o.expired(TrObject.minute(wall / 1000))) {
            return null;
        }
        try {
            Status s = decode(o.body);
            boolean book = !java.util.Arrays.equals(s.book, new byte[6]);
            return s.left || s.state == IDLE || !book || wall - at(o, s) > SHOWN_MS ? null : s;
        } catch (TrException e) {
            return null;
        }
    }

    /** When the event of status {@code s} in {@code o} happened: minute {@code ver − dt}, as epoch ms. */
    public static long at(TrObject o, Status s) {
        return (TrObject.EPOCH + (o.ver - s.dt) * 60) * 1000;
    }

    /** The STATUS object of {@code keys}' owner, sealed for his friends with his group key. */
    public TrObject seal(Keys keys, long ver, byte[] salt) throws TrException {
        byte[] body = Cipher.seal(keys.group(Keys.GROUP_EPOCH), Keys.GROUP_EPOCH, salt, ver, encode());
        return TrObject.sign(keys, TYPE, FLAGS, Bytes.NONE, ver, body);
    }

    /** The status in {@code o}, a verified STATUS whose owner's group key of {@code epoch} is {@code group}. */
    public static Status open(TrObject o, int epoch, byte[] group) throws TrException {
        if (o.type != TYPE) {
            throw new TrException("not a status");
        }
        return decode(Cipher.open(group, epoch, o.ver, o.body));
    }
}
