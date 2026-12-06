package com.github.akabilih.ncupload.webdav;

import com.github.akabilih.ncupload.net.HttpClient;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** WebDavClient against a tiny in-memory fake Nextcloud over plain sockets (TLS is tested elsewhere). */
public class WebDavClientTest {
    private FakeDav server;

    @Before
    public void start() throws IOException {
        server = new FakeDav();
    }

    @After
    public void stop() throws IOException {
        server.close();
    }

    private WebDavClient client(String password) {
        return new WebDavClient(new WebDavClient.Opener() {
            public HttpClient.Transport open() throws IOException {
                final Socket s = new Socket(InetAddress.getLoopbackAddress(), server.port());
                s.setSoTimeout(5000);
                return new HttpClient.Transport() {
                    public InputStream getInputStream() throws IOException {
                        return s.getInputStream();
                    }

                    public OutputStream getOutputStream() throws IOException {
                        return s.getOutputStream();
                    }

                    public void close() {
                        try {
                            s.close();
                        } catch (IOException e) {
                            // ignore
                        }
                    }
                };
            }
        }, "cloud.test", "", "biel", password);
    }

    @Test
    public void uploadsOnOneKeptAliveConnection() throws Exception {
        WebDavClient c = client("secret");
        c.mkdirs("Camera/2026/12 Diciembre");
        byte[] data = new byte[100000];
        for (int i = 0; i < data.length; i++)
            data[i] = (byte) i;
        c.put("Camera/2026/12 Diciembre/DSC00001.ARW", WebDavClient.bytes(data), 1796400000L);
        assertEquals(100000, c.size("Camera/2026/12 Diciembre/DSC00001.ARW"));
        assertEquals(-1, c.size("Camera/nope.jpg"));
        c.close();

        assertEquals(1, c.connectionsOpened());
        assertTrue(server.folders.contains("/remote.php/dav/files/biel/Camera/2026/12%20Diciembre/"));
        assertEquals(100000, server.files.get("/remote.php/dav/files/biel/Camera/2026/12%20Diciembre/DSC00001.ARW").length);
        assertEquals("1796400000", server.lastMtime);
        assertEquals("Basic YmllbDpzZWNyZXQ=", server.lastAuth);
    }

    @Test
    public void existingFoldersAreFine() throws Exception {
        WebDavClient c = client("secret");
        c.mkdirs("A/B");
        WebDavClient d = client("secret");
        d.mkdirs("A/B/C"); // A and B answer 405
        assertTrue(server.folders.contains("/remote.php/dav/files/biel/A/B/C/"));
    }

    @Test
    public void reconnectsWhenTheServerDropsAnIdleConnection() throws Exception {
        server.closeAfterRequests = 1;
        WebDavClient c = client("secret");
        c.mkdirs("X");
        c.put("X/a.jpg", WebDavClient.bytes(new byte[10]), 0);
        assertEquals(10, c.size("X/a.jpg"));
        assertTrue(c.connectionsOpened() >= 3);
    }

    @Test
    public void wrongPasswordIsReported() throws Exception {
        try {
            client("wrong").mkdirs("A");
            fail();
        } catch (WebDavClient.WebDavException e) {
            assertEquals(401, e.status);
        }
    }

    @Test
    public void rejectsDotDot() throws Exception {
        try {
            client("secret").size("../other/file");
            fail();
        } catch (IllegalArgumentException e) {
            // expected
        }
    }

    @Test
    public void encodesSegments() {
        assertEquals("12%20Diciembre", WebDavClient.encodeSegment("12 Diciembre"));
        assertEquals("a%C3%B1o%2B1", WebDavClient.encodeSegment("año+1"));
    }

    /** A fake WebDAV server: MKCOL, PUT, PROPFIND (Depth 0) with keep-alive, password "secret". */
    static final class FakeDav {
        final ServerSocket ss = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        final Set<String> folders = Collections.synchronizedSet(new HashSet<String>());
        final Map<String, byte[]> files = Collections.synchronizedMap(new HashMap<String, byte[]>());
        final List<Socket> sockets = new ArrayList<Socket>();
        volatile int closeAfterRequests = Integer.MAX_VALUE;
        volatile String lastMtime;
        volatile String lastAuth;
        /** Final names whose next MOVE gets "423 Locked" (as Nextcloud while a cut upload is still running). */
        final Map<String, Integer> lockedMoves = Collections.synchronizedMap(new HashMap<String, Integer>());
        final List<String> methods = Collections.synchronizedList(new ArrayList<String>());

