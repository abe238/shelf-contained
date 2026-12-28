package io.github.abe238.reader;

import static org.junit.Assert.*;

import io.github.abe238.reader.net.FakeGoogle;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The order of what is heard and reported, against a server of our own and a player that makes no sound. */
public class ClipVoiceTest {
    private static final String BOOK = "0123456789abcdef";
    private static final List<String> TEXT = Arrays.asList("One.", "Two.", "Three.", "Four.", "Five.");

    private FakeGoogle google;
    private ExecutorService main;
    private final List<Runnable> limits = new CopyOnWriteArrayList<>();  // What would run after a while, in order.
    private final List<Long> times = new CopyOnWriteArrayList<>();
    private volatile Runnable opening = () -> { };
    private volatile boolean twice, throwing;  // A player that reports an end again, or throws.
    private volatile boolean dead;  // The player begins and says nothing more.
    private final List<String> log = new CopyOnWriteArrayList<>(), spoken = new CopyOnWriteArrayList<>();
    private volatile ClipVoice.Heard waiting;
    private volatile boolean hold, refuse;
    private volatile long position = 1234;
    private volatile String bad = "";
    private volatile int open;  // Player and sound that were not let go.

    @Before public void start() throws Exception {
        google = new FakeGoogle();
        main = Executors.newSingleThreadExecutor();
    }

    @After public void stop() throws Exception {
        main.shutdownNow();
        google.close();
    }

    private ClipVoice voice() {
        ClipVoice.Player player = new ClipVoice.Player() {
            @Override public void hush() { }
            @Override public void play(File clip, long ms, long of, ClipVoice.Heard h) {
                long from = ClipVoice.begin(ms, of, 3000);
                String text = FakeGoogle.read(clip);
                if (text.equals(bad)) {
                    h.broken();
                    return;
                }
                if (throwing) throw new IllegalStateException("player");
                spoken.add(text);
                h.started(3000, from);
                if (twice) { h.done(); h.done(); h.broken(); h.started(1, 0); return; }
                if (dead) return;
                if (hold) waiting = h; else main.execute(h::done);
            }

            @Override public void stream(ClipVoice.Early clip, long ms, long of, ClipVoice.Heard h) { throw new AssertionError("Google sends whole clips"); }
            @Override public long at() { return position; }
            @Override public void close() { log.add("silent"); }
        };
        ClipVoice.Sound sound = new ClipVoice.Sound() {
            private boolean held;

            @Override public void watch() { held = true; open++; opening.run(); }

            @Override public boolean take() { return !refuse; }

            @Override public void close() { if (held) open--; held = false; }
        };
        Speaker.Events events = new Speaker.Events() {
            @Override public void started(String id, long ms) { log.add("start " + id + (ms > 0 ? " at " + ms : "")); }

            @Override public void done(String id) { log.add("done " + id); }

            @Override public void failed(String id) { log.add("failed " + id); }

            @Override public void interrupted(String reason) { log.add(reason); }

            @Override public void fallback(String id, String code) { log.add("fallback " + id + " " + code); }
        };
        return new ClipVoice(new CloudClips(google.cloud(), BOOK), sound, player, events, new ClipVoice.Main() {
            @Override public void execute(Runnable r) { main.execute(r); }

            @Override public void after(long ms, Runnable r) { times.add(ms); limits.add(r); }
        });
    }

    private ClipVoice ready(String expected) throws Exception {
        ClipVoice v = voice();
        v.open("en", (code, name, max) -> log.add("open " + code + name + " " + max));
        until(expected);
        return v;
    }

    private void until(String last) throws Exception {
        for (long end = System.nanoTime() + 10000000000L; !log.contains(last);) {
            if (System.nanoTime() > end) fail("never heard " + last + " in " + log);
            Thread.sleep(2);
        }
    }

    /** Everything main and the network were given before this is over. */
    private void settle() throws Exception {
        for (int i = 0; i < 3; i++) main.submit(() -> { }).get(5, TimeUnit.SECONDS);
    }

