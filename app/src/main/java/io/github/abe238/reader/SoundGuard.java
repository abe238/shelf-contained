package io.github.abe238.reader;

import android.annotation.TargetApi;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;

/**
 * What else may want the speaker while a book is read aloud. Tells the engine's Events when another app takes the sound (focus) or when the
 * headphones go (noisy). It makes no sound itself, and it is the same in every build. Main thread only.
 */
final class SoundGuard implements CloudVoice.Sound {
    private final Context context;
    private final Speaker.Events events;
    private BroadcastReceiver noisy;
    private AudioManager audio;
    private final AudioManager.OnAudioFocusChangeListener loss = this::focus;
    private Object request;  // An AudioFocusRequest, which Android before 8 does not know.
    private boolean focused, closed;

    SoundGuard(Context context, Speaker.Events events) {
        this.context = context;
        this.events = events;
    }

    /** Listens for the headphones. Call it before anything that takes time. */
    @Override public void watch() {
        noisy = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { if (!closed) events.interrupted("noisy"); }
        };
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) Tiramisu.hidden(context, noisy, f); else context.registerReceiver(noisy, f);
    }

    /** Asks for the sound. False when Android refuses, as during a call. */
    @Override public boolean take() {
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) focused = (request = Oreo.request(audio, loss)) != null;
        else focused = audio.requestAudioFocus(loss, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        return focused;
    }

    /** A call, an alarm, another player, or a voice that gives directions: each one ends the reading. Two voices at once cannot be followed, so there is no ducking. */
    void focus(int change) {
        boolean lost = change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK;
        if (lost && !closed) events.interrupted("focus");
    }

    @Override public void close() {
        closed = true;
        if (noisy != null) {
            try { context.unregisterReceiver(noisy); } catch (RuntimeException ignored) { }
            noisy = null;
        }
        if (focused) {
            if (Build.VERSION.SDK_INT >= 26) Oreo.let(audio, request); else audio.abandonAudioFocus(loss);
            focused = false;
        }
    }

    /** Classes of their own, because older Android does not know what is in them. */
    @TargetApi(33) private static final class Tiramisu {
        static void hidden(Context c, BroadcastReceiver r, IntentFilter f) { c.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED); }
    }

    @TargetApi(26) private static final class Oreo {
        static Object request(AudioManager a, AudioManager.OnAudioFocusChangeListener l) {
            AudioFocusRequest r = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setWillPauseWhenDucked(true)  // Without it Android only turns the voice down and tells nobody.
                .setOnAudioFocusChangeListener(l).build();
            return a.requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ? r : null;
        }

        static void let(AudioManager a, Object r) { a.abandonAudioFocusRequest((AudioFocusRequest) r); }
    }
}
