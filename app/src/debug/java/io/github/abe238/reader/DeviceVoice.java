package io.github.abe238.reader;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * The voice of the device, silent. This folder is in debug builds only, and nothing in it can play: the pieces are synthesized into files in
 * the cache folder, and a pretend player reports start and done at a tenth of speaking time. Its twin in src/release speaks.
 */
final class DeviceVoice extends SpeechEngine {
    private static final long MS_PER_CHAR = 5;  // Speech runs at about 50.
    private static final int KEEP_FILES = 3;

    // Main thread only.
    private final File dir;
    private int made;
    private final Map<String, Piece> making = new HashMap<>();
    private final ArrayDeque<Piece> toPlay = new ArrayDeque<>();
    private final ArrayDeque<File> kept = new ArrayDeque<>();
    private boolean playing;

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

    DeviceVoice(Context context, Speaker.Events events) {
        super(context, events);
        dir = new File(this.context.getCacheDir(), "read-aloud");
    }

    @Override int utter(String id, String text) {
        if (!dir.isDirectory() && !dir.mkdirs()) return TextToSpeech.ERROR;
        Piece p = new Piece(id, text.length(), new File(dir, "piece" + (++made) + ".wav"));
        making.put(id, p);
        return tts.synthesizeToFile(text, new Bundle(), p.file, id);
    }

    @Override void began(String id) { }  // Only the writing of the file began.

    /** The file of a piece is whole. Writes what it holds to the log (sizes and loudness, never the text), then plays it pretend. */
    @Override void finished(String id) {
        onMain(() -> {
            Piece p = making.remove(id);
            if (closed || p == null) return;
            Log.i("Reader", "silent piece " + id + " chars=" + p.chars + " " + describe(p.file));
            kept.add(p.file);
            while (kept.size() > KEEP_FILES) //noinspection ResultOfMethodCallIgnored
                kept.poll().delete();  // Only the last few stay, so the cache cannot fill.
            toPlay.add(p);
            pretend();
        });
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

    @Override void clean() {
        toPlay.clear();
        making.clear();
        kept.clear();
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }
}