    private static void sayAll(ClipVoice v) { for (int i = 0; i < TEXT.size(); i++) v.say("" + i, TEXT.get(i), 0, ""); }

    @Test public void readsInOrder() throws Exception {
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        sayAll(v);
        until("done 4");
        List<String> want = new ArrayList<>();
        want.add("open en-US-Wavenet-A 1200");
        for (int i = 0; i < 5; i++) want.addAll(Arrays.asList("start " + i, "done " + i));
        assertEquals(want, log);
        assertEquals(TEXT, spoken);
        assertEquals(TEXT, google.said());
        v.close();
        settle();
        assertEquals(0, open);
    }

    /** For every piece and every kind of trouble: all before it is heard once, it is reported once, and nothing after it is heard or asked for. */
    @Test public void everyPlaceAFailureCanBe() throws Exception {
        for (String how : new String[] { "server", "player" }) for (int k = 0; k < TEXT.size(); k++) {
            stop();
            start();
            log.clear();
            spoken.clear();
            bad = "";
            if (how.equals("server")) google.fail(TEXT.get(k), 403, "PERMISSION_DENIED", "BILLING_DISABLED"); else bad = TEXT.get(k);
            ClipVoice v = ready("open en-US-Wavenet-A 1200");
            log.clear();
            sayAll(v);
            until("fallback " + k + (how.equals("server") ? " billing" : " damaged"));
            v.say("late", "Late.", 0, "");
            settle();
            List<String> want = new ArrayList<>();
            for (int i = 0; i < k; i++) want.addAll(Arrays.asList("start " + i, "done " + i));
            want.add("silent");
            want.add("fallback " + k + (how.equals("server") ? " billing" : " damaged"));
            assertEquals(want, log);
            assertEquals(TEXT.subList(0, k), spoken);
            int asked = google.said().size();
            assertTrue(how + " " + asked, how.equals("server") ? asked == k + 1 : asked >= k + 1 && asked <= Math.min(5, k + 3));
            assertEquals(0, open);
        }
    }

    @Test public void aFailureWaitsForWhatIsBeingSpoken() throws Exception {
        hold = true;
        google.fail("Two.", 500, "INTERNAL", "");
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        sayAll(v);
        until("start 0");
        for (long end = System.nanoTime() + 5000000000L; google.said().size() < 2 && System.nanoTime() < end;) Thread.sleep(2);
        Thread.sleep(100);  // The failure is here by now, and nothing may come of it yet.
        settle();
        assertEquals(Arrays.asList("open en-US-Wavenet-A 1200", "start 0"), log);
        main.execute(() -> waiting.done());
        until("fallback 1 server");
        assertEquals(Arrays.asList("One.", "Two."), google.said());
    }

    @Test public void neverAsksForMoreThanTwoAhead() throws Exception {
        hold = true;
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        sayAll(v);
        until("start 0");
        for (long end = System.nanoTime() + 5000000000L; google.said().size() < 3 && System.nanoTime() < end;) Thread.sleep(2);
        Thread.sleep(100);
        assertEquals(TEXT.subList(0, 3), google.said());
        v.close();
        settle();
        assertEquals("silent", log.get(log.size() - 1));
    }

    @Test public void afterCloseNothingIsReported() throws Exception {
        hold = true;
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        sayAll(v);
        until("start 0");
        v.close();
        v.close();
        settle();
        int n = log.size();
        main.execute(() -> waiting.done());
        v.say("x", "More.", 0, "");
        settle();
        assertEquals(n, log.size());
        assertEquals(1, spoken.size());
        assertEquals(0, open);
        ClipVoice never = voice();
        never.close();
        never.open("en", (code, name, max) -> log.add("opened"));
        settle();
        assertFalse(log.contains("opened"));
        assertEquals(0, open);
    }

