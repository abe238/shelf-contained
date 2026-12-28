package io.github.abe238.reader;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Reads aloud for the page, one session at a time. The page cuts the book into short pieces and hands them over; this class only
 * keeps the order of events and the states, and knows no Android class, so every rule here runs in a unit test against a fake engine.
 * Nothing is created before the first start(). Every method may be called from any thread.
 * It starts only while a book is open and the app is on the screen, and goes on without the screen only as goesOn() says. All of that is kept here, under the same lock as the session, so a start
 * that comes late finds the door shut. Engines are always closed outside the lock, because letting go of one can take a while.
 *
 * Every answer goes to the Sink as one JSON object. "s" is the session it belongs to, and the page ignores any other:
 * {s, ready, max, voice}, {s, fail: no_engine|no_voice|network_only|engine}, {s, start: id, ms}, {s, done: id}, {s, err: id}, {s, stopped: why, id, ms, key},
 * {s, fallback: code, id}: the Google voice can go no further, and the voice of the device has to go on at the first letter of that piece, or from the start when id is empty.
 * ms is where in the sound of the piece it began or ended, and key names that sound. They are left out when nobody knows them.
 */
class Speaker {
    interface Sink {
        void event(String json);
        /** A session came or went, so dark() may have another answer. Any thread, with the lock held: only pass it on. */
        default void changed() { }
    }

    /** What an engine reports. Any thread, and possibly before the call that caused it returns. */
    interface Events {
        /** ms: how far into the piece it began, 0 for its first letter. */
        void started(String id, long ms);
        void done(String id);
        void failed(String id);
        /** Something else wants the speaker, or the sound path changed: reason is focus or noisy. */
        void interrupted(String reason);
        /** This engine is over, and the voice of the device has to go on at this piece, or from the start when there is no id. */
        void fallback(String id, String code);
    }

    /** Answers once open() is over. The code is empty when all is well, else no_engine, no_voice or network_only. */
    interface Opened { void result(String code, String voice, int limit); }

    /** A moment in the sound of one piece. The key stands for the exact sound: text, voice and speed. With another key, ms means nothing. */
    static final class Mark {
        final String id, key;
        final long ms;

        Mark(String id, long ms, String key) {
            this.id = id;
            this.ms = ms;
            this.key = key;
        }
    }

    interface Engine {
        /** Starts the engine and picks a voice that works without a connection. Any thread, any later thread for the answer. */
        void open(String lang, Opened done);
        /** Queues one piece after the ones before it. It begins at the moment ms when its sound is the one that key names, and else at its first letter. */
        void say(String id, String text, long ms, String key);
        /** Whether it may go on when the app has left the screen. The Google voice may not: leaving the app ends all that it sends. */
        default boolean dark() { return false; }
        /** Where the sound is now, or null when that is not known. Any thread, and it waits for no other. */
        Mark at();
        /** Stops, drops what is queued, and lets go of everything. Returns at once. Safe to call twice, and before or during open(), which then does nothing more. */
        void close();
    }

    /** What a session reads with: the best there is, the voice of the device from sound files, or that voice as Android speaks it. */
    static final int BEST = 0, DEVICE = 1, PLAIN = 2;

    private static final int AFTER_MS = 2000;
    /** How long after its time the sleep timer of the page is taken for asleep itself, and how long no news of the voice is still normal when nobody can see the page. */
    static final int LATE_MS = 3000, SILENT_MS = 180_000;

    interface Factory { Engine make(Events events, int how); }

    private final Factory factory;
    private final Sink sink;
    private Engine engine;
    private int session;
    private boolean ready;
    private long ended;  // When the last session was over, or 0.
    private int limit;
    private final LinkedHashSet<String> out = new LinkedHashSet<>();  // The pieces that are not over, in order.
    private boolean onScreen, bookOpen;
    private boolean fallen;  // A voice gave up, and the page has not gone on with the next one yet. A stop in between holds for that one too.
    private boolean held;  // ReadingService keeps the app awake.
    private long due, news;  // When the sleep timer is over, or 0. When the voice was last heard of.
    private String last = "";  // Where the session ended by itself. A Stop can come before the page has heard of that.

    Speaker(Factory factory, Sink sink) {
        this.factory = factory;
        this.sink = sink;
    }

    /** The app came on the screen, or left it. Leaving ends the reading, unless goesOn(). No other can start until the app is back. */
    void screen(boolean on) {
        Engine e;
        synchronized (this) { onScreen = on; news = now(); e = on || goesOn() ? null : end("screen"); }
        shut(e);
    }

    /** ReadingService holds the app, or lets go of it. */
    void held(boolean on) {
        Engine e;
        synchronized (this) { held = on; e = on || onScreen ? null : end("screen"); }
        shut(e);
    }

