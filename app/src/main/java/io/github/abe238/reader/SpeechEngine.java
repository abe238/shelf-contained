package io.github.abe238.reader;

import android.annotation.TargetApi;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Speaker.Engine on Android's TextToSpeech, with the voice that is installed. The only class here that knows Android's speech classes.
 * Only voices that work without a connection are used, so the text of the book never goes to a server through the speech app.
 *
 * Silent mode (debug builds): the pieces are synthesized into files in the cache folder and never played, and a pretend player
 * reports start and done at a tenth of speaking time. There is no other call that makes sound: {@link #sound} is the only place that speaks.
 * Every method may be called from any thread. The work itself runs on the main thread, in order.
 */
final class SpeechEngine implements Speaker.Engine {
    private static final String TAG = "Reader";
    private static final long MS_PER_CHAR = 5;  // Silent mode only. Speech runs at about 50.
    private static final int KEEP_FILES = 3;

    private final Context context;
    private final Speaker.Events events;
    private final boolean silent;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean closed;

    // Main thread only from here on.
    private TextToSpeech tts;
    private AudioManager audio;
    private AudioManager.OnAudioFocusChangeListener loss;
    private Object focusRequest;
    private boolean focused;
    private BroadcastReceiver noisy;
    private File dir;
    private int made;
    private final Map<String, Piece> making = new HashMap<>();  // Silent mode: pieces being synthesized.
    private final ArrayDeque<Piece> toPlay = new ArrayDeque<>();
    private final ArrayDeque<File> kept = new ArrayDeque<>();
    private boolean playing;

    /** Silent mode: a piece of the book that goes to a file and is pretend played. */
    private static final class Piece {
        final String id;
        final int chars;
        final File file;

        Piece(String id, int chars, File file) {
            this.id = id;
            this.chars = chars;
            this.file = file;
        }
    }

    SpeechEngine(Context context, Speaker.Events events, boolean silent) {
        this.context = context.getApplicationContext();
        this.events = events;
        this.silent = silent;
    }

    private void onMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run(); else main.post(r);
    }

    // ---- start

    @Override public void open(String lang, Speaker.Opened done) {
        onMain(() -> {
            if (closed) return;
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
            Map<String, android.speech.tts.Voice> real = new HashMap<>();
            Set<android.speech.tts.Voice> all = tts.getVoices();  // May be null, or throw, for an engine that does not tell.
            if (all != null) for (android.speech.tts.Voice v : all) {
                java.util.Locale l = v.getLocale();
                boolean missing = v.getFeatures() != null && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
                list.add(new Speaker.Voice(v.getName(), l == null ? "" : l.getLanguage(), l == null ? "" : l.getCountry(), v.isNetworkConnectionRequired(), missing));
                real.put(v.getName(), v);
            }
            Speaker.Pick p = Speaker.pick(list, lang);
            if (!p.code.isEmpty()) { done.result(p.code, "", 0); return; }
            // The engine can say yes and keep another voice, so look at the voice it holds now.
            android.speech.tts.Voice use = real.get(p.name), held;
            if (tts.setVoice(use) != TextToSpeech.SUCCESS || (held = tts.getVoice()) == null || held.isNetworkConnectionRequired()) { done.result("no_voice", "", 0); return; }
            tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            tts.setOnUtteranceProgressListener(new Progress());
            watchNoise();
            if (silent) dir = new File(context.getCacheDir(), "read-aloud");
            else if (!takeFocus()) { done.result("engine", "", 0); return; }
            done.result("", held.getName(), TextToSpeech.getMaxSpeechInputLength());
        } catch (RuntimeException x) {
            MainActivity.log("speech", x);
            done.result("engine", "", 0);
        }
    }

    // ---- saying

    @Override public void say(String id, String text) {
        onMain(() -> {
            if (closed || tts == null) return;
            int r;
            if (silent) r = synthesize(id, text); else r = sound(id, text);
            if (r != TextToSpeech.SUCCESS) events.failed(id);
        });
    }

    /** The one place in the app that speaks. Release builds only: silent is true in every debug build. */
    private int sound(String id, String text) {
        return tts.speak(text, TextToSpeech.QUEUE_ADD, null, id);
    }

    private int synthesize(String id, String text) {
        if (!dir.isDirectory() && !dir.mkdirs()) return TextToSpeech.ERROR;
        Piece p = new Piece(id, text.length(), new File(dir, "piece" + (++made) + ".wav"));
        making.put(id, p);
        return tts.synthesizeToFile(text, new Bundle(), p.file, id);
    }

    /** Answers of the engine come on its own thread. */
    private final class Progress extends UtteranceProgressListener {
        @Override public void onStart(String id) { if (!silent && !closed) events.started(id); }
        @Override public void onDone(String id) {
            if (closed) return;
            if (silent) onMain(() -> synthesized(id)); else events.done(id);
        }
        @Override @SuppressWarnings("deprecation") public void onError(String id) { if (!closed) events.failed(id); }
        @Override public void onError(String id, int code) { if (!closed) events.failed(id); }
    }

    // ---- silent mode

    /** The file of a piece is whole. Writes what it holds to the log (sizes and loudness, never the text), then plays it pretend. */
    private void synthesized(String id) {
        Piece p = making.remove(id);
        if (closed || p == null) return;
        Log.i(TAG, "silent piece " + id + " chars=" + p.chars + " " + describe(p.file));
        kept.add(p.file);
        while (kept.size() > KEEP_FILES) //noinspection ResultOfMethodCallIgnored
            kept.poll().delete();  // Only the last few stay, so the cache cannot fill.
        toPlay.add(p);
        pretend();
    }

    private static String describe(File f) {
        byte[] head = new byte[44 + 8192];
        int got = 0;
        try (FileInputStream in = new FileInputStream(f)) {
            for (int r; got < head.length && (r = in.read(head, got, head.length - got)) > 0; ) got += r;
        } catch (IOException x) { return "unreadable"; }
        boolean riff = got >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F' && head[8] == 'W' && head[9] == 'A';
        int peak = 0;  // 16-bit samples, little-endian, after the usual 44-byte header.
        for (int i = 44; i + 1 < got; i += 2) peak = Math.max(peak, Math.abs((short) ((head[i] & 0xff) | (head[i + 1] << 8))));
        return "bytes=" + f.length() + " riff=" + riff + " peak=" + peak;
    }

    /** One piece at a time, each as long as a tenth of its speaking time, so the page sees the order and the pace of a real reader. */
    private void pretend() {
        if (playing || toPlay.isEmpty() || closed) return;
        Piece p = toPlay.poll();
        playing = true;
        events.started(p.id);
        main.postDelayed(() -> {
            playing = false;
            if (closed) return;
            events.done(p.id);
            pretend();
        }, p.chars * MS_PER_CHAR);
    }

    // ---- what else may want the speaker

    private void watchNoise() {
        noisy = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { if (!closed) events.interrupted("noisy"); }
        };
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (android.os.Build.VERSION.SDK_INT >= 33) Receivers.hidden(context, noisy, f); else context.registerReceiver(noisy, f);
    }

    /** A class of its own, because older Android does not know the flag. */
    @TargetApi(33) private static final class Receivers {
        static void hidden(Context c, BroadcastReceiver r, IntentFilter f) { c.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED); }
    }

    private boolean takeFocus() {
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        // A call, an alarm or another player takes the sound, and the page is told to stop. There is no ducking here.
        loss = change -> { if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) { if (!closed) events.interrupted("focus"); } };
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            focusRequest = Oreo.request(audio, loss);
            focused = focusRequest != null;
        } else focused = audio.requestAudioFocus(loss, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        return focused;
    }

    @TargetApi(26) private static final class Oreo {
        static Object request(AudioManager a, AudioManager.OnAudioFocusChangeListener l) {
            AudioFocusRequest r = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(l).build();
            return a.requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ? r : null;
        }

        static void let(AudioManager a, Object r) { a.abandonAudioFocusRequest((AudioFocusRequest) r); }
    }

    // ---- end

    @Override public void close() {
        closed = true;
        onMain(this::release);
    }

    private void release() {
        toPlay.clear();
        making.clear();
        kept.clear();
        if (tts != null) {
            try { tts.stop(); } catch (RuntimeException ignored) { }
            try { tts.shutdown(); } catch (RuntimeException ignored) { }
            tts = null;
        }
        if (noisy != null) {
            try { context.unregisterReceiver(noisy); } catch (RuntimeException ignored) { }
            noisy = null;
        }
        if (focused && audio != null) {
            if (android.os.Build.VERSION.SDK_INT >= 26) Oreo.let(audio, focusRequest); else audio.abandonAudioFocus(loss);
            focused = false;
        }
        if (dir != null) {
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) //noinspection ResultOfMethodCallIgnored
                f.delete();
            //noinspection ResultOfMethodCallIgnored
            dir.delete();
        }
    }
}
