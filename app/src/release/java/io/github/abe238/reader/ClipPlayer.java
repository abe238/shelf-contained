package io.github.abe238.reader;

import android.annotation.TargetApi;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;

/** Plays the clips, aloud. This folder is in release builds only. Its twin in src/debug only waits. Main thread only, but for at(). */
class ClipPlayer implements ClipVoice.Player {
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Stream stream;
    private volatile MediaPlayer now;
    private volatile long begun = -1;  // Where the clip begins, until it does.

    private static AudioAttributes speech() {
        AudioAttributes.Builder a = new AudioAttributes.Builder();
        a.setUsage(AudioAttributes.USAGE_MEDIA);
        a.setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
        return a.build();
    }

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
            p.setAudioAttributes(speech());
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
        Stream s = stream;
        if (s != null) return s.at;
        MediaPlayer p = now;
        long b = begun;
        if (p == null) return -1;
        if (b >= 0) return b;
        try { return p.getCurrentPosition(); } catch (RuntimeException gone) { return -1; }
    }

    @Override public void stream(ClipVoice.Early clip, long ms, long of, ClipVoice.Heard heard) {
        close();
        Stream s = stream = new Stream(clip, ms, of, heard);
        s.start();
    }

    /** Plays a file while it grows. Only this thread lets go of the track, so nothing is taken away under a write. */
    private final class Stream extends Thread {
        private static final int STEP = 5, START_MS = 20, BUFFER_MS = 180;
        private final ClipVoice.Early clip;
        private final long ms, of;
        private final ClipVoice.Heard heard;
        private volatile boolean dead;
        private volatile long at;
        private AudioTrack track;  // Under the lock of this.

        Stream(ClipVoice.Early clip, long ms, long of, ClipVoice.Heard heard) {
            super("read-aloud");
            this.clip = clip;
            this.ms = ms;
            this.of = of;
            this.heard = heard;
            at = Math.max(0, of < 0 ? 0 : ms - ClipVoice.BACK);
        }

        @Override public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            boolean well = false;
            try { well = sound(); }
            catch (IOException | RuntimeException e) { MainActivity.log("sound", e); }
            finally {
                synchronized (this) {
                    quiet();
                    if (track != null) track.release();
                    track = null;
                }
            }
            final boolean ok = well;
            tell(ok ? heard::done : heard::failed);
        }

        private void tell(Runnable r) { main.post(() -> { if (stream == this && !dead) r.run(); }); }

        /** True when all of it was heard. */
        private boolean sound() throws IOException {
            long from = at;
            // Known limit: while the file grows nobody knows its length, so a voice that became slower or faster goes on some words off, in this one piece.
            for (int waited = 0; !dead && !clip.failed && clip.size < 0 && clip.file.length() < clip.byteAt(from + START_MS); waited += STEP) {
                if (waited > ClipVoice.SLOW) return false;
                SystemClock.sleep(STEP);
            }
            if (clip.size >= 0) from = ClipVoice.begin(ms, of, clip.length());
            if (dead || clip.failed) return false;
            int frame = 2 * clip.channels, mask = clip.channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
            int least = AudioTrack.getMinBufferSize(clip.rate, mask, AudioFormat.ENCODING_PCM_16BIT);
            AudioFormat form = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(clip.rate).setChannelMask(mask).build();
            AudioTrack t = new AudioTrack(speech(), form, Math.max(least, clip.rate * BUFFER_MS / 1000 * frame), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
            synchronized (this) {
                track = t;
                if (dead) return false;
                t.play();
            }
            byte[] b = new byte[clip.rate / 50 * frame];
            long begin = at = from, frames = 0;
            int have = 0, idle = 0;
            try (RandomAccessFile in = open()) {
                in.seek(clip.byteAt(from));
                while (!dead) {
                    if (clip.failed) return false;
                    int n = in.read(b, have, b.length - have);
                    if (n > 0) { have += n; idle = 0; }
                    int whole = have - have % frame;
                    if (whole > 0) {
                        int w = t.write(b, 0, whole);
                        if (w < 0) throw new IOException("track " + w);
                        System.arraycopy(b, w, b, 0, have -= w);
                        if (frames == 0 && w > 0) { final long f = from; tell(() -> heard.started(clip.length(), f)); }
                        frames += w / frame;
                    } else if (clip.size >= 0 && in.getFilePointer() >= clip.size) {
                        if (in.getFilePointer() > clip.size) return false;  // Not the file that was read before.
                        break;
                    } else {
                        if ((idle += STEP) > ClipVoice.SLOW) return false;  // The speech app hangs.
                        SystemClock.sleep(STEP);
                    }
                    at = begin + played(t) * 1000 / clip.rate;
                }
            }
            // Silence behind the end keeps the track running until all was heard. A stopped track forgets its position, and a short one would never start.
            Arrays.fill(b, (byte) 0);
            while (!dead && played(t) < frames) {
                if (t.write(b, 0, b.length) < 0) throw new IOException("track");
                at = begin + Math.min(frames, played(t)) * 1000 / clip.rate;
            }
            return !dead;
        }

        private long played(AudioTrack t) { return t.getPlaybackHeadPosition() & 0xffffffffL; }

        /** The file gets another name at the moment it is whole. */
        private RandomAccessFile open() throws IOException {
            for (int waited = 0; ; waited += STEP) {
                try { return new RandomAccessFile(clip.file, "r"); }
                catch (IOException e) { if (dead || clip.failed || waited > 1000) throw e; }
                SystemClock.sleep(STEP);
            }
        }

        /** Silent at once. */
        synchronized void end() {
            dead = true;
            quiet();
        }

        private void quiet() {
            if (track != null) try { track.pause(); track.flush(); } catch (RuntimeException ignored) { }
        }
    }

    @Override public void hush() {
        Stream s = stream;
        if (s != null) s.end();
        MediaPlayer p = now;
        if (p != null) try { p.setVolume(0, 0); } catch (RuntimeException gone) { }
    }

    @Override public void close() {
        Stream s = stream;
        stream = null;
        if (s != null) s.end();
        MediaPlayer p = now;
        now = null;
        if (p != null) try { p.release(); } catch (RuntimeException ignored) { }
    }
}
