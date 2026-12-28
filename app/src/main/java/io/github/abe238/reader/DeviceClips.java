package io.github.abe238.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;

import io.github.abe238.reader.net.Cloud;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The voice of the device as sound files, for ClipVoice. Android writes each piece into the cache folder of the app, where no other app can read.
 * Only the last few files stay, also after the end: the sentence that was stopped is there again at once when the reading goes on soon.
 * It makes no sound, and it is the same in every build.
 */
class DeviceClips extends SpeechEngine implements ClipVoice.Source {
    static final int KEEP = 4;  // The one that is heard, two that wait, and the one before.
    private static final int PROBE_MS = 5000;
    private static final int HEAD = ClipVoice.Early.HEAD;

    private static final class Job {
        final File part, file;  // file: its name when it is whole, or null for one that is only looked at.
        final Cloud.Clip to;
        ClipVoice.Early early;  // Somebody plays it already.

        Job(File part, File file, Cloud.Clip to) {
            this.part = part;
            this.file = file;
            this.to = to;
        }
    }

    // Main thread only.
    private final File dir;
    private final Map<String, Job> jobs = new LinkedHashMap<>();  // In the order they were asked for.
    private final ArrayDeque<File> kept = new ArrayDeque<>();
    private String manner;
    private int rate, channels;  // Of the sound this voice makes, as its last file said. Android writes that into a file at the very end. 0: not known.
    private boolean odd;  // It makes files that only the player of Android can read.
    private int count;

    DeviceClips(Context context, Speaker.Events events) {
        super(context, events);
        dir = new File(this.context.getCacheDir(), "read-aloud");
    }

    @Override public void open(String lang, Speaker.Opened done) {
        super.open(lang, (code, voice, limit) -> {
            if (code.isEmpty()) {
                manner = manner();
                form(memory().getString(key(manner, ""), ""));
                sweep();
                if (rate == 0 && !odd) {  // The shortest sound there is, so no piece has to be whole before it can be understood.
                    learnForm(() -> done.result(code, voice, limit));
                    return;
                }
            }
            done.result(code, voice, limit);
        });
    }

    /** Goes on when the shortest sound was looked at, or without it when that takes too long. */
    void learnForm(Runnable then) {
        Runnable once = new Runnable() {
            private boolean gone;
            @Override public void run() { if (gone || closed) return; gone = true; then.run(); }
        };
        make("a", null, (none, file) -> once.run());
        after(PROBE_MS, once);
    }

    void after(long ms, Runnable r) { main.postDelayed(r, ms); }

    /** What an earlier reading left: whole files are of use, the others are not. */
    private void sweep() {
        File[] old = dir.listFiles();
        if (old == null) return;
        final Map<File, Long> made = new HashMap<>();
        for (File f : old) made.put(f, f.lastModified());
        Arrays.sort(old, (a, b) -> made.get(a).compareTo(made.get(b)));
        for (File f : old) if (f.getName().endsWith(".wav")) keep(f); else delete(f);
    }

    private static final String ODD = "odd";

    private SharedPreferences memory() { return context.getSharedPreferences("read-aloud", Context.MODE_PRIVATE); }

    private void form(String known) {
        String[] a = known.split(" ");
        odd = known.equals(ODD);
        rate = a.length == 2 ? Integer.parseInt(a[0]) : 0;
        channels = a.length == 2 ? Integer.parseInt(a[1]) : 0;
    }

