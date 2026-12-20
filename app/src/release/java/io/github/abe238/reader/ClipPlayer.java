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
                heard.broken();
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
                heard.broken();
            }
            return true;  // Otherwise Android reports the end of the clip as well.
        });
        try (FileInputStream in = new FileInputStream(clip)) {
            AudioAttributes.Builder a = new AudioAttributes.Builder();
            a.setUsage(AudioAttributes.USAGE_MEDIA);
            a.setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
            p.setAudioAttributes(a.build());
            p.setDataSource(in.getFD());
            p.prepareAsync();
        } catch (IOException | RuntimeException e) {
            close();
            heard.broken();
        }
    }

    @Override public void close() {
        if (now != null) now.release();
        now = null;
    }
}
