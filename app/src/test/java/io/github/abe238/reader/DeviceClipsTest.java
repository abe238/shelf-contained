package io.github.abe238.reader;

import static org.junit.Assert.*;

import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** The sound files of the device's voice, against a speech engine that writes what the test says. Nothing here can make a sound. */
public class DeviceClipsTest {
    @Rule public final TemporaryFolder cache = new TemporaryFolder();

    private final List<String> heard = new ArrayList<>(), made = new ArrayList<>();
    private final Speaker.Events events = new Speaker.Events() {
        @Override public void started(String id, long ms) { throw new AssertionError("only the player starts"); }
        @Override public void done(String id) { throw new AssertionError("only the player ends"); }
        @Override public void failed(String id) { throw new AssertionError("a file that is missing is told as an answer"); }
        @Override public void interrupted(String reason) { heard.add(reason); }
        @Override public void fallback(String id, String code) { throw new AssertionError(); }
    };
    private byte[] head = new byte[44];
    private int size = 100;  // Of the next file.
    private Runnable limit;
    private boolean later;  // The engine does not finish by itself.
    private final List<String> ids = new ArrayList<>();

    private DeviceClips clips() {
        DeviceClips c = new DeviceClips(new ContextWrapper(null) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getCacheDir() { return cache.getRoot(); }
            @Override public ContentResolver getContentResolver() { return null; }
            @Override public PackageManager getPackageManager() { return null; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) { return memory; }
        }, events) {
            @Override void after(long ms, Runnable r) { limit = r; }
        };
        c.voice = "v";
        c.tts = new TextToSpeech(null, null) {
            @Override public Voice getVoice() {
                return new Voice("v", Locale.US, 300, 300, false, null) { @Override public String getName() { return "v"; } };
            }
            @Override public int synthesizeToFile(CharSequence text, Bundle b, File f, String id) {
                made.add(text.toString());
                ids.add(id);
                try { Files.write(f.toPath(), java.util.Arrays.copyOf(java.util.Arrays.copyOf(head, 44), size)); } catch (IOException e) { return ERROR; }
                if (!later) c().new Progress().onDone(id);
                return SUCCESS;
            }
            private DeviceClips c() { return now; }
        };
        return now = c;
    }

    private DeviceClips now;
    private int stored;
    /** Remembers that something was stored, and nothing else. */
    private final SharedPreferences memory = (SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { SharedPreferences.class }, (x, m, a) -> m.getName().equals("edit")
        ? java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { SharedPreferences.Editor.class }, (e, n, b) -> { if (n.getName().equals("apply")) { stored++; return null; } return e; }) : a[1]);

    private static byte[] wav(int rate, int channels, int bits) {
        return java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).put("RIFF".getBytes()).putInt(0).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) channels)
            .putInt(rate).putInt(0).putShort((short) 0).putShort((short) bits).put("data".getBytes()).putInt(0).array();
    }

    @Test public void theFormOfAVoiceIsKnownAfterItsFirstFile() {
        DeviceClips c = clips();
        head = wav(22050, 1, 16);
        size = 44 + 22050 * 2 * 3;
        later = true;
        c.learnForm(() -> heard.add("open"));
        assertEquals("the voice is not open before that", 0, heard.size());
        c.new Progress().onDone(ids.get(0));
        assertEquals(Arrays.asList("open"), heard);
        assertEquals("that file does not stay", 0, files().length);
        assertEquals("and what it said is remembered", 1, stored);
        ask(c, "One.");
        ClipVoice.Early e = c.early("One.");
        assertEquals("the first piece can begin before it is whole", "22050 1 -1 0", e.rate + " " + e.channels + " " + e.size + " " + e.length());
        c.new Progress().onDone(ids.get(1));
        assertEquals("whole, and under its own name", "3000 true false", e.length() + " " + e.file.isFile() + " " + e.failed);
        assertEquals("a whole one is read the same way", "3000 22050 1", c.early("One.").length() + " " + c.early("One.").rate + " " + c.early("One.").channels);
        assertNull("not asked for", c.early("Three."));
        ask(c, "Three.");
        e = c.early("Three.");
        assertSame("one for a piece", e, c.early("Three."));
        assertEquals(22050, e.rate);
        c.new Progress().onError(ids.get(2), -1);
        assertTrue(e.failed);
        head = wav(16000, 1, 16);
        ask(c, "Four.");
        e = c.early("Four.");
        c.new Progress().onDone(ids.get(3));
        assertTrue("another form than it was played in", e.failed);
        assertEquals("the file itself is right", 16000, c.early("Four.").rate);
    }

    @Test public void aFormThatThisAppDoesNotReadIsLeftToThePlayerOfAndroid() {
        DeviceClips c = clips();
        head = wav(22050, 1, 8);
        later = true;
        c.learnForm(() -> heard.add("open"));
        c.new Progress().onDone(ids.get(0));
        assertEquals(Arrays.asList("open"), heard);
        ask(c, "One.");
        assertNull("the whole file is waited for", c.early("One."));
        c.new Progress().onDone(ids.get(1));
        assertNull(c.early("One."));
        ask(c, "Two.");
        assertNull(c.early("Two."));
        assertEquals("told once", 1, stored);
    }

    @Test public void aVoiceThatFailsAtTheShortestFileOpensAllTheSame() {
        DeviceClips c = clips();
        later = true;
        c.learnForm(() -> heard.add("open"));
        c.new Progress().onError(ids.get(0), -1);
        assertEquals(Arrays.asList("open"), heard);
        ask(c, "One.");
        assertNull(c.early("One."));
        assertEquals(0, stored);
    }

    @Test public void aVoiceThatSaysNothingAboutTheShortestFileOpensAfterAWhile() {
        DeviceClips c = clips();
        later = true;
        c.learnForm(() -> heard.add("open"));
        limit.run();
        assertEquals(Arrays.asList("open"), heard);
        head = wav(22050, 1, 16);
        ask(c, "One.");
        c.new Progress().onDone(ids.get(1));
        ask(c, "Two.");
        assertEquals("the first sentence told the form, and the one that hangs is in nobody's way", 22050, c.early("Two.").rate);
        c.new Progress().onDone(ids.get(0));
        assertEquals("once", Arrays.asList("open", ":100"), heard);
        heard.clear();
        heard.add("open");
        c = clips();
        c.learnForm(() -> heard.add("again"));
        c.end();
        limit.run();
        assertEquals("not after the end", Arrays.asList("open"), heard);
    }

    private void ask(DeviceClips c, String text) { c.clip(text, (code, f) -> heard.add(code + ":" + (f == null ? "none" : f.length() + (f.getName().equals(DeviceClips.key(c.manner(), text) + ".wav") ? "" : " " + f.getName())))); }

    private String[] files() { return new File(cache.getRoot(), "read-aloud").list(); }

    @Before public void order() { heard.clear(); }

    @Test public void aTextIsMadeOnceWhileItsFileIsKept() {
        DeviceClips c = clips();
        ask(c, "One.");
        ask(c, "One.");
        assertEquals(Arrays.asList(":100", ":100"), heard);
        assertEquals(Arrays.asList("One."), made);
        c.end();
        ask(clips(), "One.");
        assertEquals("the next reading still has it", Arrays.asList("One."), made);
    }

    @Test public void onlyAFewFilesStay() {
        DeviceClips c = clips();
        for (int i = 0; i < 20; i++) ask(c, "Piece " + i);
        assertEquals(DeviceClips.KEEP, files().length);
        ask(c, "Piece 19");
        ask(c, "Piece 17");
        assertEquals("the newest", 20, made.size());
    }

    @Test public void aFileWithoutSoundIsAFault() {
        DeviceClips c = clips();
        size = 44;
        ask(c, "One.");
        size = 0;
        ask(c, "Two.");
        assertEquals(Arrays.asList("file:none", "file:none"), heard);
        assertEquals("neither is kept", 0, files().length);
    }

    @Test public void aPieceTheEngineDropsIsAnAnswerAndNoEnd() {
        DeviceClips c = clips();
        later = true;
        ask(c, "One.");
        ask(c, "Two.");
        c.new Progress().onError(ids.get(0), -1);
        c.new Progress().onDone(ids.get(1));
        assertEquals(Arrays.asList("file:none", ":100"), heard);
    }

    @Test public void anEngineThatDiedLosesEverythingThatWaits() {
        DeviceClips c = clips();
        later = true;
        ask(c, "One.");
        ask(c, "Two.");
        c.look();
        c.look();
        assertEquals("in the order of the pieces", Arrays.asList("file:none", "file:none"), heard);
    }

    @Test public void theEndAnswersNothingAndLeavesNoHalfFile() {
        DeviceClips c = clips();
        ask(c, "One.");
        later = true;
        ask(c, "Two.");
        c.end();
        c.new Progress().onDone(ids.get(1));
        ask(c, "Three.");
        assertEquals(Arrays.asList(":100"), heard);
        assertEquals("the finished one stays", 1, files().length);
    }

    @Test public void theKeyIsOfTheTextAndTheManner() {
        String k = DeviceClips.key("voice a", "One.");
        assertTrue(k.matches("[0-9a-f]{32}"));
        assertEquals(k, DeviceClips.key("voice a", "One."));
        assertNotEquals(k, DeviceClips.key("voice b", "One."));
        assertNotEquals(k, DeviceClips.key("voice a", "Two."));
    }
}
