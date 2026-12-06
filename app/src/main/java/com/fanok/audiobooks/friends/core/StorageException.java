package com.fanok.audiobooks.friends.core;

/**
 * The phone's own storage ({@link Sync.Local}) failed: never an object's fault, so never quarantined; the transaction
 * it was in is undone and the round ends with it. A {@link Sync.Local} throws it itself, typed where the failure
 * happens (the database wraps its own exceptions and failed results); anything else an object's reading throws is
 * that object's ({@link Sync}'s quarantine).
 */
public final class StorageException extends RuntimeException {

    public StorageException(Throwable cause) {
        super(cause);
    }

    public StorageException(String message) {
        super(message);
    }
}
