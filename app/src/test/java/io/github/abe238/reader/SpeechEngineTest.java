package io.github.abe238.reader;

import static org.junit.Assert.*;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What the speech engine of Android and other apps can do to a reading. The Android classes here are the empty ones for tests: every method
 * does nothing and answers null, 0 or false, and work for the main thread runs at once. So this shows our side only, and no engine runs.
 */
public class SpeechEngineTest {
    private final List<String> heard = new ArrayList<>();
    private final List<BroadcastReceiver> receivers = new ArrayList<>();
    private int atStart = -1, asked;

    private final Speaker.Events events = new Speaker.Events() {
        @Override public void started(String id, long ms) { heard.add("start " + id); }
        @Override public void done(String id) { heard.add("done " + id); }
        @Override public void failed(String id) { heard.add("err " + id); }
        @Override public void interrupted(String reason) { heard.add(reason); }
        @Override public void fallback(String id, String code) { throw new AssertionError("only the Google voice does this"); }
    };

    private final class Device extends ContextWrapper {
        Device() { super(null); }
        @Override public Context getApplicationContext() { return this; }
        @Override public File getCacheDir() { return new File("does-not-exist"); }
        @Override public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) { receivers.add(r); return null; }
        @Override public void unregisterReceiver(BroadcastReceiver r) { receivers.remove(r); }
        @Override public Object getSystemService(String name) { asked++; throw new Stop(); }
        /** The first thing open() asks about speech. The test goes no further. */
        @Override public PackageManager getPackageManager() { atStart = receivers.size(); throw new Stop(); }
    }

    private static final class Stop extends RuntimeException { }

    private final class Engine extends SpeechEngine {
        Engine() { super(new Device(), SpeechEngineTest.this.events); }
        Runnable meanwhile = () -> { };  // What another thread does while the engine answers.
        @Override boolean holds() { meanwhile.run(); return true; }
        @Override int utter(String id, String text) { throw new AssertionError("nothing is said here"); }
    }

    private Engine opened() {
        Engine e = new Engine();
        try { e.open("en", (code, voice, limit) -> { }); fail(); } catch (Stop here) { }
        return e;
    }

    @Test public void headphonesThatGoWhileTheEngineStartsEndTheReading() {
        Engine e = opened();
        assertEquals("the app listens before it asks for an engine", 1, atStart);
        receivers.get(0).onReceive(null, null);
        assertEquals(Collections.singletonList("noisy"), heard);
        e.release();
        assertTrue("and lets go", receivers.isEmpty());
    }

    @Test public void anEngineThatWasClosedFirstOpensNothing() {
        Engine e = new Engine();
        e.close();
        e.open("en", (code, voice, limit) -> fail());
        assertTrue(receivers.isEmpty());
    }

    @Test public void aStopWhileTheVoiceIsCheckedSaysNothing() {
        Engine e = new Engine();
        e.tts = new TextToSpeech(null, null);
        e.meanwhile = e::close;
        e.say("1:0", "Not a word.", 0, "");
        assertTrue("and is no fault", heard.isEmpty());
    }

    @Test public void aStopWhileTheVoiceIsChosenNeverTakesTheSound() {
        Engine e = new Engine();
        e.tts = new TextToSpeech(null, null) {
            @Override public Set<Voice> getVoices() { return Collections.singleton(new Voice("v", Locale.US, 300, 300, false, null) {
                @Override public String getName() { return "v"; }
                @Override public Locale getLocale() { return Locale.US; }
            }); }
        };
        List<String> codes = new ArrayList<>();
        e.ready(TextToSpeech.SUCCESS, "en", (code, voice, limit) -> codes.add(code));
        assertEquals("the test gets as far as the sound", 1, asked);
        e.meanwhile = () -> e.closed = true;  // Another thread. Its release() waits for the main thread.
        e.ready(TextToSpeech.SUCCESS, "en", (code, voice, limit) -> codes.add(code));
        assertEquals("not asked again", 1, asked);
        assertEquals("and nobody is told", Collections.singletonList("engine"), codes);
    }

    private static Voice voice(String name, boolean network) {
        return new Voice(name, Locale.US, 300, 300, network, null) {
            @Override public String getName() { return name; }
            @Override public Locale getLocale() { return Locale.US; }
            @Override public boolean isNetworkConnectionRequired() { return network; }
            @Override public int hashCode() { return network ? 2 : 1; }
            @Override public boolean equals(Object o) { return this == o; }
        };
    }

    @Test public void aVoiceWithoutANameAndAnOnlineOneOfTheSameNameAreNotUsed() {
        Voice good = voice("v", false), online = voice("v", true);
        List<Voice> set = new ArrayList<>();
        for (List<Voice> order : Arrays.asList(Arrays.asList(voice(null, false), good, online), Arrays.asList(online, good, voice(null, false)))) {
            Engine e = new Engine();
            e.tts = new TextToSpeech(null, null) {
                @Override public Set<Voice> getVoices() { return new LinkedHashSet<>(order); }
                @Override public int setVoice(Voice v) { set.add(v); return SUCCESS; }
            };
            e.ready(TextToSpeech.SUCCESS, "en", (code, voice, limit) -> { });
        }
        assertEquals(Arrays.asList(good, good), set);
    }

    @Test public void aStopOnTheMainThreadLetsGoAtOnce() {
        Engine e = opened();
        e.close();
        assertTrue(receivers.isEmpty());
        e.close();
    }

    @Test public void everyLossOfTheSoundEndsTheReading() {
        SoundGuard g = new SoundGuard(new Device(), events);
        g.focus(AudioManager.AUDIOFOCUS_GAIN);
        assertTrue(heard.isEmpty());
        g.focus(AudioManager.AUDIOFOCUS_LOSS);
        g.focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        g.focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK);
        assertEquals(Arrays.asList("focus", "focus", "focus"), heard);
        g.close();
        g.focus(AudioManager.AUDIOFOCUS_LOSS);
        assertEquals("not after the end", 3, heard.size());
    }

    @Test public void aPieceTheEngineDropsCountsAsFailed() {
        Engine e = new Engine();
        SpeechEngine.Progress p = e.new Progress();
        p.onStart("1:0");
        p.onDone("1:0");
        p.onStop("1:1", true);
        p.onError("1:2", -1);
        assertEquals(Arrays.asList("start 1:0", "done 1:0", "err 1:1", "err 1:2"), heard);
        e.close();
        p.onStop("1:3", true);
        p.onStart("1:3");
        assertEquals("our own stop is no failure", 4, heard.size());
    }

    private static void times(int n, Runnable r) { for (int i = 0; i < n; i++) r.run(); }

    @Test public void anEngineThatDiedMidPieceEndsTheReadingAtTheSecondSilentLook() {
        SpeechEngine.Watch w = new SpeechEngine.Watch();
        w.gave("1:0");
        w.gave("1:1");
        assertNull(w.look(true));
        assertNull("one silent look can fall between two pieces", w.look(false));
        assertEquals("the newest, because the page knows that one", "1:1", w.look(false));
        assertFalse("told once", w.waiting());
        assertNull(w.look(false));
    }

    @Test public void aSignOfLifeBetweenTwoLooksStartsTheCountAgain() {
        SpeechEngine.Watch w = new SpeechEngine.Watch();
        w.gave("1:0");
        w.look(false);
        w.gave("1:1");
        assertNull("a piece was just queued", w.look(false));
        w.over("1:0");
        assertNull("a piece just ended", w.look(false));
        w.began();
        assertNull("a piece just began", w.look(false));
        assertNull("it speaks", w.look(true));
        assertNull(w.look(false));
        assertEquals("1:1", w.look(false));
    }

    @Test public void aPauseWithNothingToSayIsNoFault() {
        SpeechEngine.Watch w = new SpeechEngine.Watch();
        w.gave("1:0");
        w.over("1:0");
        assertFalse(w.waiting());
        times(1000, () -> assertNull(w.look(false)));
    }

    @Test public void aPieceThatWasDroppedInAnEarlierChapterDoesNotHideTheFault() {
        SpeechEngine.Watch w = new SpeechEngine.Watch();
        w.gave("1:0");
        w.gave("1:1");
        w.over("1:1");
        w.gave("3:0");
        w.look(false);
        assertEquals("the page does not listen to 1:0 any more", "3:0", w.look(false));
    }

    @Test public void aSlowPieceMayTakeTenMinutesButNotForever() {
        SpeechEngine.Watch w = new SpeechEngine.Watch();
        w.gave("1:0");
        w.began();
        times((int) (10 * 60_000 / SpeechEngine.LOOK_MS), () -> assertNull(w.look(true)));
        String gone = null;
        for (int i = 0; i < 10 * 60_000 / SpeechEngine.LOOK_MS && gone == null; i++) gone = w.look(true);
        assertEquals("1:0", gone);
    }

    @Test public void theWatchHearsWhatTheEngineReports() {
        Engine e = new Engine();
        SpeechEngine.Progress p = e.new Progress();
        e.watch.gave("1:0");
        e.watch.gave("1:1");
        p.onStart("1:0");
        p.onDone("1:0");
        e.look();
        e.look();  // No engine is there, so nothing speaks.
        e.look();
        assertEquals(Arrays.asList("start 1:0", "done 1:0", "err 1:1"), heard);
    }

    @Test public void aClosedEngineIsNoLongerWatched() {
        Engine e = new Engine();
        e.watch.gave("1:0");
        e.close();
        e.look();
        e.look();
        assertTrue(heard.isEmpty());
    }
}
