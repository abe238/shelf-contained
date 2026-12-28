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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Speaker.Engine on Android's TextToSpeech, with the voice that is installed. Only this class and DeviceVoice know Android's speech classes.
 * Only voices that work without a connection are used, going by what the speech app says of them. It is another app, so what it does with the text is out of our hands.
 *
 * This class cannot make a sound. What becomes of a piece is up to two others: DeviceClips has it written into a file, which ClipVoice then plays,
 * and DeviceVoice lets Android speak it. DeviceVoice and ClipPlayer have a silent twin in src/debug, and a build holds only its own, so a debug app has no code that could play.
 * Every method may be called from any thread. The work itself runs on the main thread, in order.
 */
abstract class SpeechEngine implements Speaker.Engine {
    static final long LOOK_MS = 3000;
    private static final long START_MS = 90_000;  // Real devices took up to 13 seconds.

    final Context context;
    final Speaker.Events events;
    final Handler main = new Handler(Looper.getMainLooper());
    final Watch watch = new Watch();
    private final Runnable look = this::look;
    volatile boolean closed;

    // Main thread only from here on.
    TextToSpeech tts;
    private final SoundGuard guard;
    String voice;  // The name of the voice that was chosen.
    private Runnable late;  // Waits for an engine that never finishes starting.

    SpeechEngine(Context context, Speaker.Events events) {
        this.context = context.getApplicationContext();
        this.events = events;
        guard = new SoundGuard(this.context, events);
    }

    /** Hands one piece to tts, behind the ones before it, and gives back what tts answers. */
    abstract int utter(String id, String text);

    /** tts began or finished a piece. Its own thread. */
    void began(String id) { events.started(id, 0); }
    void finished(String id) { events.done(id); }
    /** tts could not do a piece, or has died. */
    void lost(String id) { events.failed(id); }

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
            late = () -> { if (!closed) done.result("engine", "", 0); };
            main.postDelayed(late, START_MS);
            try { tts = new TextToSpeech(context, status -> onMain(() -> ready(status, lang, done))); }
            catch (RuntimeException x) { done.result("no_engine", "", 0); }
            if (closed) release();  // It can fail before the constructor is back, and then tts was still empty.
        });
    }

    void ready(int status, String lang, Speaker.Opened done) {
        if (closed) return;
        main.removeCallbacks(late);
        if (status != TextToSpeech.SUCCESS) { done.result("no_engine", "", 0); return; }
        try {
            List<Speaker.Voice> list = new ArrayList<>();
            Map<String, Voice> real = new HashMap<>();
            Set<Voice> all = tts.getVoices();  // May be null, or throw, for an engine that does not tell.
            if (all != null) for (Voice v : all) {
                if (v.getName() == null) continue;
                Locale l = v.getLocale();
                list.add(new Speaker.Voice(v.getName(), l == null ? "" : l.getLanguage(), l == null ? "" : l.getCountry(), network(v), missing(v)));
                if (!network(v) && !missing(v)) real.put(v.getName(), v);  // An online voice can have the same name.
            }
            Speaker.Pick p = Speaker.pick(list, lang, preferred(), Locale.getDefault());
            if (!p.code.isEmpty()) { done.result(p.code, "", 0); return; }
            voice = p.name;
            if (tts.setVoice(real.get(voice)) != TextToSpeech.SUCCESS || !holds()) { done.result("no_voice", "", 0); return; }
            AudioAttributes.Builder media = new AudioAttributes.Builder();
            media.setUsage(AudioAttributes.USAGE_MEDIA);
            media.setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
            tts.setAudioAttributes(media.build());
            tts.setOnUtteranceProgressListener(new Progress());
            if (closed) return;  // The voices can take seconds, and the stop comes from another thread.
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
    boolean holds() {
        Voice v = tts.getVoice();
        return v != null && v.getName().equals(voice) && !network(v) && !missing(v);
    }

    // ---- saying

    /** Android does not say where it is in a sentence. */
    @Override public Speaker.Mark at() { return null; }

    @Override public void say(String id, String text, long ms, String key) {
        onMain(() -> {
            if (closed || tts == null) return;
            boolean ok = false;
            watch.gave(id);  // First, because the answer can come before utter() is back.
            main.removeCallbacks(look);
            main.postDelayed(look, LOOK_MS);
            try {
                ok = holds();
                if (closed) return;  // Stopped while the engine answered.
                ok = ok && utter(id, text) == TextToSpeech.SUCCESS;
            } catch (RuntimeException x) { MainActivity.log("speech", x); }
            if (!ok) failed(id);
        });
    }

    private void failed(String id) {
        watch.over(id);
        lost(id);
    }

    /** Android tells nobody when the speech app dies in the middle of a piece, so somebody has to look. Main thread, every LOOK_MS while a piece is out. */
    void look() {
        if (closed || !watch.waiting()) return;
        boolean speaking = false;
        try { speaking = tts != null && tts.isSpeaking(); } catch (RuntimeException x) { MainActivity.log("speech", x); }
        String gone = watch.look(speaking);
        if (gone != null) lost(gone); else main.postDelayed(look, LOOK_MS);
    }

    /** The pieces tts has and did not report as over, and whether it still works on them. It counts looks, not time, so a device that sleeps proves nothing. */
    static final class Watch {
        private static final int SILENT = 2;  // One silent look can fall between two pieces.
        private static final int STUCK = (int) (15 * 60_000 / LOOK_MS);  // The longest piece at the slowest speed of Android takes a few minutes.
        private final Set<String> out = new LinkedHashSet<>();
        private int silent, looks;  // Since the last sign of life.

        synchronized void gave(String id) { out.add(id); began(); }
        synchronized void over(String id) { out.remove(id); began(); }
        synchronized void began() { silent = looks = 0; }
        synchronized boolean waiting() { return !out.isEmpty(); }

        /** The piece that was lost, once, or null while all may be well. */
        synchronized String look(boolean speaking) {
            if (out.isEmpty()) return null;
            silent = speaking ? 0 : silent + 1;
            if (silent < SILENT && ++looks < STUCK) return null;
            String last = null;
            for (String id : out) last = id;  // The newest: an older one may be of a chapter that the page is done with.
            out.clear();
            return last;
        }
    }

    /** Answers of the engine come on its own thread. */
    final class Progress extends UtteranceProgressListener {
        @Override public void onStart(String id) { if (!closed) { watch.began(); SpeechEngine.this.began(id); } }
        @Override public void onDone(String id) { if (!closed) { watch.over(id); finished(id); } }
        @Override @SuppressWarnings("deprecation") public void onError(String id) { if (!closed) failed(id); }
        @Override public void onError(String id, int code) { if (!closed) failed(id); }
        @Override public void onStop(String id, boolean interrupted) { if (!closed) failed(id); }  // Not by us, or closed would be true. Nothing else would tell, and the reading would hang.
    }

    // ---- end

    /** Lets go at once on the main thread. From any other thread it only posts the work, so a slow engine holds up nobody. */
    @Override public void close() {
        closed = true;
        onMain(this::release);
    }

    void release() {
        main.removeCallbacks(look);
        if (late != null) main.removeCallbacks(late);
        if (tts != null) {
            try { tts.stop(); } catch (RuntimeException ignored) { }
            try { tts.shutdown(); } catch (RuntimeException ignored) { }
            tts = null;
        }
        guard.close();
        clean();
    }
}
