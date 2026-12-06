package com.github.akabilih.ncupload.net;

import org.junit.Test;

import java.io.ByteArrayInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HttpClientTest {
    private static HttpClient.Response parse(String raw, int max) throws Exception {
        return HttpClient.readResponse(new ByteArrayInputStream(raw.getBytes("ISO-8859-1")), "GET", max);
    }

    @Test
    public void contentLength() throws Exception {
        HttpClient.Response r = parse("HTTP/1.1 207 Multi-Status\r\nContent-Length: 5\r\n\r\nhello", 100);
        assertEquals(207, r.status);
        assertEquals("Multi-Status", r.reason);
        assertEquals("hello", r.bodyAsString());
    }

    @Test
    public void chunkedAndContinue() throws Exception {
        HttpClient.Response r = parse("HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "3\r\nabc\r\n2;x=y\r\nde\r\n0\r\n\r\n", 100);
        assertEquals(200, r.status);
        assertEquals("abcde", r.bodyAsString());
    }

    @Test
    public void truncatesBody() throws Exception {
        HttpClient.Response r = parse("HTTP/1.1 200 OK\r\n\r\n0123456789", 4);
        assertEquals("0123", r.bodyAsString());
        assertTrue(r.bodyTruncated);
    }
}
