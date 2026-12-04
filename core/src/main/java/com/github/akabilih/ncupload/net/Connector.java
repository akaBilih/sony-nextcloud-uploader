package com.github.akabilih.ncupload.net;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Opens the plain TCP connection that TLS then runs over. Replaceable so tests can go through a proxy. */
public interface Connector {
    Socket connect(String host, int port, int timeoutMs) throws IOException;

    /** Direct TCP connection; what the camera uses. */
    Connector DIRECT = new Connector() {
        @Override
        public Socket connect(String host, int port, int timeoutMs) throws IOException {
            Socket socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            return socket;
        }
    };
}
