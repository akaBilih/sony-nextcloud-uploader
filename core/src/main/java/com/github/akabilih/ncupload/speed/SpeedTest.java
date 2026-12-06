package com.github.akabilih.ncupload.speed;

import com.github.akabilih.ncupload.bc.crypto.modes.AEADCipher;
import com.github.akabilih.ncupload.bc.crypto.BlockCipher;
import com.github.akabilih.ncupload.bc.crypto.digests.SHA1Digest;
import com.github.akabilih.ncupload.bc.crypto.engines.AESEngine;
import com.github.akabilih.ncupload.bc.crypto.macs.HMac;
import com.github.akabilih.ncupload.bc.crypto.modes.CBCBlockCipher;
import com.github.akabilih.ncupload.bc.crypto.modes.ChaCha20Poly1305;
import com.github.akabilih.ncupload.bc.crypto.modes.GCMBlockCipher;
import com.github.akabilih.ncupload.bc.crypto.params.AEADParameters;
import com.github.akabilih.ncupload.bc.crypto.params.KeyParameter;
import com.github.akabilih.ncupload.bc.crypto.params.ParametersWithIV;
import com.github.akabilih.ncupload.net.CertificateValidationException;
import com.github.akabilih.ncupload.webdav.WebDavClient;

import java.io.File;
import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * Measurements only (0.2.1): why does an upload go at ~0.2 MB/s? Splits the time between reading the card,
 * encrypting in Java (BouncyCastle, as its TLS code does) or with the platform's native crypto, and the network.
 * Writes nothing on the card; the network test only touches {@code <folder>/_speedtest/} on the server.
 * Durations use System.nanoTime().
 */
public final class SpeedTest {
    /** Crypto tests work on records like TLS: 16 KB at a time. */
    static final int RECORD = 16 * 1024;

    private SpeedTest() {
    }

    // --- card -----------------------------------------------------------------------------------

    /** Reads the whole file with a 64 KB buffer. */
    public static String cardRead(File f) {
        byte[] buf = new byte[64 * 1024];
        long t0 = System.nanoTime();
        long n = 0;
        try {
            InputStream in = new FileInputStream(f);
            try {
                int r;
                while ((r = in.read(buf)) > 0)
                    n += r;
            } finally {
                in.close();
            }
        } catch (IOException e) {
            return "card read " + f.getName() + ": FAILED " + e;
        }
        return "card read " + f.getName() + " (" + mb(n) + ", 64 KB buffer): " + rate(n, System.nanoTime() - t0);
    }

    // --- crypto -----------------------------------------------------------------------------------

