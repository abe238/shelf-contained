package io.github.abe238.reader;

import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;

/** Plays nothing. Reads how long a clip is and reports its end after a tenth of that time. This folder is in debug builds only, and its twin in src/release plays. Main thread only. */
final class ClipPlayer implements CloudVoice.Player {
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public void play(File clip, CloudVoice.Heard heard) {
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
        heard.started(ms);
        main.postDelayed(heard::done, ms / 10);
    }

    @Override public void close() { main.removeCallbacksAndMessages(null); }
}
