package io.github.abe238.reader;

import io.github.abe238.reader.net.Cloud;

import java.io.File;
import java.util.ArrayDeque;
import java.util.concurrent.Executor;

/**
 * Speaker.Engine on the Google voice. It knows no Android class: the clips come from Cloud, the sound from a Player and a Sound.
 * A piece that cannot be had is reported when its turn comes and not before, so everything ahead of it is heard first. With that this
 * engine is over: it plays nothing more, asks for nothing more, and the voice of the device goes on at the first letter of that piece.
 * Every method may be called from any thread. The work runs on main, in order, and events are sent from there with no lock held.
 */
final class CloudVoice implements Speaker.Engine {
    /** Plays one clip at a time. Called on main, and answers on main. */
    interface Player {
        void play(File clip, Heard heard);
        /** Silent at once. No answer comes after it. Safe to call twice. */
        void close();
    }

    interface Heard {
        /** How long the clip is, in milliseconds. Zero or less when the player does not know. */
        void started(long ms);
        void done();
        /** The file is no sound that can be played. It is deleted. */
        void broken();
        /** The player cannot go on, and that says nothing about the file. It stays. */
        void failed();
    }

    /** What else may want the speaker: focus and headphones, with the rules of the voice of the device. Tells Speaker.Events itself. */
    interface Sound {
        void watch();
        boolean take();
        void close();
    }

    /** The main thread: now, when already there, else in order. Or after a while. */
    interface Main extends Executor { void after(long ms, Runnable r); }

    /** How long a player may take to begin, and how much longer than the clip it may play, before it counts as dead. */
    private static final int MARGIN = 10000;
    /** For a clip of unknown length. No piece of LIMIT letters takes longer. */
    private static final int LONGEST = 180000;

    /** The piece that is spoken and two more. The page hands over no more either, but here a mistake would cost money. */
    private static final int ASK = 3;
    /** In UTF-16 units. Three bytes each at most, so a piece stays well below the 5000 bytes of a request. */
    static final int LIMIT = 1200;

    private static final class Piece {
        final String id, text;
        boolean asked;
        String code;  // Null until there is an answer, then empty or why there is no clip.
        File clip;

        Piece(String id, String text) {
            this.id = id;
            this.text = text;
        }
    }

    private final Cloud cloud;
    private final String book;
    private final Sound sound;
    private final Player player;
    private final Speaker.Events events;
    private final Main main;
    private volatile boolean closed;
    private volatile Cloud.Reading reading;  // Made on main. close() ends it from any thread.

    // Main only from here on.
    private final ArrayDeque<Piece> queue = new ArrayDeque<>();
    private boolean playing;
    private int watch;  // Counts the limits of time. Only the last one is in force.

    CloudVoice(Cloud cloud, String book, Sound sound, Player player, Speaker.Events events, Main main) {
        this.cloud = cloud;
        this.book = book;
        this.sound = sound;
        this.player = player;
        this.events = events;
        this.main = main;
    }

    private void later(Runnable r) { main.execute(() -> { if (!closed) r.run(); }); }

    /** Without Google the voice of the device starts from the beginning. Without the sound, nothing can be heard at all. */
    @Override public void open(String lang, Speaker.Opened done) {
        later(() -> {
            sound.watch();
            final Cloud.Reading r = reading = cloud.begin(book);
            if (closed) {  // close() came in between, and may have found no reading to end.
                r.end();
                return;
            }
            r.voice(lang, (code, voice) -> later(() -> {
                if (!code.isEmpty()) {
                    finish();
                    events.fallback("", code);
                } else if (sound.take()) {
                    done.result("", voice, LIMIT);
                } else {
                    finish();
                    done.result("engine", "", 0);
                }
            }));
        });
    }

    @Override public void say(String id, String text) {
        later(() -> {
            queue.add(new Piece(id, text));
            next();
        });
    }

    private void next() {
        int n = 0;
        for (final Piece p : queue) {
            if (n++ == ASK) break;
            if (p.asked) continue;
            p.asked = true;
            reading.clip(p.text, (code, clip) -> later(() -> {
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
        playing = true;
        final Heard heard = new Heard() {
            private boolean over;  // A clip has one end, whatever the player says after it.

            @Override public void started(long ms) {
                if (closed || over) return;
                limit(this, MARGIN + (ms > 0 ? ms : LONGEST));
                events.started(p.id);
            }

            @Override public void done() {
                if (closed || over) return;
                over = true;
                playing = false;
                watch++;
                queue.poll();
                events.done(p.id);
                if (!closed) next();
            }

            @Override public void broken() {
                if (closed || over) return;
                over = true;
                reading.broken(p.clip);
                give(p, "damaged");
            }

            @Override public void failed() {
                if (closed || over) return;
                over = true;
                give(p, "player");
            }
        };
        limit(heard, MARGIN);
        try { player.play(p.clip, heard); } catch (RuntimeException e) { heard.failed(); }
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
        Cloud.Reading r = reading;
        if (r != null) r.end();
        main.execute(this::finish);
    }

    private void finish() {
        closed = true;
        queue.clear();
        if (reading != null) reading.end();
        player.close();
        sound.close();
    }
}