    /** Encrypts {@code totalBytes} in 16 KB records with each cipher and reports MB/s. */
    public static void crypto(int totalBytes, List<String> out) {
        byte[] data = new byte[RECORD];
        byte[] outBuf = new byte[RECORD + 64];
        for (int i = 0; i < data.length; i++)
            data[i] = (byte) (i * 31);
        byte[] key16 = new byte[16];
        byte[] key32 = new byte[32];
        byte[] nonce12 = new byte[12];
        int records = Math.max(1, totalBytes / RECORD);

        try {
            ChaCha20Poly1305 c = new ChaCha20Poly1305();
            out.add(aead("BC ChaCha20-Poly1305", c, new AEADParameters(new KeyParameter(key32), 128, nonce12), data, outBuf, records));
        } catch (Throwable e) {
            out.add("BC ChaCha20-Poly1305: FAILED " + e);
        }
        try {
            AEADCipher g = GCMBlockCipher.newInstance(AESEngine.newInstance());
            out.add(aead("BC AES-128-GCM", g, new AEADParameters(new KeyParameter(key16), 128, nonce12), data, outBuf, records));
        } catch (Throwable e) {
            out.add("BC AES-128-GCM: FAILED " + e);
        }
        try {
            BlockCipher cbc = CBCBlockCipher.newInstance(AESEngine.newInstance());
            HMac mac = new HMac(new SHA1Digest());
            byte[] macOut = new byte[mac.getMacSize()];
            mac.init(new KeyParameter(new byte[20]));
            long t0 = System.nanoTime();
            for (int r = 0; r < records; r++) {
                cbc.init(true, new ParametersWithIV(new KeyParameter(key16), new byte[16]));
                mac.update(data, 0, data.length);
                mac.doFinal(macOut, 0);
                for (int off = 0; off < data.length; off += 16)
                    cbc.processBlock(data, off, outBuf, off);
            }
            out.add("BC AES-128-CBC + HMAC-SHA1: " + rate((long) records * RECORD, System.nanoTime() - t0));
        } catch (Throwable e) {
            out.add("BC AES-128-CBC + HMAC-SHA1: FAILED " + e);
        }
        platform("AES/CBC/NoPadding", false, key16, data, records, out);
        platform("AES/GCM/NoPadding", true, key16, data, records, out);
        try {
            javax.crypto.Mac m = javax.crypto.Mac.getInstance("HmacSHA1");
            m.init(new javax.crypto.spec.SecretKeySpec(new byte[20], "HmacSHA1"));
            long t0 = System.nanoTime();
            for (int r = 0; r < records; r++) {
                m.update(data);
                m.doFinal();
            }
            out.add("platform HmacSHA1 (" + m.getProvider().getName() + "): " + rate((long) records * RECORD, System.nanoTime() - t0));
        } catch (Throwable e) {
            out.add("platform HmacSHA1: not available (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static String aead(String name, AEADCipher c, AEADParameters p, byte[] data, byte[] out, int records) throws Exception {
        long t0 = System.nanoTime();
        for (int r = 0; r < records; r++) {
            byte[] nonce = p.getNonce().clone();
            nonce[0] = (byte) r;
            nonce[1] = (byte) (r >> 8); // a fresh nonce per record, as TLS does
            c.init(true, new AEADParameters(p.getKey(), p.getMacSize(), nonce));
            int n = c.processBytes(data, 0, data.length, out, 0);
            c.doFinal(out, n);
        }
        return name + ": " + rate((long) records * RECORD, System.nanoTime() - t0);
    }

    /** javax.crypto through whatever provider the platform gives (OpenSSL-backed on Android 4.x). */
    private static void platform(String transformation, boolean gcm, byte[] key, byte[] data, int records, List<String> out) {
        try {
            javax.crypto.Cipher c = javax.crypto.Cipher.getInstance(transformation);
            javax.crypto.spec.SecretKeySpec k = new javax.crypto.spec.SecretKeySpec(key, "AES");
            long t0 = System.nanoTime();
            for (int r = 0; r < records; r++) {
                byte[] iv = new byte[gcm ? 12 : 16];
                iv[0] = (byte) r;
                iv[1] = (byte) (r >> 8);
                if (gcm)
                    c.init(javax.crypto.Cipher.ENCRYPT_MODE, k, gcmSpec(iv));
                else
                    c.init(javax.crypto.Cipher.ENCRYPT_MODE, k, new javax.crypto.spec.IvParameterSpec(iv));
                c.doFinal(data);
            }
            out.add("platform " + transformation + " (" + c.getProvider().getName() + "): "
                    + rate((long) records * RECORD, System.nanoTime() - t0));
        } catch (Throwable e) {
            out.add("platform " + transformation + ": not available (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** GCMParameterSpec only exists from API 19; by reflection so this class loads on API 16. */
    private static java.security.spec.AlgorithmParameterSpec gcmSpec(byte[] iv) throws Exception {
        Class<?> cls = Class.forName("javax.crypto.spec.GCMParameterSpec");
        return (java.security.spec.AlgorithmParameterSpec) cls.getConstructor(int.class, byte[].class).newInstance(128, iv);
    }

    // --- network -----------------------------------------------------------------------------------

    /**
     * PUTs {@code f} to {@code remote} (which must be under a _speedtest folder), reports the time until the last
     * byte left (send MB/s) and in total, then DELETEs it.
     */
    public static String upload(String label, WebDavClient dav, final File f, String folder, String remote) {
        if (!remote.contains("/_speedtest/"))
            throw new IllegalArgumentException("speed test files only go to a _speedtest folder");
        final long size = f.length();
        final long[] lastByte = new long[1];
        final long t0 = System.nanoTime();
        WebDavClient.Body body = new WebDavClient.Body() {
            public InputStream open() throws IOException {
                return new FilterInputStream(new FileInputStream(f)) {
                    long sent;

                    @Override
                    public int read(byte[] b, int off, int len) throws IOException {
                        int n = super.read(b, off, len);
                        if (n > 0 && (sent += n) >= size)
                            lastByte[0] = System.nanoTime();
                        return n;
                    }
                };
            }

            public long length() {
                return size;
            }
        };
        try {
            dav.mkdirs(folder);
            dav.put(remote, body, 0);
            long total = System.nanoTime() - t0;
            long send = lastByte[0] > 0 ? lastByte[0] - t0 : total;
            String deleted;
            try {
                dav.delete(remote);
                deleted = "deleted";
            } catch (Exception e) {
                deleted = "DELETE failed: " + e.getMessage();
            }
            return label + ": " + mb(size) + " sent " + rate(size, send) + "; with reply + size check "
                    + String.format(Locale.US, "%.1f s", total / 1e9) + " (" + deleted + ")";
        } catch (CertificateValidationException e) {
            return label + ": certificate rejected: " + e.getMessage();
        } catch (Exception e) {
            return label + ": FAILED " + e;
        }
    }

    // --- helpers ------------------------------------------------------------------------------------

    public static String mb(long bytes) {
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    static String rate(long bytes, long nanos) {
        double s = nanos / 1e9;
        return String.format(Locale.US, "%.2f MB/s (%.1f s)", s <= 0 ? 0 : bytes / 1048576.0 / s, s);
    }

    /** Heap in use / max, for the log. */
    public static String heap() {
        Runtime rt = Runtime.getRuntime();
        return "heap: " + mb(rt.totalMemory() - rt.freeMemory()) + " used, " + mb(rt.totalMemory()) + " allocated, "
                + mb(rt.maxMemory()) + " max";
    }
}
