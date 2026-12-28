package io.github.abe238.reader;

import android.annotation.TargetApi;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** Plays the clips, aloud. This folder is in release builds only. Its twin in src/debug only waits. Main thread only, but for at(). */
class ClipPlayer implements ClipVoice.Player {
    private volatile MediaPlayer now;
    private volatile long begun = -1;  // Where the clip begins, until it does.

    MediaPlayer make() { return new MediaPlayer(); }

    @Override public void play(File clip, long ms, long of, ClipVoice.Heard heard) {
        close();
        begun = 0;
        final MediaPlayer p = now = make();
        p.setOnPreparedListener(x -> {
            if (now != p) return;
            try {
                long from = ClipVoice.begin(ms, of, p.getDuration());
                if (from <= 0) { start(p, 0, heard); return; }
                begun = from;
                p.setOnSeekCompleteListener(y -> { if (now == p && begun >= 0) start(p, from, heard); });  // It moves while others work, and must not sound before it is there.
                seek(p, (int) from);
            } catch (RuntimeException e) {  // Nobody else would hear of it here.
                close();
                heard.failed();
            }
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

    private void start(MediaPlayer p, long from, ClipVoice.Heard heard) {
        int ms;
        try {
            p.start();
            ms = p.getDuration();
        } catch (RuntimeException e) {
            close();
            heard.failed();
            return;
        }
        begun = -1;
        heard.started(ms, from);
    }

    /** Before Android 8 it goes to the nearest place it knows, which in these files is a few hundredths of a second away at most. */
    private static void seek(MediaPlayer p, int ms) {
        if (Build.VERSION.SDK_INT >= 26) Oreo.seek(p, ms); else p.seekTo(ms);
    }

    @TargetApi(26) private static final class Oreo {
        static void seek(MediaPlayer p, int ms) { p.seekTo(ms, MediaPlayer.SEEK_CLOSEST); }
    }

    /** The player has locks of its own, and one that was let go throws. So this may come from another thread. */
    @Override public long at() {
        MediaPlayer p = now;
        long b = begun;
        if (p == null) return -1;
        if (b >= 0) return b;
        try { return p.getCurrentPosition(); } catch (RuntimeException gone) { return -1; }
    }

    @Override public void close() {
        MediaPlayer p = now;
        now = null;
        if (p != null) try { p.release(); } catch (RuntimeException ignored) { }
    }
}
