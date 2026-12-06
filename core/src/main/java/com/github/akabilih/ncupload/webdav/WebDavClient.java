package com.github.akabilih.ncupload.webdav;

import com.github.akabilih.ncupload.bc.util.encoders.Base64;
import com.github.akabilih.ncupload.net.CertificateValidationException;
import com.github.akabilih.ncupload.net.HttpClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The few WebDAV calls the uploader needs against Nextcloud, on one kept-alive connection where the server allows it:
 * create a folder path (MKCOL), stream a file up (PUT with a fixed Content-Length, never buffered), and read a
 * file's size back (PROPFIND) to verify the upload.
 * <p>
 * Paths are relative to the account's files root, e.g. {@code "Photos/2026/IMG.JPG"}; the client adds
 * {@code /remote.php/dav/files/<user>/} and percent-encodes each segment. Credentials only go over the
 * {@link Opener}'s connection, which must be TLS (see {@link com.github.akabilih.ncupload.net.SecureConnections}).
 */
public final class WebDavClient {
    /** Opens a new connection to the server (TLS); called again when a kept-alive connection was closed. */
    public interface Opener {
        HttpClient.Transport open() throws IOException, CertificateValidationException;
    }

    /** A request body that can be (re)opened, so a request can be retried on a fresh connection. */
    public interface Body {
        InputStream open() throws IOException;

        long length();
    }

    /** The server answered with an unexpected status. */
    public static class WebDavException extends IOException {
        public final int status;

        WebDavException(String msg, int status) {
            super(msg);
            this.status = status;
        }
    }

    private static final Pattern CONTENT_LENGTH =
            Pattern.compile("<(?:[A-Za-z0-9]+:)?getcontentlength[^>]*>\\s*(\\d+)\\s*<", Pattern.CASE_INSENSITIVE);

    private final Opener opener;
    private final String hostHeader;
    private final String filesRoot;
    private final String authorization;
    private final Set<String> knownFolders = new HashSet<String>();

    private volatile HttpClient.Transport conn;
    /** Set by {@link #abort()}: every request after it fails at once. */
    private volatile boolean aborted;
    private int connectionsOpened;
    private int retries;

