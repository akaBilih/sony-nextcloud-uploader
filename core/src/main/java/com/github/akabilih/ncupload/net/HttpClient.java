package com.github.akabilih.ncupload.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A deliberately tiny HTTP/1.1 client: fixed Content-Length bodies streamed from an InputStream, chunked or sized
 * responses, and optional keep-alive (several requests on one connection: a TLS handshake costs 1-3 s on the camera).
 * Enough for WebDAV (PUT, MKCOL, PROPFIND, GET).
 */
public final class HttpClient {
    private HttpClient() {
    }

    /** A connected, encrypted byte stream to the server. */
    public interface Transport {
        InputStream getInputStream() throws IOException;

        OutputStream getOutputStream() throws IOException;

        void close();
    }

    /**
     * A transport that can be cut at once from another thread (0.7.9, Stop): closes the plain socket with a reset,
     * without the TLS goodbye, so a write or read blocked on it returns straight away.
     */
    public interface Abortable {
        void abort();
    }

    public static final class Response {
        public final int status;
        public final String reason;
        /** Header names are lower-case. */
        public final Map<String, String> headers;
        public final byte[] body;
        public final boolean bodyTruncated;
        /** True if the connection can carry another request (keep-alive was asked for and the server agreed). */
        public final boolean reusable;

        Response(int status, String reason, Map<String, String> headers, byte[] body, boolean bodyTruncated, boolean reusable) {
            this.status = status;
            this.reason = reason;
            this.headers = headers;
            this.body = body;
            this.bodyTruncated = bodyTruncated;
            this.reusable = reusable;
        }

        public String bodyAsString() {
            try {
                return new String(body, "UTF-8");
            } catch (java.io.UnsupportedEncodingException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /**
     * Sends one request and reads the response.
     *
     * @param body       request body, or null
     * @param bodyLength exact length of body in bytes (ignored if body is null)
     * @param maxBody    response bytes to keep; the rest is read and discarded
     */
    public static Response exchange(Transport transport, String method, String host, String path,
                                    Map<String, String> headers, InputStream body, long bodyLength, int maxBody) throws IOException {
        return exchange(transport, method, host, path, headers, body, bodyLength, maxBody, false);
    }

    /** As above; with keepAlive the connection stays open if the server agrees (see {@link Response#reusable}). */
    public static Response exchange(Transport transport, String method, String host, String path, Map<String, String> headers,
                                    InputStream body, long bodyLength, int maxBody, boolean keepAlive) throws IOException {
        OutputStream out = transport.getOutputStream();
        StringBuilder head = new StringBuilder();
        head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        head.append("Host: ").append(host).append("\r\n");
        head.append("User-Agent: sony-nextcloud-uploader\r\n");
        head.append(keepAlive ? "Connection: keep-alive\r\n" : "Connection: close\r\n");
        if (headers != null)
            for (Map.Entry<String, String> h : headers.entrySet())
                head.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
        if (body != null)
            head.append("Content-Length: ").append(bodyLength).append("\r\n");
        head.append("\r\n");
        out.write(head.toString().getBytes("UTF-8"));
        if (body != null) {
            byte[] buf = new byte[64 * 1024]; // 64 KB per write (0.2.1)
            long remaining = bodyLength;
            while (remaining > 0) {
                int n = body.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (n < 0)
                    throw new IOException("Body ended " + remaining + " bytes early");
                out.write(buf, 0, n);
                remaining -= n;
            }
        }
        out.flush();
        return readResponse(transport.getInputStream(), method, maxBody, keepAlive);
    }

    static Response readResponse(InputStream in, String method, int maxBody) throws IOException {
        return readResponse(in, method, maxBody, false);
    }

    static Response readResponse(InputStream in, String method, int maxBody, boolean keepAlive) throws IOException {
        String statusLine;
        int status;
        Map<String, String> headers;
        do { // skip "100 Continue" and other 1xx
            statusLine = readLine(in);
            if (statusLine == null)
                throw new IOException("Server closed the connection without a response");
            String[] parts = statusLine.split(" ", 3);
            if (parts.length < 2 || !parts[0].startsWith("HTTP/"))
                throw new IOException("Bad status line: " + statusLine);
            status = Integer.parseInt(parts[1]);
            headers = readHeaders(in);
        } while (status >= 100 && status < 200);
        String reason = statusLine.split(" ", 3).length > 2 ? statusLine.split(" ", 3)[2] : "";

        String connHeader = headers.get("connection");
        boolean reusable = keepAlive && statusLine.startsWith("HTTP/1.1")
                && (connHeader == null || !connHeader.toLowerCase(Locale.US).contains("close"));
        Sink sink = new Sink(maxBody);
        boolean noBody = method.equals("HEAD") || status == 204 || status == 304;
        if (!noBody) {
            String te = headers.get("transfer-encoding");
            String cl = headers.get("content-length");
            if (te != null && te.toLowerCase(Locale.US).contains("chunked")) {
                while (true) {
                    String sizeLine = readLine(in);
                    if (sizeLine == null)
                        throw new IOException("Connection closed inside chunked body");
                    int semi = sizeLine.indexOf(';');
                    long size = Long.parseLong((semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim(), 16);
                    if (size == 0) {
                        readHeaders(in); // trailers
                        break;
                    }
                    copy(in, sink, size);
                    readLine(in);
                }
            } else if (cl != null) {
                copy(in, sink, Long.parseLong(cl.trim()));
            } else {
                copy(in, sink, -1); // the body ends when the server closes: cannot reuse
                reusable = false;
            }
        }
        return new Response(status, reason, headers, sink.buf.toByteArray(), sink.truncated, reusable);
    }

    private static Map<String, String> readHeaders(InputStream in) throws IOException {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        String line;
        while ((line = readLine(in)) != null && line.length() > 0) {
            int colon = line.indexOf(':');
            if (colon > 0)
                headers.put(line.substring(0, colon).trim().toLowerCase(Locale.US), line.substring(colon + 1).trim());
        }
        return headers;
    }

    private static final class Sink {
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        final int max;
        boolean truncated;

        Sink(int max) {
            this.max = max;
        }

        void write(byte[] b, int len) {
            int keep = Math.min(len, max - buf.size());
            if (keep > 0)
                buf.write(b, 0, keep);
            if (keep < len)
                truncated = true;
        }
    }

    /** Copies `length` bytes (or until EOF if length is -1). */
    private static void copy(InputStream in, Sink sink, long length) throws IOException {
        byte[] b = new byte[8192];
        long remaining = length;
        while (length < 0 || remaining > 0) {
            int n = in.read(b, 0, length < 0 ? b.length : (int) Math.min(b.length, remaining));
            if (n < 0) {
                if (length < 0)
                    return;
                throw new IOException("Connection closed with " + remaining + " body bytes missing");
            }
            sink.write(b, n);
            remaining -= n;
        }
    }

    /** Reads one CRLF- (or LF-) terminated line as ISO-8859-1; null at EOF. */
    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') {
                int len = sb.length();
                if (len > 0 && sb.charAt(len - 1) == '\r')
                    sb.setLength(len - 1);
                return sb.toString();
            }
            if (sb.length() > 16 * 1024)
                throw new IOException("Header line too long");
            sb.append((char) c);
        }
        return sb.length() == 0 ? null : sb.toString();
    }
}
