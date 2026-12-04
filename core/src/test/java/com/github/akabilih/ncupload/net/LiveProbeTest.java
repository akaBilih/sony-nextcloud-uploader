package com.github.akabilih.ncupload.net;

import org.junit.Assume;
import org.junit.Test;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.Date;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Runs the real probe against public servers. If HTTPS_PROXY is set, connections are tunnelled
 * with HTTP CONNECT. If NCUPLOAD_EXTRA_CA points to a PEM file (e.g. an intercepting proxy's CA),
 * those certificates are trusted in addition to the bundled Let's Encrypt roots.
 */
public class LiveProbeTest {
    private static Connector connector() {
        final String proxy = System.getenv("HTTPS_PROXY");
        if (proxy == null || proxy.length() == 0)
            return Connector.DIRECT;
        final URI p = URI.create(proxy);
        return new Connector() {
            @Override
            public Socket connect(String host, int port, int timeoutMs) throws IOException {
                Socket s = new Socket();
                s.connect(new InetSocketAddress(p.getHost(), p.getPort()), timeoutMs);
                s.setSoTimeout(timeoutMs);
                OutputStream out = s.getOutputStream();
                out.write(("CONNECT " + host + ":" + port + " HTTP/1.1\r\nHost: " + host + ":" + port + "\r\n\r\n").getBytes("US-ASCII"));
                out.flush();
                InputStream in = s.getInputStream();
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) {
                    int c = in.read();
                    if (c < 0)
                        throw new IOException("proxy closed");
                    head.append((char) c);
                }
                if (!head.toString().matches("(?s)HTTP/1\\.[01] 200.*"))
                    throw new IOException("proxy refused: " + head);
                return s;
            }
        };
    }

    private static TrustStore trust() throws IOException {
        TrustStore ts = TrustStore.letsEncrypt();
        String extra = System.getenv("NCUPLOAD_EXTRA_CA");
        if (extra != null && extra.length() > 0)
            ts = ts.plus(TrustStore.readPem(new FileInputStream(extra)));
        return ts;
    }

    /** Override with NCUPLOAD_TEST_URL, e.g. your Nextcloud's https://host/remote.php/dav/ */
    private static String testUrl() {
        String u = System.getenv("NCUPLOAD_TEST_URL");
        return u != null && u.length() > 0 ? u : "https://valid-isrgrootx1.letsencrypt.org/";
    }

    @Test
    public void probeTestUrl() throws Exception {
        Assume.assumeFalse(Boolean.getBoolean("ncupload.offline"));
        TlsProbe probe = new TlsProbe(connector(), trust(), 20000);
        TlsProbe.Result r = probe.probe(new TlsProbe.Target(testUrl()), new Date());
        for (String line : r.lines)
            System.out.println(line);
        assertTrue(r.bcValidated);
        assertTrue(r.bcHttpStatus > 0);
    }

    @Test
    public void rejectsWrongHostAndUnknownRoot() throws Exception {
        Assume.assumeFalse(Boolean.getBoolean("ncupload.offline"));
        // Only the Let's Encrypt roots, no extras: anything else must be rejected, never silently accepted.
        TlsProbe probe = new TlsProbe(connector(), TrustStore.letsEncrypt(), 20000);
        TlsProbe.Result r = new TlsProbe.Result();
        probe.probeBc(new TlsProbe.Target(System.getenv("NCUPLOAD_UNTRUSTED_URL") != null ? System.getenv("NCUPLOAD_UNTRUSTED_URL") : "https://www.google.com/"), new Date(), r);
        for (String line : r.lines)
            System.out.println(line);
        assertTrue(!r.bcValidated);
        assertEquals(-1, r.bcHttpStatus);
    }
}
