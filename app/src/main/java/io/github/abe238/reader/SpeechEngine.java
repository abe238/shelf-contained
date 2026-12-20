package io.github.abe238.reader;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Speaker.Engine on Android's TextToSpeech, with the voice that is installed. Only this class and DeviceVoice know Android's speech classes.
 * Only voices that work without a connection are used, so the text of the book never goes to a server through the speech app.
 *
 * This class cannot make a sound. What becomes of a piece is up to DeviceVoice, and there are two of them: the one in src/release speaks,
 * the one in src/debug writes files and plays nothing. A build holds only its own, so a debug app has no code that could play.
 * Every method may be called from any thread. The work itself runs on the main thread, in order.
 */
abstract class SpeechEngine implements Speaker.Engine {
    final Context context;
    final Speaker.Events events;
    final Handler main = new Handler(Looper.getMainLooper());
    volatile boolean closed;

    // Main thread only from here on.
    TextToSpeech tts;
    private final SoundGuard guard;
    private String voice;  // The name of the voice that was chosen.

    SpeechEngine(Context context, Speaker.Events events) {
        this.context = context.getApplicationContext();
        this.events = events;
        guard = new SoundGuard(this.context, events);
    }

    /** Hands one piece to tts, behind the ones before it, and gives back what tts answers. */
    abstract int utter(String id, String text);

    /** tts began or finished a piece. Its own thread. */
    void began(String id) { events.started(id); }
    void finished(String id) { events.done(id); }

    /** After the end: what utter() left behind. */
    void clean() { }

    final void onMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run(); else main.post(r);
    }

    // ---- start

    @Override public void open(String lang, Speaker.Opened done) {
        onMain(() -> {
            if (closed) return;
            guard.watch();  // Before anything else: an engine can take ten seconds to start, and the headphones can go in that time.
            if (context.getPackageManager().queryIntentServices(new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0).isEmpty()) {
                done.result("no_engine", "", 0);
                return;
            }
            try { tts = new TextToSpeech(context, status -> onMain(() -> ready(status, lang, done))); }
            catch (RuntimeException x) { done.result("no_engine", "", 0); }
        });
    }

    private void ready(int status, String lang, Speaker.Opened done) {
        if (closed) return;
        if (status != TextToSpeech.SUCCESS) { done.result("no_engine", "", 0); return; }
        try {
            List<Speaker.Voice> list = new ArrayList<>();
            Map<String, Voice> real = new HashMap<>();
            Set<Voice> all = tts.getVoices();  // May be null, or throw, for an engine that does not tell.
            if (all != null) for (Voice v : all) {
                Locale l = v.getLocale();
                list.add(new Speaker.Voice(v.getName(), l == null ? "" : l.getLanguage(), l == null ? "" : l.getCountry(), network(v), missing(v)));
                real.put(v.getName(), v);
            }
            Speaker.Pick p = Speaker.pick(list, lang, preferred(), Locale.getDefault());
            if (!p.code.isEmpty()) { done.result(p.code, "", 0); return; }
            voice = p.name;
            if (tts.setVoice(real.get(voice)) != TextToSpeech.SUCCESS || !holds()) { done.result("no_voice", "", 0); return; }
            tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            tts.setOnUtteranceProgressListener(new Progress());
            if (!guard.take()) { done.result("engine", "", 0); return; }
            done.result("", voice, TextToSpeech.getMaxSpeechInputLength());
        } catch (RuntimeException x) {
            MainActivity.log("speech", x);
            done.result("engine", "", 0);
        }
    }

    /** The voice the person chose in the settings of Android, or null. */
    private String preferred() {
        try { Voice v = tts.getDefaultVoice(); return v == null ? null : v.getName(); }
        catch (RuntimeException x) { return null; }
    }

    @SuppressWarnings("deprecation")  // Old engines still say it this way, and only this way.
    private static boolean network(Voice v) { return v.isNetworkConnectionRequired() || has(v, TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS); }
    private static boolean missing(Voice v) { return has(v, TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED); }
    private static boolean has(Voice v, String feature) { return v.getFeatures() != null && v.getFeatures().contains(feature); }

    /** Whether tts still has the voice that was chosen, and it still works here alone. The engine is another app: it can be updated, or lose a voice, between two pieces. */
    private boolean holds() {
        Voice v = tts.getVoice();
        return v != null && v.getName().equals(voice) && !network(v) && !missing(v);
    }

    // ---- saying

    @Override public void say(String id, String text) {
        onMain(() -> {
            if (closed || tts == null) return;
            boolean ok = false;
            try { ok = holds() && utter(id, text) == TextToSpeech.SUCCESS; } catch (RuntimeException x) { MainActivity.log("speech", x); }
            if (!ok) events.failed(id);
        });
    }

    /** Answers of the engine come on its own thread. */
    final class Progress extends UtteranceProgressListener {
        @Override public void onStart(String id) { if (!closed) began(id); }
        @Override public void onDone(String id) { if (!closed) finished(id); }
        @Override @SuppressWarnings("deprecation") public void onError(String id) { if (!closed) events.failed(id); }
        @Override public void onError(String id, int code) { if (!closed) events.failed(id); }
        @Override public void onStop(String id, boolean interrupted) { if (!closed) events.failed(id); }  // Not by us, or closed would be true. Nothing else would tell, and the reading would hang.
    }

    // ---- end

    /** Only posts the work, so a slow engine holds up nobody who has a lock. */
    @Override public void close() {
        closed = true;
        main.post(this::release);
    }

    void release() {
        if (tts != null) {
            try { tts.stop(); } catch (RuntimeException ignored) { }
            try { tts.shutdown(); } catch (RuntimeException ignored) { }
            tts = null;
        }
        guard.close();
        clean();
    }
}
