package com.github.akabilih.ncupload.app;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.config.SyncConfig;
import com.github.akabilih.ncupload.net.BcTlsConnection;
import com.github.akabilih.ncupload.net.CertificateValidationException;
import com.github.akabilih.ncupload.net.Connector;
import com.github.akabilih.ncupload.net.HttpClient;
import com.github.akabilih.ncupload.net.NativeTlsConnection;
import com.github.akabilih.ncupload.net.SecureConnections;
import com.github.akabilih.ncupload.net.TrustStore;
import com.github.akabilih.ncupload.sync.UploadRunner;
import com.github.akabilih.ncupload.webdav.WebDavClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One WebDAV client per account, each on its own kept-alive TLS connection (BouncyCastle first, the platform's
 * TLS 1.2 only as fallback: {@link SecureConnections}). Logs every handshake (stack, suite, time) through
 * {@link Log}; never the password.
 */
final class DavClients implements UploadRunner.Clients {
    interface Log {
        void line(String s);
    }

    /** How to open the TLS connection: the normal policy, or one forced way (speed test). */
    enum Mode {AUTO, BC_AES_GCM, BC_CHACHA, NATIVE}

    static final int CONNECT_TIMEOUT_MS = 20000;
    static final int SEND_BUFFER = 512 * 1024;
    private static volatile boolean sendBufferLogged;

    private static String readProc(String path) {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(path));
            try {
                return r.readLine();
            } finally {
                r.close();
            }
        } catch (Throwable e) {
            return "?";
        }
    }
    /** Nextcloud can take a while to answer after the last byte of a 40 MB PUT. */
    static final int READ_TIMEOUT_MS = 120000;

    /** Connect within 20 s; then reads may wait up to 2 min. */
    static final Connector CONNECTOR = new Connector() {
        @Override
        public Socket connect(String host, int port, int timeoutMs) throws IOException {
            Socket socket = new Socket();
            // A small send buffer caps the upload at buffer / round trip (16 KB over 80 ms = 0.2 MB/s), whatever
            // the link: ask for 512 KB (the kernel may give less; logged once)
            int before = socket.getSendBufferSize();
            socket.setSendBufferSize(SEND_BUFFER);
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            if (!sendBufferLogged) {
                sendBufferLogged = true;
                Logger.info("TCP send buffer: " + before / 1024 + " KB by default, " + socket.getSendBufferSize() / 1024
                        + " KB asked " + SEND_BUFFER / 1024 + " KB; tcp_wmem " + readProc("/proc/sys/net/ipv4/tcp_wmem")
                        + ", wmem_max " + readProc("/proc/sys/net/core/wmem_max"));
            }
            return socket;
        }
    };

    private final AppConfig config;
    private final TrustStore trust;
    private final Log log;
    private final Mode mode;
    private final Map<String, WebDavClient> clients = new LinkedHashMap<String, WebDavClient>();

    DavClients(AppConfig config, TrustStore trust, Log log) {
        this.config = config;
        this.trust = trust;
        this.log = log;
        this.mode = modeOf(config.tlsMode);
    }

    /** config.json device.tlsMode -> Mode ("auto" unless set otherwise; a flag for experiments). */
    static Mode modeOf(String tlsMode) {
        if ("chacha".equals(tlsMode))
            return Mode.BC_CHACHA;
        if ("aesgcm".equals(tlsMode))
            return Mode.BC_AES_GCM;
        if ("native".equals(tlsMode))
            return Mode.NATIVE;
        return Mode.AUTO;
    }

    @Override
    public synchronized WebDavClient get(String accountId) throws IOException {
        WebDavClient c = clients.get(accountId);
        if (c == null) {
            SyncConfig conn = config.connection(accountId);
            if (conn == null)
                throw new IOException("account " + accountId + " or its server is missing");
            c = create(conn, trust, mode, log);
            clients.put(accountId, c);
        }
        return c;
    }

    synchronized int connectionsOpened() {
        int n = 0;
        for (WebDavClient c : clients.values())
            n += c.connectionsOpened();
        return n;
    }

    synchronized void closeAll() {
        for (WebDavClient c : clients.values())
            c.close();
        clients.clear();
    }

    /** A client for one server and user; connections are opened when the first request needs one. */
    static WebDavClient create(final SyncConfig conn, final TrustStore trust, final Mode mode, final Log log) {
        return new WebDavClient(new WebDavClient.Opener() {
            @Override
            public HttpClient.Transport open() throws IOException, CertificateValidationException {
                long t0 = System.nanoTime();
                HttpClient.Transport t;
                switch (mode) {
                    case BC_AES_GCM:
                    case BC_CHACHA:
                        t = BcTlsConnection.open(CONNECTOR, conn.host(), conn.port(), trust, CameraClock.now(),
                                READ_TIMEOUT_MS, mode == Mode.BC_AES_GCM ? BcTlsConnection.SUITES_AES_GCM : BcTlsConnection.SUITES_CHACHA);
                        break;
                    case NATIVE:
                        t = NativeTlsConnection.open(CONNECTOR, conn.host(), conn.port(), trust, CameraClock.now(), READ_TIMEOUT_MS);
                        break;
                    default:
                        t = SecureConnections.open(CONNECTOR, conn.host(), conn.port(), trust, CameraClock.now(), READ_TIMEOUT_MS);
                }
                long ms = (System.nanoTime() - t0) / 1000000L;
                if (log != null)
                    log.line("TLS connection to " + conn.hostHeader() + ": " + describe(t) + ", " + ms + " ms");
                return t;
            }
        }, conn.hostHeader(), conn.basePath(), conn.user, conn.appPassword);
    }

    static String describe(HttpClient.Transport t) {
        if (t instanceof BcTlsConnection)
            return "BouncyCastle " + ((BcTlsConnection) t).getProtocolVersion() + " " + ((BcTlsConnection) t).getCipherSuite();
        if (t instanceof NativeTlsConnection)
            return "platform " + ((NativeTlsConnection) t).getProtocolVersion() + " " + ((NativeTlsConnection) t).getCipherSuite();
        return t.getClass().getSimpleName();
    }
}