    synchronized boolean dark() { return engine != null && engine.dark(); }

    /** Whether the reading goes on without the screen. */
    synchronized boolean goesOn() { return held && dark(); }

    /** The sleep timer: ends the reading after ms, 0 for never. The page has a timer of its own, but Android may hold back the timers of a page that nobody sees. */
    synchronized void until(long ms) { due = ms > 0 ? now() + ms : 0; }

    /** Every few seconds from ReadingService, on a thread that waits for nothing. Ends what the page or the engine should have ended or gone on with. */
    void tick() {
        Engine e;
        synchronized (this) {
            long t = now();
            e = engine == null ? null : due != 0 && t - due >= LATE_MS ? end("timer") : !onScreen && t - news >= SILENT_MS ? end("screen") : null;
        }
        shut(e);
    }

    /** A book was opened, or closed. The same rule. */
    void book(boolean open) {
        Engine e;
        synchronized (this) { bookOpen = open; e = open ? null : end("book"); }
        shut(e);
    }

    /** Opens an engine for a book language such as en or pt-BR (empty: the language of the device). Returns the number of the new session, or 0 when nothing may be read now. */
    int start(String lang, int how) {
        Engine old, e;
        int mine;
        synchronized (this) {
            if (!onScreen || !bookOpen || how != BEST && !fallen) return 0;
            fallen = false;
            old = drop();
            last = "";
            news = now();
            mine = ++session;
            e = engine = factory.make(new Events() {
                @Override public void started(String id, long ms) { began(mine, id, ms); }
                @Override public void done(String id) { over(mine, id); }
                @Override public void failed(String id) { fault(mine, id); }
                @Override public void interrupted(String reason) { stopSession(mine, reason); }
                @Override public void fallback(String id, String code) { giveUp(mine, id, code); }
            }, how);
            sink.changed();
        }
        shut(old);
        e.open(lang == null ? "" : lang, (code, voice, max) -> opened(mine, code, voice, max));
        return mine;
    }

    /** Queues a piece. A piece the engine could not take whole is refused, never cut, and that ends the session like any fault. */
    void say(int s, String id, String text, long ms, String key) {
        Engine e;
        synchronized (this) {
            if (s != session || !ready || engine == null) return;
            e = engine;
            out.add(id);
        }
        if (text == null || text.isEmpty() || text.length() > limit) fault(s, id); else e.say(id, text, ms, key);
    }

    /** Stops, whatever the reason, and releases the engine. The page hears {stopped: reason} if a session was going. Gives back where it was, as at() does. */
    String stop(String reason) {
        Engine e;
        String at;
        synchronized (this) { at = engine == null ? last : at(); e = end(reason); }
        shut(e);
        return at;
    }

    /** The moment that is heard now, as {id, ms, key}, or an empty text. */
    synchronized String at() {
        Mark m = engine == null || !ready ? null : engine.at();
        return m == null ? "" : put(new JSONObject(), m).toString();
    }

    private static JSONObject put(JSONObject o, Mark m) {
        try { if (m != null) o.put("id", m.id).put("ms", m.ms).put("key", m.key); }
        catch (JSONException never) { }
        return o;
    }

    synchronized boolean active() { return engine != null; }

    /** The volume buttons belong to the voice while it reads and for a moment after. Whoever wanted it softer when it stopped does not want another page. */
    synchronized boolean hasButtons() { return engine != null || ended != 0 && now() - ended < AFTER_MS; }

    long now() { return System.nanoTime() / 1_000_000; }

    private void opened(int s, String code, String voice, int max) {
        Engine e = null;
        synchronized (this) {
            if (s != session || engine == null) return;  // Stopped or replaced while the engine was starting.
            if (!code.isEmpty()) {
                e = drop();
                send(s, "fail", code);
            } else {
                ready = true;
                limit = max;
                try { sink.event(new JSONObject().put("s", s).put("ready", true).put("max", max).put("voice", voice).toString()); }
                catch (JSONException never) { }
            }
        }
        shut(e);
    }

    private void stopSession(int s, String reason) {
        Engine e;
        synchronized (this) { e = s == session && engine != null ? end(reason) : null; }
        shut(e);
    }

    private void giveUp(int s, String id, String code) {
        Engine e;
        synchronized (this) {
            if (s != session || engine == null) return;
            e = drop();
            fallen = true;
            try { sink.event(new JSONObject().put("s", s).put("fallback", code).put("id", id).toString()); }
            catch (JSONException never) { }
        }
        shut(e);
    }

