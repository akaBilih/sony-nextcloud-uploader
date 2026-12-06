package com.github.akabilih.ncupload.net;

import com.github.akabilih.ncupload.bc.cert.X509CertificateHolder;
import com.github.akabilih.ncupload.bc.tls.AlertDescription;
import com.github.akabilih.ncupload.bc.tls.CertificateRequest;
import com.github.akabilih.ncupload.bc.tls.CipherSuite;
import com.github.akabilih.ncupload.bc.tls.DefaultTlsClient;
import com.github.akabilih.ncupload.bc.tls.NameType;
import com.github.akabilih.ncupload.bc.tls.ServerName;
import com.github.akabilih.ncupload.bc.tls.TlsAuthentication;
import com.github.akabilih.ncupload.bc.tls.TlsClientProtocol;
import com.github.akabilih.ncupload.bc.tls.TlsCredentials;
import com.github.akabilih.ncupload.bc.tls.TlsFatalAlert;
import com.github.akabilih.ncupload.bc.tls.TlsServerCertificate;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsCertificate;
import com.github.akabilih.ncupload.bc.tls.crypto.impl.bc.BcTlsCrypto;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Vector;

/**
 * A TLS 1.2/1.3 connection made with BouncyCastle's own TLS code over a plain socket.
 * This does not touch javax.net.ssl at all, so it works the same on the camera's old Android.
 */
public final class BcTlsConnection implements HttpClient.Transport, HttpClient.Abortable {
    private final Socket socket;
    private final TlsClientProtocol protocol;
    private final Client client;

    private BcTlsConnection(Socket socket, TlsClientProtocol protocol, Client client) {
        this.socket = socket;
        this.protocol = protocol;
        this.client = client;
    }

    /**
     * Connects and does the full handshake, including certificate validation.
     *
     * @throws CertificateValidationException if the server's certificate is rejected
     * @throws IOException                    for network or TLS protocol errors
     */
    public static BcTlsConnection open(Connector connector, String host, int port, TrustStore trust, Date now, int timeoutMs)
            throws IOException, CertificateValidationException {
        return open(connector, host, port, trust, now, timeoutMs, null);
    }

    /** AES-GCM suites only (TLS 1.3 and 1.2), for the speed test. */
    public static final int[] SUITES_AES_GCM = {CipherSuite.TLS_AES_128_GCM_SHA256,
            CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256, CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256};
    /** ChaCha20-Poly1305 suites only (TLS 1.3 and 1.2), for the speed test. */
    public static final int[] SUITES_CHACHA = {CipherSuite.TLS_CHACHA20_POLY1305_SHA256,
            CipherSuite.TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256, CipherSuite.TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256};

    /** As above; {@code suites} restricts the offered cipher suites (null = BouncyCastle's defaults). */
    public static BcTlsConnection open(Connector connector, String host, int port, TrustStore trust, Date now, int timeoutMs,
                                       int[] suites) throws IOException, CertificateValidationException {
        Socket socket = connector.connect(host, port, timeoutMs);
        Client client = new Client(new SlimTlsCrypto(new SecureRandom()), host, new CertificateValidator(trust), now);
        client.suites = suites;
        TlsClientProtocol protocol = new TlsClientProtocol(socket.getInputStream(), socket.getOutputStream());
        try {
            protocol.connect(client);
        } catch (IOException e) {
            closeQuietly(socket);
            if (client.validationError != null)
                throw client.validationError;
            throw e;
        } catch (RuntimeException e) {
            closeQuietly(socket);
            throw e;
        }
        return new BcTlsConnection(socket, protocol, client);
    }

    public String getProtocolVersion() {
        return String.valueOf(client.getContextForInfo().getServerVersion());
    }

    public String getCipherSuite() {
        return cipherSuiteName(client.getContextForInfo().getSecurityParametersConnection().getCipherSuite());
    }

    /** The certificate chain the server sent, leaf first. */
    public List<X509CertificateHolder> getServerChain() {
        return client.chain;
    }

    @Override
    public InputStream getInputStream() {
        return protocol.getInputStream();
    }

    @Override
    public OutputStream getOutputStream() {
        return protocol.getOutputStream();
    }

    @Override
    public void close() {
        try {
            protocol.close();
        } catch (IOException e) {
            // ignore
        }
        closeQuietly(socket);
    }

    @Override
    public void abort() {
        NativeTlsConnection.reset(socket);
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException e) {
            // ignore
        }
    }

    /** "TLS_AES_128_GCM_SHA256" etc., looked up from BouncyCastle's constants. */
    static String cipherSuiteName(int suite) {
        for (Field f : CipherSuite.class.getFields()) {
            if (f.getType() == int.class && Modifier.isStatic(f.getModifiers())) {
                try {
                    if (f.getInt(null) == suite)
                        return f.getName();
                } catch (IllegalAccessException e) {
                    // ignore
                }
            }
        }
        return "0x" + Integer.toHexString(suite);
    }

    private static final class Client extends DefaultTlsClient {
        private final String host;
        private final CertificateValidator validator;
        private final Date now;
        final List<X509CertificateHolder> chain = new ArrayList<X509CertificateHolder>();
        CertificateValidationException validationError;
        int[] suites;

        @Override
        protected int[] getSupportedCipherSuites() {
            return suites != null ? suites : super.getSupportedCipherSuites();
        }

        Client(BcTlsCrypto crypto, String host, CertificateValidator validator, Date now) {
            super(crypto);
            this.host = host;
            this.validator = validator;
            this.now = now;
        }

        com.github.akabilih.ncupload.bc.tls.TlsClientContext getContextForInfo() {
            return context;
        }

        @Override
        @SuppressWarnings({"rawtypes", "unchecked"})
        protected Vector getSNIServerNames() {
            try {
                Vector names = new Vector();
                names.addElement(new ServerName(NameType.host_name, host.getBytes("US-ASCII")));
                return names;
            } catch (java.io.UnsupportedEncodingException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public TlsAuthentication getAuthentication() {
            return new TlsAuthentication() {
                @Override
                public void notifyServerCertificate(TlsServerCertificate serverCertificate) throws IOException {
                    TlsCertificate[] certs = serverCertificate.getCertificate().getCertificateList();
                    for (TlsCertificate c : certs)
                        chain.add(new X509CertificateHolder(c.getEncoded()));
                    try {
                        validator.validate(chain, host, now);
                    } catch (CertificateValidationException e) {
                        validationError = e;
                        throw new TlsFatalAlert(AlertDescription.bad_certificate, e);
                    }
                }

                @Override
                public TlsCredentials getClientCredentials(CertificateRequest certificateRequest) {
                    return null;
                }
            };
        }
    }
}
