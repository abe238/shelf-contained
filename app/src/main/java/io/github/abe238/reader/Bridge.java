package io.github.abe238.reader;

import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

/** What the page may ask for, as window.Native. Called on a thread of the WebView, never on the main one. */
final class Bridge {
    private final MainActivity app;

    Bridge(MainActivity app) { this.app = app; }

    // ---- library

    @JavascriptInterface public String library() {
        try { return new JSONObject().put("books", MainActivity.shelf.page()).put("busy", MainActivity.adding.get() > 0).toString(); }
        catch (Exception x) { MainActivity.log("library", x); return "{\"books\":[]}"; }
    }

    /** The page has drawn its first screen and can hear about new books. */
    @JavascriptInterface public void drawn() { app.runOnUiThread(() -> app.pageReady()); }

    @JavascriptInterface public void addBooks() { app.runOnUiThread(() -> app.pick()); }
    @JavascriptInterface public void addSample() { app.addSample(); }
    @JavascriptInterface public boolean removeBook(String id) {
        if (!Shelf.isId(id) || !MainActivity.shelf.remove(id)) return false;
        MainActivity.cloud.remove(id);  // What was read aloud goes with the book.
        DeviceClips.clear(app);
        return true;
    }

    // ---- the open book

    @JavascriptInterface public String open(String id) {
        if (!Shelf.isId(id) || MainActivity.shelf.get(id) == null) return "";
        try {
            Book e = app.openBook(id);
            JSONArray spine = new JSONArray(), toc = new JSONArray();
            for (Book.Item i : e.spine) spine.put(new JSONObject().put("p", i.path).put("n", i.size));
            for (Book.Toc t : e.toc) toc.put(new JSONObject().put("t", t.title).put("p", t.path).put("f", t.frag).put("d", t.depth));
            return new JSONObject().put("spine", spine).put("toc", toc).put("lang", e.lang).toString();
        } catch (Throwable t) { MainActivity.log("open", t); app.closeBook(); return ""; }
    }

    /** Opens a PDF and returns at once, with the number for its addresses, /pdf/NUMBER/..., or 0. Then calls onPdf({t, pages}) or onPdf({t, fail}). */
    @JavascriptInterface public int openPdf(String id) {
        Shelf.Entry e = Shelf.isId(id) ? MainActivity.shelf.get(id) : null;
        return e != null && e.pdf ? app.openPdf(id) : 0;
    }

    @JavascriptInterface public void closeBook() { app.closeBook(); }

    /** Looks through the whole book in the background, then calls onFound(token, results, parts that could not be read). */
    @JavascriptInterface public void search(String query, int token) { app.search(query, token); }

    // ---- read aloud. Answers come through onSpeech(event). Nothing starts before speakStart. The voice is the device's own, or the Google voice when the person turned that on.

    /** Starts the speech engine for a book language, such as en or pt-BR. Returns the number of the session, which every answer carries, or 0 when no book is open or the app is not on the screen. how: 0 the best voice there is, 1 only the device's own, 2 that one as Android speaks it, without sound files. */
    @JavascriptInterface public int speakStart(String lang, int how) { return app.speakStart(lang, how); }

    /** Queues a piece, after the answer {ready, max}. Pieces are at most max letters. It begins ms into its sound when key still names that sound, and else at its first letter. */
    @JavascriptInterface public void speakSay(int session, String id, String text, double ms, String key) { app.speaker.say(session, id, text, (long) ms, key); }

    /** Gives back the last moment, as speakAt does. */
    @JavascriptInterface public String speakStop() { return app.speaker.stop("pause"); }
    /** The moment that is heard now: {id, ms, key}, or an empty text when nothing is read or nobody knows. */
    @JavascriptInterface public String speakAt() { return app.speaker.at(); }

    /** Ends the reading after ms, when the page has not done it itself. 0: never. */
    @JavascriptInterface public void speakUntil(double ms) { app.speaker.until((long) ms); }

    /** Opens the voice settings of the device. False when there are none. */
    @JavascriptInterface public boolean chooseVoice() { return app.chooseVoice(); }

    /** Whether the voice that the page recommends runs here. It needs Android 10. */
    @JavascriptInterface public boolean voiceTip() { return android.os.Build.VERSION.SDK_INT >= 29; }

    /** What the Voices card shows about the Google voice: {on, key, used, limit, max, size, app, cert}. Never the key, only whether there is one. */
    @JavascriptInterface public String google() { return MainActivity.cloud.state(); }

    /** The characters that were sent to Google this month. */
    @JavascriptInterface public int googleUsed() { return (int) MainActivity.cloud.used(); }

