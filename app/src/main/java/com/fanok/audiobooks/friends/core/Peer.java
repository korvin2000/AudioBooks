package com.fanok.audiobooks.friends.core;

/**
 * What this phone knows of one person it has a friendship state with: the two halves of the friendship (my LINK to
 * them, theirs to me), their group key and their last STATUS read with it. A row of the local state, changed only by
 * {@link Sync} on its thread.
 */
public final class Peer {

    public static final int NONE = 0, FRIEND = 1, INCOMING = 2, OUTGOING = 3;

    public final byte[] pk;
    /** My half: whether it says yes (what the user wants, sealed or not), its version once sealed (0 never). */
    public boolean out;
    public long outVer;
    /** The code secret my next LINK carries (0 none); whether my LINK waits to be sealed. */
    public int code;
    public boolean dirty;
    /** Their half: whether it says yes, its version (0 none), the version the user declined (0 none). */
    public boolean in;
    public long inVer;
    public long declined;
    /** Their group key from their LINK, null without one. */
    public int epoch;
    public byte[] group;
    /** Their last STATUS read with that key: its version (0 none), state, book ref, share 0…65535, Unix seconds of
     *  the event, "left the app". */
    public long statusVer;
    public int state;
    public byte[] book = new byte[6];
    public int pos;
    public long at;
    public boolean left;
    /** The name the user gave them here, "" for none. */
    public String alias = "";

    public Peer(byte[] pk) {
        this.pk = pk;
    }

    public int relation() {
        return out ? in ? FRIEND : OUTGOING : in && inVer != declined ? INCOMING : NONE;
    }

    /** Forgets what they shared: their key and status. */
    void forget() {
        group = null;
        epoch = 0;
        statusVer = 0;
        state = 0;
        book = new byte[6];
        pos = 0;
        at = 0;
        left = false;
    }
}
