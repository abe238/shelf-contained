package io.github.abe238.reader;

import io.github.abe238.reader.net.Cloud;

import java.io.File;
import java.util.ArrayDeque;
import java.util.concurrent.Executor;

/**
 * Speaker.Engine that plays every piece from a sound file, so it knows where in a sentence it is and can begin there on another day.
 * It knows no Android class: the clips come from Google or from the voice of the device (Source), the sound from a Player and a Sound.
 * A piece that cannot be had is reported when its turn comes and not before, so everything ahead of it is heard first. With that this
 * engine is over: it plays nothing more, asks for nothing more, and another voice goes on at the first letter of that piece.
 * Every method may be called from any thread. The work runs on main, in order, and events are sent from there with no lock held.
 */
final class ClipVoice implements Speaker.Engine {
    /** Plays one clip at a time. Called on main, and answers on main. */
    interface Player {
        /** Begins at begin(ms, of, length), once it knows how long the clip is. */
        void play(File clip, long ms, long of, Heard heard);
        /** The same with a file that is still being written, so the first word does not wait for the last one. */
        void stream(Early clip, long ms, long of, Heard heard);
        /** Where it is in the clip, in milliseconds, or -1 when nothing plays. Any thread. */
        long at();
        /** Silent at once, as far as another thread than main can do that. close() follows on main. */
        void hush();
        /** Silent at once. No answer comes after it. Safe to call twice. */
        void close();
    }

    interface Heard {
        /** How long the clip is, in milliseconds, zero or less when the player does not know, and where in it the sound begins. */
        void started(long ms, long from);
        void done();
        /** The file is no sound that can be played. It is deleted. */
        void broken();
        /** The player cannot go on, and that says nothing about the file. It stays. */
        void failed();
    }

    /** A sound file that grows: HEAD bytes, then samples of 16 bits. Written by the source on main, read by the player on any thread. */
    static final class Early {
        static final int HEAD = 44;
        final String name;  // As that of the whole file, up to the dot.
        final int rate, channels;
        volatile File file;
        volatile long size = -1;  // Of the whole file, once it is whole.
        volatile boolean failed;

        Early(String name, File file, int rate, int channels) {
            this.name = name;
            this.file = file;
            this.rate = rate;
            this.channels = channels;
        }

        /** The place of a moment in the file, always at the start of a sample. */
        long byteAt(long ms) { return HEAD + ms * rate / 1000 * 2 * channels; }

        /** The length in milliseconds, or 0 while nobody knows. */
        long length() {
            long s = size;
            return s < HEAD ? 0 : (s - HEAD) * 1000 / (2L * channels * rate);
        }
    }

    /** Where the clips come from. Asked on main, answers on any thread, in order. */
    interface Source {
        void open(String lang, Speaker.Opened done);
        /** The sound of a text. The code is empty when all is well. The name of the file, up to the dot, stands for exactly this sound. */
        void clip(String text, Cloud.Clip to);
        /** The clip of a text that was asked for, whole or not, or null when it can only be played as a whole. On main. */
        Early early(String text);
        /** This clip cannot be played. */
        void broken(File clip);
        /** Whether it may go on when the app has left the screen. */
        default boolean dark() { return false; }
        /** Any thread. */
        void end();
        /** When it cannot even start: whether the voice of the device may do it instead. */
        boolean spare();
    }

    /** What else may want the speaker: focus and headphones, with the rules of the voice of the device. Tells Speaker.Events itself. */
    interface Sound {
        void watch();
        boolean take();
        void close();
    }

    /** For a source that looks after the sound itself. */
    static final Sound NONE = new Sound() {
        @Override public void watch() { }
        @Override public boolean take() { return true; }
        @Override public void close() { }
    };

    /** The main thread: now, when already there, else in order. Or after a while. */
    interface Main extends Executor { void after(long ms, Runnable r); }

    /** How long a player may take to begin, and how much longer than the clip it may play, before it counts as dead. */
    private static final int MARGIN = 10000;
    /** How long the voice of the device may take for one file before Android speaks by itself, which starts sooner. Google has limits of its own. */
    static final int SLOW = 15000;
    /** For a clip of unknown length. No piece of LIMIT letters takes longer. */
    private static final int LONGEST = 180000;

    /** The piece that is spoken and two more. The page hands over no more either, but here a mistake would cost money. */
    private static final int ASK = 3;
        /** A reading that goes on begins this much earlier, because half a word is hard to follow. */
    static final int BACK = 300;

    /** Where a clip begins that was left at ms, when it was as long as of (0: that was not known yet, and below 0: it was another sound). The same text can come out a little longer or shorter the next time, or much, when a speech app has a speed of its own. */
    static long begin(long ms, long of, long length) {
        if (of == 0) of = length;
        if (ms <= 0 || of < 0 || length <= 0 || ms > of) return 0;
        return Math.max(0, Math.round((double) ms * length / of) - BACK);
    }

    private static final class Piece {
        final String id, text, key;  // key: the name of the clip, a dot, and its length.
        final long ms;
        boolean asked;
        String code;  // Null until there is an answer, then empty or why there is no clip.
        File clip;

        Piece(String id, String text, long ms, String key) {
            this.id = id;
            this.text = text;
            this.ms = ms;
            this.key = key;
        }
    }

