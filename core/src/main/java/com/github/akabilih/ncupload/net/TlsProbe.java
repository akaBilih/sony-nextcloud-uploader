package com.github.akabilih.ncupload.net;

import com.github.akabilih.ncupload.bc.cert.X509CertificateHolder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Stage 0 probe: for one https URL, try
 * (a) the platform's own TLS stack (javax.net.ssl), only for reference, and
 * (b) our bundled BouncyCastle client: handshake, certificate validation and a PROPFIND request, and
 * (c) the platform TLS stack with TLS 1.2 forced on and our certificate validation (experiment).
 * Results are plain text lines for the camera screen and the report file.
 */
public final class TlsProbe {
    private static final String PROPFIND_BODY =
            "<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>";

    private final Connector connector;
    private final TrustStore trust;
    private final int timeoutMs;

    public TlsProbe(Connector connector, TrustStore trust, int timeoutMs) {
        this.connector = connector;
        this.trust = trust;
        this.timeoutMs = timeoutMs;
    }

    public static final class Target {
        public final String url;
        public final String host;
        public final int port;
        public final String path;

        public Target(String url) throws URISyntaxException {
            URI uri = new URI(url.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()))
                throw new URISyntaxException(url, "Only https:// URLs can be probed");
            this.url = url.trim();
            this.host = uri.getHost();
            this.port = uri.getPort() > 0 ? uri.getPort() : 443;
            String p = uri.getRawPath();
            this.path = (p == null || p.length() == 0) ? "/" : p;
        }

