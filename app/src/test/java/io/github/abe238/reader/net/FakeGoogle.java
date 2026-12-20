package io.github.abe238.reader.net;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.json.JSONObject;

/** The speech service on loopback, with the shapes of Google's answers, and a Cloud that is led to it. A clip is the letters ID3 and the text. */
public final class FakeGoogle implements Closeable {
    static final String KEY = "made-up_key.FOR-tests-0123456789";
    static final String BOOK = "0123456789abcdef";

    /** Answers one request for speech. */
    interface Speech { void answer(String text, TestServer.Reply r) throws Exception; }

    final Map<String, String> saved = new ConcurrentHashMap<>(), net = new ConcurrentHashMap<>();
    final OnlineTest.Vault vault = new OnlineTest.Vault();
    final List<String> addresses = new CopyOnWriteArrayList<>();
    final TestServer server;
    final File dir;
    volatile String voices = "{\"voices\":[{\"languageCodes\":[\"en-US\"],\"name\":\"en-US-Neural2-A\"},{\"languageCodes\":[\"en-US\"],\"name\":\"en-US-Wavenet-B\",\"ssmlGender\":\"MALE\",\"naturalSampleRateHertz\":24000},"
        + "{\"languageCodes\":[\"en-US\"],\"name\":\"en-US-Wavenet-A\"},{\"languageCodes\":[\"de-DE\"],\"name\":\"de-DE-Wavenet-A\"}]}";
    volatile Speech speech = (text, r) -> r.send(200, "Content-Type: application/json\r\n", sound(text));
    volatile Runnable dialing = () -> { };
    volatile boolean full;  // The settings cannot be written.
    volatile long now = System.currentTimeMillis();
    Cloud cloud;

    public FakeGoogle() throws Exception {
        dir = Files.createTempDirectory("aloud").toFile();
        server = new TestServer(Certs.get().good, (q, r) -> {
            if (q.path.equals("/v1/voices")) r.send(200, "Content-Type: application/json\r\n", voices.getBytes(StandardCharsets.UTF_8));
            else speech.answer(text(q), r);
        });
        restart();
        cloud.setKey(KEY);
        cloud.setOn(true);
    }

    static byte[] sound(String text) {
        return ("{\"audioContent\": \"" + Base64.getEncoder().encodeToString(("ID3" + text).getBytes(StandardCharsets.UTF_8)) + "\"}").getBytes(StandardCharsets.UTF_8);
    }

    static void error(TestServer.Reply r, int http, String status, String reason) throws IOException {
        r.send(http, "Content-Type: application/json; charset=UTF-8\r\n", ("{\"error\":{\"code\":" + http + ",\"message\":\"API key " + KEY + " not valid\",\"status\":\"" + status + "\",\"details\":["
            + "{\"@type\":\"type.googleapis.com/google.rpc.ErrorInfo\",\"reason\":\"" + reason + "\",\"domain\":\"googleapis.com\"}]}}").getBytes(StandardCharsets.UTF_8));
    }

    static String text(TestServer.Request q) {
        try { return new JSONObject(new String(q.body, StandardCharsets.UTF_8)).getJSONObject("input").getString("text"); }
        catch (org.json.JSONException e) { throw new AssertionError(e); }
    }

    /** The app starts again: what is on the disk stays, all else is new. */
    void restart() throws Exception {
        Cloud.Memory memory = new Cloud.Memory() {
            @Override public String get(String key) { return saved.get(key); }

            @Override public boolean put(String key, String value) {
                if (full) return false;
                if (value == null) saved.remove(key); else saved.put(key, value);
                return true;
            }
        };
        Online.Store store = new Online.Store() {
            @Override public String get(String key) { return net.get(key); }

            @Override public void put(String key, String value) { net.put(key, value); }
        };
        Fetcher fetcher = new Fetcher(Certs.get().client(), "Test/1", Address.RULES, 1000, 700, 0) {
            @Override HttpURLConnection dial(Address at) throws IOException {
                addresses.add(at.toString());
                dialing.run();
                return (HttpURLConnection) new URL(server.https() + at.path).openConnection();
            }
        };
        cloud = new Cloud(memory, store, vault, fetcher, dir, 1 << 20, () -> now, "app.test", "AB12");
        online = new Online(new Online.Listener() {
            @Override public void answer(String token, String json) { }

            @Override public void ask(String host, boolean plain, boolean onward, Online.YesNo reply) { reply.answer(true); }
        }, null, store, vault, Address.RULES, fetcher);
        online.obey(cloud);
    }

    Online online;

    /** What was sent to be spoken, in order. */
    public List<String> said() {
        List<String> all = new ArrayList<>();
        for (TestServer.Request q : server.requests) if (q.path.equals("/v1/text:synthesize")) all.add(text(q));
        return all;
    }

    // For the tests of CloudVoice, which live in another package.

    public Cloud cloud() { return cloud; }

    public void fail(String text, int http, String status, String reason) {
        Speech well = speech;
        speech = (t, r) -> { if (t.equals(text)) error(r, http, status, reason); else well.answer(t, r); };
    }

    /** The answer to this text waits. */
    public void hold(String text, java.util.concurrent.CountDownLatch go) {
        Speech well = speech;
        speech = (t, r) -> { if (t.equals(text)) go.await(5, java.util.concurrent.TimeUnit.SECONDS); well.answer(t, r); };
    }

    public void offline() { online.setOffline(true); }

    /** How many connections were asked for. */
    public int dialed() { return addresses.size(); }

    public static String read(File clip) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try { out.write(Files.readAllBytes(clip.toPath())); } catch (IOException e) { throw new AssertionError(e); }
        return new String(out.toByteArray(), StandardCharsets.UTF_8).substring(3);
    }

    /** Everything on the disk, by name. */
    List<String> files() {
        List<String> all = new ArrayList<>();
        File[] books = dir.listFiles();
        if (books != null) for (File b : books) for (File f : b.listFiles()) all.add(b.getName() + "/" + f.getName());
        return all;
    }

    @Override public void close() throws IOException {
        server.close();
        File[] books = dir.listFiles();
        if (books != null) for (File b : books) {
            for (File f : b.listFiles()) f.delete();
            b.delete();
        }
        dir.delete();
    }
}
