package com.fanok.audiobooks.friends;

import android.content.Context;
import com.fanok.audiobooks.friends.core.Identity;
import com.fanok.audiobooks.friends.core.Keys;
import com.fanok.audiobooks.friends.core.Sync;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.SecureRandom;

/**
 * This install's identity (friends-network.md 14): the master secret, nickname, code number and version counter live
 * in the database, so a restored backup keeps them; the install number (4 random bytes) lives in a file of
 * {@code noBackupFilesDir}, so a restored install gets a new one and knows it was restored. Worker thread only.
 */
final class Me {

    private static final String INSTALL = "friends.install";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** The install number, and whether it is new (the file was missing and is not written yet). */
    final byte[] install;
    final boolean fresh;
    private final File file;
    private boolean kept;

    private Me(File file, byte[] install, boolean fresh) {
        this.file = file;
        this.install = install;
        this.fresh = fresh;
        this.kept = !fresh;
    }

    /** This install's number as stored, or a new one that {@link #commit} keeps. */
    static Me open(Context app) throws IOException {
        File file = new File(app.getNoBackupFilesDir(), INSTALL);
        byte[] id = new byte[4];
        if (file.length() == 4) {
            try (FileInputStream in = new FileInputStream(file)) {
                if (in.read(id) == 4) {
                    return new Me(file, id, false);
                }
            }
        }
        RANDOM.nextBytes(id);
        return new Me(file, id, true);
    }

    /** Keeps a new number: after joining, or once a restored install has caught up with the store. */
    void commit() {
        if (kept) {
            return;
        }
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(install);
            out.getFD().sync();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (!tmp.renameTo(file)) {
            throw new UncheckedIOException(new IOException("install number not stored"));
        }
        kept = true;
    }

    /** The keys of the identity in {@code db}; null before joining. */
    static Keys keys(Db db) {
        byte[] master = db.value(Sync.MASTER);
        return master == null || master.length != 32 ? null : new Keys(master);
    }

    /** A new identity named {@code nick}. */
    static Keys create(Db db, String nick) {
        byte[] master = new byte[32];
        RANDOM.nextBytes(master);
        Sync.create(db, master, nick);
        return new Keys(master);
    }

    /** The proof of work the node asks of a new identity, found once (seconds of work) and stored. */
    static void prove(Db db, Keys keys) throws InterruptedException {
        if (db.value(Sync.POW) == null) {
            db.value(Sync.POW, Identity.solve(keys.pk, Identity.POW_BITS));
        }
    }
}
