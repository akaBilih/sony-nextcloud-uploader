package com.github.akabilih.ncupload.net;

import java.io.IOException;
import java.util.Date;

/**
 * How the uploader opens a TLS connection (decided in stage 0, measured with a monotonic clock in 0.0.8):
 * <ol>
 *   <li>the bundled BouncyCastle client ({@link BcTlsConnection}), TLS 1.3/1.2: about 1-2.7 s per handshake
 *       on the camera;</li>
 *   <li>only if BouncyCastle cannot negotiate at all (protocol or cipher failure), the platform TLS stack with
 *       TLS 1.2 forced on and the same certificate validation ({@link NativeTlsConnection}): 3-7 s.</li>
 * </ol>
 * A rejected certificate is final: it never falls back, because the other stack uses the same validator and
 * roots and would only reject it again.
 */
public final class SecureConnections {
    private SecureConnections() {
    }

    public static HttpClient.Transport open(Connector connector, String host, int port, TrustStore trust, Date now,
                                            int timeoutMs) throws IOException, CertificateValidationException {
        try {
            return BcTlsConnection.open(connector, host, port, trust, now, timeoutMs);
        } catch (CertificateValidationException e) {
            throw e;
        } catch (java.net.SocketTimeoutException e) {
            throw e; // the network, not the TLS stack: the platform would not help
        } catch (java.net.ConnectException e) {
            throw e;
        } catch (java.net.UnknownHostException e) {
            throw e;
        } catch (IOException e) {
            return NativeTlsConnection.open(connector, host, port, trust, now, timeoutMs);
        } catch (RuntimeException e) {
            // e.g. a Java API BouncyCastle needs is missing on this Dalvik
            return NativeTlsConnection.open(connector, host, port, trust, now, timeoutMs);
        }
    }
}
