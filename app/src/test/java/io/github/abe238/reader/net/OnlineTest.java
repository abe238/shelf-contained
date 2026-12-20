package io.github.abe238.reader.net;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class OnlineTest {
    private static final String ATOM = " type=\"application/atom+xml;profile=opds-catalog\"", GET = " rel=\"http://opds-spec.org/acquisition\" type=\"application/epub+zip\"";

    private final LinkedBlockingQueue<String[]> answers = new LinkedBlockingQueue<>();
    private final List<String> asked = new ArrayList<>();
    private final List<Online.YesNo> open = new ArrayList<>();
    private final Map<String, String> saved = new ConcurrentHashMap<>();
    private final Shelf shelf = new Shelf();
    private final Vault vault = new Vault();
    private volatile boolean sayYes = true;
    private TestServer server, second;
    private Online online;

    private static final class Vault implements Online.Vault {
        private byte[] key = new byte[16];

        @Override public byte[] seal(String id, byte[] plain) throws Exception {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            byte[] d = cipher(Cipher.ENCRYPT_MODE, id, iv).doFinal(plain), out = new byte[12 + d.length];
            System.arraycopy(iv, 0, out, 0, 12);
            System.arraycopy(d, 0, out, 12, d.length);
            return out;
        }

        @Override public byte[] open(String id, byte[] sealed) throws Exception {
            return cipher(Cipher.DECRYPT_MODE, id, java.util.Arrays.copyOf(sealed, 12)).doFinal(sealed, 12, sealed.length - 12);
        }

        private Cipher cipher(int mode, String id, byte[] iv) throws Exception {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            c.updateAAD(id.getBytes("UTF-8"));
            return c;
        }
    }

    /** Adds a book only after a clean end, like the real one. */
    private static final class Shelf implements Online.BookSink {
        final Map<String, String> books = new ConcurrentHashMap<>();
        volatile String name, origin, code = "ok";
        volatile int length = -1;
        volatile boolean broken;
        volatile CountDownLatch atEnd, go;
        volatile int pauseAt = -1;  // After this many bytes, before it asks for the end.

        @Override public Online.ImportResult save(InputStream in, String name, String origin) {
            if (broken) throw new IllegalStateException("secret detail");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[500];
            try {
                for (int n; (n = in.read(b)) > 0;) {
                    out.write(b, 0, n);
                    if (out.size() == pauseAt) {
                        atEnd.countDown();
                        go.await(5, TimeUnit.SECONDS);
                    }
                }
                if (atEnd != null) {
                    atEnd.countDown();
                    go.await(5, TimeUnit.SECONDS);
                }
            } catch (IOException | InterruptedException e) {
                return new Online.ImportResult("failed", "");
            }
            if (!code.equals("ok") && !code.equals("duplicate")) return new Online.ImportResult(code, "");
            this.name = name;
            this.origin = origin;
            length = out.size();
            books.put(origin, "book1");
            return new Online.ImportResult(code, "book1");
        }

        @Override public String find(String origin) { return books.containsKey(origin) ? books.get(origin) : ""; }
    }

    @Before public void start() throws Exception { online = make(); }

    @After public void stop() throws Exception {
        if (server != null) server.close();
        if (second != null) second.close();
    }

    private Online make() throws Exception {
        Online.Listener l = new Online.Listener() {
            @Override public void answer(String token, String json) { answers.add(new String[] { token, json }); }

            @Override public void ask(String host, boolean plain, boolean onward, Online.YesNo reply) {
                synchronized (open) {
                    asked.add(host + (plain ? " plain" : "") + (onward ? " onward" : ""));
                    open.add(reply);
                }
                if (sayYes) reply.answer(true);
            }
        };
        Fetcher f = new Fetcher(Certs.get().client(), "Test/1", FetcherTest.LOCAL, 1000, 2000, 1000000) {
            @Override HttpURLConnection dial(Address at) throws IOException {
                if (!at.host.endsWith("gutenberg.org")) return super.dial(at);
                return (HttpURLConnection) new URL(server.https() + at.path).openConnection();
            }
        };
        return new Online(l, shelf, new Online.Store() {
            @Override public String get(String key) { return saved.get(key); }

            @Override public void put(String key, String value) { saved.put(key, value); }
        }, vault, FetcherTest.LOCAL, f);
    }

    private String raw(String token) throws Exception {
        String[] a = answers.poll(5, TimeUnit.SECONDS);
        assertNotNull("no answer for " + token, a);
        assertEquals(a[1], token, a[0]);
        return a[1];
    }

    private JSONObject next(String token) throws Exception { return new JSONObject(raw(token)); }

    private JSONObject state(String state, String token) throws Exception {
        JSONObject o = next(token);
        while (o.getString("state").equals("progress") && !state.equals("progress")) o = next(token);
        assertEquals(o.toString(), state, o.getString("state"));
        return o;
    }

    private JSONObject error(String code, String token) throws Exception {
        JSONObject o = state("error", token);
        assertEquals(code, o.getString("code"));
        assertFalse(o.getString("message").isEmpty());
        return o;
    }

    private void quiet() throws Exception {
        String[] a = answers.poll(400, TimeUnit.MILLISECONDS);
        assertNull(a == null ? "" : a[0] + " " + a[1], a);
    }

    private static String feed(String inside) { return OpdsTest.HEAD + "<title>Example Shelf</title>" + inside + "</feed>"; }

    private static String entry(String id, String title, String link) { return "<entry><id>" + id + "</id><title>" + title + "</title><link " + link + "/></entry>"; }

    /** A home server with a few pages. */
    private void home() throws IOException {
        server = new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                switch (q.path) {
                    case "/opds":
                        r.feed(feed("<link rel=\"next\" href=\"?offset=2\"/><link rel=\"search\"" + ATOM + " href=\"/find/{searchTerms}\"/>"
                            + entry("n1", "New", "href=\"/new\"" + ATOM) + entry("n2", "Away", "href=\"http://192.168.0.9/\"" + ATOM)
                            + entry("b1", "The Paper Lighthouse", "href=\"/get/1\" length=\"3000\"" + GET)
                            + entry("b2", "Far Book", "href=\"https://example.com/b\"" + GET) + entry("b3", "Plans", "href=\"/p\" type=\"application/pdf\" rel=\"http://opds-spec.org/acquisition\"")));
                        break;
                    case "/get/1": r.send(200, "Content-Type: application/epub+zip\r\n", new byte[3000]); break;
                    case "/get/short": r.raw("HTTP/1.1 200 OK\r\nContent-Length: 3000\r\n\r\nabc"); break;
                    case "/": r.send(200, "Content-Type: text/html\r\n", "<!DOCTYPE html><html>Welcome</html>".getBytes()); break;
                    case "/locked": r.send(401, "WWW-Authenticate: Basic realm=\"x\"\r\n", new byte[0]); break;
                    case "/html": r.send(200, "", "<html>Sign in</html>".getBytes()); break;
                    case "/slow": Thread.sleep(1500); r.feed(feed("")); break;
                    default:
                        if (q.path.startsWith("/find/") || q.path.equals("/opds?offset=2") || q.path.equals("/new")) r.feed(feed(entry("s", q.path, "href=\"/new\"" + ATOM)));
                        else r.send(404, "", new byte[0]);
                }
            }
        });
    }

    private String add(String address) throws Exception {
        online.addSource(address, "", "", "", "add");
        return state("source", "add").getJSONObject("source").getString("id");
    }

    private JSONObject browse(String id, String handle) throws Exception {
        online.browse(id, handle, "b");
        return state("feed", "b");
    }

    private static JSONObject at(JSONObject feed, int i) throws Exception { return feed.getJSONArray("entries").getJSONObject(i); }

    @Test public void homeServer() throws Exception {
        home();
        online.addSource(server.http(), " My  shelf ", "", "", "add");
        JSONObject s = state("source", "add").getJSONObject("source");
        assertEquals("My shelf", s.getString("name"));
        assertEquals("home", s.getString("kind"));
        assertEquals("found by trying /opds", server.http() + "/opds", s.getString("address"));
        assertFalse(s.getBoolean("login"));
        assertEquals("[127.0.0.1:" + server.port() + " plain]", asked.toString());
        assertEquals(s.toString(), new JSONArray(online.sources()).getJSONObject(0).toString());

        String id = s.getString("id");
        JSONObject f = browse(id, "");
        assertFalse("no addresses reach the page", f.toString().contains("127.0.0.1") || f.toString().contains("/get/"));
        assertTrue(f.getBoolean("search"));
        assertEquals(4, f.getJSONArray("entries").length());
        assertEquals("nav", at(f, 0).getString("kind"));
        assertEquals("book", at(f, 1).getString("kind"));
        assertEquals("", at(f, 1).getString("got"));
        assertEquals("the same book has the same id the next time", at(f, 1).getString("id"), at(browse(id, ""), 1).getString("id"));
        assertFalse("and other entries have other ids", at(f, 1).getString("id").equals(at(f, 2).getString("id")));
        assertEquals("other", at(f, 2).getString("kind"));
        assertEquals("On another site", at(f, 2).getString("note"));
        assertEquals(0, at(f, 2).getJSONArray("files").length());
        assertEquals("PDF only", at(f, 3).getString("note"));
        JSONObject file = at(f, 1).getJSONArray("files").getJSONObject(0);
        assertEquals(3000, file.getInt("size"));

        assertEquals("/new", at(browse(id, at(f, 0).getString("h")), 0).getString("title"));
        assertEquals("/opds?offset=2", at(browse(id, f.getString("next")), 0).getString("title"));
        online.searchSource(id, " two words&x ", "q");
        assertEquals("/find/two%20words%26x", at(state("feed", "q"), 0).getString("title"));

        online.get(id, file.getString("h"), "g");
        JSONObject p = state("progress", "g");
        assertEquals(3000, p.getInt("all"));
        assertEquals("book1", state("got", "g").getString("id"));
        assertEquals("The Paper Lighthouse", shelf.name);
        assertEquals(id + "\nb1", shelf.origin);
        assertEquals(3000, shelf.length);
        assertEquals("book1", at(browse(id, ""), 1).getString("got"));
        assertEquals("asked only once", 1, asked.size());

        Online again = make();
        assertEquals(1, new JSONArray(again.sources()).length());
        again.browse(id, "", "z");
        state("feed", "z");
        assertEquals("a saved server is known", 1, asked.size());
        quiet();
    }

    @Test public void nothingConnectsByItself() throws Exception {
        home();
        add(server.http() + "/opds");
        int before = server.sockets.size();
        Online again = make();
        again.sources();
        again.readerOpened();
        again.readerClosed();
        again.browse("gutenberg", "", "t");
        assertTrue(state("feed", "t").getBoolean("search"));
        Thread.sleep(200);
        assertEquals(before, server.sockets.size());
    }

    @Test public void handles() throws Exception {
        home();
        String id = add(server.http() + "/opds");
        JSONObject f = browse(id, "");
        String nav = at(f, 0).getString("h"), file = at(f, 1).getJSONArray("files").getJSONObject(0).getString("h");
        int before = server.requests.size();
        for (String h : new String[] { "h999", "x", server.http() + "/new", file }) {
            online.browse(id, h, "t");
            error("not_found", "t");
        }
        for (String h : new String[] { "", null, "h999", nav }) {
            online.get(id, h, "t");
            error("not_found", "t");
        }
        online.browse("nobody", "", "t");
        error("not_found", "t");
        online.browse("gutenberg", nav, "t");
        error("not_found", "t");
        online.get("gutenberg", file, "t");
        error("not_found", "t");
        online.searchSource("nobody", "x", "t");
        error("not_found", "t");
        assertTrue(online.removeSource(id));
        assertFalse(online.removeSource(id));
        assertFalse(online.removeSource("gutenberg"));
        online.browse(id, nav, "t");
        error("not_found", "t");
        online.get(id, file, "t");
        error("not_found", "t");
        assertEquals("[]", online.sources());
        assertEquals(before, server.requests.size());
        // A removed server is asked about again.
        add(server.http() + "/opds");
        assertEquals(2, asked.size());
    }

    @Test public void addingCanFail() throws Exception {
        home();
        for (String bad : new String[] { "http://example.com", "", "ftp://x", "http://192.168.0.020" }) {
            online.addSource(bad, "", "", "", "t");
            error("refused_address", "t");
        }
        online.addSource(server.http(), "", "reader", "s3cret", "t");
        assertTrue(error("login", "t").getString("message").contains("https"));
        assertEquals("nothing was asked or sent", 0, asked.size());
        assertEquals(0, server.sockets.size());
        online.addSource(server.http() + "/locked", "", "", "", "t");
        assertTrue(error("login", "t").getString("message").contains("only sent to https"));
        online.addSource(server.http() + "/html", "", "", "", "t");
        error("not_a_catalog", "t");
        online.addSource(server.http() + "/missing", "", "", "", "t");
        error("not_found", "t");
        sayYes = false;
        online.removeSource("x");
        online = make();
        online.addSource(server.http() + "/opds", "", "", "", "t");
        open.get(open.size() - 1).answer(false);
        error("cancelled", "t");
        open.get(open.size() - 1).answer(true);
        quiet();
        assertEquals("[]", online.sources());
        assertFalse(saved.toString().contains("s3cret"));
    }

    @Test public void lateYesDoesNothing() throws Exception {
        home();
        sayYes = false;
        online.addSource(server.http() + "/opds", "", "", "", "1");
        online.cancel("1");
        error("cancelled", "1");
        online.addSource(server.http() + "/opds", "", "", "", "2");
        online.addSource(server.http() + "/opds", "", "", "", "3");
        error("cancelled", "2");
        online.readerOpened();
        error("reading", "3");
        online.readerClosed();
        online.addSource(server.http() + "/opds", "", "", "", "4");
        online.setOffline(true);
        assertTrue(next("").getBoolean("on"));
        error("offline", "4");
        for (Online.YesNo y : new ArrayList<>(open)) y.answer(true);
        quiet();
        assertEquals(0, server.sockets.size());
        online.setOffline(false);
        open.get(open.size() - 1).answer(true);
        next("");
        // None of the late answers counts as a yes for this server, and a second yes does not connect twice.
        int questions = asked.size();
        online.addSource(server.http() + "/opds", "", "", "", "5");
        assertEquals(questions + 1, asked.size());
        Online.YesNo last = open.get(open.size() - 1);
        last.answer(true);
        last.answer(true);
        state("source", "5");
        quiet();
        assertEquals(1, server.requests.size());
    }

    @Test public void offlineSwitch() throws Exception {
        home();
        String id = add(server.http() + "/opds");
        sayYes = false;
        online.setOffline(true);
        assertTrue(next("").getBoolean("on"));
        assertTrue(make().offline());
        int before = server.sockets.size();
        online.browse(id, "", "t");
        error("offline", "t");
        online.searchSource(id, "x", "t");
        error("offline", "t");
        online.get(id, "h1", "t");
        error("offline", "t");
        online.addSource(server.http(), "", "", "", "t");
        error("offline", "t");
        online.browse("gutenberg", "", "t");
        error("offline", "t");
        online.setOffline(false);
        assertEquals("", asked.get(asked.size() - 1));
        assertTrue("still on until the person says yes", online.offline());
        Online.YesNo old = open.get(open.size() - 1);
        online.setOffline(true);
        next("");
        old.answer(true);
        assertTrue("a late yes", online.offline());
        online.setOffline(false);
        open.get(open.size() - 1).answer(false);
        assertTrue(next("").getBoolean("on"));
        online.setOffline(false);
        open.get(open.size() - 1).answer(true);
        assertFalse(next("").getBoolean("on"));
        assertFalse(online.offline());
        assertEquals(before, server.sockets.size());
        browse(id, "");
    }

    @Test public void noNetworkWhileReading() throws Exception {
        home();
        String id = add(server.http() + "/opds");
        String h = at(browse(id, ""), 1).getJSONArray("files").getJSONObject(0).getString("h");
        online.readerOpened();
        int before = server.sockets.size();
        online.browse(id, "", "t");
        error("reading", "t");
        online.get(id, h, "t");
        error("reading", "t");
        online.addSource(server.http(), "", "", "", "t");
        error("reading", "t");
        assertEquals(before, server.sockets.size());
        online.readerClosed();
        browse(id, "");
    }

    @Test public void noNetworkOffTheScreen() throws Exception {
        home();
        sayYes = false;
        online.addSource(server.http() + "/opds", "", "", "", "1");
        online.away();
        error("away", "1");
        open.get(0).answer(true);
        online.addSource(server.http() + "/opds", "", "", "", "2");
        error("away", "2");
        quiet();
        assertEquals(0, server.sockets.size());
        online.back();
        sayYes = true;
        browse(add(server.http() + "/opds"), "");
    }

    /** Stops a call in four ways at one point of its life and checks that nothing comes afterwards. */
    private void stopAt(TestServer.Handler stuck, boolean book, CountDownLatch[] reached, int requestsAfter) throws Exception {
        home();
        TestServer.Handler normal = server.handler;
        String id = add(server.http() + "/opds");
        String h = at(browse(id, ""), 1).getJSONArray("files").getJSONObject(0).getString("h");
        for (String how : new String[] { "cancelled", "offline", "reading", "away" }) {
            reached[0] = new CountDownLatch(1);
            server.handler = stuck;
            int before = server.requests.size();
            if (book) online.get(id, h, "x"); else online.browse(id, "", "x");
            assertTrue(reached[0].await(5, TimeUnit.SECONDS));
            Thread.sleep(50);
            long t = System.nanoTime();
            if (how.equals("cancelled")) online.cancel("x");
            if (how.equals("offline")) online.setOffline(true);
            if (how.equals("reading")) online.readerOpened();
            if (how.equals("away")) online.away();
            assertTrue("answers at once", System.nanoTime() - t < 200000000L);
            if (how.equals("offline")) next("");
            error(how, "x");
            quiet();
            assertTrue(how, server.requests.size() <= before + requestsAfter);
            assertEquals("nothing on the shelf", 0, shelf.books.size());
            server.handler = normal;
            if (how.equals("offline")) {
                online.setOffline(false);
                next("");
            }
            online.readerClosed();
            online.back();
        }
        browse(id, "");
    }

    @Test public void stoppedInHeaders() throws Exception {
        final CountDownLatch[] reached = new CountDownLatch[1];
        // The Java runtime may repeat a request whose connection was closed. Android does not, and neither answer is used.
        stopAt(new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                reached[0].countDown();
                Thread.sleep(300);
                r.feed(feed(""));
            }
        }, false, reached, 2);
    }

    @Test public void stoppedInBody() throws Exception {
        final CountDownLatch[] reached = new CountDownLatch[1];
        stopAt(new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                r.raw("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n" + "<feed xmlns='http://www.w3.org/2005/Atom'>");
                reached[0].countDown();
                Thread.sleep(300);
                r.raw(new byte[958]);
            }
        }, false, reached, 1);
    }

    @Test public void stoppedDownload() throws Exception {
        final CountDownLatch[] reached = new CountDownLatch[1];
        stopAt(new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                r.raw("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n");
                reached[0].countDown();
                Thread.sleep(300);
                r.raw("3\r\nabc\r\n0\r\n\r\n");
            }
        }, true, reached, 1);
    }

    @Test public void stoppedBetweenRedirects() throws Exception {
        final CountDownLatch[] reached = new CountDownLatch[1];
        stopAt(new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                if (q.path.equals("/second")) {
                    r.feed(feed(""));
                    return;
                }
                r.raw("HTTP/1.1 302 X\r\nLocation: /second\r\n");
                reached[0].countDown();
                Thread.sleep(300);
                r.raw("Content-Length: 0\r\n\r\n");
            }
        }, false, reached, 2);
        for (TestServer.Request q : server.requests) assertNotEquals("/second", q.path);
    }

    @Test public void stoppedWhileConnecting() throws Exception {
        // A server that accepts but never answers the TLS hello.
        server = new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) { }
        });
        online.addSource(server.https(), "", "reader", "s3cret", "x");
        for (int i = 0; i < 50 && server.sockets.isEmpty(); i++) Thread.sleep(20);
        online.cancel("x");
        error("cancelled", "x");
        quiet();
        assertEquals("[]", online.sources());
        assertEquals(0, server.requests.size());
    }

    @Test public void newListReplacesTheOldAndDownloadsDoNotMix() throws Exception {
        home();
        String id = add(server.http() + "/opds");
        final String h = at(browse(id, ""), 1).getJSONArray("files").getJSONObject(0).getString("h");
        final TestServer.Handler normal = server.handler;
        final CountDownLatch go = new CountDownLatch(1);
        server.handler = new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                if (q.path.equals("/get/1")) go.await(5, TimeUnit.SECONDS);
                if (q.path.equals("/find/slow")) Thread.sleep(300);
                normal.handle(q, r);
            }
        };
        online.get(id, h, "d1");
        online.get(id, h, "d2");
        error("busy", "d2");
        online.searchSource(id, "slow", "l1");
        online.browse(id, "", "l2");
        error("cancelled", "l1");
        state("feed", "l2");
        online.cancel("l2");
        online.cancel("d2");
        online.cancel("nothing");
        go.countDown();
        state("got", "d1");
        quiet();
        online.get(id, h, "d3");
        state("got", "d3");
    }

    @Test public void aLinkFromAnotherApp() throws Exception {
        home();
        add(server.http() + "/opds");
        asked.clear();
        online.getLink(server.http() + "/get/1", "k");
        state("got", "k");
        assertEquals("asked although the server is known", 1, asked.size());
        assertEquals("1", shelf.name);
        assertEquals("", shelf.origin);
        sayYes = false;
        int before = server.requests.size();
        online.getLink(server.http() + "/get/1", "k");
        quiet();
        open.get(open.size() - 1).answer(false);
        error("cancelled", "k");
        assertEquals(before, server.requests.size());
        sayYes = true;
        for (String bad : new String[] { "http://example.com/a.epub", "ftp://example.com/a.epub", "javascript:alert(1)", "" }) {
            online.getLink(bad, "k");
            error("refused_address", "k");
        }
        online.getLink(server.http() + "/locked", "k");
        assertTrue(error("login", "k").getString("message").contains("browser"));
        online.readerOpened();
        online.getLink(server.http() + "/get/1", "k");
        error("reading", "k");
        assertNull(server.requests.get(server.requests.size() - 1).header("Authorization"));
    }

    @Test public void aLinkMayMoveToAnotherWebServerButNotOffTheWeb() throws Exception {
        home();
        final String home = server.http();
        second = new TestServer(Certs.get().good, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                if (q.path.equals("/down")) r.go(302, home + "/get/1"); else if (q.path.equals("/b.epub?x=1")) r.send(200, "", new byte[3000]); else r.go(302, second.https() + "/b.epub?x=1");
            }
        });
        online.getLink(second.https() + "/a.epub?key=private", "k");
        state("got", "k");
        assertTrue("the question must say that it can lead on", asked.get(asked.size() - 1).endsWith(" onward"));
        assertEquals("the address of a link is not kept", "", shelf.origin);
        online.getLink(second.https() + "/down", "k");
        error("moved_away", "k");
        assertEquals(0, server.requests.size());
    }

    @Test public void downloadsThatFail() throws Exception {
        home();
        String id = add(server.http() + "/opds");
        final TestServer.Handler normal = server.handler;
        final String[] answer = new String[1];
        server.handler = new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                if (q.path.equals("/get/1") && answer[0] != null) r.raw(answer[0]); else normal.handle(q, r);
            }
        };
        String h = at(browse(id, ""), 1).getJSONArray("files").getJSONObject(0).getString("h");
        String[][] all = { { "no_answer", "HTTP/1.1 200 OK\r\nContent-Length: 3000\r\n\r\nabc" }, { "too_big", "HTTP/1.1 200 OK\r\nContent-Length: 1000001\r\n\r\nabc" },
            { "not_found", "HTTP/1.1 404 X\r\nContent-Length: 0\r\n\r\n" }, { "login", "HTTP/1.1 401 X\r\nContent-Length: 0\r\n\r\n" },
            { "moved_away", "HTTP/1.1 302 X\r\nLocation: https://example.com/b.epub\r\nContent-Length: 0\r\n\r\n" } };
        for (String[] a : all) {
            answer[0] = a[1];
            online.get(id, h, "t");
            error(a[0], "t");
            assertEquals(0, shelf.books.size());
        }
        answer[0] = null;
        for (String code : new String[] { "not_epub", "locked", "damaged", "no_room", "failed" }) {
            shelf.code = code;
            online.get(id, h, "t");
            error(code, "t");
        }
        shelf.code = "duplicate";
        online.get(id, h, "t");
        state("got", "t");
        shelf.broken = true;
        online.get(id, h, "t");
        assertFalse(error("failed", "t").toString().contains("secret detail"));
        shelf.broken = false;
        online.get(id, h, "t");
        state("got", "t");
        quiet();
    }

    /** However a download is cut, the shelf hears a failed read, the person hears one clear answer, and Try again works. */
    @Test public void aCutDownloadIsNeverKept() throws Exception {
        home();
        String id = add(server.http() + "/opds");
        final TestServer.Handler normal = server.handler;
        final String[] answer = new String[1];
        final long[] stall = new long[1];
        server.handler = new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                if (!q.path.equals("/get/1") || answer[0] == null) { normal.handle(q, r); return; }
                r.raw(answer[0]);
                if (stall[0] > 0) Thread.sleep(stall[0]);
            }
        };
        String h = at(browse(id, ""), 1).getJSONArray("files").getJSONObject(0).getString("h");
        String ok = "HTTP/1.1 200 OK\r\n";
        String[] cuts = { ok + "Content-Length: 3000\r\n\r\nabc", ok + "Transfer-Encoding: chunked\r\n\r\n5\r\nabcde\r\n9\r\nab",
            ok + "Transfer-Encoding: chunked\r\n\r\n5\r\nabcde\r\n", ok + "Transfer-Encoding: chunked\r\n\r\n", ok + "Content-Length: 3000\r\n\r\n", ok + "Connection: close\r\n\r\nab" };
        for (int i = 0; i < cuts.length; i++) {
            answer[0] = cuts[i];
            stall[0] = 0;
            online.get(id, h, "t");
            if (i == cuts.length - 1) { state("got", "t"); shelf.books.clear(); continue; }  // Nothing says where such a body should end.
            error("no_answer", "t");
            assertEquals("cut " + i, 0, shelf.books.size());
            quiet();
        }
        answer[0] = cuts[0];
        stall[0] = 2500;  // The server keeps the connection open and says nothing more.
        online.get(id, h, "t");
        error("no_answer", "t");
        assertEquals(0, shelf.books.size());
        quiet();
        answer[0] = null;  // And the same book comes whole the next time.
        online.get(id, h, "t");
        state("got", "t");
        assertEquals(1, shelf.books.size());
    }

    /** After the last byte there is nothing left to stop, so the shelf and the answer agree. */
    @Test public void aBookThatHasArrivedIsKept() throws Exception {
        home();
        String id = add(server.http() + "/opds");
        String h = at(browse(id, ""), 1).getJSONArray("files").getJSONObject(0).getString("h");
        online.get(id, h, "t");
        state("got", "t");
        int size = shelf.length;
        for (String how : new String[] { "cancel", "offline", "reader", "away", "cancel early", "away early" }) {
            shelf.pauseAt = how.endsWith("early") ? size : -1;
            shelf.books.clear();
            shelf.go = new CountDownLatch(1);
            shelf.atEnd = new CountDownLatch(1);
            online.get(id, h, "t");
            assertTrue(shelf.atEnd.await(5, TimeUnit.SECONDS));
            assertEquals("progress", next("t").getString("state"));
            if (how.startsWith("cancel")) online.cancel("t");
            if (how.equals("reader")) online.readerOpened();
            if (how.startsWith("away")) online.away();
            if (how.equals("offline")) {
                online.setOffline(true);
                next("");
            }
            shelf.go.countDown();
            state("got", "t");
            quiet();
            assertEquals(how, 1, shelf.books.size());
            online.setOffline(false);
            if (how.equals("offline")) next("");
            online.readerClosed();
            online.back();
        }
    }

    @Test public void webServerWithLogin() throws Exception {
        final String right = "Basic " + java.util.Base64.getEncoder().encodeToString("reader:s3cret".getBytes());
        server = new TestServer(Certs.get().good, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                if (!right.equals(q.header("Authorization"))) r.send(401, "", new byte[0]);
                else if (q.path.equals("/opds")) r.feed(feed(entry("b", "Book", "href=\"/b\"" + GET)));
                else if (q.path.equals("/b")) r.send(200, "", new byte[10]);
                else r.send(404, "", new byte[0]);
            }
        });
        online.addSource(server.https(), "", "", "", "t");
        error("login", "t");
        online.addSource(server.https(), "", "reader", "wrong", "t");
        error("login", "t");
        online.addSource(server.https(), "", "rea:der", "x", "t");
        error("login", "t");
        assertEquals("[]", online.sources());
        online.addSource(server.https(), "", "reader", "s3cret", "t");
        String all = raw("t");
        JSONObject s = new JSONObject(all).getJSONObject("source");
        assertTrue(s.getBoolean("login"));
        assertEquals("web", s.getString("kind"));
        assertEquals("Example Shelf", s.getString("name"));
        assertEquals("[localhost:" + server.port() + "]", asked.toString());
        String id = s.getString("id"), stored = saved.toString();
        for (String text : new String[] { all, online.sources(), stored })
            assertFalse(text.contains("s3cret") || text.contains("\"reader") || text.contains(right.substring(6)));
        online = make();
        String h = at(browse(id, ""), 0).getJSONArray("files").getJSONObject(0).getString("h");
        online.get(id, h, "g");
        state("got", "g");
        // Adding the same address again replaces it.
        online.addSource(server.https() + "/opds", "Renamed", "reader", "s3cret", "t");
        assertEquals(id, state("source", "t").getJSONObject("source").getString("id"));
        assertEquals(1, new JSONArray(online.sources()).length());
        // A login that was moved to another server cannot be opened.
        saved.put("sources", saved.get("sources").replace(id, "s0"));
        Online moved = make();
        int before = server.requests.size();
        moved.browse("s0", "", "t");
        error("login", "t");
        assertEquals("nothing was sent", before, server.requests.size());
        // The Keystore fails for a moment, and then works again. The login must survive that.
        byte[] key = vault.key;
        vault.key = new byte[32];
        online.browse(id, "", "t");
        error("login", "t");
        assertEquals(before, server.requests.size());
        vault.key = key;
        saved.put("sources", saved.get("sources").replace("s0", id));
        make().browse(id, "", "t");
        state("feed", "t");
        assertNotNull(server.requests.get(server.requests.size() - 1).header("Authorization"));
    }

    @Test public void searchDescription() throws Exception {
        final String[] description = { null };
        final String good = "<OpenSearchDescription xmlns=\"http://a9.com/-/spec/opensearch/1.1/\"><Url type=\"text/html\" template=\"/web?q={searchTerms}\"/>"
            + "<Url type=\"application/atom+xml\" template=\"find?q={searchTerms}&amp;p={startPage?}\"/></OpenSearchDescription>";
        server = new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                if (q.path.equals("/a/osd")) { if (description[0] == null) r.send(404, "", new byte[0]); else r.feed(description[0]); }
                else r.feed(feed("<link rel=\"search\" type=\"application/opensearchdescription+xml\" href=\"/a/osd\"/>" + entry("1", q.path, "href=\"/x\"" + ATOM)));
            }
        });
        String id = add(server.http() + "/opds");
        for (String bad : new String[] { null, "<html/>", good.replace("find?", "https://example.com/find?"), good.replace("{startPage?}", "{key}") }) {
            description[0] = bad;
            assertTrue(browse(id, "").getBoolean("search"));
            online.searchSource(id, "x", "q");
            JSONObject f = state("feed", "q");
            assertFalse(f.getBoolean("search"));
            assertEquals(0, f.getJSONArray("entries").length());
        }
        description[0] = good;
        browse(id, "");
        int before = server.requests.size();
        online.searchSource(id, "x y", "q");
        assertEquals("/a/find?q=x%20y", at(state("feed", "q"), 0).getString("title"));
        online.searchSource(id, "z", "q");
        assertEquals("/a/find?q=z", at(state("feed", "q"), 0).getString("title"));
        assertTrue(server.requests.size() - before <= 4);
    }

    @Test public void hostileText() throws Exception {
        server = new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                r.feed(feed(entry("i&#x2028;\"'", "&lt;/script&gt;&lt;img src=x&gt;\"'\\&#x2028;&#x2029;&#x202e;\u2028x", "href=\"/x\"" + ATOM)));
            }
        });
        String id = add(server.http());
        online.browse(id, "", "t");
        String s = raw("t");
        assertFalse(s.contains("<") || s.contains("\u2028") || s.contains("\u2029"));
        String title = at(new JSONObject(s), 0).getString("title");
        assertTrue(title, title.startsWith("</script><img src=x>\"'\\"));
    }

    /** Another server could put an address or anything else in its ids, so the page never sees them. */
    @Test public void onlyGutenbergShowsNumbers() throws Exception {
        server = new TestServer(null, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                r.feed(feed(entry("77", "Number", "href=\"/a\"" + GET) + entry("https://books.example/9", "Address", "href=\"/b\"" + GET)));
            }
        });
        JSONObject f = browse(add(server.http() + "/opds"), "");
        assertEquals("", at(f, 0).getString("num"));
        assertEquals("", at(f, 1).getString("num"));
        assertFalse(f.toString().contains("books.example"));
    }

    @Test public void gutenberg() throws Exception {
        final String detail = feed(
            "<entry><id>urn:gutenberg:42:2</id><title>The Glass Orchard</title><author><name>Sample, Cora</name></author><link" + GET + " href=\"https://www.gutenberg.org/ebooks/42.epub.images\" length=\"900\"/>"
            + "<link rel=\"http://opds-spec.org/acquisition\" type=\"application/x-mobipocket-ebook\" href=\"https://www.gutenberg.org/ebooks/42.kindle.images\" length=\"5\"/></entry>"
            + "<entry><id>urn:gutenberg:42:3</id><title>The Glass Orchard</title><link" + GET + " title=\"EPUB\" href=\"https://www.gutenberg.org/ebooks/42.epub.noimages\" length=\"300\"/>"
            + "<link" + GET + " href=\"https://example.com/42.epub\" length=\"1\"/><link" + GET + " href=\"http://www.gutenberg.org/42.epub\" length=\"2\"/></entry>");
        final String results = feed("<link rel=\"next\"" + ATOM + " href=\"/ebooks/search.opds/?query=glass&amp;start_index=26\"/>"
            + entry("s", "Subjects", "rel=\"subsection\" href=\"/ebooks/subjects/search.opds/?query=glass\"" + ATOM)
            + "<entry><id>x</id><title>The Glass Orchard</title><content type=\"text\">Cora Sample</content><link rel=\"subsection\" href=\"/ebooks/42.opds\"" + ATOM
            + "/><link type=\"image/png\" rel=\"http://opds-spec.org/image/thumbnail\" href=\"data:image/png;base64,AAAA\"/></entry>"
            + "<entry><id>y</id><title>Old Letters</title><content type=\"text\">1,803 downloads</content><link rel=\"subsection\" href=\"/ebooks/43.opds\"" + ATOM + "/></entry>"
            + entry("z", "Elsewhere", "rel=\"subsection\" href=\"https://example.com/ebooks/44.opds\"" + ATOM));
        server = new TestServer(Certs.get().good, new TestServer.Handler() {
            @Override public void handle(TestServer.Request q, TestServer.Reply r) throws Exception {
                switch (q.path) {
                    case "/ebooks/42.opds": r.feed(detail); break;
                    case "/ebooks/43.opds": r.feed(feed("")); break;
                    case "/ebooks/42.epub.noimages": r.go(302, "https://gutenberg.org/cache/42.epub"); break;
                    case "/ebooks/42.epub.images": r.go(302, "http://www.gutenberg.org/cache/42.epub"); break;
                    case "/cache/42.epub": r.send(200, "", new byte[300]); break;
                    default: r.feed(results);
                }
            }
        });
        online.searchSource("gutenberg", "glass & co", "q");
        JSONObject f = state("feed", "q");
        assertEquals("[www.gutenberg.org]", asked.toString());
        assertEquals("/ebooks/search.opds/?query=glass%20%26%20co", server.requests.get(0).path);
        assertEquals(2, f.getJSONArray("entries").length());
        JSONObject book = at(f, 0);
        assertEquals("book", book.getString("kind"));
        assertEquals("Cora Sample", book.getString("author"));
        assertEquals(0, book.getJSONArray("files").length());
        assertEquals("", at(f, 1).getString("author"));
        assertEquals("42", book.getString("num"));
        assertEquals("no page is read ahead", 1, server.requests.size());
        browse("gutenberg", f.getString("next"));
        assertEquals("/ebooks/search.opds/?query=glass&start_index=26", server.requests.get(1).path);

        JSONObject one = browse("gutenberg", book.getString("h"));
        assertEquals(1, one.getJSONArray("entries").length());
        assertEquals("Cora Sample", at(one, 0).getString("author"));
        JSONArray files = at(one, 0).getJSONArray("files");
        assertEquals(2, files.length());
        assertEquals("No pictures", files.getJSONObject(0).getString("label"));
        assertEquals(300, files.getJSONObject(0).getInt("size"));
        online.get("gutenberg", files.getJSONObject(1).getString("h"), "g");
        error("moved_away", "g");
        online.get("gutenberg", files.getJSONObject(0).getString("h"), "g");
        state("got", "g");
        assertEquals("gutenberg\n42", shelf.origin);
        online.searchSource("gutenberg", "glass", "q");
        assertEquals("book1", at(state("feed", "q"), 0).getString("got"));
        JSONObject none = browse("gutenberg", at(f, 1).getString("h"));
        assertEquals("other", at(none, 0).getString("kind"));
        // The yes is remembered after a restart.
        online = make();
        online.searchSource("gutenberg", "glass", "q");
        state("feed", "q");
        assertEquals(1, asked.size());
    }
}
