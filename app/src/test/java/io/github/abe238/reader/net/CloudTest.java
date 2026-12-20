package io.github.abe238.reader.net;

import static org.junit.Assert.*;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The Google voice against a server of our own. No test here can reach Google: every connection is led to loopback. */
public class CloudTest {
    private static final String BOOK = FakeGoogle.BOOK;
    private FakeGoogle g;

    @Before public void open() throws Exception { g = new FakeGoogle(); }

    @After public void close() throws Exception { g.close(); }

    /** Waits for one answer: the code, or the text that the clip holds. */
    private static final class Heard implements Cloud.Voice, Cloud.Clip {
        final LinkedBlockingQueue<String> all = new LinkedBlockingQueue<>();
        volatile File file;

        @Override public void answer(String code, String name) { all.add(code.isEmpty() ? name : code); }

        @Override public void answer(String code, File clip) {
            file = clip;
            all.add(code.isEmpty() ? FakeGoogle.read(clip) : code);
        }

        String next() throws Exception {
            String s = all.poll(10, TimeUnit.SECONDS);
            assertNotNull("no answer", s);
            return s;
        }
    }

    private static String voice(Cloud.Reading r, String language) throws Exception {
        Heard h = new Heard();
        r.voice(language, h);
        return h.next();
    }

    private static String clip(Cloud.Reading r, String text) throws Exception {
        Heard h = new Heard();
        r.clip(text, h);
        return h.next();
    }

    private Cloud.Reading reading() throws Exception {
        Cloud.Reading r = g.cloud.begin(BOOK);
        assertEquals("en-US-Wavenet-A", voice(r, "en-US"));
        return r;
    }

    /** Waits for the work thread to finish what it was given before. */
    private void settle() throws Exception {
        Heard h = new Heard();
        Cloud.Reading r = g.cloud.begin("ffffffffffffffff");
        r.end();
        r.clip("x", h);
        assertEquals("stopped", h.next());
    }

    private long used() throws Exception { return new JSONObject(g.cloud.state()).getLong("used"); }

    // ---- what is sent

    @Test public void sendsPlainTextAndNothingElse() throws Exception {
        String text = "\u201cOne & <b>two</b>\u201d \u6f22\ud83d\ude00";
        assertEquals(text, clip(reading(), text));
        assertEquals(Arrays.asList("https://texttospeech.googleapis.com/v1/voices", "https://texttospeech.googleapis.com/v1/text:synthesize"), g.addresses);
        TestServer.Request list = g.server.requests.get(0), say = g.server.requests.get(1);
        assertTrue(list.all.startsWith("GET /v1/voices HTTP/1.1\r\n"));
        assertEquals(0, list.body.length);
        assertTrue(say.all.startsWith("POST /v1/text:synthesize HTTP/1.1\r\n"));
        assertEquals("" + say.body.length, say.header("Content-Length"));
        assertNull(say.header("Transfer-Encoding"));
        for (TestServer.Request q : g.server.requests) {
            assertEquals(FakeGoogle.KEY, q.header("X-Goog-Api-Key"));
            assertEquals("app.test", q.header("X-Android-Package"));
            assertEquals("AB12", q.header("X-Android-Cert"));
            for (String h : new String[] { "Authorization", "Cookie", "Referer" }) assertNull(q.header(h));
        }
        JSONObject body = new JSONObject(new String(say.body, "UTF-8"));
        assertEquals(3, body.length());
        JSONObject input = body.getJSONObject("input"), voice = body.getJSONObject("voice"), audio = body.getJSONObject("audioConfig");
        assertEquals("only text, never ssml", 1, input.length());
        assertEquals(text, input.getString("text"));
        assertEquals("en-US-Wavenet-A en-US 2", voice.getString("name") + " " + voice.getString("languageCode") + " " + voice.length());
        assertEquals("MP3 1 2", audio.getString("audioEncoding") + " " + audio.getInt("speakingRate") + " " + audio.length());
        assertEquals(text.length(), used());
    }

