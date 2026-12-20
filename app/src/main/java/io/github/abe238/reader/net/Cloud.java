package io.github.abe238.reader.net;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * The Google voice: off until the person turns it on and gives a key of their own. It is the one thing that connects while a book is open,
 * and only during a Reading, which lasts from Play to Stop.
 *
 * All requests go out one after the other on one thread. So the same text is never asked for twice at once: the second time, the clip is here.
 * After the first failure a reading asks for nothing more. Nothing is ever sent again by itself.
 *
 * Stop ends everything that was not sent yet. A piece that was already sent is paid for, so its clip is still taken in and saved, for
 * about 20 seconds at most. Offline, turning the voice off, another key, and deleting clips cut that as well.
 */
public final class Cloud {
    /** Private settings that the page cannot write. put returns only after the value is on the disk, and says whether it is. Null removes. */
    public interface Memory {
        String get(String key);

        boolean put(String key, String value);
    }

    /** The code is empty when all is well. Called on a thread of this class, with no lock held. */
    public interface Voice { void answer(String code, String name); }

    public interface Clip { void answer(String code, File clip); }

    private static final String KEY = "key", ON = "on", VOICES = "voices", VAULT = "google-speech-key";

    private final Memory memory;
    private final Online.Store net;
    private final Online.Vault vault;
    private final Google google;
    private final Clips clips;
    private final Meter meter;
    private final String app, cert;
    private final ExecutorService work = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "google-voice");
        t.setDaemon(true);
        return t;
    });
    /** Clips the player could not play. They are not paid for again while the app runs. Its own lock. */
    private final Set<String> broken = new HashSet<>();

    private Reading live;
    private Call running;
    private Reading runningFor;
    private boolean paid;  // The running call has sent text.

    Cloud(Memory memory, Online.Store net, Online.Vault vault, Fetcher fetcher, File dir, long maxBytes, Meter.Clock clock, String app, String cert) {
        this.memory = memory;
        this.net = net;
        this.vault = vault;
        this.app = app;
        this.cert = cert;
        google = new Google(fetcher, app, cert);
        clips = new Clips(dir, maxBytes);
        meter = new Meter(memory, clock);
    }

    // What the person decides. Only native dialogs may call these, after the warning.

    public boolean on() { return "1".equals(memory.get(ON)); }

    public boolean setOn(boolean on) {
        boolean ok = memory.put(ON, on ? "1" : null);
        if (!on) cut("off");
        return ok;
    }

    /** False when this cannot be a key or cannot be encrypted. The old key is then still there. */
    public boolean setKey(String typed) {
        String k = typed == null ? "" : typed.trim();
        if (!k.matches("[A-Za-z0-9._-]{20,200}")) return false;
        try {
            if (!memory.put(KEY, Sources.hex(vault.seal(VAULT, k.getBytes(StandardCharsets.UTF_8))))) return false;
        } catch (Exception e) {
            return false;
        }
        cut("no_key");
        return true;
    }

    public boolean removeKey() {
        boolean ok = memory.put(KEY, null);
        cut("no_key");
        return ok;
    }

    /** False as well when the Keystore cannot read the key any more. Then the person has to type it again. */
    public boolean hasKey() { return key() != null; }

    private String key() {
        String s = memory.get(KEY);
        if (s == null) return null;
        try { return new String(vault.open(VAULT, Sources.unhex(s)), StandardCharsets.UTF_8); } catch (Exception e) { return null; }
    }

    /** The highest limit there is. Below Google's free amount. */
    public static final long MOST = Meter.MAX;

    public long limit() { return meter.limit(); }

    public boolean setLimit(long characters) { return meter.limit(characters); }

    /** The characters that were sent this month. */
    public long used() { return meter.used(); }

    /** The SHA-1 of the app's certificate, in the form that Google's console shows. Empty when Android did not tell. */
    public String cert() { return cert.replaceAll("(..)(?=.)", "$1:"); }

    /** For the Voices card: never the key, only whether there is one. app and cert are what a key can be limited to. */
    public String state() {
        try {
            return new JSONObject().put("on", on()).put("key", hasKey()).put("used", meter.used()).put("limit", meter.limit()).put("max", Meter.MAX)
                .put("size", clips.size()).put("app", app).put("cert", cert()).toString();
        } catch (JSONException e) {
            throw new IllegalStateException();
        }
    }

    // Clips

    /** The book is gone, and its clips go with it. */
    public void remove(final String book) {
        synchronized (this) {  // Another book may be read by now, while the last piece of this one is still on its way.
            if (live != null && live.book.equals(book)) live.over("removed");
            if (runningFor != null && runningFor.book.equals(book)) running.stop("removed");
        }
        later(() -> clips.remove(book));  // After a clip that is being saved right now.
    }

    public void clear(final Runnable then) {
        cut("removed");
        later(() -> {
            clips.clear();
            synchronized (broken) { broken.clear(); }
            then.run();
        });
    }

    /** Once at the start, with every book on the shelf. A book that is missing here loses its clips, so the shelf must have recovered its list. */
    public void sweep(final Collection<String> books) { later(() -> clips.sweep(books)); }

    private void later(final Runnable r) {
        work.execute(() -> { try { r.run(); } catch (RuntimeException e) { } });  // A name that is no book has no clips.
    }

    // Reading

    /** Play. An earlier reading ends. */
    public synchronized Reading begin(String book) {
        if (live != null) live.end();
        return live = new Reading(book);
    }

    /** Ends the reading and cuts every connection at once, also one that was paid for. */
    synchronized void cut(String code) {
        if (live != null && live.over == null) live.over = code;
        if (running != null) running.stop(code);
    }

    public final class Reading {
        private final String book;
        private String over;  // Why it ended, or null. Under the lock of Cloud.
        private String voice = "";  // Work thread only.

        private Reading(String book) { this.book = book; }

        /** Finds the voice for the language of the book. Comes first. */
        public void voice(final String language, final Voice to) {
            work.execute(() -> {
                String code = "";
                try { voice = choose(this, language); } catch (Failure f) { code = f.code; } catch (RuntimeException e) { code = "failed"; }
                if (!code.isEmpty()) over(code);
                to.answer(code, voice);
            });
        }

        /** The spoken text, from the disk or else from Google. */
        public void clip(final String text, final Clip to) {
            work.execute(() -> {
                String code = "";
                File f = null;
                try { f = make(this, text); } catch (Failure e) { code = e.code; } catch (RuntimeException e) { code = "failed"; }
                if (!code.isEmpty()) over(code);
                to.answer(code, f);
            });
        }

        /** The player could not play this clip. It is deleted, and its text is not paid for again while the app runs. */
        public void broken(File clip) {
            synchronized (broken) { broken.add(clip.getName()); }
            clips.delete(clip);
            over("damaged");
        }

        /** Stop. */
        public void end() {
            synchronized (Cloud.this) {
                over("stopped");
                if (live == this) live = null;
                if (runningFor == this && !paid) running.stop("stopped");
            }
        }

        private void over(String code) { synchronized (Cloud.this) { if (over == null) over = code; } }
    }

    private String choose(Reading r, String language) throws Failure {
        allowed(r);
        String saved = memory.get(VOICES), v = saved == null ? null : Google.pick(Arrays.asList(saved.split(" ")), language, Locale.getDefault());
        if (v != null) return v;
        final List<String> all = new ArrayList<>();
        ask(r, 0, (key, gate, call) -> all.addAll(google.voices(key, gate, call)));
        StringBuilder b = new StringBuilder();
        for (String n : all) b.append(b.length() == 0 ? "" : " ").append(n);
        memory.put(VOICES, b.toString());
        v = Google.pick(all, language, Locale.getDefault());
        if (v == null) throw new Failure("no_voice");
        return v;
    }

    private File make(Reading r, final String text) throws Failure {
        synchronized (this) { if (r.over != null) throw new Failure(r.over); }
        final String voice = r.voice, hash = hash(voice, text);
        File f = clips.get(r.book, hash);
        if (f != null) return f;
        synchronized (broken) { if (broken.contains(hash + ".mp3")) throw new Failure("damaged"); }
        String no = meter.look(text.length());
        if (!no.isEmpty()) throw new Failure(no);
        if (!clips.room()) throw new Failure("no_room");
        final byte[][] sound = new byte[1][];
        try {
            ask(r, text.length(), (key, gate, call) -> sound[0] = google.say(voice, text, key, gate, call));
        } catch (Failure e) {
            if (e.code.equals("refused")) memory.put(VOICES, null);  // Perhaps the voice is gone. The next Play asks for the list again.
            throw e;
        }
        try { return clips.save(r.book, hash, sound[0]); } catch (IOException e) { throw new Failure("no_room"); }
    }

    private interface Request { void run(String key, Fetcher.Gate gate, Call call) throws Failure; }

    /** The only way to a request. Everything is checked before the connection, and again when it stands and the text is about to go. */
    private void ask(final Reading r, final int characters, Request q) throws Failure {
        String key = key();
        if (key == null) throw new Failure("no_key");
        final Call call = new Call("", r.book, "");
        synchronized (this) {
            allowed(r);
            running = call;
            runningFor = r;
            paid = false;
        }
        try {
            q.run(key, () -> {
                synchronized (Cloud.this) {  // Before it is counted, and once more after it, because the disk can take a while.
                    allowed(r);
                    call.check();
                }
                String no = characters == 0 ? "" : meter.take(characters);
                if (!no.isEmpty()) throw new Failure(no);
                synchronized (Cloud.this) {
                    allowed(r);
                    call.check();
                    paid = characters > 0;
                }
            }, call);
        } finally {
            synchronized (this) {
                running = null;
                runningFor = null;
            }
        }
    }

    private synchronized void allowed(Reading r) throws Failure {
        if (r.over != null) throw new Failure(r.over);
        if (!on()) throw new Failure("off");
        if ("1".equals(net.get("offline"))) throw new Failure("offline");
        if (memory.get(KEY) == null) throw new Failure("no_key");
    }

    /** Everything that changes the sound, each with its length, so that no two different pieces can share a name. */
    static String hash(String voice, String text) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            for (String s : new String[] { "1", voice, Google.RATE, Google.FORM, text }) {
                byte[] b = s.getBytes(StandardCharsets.UTF_8);
                d.update((b.length + ":").getBytes(StandardCharsets.UTF_8));
                d.update(b);
            }
            return Sources.hex(d.digest());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
