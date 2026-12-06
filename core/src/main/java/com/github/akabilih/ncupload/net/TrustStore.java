package com.github.akabilih.ncupload.net;

import com.github.akabilih.ncupload.bc.cert.X509CertificateHolder;
import com.github.akabilih.ncupload.bc.asn1.x500.X500Name;
import com.github.akabilih.ncupload.bc.util.encoders.Base64;
import com.github.akabilih.ncupload.bc.util.encoders.Hex;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The root certificates the app trusts. We never use the camera's own (outdated) trust store.
 * By default this is ISRG Root X1 and X2 (Let's Encrypt), bundled as resources.
 */
public final class TrustStore {
    /**
     * The lazily loaded roots, written by tools/update-roots.ps1: one file (0.8.3: 113 files cost ~40 KB of zip and
     * signature entries in the APK, and the camera's /data partition is only ~0.9 MB). Each entry: SHA-256 of the
     * DER subject (32 bytes), the DER length (2 bytes, big-endian), the DER certificate.
     */
    static final String LAZY_FILE = "/com/github/akabilih/ncupload/net/roots/ROOTS.BIN";

    private final List<X509CertificateHolder> anchors;
    private final boolean lazy;
    private final Map<String, List<X509CertificateHolder>> lazyCache = new HashMap<String, List<X509CertificateHolder>>();

    public TrustStore(List<X509CertificateHolder> anchors) {
        this(anchors, false);
    }

    private TrustStore(List<X509CertificateHolder> anchors, boolean lazy) {
        this.anchors = Collections.unmodifiableList(new ArrayList<X509CertificateHolder>(anchors));
        this.lazy = lazy;
    }

    public List<X509CertificateHolder> getAnchors() {
        return anchors;
    }

    /** ISRG Root X1 + X2, from the jar's resources. */
    public static TrustStore letsEncrypt() throws IOException {
        List<X509CertificateHolder> list = new ArrayList<X509CertificateHolder>();
        list.addAll(readPem(resource("ISRG_Root_X1.pem")));
        list.addAll(readPem(resource("ISRG_Root_X2.pem")));
        return new TrustStore(list);
    }

    /**
     * What the app trusts: Let's Encrypt (ISRG X1/X2) plus Sectigo's USERTrust RSA/ECC roots, because my
     * Nextcloud's certificate chains up to USERTrust RSA. Exported from the Windows root store; the SHA-256 in
     * each file matches Sectigo's published fingerprint.
     */
    public static TrustStore bundled() throws IOException {
        List<X509CertificateHolder> list = new ArrayList<X509CertificateHolder>(letsEncrypt().getAnchors());
        for (String name : new String[]{"USERTrust_RSA.pem", "USERTrust_ECC.pem"})
            list.addAll(readPem(resource(name)));
        return new TrustStore(list, true);
    }

    /**
     * Trusted roots whose subject is {@code subject}: the explicit anchors, plus (for {@link #bundled()}) the root
     * of that name from the lazily loaded set, which is read from the APK only when a chain needs it.
     */
    public synchronized List<X509CertificateHolder> candidatesFor(X500Name subject) {
        List<X509CertificateHolder> out = new ArrayList<X509CertificateHolder>();
        for (X509CertificateHolder a : anchors)
            if (a.getSubject().equals(subject))
                out.add(a);
        if (lazy) {
            try {
                String key = subjectKey(subject);
                List<X509CertificateHolder> found = lazyCache.get(key);
                if (found == null) {
                    found = new ArrayList<X509CertificateHolder>();
                    for (byte[] der : lazyRoots(key))
                        found.add(new X509CertificateHolder(der));
                    lazyCache.put(key, found);
                }
                for (X509CertificateHolder c : found)
                    if (!out.contains(c))
                        out.add(c);
            } catch (Exception e) {
                // unreadable resource: behave as if the root were not bundled
            }
        }
        return out;
    }

    /** The DER roots in ROOTS.BIN whose subject key is {@code key} (hex), read in one pass. */
    static List<byte[]> lazyRoots(String key) throws IOException {
        List<byte[]> out = new ArrayList<byte[]>();
        InputStream raw = TrustStore.class.getResourceAsStream(LAZY_FILE);
        if (raw == null)
            return out;
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(raw));
        try {
            byte[] k = new byte[32];
            while (true) {
                try {
                    in.readFully(k);
                } catch (java.io.EOFException end) {
                    break;
                }
                int len = in.readUnsignedShort();
                if (Hex.toHexString(k).equals(key)) {
                    byte[] der = new byte[len];
                    in.readFully(der);
                    out.add(der);
                } else {
                    long left = len;
                    while (left > 0) {
                        long n = in.skip(left);
                        if (n <= 0)
                            throw new java.io.EOFException("ROOTS.BIN is cut short");
                        left -= n;
                    }
                }
            }
        } finally {
            in.close();
        }
        return out;
    }

    /** Lower-case hex SHA-256 of the DER-encoded subject name; also used by tools/update-roots.ps1. */
    static String subjectKey(X500Name subject) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return Hex.toHexString(md.digest(subject.getEncoded("DER")));
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0)
                out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /** Only the lazily loaded roots (for tests). */
    static TrustStore lazyOnly() {
        return new TrustStore(new ArrayList<X509CertificateHolder>(), true);
    }

    public TrustStore plus(List<X509CertificateHolder> extra) {
        List<X509CertificateHolder> list = new ArrayList<X509CertificateHolder>(anchors);
        list.addAll(extra);
        return new TrustStore(list);
    }

    private static InputStream resource(String name) throws IOException {
        // Absolute path: R8 may move or rename this class in the APK.
        InputStream in = TrustStore.class.getResourceAsStream("/com/github/akabilih/ncupload/net/" + name);
        if (in == null)
            throw new IOException("Missing bundled certificate " + name);
        return in;
    }

    /** Reads every "BEGIN CERTIFICATE" block from a PEM stream. */
    public static List<X509CertificateHolder> readPem(InputStream in) throws IOException {
        List<X509CertificateHolder> result = new ArrayList<X509CertificateHolder>();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "US-ASCII"));
        try {
            StringBuilder b64 = null;
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.equals("-----BEGIN CERTIFICATE-----")) {
                    b64 = new StringBuilder();
                } else if (line.equals("-----END CERTIFICATE-----")) {
                    if (b64 != null)
                        result.add(new X509CertificateHolder(Base64.decode(b64.toString())));
                    b64 = null;
                } else if (b64 != null) {
                    b64.append(line);
                }
            }
        } finally {
            reader.close();
        }
        return result;
    }
}