    @Test public void nothingConnectsWithoutConsentKeyAndOnline() throws Exception {
        reading();  // So that the list of voices is here, and only the text is missing.
        int before = g.server.sockets.size();
        for (String what : new String[] { "off", "no_key", "offline" }) for (boolean list : new boolean[] { true, false }) {
            g.close();
            open();
            if (list) reading();
            before = g.server.sockets.size();
            Cloud.Reading going = g.cloud.begin(BOOK);
            if (list) assertEquals("en-US-Wavenet-A", voice(going, "en"));
            if (what.equals("off")) g.cloud.setOn(false);
            if (what.equals("no_key")) g.cloud.removeKey();
            if (what.equals("offline")) g.online.setOffline(true);
            assertEquals(what, list ? clip(going, "text") : voice(going, "en"));  // It was on when the reading began.
            assertEquals(what, voice(g.cloud.begin(BOOK), "en"));
            assertEquals(what, clip(g.cloud.begin(BOOK), "text"));
            assertEquals(what, before, g.server.sockets.size());
            assertEquals(0, used());
            g.restart();
            assertEquals(what, voice(g.cloud.begin(BOOK), "en"));
            assertEquals(what, before, g.server.sockets.size());
        }
    }

    @Test public void aNewAppIsOffAndAsksNobody() throws Exception {
        g.saved.clear();
        g.restart();
        assertFalse(g.cloud.on());
        assertFalse(g.cloud.hasKey());
        assertEquals("off", voice(g.cloud.begin(BOOK), "en"));
        assertEquals(0, g.server.sockets.size());
    }

    @Test public void theFingerprintIsWrittenAsGoogleShowsIt() throws Exception {
        assertEquals("AB:12", g.cloud.cert());
        assertEquals("AB:12", new JSONObject(g.cloud.state()).getString("cert"));
    }

