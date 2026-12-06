package com.github.akabilih.ncupload.web;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.config.ConfigJson;
import com.github.akabilih.ncupload.config.SyncConfig;
import com.github.akabilih.ncupload.json.Json;
import com.github.akabilih.ncupload.status.StatusTracker;
import com.github.akabilih.ncupload.sync.Review;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The small HTTP server for the phone (Phone setup screen only). Plain HTTP on the local network: the page says so,
 * and nothing secret is ever sent back (app passwords are write-only).
 * <ul>
 *   <li>Access needs the 6-digit PIN shown on the camera: POST /api/login {"pin"} sets a session cookie (HttpOnly,
 *       SameSite=Strict). 5 wrong PINs lock logins for 60 s (429). A new PIN ends every session.</li>
 *   <li>Requests that change something must be JSON (cross-site forms cannot send that without a preflight) and,
 *       when the browser sends an Origin, it must be this server.</li>
 *   <li>Static files: GET / and /assets/... from {@link Assets}.</li>
 * </ul>
 * API (all JSON):
 * <pre>
 * POST /api/login {"pin":"123456"}   -> {"ok":true} | 401 {"error","attemptsLeft"} | 429 {"error","retryAfter"}
 * GET  /api/session                  -> {"authenticated":bool}
 * POST /api/logout
 * GET  /api/status                   -> SyncStatus JSON
 * GET  /api/config                   -> ConfigJson; PUT the same shape -> {"ok":true,"problems":[...]} | 400 {"error"}
 * POST /api/test-connection {"accountId"} | {"url","user","apppass"[,"accountId"]} -> {"ok",...}
 * POST /api/upload/start | /api/upload/stop | /api/upload/pause | /api/upload/resume -> {"ok":true} | 409 {"error"}
 * GET  /api/log?lines=200            -> {"lines":[...]}
 * GET  /api/report/LOG.TXT           -> the file (LOG.TXT, STAGE1.TXT, STAGE2.TXT, SPEED.TXT)
 * </pre>
 */
public final class ApiServer {
    public static final int PORT = 8080;
    static final int MAX_FAILS = 5;
    static final long LOCK_MS = 60000;
    static final long SESSION_IDLE_MS = 30 * 60000L;
    /** A phone polling at least every this often counts as connected. */
    static final long CONNECTED_MS = 10000;
    static final int MAX_BODY = 64 * 1024;
    static final String[] REPORTS = {"LOG.TXT", "LOG1.TXT", "STAGE1.TXT", "STAGE2.TXT", "SPEED.TXT"};
    private static final String COOKIE = "ncsync";

    /** Static files of the web UI. */
    public interface Assets {
        /** @return the bytes of {@code path} ("index.html", "app.js", ...) or null */
        byte[] get(String path) throws IOException;
    }

    /** What the camera screen wants to know. */
    public interface Listener {
        void sessionsChanged(int connectedPhones);
    }

    private final Api api;
    private final Assets assets;
    private final StatusTracker.Ticker ticker;
    private final SecureRandom random = new SecureRandom();
    private volatile Listener listener;

    private ServerSocket socket;
    private ExecutorService pool;
    private Thread acceptor;

    private String pin;
    private int fails;
    private long lockedUntilNs;
    /** token -> last request time (ns) */
    private final Map<String, Long> sessions = new HashMap<String, Long>();
    private volatile long lastRequestNs;

