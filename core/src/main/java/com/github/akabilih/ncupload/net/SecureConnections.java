package com.github.akabilih.ncupload.net;

import java.io.IOException;
import java.util.Date;

/**
 * How the uploader opens a TLS connection. Since 0.8.0 (Biel's decision, after measuring uploads on the camera):
 * <ol>
 *   <li>the platform TLS stack ({@link NativeTlsConnection}), TLS 1.2 forced on, with our own certificate
 *       validation (Mozilla roots, camera clock, hostname): its native crypto sent ARW files at 0.39 MB/s, against
 *       0.26-0.29 MB/s with BouncyCastle in Dalvik;</li>
 *   <li>only if the platform cannot negotiate at all (protocol or cipher failure), the bundled BouncyCastle client
 *       ({@link BcTlsConnection}), TLS 1.3/1.2.</li>
 * </ol>
 * (Until 0.7.9 the order was the other way round: stage 0 measured faster handshakes with BouncyCastle, but the
 * handshake is once per run and the bulk encryption is what counts.) A rejected certificate is final: it never
 * falls back, because the other stack uses the same validator and roots and would only reject it again.
 */
public final class SecureConnections {
    private SecureConnections() {
    }

    public static HttpClient.Transport open(Connector connector, String host, int port, TrustStore trust, Date now,
                                            int timeoutMs) throws IOException, CertificateValidationException {
        try {
            return NativeTlsConnection.open(connector, host, port, trust, now, timeoutMs);
        } catch (CertificateValidationException e) {
            throw e;
        } catch (java.net.SocketTimeoutException e) {
            throw e; // the network, not the TLS stack: the platform would not help
        } catch (java.net.ConnectException e) {
            throw e;
        } catch (java.net.UnknownHostException e) {
            throw e;
        } catch (IOException e) {
            return BcTlsConnection.open(connector, host, port, trust, now, timeoutMs);
        } catch (RuntimeException e) {
            // e.g. the platform's SSLSocket misbehaves on this Android
            return BcTlsConnection.open(connector, host, port, trust, now, timeoutMs);
        }
    }
}