    @Test public void clearTellsWhenItIsDone() throws Exception {
        Cloud.Reading r = reading();
        assertEquals("One.", clip(r, "One."));
        assertEquals(1, g.files().size());
        r.end();
        java.util.concurrent.CompletableFuture<Long> size = new java.util.concurrent.CompletableFuture<>();
        g.cloud.clear(() -> { try { size.complete(new JSONObject(g.cloud.state()).getLong("size")); } catch (Exception e) { size.completeExceptionally(e); } });
        assertEquals(0L, (long) size.get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertTrue(g.files().isEmpty());
    }

    @Test public void nothingConnectsOutsideAReading() throws Exception {
        Cloud.Reading r = reading();
        r.end();
        int before = g.server.sockets.size();
        assertEquals("stopped", clip(r, "text"));
        assertEquals("stopped", voice(r, "de"));
        Cloud.Reading old = g.cloud.begin(BOOK), other = g.cloud.begin(BOOK);
        assertEquals("stopped", clip(old, "text"));
        other.end();
        g.cloud.state();
        g.cloud.sweep(Collections.singleton(BOOK));
        settle();
        assertEquals(before, g.server.sockets.size());
    }

    /** The switch is turned while the connection is being made: the connection may stand, but the text does not go. */
    @Test public void aChangeDuringTheConnectionStopsTheText() throws Exception {
        for (String what : new String[] { "offline", "switch", "off", "no_key", "stopped" }) {
            g.close();
            open();
            Cloud.Reading r = reading();
            g.dialing = () -> {
                if (what.equals("offline")) g.online.setOffline(true);
                if (what.equals("switch")) g.net.put("offline", "1");  // Nobody told the Google voice. It looks for itself.
                if (what.equals("off")) g.cloud.setOn(false);
                if (what.equals("no_key")) g.cloud.removeKey();
                if (what.equals("stopped")) r.end();
            };
            assertEquals(what.equals("switch") ? "offline" : what, clip(r, "text"));
            assertEquals(Collections.emptyList(), g.said());
            assertEquals(what + ": nothing went out, so nothing is counted", 0, used());
        }
    }

    /** After Delete all clips the sound can be asked for again, also of a clip that could not be played. */
    @Test public void clearForgetsWhatWasBroken() throws Exception {
        Cloud.Reading r = reading();
        Heard h = new Heard();
        r.clip("x", h);
        h.next();
        r.broken(h.file);
        assertEquals("damaged", clip(reading(), "x"));
        g.cloud.clear(() -> { });
        assertEquals("x", clip(reading(), "x"));
        assertEquals(2, g.said().size());
    }

    /** A book is removed while its last piece is still on its way, and another book is read by now. */
    @Test public void removingOneBookDoesNotEndAnother() throws Exception {
        CountDownLatch asked = new CountDownLatch(1), go = new CountDownLatch(1);
        Cloud.Reading a = reading();
        g.speech = (text, r) -> {
            if (text.equals("first")) { asked.countDown(); go.await(5, TimeUnit.SECONDS); }
            r.send(200, "", FakeGoogle.sound(text));
        };
        Heard first = new Heard();
        a.clip("first", first);
        assertTrue(asked.await(5, TimeUnit.SECONDS));
        a.end();
        Cloud.Reading b = g.cloud.begin("aaaaaaaaaaaaaaaa");
        g.cloud.remove(BOOK);
        assertEquals("removed", first.next());
        go.countDown();
        assertEquals("en-US-Wavenet-A", voice(b, "en"));
        assertEquals("second", clip(b, "second"));
        g.cloud.remove("aaaaaaaaaaaaaaaa");
        assertEquals("removed", clip(b, "third"));
    }

    // ---- a request has an end

    /** A server that never gets to the end of its headers, its answer, or of listening. Every read is short enough for the limit of one read.
     * The text is as long as the longest request. It fits in the buffers of the system, so writing it does not wait for a deaf server. */
    @Test public void aRequestThatNeverEndsIsCut() throws Exception {
        for (String how : new String[] { "headers", "body", "deaf" }) {
            javax.net.ssl.SSLServerSocket s = (javax.net.ssl.SSLServerSocket) Certs.get().good.getServerSocketFactory().createServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"));
            Thread t = new Thread(() -> {
                try (javax.net.ssl.SSLSocket c = (javax.net.ssl.SSLSocket) s.accept()) {
                    c.startHandshake();
                    java.io.OutputStream out = c.getOutputStream();
                    if (how.equals("deaf")) Thread.sleep(20000);
                    out.write(("HTTP/1.1 200 OK\r\n" + (how.equals("body") ? "Content-Length: 100000\r\n\r\n" : "")).getBytes("UTF-8"));
                    for (int i = 0; i < 400; i++) {
                        out.write((how.equals("body") ? "x" : "X-" + i + ": y\r\n").getBytes("UTF-8"));
                        out.flush();
                        Thread.sleep(50);
                    }
                } catch (Exception gone) { }
            });
            t.setDaemon(true);
            t.start();
            Fetcher f = new Fetcher(Certs.get().client(), "Test/1", Address.RULES, 5000, 15000, 0) {
                @Override java.net.HttpURLConnection dial(Address at) throws java.io.IOException { return (java.net.HttpURLConnection) new java.net.URL("https://localhost:" + s.getLocalPort() + at.path).openConnection(); }
            };
            long start = System.nanoTime();
            try {
                f.speech(new byte[10000], "key", "a", "b", 700, () -> { }, new Call("", "", ""));
                fail(how);
            } catch (Failure e) {
                assertEquals(how, "no_answer", e.code);
            }
            long ms = (System.nanoTime() - start) / 1000000;
            assertTrue(how + " took " + ms, ms < 4000);
            s.close();
        }
    }

    // ---- paid once

    @Test public void aClipIsPaidForOnce() throws Exception {
        Cloud.Reading r = reading();
        Heard h = new Heard();
        for (int i = 0; i < 5; i++) r.clip("same", h);
        for (int i = 0; i < 5; i++) assertEquals("same", h.next());
        assertEquals("other", clip(r, "other"));
        g.restart();
        assertEquals("same", clip(reading(), "same"));
        assertEquals(Arrays.asList("same", "other"), g.said());
        assertEquals(9, used());
        assertEquals(2, g.files().size());
    }

    @Test public void stopAndPlayDuringARequestDoesNotPayAgain() throws Exception {
        CountDownLatch asked = new CountDownLatch(1), go = new CountDownLatch(1);
        g.speech = (text, r) -> {
            asked.countDown();
            go.await(5, TimeUnit.SECONDS);
            r.send(200, "", FakeGoogle.sound(text));
        };
        Cloud.Reading r = reading();
        Heard first = new Heard(), second = new Heard();
        r.clip("same", first);
        r.clip("never", first);
        assertTrue(asked.await(5, TimeUnit.SECONDS));
        r.end();
        Cloud.Reading again = g.cloud.begin(BOOK);
        again.voice("en", new Heard());
        again.clip("same", second);
        go.countDown();
        assertEquals("same", second.next());
        assertEquals(Collections.singletonList("same"), g.said());
    }

    @Test public void aClipThatArrivesAfterStopIsSaved() throws Exception {
        Cloud.Reading r = reading();
        g.speech = (text, reply) -> {
            r.end();
            reply.send(200, "", FakeGoogle.sound(text));
        };
        Heard h = new Heard();
        r.clip("paid", h);
        h.next();
        assertEquals(1, g.files().size());
        assertEquals("paid", clip(reading(), "paid"));
        assertEquals(1, g.said().size());
    }

    /** The platform, a proxy or a careless loop could each send a text twice. The server counts. */
    @Test public void nothingIsEverSentAgain() throws Exception {
        TestServer second = new TestServer(null, (q, r) -> r.send(200, "", FakeGoogle.sound("bad")));
        FakeGoogle.Speech[] ways = {
            (t, r) -> { },  // Reads everything and hangs up.
            (t, r) -> r.raw("HTTP/1.1 200 OK\r\nContent-Length: 500\r\n\r\n{\"audio"),
            (t, r) -> r.go(307, second.http() + "/x"), (t, r) -> r.go(308, "/v1/text:synthesize"), (t, r) -> r.go(302, "/v1/text:synthesize"),
            (t, r) -> r.send(401, "WWW-Authenticate: Basic realm=\"x\"\r\n", new byte[0]), (t, r) -> r.send(407, "Proxy-Authenticate: Basic realm=\"x\"\r\n", new byte[0]),
            (t, r) -> r.send(408, "", new byte[0]), (t, r) -> r.send(429, "Retry-After: 0\r\n", new byte[0]), (t, r) -> r.send(503, "Retry-After: 0\r\n", new byte[0]),
            (t, r) -> Thread.sleep(1500),
        };
        String[] codes = { "no_answer", "no_answer", "moved_away", "moved_away", "moved_away", "key", "refused", "refused", "quota", "server", "no_answer" };
        for (int i = 0; i < ways.length; i++) {
            Cloud.Reading r = reading();
            g.speech = ways[i];
            Heard h = new Heard();
            r.clip("piece" + i, h);
            r.clip("after" + i, h);  // A reading asks for nothing more after a failure.
            assertEquals("" + i, codes[i], h.next());
            assertEquals("" + i, codes[i], h.next());
            assertEquals("" + i, i + 1, g.said().size());
            assertEquals("piece" + i, g.said().get(i));
        }
        assertEquals(0, second.sockets.size());
        second.close();
        assertEquals(Collections.emptyList(), g.files());
        assertEquals("each request counts, also one that failed", 6 * 10 + 7, used());
    }

    @Test public void offlineCutsARequestThatIsPaidFor() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        g.speech = (text, r) -> {
            asked.countDown();
            Thread.sleep(400);
            r.send(200, "", FakeGoogle.sound(text));
        };
        Heard h = new Heard();
        reading().clip("text", h);
        assertTrue(asked.await(5, TimeUnit.SECONDS));
        g.online.setOffline(true);
        assertEquals("offline", h.next());
        settle();
        assertEquals(Collections.emptyList(), g.files());
    }

