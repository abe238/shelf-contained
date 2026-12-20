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
        void started();
        void done();
        /** The file is no sound that can be played. */
        void broken();
    }

    /** What else may want the speaker: focus and headphones, with the rules of the voice of the device. Tells Speaker.Events itself. */
    interface Sound {
        void watch();
        boolean take();
        void close();
    }

    /** The voice of the device has to go on at the first letter of this piece. The code says why, for the person. */
    interface Fallback { void at(String id, String code); }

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
    private final Fallback fallback;
    private final Executor main;
    private volatile boolean closed;

    // Main only from here on.
    private Cloud.Reading reading;
    private final ArrayDeque<Piece> queue = new ArrayDeque<>();
    private boolean playing;

    CloudVoice(Cloud cloud, String book, Sound sound, Player player, Speaker.Events events, Fallback fallback, Executor main) {
        this.cloud = cloud;
        this.book = book;
        this.sound = sound;
        this.player = player;
        this.events = events;
        this.fallback = fallback;
        this.main = main;
    }

    private void later(Runnable r) { main.execute(() -> { if (!closed) r.run(); }); }

    /** The code of a failure goes to done, and the voice of the device can start from the beginning. */
    @Override public void open(String lang, Speaker.Opened done) {
        later(() -> {
            sound.watch();
            reading = cloud.begin(book);
            reading.voice(lang, (code, voice) -> later(() -> {
                String no = !code.isEmpty() ? code : sound.take() ? "" : "engine";
                if (!no.isEmpty()) finish();
                done.result(no, no.isEmpty() ? voice : "", no.isEmpty() ? LIMIT : 0);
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
        player.play(p.clip, new Heard() {
            @Override public void started() { if (!closed) events.started(p.id); }

            @Override public void done() {
                if (closed) return;
                playing = false;
                queue.poll();
                events.done(p.id);
                if (!closed) next();
            }

            @Override public void broken() {
                if (closed) return;
                reading.broken(p.clip);
                give(p, "damaged");
            }
        });
    }

    private void give(Piece p, String code) {
        finish();
        fallback.at(p.id, code);
    }

    @Override public void close() {
        closed = true;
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
