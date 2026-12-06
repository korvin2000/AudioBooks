package com.fanok.audiobooks.friends.core;

/**
 * Data that break TR/1 or its limits: malformed or truncated bytes, trailing bytes, a message over its size, a key
 * that yields no secret. A wrong argument of the app's own making is an {@link IllegalArgumentException} instead.
 */
public final class TrException extends Exception {

    TrException(String message) {
        super(message);
    }

    /** Reading someone else's bytes. */
    interface Reading<T> {
        T read() throws TrException;
    }

    /**
     * Reads with {@code r}, which may only fail as a TrException: anything else a decoder throws on strange bytes (a
     * library's argument check, a bug) is one too, so such an object is skipped where it is read, never retried, and
     * nothing it would have written is written. The storage's own failures never pass through here.
     */
    static <T> T reading(Reading<T> r) throws TrException {
        try {
            return r.read();
        } catch (RuntimeException e) {
            throw new TrException("unreadable: " + e);
        }
    }
}