    // ---- money

    @Test public void theCountIsOnTheDiskBeforeTheRequest() throws Exception {
        Cloud.Reading r = reading();
        String[] seen = new String[1];
        g.speech = (text, reply) -> {
            seen[0] = g.saved.get("count");
            reply.send(200, "", FakeGoogle.sound(text));
        };
        clip(r, "12345");
        assertTrue(seen[0], seen[0].contains(";5;"));
        g.full = true;
        assertEquals("failed", clip(r, "more"));
        assertEquals(1, g.said().size());
    }

    @Test public void theLimitAndTheBrakeStopBeforeAnyConnection() throws Exception {
        assertEquals("1234567890", clip(reading(), "1234567890"));
        assertTrue(g.cloud.setLimit(15));
        int before = g.server.sockets.size();
        assertEquals("limit", clip(reading(), "123456"));
        assertEquals("1234567890", clip(reading(), "1234567890"));  // This one is here already.
        g.restart();
        assertEquals("limit", clip(reading(), "123456"));
        assertEquals(before, g.server.sockets.size());
        g.cloud.setLimit(Long.MAX_VALUE);
        assertEquals(3900000, new JSONObject(g.cloud.state()).getLong("limit"));
        g.saved.put("count", g.saved.get("count").replaceAll(":10$", ":119995"));
        assertEquals("brake", clip(reading(), "123456"));
        assertEquals(before, g.server.sockets.size());
        assertEquals("12345", clip(reading(), "12345"));
    }

