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
        /** Begins at the moment from, in milliseconds, or at 0 when the clip is not that long. */
        void play(File clip, long from, Heard heard);
        /** Where it is in the clip, in milliseconds, or -1 when nothing plays. Any thread. */
        long at();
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

    /** Where the clips come from. Asked on main, answers on any thread, in order. */
    interface Source {
        void open(String lang, Speaker.Opened done);
        /** The sound of a text. The code is empty when all is well, and the clip is null when there is nothing to hear in it. The name of the file, up to the dot, stands for exactly this sound. */
        void clip(String text, Cloud.Clip to);
        /** This clip cannot be played. */
        void broken(File clip);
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
    /** For a clip of unknown length. No piece of LIMIT letters takes longer. */
    private static final int LONGEST = 180000;

    /** The piece that is spoken and two more. The page hands over no more either, but here a mistake would cost money. */
    private static final int ASK = 3;
        /** A reading that goes on begins this much earlier, because half a word is hard to follow. */
    static final int BACK = 300;

    private static final class Piece {
        final String id, text, key;
        final long from;
        boolean asked;
        String code;  // Null until there is an answer, then empty or why there is no clip.
        File clip;

        Piece(String id, String text, long from, String key) {
            this.id = id;
            this.text = text;
            this.from = from;
            this.key = key;
        }
    }

    private final Source source;
    private final Sound sound;
    private final Player player;
    private final Speaker.Events events;
    private final Main main;
    private volatile boolean closed;
    private volatile Speaker.Mark now;  // The piece that is heard, from its first sound to that of the next one. ms is its length when it is over, else -1.

    // Main only from here on.
    private final ArrayDeque<Piece> queue = new ArrayDeque<>();
    private boolean playing;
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

    @Override public Speaker.Mark at() {
        Speaker.Mark m = now;
        if (m == null || m.ms >= 0) return m;
        long ms = player.at();
        return ms < 0 ? null : new Speaker.Mark(m.id, ms, m.key);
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
        if (playing || p == null || p.code == null) return;
        if (!p.code.isEmpty()) {
            give(p, p.code);
            return;
        }
        if (p.clip == null) {  // Nothing to hear.
            queue.poll();
            events.started(p.id, 0);
            events.done(p.id);
            if (!closed) next();
            return;
        }
        playing = true;
        final String key = key(p.clip);
        final Heard heard = new Heard() {
            private boolean over;  // A clip has one end, whatever the player says after it.
            private long length;

            @Override public void started(long ms, long from) {
                if (closed || over) return;
                length = ms;
                limit(this, MARGIN + (ms > 0 ? ms - from : LONGEST));
                now = new Speaker.Mark(p.id, -1, key);
                events.started(p.id, from);
            }

            @Override public void done() {
                if (closed || over) return;
                over = true;
                playing = false;
                watch++;
                now = length > 0 ? new Speaker.Mark(p.id, length, key) : null;
                queue.poll();
                events.done(p.id);
                if (!closed) next();
            }

            @Override public void broken() {
                if (closed || over) return;
                over = true;
                source.broken(p.clip);
                give(p, "damaged");
            }

            @Override public void failed() {
                if (closed || over) return;
                over = true;
                give(p, "player");
            }
        };
        limit(heard, MARGIN);
        try { player.play(p.clip, key.equals(p.key) ? Math.max(0, p.from - BACK) : 0, heard); } catch (RuntimeException e) { heard.failed(); }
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
        source.end();
        main.execute(this::finish);
    }

    private void finish() {
        closed = true;
        queue.clear();
        source.end();
        player.close();
        sound.close();
    }
}
