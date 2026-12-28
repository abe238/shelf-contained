package io.github.abe238.reader;

import static org.junit.Assert.*;

import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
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
    private int size = 100;  // Of the next file.
    private boolean later;  // The engine does not finish by itself.
    private final List<String> ids = new ArrayList<>();

    private DeviceClips clips() {
        DeviceClips c = new DeviceClips(new ContextWrapper(null) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getCacheDir() { return cache.getRoot(); }
            @Override public ContentResolver getContentResolver() { return null; }
            @Override public PackageManager getPackageManager() { return null; }
        }, events);
        c.voice = "v";
        c.tts = new TextToSpeech(null, null) {
            @Override public Voice getVoice() {
                return new Voice("v", Locale.US, 300, 300, false, null) { @Override public String getName() { return "v"; } };
            }
            @Override public int synthesizeToFile(CharSequence text, Bundle b, File f, String id) {
                made.add(text.toString());
                ids.add(id);
                try { Files.write(f.toPath(), new byte[size]); } catch (IOException e) { return ERROR; }
                if (!later) c().new Progress().onDone(id);
                return SUCCESS;
            }
            private DeviceClips c() { return now; }
        };
        return now = c;
    }

    private DeviceClips now;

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

    @Test public void aFileWithoutSoundIsSilenceAndAnEmptyOneAFault() {
        DeviceClips c = clips();
        size = 44;
        ask(c, "One.");
        size = 0;
        ask(c, "Two.");
        assertEquals(Arrays.asList(":none", "file:none"), heard);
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