    @Test public void aBrokenClipIsNotPaidForAgain() throws Exception {
        Cloud.Reading r = reading();
        Heard h = new Heard();
        r.clip("text", h);
        h.next();
        r.broken(h.file);
        assertFalse(h.file.exists());
        assertEquals("damaged", clip(r, "more"));
        assertEquals("damaged", clip(reading(), "text"));
        assertEquals(1, g.said().size());
    }

    // ---- answers

    @Test public void errorsBecomeCodes() throws Exception {
        String[][] all = { { "400", "INVALID_ARGUMENT", "API_KEY_INVALID", "key" }, { "403", "PERMISSION_DENIED", "", "key" }, { "403", "PERMISSION_DENIED", "SERVICE_DISABLED", "api_off" },
            { "403", "PERMISSION_DENIED", "API_KEY_SERVICE_BLOCKED", "api_off" }, { "403", "PERMISSION_DENIED", "API_KEY_ANDROID_APP_BLOCKED", "key_app" },
            { "403", "PERMISSION_DENIED", "BILLING_DISABLED", "billing" }, { "429", "RESOURCE_EXHAUSTED", "RATE_LIMIT_EXCEEDED", "quota" }, { "400", "INVALID_ARGUMENT", "", "refused" },
            { "500", "INTERNAL", "", "server" } };
        for (String[] e : all) {
            g.speech = (text, r) -> FakeGoogle.error(r, Integer.parseInt(e[0]), e[1], e[2]);
            assertEquals(e[2], e[3], clip(reading(), "text"));
        }
        for (String body : new String[] { "", "[]", "{}", "{\"audioContent\":\"\"}", "{\"audioContent\":\"PGh0bWw+\"}", "{\"audioContent\":\"SUQ*\"}", "<html>" }) {
            g.speech = (text, r) -> r.send(200, "", body.getBytes());
            assertEquals(body, "server", clip(reading(), "text"));
        }
        g.speech = (text, r) -> r.send(200, "", new byte[(4 << 20) + 1]);
        assertEquals("too_big", clip(reading(), "text"));
        g.speech = (text, r) -> r.send(400, "", new byte[3 << 20]);
        assertEquals("refused", clip(reading(), "text"));
        assertEquals(Collections.emptyList(), g.files());
    }

    @Test public void onlyWaveNetVoices() throws Exception {
        assertEquals("de-DE-Wavenet-A", voice(g.cloud.begin(BOOK), "de"));
        assertEquals("no_voice", voice(g.cloud.begin(BOOK), "ja"));
        g.saved.remove("voices");
        g.voices = "{\"voices\":[{\"name\":\"en-US-Neural2-A\"},{\"name\":\"en-US-Studio-Wavenet-A\"},{\"name\":\"en-US-Wavenet-A x\"},{}]}";
        assertEquals("server", voice(g.cloud.begin(BOOK), "en"));
    }

