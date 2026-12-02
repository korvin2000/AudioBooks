package com.fanok.audiobooks.friends.core;

/**
 * Data that break TR/1 or its limits: malformed or truncated bytes, trailing bytes, a message over its size, a key
 * that yields no secret. A wrong argument of the app's own making is an {@link IllegalArgumentException} instead.
 */
public final class TrException extends Exception {

    TrException(String message) {
        super(message);
    }
}