    public ApiServer(Api api, Assets assets, StatusTracker.Ticker ticker) {
        this.api = api;
        this.assets = assets;
        this.ticker = ticker != null ? ticker : new StatusTracker.Ticker() {
            public long nanos() {
                return System.nanoTime();
            }
        };
        newPin();
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** Listens on {@code port} (0 = any, for tests) on every interface. */
    public void start(int port) throws IOException {
        start(null, port);
    }

    /** Listens on {@code port} on {@code address} (null = every interface; loopback for a PC demo). */
    public synchronized void start(InetAddress address, int port) throws IOException {
        if (socket != null)
            return;
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(address, port), 8);
        socket = s;
        lastRequestNs = ticker.nanos();
        // 3 workers (a test-connection can take 20 s), a short queue for the rest; beyond that 503.
        ThreadPoolExecutor tp = new ThreadPoolExecutor(3, 3, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(16));
        tp.allowCoreThreadTimeOut(true);
        pool = tp;
        acceptor = new Thread(new Runnable() {
            public void run() {
                acceptLoop();
            }
        }, "ncsync-http");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public synchronized int port() {
        return socket == null ? -1 : socket.getLocalPort();
    }

    public synchronized boolean running() {
        return socket != null;
    }

    /** Stops listening and ends every session. */
    public void stop() {
        ServerSocket s;
        ExecutorService p;
        synchronized (this) {
            s = socket;
            p = pool;
            socket = null;
            pool = null;
            sessions.clear();
        }
        if (s != null)
            try {
                s.close();
            } catch (IOException ignored) {
            }
        if (p != null)
            p.shutdownNow();
        notifySessions();
    }

    public synchronized String pin() {
        return pin;
    }

    /** A new PIN; everyone has to log in again. */
    public void newPin() {
        synchronized (this) {
            pin = String.format(Locale.US, "%06d", random.nextInt(1000000));
            sessions.clear();
            fails = 0;
            lockedUntilNs = 0;
        }
        notifySessions();
    }

    /** Phones that made a request in the last few seconds. */
    public synchronized int connectedPhones() {
        long now = ticker.nanos();
        int n = 0;
        for (Long t : sessions.values())
            if (now - t < CONNECTED_MS * 1000000L)
                n++;
        return n;
    }

    /** Milliseconds since the last request (for the idle switch-off). */
    public long idleMillis() {
        return (ticker.nanos() - lastRequestNs) / 1000000L;
    }

    private void notifySessions() {
        Listener l = listener;
        if (l != null)
            l.sessionsChanged(connectedPhones());
    }

    // --- connection handling ---------------------------------------------------------------------------

    private void acceptLoop() {
        while (true) {
            ServerSocket s;
            ExecutorService p;
            synchronized (this) {
                s = socket;
                p = pool;
            }
            if (s == null)
                return;
            final Socket c;
            try {
                c = s.accept();
            } catch (IOException e) {
                return; // closed
            }
            try {
                p.execute(new Runnable() {
                    public void run() {
                        serve(c);
                    }
                });
            } catch (RejectedExecutionException e) {
                try {
                    c.setSoTimeout(2000);
                    send(c.getOutputStream(), new Response(503, "{\"code\":\"server_busy\",\"error\":\"busy\"}"), false);
                } catch (IOException ignored) {
                }
                close(c);
            }
        }
    }

    private void serve(Socket c) {
        try {
            c.setSoTimeout(10000);
            c.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(c.getInputStream(), 8192);
            Request req = Request.read(in);
            if (req == null)
                return;
            Response r;
            try {
                r = handle(req);
            } catch (RuntimeException e) {
                r = error(500, "internal", "internal error: " + e.getClass().getSimpleName());
            }
            noteFailure(req, r);
            long t0 = System.nanoTime();
            long sent = send(c.getOutputStream(), r, req.method.equals("HEAD"));
            if (r.stream > 0) {
                long ms = Math.max(1, (System.nanoTime() - t0) / 1000000L);
                api.note(String.format(java.util.Locale.US, "Phone: Wi-Fi speed test (no TLS, no card): %.1f of %d MB "
                        + "sent in %.1f s = %.2f MB/s", sent / 1048576.0, r.stream / 1048576, ms / 1000.0,
                        sent / 1048576.0 / (ms / 1000.0)));
            }
        } catch (BadRequest e) {
            try {
                send(c.getOutputStream(), error(e.status, "bad_request", e.getMessage()), false);
            } catch (IOException ignored) {
            }
        } catch (IOException ignored) {
        } finally {
            close(c);
        }
    }

    private static void close(Socket c) {
        try {
            c.close();
        } catch (IOException ignored) {
        }
    }

    // --- routing ---------------------------------------------------------------------------------------------

    Response handle(Request req) {
        String path = req.path;
        if (!path.startsWith("/api/"))
            return asset(req);

        if (!req.method.equals("GET") && !req.method.equals("HEAD")) {
            String origin = req.header("origin");
            String host = req.header("host");
            if (origin != null && (host == null || !(origin.equalsIgnoreCase("http://" + host) || origin.equalsIgnoreCase("https://" + host))))
                return error(403, "cross_site", "cross-site request refused");
            String type = req.header("content-type");
            if (type == null || !type.toLowerCase(Locale.US).startsWith("application/json"))
                return error(415, "not_json", "send JSON (Content-Type: application/json)");
        }

        if (path.equals("/api/login") && req.method.equals("POST")) {
            lastRequestNs = ticker.nanos();
            return login(req);
        }
        if (path.equals("/api/session") && req.method.equals("GET")) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("authenticated", session(req) != null);
            return json(200, m);
        }

        String token = session(req);
        // Status and log polling is not use: a phone left open on the Status tab must not keep Wi-Fi on forever.
        if (token != null && !(req.method.equals("GET") && (path.equals("/api/status") || path.equals("/api/log"))))
            lastRequestNs = ticker.nanos();
        if (token == null)
            return error(401, "unauthorized", "log in with the PIN shown on the camera");

        if (path.equals("/api/logout") && req.method.equals("POST")) {
            synchronized (this) {
                sessions.remove(token);
            }
            notifySessions();
            Response r = ok();
            r.headers.put("Set-Cookie", COOKIE + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict");
            return r;
        }
        if (path.equals("/api/ping") && req.method.equals("GET"))
            return ok(); // 0.8.2: sent while someone is using the page, so the camera keeps it open
        if (path.equals("/api/status") && req.method.equals("GET"))
            return new Response(200, api.status().toJson());
        if (path.equals("/api/config")) {
            if (req.method.equals("GET"))
                return new Response(200, ConfigJson.toPublicJson(api.config()));
            if (req.method.equals("PUT"))
                return putConfig(req);
        }
        if (path.equals("/api/test-connection") && req.method.equals("POST"))
            return testConnection(req);
        if (path.startsWith("/api/upload/") && req.method.equals("POST")) {
            String what = path.substring("/api/upload/".length());
            Api.Refusal why;
            if (what.equals("start"))
                why = api.startUpload(Boolean.TRUE.equals(parse(req.body).get("force")));
            else if (what.equals("stop")) {
                api.stopUpload();
                why = null;
            } else if (what.equals("pause"))
                why = api.pauseUpload(true);
            else if (what.equals("resume"))
                why = api.pauseUpload(false);
            else
                return error(404, "not_found", "no such action");
            return why == null ? ok() : error(409, why.code, why.message);
        }
        if (path.equals("/api/profile/active") && req.method.equals("POST")) {
            Api.Refusal why = api.setActiveProfile(str(parse(req.body), "id"));
            return why == null ? ok() : error(why.code.equals("unknown_profile") ? 404 : 409, why.code, why.message);
        }
        if (path.equals("/api/review") && req.method.equals("GET")) {
            Review r = api.review();
            if (r == null) {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("days", new ArrayList<Object>());
                m.put("shots", new ArrayList<Object>());
                return json(200, m);
            }
            return json(200, r.toJson());
        }
        if (path.equals("/api/thumb") && req.method.equals("GET")) {
            String id = decode(req.query("id"));
            byte[] b = id == null ? null : api.thumbnail(id);
            if (b == null)
                return error(404, "not_found", "no preview");
            Response r = new Response(200, b);
            r.type = "image/jpeg";
            r.headers.put("Cache-Control", "private, max-age=600");
            return r;
        }
        if (path.equals("/api/veto") && req.method.equals("POST")) {
            Map<String, Object> b = parse(req.body);
            List<String> ids = new ArrayList<String>();
            if (b.get("ids") instanceof List)
                for (Object o : (List<?>) b.get("ids"))
                    if (o instanceof String)
                        ids.add((String) o);
            if (ids.isEmpty() || !(b.get("veto") instanceof Boolean))
                return error(400, "bad_request", "send {\"ids\":[...],\"veto\":true|false}");
            Api.Refusal why = api.setVeto(ids, (Boolean) b.get("veto"));
            return why == null ? ok() : error(409, why.code, why.message);
        }
        if (path.equals("/api/log") && req.method.equals("GET")) {
            int n = 200;
            try {
                String q = req.query("lines");
                if (q != null)
                    n = Math.max(1, Math.min(1000, Integer.parseInt(q)));
            } catch (NumberFormatException ignored) {
            }
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("lines", new ArrayList<Object>(api.log(n)));
            return json(200, m);
        }
        if (path.equals("/api/speed") && req.method.equals("GET")) {
            int mb = 20;
            try {
                String q = req.query("mb");
                if (q != null)
                    mb = Math.max(1, Math.min(50, Integer.parseInt(q)));
            } catch (NumberFormatException ignored) {
            }
            Response r = new Response(200, new byte[0]);
            r.type = "application/octet-stream";
            r.stream = mb * 1048576L;
            return r;
        }
        if (path.startsWith("/api/report/") && req.method.equals("GET"))
            return report(path.substring("/api/report/".length()));
        return error(404, "not_found", "no such API");
    }

    private Response login(Request req) {
        String given = str(parse(req.body), "pin").replace(" ", "");
        synchronized (this) {
            long now = ticker.nanos();
            if (lockedUntilNs != 0 && now < lockedUntilNs) {
                Response r = error(429, "locked", "too many wrong PINs: wait");
                long s = (lockedUntilNs - now + 999999999L) / 1000000000L;
                r.headers.put("Retry-After", String.valueOf(s));
                r.body = "{\"code\":\"locked\",\"error\":\"too many wrong PINs: wait\",\"retryAfter\":" + s + "}";
                return r;
            }
            if (lockedUntilNs != 0) {
                lockedUntilNs = 0;
                fails = 0;
            }
            if (!constantTimeEquals(given, pin)) {
                fails++;
                if (fails >= MAX_FAILS)
                    lockedUntilNs = now + LOCK_MS * 1000000L;
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("code", "wrong_pin");
                m.put("error", "wrong PIN");
                m.put("attemptsLeft", (long) Math.max(0, MAX_FAILS - fails));
                return json(401, m);
            }
            fails = 0;
            String token = token();
            sessions.put(token, now);
            Response r = ok();
            r.headers.put("Set-Cookie", COOKIE + "=" + token + "; Path=/; HttpOnly; SameSite=Strict");
            notifyLater();
            return r;
        }
    }

    private void notifyLater() {
        new Thread(new Runnable() {
            public void run() {
                notifySessions();
            }
        }).start();
    }

    private Response putConfig(Request req) {
        AppConfig next;
        try {
            next = ConfigJson.apply(api.config(), req.body);
        } catch (IllegalArgumentException e) {
            return error(400, "invalid_config", e.getMessage());
        }
        try {
            api.saveConfig(next);
        } catch (com.github.akabilih.ncupload.config.InternalFullException e) {
            return error(507, "internal_full", e.getMessage());
        } catch (IOException e) {
            return error(500, "save_failed", "cannot save: " + e.getMessage());
        } catch (IllegalStateException e) {
            return error(409, "busy", e.getMessage());
        }
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ok", true);
        m.put("problems", new ArrayList<Object>(next.problems()));
        return json(200, m);
    }

    private Response testConnection(Request req) {
        Map<String, Object> b = parse(req.body);
        AppConfig cfg = api.config();
        String accountId = str(b, "accountId");
        String url = str(b, "url");
        SyncConfig conn;
        if (url.length() == 0) {
            conn = cfg.connection(accountId);
            if (conn == null)
                return error(400, "unknown_account", "unknown account");
        } else {
            String user = str(b, "user");
            String pass = str(b, "apppass");
            if (pass.length() == 0) {
                // Not retyped: the stored one, only for the same URL and user it was saved for.
                pass = cfg.storedPasswordFor(accountId, url, user);
                if (pass == null)
                    return error(400, "password_needed", "type the app password (the server or user changed)");
            }
            conn = new SyncConfig(url, user, pass, "", "");
        }
        if (!conn.url.toLowerCase(Locale.US).startsWith("https://"))
            return error(400, "https_required", "server URL must start with https://");
        if (conn.user.length() == 0 || conn.appPassword.length() == 0)
            return error(400, "password_needed", "user and app password are needed");
        return json(200, api.testConnection(conn));
    }

    private Response report(String name) {
        for (String r : REPORTS)
            if (r.equals(name)) {
                File f = api.reportFile(name);
                if (f == null || !f.isFile())
                    return error(404, "not_found", name + " does not exist yet");
                try {
                    Response resp = new Response(200, readFile(f, 4 * 1024 * 1024));
                    resp.type = "text/plain; charset=utf-8";
                    resp.headers.put("Content-Disposition", "attachment; filename=\"" + name + "\"");
                    return resp;
                } catch (IOException e) {
                    return error(500, "internal", "cannot read " + name);
                }
            }
        return error(404, "not_found", "no such report");
    }

    private Response asset(Request req) {
        if (!req.method.equals("GET") && !req.method.equals("HEAD"))
            return error(405, "bad_request", "method not allowed");
        String p = req.path.equals("/") ? "index.html" : req.path.substring(1);
        if (!p.matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*\\.(html|js|css|svg|png|ico)"))
            return error(404, "not_found", "not found");
        byte[] b;
        try {
            b = assets == null ? null : assets.get(p);
        } catch (IOException e) {
            b = null;
        }
        if (b == null)
            return error(404, "not_found", "not found");
        Response r = new Response(200, b);
        r.type = type(p);
        return r;
    }

    static String type(String p) {
        if (p.endsWith(".html"))
            return "text/html; charset=utf-8";
        if (p.endsWith(".js"))
            return "application/javascript; charset=utf-8";
        if (p.endsWith(".css"))
            return "text/css; charset=utf-8";
        if (p.endsWith(".svg"))
            return "image/svg+xml";
        if (p.endsWith(".png"))
            return "image/png";
        return "image/x-icon";
    }

    /** The session token of this request if it is valid (and touches it), else null. */
    private String session(Request req) {
        String cookie = req.header("cookie");
        if (cookie == null)
            return null;
        String token = null;
        for (String part : cookie.split(";")) {
            String t = part.trim();
            if (t.startsWith(COOKIE + "="))
                token = t.substring(COOKIE.length() + 1);
        }
        if (token == null)
            return null;
        boolean wasConnected;
        synchronized (this) {
            long now = ticker.nanos();
            for (Iterator<Map.Entry<String, Long>> it = sessions.entrySet().iterator(); it.hasNext(); )
                if (now - it.next().getValue() > SESSION_IDLE_MS * 1000000L)
                    it.remove();
            Long last = sessions.get(token);
            if (last == null)
                return null;
            wasConnected = now - last < CONNECTED_MS * 1000000L;
            sessions.put(token, now);
        }
        if (!wasConnected)
            notifyLater();
        return token;
    }

    private String token() {
        byte[] b = new byte[16];
        random.nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b)
            s.append(String.format(Locale.US, "%02x", x & 0xff));
        return s.toString();
    }

    static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null)
            return false;
        int d = a.length() ^ b.length();
        for (int i = 0; i < b.length(); i++)
            d |= (i < a.length() ? a.charAt(i) : 0) ^ b.charAt(i);
        return d == 0;
    }

    // --- HTTP ------------------------------------------------------------------------------------------------

    static final class BadRequest extends IOException {
        final int status;

        BadRequest(int status, String msg) {
            super(msg);
            this.status = status;
        }
    }

    static final class Request {
        String method;
        String path;
        String rawQuery = "";
        final Map<String, String> headers = new HashMap<String, String>();
        String body = "";

        String header(String name) {
            return headers.get(name);
        }

        String query(String key) {
            for (String kv : rawQuery.split("&")) {
                int i = kv.indexOf('=');
                if (i > 0 && kv.substring(0, i).equals(key))
                    return kv.substring(i + 1);
            }
            return null;
        }

        static Request read(InputStream in) throws IOException {
            String line = readLine(in);
            if (line == null || line.length() == 0)
                return null;
            String[] parts = line.split(" ");
            if (parts.length != 3 || !parts[2].startsWith("HTTP/1."))
                throw new BadRequest(400, "bad request line");
            Request r = new Request();
            r.method = parts[0].toUpperCase(Locale.US);
            String target = parts[1];
            int q = target.indexOf('?');
            r.path = q < 0 ? target : target.substring(0, q);
            if (q >= 0)
                r.rawQuery = target.substring(q + 1);
            if (r.path.contains(".."))
                throw new BadRequest(400, "bad path");
            int count = 0;
            while (true) {
                String h = readLine(in);
                if (h == null)
                    throw new BadRequest(400, "headers cut short");
                if (h.length() == 0)
                    break;
                if (++count > 60)
                    throw new BadRequest(431, "too many headers");
                int i = h.indexOf(':');
                if (i > 0)
                    r.headers.put(h.substring(0, i).trim().toLowerCase(Locale.US), h.substring(i + 1).trim());
            }
            String len = r.headers.get("content-length");
            if (r.headers.containsKey("transfer-encoding"))
                throw new BadRequest(411, "send a Content-Length");
            if (len != null) {
                int n;
                try {
                    n = Integer.parseInt(len);
                } catch (NumberFormatException e) {
                    throw new BadRequest(400, "bad Content-Length");
                }
                if (n < 0 || n > MAX_BODY)
                    throw new BadRequest(413, "body too big");
                byte[] b = new byte[n];
                int got = 0;
                while (got < n) {
                    int k = in.read(b, got, n - got);
                    if (k < 0)
                        throw new BadRequest(400, "body cut short");
                    got += k;
                }
                r.body = new String(b, "UTF-8");
            }
            return r;
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream(128);
            int c;
            while ((c = in.read()) >= 0) {
                if (c == '\n')
                    break;
                if (c != '\r')
                    b.write(c);
                if (b.size() > 8192)
                    throw new BadRequest(431, "line too long");
            }
            if (c < 0 && b.size() == 0)
                return null;
            return b.toString("ISO-8859-1");
        }
    }

    static final class Response {
        final int status;
        String type = "application/json; charset=utf-8";
        final Map<String, String> headers = new LinkedHashMap<String, String>();
        String body;
        byte[] bytes;
        /** If > 0: instead of bytes, this many generated bytes are streamed (the Wi-Fi speed test). */
        long stream;

        Response(int status, String body) {
            this.status = status;
            this.body = body;
        }

        Response(int status, byte[] bytes) {
            this.status = status;
            this.bytes = bytes;
        }

        byte[] bytes() throws IOException {
            return bytes != null ? bytes : body.getBytes("UTF-8");
        }
    }

    /** Sends the response; returns the body bytes written (for a streamed one, how far it got). */
    static long send(OutputStream out, Response r, boolean headOnly) throws IOException {
        byte[] b = r.bytes();
        long length = r.stream > 0 ? r.stream : b.length;
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(r.status).append(' ').append(reason(r.status)).append("\r\n");
        h.append("Content-Type: ").append(r.type).append("\r\n");
        h.append("Content-Length: ").append(length).append("\r\n");
        if (!r.headers.containsKey("Cache-Control"))
            h.append("Cache-Control: no-store\r\n");
        h.append("X-Content-Type-Options: nosniff\r\n");
        h.append("X-Frame-Options: DENY\r\n");
        h.append("Referrer-Policy: no-referrer\r\n");
        h.append("Content-Security-Policy: default-src 'self'; img-src 'self' data:; style-src 'self'; frame-ancestors 'none'\r\n");
        for (Map.Entry<String, String> e : r.headers.entrySet())
            h.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        h.append("Connection: close\r\n\r\n");
        long written = 0;
        try {
            out.write(h.toString().getBytes("ISO-8859-1"));
            if (!headOnly && r.stream > 0) {
                byte[] chunk = new byte[64 * 1024];
                new java.util.Random(1).nextBytes(chunk); // not compressible, no card read
                while (written < r.stream) {
                    int n = (int) Math.min(chunk.length, r.stream - written);
                    out.write(chunk, 0, n);
                    written += n;
                }
            } else if (!headOnly) {
                out.write(b);
                written = b.length;
            }
            out.flush();
        } catch (SocketException ignored) {
            // the phone went away
        }
        return written;
    }

    private static String reason(int s) {
        switch (s) {
            case 200:
                return "OK";
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 409:
                return "Conflict";
            case 429:
                return "Too Many Requests";
            case 503:
                return "Service Unavailable";
            default:
                return "Status";
        }
    }

    private static Response ok() {
        return new Response(200, "{\"ok\":true}");
    }

    private static Response json(int status, Map<String, Object> m) {
        return new Response(status, Json.write(m));
    }

    /**
     * A refused or failed API call goes to the camera's log (e.g. a profile the phone could not save). Not a session
     * that merely expired (401 outside the login) or a missing preview. The messages hold names, never passwords.
     */
    void noteFailure(Request req, Response r) {
        if (r.status < 400 || !req.path.startsWith("/api/"))
            return;
        if (r.status == 401 && !req.path.equals("/api/login"))
            return;
        if (r.status == 404 && req.path.equals("/api/thumb"))
            return;
        String why = "";
        try {
            Object o = r.body == null ? null : Json.parse(r.body);
            if (o instanceof Map)
                why = String.valueOf(((Map<?, ?>) o).get("code")) + ": " + ((Map<?, ?>) o).get("error");
        } catch (RuntimeException ignored) {
            // not JSON
        }
        api.note("Phone: " + req.method + " " + req.path + " -> " + r.status + (why.length() > 0 ? " " + why : ""));
    }

    static Response error(int status, String code, String msg) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("code", code);
        m.put("error", msg);
        return json(status, m);
    }

    @SuppressWarnings("unchecked")
    private static String decode(String s) {
        if (s == null)
            return null;
        try {
            return java.net.URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, Object> parse(String body) {
        try {
            Object o = Json.parse(body);
            if (o instanceof Map)
                return (Map<String, Object>) o;
        } catch (RuntimeException ignored) {
        }
        return new HashMap<String, Object>();
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? "" : String.valueOf(v);
    }

    private static byte[] readFile(File f, int max) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            long len = f.length();
            if (len > max)
                in.skip(len - max); // the end of a long log is what matters
            ByteArrayOutputStream b = new ByteArrayOutputStream((int) Math.min(len, max));
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0)
                b.write(buf, 0, n);
            return b.toByteArray();
        } finally {
            in.close();
        }
    }

    /** For tests: the list of sessions. */
    synchronized List<String> sessionTokens() {
        return new ArrayList<String>(sessions.keySet());
    }
}
