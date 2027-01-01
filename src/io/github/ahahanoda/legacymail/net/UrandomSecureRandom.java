package io.github.ahahanoda.legacymail.net;

import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.SecureRandom;

/**
 * Reads /dev/urandom directly. The platform SecureRandom of old Android releases
 * is known to be weakly seeded, so it is not used for TLS key material.
 */
public final class UrandomSecureRandom extends SecureRandom {
    private static final long serialVersionUID = 1L;
    private static DataInputStream in;

    public void nextBytes(byte[] bytes) {
        synchronized (UrandomSecureRandom.class) {
            try {
                if (in == null) {
                    in = new DataInputStream(new FileInputStream("/dev/urandom"));
                }
                in.readFully(bytes);
            } catch (IOException e) {
                throw new IllegalStateException("/dev/urandom: " + e.getMessage());
            }
        }
    }

    public byte[] generateSeed(int n) {
        byte[] b = new byte[n];
        nextBytes(b);
        return b;
    }

    public void setSeed(byte[] seed) {
    }

    public void setSeed(long seed) {
    }
}