    private synchronized void over(int s, String id) {
        if (s != session || !ready) return;
        news = now();
        if (out.contains(id)) for (Iterator<String> i = out.iterator(); i.hasNext(); ) {
            String first = i.next();
            i.remove();  // With the ones before it. An engine that forgot to report one will not say it any more.
            if (first.equals(id)) break;
        }
        send(s, "done", id);
    }

    /** A piece failed. The engine goes before the page hears of it, or the pieces that wait would still be spoken. A late fault of a piece that is over is none. */
    private void fault(int s, String id) {
        Engine e;
        synchronized (this) {
            if (s != session || !ready || !out.contains(id)) return;
            e = drop();
            send(s, "err", id);
        }
        shut(e);
    }

    private synchronized void began(int s, String id, long ms) {
        if (s != session || !ready) return;  // A late answer of an engine that was let go.
        news = now();
        try { sink.event(new JSONObject().put("s", s).put("start", id).put("ms", ms).toString()); }
        catch (JSONException never) { }
    }

    private void send(int s, String key, String value) {
        try { sink.event(new JSONObject().put("s", s).put(key, value).toString()); }
        catch (JSONException never) { }
    }

    /** Ends the session, with the lock held. The engine it gives back, if any, has to be shut without the lock. */
    private Engine end(String reason) {
        fallen = false;
        Mark m = engine == null || !ready ? null : engine.at();
        if (m != null) last = put(new JSONObject(), m).toString();
        Engine e = drop();
        if (e != null) try { sink.event(put(new JSONObject().put("s", session).put("stopped", reason), m).toString()); }
        catch (JSONException never) { }
        return e;
    }

    private Engine drop() {
        Engine e = engine;
        if (e != null) ended = now();
        engine = null;
        ready = false;
        out.clear();
        if (e != null) sink.changed();
        return e;
    }

    private static void shut(Engine e) { if (e != null) e.close(); }

    // ---- choosing a voice

    /** One voice of an engine, as far as the choice needs it. A missing one is listed but still has to be downloaded. */
    static final class Voice {
        final String name, lang, country;
        final boolean network, missing;

        Voice(String name, String lang, String country, boolean network, boolean missing) {
            this.name = name;
            this.lang = lang == null ? "" : lang;
            this.country = country == null ? "" : country;
            this.network = network;
            this.missing = missing;
        }
    }

    /** The name of the voice to use, or the reason there is none: no_voice, or network_only when the language has only voices that send the text away. */
    static final class Pick {
        final String name, code;

        Pick(String name, String code) {
            this.name = name;
            this.code = code;
        }
    }

    /**
     * The book's text may only go to a voice that works on this device alone. Of those that speak the language, the voice the person chose in the
     * settings (preferred) comes first, then the country of the book, then the country of the device, then the name.
     * The result does not depend on the order of the list.
     */
    static Pick pick(List<Voice> all, String tag, String preferred, Locale device) {
        Locale parsed = Locale.forLanguageTag(tag == null ? "" : tag.trim().replace('_', '-'));
        final Locale want = parsed.getLanguage().isEmpty() ? device : parsed;  // No language, or und, which the page treats as English too.
        List<Voice> same = new ArrayList<>();
        boolean online = false;
        for (Voice v : all) {
            if (!sameLanguage(v.lang, want.getLanguage())) continue;
            if (v.network) online = true;
            else if (!v.missing) same.add(v);
        }
        if (same.isEmpty()) return new Pick(null, online ? "network_only" : "no_voice");
        final String book = country(want.getCountry()), here = country(device.getCountry());
        Collections.sort(same, (a, b) -> {
            int x = rank(a, preferred, book, here) - rank(b, preferred, book, here);
            return x != 0 ? x : a.name.compareTo(b.name);
        });
        return new Pick(same.get(0).name, "");
    }

    private static int rank(Voice v, String preferred, String book, String here) {
        String c = country(v.country);
        return v.name.equals(preferred) ? 0 : c.isEmpty() ? 3 : c.equals(book) ? 1 : c.equals(here) ? 2 : 3;
    }

    /** US and USA are one country. */
    private static String country(String c) {
        try { return new Locale("", c).getISO3Country().toUpperCase(Locale.ROOT); }
        catch (java.util.MissingResourceException unknown) { return c.toUpperCase(Locale.ROOT); }  // Three letters already, or a number.
    }

    /** en and eng are one language. Engines are not agreed on which of the two they name. */
    private static boolean sameLanguage(String a, String b) {
        a = a.toLowerCase(Locale.ROOT);
        b = b.toLowerCase(Locale.ROOT);
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        try { return new Locale(a).getISO3Language().equals(new Locale(b).getISO3Language()); }
        catch (java.util.MissingResourceException unknown) { return false; }
    }
}
