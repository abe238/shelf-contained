package io.github.abe238.reader;

import android.media.AudioAttributes;
import android.media.MediaPlayer;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** Plays the clips of the Google voice, aloud. This folder is in release builds only. Its twin in src/debug only waits. Main thread only. */
class ClipPlayer implements CloudVoice.Player {
    private MediaPlayer now;

    MediaPlayer make() { return new MediaPlayer(); }

    @Override public void play(File clip, CloudVoice.Heard heard) {
        close();
        final MediaPlayer p = now = make();
        p.setOnPreparedListener(x -> {
            if (now != p) return;
            int ms;
            try {
                p.start();
                ms = p.getDuration();
            } catch (RuntimeException e) {  // Nobody else would hear of it here.
                close();
                heard.failed();
                return;
            }
            heard.started(ms);
        });
        p.setOnCompletionListener(x -> {
            if (now != p) return;
            close();
            heard.done();
        });
        p.setOnErrorListener((x, what, extra) -> {
            if (now == p) {
                close();
                // The service that plays has died, or the file could not be read. Every other error is about the sound in the file.
                if (what == MediaPlayer.MEDIA_ERROR_SERVER_DIED || extra == MediaPlayer.MEDIA_ERROR_IO || extra == MediaPlayer.MEDIA_ERROR_TIMED_OUT) heard.failed(); else heard.broken();
            }
            return true;  // Otherwise Android reports the end of the clip as well.
        });
        try (FileInputStream in = new FileInputStream(clip)) {
            try {
                p.setDataSource(in.getFD());
            } catch (IOException e) {
                close();
                heard.broken();
                return;
            }
            AudioAttributes.Builder a = new AudioAttributes.Builder();
            a.setUsage(AudioAttributes.USAGE_MEDIA);
            a.setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
            p.setAudioAttributes(a.build());
            p.prepareAsync();
        } catch (IOException | RuntimeException e) {  // The file is gone, or the player refuses.
            close();
            heard.failed();
        }
    }

    @Override public void close() {
        MediaPlayer p = now;
        now = null;
        if (p != null) try { p.release(); } catch (RuntimeException ignored) { }
    }
}