    // ---- the key

    @Test public void theKeyComesOutNowhere() throws Exception {
        g.saved.remove("voices");
        g.voices = "{\"oops\":\"" + FakeGoogle.KEY + "\"";
        StringBuilder out = new StringBuilder(voice(g.cloud.begin(BOOK), "en"));
        open();
        g.speech = (text, r) -> FakeGoogle.error(r, 400, "INVALID_ARGUMENT " + FakeGoogle.KEY, FakeGoogle.KEY);
        out.append(clip(reading(), "a"));
        g.speech = (text, r) -> r.raw("HTTP/1.1 200 OK\r\n\r\n" + FakeGoogle.KEY);
        out.append(clip(reading(), "b")).append(g.cloud.state()).append(g.saved).append(g.net).append(g.files()).append(g.addresses);
        assertFalse(out.toString(), out.toString().contains(FakeGoogle.KEY));
        assertTrue(new JSONObject(g.cloud.state()).getBoolean("key"));
        // And what is thrown inside carries no more than the code.
        Address.Rules all = (scheme, host) -> true;
        Fetcher f = new Fetcher(Certs.get().client(), "Test/1", all, 500, 500, 0) {
            @Override java.net.HttpURLConnection dial(Address at) throws java.io.IOException { throw new java.io.IOException(FakeGoogle.KEY); }
        };
        try {
            f.speech(new byte[1], FakeGoogle.KEY + "\r\nX: y", "a", "b", 1000, () -> { }, new Call("", "", ""));
            fail();
        } catch (Failure e) {
            assertEquals("no_answer", e.getMessage());
            assertNull(e.getCause());
            assertEquals(0, e.getSuppressed().length);
        }
    }

    @Test public void keysThatAreNone() throws Exception {
        for (String bad : new String[] { null, "", "short", "has a space in the middle of it", "line\r\nX-Other: 1234567890123", "umlaut-\u00e4-12345678901234567890" }) assertFalse(g.cloud.setKey(bad));
        assertTrue(g.cloud.hasKey());
        assertTrue(g.cloud.setKey("  " + FakeGoogle.KEY + "\n"));
        g.saved.put("key", g.saved.get("key").replaceAll("..$", "00").replaceAll("^..", "11"));  // As after the Keystore lost its own key.
        assertFalse(g.cloud.hasKey());
        assertEquals("no_key", voice(g.cloud.begin(BOOK), "en"));
        assertEquals(0, g.server.sockets.size());
        assertTrue(g.cloud.removeKey());
        assertNull(g.saved.get("key"));
    }

    // ---- clips

    @Test public void clipsGoWithTheBookAlsoDuringARequest() throws Exception {
        assertEquals("one", clip(reading(), "one"));
        CountDownLatch asked = new CountDownLatch(1);
        g.speech = (text, r) -> {
            asked.countDown();
            Thread.sleep(300);
            r.send(200, "", FakeGoogle.sound(text));
        };
        Heard h = new Heard();
        reading().clip("two", h);
        assertTrue(asked.await(5, TimeUnit.SECONDS));
        g.cloud.remove(BOOK);
        assertEquals("removed", h.next());
        settle();
        assertFalse(new File(g.dir, BOOK).exists());
        g.cloud.remove("../x");
        settle();
        assertTrue(g.dir.exists());
    }

    @Test public void hashesDiffer() {
        List<String> all = Arrays.asList(Cloud.hash("a", "b"), Cloud.hash("ab", ""), Cloud.hash("", "ab"), Cloud.hash("a", "b "), Cloud.hash("A", "b"), Cloud.hash("a", "1:b"));
        assertEquals(all.size(), new java.util.HashSet<>(all).size());
        for (String h : all) assertTrue(h.matches("[0-9a-f]{64}"));
        assertEquals(Cloud.hash("a", "b"), Cloud.hash("a", "b"));
    }
}