    /** The rate and the channels of a whole file, or an empty text when it is not the plain kind that can be read while it grows. */
    static String formOf(File f) {
        byte[] h = new byte[HEAD];
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) { in.readFully(h); } catch (IOException e) { return ""; }
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        int rate = b.getInt(24), channels = b.getShort(22);
        boolean plain = b.getInt(0) == 0x46464952 && b.getInt(12) == 0x20746d66 && b.getInt(36) == 0x61746164 && b.getShort(20) == 1 && b.getShort(34) == 16;  // RIFF, fmt, data.
        return plain && rate >= 4000 && rate <= 96000 && (channels == 1 || channels == 2) ? rate + " " + channels : "";
    }

    /** Learns from a whole file, and tells whether it is what was believed while it grew. */
    private boolean learn(File f) {
        String was = odd ? ODD : rate + " " + channels, is = formOf(f);
        if (is.isEmpty()) is = ODD;
        if (is.equals(was)) return true;
        form(is);
        memory().edit().clear().putString(key(manner, ""), is).apply();
        return false;
    }

    @Override public ClipVoice.Early early(String text) {
        String name = key(manner, text);
        File f = new File(dir, name + ".wav");
        if (f.isFile()) {
            String[] a = formOf(f).split(" ");
            if (a.length != 2) return null;
            ClipVoice.Early e = new ClipVoice.Early(name, f, Integer.parseInt(a[0]), Integer.parseInt(a[1]));
            e.size = f.length();
            return e;
        }
        if (rate == 0) return null;
        for (Job j : jobs.values()) if (j.file != null && j.file.getName().equals(name + ".wav")) return j.early != null ? j.early : (j.early = new ClipVoice.Early(name, j.part, rate, channels));
        return null;
    }

    private void keep(File f) {
        kept.remove(f);
        kept.add(f);
        while (kept.size() > KEEP) delete(kept.poll());
    }

    /** A book was removed, so what was heard of it goes too. Nothing is read then. */
    static void clear(Context context) {
        File[] all = new File(context.getCacheDir(), "read-aloud").listFiles();
        if (all != null) for (File f : all) delete(f);
    }

    private static void delete(File f) { f.delete(); }  // One that stays is swept away the next time.

    /** Everything but the text that changes the sound: the speech app and its version, the voice, and the speed and the pitch of the settings. */
    String manner() {
        String engine = tts.getDefaultEngine(), version = "";
        try {
            PackageInfo p = context.getPackageManager().getPackageInfo(engine, 0);
            version = p.versionName + " " + p.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException | RuntimeException unknown) { }
        return engine + "\n" + version + "\n" + voice + "\n" + setting(Settings.Secure.TTS_DEFAULT_RATE) + "\n" + setting(Settings.Secure.TTS_DEFAULT_PITCH);
    }

    private int setting(String name) { return Settings.Secure.getInt(context.getContentResolver(), name, 100); }

    static String key(String manner, String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest((manner + "\n" + text).getBytes(StandardCharsets.UTF_8));
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 16; i++) s.append(String.format(Locale.ROOT, "%02x", d[i]));
            return s.toString();
        } catch (GeneralSecurityException never) { throw new IllegalStateException(never); }
    }

    @Override public void clip(String text, Cloud.Clip to) {
        onMain(() -> {
            if (closed) return;
            if (manner == null) manner = manner();
            File f = new File(dir, key(manner, text) + ".wav");
            if (f.isFile()) {
                keep(f);
                to.answer("", f);
                return;
            }
            make(text, f, to);
        });
    }

    private void make(String text, File f, Cloud.Clip to) {
        String id = "clip" + (++count);
        jobs.put(id, new Job(new File(dir, id + "-" + System.nanoTime() + ".part"), f, to));
        say(id, text, 0, "");
    }

    @Override int utter(String id, String text) {
        Job j = jobs.get(id);
        if (j == null || !dir.isDirectory() && !dir.mkdirs()) return TextToSpeech.ERROR;
        return tts.synthesizeToFile(text, new Bundle(), j.part, id);
    }

    @Override void began(String id) { }  // Only the writing began.

    @Override void finished(String id) {
        onMain(() -> {
            Job j = jobs.remove(id);
            if (closed || j == null) return;
            long size = j.part.length();
            if (j.file == null) {
                if (size > HEAD) learn(j.part);
                delete(j.part);
                j.to.answer("", null);
            } else if (size > HEAD && j.part.renameTo(j.file)) {
                if (j.early != null) j.early.file = j.file;
                keep(j.file);
                boolean same = learn(j.file);
                if (j.early != null) if (same) j.early.size = size; else j.early.failed = true;
                j.to.answer("", j.file);
            } else {  // Every piece has something to say. A file without sound would let the pages run away in silence.
                fail(j);
            }
        });
    }

    private static void fail(Job j) {
        delete(j.part);
        if (j.early != null) j.early.failed = true;
        j.to.answer("file", null);
    }

    /** When nothing is out any more, the engine has died with all that waited, or this was the last. */
    @Override void lost(String id) {
        onMain(() -> {
            if (closed) return;
            for (String one : watch.waiting() ? Arrays.asList(id) : new ArrayList<>(jobs.keySet())) {
                Job j = jobs.remove(one);
                if (j != null) fail(j);
            }
        });
    }

    @Override public void broken(File clip) { delete(clip); }
    @Override public void end() { close(); }
    @Override public boolean spare() { return false; }
    @Override public boolean dark() { return true; }

    @Override void clean() {
        for (Job j : jobs.values()) delete(j.part);
        jobs.clear();
    }
}
