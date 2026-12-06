package com.fanok.audiobooks.friends.core;

import java.util.Arrays;
import org.bouncycastle.crypto.engines.ChaCha7539Engine;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.crypto.params.ParametersWithIV;

/**
 * The body of a scope 1 or 2 object (ANDROID.md 4.1):
 * {@code epoch 1 ‖ salt 4 ‖ ChaCha20(key, nonce = salt ‖ ver as 8 bytes BE, block counter 0) XOR plaintext}. There is
 * no tag: the object's signature covers the ciphertext, so open only a body whose signature verified.
 */
public final class Cipher {

    private Cipher() {
    }

    /** Seals with {@code salt}, which the caller keeps distinct within a publication sharing one version. */
    public static byte[] seal(byte[] key, int epoch, byte[] salt, long ver, byte[] plain) {
        if (salt.length != 4) {
            throw new IllegalArgumentException("salt of 4 bytes");
        }
        return new Bytes.Writer().u8(epoch).put(salt).put(xor(key, salt, ver, plain)).toByteArray();
    }

    /** The plaintext of {@code body} of version {@code ver}, sealed with {@code key} of {@code epoch}. */
    public static byte[] open(byte[] key, int epoch, long ver, byte[] body) throws TrException {
        return TrException.reading(() -> openStrictly(key, epoch, ver, body));
    }

    private static byte[] openStrictly(byte[] key, int epoch, long ver, byte[] body) throws TrException {
        if (body.length < 5) {
            throw new TrException("truncated");
        }
        if ((body[0] & 0xff) != epoch) {
            throw new TrException("sealed in another epoch");
        }
        return xor(key, Arrays.copyOfRange(body, 1, 5), ver, Arrays.copyOfRange(body, 5, body.length));
    }

    private static byte[] xor(byte[] key, byte[] salt, long ver, byte[] in) {
        byte[] nonce = new Bytes.Writer().put(salt).uint(ver, 8).toByteArray();
        ChaCha7539Engine chacha = new ChaCha7539Engine();
        chacha.init(true, new ParametersWithIV(new KeyParameter(key), nonce));
        byte[] out = new byte[in.length];
        chacha.processBytes(in, 0, in.length, out, 0);
        return out;
    }
}