    @Test public void aFailureAtOpen() throws Exception {
        refuse = true;
        ready("open engine 0");
        refuse = false;
        google.offline();
        ready("fallback  offline");
        google.cloud().setOn(false);
        ready("fallback  off");
        settle();
        assertEquals(0, open);
        assertTrue(google.said().isEmpty());
    }

    @Test public void offlineWhileReadingFallsBackAtTheNextPiece() throws Exception {
        hold = true;
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        v.say("0", "One.", 0, "");
        until("start 0");
        google.offline();
        v.say("1", "Two.", 0, "");
        settle();
        main.execute(() -> waiting.done());
        until("fallback 1 offline");
        assertEquals(Arrays.asList("One."), google.said());
    }

    /** A player that dies without a word: the voice of the device goes on after the length of the clip and ten seconds. The clip stays. Limits of clips that ended do nothing. */
    @Test public void aPlayerThatSaysNothingMore() throws Exception {
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        v.say("0", "One.", 0, "");
        until("done 0");
        dead = true;
        v.say("1", "Two.", 0, "");
        until("start 1");
        settle();
        assertEquals(Arrays.asList(10000L, 13000L, 10000L, 13000L), times);
        for (int i = 0; i < 3; i++) main.execute(limits.get(i));
        settle();
        assertEquals("start 1", log.get(log.size() - 1));
        main.execute(limits.get(3));
        until("fallback 1 player");
        settle();
        assertEquals(0, open);
        dead = false;
        log.clear();
        ready("open en-US-Wavenet-A 1200").say("0", "Two.", 0, "");
        until("done 0");
        assertEquals(Arrays.asList("One.", "Two."), google.said());
    }

