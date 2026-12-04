package com.github.akabilih.ncupload.net;

import java.io.IOException;
import java.util.Date;

/**
 * How the uploader opens a TLS connection (decided in stage 0):
 * <ol>
 *   <li>the platform TLS stack with TLS 1.2 forced on and our own certificate validation
 *       ({@link NativeTlsConnection}): about 0.4 s per handshake on the camera;</li>
 *   <li>only if the platform cannot negotiate at all (e.g. a TLS 1.3-only server, no common cipher suite),
 *       the bundled BouncyCastle client ({@link BcTlsConnection}): over 10 s per handshake on the camera.</li>
 * </ol>
 * A rejected certificate is final: it never falls back to BouncyCastle, which would only reject it again
 * (same validator, same roots) after 10 more seconds.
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
            throw e; // the network, not the TLS stack: BouncyCastle would not help
        } catch (java.net.ConnectException e) {
            throw e;
        } catch (java.net.UnknownHostException e) {
            throw e;
        } catch (IOException e) {
            return BcTlsConnection.open(connector, host, port, trust, now, timeoutMs);
        }
    }
}