    private static final class Now {
        final String id, name;
        final long length;
        final Early early;  // Null when the file was whole.
        volatile boolean over;

        Now(String id, String name, long length, Early early) {
            this.id = id;
            this.name = name;
            this.length = Math.max(0, length);
            this.early = early;
        }

        long length() { return early == null ? length : early.length(); }
    }

    private final Source source;
    private final Sound sound;
    private final Player player;
    private final Speaker.Events events;
    private final Main main;
    private volatile boolean closed;
    private volatile Now now;  // The piece that is heard, from its first sound to that of the next one.

    // Main only from here on.
    private final ArrayDeque<Piece> queue = new ArrayDeque<>();
    private boolean playing;
    private Piece waiting;  // The last one that had to be waited for.
    private int watch;  // Counts the limits of time. Only the last one is in force.

    ClipVoice(Source source, Sound sound, Player player, Speaker.Events events, Main main) {
        this.source = source;
        this.sound = sound;
        this.player = player;
        this.events = events;
        this.main = main;
    }

    private void later(Runnable r) { main.execute(() -> { if (!closed) r.run(); }); }

    /** Without Google the voice of the device starts from the beginning. Without that voice or without the sound, nothing can be heard at all. */
    @Override public void open(String lang, Speaker.Opened done) {
        later(() -> {
            sound.watch();
            source.open(lang, (code, voice, limit) -> later(() -> {
                if (!code.isEmpty()) {
                    finish();
                    if (source.spare()) events.fallback("", code); else done.result(code, "", 0);
                } else if (sound.take()) {
                    done.result("", voice, limit);
                } else {
                    finish();
                    done.result("engine", "", 0);
                }
            }));
        });
    }

    @Override public void say(String id, String text, long ms, String key) {
        later(() -> {
            queue.add(new Piece(id, text, ms, key));
            next();
        });
    }

    @Override public boolean dark() { return source.dark(); }

    @Override public Speaker.Mark at() {
        Now n = now;
        if (n == null) return null;
        long ms = player.at(), length = n.length();
        if (n.over) ms = length;  // Looked at last: it may have ended in between.
        return ms < 0 || now != n || n.over && length == 0 ? null : new Speaker.Mark(n.id, ms, n.name + "." + length);
    }

    private static String key(File clip) {
        String n = clip.getName();
        int dot = n.lastIndexOf('.');
        return dot < 0 ? n : n.substring(0, dot);
    }

    private void next() {
        int n = 0;
        for (final Piece p : queue) {
            if (n++ == ASK) break;
            if (p.asked) continue;
            p.asked = true;
            source.clip(p.text, (code, clip) -> later(() -> {
                p.code = code;
                p.clip = clip;
                next();
            }));
        }
        final Piece p = queue.peek();
        if (playing || p == null) return;
        final Early early = p.code == null || p.code.isEmpty() ? source.early(p.text) : null;
        if (p.code == null && early == null) {  // Its turn has come, and there is no sound yet.
            if (waiting != p && !source.spare()) {
                waiting = p;
                main.after(SLOW, () -> { if (!closed && p.code == null && queue.peek() == p) give(p, "file"); });
            }
            return;
        }
        if (early == null && !p.code.isEmpty()) {
            give(p, p.code);
            return;
        }
        playing = true;
        final String key = early == null ? key(p.clip) : early.name;
        final Heard heard = new Heard() {
            private boolean over;  // A clip has one end, whatever the player says after it.

            @Override public void started(long ms, long from) {
                if (closed || over) return;
                limit(this, MARGIN + (ms > 0 ? ms - from : LONGEST));
                now = new Now(p.id, key, ms, early);
                events.started(p.id, from);
            }

            @Override public void done() {
                if (closed || over) return;
                over = true;
                playing = false;
                watch++;
                if (now != null) now.over = true;
                queue.poll();
                events.done(p.id);
                if (!closed) next();
            }

            @Override public void broken() {
                if (closed || over) return;
                over = true;
                if (p.clip != null) source.broken(p.clip);
                give(p, "damaged");
            }

            @Override public void failed() {
                if (closed || over) return;
                over = true;
                give(p, "player");
            }
        };
        limit(heard, MARGIN);
        long of = -1;
        if (p.key != null && p.key.startsWith(key + ".")) try { of = Long.parseLong(p.key.substring(key.length() + 1)); } catch (NumberFormatException damaged) { }
        try { if (early == null) player.play(p.clip, p.ms, of, heard); else player.stream(early, p.ms, of, heard); } catch (RuntimeException e) { heard.failed(); }
    }

    /** A player that says nothing more would leave the reading silent for good. After this time the voice of the device goes on. */
    private void limit(Heard heard, long ms) {
        final int mine = ++watch;
        main.after(ms, () -> { if (mine == watch) heard.failed(); });
    }

    private void give(Piece p, String code) {
        finish();
        events.fallback(p.id, code);
    }

    /** Nothing more is sent from here on, also when main is busy. */
    @Override public void close() {
        closed = true;
        player.hush();  // Main can be busy with a speech app that takes its time.
        main.execute(player::close);  // Silence first. A speech app can take its time to stop.
        source.end();
        main.execute(this::finish);
    }

    private void finish() {
        closed = true;
        queue.clear();
        player.close();
        source.end();
        sound.close();
    }
}