    /** Stop while the main thread has no time: what waits behind the piece on its way is not sent. */
    @Test public void closeDoesNotWaitForTheMainThread() throws Exception {
        CountDownLatch busy = new CountDownLatch(1), go = new CountDownLatch(1);
        google.hold("One.", go);
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        sayAll(v);
        for (long end = System.nanoTime() + 5000000000L; google.said().isEmpty() && System.nanoTime() < end;) Thread.sleep(2);
        settle();
        main.execute(() -> { try { busy.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { } });
        v.close();
        go.countDown();
        Thread.sleep(300);
        assertEquals(Arrays.asList("One."), google.said());
        busy.countDown();
        settle();
        assertEquals(0, open);
    }

    /** Stop just while the reading begins. */
    @Test public void closeDuringOpenAsksForNothing() throws Exception {
        ClipVoice[] v = new ClipVoice[1];
        opening = () -> {
            main.execute(() -> { try { Thread.sleep(300); } catch (InterruptedException e) { } });
            v[0].close();
        };
        v[0] = voice();
        int before = google.dialed();
        v[0].open("en", (code, name, max) -> log.add("opened"));
        Thread.sleep(50);
        settle();
        assertEquals(before, google.dialed());
        assertFalse(log.contains("opened"));
        assertEquals(0, open);
    }

    @Test public void everyClipHasOneEnd() throws Exception {
        twice = true;
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        for (int i = 0; i < 3; i++) v.say("" + i, TEXT.get(i), 0, "");
        until("done 2");
        settle();
        assertEquals(Arrays.asList("open en-US-Wavenet-A 1200", "start 0", "done 0", "start 1", "done 1", "start 2", "done 2"), log);
        v.close();
    }

    /** It says nothing about the file, so the clip that was paid for stays, and the next Play has it. */
    @Test public void aPlayerThatThrowsLeavesTheClip() throws Exception {
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        throwing = true;
        sayAll(v);
        until("fallback 0 player");
        settle();
        assertEquals(0, open);
        throwing = false;
        log.clear();
        ready("open en-US-Wavenet-A 1200").say("0", "One.", 0, "");
        until("done 0");
        assertEquals(1, java.util.Collections.frequency(google.said(), "One."));
    }

    /** Both folders have the same class, and only the one of the release may play. */
    @Test public void debugBuildsCannotPlay() throws Exception {
        String sound = "MediaPlayer|AudioTrack|SoundPool|AsyncPlayer|Ringtone|ToneGenerator|AAudio|OpenSL", path = "/java/io/github/abe238/reader/ClipPlayer.java";
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(sound);
        assertFalse(p.matcher(new String(Files.readAllBytes(new File("src/debug" + path).toPath()), "UTF-8")).find());
        assertTrue(p.matcher(new String(Files.readAllBytes(new File("src/release" + path).toPath()), "UTF-8")).find());
        assertFalse(new File("src/main" + path).exists());
        assertFalse(p.matcher(new String(Files.readAllBytes(new File("src/main/java/io/github/abe238/reader/ClipVoice.java").toPath()), "UTF-8")).find());
    }

    /** The key of the only clip that is on the disk after "One." was read. */
    private String keyOf(String text) throws Exception {
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        hold = true;
        v.say("k", text, 0, "");
        until("start k");
        String key = v.at().key;
        v.close();
        settle();
        hold = false;
        log.clear();
        return key;
    }

    @Test public void goesOnInTheMiddleOfTheSameSoundAndNoOther() throws Exception {
        String key = keyOf("One.");
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        v.say("0", "One.", 2000, key);
        v.say("1", "Two.", 2000, key);
        v.say("2", "One.", 100, key);
        until("done 2");
        assertEquals("a little earlier, and from the first letter in another sound or right at the start",
            Arrays.asList("open en-US-Wavenet-A 1200", "start 0 at 1700", "done 0", "start 1", "done 1", "start 2", "done 2"), log);
        v.close();
    }

    @Test public void aSoundOfAnotherLengthGoesOnAtTheSameWord() {
        assertEquals(1700, ClipVoice.begin(2000, 3000, 3000));
        assertEquals("twice as slow", 3700, ClipVoice.begin(2000, 3000, 6000));
        assertEquals("a player that does not know the length", 0, ClipVoice.begin(2000, 3000, -1));
        assertEquals("damaged", 0, ClipVoice.begin(5000, 3000, 3000));
        assertEquals("another sound", 0, ClipVoice.begin(2000, -1, 3000));
        assertEquals("stopped before the file was whole", 1700, ClipVoice.begin(2000, 0, 3000));
        assertEquals("the end is still heard", 2700, ClipVoice.begin(3000, 3000, 3000));
    }

    @Test public void tellsWhereTheSoundIs() throws Exception {
        ClipVoice v = ready("open en-US-Wavenet-A 1200");
        assertNull("nothing yet", v.at());
        hold = true;
        v.say("0", "One.", 0, "");
        until("start 0");
        assertEquals("0 1234", v.at().id + " " + v.at().ms);
        assertTrue(v.at().key, v.at().key.matches("[0-9a-f]{64}\\.3000"));
        main.submit(waiting::done).get();
        position = -1;
        assertEquals("between two pieces it is the end of the last one", "0 3000", v.at().id + " " + v.at().ms);
        v.say("1", "Two.", 0, "");
        until("start 1");
        assertNull("a player that does not know", v.at());
        v.close();
    }

    @Test public void aSpeechAppThatNeverFinishesAFileIsNotWaitedForForever() throws Exception {
        List<String> told = new ArrayList<>();
        ClipVoice.Source slow = new ClipVoice.Source() {
            @Override public void open(String lang, Speaker.Opened done) { done.result("", "v", 100); }
            @Override public void clip(String text, io.github.abe238.reader.net.Cloud.Clip to) { }
            @Override public void broken(File clip) { }
            @Override public void end() { told.add("end"); }
            @Override public boolean spare() { return false; }
            @Override public ClipVoice.Early early(String text) { return null; }
        };
        List<Runnable> after = new ArrayList<>();
        Speaker.Events e = new Speaker.Events() {
            @Override public void started(String id, long ms) { }
            @Override public void done(String id) { }
            @Override public void failed(String id) { }
            @Override public void interrupted(String reason) { }
            @Override public void fallback(String id, String code) { told.add(id + " " + code); }
        };
        ClipVoice v = new ClipVoice(slow, ClipVoice.NONE, new ClipVoice.Player() {
            @Override public void hush() { }
            @Override public void play(File clip, long ms, long of, ClipVoice.Heard h) { }
            @Override public void stream(ClipVoice.Early clip, long ms, long of, ClipVoice.Heard h) { }
            @Override public long at() { return -1; }
            @Override public void close() { }
        }, e, new ClipVoice.Main() {
            @Override public void execute(Runnable r) { r.run(); }
            @Override public void after(long ms, Runnable r) { assertEquals(ClipVoice.SLOW, ms); after.add(r); }
        });
        v.say("0", "One.", 0, "");
        v.say("1", "Two.", 0, "");
        assertEquals("one clock for the piece that is next", 1, after.size());
        after.get(0).run();
        assertEquals(Arrays.asList("end", "0 file"), told);
    }

    /** The first piece is heard while its file grows, and the end of the file changes nothing in that. */
    @Test public void theFirstWordDoesNotWaitForTheLast() throws Exception {
        ClipVoice.Early e = new ClipVoice.Early("abc", new File("x"), 1000, 1);
        List<io.github.abe238.reader.net.Cloud.Clip> asked = new ArrayList<>();
        ClipVoice.Source source = new ClipVoice.Source() {
            @Override public void open(String lang, Speaker.Opened done) { done.result("", "v", 100); }
            @Override public void clip(String text, io.github.abe238.reader.net.Cloud.Clip to) { asked.add(to); }
            @Override public ClipVoice.Early early(String text) { return text.equals("One.") ? e : null; }
            @Override public void broken(File clip) { }
            @Override public void end() { }
            @Override public boolean spare() { return false; }
        };
        ClipVoice.Heard[] h = new ClipVoice.Heard[1];
        List<String> told = new ArrayList<>();
        Speaker.Events events = new Speaker.Events() {
            @Override public void started(String id, long ms) { told.add("start " + id + " at " + ms); }
            @Override public void done(String id) { told.add("done " + id); }
            @Override public void failed(String id) { }
            @Override public void interrupted(String reason) { }
            @Override public void fallback(String id, String code) { told.add(id + " " + code); }
        };
        ClipVoice v = new ClipVoice(source, ClipVoice.NONE, new ClipVoice.Player() {
            @Override public void hush() { }
            @Override public void play(File clip, long ms, long of, ClipVoice.Heard x) { told.add("play " + clip.getName()); }
            @Override public void stream(ClipVoice.Early clip, long ms, long of, ClipVoice.Heard x) { told.add("stream " + clip.name + " " + ms + " " + of); h[0] = x; }
            @Override public long at() { return 400; }
            @Override public void close() { }
        }, events, new ClipVoice.Main() {
            @Override public void execute(Runnable r) { r.run(); }
            @Override public void after(long ms, Runnable r) { }
        });
        v.say("0", "One.", 700, "abc.0");
        v.say("1", "Two.", 0, "");
        h[0].started(0, 400);
        assertEquals("the length is not known yet", "abc.0", v.at().key);
        e.size = 44 + 2 * 5000;
        asked.get(0).answer("", new File("abc.wav"));
        assertEquals("0 400 abc.5000", v.at().id + " " + v.at().ms + " " + v.at().key);
        h[0].done();
        assertEquals(5000, v.at().ms);
        asked.get(1).answer("", new File("def.wav"));
        assertEquals(Arrays.asList("stream abc 700 0", "start 0 at 400", "done 0", "play def.wav"), told);
    }

    @Test public void aPlaceInAGrowingFileIsAWholeSample() {
        ClipVoice.Early e = new ClipVoice.Early("abc", new File("x"), 22050, 2);
        assertEquals(44, e.byteAt(0));
        for (long ms = 0; ms < 3000; ms += 7) assertEquals(0, (e.byteAt(ms) - 44) % 4);
        assertEquals(44 + 22050 * 4, e.byteAt(1000));
    }
}
