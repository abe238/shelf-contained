package io.github.abe238.reader.net;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.GZIPOutputStream;

import javax.net.ssl.SSLContext;

import org.junit.After;
import org.junit.Test;

public class FetcherTest {
    /** Loopback is refused by the real rules, so tests bring their own. */
    static final Address.Rules LOCAL = new Address.Rules() {
        @Override public boolean allows(String scheme, String host) { return host.equals("127.0.0.1") || Address.RULES.allows(scheme, host); }
    };

    private TestServer server, second;

    @After public void close() throws IOException {
        if (server != null) server.close();
        if (second != null) second.close();
    }

    private static Fetcher fetcher() throws Exception { return new Fetcher(Certs.get().client(), "Test/1", LOCAL, 1000, 400, 100000); }

    private static String feed(String at, Fetcher.Login login, Call call) throws Exception {
        Address a = Address.typed(at, LOCAL);
        return new String(fetcher().feed(a, Collections.singleton(a.origin()), login, call).data, "UTF-8");
    }

    private static String feed(String at) throws Exception { return feed(at, null, new Call("t", "s", "")); }

    private static void fails(String code, String at) throws Exception {
        try {
            feed(at);
            fail("expected " + code);
        } catch (Failure f) {
            assertEquals(code, f.code);
        }
    }

