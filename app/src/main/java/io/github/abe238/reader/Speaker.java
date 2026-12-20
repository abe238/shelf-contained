package io.github.abe238.reader;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Reads aloud for the page, one session at a time. The page cuts the book into short pieces and hands them over; this class only
 * keeps the order of events and the states, and knows no Android class, so every rule here runs in a unit test against a fake engine.
 * Nothing is created before the first start(). Every method may be called from any thread.
 *
 * Every answer goes to the Sink as one JSON object. "s" is the session it belongs to, and the page ignores any other:
 * {s, ready, max, voice}, {s, fail: no_engine|no_voice|network_only|engine}, {s, start: id}, {s, done: id}, {s, err: id}, {s, stopped: why}.
 */
final class Speaker {
    interface Sink { void event(String json); }

    /** What an engine reports. Any thread, and possibly before the call that caused it returns. */
    interface Events {
        void started(String id);
        void done(String id);
        void failed(String id);
        /** Something else wants the speaker, or the sound path changed: reason is focus or noisy. */
        void interrupted(String reason);
    }

    /** Answers once open() is over. The code is empty when all is well, else no_engine, no_voice or network_only. */
    interface Opened { void result(String code, String voice, int limit); }

    interface Engine {
        /** Starts the engine and picks a voice that works without a connection. Any thread, any later thread for the answer. */
        void open(String lang, Opened done);
        /** Queues one piece after the ones before it. */
        void say(String id, String text);
        /** Stops at once, drops what is queued, and lets go of everything. Safe to call twice and before open() is over. */
        void close();
    }

    interface Factory { Engine make(Events events); }

    private final Factory factory;
    private final Sink sink;
    private Engine engine;
    private int session;
    private boolean ready;
    private int limit;

    Speaker(Factory factory, Sink sink) {
        this.factory = factory;
        this.sink = sink;
    }

    /** Opens an engine for a book language such as en or pt-BR (empty: the language of the device). Returns the number of the new session. */
    synchronized int start(String lang) {
        release();
        final int mine = ++session;
        ready = false;
        engine = factory.make(new Events() {
            @Override public void started(String id) { tell(mine, "start", id, true); }
            @Override public void done(String id) { tell(mine, "done", id, true); }
            @Override public void failed(String id) { tell(mine, "err", id, true); }
            @Override public void interrupted(String reason) { stopSession(mine, reason); }
        });
        engine.open(lang == null ? "" : lang, (code, voice, max) -> opened(mine, code, voice, max));
        return mine;
    }

    /** Queues a piece. A piece the engine could not take whole is refused, never cut. */
    synchronized void say(int s, String id, String text) {
        if (s != session || !ready || engine == null) return;
        if (text == null || text.isEmpty() || text.length() > limit) { tell(s, "err", id, true); return; }
        engine.say(id, text);
    }

    /** Stops, whatever the reason, and releases the engine. The page hears {stopped: reason} if a session was going. */
    synchronized void stop(String reason) {
        if (engine != null) stopSession(session, reason);
    }

    synchronized boolean active() { return engine != null; }

    private synchronized void opened(int s, String code, String voice, int max) {
        if (s != session || engine == null) return;  // Stopped or replaced while the engine was starting.
        if (!code.isEmpty()) {
            release();
            send(s, "fail", code);
            return;
        }
        ready = true;
        limit = max;
        try { sink.event(new JSONObject().put("s", s).put("ready", true).put("max", max).put("voice", voice).toString()); }
        catch (JSONException never) { }
    }

    private synchronized void stopSession(int s, String reason) {
        if (s != session || engine == null) return;
        release();
        send(s, "stopped", reason);
    }

    private synchronized void tell(int s, String key, String id, boolean needsReady) {
        if (s != session || engine == null || (needsReady && !ready)) return;  // A late answer of an engine that was let go.
        send(s, key, id);
    }

    private void send(int s, String key, String value) {
        try { sink.event(new JSONObject().put("s", s).put(key, value).toString()); }
        catch (JSONException never) { }
    }

    private void release() {
        Engine e = engine;
        engine = null;
        ready = false;
        if (e != null) e.close();
    }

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
     * The book's text may only go to a voice that works on this device alone. A voice of the right language and country comes first.
     * The result does not depend on the order of the list.
     */
    static Pick pick(List<Voice> all, String tag) {
        Locale parsed = Locale.forLanguageTag(tag == null ? "" : tag.trim().replace('_', '-'));
        final Locale want = parsed.getLanguage().isEmpty() ? Locale.getDefault() : parsed;  // No language, or und, which the page treats as English too.
        List<Voice> same = new ArrayList<>();
        boolean online = false;
        for (Voice v : all) {
            if (!sameLanguage(v.lang, want.getLanguage())) continue;
            if (v.network) online = true;
            else if (!v.missing) same.add(v);
        }
        if (same.isEmpty()) return new Pick(null, online ? "network_only" : "no_voice");
        Collections.sort(same, (a, b) -> {
            int x = (b.country.equalsIgnoreCase(want.getCountry()) ? 1 : 0) - (a.country.equalsIgnoreCase(want.getCountry()) ? 1 : 0);
            return x != 0 ? x : a.name.compareTo(b.name);
        });
        return new Pick(same.get(0).name, "");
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
