package io.github.abe238.reader.net;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.net.ssl.SSLContext;

/** A small web server on loopback that writes exactly the bytes a test asks for. */
final class TestServer implements Closeable {
    interface Handler { void handle(Request q, Reply r) throws Exception; }

    static final class Request {
        String path, all;
        byte[] body = new byte[0];

        String header(String name) {
            for (String l : all.split("\r\n"))
                if (l.toLowerCase(Locale.ROOT).startsWith(name.toLowerCase(Locale.ROOT) + ":")) return l.substring(name.length() + 1).trim();
            return null;
        }
    }

    static final class Reply {
        private final OutputStream out;

        Reply(OutputStream out) { this.out = out; }

        void raw(String s) throws IOException { raw(s.getBytes(StandardCharsets.UTF_8)); }

        void raw(byte[] b) throws IOException {
            out.write(b);
            out.flush();
        }

        void send(int status, String headers, byte[] body) throws IOException {
            raw("HTTP/1.1 " + status + " X\r\n" + headers + "Content-Length: " + body.length + "\r\n\r\n");
            raw(body);
        }

        void feed(String body) throws IOException { send(200, "Content-Type: application/atom+xml\r\n", body.getBytes(StandardCharsets.UTF_8)); }

        void go(int status, String to) throws IOException { send(status, "Location: " + to + "\r\n", new byte[0]); }
    }

    final List<Request> requests = new CopyOnWriteArrayList<>();
    final List<Socket> sockets = new CopyOnWriteArrayList<>();
    volatile Handler handler;
    private final ServerSocket socket;

    TestServer(SSLContext tls, Handler handler) throws IOException {
        this.handler = handler;
        InetAddress here = InetAddress.getByName("127.0.0.1");
        socket = tls == null ? new ServerSocket(0, 50, here) : tls.getServerSocketFactory().createServerSocket(0, 50, here);
        Thread t = new Thread() {
            @Override public void run() {
                try {
                    while (true) serve(socket.accept());
                } catch (IOException closed) {
                    // The test is over.
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    private void serve(final Socket s) {
        sockets.add(s);
        Thread t = new Thread() {
            @Override public void run() {
                try {
                    InputStream in = s.getInputStream();
                    StringBuilder b = new StringBuilder();
                    for (int c; b.indexOf("\r\n\r\n") < 0;) {
                        if ((c = in.read()) < 0) return;
                        b.append((char) c);
                    }
                    Request q = new Request();
                    q.all = b.toString();
                    q.path = q.all.split(" ")[1];
                    String length = q.header("Content-Length");
                    if (length != null) q.body = new byte[Integer.parseInt(length)];
                    for (int at = 0, n; at < q.body.length; at += n) if ((n = in.read(q.body, at, q.body.length - at)) < 0) return;
                    requests.add(q);
                    handler.handle(q, new Reply(s.getOutputStream()));
                } catch (Exception ignored) {
                    // The client may leave at any time.
                } finally {
                    try { s.close(); } catch (IOException ignored) { }
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    int port() { return socket.getLocalPort(); }

    String http() { return "http://127.0.0.1:" + port(); }

    String https() { return "https://localhost:" + port(); }

    @Override public void close() throws IOException {
        socket.close();
        for (Socket s : sockets) s.close();
    }
}
