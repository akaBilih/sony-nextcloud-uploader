package com.github.akabilih.ncupload.net;

import com.github.akabilih.ncupload.bc.cert.X509CertificateHolder;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Experiment (stage 0): the platform's own TLS stack (native OpenSSL on Android), but with TLS 1.2/1.1
 * switched on explicitly and with OUR trust decision: the same {@link CertificateValidator} as the
 * BouncyCastle client (bundled roots, camera clock, hostname). Android 4.1 supports TLS 1.2 but leaves it
 * disabled, and does not trust ISRG Root X1; this fixes both while keeping the fast native crypto.
 */
public final class NativeTlsConnection implements HttpClient.Transport, HttpClient.Abortable {
    private final SSLSocket ssl;
    private final Socket raw;
    private final List<X509CertificateHolder> chain;
    private long validationMs;

    private NativeTlsConnection(SSLSocket ssl, Socket raw, List<X509CertificateHolder> chain) {
        this.ssl = ssl;
        this.raw = raw;
        this.chain = chain;
    }

    public static NativeTlsConnection open(Connector connector, final String host, int port, TrustStore trust,
                                           final Date now, int timeoutMs)
            throws IOException, CertificateValidationException {
        final CertificateValidator validator = new CertificateValidator(trust);
        final List<X509CertificateHolder> seen = new ArrayList<X509CertificateHolder>();
        final CertificateValidationException[] rejected = new CertificateValidationException[1];
        final long[] validationMs = new long[1];

        X509TrustManager tm = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] certs, String authType) throws CertificateException {
                throw new CertificateException("not a server");
            }

            @Override
            public void checkServerTrusted(X509Certificate[] certs, String authType) throws CertificateException {
                seen.clear();
                try {
                    for (X509Certificate c : certs)
                        seen.add(new X509CertificateHolder(c.getEncoded()));
                } catch (IOException e) {
                    throw new CertificateException("Unreadable certificate: " + e.getMessage());
                }
                long vStart = Clock.ms();
                try {
                    validator.validate(seen, host, now);
                } catch (CertificateValidationException e) {
                    rejected[0] = e;
                    throw new CertificateException(e.getMessage());
                } finally {
                    validationMs[0] = Clock.ms() - vStart;
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };

        Socket raw = connector.connect(host, port, timeoutMs);
        SSLSocket ssl = null;
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{tm}, null);
            ssl = (SSLSocket) ctx.getSocketFactory().createSocket(raw, host, port, true);
            ssl.setSoTimeout(timeoutMs);
            ssl.setEnabledProtocols(modernProtocols(ssl.getSupportedProtocols()));
            enableSni(ssl, host);
            ssl.startHandshake();
            NativeTlsConnection c = new NativeTlsConnection(ssl, raw, new ArrayList<X509CertificateHolder>(seen));
            c.validationMs = validationMs[0];
            return c;
        } catch (IOException e) {
            closeQuietly(ssl != null ? ssl : raw);
            if (rejected[0] != null)
                throw rejected[0];
            throw e;
        } catch (Exception e) {
            closeQuietly(ssl != null ? ssl : raw);
            throw new IOException("TLS setup failed: " + e, e);
        }
    }

    /** TLS 1.3/1.2/1.1 if the platform has them; never SSLv3 or TLS 1.0 unless nothing else exists. */
    static String[] modernProtocols(String[] supported) {
        List<String> out = new ArrayList<String>();
        for (String p : supported)
            if (p.equals("TLSv1.3") || p.equals("TLSv1.2") || p.equals("TLSv1.1"))
                out.add(p);
        if (out.isEmpty())
            for (String p : supported)
                if (p.equals("TLSv1"))
                    out.add(p);
        return out.toArray(new String[out.size()]);
    }

    /** Android's OpenSSLSocketImpl only sends SNI when told to; the method is not public API. */
    private static void enableSni(SSLSocket ssl, String host) {
        try {
            ssl.getClass().getMethod("setHostname", String.class).invoke(ssl, host);
        } catch (Throwable e) {
            // not Android, or no such method: the JDK sends SNI by itself
        }
    }

    /** Time spent in our certificate validation during the handshake. */
    public long getValidationMs() {
        return validationMs;
    }

    public String getProtocolVersion() {
        return ssl.getSession().getProtocol();
    }

    public String getCipherSuite() {
        return ssl.getSession().getCipherSuite();
    }

    public List<X509CertificateHolder> getServerChain() {
        return chain;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return ssl.getInputStream();
    }

    @Override
    public OutputStream getOutputStream() throws IOException {
        return ssl.getOutputStream();
    }

    @Override
    public void close() {
        closeQuietly(ssl);
    }

    @Override
    public void abort() {
        reset(raw);
    }

    /** Closes a plain socket at once with a reset (linger 0): nothing more is sent, blocked calls return. */
    static void reset(Socket s) {
        if (s == null)
            return;
        try {
            s.setSoLinger(true, 0);
        } catch (IOException e) {
            // ignore
        }
        closeQuietly(s);
    }

    private static void closeQuietly(Socket s) {
        if (s == null)
            return;
        try {
            s.close();
        } catch (IOException e) {
            // ignore
        }
    }
}