    private static byte[] book(String at) throws Exception {
        Address a = Address.typed(at, LOCAL);
        try (Fetcher.Body b = fetcher().book(a, Collections.singleton(a.origin()), null, new Call("t", "s", ""), new Fetcher.Progress() {
            @Override public void at(long done, long all) { }
        })) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] d = new byte[1000];
            for (int n; (n = b.read(d)) > 0;) out.write(d, 0, n);
            assertTrue(b.complete);
            return out.toByteArray();
        }
    }

    private static void bookFails(String code, String at) throws Exception {
        try {
            book(at);
            fail("expected " + code);
        } catch (Failure f) {
            assertEquals(code, f.code);
        }
    }

    private static TestServer answer(final String raw) throws IOException {
        return new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception { r.raw(raw); }
        });
    }

    static byte[] gzip(byte[] d) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(b)) { z.write(d); }
        return b.toByteArray();
    }

    @Test public void sendsOnlyWhatItShould() throws Exception {
        server = answer("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok");
        assertEquals("ok", feed(server.http() + "/opds?a=b"));
        TestServer.Request q = server.requests.get(0);
        assertEquals("/opds?a=b", q.path);
        assertEquals("Test/1", q.header("User-Agent"));
        assertEquals("gzip", q.header("Accept-Encoding"));
        for (String h : new String[] { "Authorization", "Cookie", "Referer" }) assertNull(h, q.header(h));
        assertArrayEquals("ok".getBytes(), book(server.http() + "/b"));
        assertEquals("identity", server.requests.get(1).header("Accept-Encoding"));
    }

    @Test public void statusCodes() throws Exception {
        server = new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                r.send(Integer.parseInt(q.path.substring(1)), "Retry-After: 1\r\nSet-Cookie: a=b\r\n", new byte[0]);
            }
        });
        String[] all = { "401 login", "403 not_found", "404 not_found", "410 not_found", "429 busy", "503 busy", "500 server", "502 server", "204 server", "300 server" };
        for (String s : all) fails(s.substring(4), server.http() + "/" + s.substring(0, 3));
        assertEquals("no automatic retry", all.length, server.requests.size());
        assertNull(server.requests.get(5).header("Cookie"));
    }

    @Test public void redirectsStayOnTheSameOrigin() throws Exception {
        second = answer("HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\nbad");
        final String other = second.http();
        server = new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                switch (q.path) {
                    case "/a": r.go(302, "b?x=1"); break;
                    case "/b?x=1": r.go(307, server.http() + "/c"); break;
                    case "/c": r.feed("ok"); break;
                    case "/other": r.go(302, other + "/x"); break;
                    case "/user": r.go(302, "http://127.0.0.1:" + server.port() + "@127.0.0.1:" + second.port() + "/x"); break;
                    case "/slash": r.go(302, "//127.0.0.1:" + second.port()); break;
                    case "/back": r.go(302, "\\\\127.0.0.1:" + second.port()); break;
                    case "/file": r.go(302, "file:///etc/hosts"); break;
                    case "/none": r.send(302, "", new byte[0]); break;
                    case "/loop": r.go(301, "/loop"); break;
                    default: r.go(302, "/" + (Integer.parseInt(q.path.substring(1)) - 1 == 0 ? "c" : "" + (Integer.parseInt(q.path.substring(1)) - 1)));
                }
            }
        });
        assertEquals("ok", feed(server.http() + "/a"));
        assertEquals("ok", feed(server.http() + "/5"));
        fails("server", server.http() + "/6");
        for (String p : new String[] { "/other", "/user", "/slash", "/back", "/file", "/none" }) fails("moved_away", server.http() + p);
        fails("server", server.http() + "/loop");
        assertEquals(0, second.requests.size());
    }

    @Test public void noDowngradeAndLoginStaysHome() throws Exception {
        second = answer("HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\nbad");
        server = new TestServer(Certs.get().good, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                if (q.path.equals("/down")) r.go(302, "http://localhost:" + server.port() + "/ok");
                else if (q.path.equals("/away")) r.go(302, second.http() + "/ok");
                else if (q.path.equals("/a")) r.go(302, "/ok");
                else r.feed("ok");
            }
        });
        Fetcher.Login login = new Fetcher.Login("r\u00e9ader", "s3cret:word");
        assertEquals("ok", feed(server.https() + "/a", login, new Call("t", "s", "")));
        String sent = server.requests.get(1).header("Authorization");
        assertEquals("r\u00e9ader:s3cret:word", new String(java.util.Base64.getDecoder().decode(sent.substring(6)), "UTF-8"));
        for (String p : new String[] { "/down", "/away" }) {
            try {
                feed(server.https() + p, login, new Call("t", "s", ""));
                fail();
            } catch (Failure f) {
                assertEquals("moved_away", f.code);
                assertNull(f.getCause());
            }
        }
        assertEquals(0, second.requests.size());
        // Even if a caller passes a login for a home address, it is not sent.
        assertEquals("bad", feed(second.http() + "/x", login, new Call("t", "s", "")));
        assertNull(second.requests.get(0).header("Authorization"));
        assertFalse(login.toString().contains("s3cret"));
        assertFalse(login.toString().contains("\u00e9ader"));
    }

    @Test public void base64Lengths() throws Exception {
        server = new TestServer(Certs.get().good, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception { r.feed("ok"); }
        });
        for (String word : new String[] { "", "a", "ab", "abc", "\u00ff\u00fe?>~" }) feed(server.https() + "/", new Fetcher.Login("u", word), new Call("t", "s", ""));
        int i = 0;
        for (String word : new String[] { "", "a", "ab", "abc", "\u00ff\u00fe?>~" })
            assertEquals("Basic " + java.util.Base64.getEncoder().encodeToString(("u:" + word).getBytes("UTF-8")), server.requests.get(i++).header("Authorization"));
    }

    @Test public void cutOffAndSlowBodies() throws Exception {
        server = new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                String ok = "HTTP/1.1 200 OK\r\n";
                byte[] z = gzip(new byte[5000]);
                switch (q.path) {
                    case "/short": r.raw(ok + "Content-Length: 100\r\n\r\nabc"); break;
                    case "/chunks": r.raw(ok + "Transfer-Encoding: chunked\r\n\r\n5\r\nabcde\r\n9\r\nab"); break;
                    case "/whole": r.raw(ok + "Transfer-Encoding: chunked\r\n\r\n5\r\nabcde\r\n0\r\n\r\n"); break;
                    case "/zip": r.raw(ok + "Content-Encoding: gzip\r\nContent-Length: " + z.length + "\r\n\r\n"); r.raw(Arrays.copyOf(z, z.length - 10)); break;
                    case "/notzip": r.raw(ok + "Content-Encoding: gzip\r\nContent-Length: 30\r\n\r\nabcdefghijklmnopqrstuvwxyzabcd"); break;
                    case "/brotli": r.raw(ok + "Content-Encoding: br\r\nContent-Length: 3\r\n\r\nabc"); break;
                    case "/stall": r.raw(ok + "Content-Length: 100\r\n\r\nabc"); Thread.sleep(1500); break;
                    case "/silent": Thread.sleep(1500); break;
                    case "/garbage": r.raw("hello there\r\n\r\n"); break;
                    case "/closed": break;
                    default: r.raw(ok + "\r\nuntil the end");
                }
            }
        });
        for (String p : new String[] { "/short", "/chunks", "/zip", "/notzip", "/stall", "/silent", "/closed" }) {
            bookFails("no_answer", server.http() + p);
            fails("no_answer", server.http() + p);
        }
        bookFails("server", server.http() + "/brotli");
        assertArrayEquals("abcde".getBytes(), book(server.http() + "/whole"));
        assertArrayEquals("until the end".getBytes(), book(server.http() + "/end"));
        fails("no_answer", server.http() + "/garbage");
    }

    @Test public void limitsCountRealBytes() throws Exception {
        final byte[] bomb = gzip(new byte[6 << 20]);
        server = new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                if (q.path.equals("/bomb")) r.send(200, "Content-Encoding: gzip\r\n", bomb);
                else if (q.path.equals("/zip")) r.send(200, "Content-Encoding: gzip\r\n", gzip("ok".getBytes()));
                else if (q.path.equals("/said")) r.raw("HTTP/1.1 200 OK\r\nContent-Length: 999999999999\r\n\r\n");
                else if (q.path.equals("/fits")) r.send(200, "", new byte[100000]);
                else {
                    r.raw("HTTP/1.1 200 OK\r\n\r\n");
                    for (int i = 0; i < 600; i++) r.raw(new byte[10000]);
                }
            }
        });
        assertTrue(bomb.length < 10000);
        fails("too_big", server.http() + "/bomb");
        bookFails("too_big", server.http() + "/bomb");
        fails("too_big", server.http() + "/endless");
        bookFails("too_big", server.http() + "/endless");
        bookFails("too_big", server.http() + "/said");
        assertEquals(100000, book(server.http() + "/fits").length);
        assertEquals("ok", feed(server.http() + "/zip"));
    }

    @Test public void certificates() throws Exception {
        TestServer.Handler ok = new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception { r.feed("ok"); }
        };
        Certs c = Certs.get();
        // The system does not know this root, so this only works through the bundled roots.
        server = new TestServer(c.good, ok);
        assertEquals("ok", feed(server.https() + "/"));
        Address a = Address.typed(server.https(), LOCAL);
        try {
            new Fetcher(c.clientWithOtherRoot(), "Test/1", LOCAL, 1000, 400, 1000).feed(a, Collections.singleton(a.origin()), null, new Call("t", "s", ""));
            fail();
        } catch (Failure f) {
            assertEquals("not_secure", f.code);
        }
        for (SSLContext bad : new SSLContext[] { c.expired, c.wrongHost, c.selfSigned, c.otherRoot }) {
            try (TestServer s = new TestServer(bad, ok)) {
                fails("not_secure", s.https() + "/");
                assertEquals(0, s.requests.size());
            }
        }
        // A server without TLS waits for a request that never comes in the clear.
        try (TestServer plain = new TestServer(null, ok)) {
            fails("no_answer", plain.https() + "/");
            assertEquals(0, plain.requests.size());
        }
    }

    @Test public void nobodyThere() throws Exception {
        TestServer gone = answer("");
        String at = gone.http();
        gone.close();
        fails("no_answer", at);
    }

    @Test public void refusesAddressesOutsideTheRules() throws Exception {
        server = answer("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok");
        Address a = Address.typed(server.http(), LOCAL);
        Fetcher real = new Fetcher(Certs.get().client(), "Test/1", Address.RULES, 1000, 400, 1000);
        try {
            real.feed(a, Collections.singleton(a.origin()), null, new Call("t", "s", ""));
            fail();
        } catch (Failure f) {
            assertEquals("refused_address", f.code);
        }
        assertEquals(0, server.sockets.size());
    }

    @Test public void stoppedBeforeItStarts() throws Exception {
        server = answer("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok");
        Call c = new Call("t", "s", "");
        assertTrue(c.stop("offline"));
        assertFalse(c.stop("cancelled"));
        try {
            feed(server.http(), null, c);
            fail();
        } catch (Failure f) {
            assertEquals("offline", f.code);
        }
        assertEquals(0, server.sockets.size());
    }
}