    /**
     * @param hostHeader the Host header, e.g. "cloud.example.org" (with ":port" if not 443)
     * @param basePath   the server's path prefix if Nextcloud is not at the root, e.g. "/nextcloud", or ""
     */
    public WebDavClient(Opener opener, String hostHeader, String basePath, String user, String appPassword) {
        this.opener = opener;
        this.hostHeader = hostHeader;
        String base = basePath == null ? "" : basePath;
        while (base.endsWith("/"))
            base = base.substring(0, base.length() - 1);
        this.filesRoot = base + "/remote.php/dav/files/" + encodeSegment(user);
        try {
            this.authorization = "Basic " + new String(Base64.encode((user + ":" + appPassword).getBytes("UTF-8")), "US-ASCII");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How many connections (TLS handshakes) this client has opened so far. */
    public int connectionsOpened() {
        return connectionsOpened;
    }

    /** How many requests were sent again on a new connection after the kept-alive one failed (a PUT counts too). */
    public int retries() {
        return retries;
    }

    /** Size of a remote file, or -1 if it does not exist. */
    public long size(String path) throws IOException, CertificateValidationException {
        HttpClient.Response r = propfind(url(path, false));
        if (r.status == 404)
            return -1;
        if (r.status != 207)
            throw fail("PROPFIND " + path, r);
        Matcher m = CONTENT_LENGTH.matcher(r.bodyAsString());
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    /** Creates every missing folder of {@code folder} ("a/b/c"), parents first. */
    public void mkdirs(String folder) throws IOException, CertificateValidationException {
        String[] parts = trim(folder).split("/");
        StringBuilder prefix = new StringBuilder();
        for (String p : parts) {
            if (p.length() == 0)
                continue;
            if (prefix.length() > 0)
                prefix.append('/');
            prefix.append(p);
            String dir = prefix.toString();
            if (knownFolders.contains(dir))
                continue;
            HttpClient.Response r = send("MKCOL", url(dir, true), null, null);
            // 201 created; 405 "method not allowed" = it already exists
            if (r.status != 201 && r.status != 405)
                throw fail("MKCOL " + dir, r);
            knownFolders.add(dir);
        }
    }

    /**
     * Streams a file to {@code path} (its folder must exist, see {@link #mkdirs}) and checks the size the server
     * reports afterwards.
     *
     * @param mtimeSeconds the file's modification time, passed to Nextcloud (X-OC-Mtime), or 0 to leave it
     */
    public void put(String path, Body body, long mtimeSeconds) throws IOException, CertificateValidationException {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Content-Type", "application/octet-stream");
        if (mtimeSeconds > 0)
            h.put("X-OC-Mtime", String.valueOf(mtimeSeconds));
        HttpClient.Response r = send("PUT", url(path, false), h, body);
        lastPutEndMs = now();
        lastCheckMs = -1;
        if (r.status != 201 && r.status != 204)
            throw fail("PUT " + path, r);
        // Nextcloud stores a PUT only when it received exactly Content-Length bytes (otherwise 400), and then answers
        // with the new file's id: that answer is the size check, one PROPFIND less per file (0.7.9). Other servers
        // (and the tests' fake) still get the PROPFIND.
        if (r.headers.containsKey("oc-fileid") && (r.headers.containsKey("oc-etag") || r.headers.containsKey("etag")))
            return;
        long remote = size(path);
        lastCheckMs = now() - lastPutEndMs;
        if (remote != body.length())
            throw new WebDavException("Upload of " + path + " has " + remote + " bytes on the server, expected " + body.length(), 0);
    }

    /**
     * Timings of the last {@link #putViaTemp} (System.nanoTime ms): when the PUT's reply came, the size check (-1 if
     * Nextcloud's answer made it unnecessary), the rename.
     */
    public long lastPutEndMs, lastCheckMs, lastMoveMs;

    private static long now() {
        return System.nanoTime() / 1000000L;
    }

    /**
     * Uploads under a temporary hidden name in the same folder ({@code temp}), checks its size, then renames it to
     * {@code path} without overwriting (MOVE, Overwrite: F). An upload cut by a Wi-Fi drop then never holds a lock on
     * the real name: Nextcloud keeps the interrupted PUT (and its lock) alive for a while, and sending the file again
     * to the same name got "423 Locked" (Biel, 0.7.5). The final file appears at once, complete.
     */
    public void putViaTemp(String path, String temp, Body body, long mtimeSeconds) throws IOException, CertificateValidationException {
        put(temp, body, mtimeSeconds);
        long t = now();
        move(temp, path);
        lastMoveMs = now() - t;
    }

    /** Renames a file; fails (412) if {@code to} exists: nothing is overwritten. */
    public void move(String from, String to) throws IOException, CertificateValidationException {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Destination", "https://" + hostHeader + url(to, false));
        h.put("Overwrite", "F");
        HttpClient.Response r = send("MOVE", url(from, false), h, null);
        if (r.status != 201 && r.status != 204)
            throw fail("MOVE " + from + " to " + to, r);
    }

    /** The temporary name {@link #putViaTemp} uses for {@code path}: ".NAME.upload-XXXXXX" in the same folder. */
    public static String tempName(String path, java.util.Random rnd) {
        String p = trim(path);
        int slash = p.lastIndexOf('/');
        String folder = slash < 0 ? "" : p.substring(0, slash + 1);
        String name = p.substring(slash + 1);
        return folder + "." + name + ".upload-" + Integer.toHexString(0x100000 + rnd.nextInt(0xEFFFFF));
    }

    private static final Pattern HREF = Pattern.compile("<(?:[A-Za-z0-9]+:)?href[^>]*>([^<]*)<", Pattern.CASE_INSENSITIVE);
    /** Our temporary names, see {@link #tempName}. */
    private static final Pattern TEMP = Pattern.compile("^\\..+\\.upload-[0-9a-f]{6}$");

    /**
     * Deletes the temporary uploads of ours (".NAME.upload-XXXXXX", see {@link #tempName}) left in {@code folder} by
     * an upload that was stopped or cut (0.8.0); one PROPFIND (Depth 1) and a DELETE per leftover. Returns the names
     * deleted. Errors are the caller's to ignore: a leftover is hidden and harmless.
     */
    public java.util.List<String> deleteLeftovers(String folder) throws IOException, CertificateValidationException {
        return deleteLeftovers(folder, null);
    }

    /** Names a caller wants kept (its own temporary uploads, in progress). */
    public interface NameFilter {
        boolean keep(String name);
    }

    /** As above, but never deletes a name {@code keep} wants kept. */
    public java.util.List<String> deleteLeftovers(String folder, NameFilter keep)
            throws IOException, CertificateValidationException {
        final byte[] xml = ("<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop>"
                + "</d:propfind>").getBytes("UTF-8");
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Depth", "1");
        h.put("Content-Type", "application/xml; charset=utf-8");
        HttpClient.Response r = send("PROPFIND", url(folder, true), h, bytes(xml));
        java.util.List<String> deleted = new java.util.ArrayList<String>();
        if (r.status != 207)
            return deleted;
        Matcher m = HREF.matcher(r.bodyAsString());
        String base = trim(folder);
        while (m.find()) {
            String href = m.group(1).trim();
            if (href.endsWith("/"))
                continue;
            String name = java.net.URLDecoder.decode(href.substring(href.lastIndexOf('/') + 1).replace("+", "%2B"), "UTF-8");
            if (!TEMP.matcher(name).matches() || (keep != null && keep.keep(name)))
                continue;
            delete(base.length() == 0 ? name : base + "/" + name);
            deleted.add(name);
        }
        return deleted;
    }

    /** Deletes a file (the speed test's, or a leftover temporary upload of ours). Missing is fine. */
    public void delete(String path) throws IOException, CertificateValidationException {
        HttpClient.Response r = send("DELETE", url(path, false), null, null);
        if (r.status != 204 && r.status != 200 && r.status != 404)
            throw fail("DELETE " + path, r);
    }

    public void close() {
        HttpClient.Transport c = conn;
        conn = null;
        if (c != null)
            c.close();
    }

    /**
     * Stop (0.7.9): cuts the connection at once, from any thread, so a request blocked in the middle of a PUT ends
     * straight away; this client then refuses any further request. Does not wait for the server.
     */
    public void abort() {
        aborted = true;
        HttpClient.Transport c = conn;
        if (c instanceof HttpClient.Abortable)
            ((HttpClient.Abortable) c).abort();
        else if (c != null)
            c.close();
    }

    private void checkAborted() throws java.io.InterruptedIOException {
        if (aborted)
            throw new java.io.InterruptedIOException("Stopped");
    }

    // --- internals --------------------------------------------------------------------------

    private HttpClient.Response propfind(String url) throws IOException, CertificateValidationException {
        final byte[] xml = ("<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:getcontentlength/>"
                + "<d:resourcetype/></d:prop></d:propfind>").getBytes("UTF-8");
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Depth", "0");
        h.put("Content-Type", "application/xml; charset=utf-8");
        return send("PROPFIND", url, h, bytes(xml));
    }

    /**
     * Sends a request on the open connection, or a new one. A request on a reused connection that fails with an
     * I/O error (the server closed it while idle) is retried once on a fresh connection.
     */
    private HttpClient.Response send(String method, String url, Map<String, String> extra, Body body)
            throws IOException, CertificateValidationException {
        for (int attempt = 0; ; attempt++) {
            checkAborted();
            boolean fresh = conn == null;
            if (fresh) {
                conn = opener.open();
                connectionsOpened++;
                if (aborted) {
                    close();
                    checkAborted();
                }
            }
            Map<String, String> h = new LinkedHashMap<String, String>();
            h.put("Authorization", authorization);
            if (extra != null)
                h.putAll(extra);
            InputStream in = body == null ? null : body.open();
            try {
                HttpClient.Response r = HttpClient.exchange(conn, method, hostHeader, url, h, in,
                        body == null ? 0 : body.length(), 64 * 1024, true);
                if (!r.reusable)
                    close();
                if (r.status == 401)
                    throw new WebDavException("Nextcloud refused the user or app password (401)", 401);
                return r;
            } catch (WebDavException e) {
                throw e;
            } catch (IOException e) {
                close();
                checkAborted();
                // A timeout or a cancel (InterruptedIOException) is not the "idle connection closed" case: no retry.
                if (fresh || attempt > 0 || e instanceof java.io.InterruptedIOException)
                    throw e;
                retries++;
            } finally {
                if (in != null)
                    in.close();
            }
        }
    }

    private String url(String path, boolean folder) {
        StringBuilder b = new StringBuilder(filesRoot);
        for (String p : trim(path).split("/")) {
            if (p.length() == 0)
                continue;
            if (p.equals(".") || p.equals(".."))
                throw new IllegalArgumentException("Bad path segment in " + path);
            b.append('/').append(encodeSegment(p));
        }
        if (folder)
            b.append('/');
        return b.toString();
    }

    private static String trim(String path) {
        String p = path == null ? "" : path.trim();
        while (p.startsWith("/"))
            p = p.substring(1);
        while (p.endsWith("/"))
            p = p.substring(0, p.length() - 1);
        return p;
    }

    /** Percent-encodes everything but RFC 3986 unreserved characters. */
    static String encodeSegment(String s) {
        try {
            byte[] utf8 = s.getBytes("UTF-8");
            StringBuilder b = new StringBuilder();
            for (byte x : utf8) {
                int c = x & 0xFF;
                if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                        || c == '-' || c == '.' || c == '_' || c == '~')
                    b.append((char) c);
                else
                    b.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                            .append(Character.toUpperCase(Character.forDigit(c & 15, 16)));
            }
            return b.toString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static WebDavException fail(String what, HttpClient.Response r) {
        if (r.status == 507)
            return new WebDavException(what + ": the Nextcloud quota is full (507)", 507);
        return new WebDavException(what + " failed: " + r.status + " " + r.reason, r.status);
    }

    /** A body from a byte array. */
    public static Body bytes(final byte[] data) {
        return new Body() {
            public InputStream open() {
                return new ByteArrayInputStream(data);
            }

            public long length() {
                return data.length;
            }
        };
    }

    /** A body read from a file on the card, streamed. */
    public static Body file(final java.io.File f) {
        final long len = f.length();
        return new Body() {
            public InputStream open() throws IOException {
                return new java.io.FileInputStream(f);
            }

            public long length() {
                return len;
            }
        };
    }
}
