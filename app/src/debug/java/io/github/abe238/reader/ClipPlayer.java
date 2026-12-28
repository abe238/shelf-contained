package io.github.abe238.reader;

import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;

/** Plays nothing. Reads how long a clip is and reports its end after a tenth of that time, so its clock runs ten times as fast. This folder is in debug builds only, and its twin in src/release plays. Main thread only, but for at(). */
final class ClipPlayer implements ClipVoice.Player {
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile long from = -1, since, length;

    @Override public void play(File clip, long at, long of, ClipVoice.Heard heard) {
        long ms;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try (FileInputStream in = new FileInputStream(clip)) {
            r.setDataSource(in.getFD());
            ms = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (Exception e) {
            if (clip.isFile()) heard.broken(); else heard.failed();
            return;
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
        long begin = ClipVoice.begin(at, of, ms);
        length = ms;
        since = SystemClock.elapsedRealtime();
        from = begin;
        Log.i("Reader", "silent clip " + clip.getName() + " from " + begin + " of " + ms + " ms");  // Never the text.
        heard.started(ms, begin);
        main.postDelayed(() -> { from = -1; heard.done(); }, (ms - begin) / 10);
    }

    /** Waits for the whole file. Nothing is heard here anyway. */
    @Override public void stream(ClipVoice.Early clip, long at, long of, ClipVoice.Heard heard) {
        if (clip.failed) heard.failed();
        else if (clip.size >= 0) play(clip.file, at, of, heard);
        else main.postDelayed(() -> stream(clip, at, of, heard), 20);
    }

    @Override public long at() {
        long f = from;
        return f < 0 ? -1 : Math.min(length, f + (SystemClock.elapsedRealtime() - since) * 10);
    }

    @Override public void hush() { }

    @Override public void close() { from = -1; main.removeCallbacksAndMessages(null); }
}
