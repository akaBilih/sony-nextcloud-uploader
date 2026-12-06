package com.github.akabilih.ncupload.web;

import com.github.akabilih.ncupload.config.AppConfig;
import com.github.akabilih.ncupload.config.SecretBox;
import com.github.akabilih.ncupload.config.SyncConfig;
import com.github.akabilih.ncupload.json.Json;
import com.github.akabilih.ncupload.ledger.Vetoes;
import com.github.akabilih.ncupload.status.StatusTracker;
import com.github.akabilih.ncupload.status.SyncStatus;
import com.github.akabilih.ncupload.sync.Review;
import com.github.akabilih.ncupload.sync.UploadPlan;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ApiServerTest {
    private static final String PASS = "AbCdE-fGhIj-KlMnO-pQrSt-UvWxY";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final long[] now = {1000000000L};
    private final StatusTracker.Ticker ticker = new StatusTracker.Ticker() {
        public long nanos() {
            return now[0];
        }
    };
    private FakeApi api;
    private ApiServer server;

    final class FakeApi implements Api {
        final StatusTracker tracker = new StatusTracker("9.9", ticker);
        AppConfig config = new AppConfig();
        AppConfig saved;
        SyncConfig tested;
        final List<String> calls = new ArrayList<String>();
        File reports;

        public SyncStatus status() {
            return tracker.snapshot();
        }

        public AppConfig config() {
            return config;
        }

        public void saveConfig(AppConfig c) {
            saved = c;
            config = c;
        }

        public Map<String, Object> testConnection(SyncConfig c) {
            tested = c;
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("ok", true);
            m.put("tls", "TLSv1.3");
            return m;
        }

        public Refusal startUpload(boolean force) {
            calls.add(force ? "start!" : "start");
            return calls.size() > 1 && !force ? new Refusal("busy", "already uploading") : null;
        }

        public void stopUpload() {
            calls.add("stop");
        }

        public Refusal pauseUpload(boolean pause) {
            calls.add(pause ? "pause" : "resume");
            return null;
        }

        boolean busy;

        public Refusal setActiveProfile(String id) {
            if (busy)
                return new Refusal("busy", "an upload is running");
            if (config.profile(id) == null)
                return new Refusal("unknown_profile", "no such profile");
            config.activeProfile = id;
            calls.add("profile " + id);
            return null;
        }

        final Vetoes vetoes = Vetoes.inMemory();
        List<UploadPlan.Candidate> card = new ArrayList<UploadPlan.Candidate>();
        Review review;

        void plan() {
            review = Review.of(UploadPlan.build(card, config, null, vetoes));
        }

        public Review review() {
            return review;
        }

        public byte[] thumbnail(String shotId) {
            Review.Shot s = review == null ? null : review.shot(shotId);
            return s == null || s.isVideo() ? null : new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, (byte) 0xFF, (byte) 0xD9};
        }

        public Refusal setVeto(List<String> ids, boolean veto) {
            if (busy)
                return new Refusal("busy", "an upload is running");
            review.setVeto(vetoes, ids, veto);
            plan();
            return null;
        }

        public List<String> log(int lines) {
            return Collections.singletonList("hello " + lines);
        }

        final List<String> notes = new ArrayList<String>();

        public void note(String line) {
            notes.add(line);
        }

        public File reportFile(String name) {
            return new File(reports, name);
        }
    }

    @Before
    public void setUp() throws IOException {
        api = new FakeApi();
        api.reports = tmp.newFolder("NCSYNC");
        setUpConfig();
        server = new ApiServer(api, new ApiServer.Assets() {
            public byte[] get(String path) throws IOException {
                return path.equals("index.html") ? "<html>hi</html>".getBytes("UTF-8")
                        : path.equals("app.js") || path.equals("app.css") ? "x".getBytes("UTF-8") : null;
            }
        }, ticker);
        server.start(0);
    }

    private void setUpConfig() throws IOException {
        api.config = new AppConfig();
        api.config.box = SecretBox.loadOrCreate(new File(tmp.getRoot(), "KEY.BIN"));
        api.config.servers.add(new AppConfig.Server("s1", "Casa", "https://drive.example.org"));
        AppConfig.Account a = new AppConfig.Account("a1", "s1", "biel", "");
        api.config.setPassword(a, PASS);
        api.config.accounts.add(a);
        api.config.rules.add(new AppConfig.Rule("r1", "Todo", "2026-01-01", "", "a1", "/Fotos/{yyyy}"));
    }

    @After
    public void tearDown() {
        server.stop();
    }

    static final class Res {
        int status;
        final Map<String, String> headers = new LinkedHashMap<String, String>();
        String body;

        @SuppressWarnings("unchecked")
        Map<String, Object> json() {
            return (Map<String, Object>) Json.parse(body);
        }
    }

    private Res call(String method, String path, String cookie, String body) throws IOException {
        return call(method, path, cookie, body, "application/json", null);
    }

    private Res call(String method, String path, String cookie, String body, String type, String origin) throws IOException {
        Socket s = new Socket(InetAddress.getLoopbackAddress(), server.port());
        try {
            s.setSoTimeout(5000);
            byte[] b = body == null ? new byte[0] : body.getBytes("UTF-8");
            StringBuilder h = new StringBuilder();
            h.append(method).append(' ').append(path).append(" HTTP/1.1\r\nHost: 192.0.2.20:8080\r\n");
            if (cookie != null)
                h.append("Cookie: ").append(cookie).append("\r\n");
            if (body != null) {
                if (type != null)
                    h.append("Content-Type: ").append(type).append("\r\n");
                h.append("Content-Length: ").append(b.length).append("\r\n");
            }
            if (origin != null)
                h.append("Origin: ").append(origin).append("\r\n");
            h.append("\r\n");
            OutputStream out = s.getOutputStream();
            out.write(h.toString().getBytes("ISO-8859-1"));
            out.write(b);
            out.flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0)
                all.write(buf, 0, n);
            String text = all.toString("UTF-8");
            int split = text.indexOf("\r\n\r\n");
            String[] lines = text.substring(0, split).split("\r\n");
            Res r = new Res();
            r.status = Integer.parseInt(lines[0].split(" ")[1]);
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                r.headers.put(lines[i].substring(0, c).toLowerCase(), lines[i].substring(c + 1).trim());
            }
            r.body = text.substring(split + 4);
            return r;
        } finally {
            s.close();
        }
    }

    private String login() throws IOException {
        Res r = call("POST", "/api/login", null, "{\"pin\":\"" + server.pin() + "\"}");
        assertEquals(r.body, 200, r.status);
        String c = r.headers.get("set-cookie");
        assertTrue(c, c.contains("HttpOnly") && c.contains("SameSite=Strict"));
        return c.substring(0, c.indexOf(';'));
    }

    /** 0.8.2: the page's keep-alive counts as use (the camera keeps the page open), status polling does not. */
    @Test
    public void pingKeepsThePageOpenStatusDoesNot() throws Exception {
        assertEquals(401, call("GET", "/api/ping", null, null).status);
        String cookie = login();
        now[0] += 90 * 1000000000L;
        assertEquals(200, call("GET", "/api/status", cookie, null).status);
        assertTrue(server.idleMillis() >= 90000);
        assertEquals(200, call("GET", "/api/ping", cookie, null).status);
        assertEquals(0, server.idleMillis());
    }

    @Test
    public void everythingNeedsThePin() throws Exception {
        assertEquals(6, server.pin().length());
        assertEquals(401, call("GET", "/api/status", null, null).status);
        assertEquals(401, call("GET", "/api/config", "ncsync=0123456789abcdef0123456789abcdef", null).status);
        assertEquals(false, call("GET", "/api/session", null, null).json().get("authenticated"));
        String cookie = login();
        assertEquals(true, call("GET", "/api/session", cookie, null).json().get("authenticated"));
        Res st = call("GET", "/api/status", cookie, null);
        assertEquals(200, st.status);
        assertEquals("starting", st.json().get("state"));
        assertEquals("no-store", st.headers.get("cache-control"));
        assertEquals(1, server.connectedPhones());

        // A new PIN logs everyone out
        server.newPin();
        assertEquals(401, call("GET", "/api/status", cookie, null).status);
    }

    @Test
    public void wrongPinsLockForAMinute() throws Exception {
        String wrong = server.pin().equals("000000") ? "111111" : "000000";
        for (int i = 1; i <= ApiServer.MAX_FAILS; i++) {
            Res r = call("POST", "/api/login", null, "{\"pin\":\"" + wrong + "\"}");
            assertEquals(401, r.status);
            assertEquals((long) (ApiServer.MAX_FAILS - i), r.json().get("attemptsLeft"));
        }
        // Locked: even the right PIN is refused
        Res locked = call("POST", "/api/login", null, "{\"pin\":\"" + server.pin() + "\"}");
        assertEquals(429, locked.status);
        assertEquals("60", locked.headers.get("retry-after"));
        now[0] += 61 * 1000000000L;
        login();
    }

    @Test
    @SuppressWarnings("unchecked")
    public void configHidesPasswordsAndKeepsThemOnPut() throws Exception {
        String cookie = login();
        Res g = call("GET", "/api/config", cookie, null);
        assertEquals(200, g.status);
        assertFalse(g.body, g.body.contains(PASS));
        assertFalse(g.body, g.body.contains("v1:"));
        assertFalse(g.body, g.body.contains("apppass\""));
        Map<String, Object> cfg = g.json();
        Map<String, Object> acc = (Map<String, Object>) ((List<Object>) cfg.get("accounts")).get(0);
        assertEquals(true, acc.get("apppassSet"));

        // Send back what we got, with a renamed rule and a new rule first: passwords stay
        List<Object> rules = (List<Object>) cfg.get("rules");
        ((Map<String, Object>) rules.get(0)).put("name", "Todo 2");
        rules.add(0, Json.parse("{\"name\":\"Viaje\",\"dateFrom\":\"2026-12-01\",\"dateTo\":\"2026-12-31\",\"kinds\":[\"JPG\",\"ARW\"],\"accountId\":\"a1\",\"folder\":\"/Viaje\"}"));
        String body = Json.write(cfg).replace("\n", "").replaceAll(":\\s+", ":").replaceAll(",\\s+", ",")
                .replaceAll("\\[\\s+", "[").replaceAll("\\{\\s+", "{").replaceAll("\\s+\\]", "]").replaceAll("\\s+\\}", "}");
        Res p = call("PUT", "/api/config", cookie, body);
        assertEquals(p.body, 200, p.status);
        assertEquals("Viaje", api.saved.rules.get(0).name);
        assertEquals("Todo 2", api.saved.rules.get(1).name);
        assertEquals(PASS, api.saved.connection("a1").appPassword);
        assertTrue(api.saved.account("a1").appPassword.startsWith("v1:"));

        // A new password replaces it, sealed
        Res p2 = call("PUT", "/api/config", cookie, body.replace("\"apppassSet\":true", "\"apppass\":\"neu-123\""));
        assertEquals(p2.body, 200, p2.status);
        assertEquals("neu-123", api.saved.connection("a1").appPassword);
        assertTrue(api.saved.account("a1").appPassword.startsWith("v1:"));

        // Moving the server to another URL drops the stored password (it must be typed again)
        Res moved = call("PUT", "/api/config", cookie, body.replace("drive.example.org", "evil.example.org"));
        assertEquals(moved.body, 200, moved.status);
        assertEquals("", api.saved.account("a1").appPassword);
        assertTrue(call("GET", "/api/config", cookie, null).body.replaceAll("\\s", "").contains("\"apppassSet\":false"));
        api.config = api.saved = null;
        setUpConfig();
        Res p3 = call("PUT", "/api/config", cookie, body);
        assertEquals(200, p3.status);

        // Plain http server, unknown account, bad date: refused
        assertEquals(400, call("PUT", "/api/config", cookie, body.replace("https://", "http://")).status);
        assertEquals(400, call("PUT", "/api/config", cookie, body.replace("\"accountId\":\"a1\",\"folder\":\"/Viaje\"", "\"accountId\":\"zz\",\"folder\":\"/Viaje\"")).status);
        assertEquals(400, call("PUT", "/api/config", cookie, body.replace("2026-12-31", "31-12-2026")).status);
        assertEquals(400, call("PUT", "/api/config", cookie, "nope").status);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void photosAreReviewedAndVetoedFromThePhone() throws Exception {
        String cookie = login();
        // before the first scan: an empty review
        assertEquals(0, ((List<Object>) call("GET", "/api/review", cookie, null).json().get("shots")).size());
        File d = tmp.newFolder("DCIM", "100MSDCF");
        api.card.add(new UploadPlan.Candidate(new File(d, "DSC00001.JPG"), "DCIM/100MSDCF/DSC00001.JPG", 5, 1, "2026-12-01", "JPG"));
        api.card.add(new UploadPlan.Candidate(new File(d, "DSC00001.ARW"), "DCIM/100MSDCF/DSC00001.ARW", 20, 1, "2026-12-01", "ARW"));
        api.card.add(new UploadPlan.Candidate(new File(d, "C0001.MP4"), "PRIVATE/M4ROOT/CLIP/C0001.MP4", 90, 1, "2026-12-02", "VIDEO"));
        api.plan();

        Map<String, Object> r = call("GET", "/api/review", cookie, null).json();
        List<Object> shots = (List<Object>) r.get("shots");
        assertEquals(2, shots.size()); // the pair is one shot
        Map<String, Object> pair = (Map<String, Object>) shots.get(0);
        assertEquals("DCIM/100MSDCF/DSC00001", pair.get("id"));
        assertEquals("JPG+ARW", pair.get("kinds"));
        assertEquals(25L, pair.get("bytes"));
        assertEquals(Boolean.FALSE, pair.get("vetoed"));
        assertEquals(Boolean.FALSE, ((Map<String, Object>) shots.get(1)).get("thumb"));
        assertEquals(2, ((List<Object>) r.get("days")).size());

        Res img = call("GET", "/api/thumb?id=DCIM%2F100MSDCF%2FDSC00001", cookie, null);
        assertEquals(200, img.status);
        assertEquals("image/jpeg", img.headers.get("content-type"));
        assertTrue(img.headers.get("cache-control").startsWith("private"));
        assertEquals(404, call("GET", "/api/thumb?id=PRIVATE%2FM4ROOT%2FCLIP%2FC0001", cookie, null).status);
        assertEquals(404, call("GET", "/api/thumb?id=nope", cookie, null).status);
        assertEquals(401, call("GET", "/api/thumb?id=DCIM%2F100MSDCF%2FDSC00001", null, null).status);

        assertEquals(200, call("POST", "/api/veto", cookie, "{\"ids\":[\"DCIM/100MSDCF/DSC00001\"],\"veto\":true}").status);
        assertEquals(2, api.vetoes.size()); // both files of the pair
        pair = (Map<String, Object>) ((List<Object>) call("GET", "/api/review", cookie, null).json().get("shots")).get(0);
        assertEquals(Boolean.TRUE, pair.get("vetoed"));
        assertEquals(400, call("POST", "/api/veto", cookie, "{\"ids\":[]}").status);
        api.busy = true;
        assertEquals(409, call("POST", "/api/veto", cookie, "{\"ids\":[\"x\"],\"veto\":false}").status);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void accountsAreWhoUsesTheCameraAndOwnTheirRules() throws Exception {
        api.config.normalizeProfiles(); // one account, so one person
        String cookie = login();
        Map<String, Object> cfg = call("GET", "/api/config", cookie, null).json();
        List<Object> profiles = (List<Object>) cfg.get("profiles");
        assertEquals(1, profiles.size());
        assertEquals("a1", ((Map<String, Object>) profiles.get(0)).get("id"));
        assertEquals("biel", ((Map<String, Object>) profiles.get(0)).get("name"));
        assertEquals("a1", cfg.get("activeProfile"));

        // A second account with a rule of its own (the page sends the ids it made)
        ((List<Object>) cfg.get("accounts")).add(Json.parse("{\"id\":\"a2\",\"serverId\":\"s1\",\"user\":\"sam\",\"name\":\"Sam\",\"apppass\":\"y\"}"));
        ((List<Object>) cfg.get("rules")).add(Json.parse("{\"name\":\"Viaje\",\"dateFrom\":\"\",\"dateTo\":\"\",\"kinds\":[\"JPG\"],\"accountId\":\"a2\",\"folder\":\"/Sam\"}"));
        Res p = call("PUT", "/api/config", cookie, Json.write(cfg));
        assertEquals(p.body, 200, p.status);
        assertEquals(2, api.saved.profiles.size());
        assertEquals("Sam", api.saved.profileName(api.saved.profiles.get(1)));
        assertEquals("a2", api.saved.rules.get(1).profileId);
        assertEquals("a1", api.saved.activeProfile().id); // a PUT does not switch
        assertEquals(1, api.saved.activeRules().size());

        // Switching: own endpoint (an account id); unknown or busy refused
        assertEquals(200, call("POST", "/api/profile/active", cookie, "{\"id\":\"a2\"}").status);
        assertEquals("a2", api.config.activeProfile().id);
        assertEquals("a2", call("GET", "/api/config", cookie, null).json().get("activeProfile"));
        assertEquals(404, call("POST", "/api/profile/active", cookie, "{\"id\":\"zz\"}").status);
        api.busy = true;
        Res busy = call("POST", "/api/profile/active", cookie, "{\"id\":\"a1\"}");
        assertEquals(409, busy.status);
        assertEquals("busy", busy.json().get("code"));

        // A rule for an account that does not exist: refused, and in the camera's log
        String body = Json.write(call("GET", "/api/config", cookie, null).json());
        assertEquals(400, call("PUT", "/api/config", cookie, body.replace("\"accountId\": \"a2\"", "\"accountId\": \"a7\"")
                .replace("\"accountId\":\"a2\"", "\"accountId\":\"a7\"")).status);
        assertTrue(api.notes.toString(), api.notes.get(api.notes.size() - 1)
                .startsWith("Phone: PUT /api/config -> 400 invalid_config: rule Viaje: unknown account a7"));
    }

    @Test
    public void mutationsMustBeSameOriginJson() throws Exception {
        String cookie = login();
        assertEquals(415, call("POST", "/api/upload/start", cookie, "{}", "text/plain", null).status);
        assertEquals(415, call("POST", "/api/upload/start", cookie, "a=b", "application/x-www-form-urlencoded", null).status);
        assertEquals(403, call("POST", "/api/upload/start", cookie, "{}", "application/json", "http://evil.example").status);
        assertEquals(403, call("POST", "/api/upload/start", cookie, "{}", "application/json", "https://evil.example").status);
        assertTrue(api.calls.isEmpty());
        assertEquals(200, call("POST", "/api/upload/start", cookie, "{}", "application/json", "http://192.0.2.20:8080").status);
        Res busy = call("POST", "/api/upload/start", cookie, "{}");
        assertEquals(409, busy.status);
        assertEquals("busy", busy.json().get("code"));
        assertEquals(200, call("POST", "/api/upload/start", cookie, "{\"force\":true}").status);
        assertEquals(200, call("POST", "/api/upload/pause", cookie, "{}").status);
        assertEquals(200, call("POST", "/api/upload/resume", cookie, "{}").status);
        assertEquals(200, call("POST", "/api/upload/stop", cookie, "{}").status);
        assertEquals("[start, start, start!, pause, resume, stop]", api.calls.toString());
    }

    @Test
    public void testConnectionUsesStoredPasswordWhenNotRetyped() throws Exception {
        String cookie = login();
        assertEquals(200, call("POST", "/api/test-connection", cookie, "{\"accountId\":\"a1\"}").status);
        assertEquals(PASS, api.tested.appPassword);
        // Same URL and user, password not retyped: the stored one is used
        Res same = call("POST", "/api/test-connection", cookie,
                "{\"accountId\":\"a1\",\"url\":\"https://drive.example.org/\",\"user\":\"biel\",\"apppass\":\"\"}");
        assertEquals(true, same.json().get("ok"));
        assertEquals(PASS, api.tested.appPassword);
        // Another host or user: the stored password is never sent there
        api.tested = null;
        Res other = call("POST", "/api/test-connection", cookie,
                "{\"accountId\":\"a1\",\"url\":\"https://evil.example.org\",\"user\":\"biel\",\"apppass\":\"\"}");
        assertEquals(400, other.status);
        assertEquals("password_needed", other.json().get("code"));
        assertEquals(400, call("POST", "/api/test-connection", cookie,
                "{\"accountId\":\"a1\",\"url\":\"https://drive.example.org\",\"user\":\"eve\",\"apppass\":\"\"}").status);
        assertNull(api.tested);
        // With the password typed, any https server can be tested
        assertEquals(200, call("POST", "/api/test-connection", cookie,
                "{\"url\":\"https://other.example.org\",\"user\":\"b\",\"apppass\":\"typed\"}").status);
        assertEquals("typed", api.tested.appPassword);
        assertEquals(400, call("POST", "/api/test-connection", cookie,
                "{\"url\":\"http://x.example.org\",\"user\":\"b\",\"apppass\":\"p\"}").status);
        assertEquals(400, call("POST", "/api/test-connection", cookie, "{\"accountId\":\"nope\"}").status);
    }

    @Test
    public void logReportsAndAssets() throws Exception {
        String cookie = login();
        assertEquals("[hello 50]", call("GET", "/api/log?lines=50", cookie, null).json().get("lines").toString());
        assertEquals(404, call("GET", "/api/report/LOG.TXT", cookie, null).status);
        FileOutputStream f = new FileOutputStream(new File(api.reports, "LOG.TXT"));
        f.write("line 1\n".getBytes("UTF-8"));
        f.close();
        Res rep = call("GET", "/api/report/LOG.TXT", cookie, null);
        assertEquals(200, rep.status);
        assertEquals("line 1\n", rep.body);
        assertTrue(rep.headers.get("content-disposition").contains("LOG.TXT"));
        assertEquals(404, call("GET", "/api/report/LEDGER.JSN", cookie, null).status);
        assertEquals(400, call("GET", "/api/report/../LOG.TXT", cookie, null).status);

        Res page = call("GET", "/", null, null);
        assertEquals(200, page.status);
        assertEquals("<html>hi</html>", page.body);
        assertTrue(page.headers.get("content-type").startsWith("text/html"));
        assertNotNull(page.headers.get("content-security-policy"));
        assertEquals(404, call("GET", "/nope.js", null, null).status);
        // The login page needs its script and style before any PIN, with types nosniff accepts.
        Res js = call("GET", "/app.js", null, null);
        assertEquals(200, js.status);
        assertTrue(js.headers.get("content-type").startsWith("application/javascript"));
        assertEquals("nosniff", js.headers.get("x-content-type-options"));
        Res css = call("GET", "/app.css", null, null);
        assertEquals(200, css.status);
        assertTrue(css.headers.get("content-type").startsWith("text/css"));
        assertEquals(400, call("GET", "/../x.html", null, null).status);
    }

    @Test
    public void logoutAndIdle() throws Exception {
        String cookie = login();
        now[0] += 5 * 1000000000L;
        assertTrue(server.idleMillis() >= 5000);
        // Polling status or the log is not use: the idle switch-off still fires while the page sits open.
        assertEquals(200, call("GET", "/api/status", cookie, null).status);
        assertEquals(200, call("GET", "/api/log?lines=5", cookie, null).status);
        assertTrue(server.idleMillis() >= 5000);
        assertEquals(200, call("GET", "/api/config", cookie, null).status);
        assertEquals(0, server.idleMillis());
        assertEquals(200, call("POST", "/api/logout", cookie, "{}").status);
        assertEquals(401, call("GET", "/api/status", cookie, null).status);
        assertEquals(0, server.connectedPhones());
    }

    @Test
    public void constantTimeCompare() {
        assertTrue(ApiServer.constantTimeEquals("123456", "123456"));
        assertFalse(ApiServer.constantTimeEquals("12345", "123456"));
        assertFalse(ApiServer.constantTimeEquals("1234567", "123456"));
        assertFalse(ApiServer.constantTimeEquals(null, "123456"));
    }
}