        String hostHeader() {
            return port == 443 ? host : host + ":" + port;
        }
    }

    public static final class Result {
        public final List<String> lines = new ArrayList<String>();
        public boolean systemOk;
        public boolean bcHandshakeOk;
        public boolean bcValidated;
        public int bcHttpStatus = -1;

        void add(String s) {
            lines.add(s);
        }
    }

    public Result probe(Target t, Date now) {
        Result r = new Result();
        r.add("== " + t.url);
        probeSystem(t, r);
        probeNative(t, now, r);
        probeBc(t, now, r);
        return r;
    }

    /**
     * (c) The platform TLS stack (native, fast) with TLS 1.2 switched on and our own certificate validation.
     * This is the main path since stage 0 (BouncyCastle handshakes take over 10 s on the camera).
     */
    void probeNative(Target t, Date now, Result r) {
        long start = System.currentTimeMillis();
        long[] tcp = {-1};
        long hs = -1, validation = -1, req = -1;
        NativeTlsConnection conn = null;
        try {
            conn = NativeTlsConnection.open(timed(tcp), t.host, t.port, trust, now, timeoutMs);
            hs = System.currentTimeMillis() - start - tcp[0];
            validation = conn.getValidationMs();
            r.add("  [native12] OK " + conn.getProtocolVersion() + " " + conn.getCipherSuite() + " (handshake " + hs + " ms)");
            r.add("  [native12] chain: " + describeChain(conn.getServerChain()));
            long q = System.currentTimeMillis();
            propfind("native12", conn, t, r);
            req = System.currentTimeMillis() - q;
        } catch (CertificateValidationException e) {
            r.add("  [native12] CERT REJECTED: " + e.getMessage());
        } catch (Throwable e) {
            r.add("  [native12] FAIL " + describe(e));
        } finally {
            if (conn != null)
                conn.close();
            r.add(times("native12", tcp[0], hs, validation, req, start));
        }
    }
    private static int propfind(String tag, HttpClient.Transport conn, Target t, Result r) throws IOException {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Depth", "0");
        headers.put("Content-Type", "application/xml; charset=utf-8");
        byte[] body = PROPFIND_BODY.getBytes("UTF-8");
        long reqStart = System.currentTimeMillis();
        HttpClient.Response resp = HttpClient.exchange(conn, "PROPFIND", t.hostHeader(), t.path, headers,
                new ByteArrayInputStream(body), body.length, 4096);
        String server = resp.headers.get("server");
        r.add("  [" + tag + "] PROPFIND " + t.path + " -> " + resp.status + " " + resp.reason
                + (server != null ? " (server: " + server + ")" : "")
                + " " + (System.currentTimeMillis() - reqStart) + " ms");
        if (resp.status == 401)
            r.add("  [" + tag + "] (401 is expected without login: TLS and HTTP work)");
        return resp.status;
    }

    /** (a) The platform TLS stack, for comparison only. Never used for real traffic. */
    void probeSystem(Target t, Result r) {
        long start = System.currentTimeMillis();
        Socket raw = null;
        SSLSocket ssl = null;
        try {
            raw = connector.connect(t.host, t.port, timeoutMs);
            ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, t.host, t.port, true);
            ssl.startHandshake();
            String proto = ssl.getSession().getProtocol();
            String suite = ssl.getSession().getCipherSuite();
            // On Android this is the real verifier. (On a desktop JVM it always says no; ignore it there.)
            boolean hostOk = HttpsURLConnection.getDefaultHostnameVerifier().verify(t.host, ssl.getSession());
            r.systemOk = hostOk;
            r.add("  [system] OK " + proto + " " + suite + " (" + (System.currentTimeMillis() - start) + " ms)"
                    + (hostOk ? "" : " BUT hostname check failed"));
        } catch (Throwable e) {
            r.add("  [system] FAIL " + describe(e));
        } finally {
            closeQuietly(ssl);
            closeQuietly(raw);
        }
    }

    /** (b) Our bundled BouncyCastle client: the fallback when the platform cannot negotiate. */
    void probeBc(Target t, Date now, Result r) {
        long start = System.currentTimeMillis();
        long[] tcp = {-1};
        long hs = -1, validation = -1, req = -1;
        BcTlsConnection conn = null;
        try {
            conn = BcTlsConnection.open(timed(tcp), t.host, t.port, trust, now, timeoutMs);
            hs = System.currentTimeMillis() - start - tcp[0];
            r.bcHandshakeOk = true;
            r.bcValidated = true;
            r.add("  [bc] OK " + conn.getProtocolVersion() + " " + conn.getCipherSuite() + " (handshake " + hs + " ms)");
            r.add("  [bc] chain: " + describeChain(conn.getServerChain()));

            // BC validates inside the handshake; time a second run of the same validation to see its share.
            long v = System.currentTimeMillis();
            try {
                new CertificateValidator(trust).validate(conn.getServerChain(), t.host, now);
            } catch (CertificateValidationException e) {
                // cannot happen: the handshake already accepted this chain
            }
            validation = System.currentTimeMillis() - v;
            long q = System.currentTimeMillis();
            r.bcHttpStatus = propfind("bc", conn, t, r);
            req = System.currentTimeMillis() - q;
        } catch (CertificateValidationException e) {
            r.bcHandshakeOk = true;
            r.add("  [bc] CERT REJECTED: " + e.getMessage());
        } catch (Throwable e) {
            r.add("  [bc] FAIL " + describe(e));
        } finally {
            if (conn != null)
                conn.close();
            r.add(times("bc", tcp[0], hs, validation, req, start));
        }
    }
    /** Wraps the connector to measure the plain TCP connect time. */
    private Connector timed(final long[] tcpMs) {
        return new Connector() {
            public Socket connect(String host, int port, int timeout) throws IOException {
                long s = System.currentTimeMillis();
                Socket sock = connector.connect(host, port, timeout);
                tcpMs[0] = System.currentTimeMillis() - s;
                return sock;
            }
        };
    }

    /** Always printed, also after a failure; "-" marks a phase that was not reached. */
    private static String times(String tag, long tcp, long handshake, long validation, long request, long start) {
        return "  [" + tag + "] times ms: tcp " + ms(tcp) + ", TLS handshake " + ms(handshake) + " (validation ~"
                + ms(validation) + "), PROPFIND " + ms(request) + ", total " + (System.currentTimeMillis() - start);
    }

    private static String ms(long v) {
        return v < 0 ? "-" : String.valueOf(v);
    }

    static String describeChain(List<X509CertificateHolder> chain) {
        StringBuilder sb = new StringBuilder();
        for (X509CertificateHolder c : chain) {
            if (sb.length() > 0)
                sb.append(" <- ");
            sb.append(CertificateValidator.cn(c.getSubject()));
        }
        return sb.toString();
    }

    static String describe(Throwable e) {
        StringBuilder sb = new StringBuilder(e.getClass().getSimpleName());
        if (e.getMessage() != null)
            sb.append(": ").append(e.getMessage());
        Throwable cause = e.getCause();
        int depth = 0;
        while (cause != null && cause != e && depth++ < 3) {
            sb.append(" / ").append(cause.getClass().getSimpleName());
            if (cause.getMessage() != null)
                sb.append(": ").append(cause.getMessage());
            e = cause;
            cause = cause.getCause();
        }
        return sb.toString();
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