    /** Opens a window of Android: on, off, key, limit, remove or clear. Or copies the SHA-1: copy. What the person decides there is not for the page, which only hears onGoogle() when something changed. */
    @JavascriptInterface public void googleAsk(String what) { app.runOnUiThread(() -> app.google.show(what)); }

    // ---- settings and the screen

    /** Whether a screen reader such as TalkBack is on. */
    @JavascriptInterface public boolean exploring() {
        android.view.accessibility.AccessibilityManager m = (android.view.accessibility.AccessibilityManager) app.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE);
        return m != null && m.isTouchExplorationEnabled();
    }

    @JavascriptInterface public String load(String key) { return app.prefs.getString("s:" + key, ""); }
    @JavascriptInterface public void store(String key, String value) {
        app.prefs.edit().putString("s:" + key, value).apply();
        app.checkSaved();
        if (key.equals("night")) app.runOnUiThread(() -> app.paper());
    }

    // ---- backup. The answers come through onBackup.

    /** Asks where to keep the file. Hears {chosen: true}, {saved: false} when nothing here can ask, or nothing when the person goes back. */
    @JavascriptInterface public void saveBackup() { app.runOnUiThread(() -> app.saveBackup()); }

    /** Writes to the chosen place. Hears {saved: true} or {saved: false}. The page makes the text only now, because Android may have ended the app while the person chose. */
    @JavascriptInterface public void writeBackup(String text) { app.runOnUiThread(() -> app.writeBackup(text)); }

    /** Asks for a file. After {picked: true, key} the page can read it once from /backup?key. */
    @JavascriptInterface public void pickBackup() { app.runOnUiThread(() -> app.pickBackup()); }

    /** The three stored texts of a restore, all or nothing. Waits until they are on the disk. */
    @JavascriptInterface public boolean storeAll(String places, String favs, String settings) {
        String[] keys = { "s:places", "s:favs", "s:settings" }, next = { places, favs, settings };
        SharedPreferences.Editor e = app.prefs.edit(), undo = app.prefs.edit();
        for (int i = 0; i < 3; i++) {
            String old = app.prefs.getString(keys[i], null);
            e.putString(keys[i], next[i]);
            if (old == null) undo.remove(keys[i]); else undo.putString(keys[i], old);
        }
        if (e.commit()) return true;
        // Android keeps the new values in memory even when the disk refused them, and a later write would save them after all.
        undo.commit();
        return false;
    }

    @JavascriptInterface public String version() { return BuildConfig.VERSION_NAME; }
    @JavascriptInterface public float room() { return app.room; }
    /** Brightness 0.01 to 1, or below zero for the device's own setting. Warmth 0 to 1. */
    @JavascriptInterface public void light(double bright, double warm) { app.runOnUiThread(() -> app.light(bright, warm)); }
    @JavascriptInterface public void fullScreen() { app.runOnUiThread(() -> app.fullScreen()); }
    /** Whether the volume buttons turn the pages of an open book. */
    @JavascriptInterface public void volumeTurns(boolean on) { app.volumeTurns = on; }
    @JavascriptInterface public void awake(boolean on) { app.runOnUiThread(() -> app.awake(on)); }

    // ---- outside

    /** Opens one of a few known addresses in the browser. False for any other name, or when there is no browser. */
    @JavascriptInterface public boolean link(String name) { return app.link(name); }

    /** Android before 7.1 does not know the certificates of many websites, so its browser refuses them. This app brings its own. */
    @JavascriptInterface public boolean oldWeb() { return android.os.Build.VERSION.SDK_INT < 25; }

    // ---- book servers. Each method returns at once, and the answers come through onNet(token, answer).

    @JavascriptInterface public boolean offline() { return MainActivity.online.offline(); }
    @JavascriptInterface public void setOffline(boolean on) { MainActivity.online.setOffline(on); }
    @JavascriptInterface public String sources() { return MainActivity.online.sources(); }
    @JavascriptInterface public boolean removeSource(String id) { return MainActivity.online.removeSource(id); }
    @JavascriptInterface public void addSource(String address, String name, String user, String pass, String token) { MainActivity.online.addSource(address, name, user, pass, token); }
    @JavascriptInterface public void browse(String source, String handle, String token) { MainActivity.online.browse(source, handle, token); }
    @JavascriptInterface public void searchSource(String source, String words, String token) { MainActivity.online.searchSource(source, words, token); }
    @JavascriptInterface public void get(String source, String handle, String token) { MainActivity.online.get(source, handle, token); }
    @JavascriptInterface public void getLink(String address, String token) { MainActivity.online.getLink(address, token); }
    @JavascriptInterface public void cancel(String token) { MainActivity.online.cancel(token); }
}