        FakeDav() throws IOException {
            folders.add("/remote.php/dav/files/biel/");
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        while (true) {
                            final Socket s = ss.accept();
                            synchronized (sockets) {
                                sockets.add(s);
                            }
                            new Thread(new Runnable() {
                                public void run() {
                                    serve(s);
                                }
                            }).start();
                        }
                    } catch (IOException e) {
                        // closed
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return ss.getLocalPort();
        }

        void close() throws IOException {
            ss.close();
            synchronized (sockets) {
                for (Socket s : sockets)
                    s.close();
            }
        }

        private void serve(Socket s) {
            try {
                InputStream in = s.getInputStream();
                OutputStream out = s.getOutputStream();
                for (int n = 0; n < closeAfterRequests; n++) {
                    String line = readLine(in);
                    if (line == null)
                        return;
                    String[] req = line.split(" ");
                    Map<String, String> h = new HashMap<String, String>();
                    String l;
                    while ((l = readLine(in)) != null && l.length() > 0) {
                        int c = l.indexOf(':');
                        h.put(l.substring(0, c).trim().toLowerCase(), l.substring(c + 1).trim());
                    }
                    byte[] body = new byte[h.containsKey("content-length") ? Integer.parseInt(h.get("content-length")) : 0];
                    int got = 0;
                    while (got < body.length) {
                        int r = in.read(body, got, body.length - got);
                        if (r < 0)
                            return;
                        got += r;
                    }
                    lastAuth = h.get("authorization");
                    if (!"Basic YmllbDpzZWNyZXQ=".equals(lastAuth)) {
                        respond(out, 401, "Unauthorized", "");
                        continue;
                    }
                    String method = req[0], path = req[1];
                    methods.add(method);
                    if (method.equals("MKCOL")) {
                        if (folders.contains(path)) {
                            respond(out, 405, "Method Not Allowed", "");
                        } else if (!folders.contains(path.substring(0, path.lastIndexOf('/', path.length() - 2) + 1))) {
                            respond(out, 409, "Conflict", "");
                        } else {
                            folders.add(path);
                            respond(out, 201, "Created", "");
                        }
                    } else if (method.equals("PUT")) {
                        files.put(path, body);
                        lastMtime = h.get("x-oc-mtime");
                        respond(out, 201, "Created", "");
                    } else if (method.equals("MOVE")) {
                        String dest = h.get("destination");
                        dest = dest.substring(dest.indexOf('/', "https://".length()));
                        Integer locks = lockedMoves.get(dest);
                        if (locks != null && locks > 0) {
                            lockedMoves.put(dest, locks - 1);
                            respond(out, 423, "Locked", "");
                        } else if (!files.containsKey(path)) {
                            respond(out, 404, "Not Found", "");
                        } else if (files.containsKey(dest) && "F".equals(h.get("overwrite"))) {
                            respond(out, 412, "Precondition Failed", "");
                        } else {
                            files.put(dest, files.remove(path));
                            respond(out, 201, "Created", "");
                        }
                    } else if (method.equals("DELETE")) {
                        respond(out, files.remove(path) != null ? 204 : 404, "OK", "");
                    } else if (method.equals("PROPFIND") && path.endsWith("/") && "1".equals(h.get("depth"))) {
                        StringBuilder x = new StringBuilder("<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">"
                                + "<d:response><d:href>" + path + "</d:href></d:response>");
                        synchronized (files) {
                            for (String k : files.keySet())
                                if (k.startsWith(path) && k.indexOf('/', path.length()) < 0)
                                    x.append("<d:response><d:href>").append(k).append("</d:href></d:response>");
                        }
                        respond(out, 207, "Multi-Status", x.append("</d:multistatus>").toString());
                    } else if (method.equals("PROPFIND")) {
                        byte[] f = files.get(path);
                        if (f == null)
                            respond(out, 404, "Not Found", "");
                        else
                            respond(out, 207, "Multi-Status", "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\"><d:response>"
                                    + "<d:propstat><d:prop><d:getcontentlength>" + f.length + "</d:getcontentlength>"
                                    + "</d:prop></d:propstat></d:response></d:multistatus>");
                    } else {
                        respond(out, 400, "Bad Request", "");
                    }
                }
            } catch (IOException e) {
                // client went away
            } finally {
                try {
                    s.close();
                } catch (IOException e) {
                    // ignore
                }
            }
        }

        private static void respond(OutputStream out, int status, String reason, String body) throws IOException {
            byte[] b = body.getBytes("UTF-8");
            out.write(("HTTP/1.1 " + status + " " + reason + "\r\nContent-Length: " + b.length + "\r\n\r\n").getBytes("UTF-8"));
            out.write(b);
            out.flush();
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) >= 0) {
                if (c == '\n')
                    break;
                if (c != '\r')
                    b.write(c);
            }
            if (c < 0 && b.size() == 0)
                return null;
            return b.toString("ISO-8859-1");
        }
    }
}
