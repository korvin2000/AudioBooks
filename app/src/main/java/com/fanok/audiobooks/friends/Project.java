package com.fanok.audiobooks.friends;

import androidx.annotation.Nullable;

/** The project's identity, whose pinned key alone signs the list of entries that counts (MANIFEST). */
final class Project {

    /**
     * The project's Ed25519 public key in hex ({@code python relay/manifest.py show}); its secret half stays with the
     * owner. Were it all zeros, no MANIFEST would be accepted and the signed list of entries would be inactive.
     */
    static final String PROJECT_PK = "088deb4fd5c494e5266c78a96ab14d14f9db9eeae01e92dc4e605f9983dfe14d";

    private Project() {
    }

    /** The pinned key, null while it is the placeholder. */
    @Nullable
    static byte[] key() {
        byte[] pk = Books.bytes(PROJECT_PK);
        return pk.length != 32 || java.util.Arrays.equals(pk, new byte[32]) ? null : pk;
    }
}
