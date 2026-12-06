package com.github.akabilih.ncupload.config;

import com.github.akabilih.ncupload.bc.crypto.InvalidCipherTextException;
import com.github.akabilih.ncupload.bc.crypto.engines.AESEngine;
import com.github.akabilih.ncupload.bc.crypto.modes.GCMBlockCipher;
import com.github.akabilih.ncupload.bc.crypto.modes.GCMModeCipher;
import com.github.akabilih.ncupload.bc.crypto.params.AEADParameters;
import com.github.akabilih.ncupload.bc.crypto.params.KeyParameter;
import com.github.akabilih.ncupload.bc.util.encoders.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.security.SecureRandom;

/**
 * Encrypts the app passwords stored in config.json: AES-256-GCM (BouncyCastle's own code: javax GCM needs API 19)
 * with a random 12-byte nonce per value, written as {@code "v1:" + base64(nonce || ciphertext+tag)}.
 * <p>
 * The key is 32 random bytes in KEY.BIN, created on first run in the app's private storage (never on the card).
 * API 16 has no AndroidKeyStore for app keys (that needs API 18), so the key sits next to the config: this protects
 * a copied config.json or backup, not a camera where someone has root (Tweak / ADB can read both files).
 */
public final class SecretBox {
    public static final String PREFIX = "v1:";
    private static final int NONCE = 12;
    private static final int TAG_BITS = 128;

    private final byte[] key;
    private final SecureRandom random = new SecureRandom();

    public SecretBox(byte[] key) {
        if (key.length != 32)
            throw new IllegalArgumentException("key must be 32 bytes");
        this.key = key.clone();
    }

    /** Loads the key from {@code keyFile}, or creates it (32 random bytes) if it does not exist yet. */
    public static SecretBox loadOrCreate(File keyFile) throws IOException {
        if (keyFile.isFile()) {
            byte[] k = new byte[32];
            InputStream in = new FileInputStream(keyFile);
            try {
                int got = 0;
                while (got < 32) {
                    int n = in.read(k, got, 32 - got);
                    if (n < 0)
                        throw new IOException(keyFile + " is shorter than 32 bytes");
                    got += n;
                }
            } finally {
                in.close();
            }
            return new SecretBox(k);
        }
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        File dir = keyFile.getAbsoluteFile().getParentFile();
        if (dir != null && !dir.isDirectory())
            dir.mkdirs();
        FileOutputStream out = new FileOutputStream(keyFile);
        try {
            out.write(k);
            out.flush();
            out.getFD().sync();
        } finally {
            out.close();
        }
        return new SecretBox(k);
    }

    public String encrypt(String plain) {
        try {
            byte[] nonce = new byte[NONCE];
            random.nextBytes(nonce);
            byte[] in = plain.getBytes("UTF-8");
            GCMModeCipher c = GCMBlockCipher.newInstance(AESEngine.newInstance());
            c.init(true, new AEADParameters(new KeyParameter(key), TAG_BITS, nonce));
            byte[] out = new byte[NONCE + c.getOutputSize(in.length)];
            System.arraycopy(nonce, 0, out, 0, NONCE);
            int n = c.processBytes(in, 0, in.length, out, NONCE);
            c.doFinal(out, NONCE + n);
            return PREFIX + new String(Base64.encode(out), "US-ASCII");
        } catch (InvalidCipherTextException e) {
            throw new IllegalStateException(e);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @throws IOException if the value is not ours, was changed, or the key is different */
    public String decrypt(String sealed) throws IOException {
        if (sealed == null || !sealed.startsWith(PREFIX))
            throw new IOException("not an encrypted value");
        try {
            byte[] all = Base64.decode(sealed.substring(PREFIX.length()));
            if (all.length < NONCE + TAG_BITS / 8)
                throw new IOException("encrypted value too short");
            byte[] nonce = new byte[NONCE];
            System.arraycopy(all, 0, nonce, 0, NONCE);
            GCMModeCipher c = GCMBlockCipher.newInstance(AESEngine.newInstance());
            c.init(false, new AEADParameters(new KeyParameter(key), TAG_BITS, nonce));
            byte[] out = new byte[c.getOutputSize(all.length - NONCE)];
            int n = c.processBytes(all, NONCE, all.length - NONCE, out, 0);
            n += c.doFinal(out, n);
            return new String(out, 0, n, "UTF-8");
        } catch (InvalidCipherTextException e) {
            throw new IOException("encrypted value was changed or the key is different");
        } catch (RuntimeException e) {
            throw new IOException("encrypted value unreadable: " + e.getClass().getSimpleName());
        }
    }
}
