package com.github.akabilih.ncupload.net;

import com.github.akabilih.ncupload.bc.cert.X509CertificateHolder;
import com.github.akabilih.ncupload.bc.util.encoders.Base64;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The root certificates the app trusts. We never use the camera's own (outdated) trust store.
 * By default this is ISRG Root X1 and X2 (Let's Encrypt), bundled as resources.
 */
public final class TrustStore {
    private final List<X509CertificateHolder> anchors;

    public TrustStore(List<X509CertificateHolder> anchors) {
        this.anchors = Collections.unmodifiableList(new ArrayList<X509CertificateHolder>(anchors));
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
        return new TrustStore(list);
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
