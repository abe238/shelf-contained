package io.github.abe238.reader.net;

import java.io.InputStream;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.SSLSocketFactory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Everything the page can ask of the network. The methods return at once and may be called from any thread.
 * One list or search and one download can run at the same time. Nothing connects unless one of these methods is called.
 */
public final class Online {
    /** Both methods can be called from any thread, also before the method that caused them returns. They must not wait. */
    public interface Listener {
        /** A JSON object for the call with this token. The token is empty for a change of the Offline switch. */
        void answer(String token, String json);

        /**
         * Ask the person before the first connection to a host. With plain true, also say that the connection is not encrypted.
         * With onward true, also say that the address can lead to another server.
         * An empty host asks whether to turn Offline off.
         */
        void ask(String host, boolean plain, boolean onward, YesNo reply);
    }

    /** Only the first reply counts, and none when the question is out of date. */
    public interface YesNo { void answer(boolean yes); }

    /** Where downloaded books go. */
    public interface BookSink {
        /**
         * Reads the stream to its end and adds the book. A cut-off, stopped or too large download ends with an IOException
         * from the stream, never with a normal end, so nothing may be added before the end is reached.
         */
        ImportResult save(InputStream in, String name, String origin);

        /** The id of the book that was saved with this origin, or an empty string. Called once for each entry of a list. */
        String find(String origin);
    }

    /** Code is ok, duplicate, not_epub, locked, damaged, too_big, no_room or failed. The id is set for ok and duplicate. */
    public static final class ImportResult {
        final String code, id;

        public ImportResult(String code, String id) {
            this.code = code;
            this.id = id;
        }
    }

    /** Small private settings. get returns null for a key that was never put. */
    public interface Store {
        String get(String key);

        void put(String key, String value);
    }

    /** Encrypts logins. The id belongs to the data: opening with another id must fail. */
    public interface Vault {
        byte[] seal(String id, byte[] plain) throws Exception;

        byte[] open(String id, byte[] sealed) throws Exception;
    }

    private interface Work { void run() throws Failure; }

    /** What a handle of the page stands for. */
    private static final class Target {
        String source, title, author, origin;
        Address at;
        boolean file;
    }

    private static final int MAX_TARGETS = 20000;
    private static final String HOME_LOGIN = "This server asks for a password. For your safety, passwords are only sent to https addresses.";
    private static final String NEEDS_LOGIN = "This server asks for a user name and password. Add it again with them.";
    private static final String LINK_LOGIN = "This link needs a login. Download the book in your browser, then open it here.";
    private static final String WRONG_LOGIN = "The login was not accepted. Add the server again with its user name and password.";

    private final Listener listener;
    private final BookSink sink;
    private final Store store;
    private final Address.Rules rules;
    private final Fetcher fetcher;
    private final Sources sources;

    private volatile Cloud cloud;
    private Call list, download;
    private boolean offline, reading, away;
    /** Counts changes of the switch, so a late yes to an old question does nothing. */
    private int switches;
    private final Set<String> approved = new HashSet<>();
    private final Map<String, Feed.Search> searches = new HashMap<>();
    private long handles;
    private final Map<String, Target> targets = new LinkedHashMap<String, Target>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Target> e) { return size() > MAX_TARGETS; }
    };

    public Online(Listener listener, BookSink sink, Store store, Vault vault, SSLSocketFactory tls, String version) {
        this(listener, sink, store, vault, Address.RULES, new Fetcher(tls,
            agent(version), Address.RULES, 15000, 60000, Fetcher.MAX_BOOK));
    }

    static String agent(String version) { return "ShelfContained/" + version + " (+https://github.com/abe238/shelf-contained)"; }

    Online(Listener listener, BookSink sink, Store store, Vault vault, Address.Rules rules, Fetcher fetcher) {
        this.listener = listener;
        this.sink = sink;
        this.store = store;
        this.rules = rules;
        this.fetcher = fetcher;
        sources = new Sources(store, vault, rules);
        offline = "1".equals(store.get("offline"));
        if ("1".equals(store.get("gutenberg"))) approved.addAll(Gutenberg.ORIGINS);
    }

    // Servers

    /** A JSON array of the saved servers. */
    public String sources() {
        JSONArray a = new JSONArray();
        for (Sources.Source s : sources.list()) a.put(json(s));
        return safe(a.toString());
    }

    public synchronized boolean removeSource(String id) {
        Sources.Source s = sources.find(id);
        if (s == null) return false;
        if (list != null && id.equals(list.source)) end(list, "cancelled");
        if (download != null && id.equals(download.source)) end(download, "cancelled");
        sources.remove(id);
        searches.remove(id);
        approved.remove(s.address.origin());
        for (Iterator<Target> i = targets.values().iterator(); i.hasNext();) if (id.equals(i.next().source)) i.remove();
        return true;
    }

    /** Connects to the address and saves it only when a catalog answers. */
    public synchronized void addSource(String address, final String name, String user, String pass, String token) {
        if (!ready(token, false)) return;
        final Address at = Address.typed(address, rules);
        if (at == null) {
            fail(token, "refused_address", null);
            return;
        }
        boolean wants = user != null && !user.isEmpty() || pass != null && !pass.isEmpty();
        if (wants && at.home()) {
            fail(token, "login", HOME_LOGIN);
            return;
        }
        if (wants && user != null && user.indexOf(':') >= 0) {
            fail(token, "login", "A user name cannot contain a colon.");
            return;
        }
        final Fetcher.Login login = wants ? new Fetcher.Login(user == null ? "" : user, pass == null ? "" : pass) : null;
        final Call call = new Call(token, "", loginMessage(at, wants));
        start(call, false, at, new Work() {
            @Override public void run() throws Failure {
                Address used = at;
                Feed feed;
                try {
                    feed = read(at, login, call);
                } catch (Failure f) {
                    if (!at.path.equals("/") || !f.code.equals("not_a_catalog") && !f.code.equals("not_found")) throw f;
                    used = at.link("/opds", rules);
                    try {
                        feed = read(used, login, call);
                    } catch (Failure g) {
                        throw g.code.equals("not_found") ? new Failure("not_a_catalog") : g;
                    }
                }
                String title = Opds.line(name == null ? "" : name, 80);
                if (title.isEmpty()) title = Opds.line(feed.title, 80);
                if (title.isEmpty()) title = used.host;
                Sources.Source s = sources.make(title, used, login);
                synchronized (Online.this) {
                    call.finish();
                    sources.save(s);
                    free(call);
                    say(call.token, json("state", "source", "source", json(s)));
                }
            }
        });
    }

    private Feed read(Address at, Fetcher.Login login, Call call) throws Failure {
        return Opds.feed(fetcher.feed(at, Collections.singleton(at.origin()), login, call), rules);
    }

    // Lists

    /** An empty handle is the first page. */
    public synchronized void browse(String source, String handle, String token) {
        if (!ready(token, false)) return;
        Sources.Source s = sources.find(source);
        boolean gutenberg = Gutenberg.ID.equals(source), first = handle == null || handle.isEmpty();
        if (gutenberg && first) {
            Feed empty = new Feed();
            empty.title = Gutenberg.NAME;
            say(token, feed(source, empty, Gutenberg.ORIGINS, null));
            return;
        }
        Target t = first ? null : targets.get(handle);
        if (s == null && !gutenberg || !first && (t == null || t.file || !t.source.equals(source))) {
            fail(token, "not_found", null);
            return;
        }
        show(source, s, first ? s.address : t.at, t, token);
    }

    public synchronized void searchSource(final String source, String words, String token) {
        if (!ready(token, false)) return;
        final String clean = Opds.line(words == null ? "" : words, 200);
        if (Gutenberg.ID.equals(source)) {
            show(source, null, Gutenberg.search(clean), null, token);
            return;
        }
        final Sources.Source s = sources.find(source);
        final Feed.Search how = searches.get(source);
        if (s == null || how == null) {
            fail(token, "not_found", null);
            return;
        }
        final Call call = new Call(token, source, loginMessage(s.address, s.hasLogin()));
        start(call, false, s.address, new Work() {
            @Override public void run() throws Failure {
                Collection<String> origins = Collections.singleton(s.address.origin());
                Fetcher.Login login = sources.login(s);
                Feed.Search ready = how.template != null ? how : describe(how, origins, login, call);
                Address at = ready == null ? null : target(ready, clean);
                if (at == null || !origins.contains(at.origin())) {
                    // The search box goes away. The lists of this server still work.
                    synchronized (Online.this) { if (call.live()) searches.remove(source); }
                    Feed none = new Feed();
                    none.title = "This server has no search";
                    show(call, none, origins);
                    return;
                }
                synchronized (Online.this) { if (call.live()) searches.put(source, ready); }
                show(call, Opds.feed(fetcher.feed(at, origins, login, call), rules), origins);
            }
        });
    }

    /** Reads the search description of a server. Null when there is none that works. */
    private Feed.Search describe(Feed.Search how, Collection<String> origins, Fetcher.Login login, Call call) throws Failure {
        try {
            Fetcher.Page p = fetcher.feed(how.description, origins, login, call);
            Feed.Search s = new Feed.Search();
            s.base = p.at;
            s.template = Opds.template(p.data);
            return s.template == null ? null : s;
        } catch (Failure f) {
            if (f.code.equals("not_a_catalog") || f.code.equals("not_found") || f.code.equals("moved_away") || f.code.equals("too_big")) return null;
            throw f;
        }
    }

    private Address target(Feed.Search s, String words) {
        String filled = Opds.fill(s.template, words);
        return filled == null ? null : s.base.link(filled, rules);
    }

    private void show(final String source, final Sources.Source s, final Address at, final Target from, String token) {
        final boolean gutenberg = s == null;
        final Collection<String> origins = gutenberg ? Gutenberg.ORIGINS : Collections.singleton(s.address.origin());
        final Call call = new Call(token, source, gutenberg ? NEEDS_LOGIN : loginMessage(s.address, s.hasLogin()));
        start(call, false, at, new Work() {
            @Override public void run() throws Failure {
                Feed f = Opds.feed(fetcher.feed(at, origins, gutenberg ? null : sources.login(s), call), rules);
                if (gutenberg) {
                    String number = Gutenberg.number(at);
                    f = number == null || from == null ? Gutenberg.results(f) : Gutenberg.book(f, number, from.title, from.author);
                }
                if (f.next != null && f.next.toString().equals(at.toString())) f.next = null;
                show(call, f, origins);
            }
        });
    }

    private void show(Call call, Feed f, Collection<String> origins) throws Failure {
        String[] got = new String[f.entries.size()];
        for (int i = 0; i < got.length; i++) if (f.entries.get(i).book) got[i] = sink.find(origin(call.source, f.entries.get(i)));
        synchronized (this) {
            call.check();
            JSONObject o = feed(call.source, f, origins, got);
            call.finish();
            free(call);
            say(call.token, o);
        }
    }

    /** Where a book came from, as the shelf remembers it. */
    private static String origin(String source, Feed.Entry e) {
        return source + "\n" + (!e.id.isEmpty() ? e.id : e.files.isEmpty() ? e.title : e.files.get(0).at.toString());
    }

    /** The page gets handles instead of addresses. Links to other sites get none. */
    private JSONObject feed(String source, Feed f, Collection<String> origins, String[] got) {
        if (f.search != null && usable(f.search, origins)) searches.put(source, f.search);
        JSONArray entries = new JSONArray();
        for (int i = 0; i < f.entries.size(); i++) {
            Feed.Entry e = f.entries.get(i);
            String origin = origin(source, e), h = "", kind = e.book ? "book" : e.to != null ? "nav" : "other", note = e.note;
            boolean inside = e.to != null && origins.contains(e.to.origin());
            if (e.to != null && !inside) continue;
            if (inside) h = handle(source, e, e.to, false, origin);
            JSONArray files = new JSONArray();
            for (Feed.File file : e.files)
                if (origins.contains(file.at.origin()))
                    files.put(json("h", handle(source, e, file.at, true, origin), "label", file.label, "size", file.size));
            if (e.book && !inside && files.length() == 0) {
                kind = "other";
                note = Opds.ELSEWHERE;
            }
            // The id tells two editions with the same title apart. It is a hash, because an origin can hold an address.
            // The number Project Gutenberg gives an edition. Other servers could put an address there.
            String num = Gutenberg.ID.equals(source) && e.id.matches("[0-9]{1,9}") ? e.id : "";
            entries.put(json("h", h, "num", num, "id", Integer.toHexString(origin.hashCode()), "kind", kind, "title", e.title, "author", e.author, "note", note, "files", files,
                "got", got == null || got[i] == null ? "" : got[i]));
        }
        String next = "";
        if (f.next != null && origins.contains(f.next.origin())) next = handle(source, new Feed.Entry(), f.next, false, "");
        return json("state", "feed", "title", f.title, "search", Gutenberg.ID.equals(source) || searches.containsKey(source),
            "next", next, "entries", entries);
    }

    private boolean usable(Feed.Search s, Collection<String> origins) {
        Address a = s.template != null ? target(s, "x") : s.description;
        return a != null && origins.contains(a.origin());
    }

    private String handle(String source, Feed.Entry e, Address at, boolean file, String origin) {
        Target t = new Target();
        t.source = source;
        t.title = e.title;
        t.author = e.author;
        t.origin = origin;
        t.at = at;
        t.file = file;
        String h = "h" + ++handles;
        targets.put(h, t);
        return h;
    }

    // Downloads

    public synchronized void get(String source, String handle, String token) {
        if (!ready(token, true)) return;
        final Target t = targets.get(handle);
        final boolean gutenberg = Gutenberg.ID.equals(source);
        final Sources.Source s = sources.find(source);
        if (t == null || !t.file || !t.source.equals(source) || s == null && !gutenberg) {
            fail(token, "not_found", null);
            return;
        }
        final Collection<String> origins = gutenberg ? Gutenberg.ORIGINS : Collections.singleton(s.address.origin());
        fetch(new Call(token, source, gutenberg ? NEEDS_LOGIN : loginMessage(s.address, s.hasLogin())), t, origins, s);
    }

    /** Gets one book from an address that another app handed over. Always asks first, because the tap was not in this app. */
    public synchronized void getLink(String address, String token) {
        if (!ready(token, true)) return;
        Target t = new Target();
        t.at = Address.typed(address, rules);
        if (t.at == null) {
            fail(token, "refused_address", null);
            return;
        }
        String path = t.at.path, name = path.substring(0, path.indexOf('?') < 0 ? path.length() : path.indexOf('?'));
        t.title = name.substring(name.lastIndexOf('/') + 1);
        t.origin = "";  // Not kept: the address of a download can hold a private key.
        // Download links often lead to another server of the same site. A home address must answer by itself.
        fetch(new Call(token, "", LINK_LOGIN), t, t.at.home() ? Collections.singleton(t.at.origin()) : null, null);
    }

    private void fetch(final Call call, final Target t, final Collection<String> origins, final Sources.Source s) {
        start(call, true, t.at, new Work() {
            @Override public void run() throws Failure {
                Fetcher.Body body = fetcher.book(t.at, origins, s == null ? null : sources.login(s), call, new Fetcher.Progress() {
                    private long last;

                    @Override public void at(long done, long all) {
                        long now = System.nanoTime();
                        if (last != 0 && now - last < 250000000L) return;
                        last = now;
                        synchronized (Online.this) {
                            if (call.live()) say(call.token, json("state", "progress", "done", done, "all", all));
                        }
                    }
                });
                ImportResult r;
                try {
                    r = sink.save(body, t.title, t.origin);
                } catch (RuntimeException e) {
                    r = new ImportResult("failed", "");
                } finally {
                    body.close();
                }
                // The shelf only sees that reading failed. The stream knows why.
                if (body.failure != null) throw body.failure;
                synchronized (Online.this) {
                    if (!body.complete) call.finish();
                    free(call);
                    if (r.code.equals("ok") || r.code.equals("duplicate")) say(call.token, json("state", "got", "id", r.id));
                    else fail(call.token, r.code, null);
                }
            }
        });
    }

    /** Stops the call with this token. A book that has already arrived whole is still added. */
    public synchronized void cancel(String token) {
        if (list != null && list.token.equals(token)) end(list, "cancelled");
        if (download != null && download.token.equals(token)) end(download, "cancelled");
    }

    /** Stops everything. For a page that starts anew and does not know the old tokens. */
    public synchronized void drop() {
        end(list, "cancelled");
        end(download, "cancelled");
    }

    // When the app may connect

    public synchronized boolean offline() { return offline; }

    /** Turning it on works at once. Turning it off asks first. The listener then hears {state:"offline", on} with an empty token. */
    public synchronized void setOffline(boolean on) {
        final int mine = ++switches;
        if (on) {
            switched(true);
            end(list, "offline");
            end(download, "offline");
        } else if (offline) listener.ask("", false, false, new YesNo() {
            @Override public void answer(boolean yes) {
                synchronized (Online.this) {
                    if (mine != switches) return;
                    switches++;
                    switched(!yes);
                }
            }
        });
    }

    /** The Google voice obeys the same switch. It is the only thing that connects while a book is open, and it looks at the stored value itself. */
    void obey(Cloud c) { cloud = c; }

    private void switched(boolean on) {
        offline = on;
        store.put("offline", on ? "1" : "0");
        if (on && cloud != null) cloud.cut("offline");
        say("", json("state", "offline", "on", on));
    }

    /** A book was opened. Everything here stops, and nothing here connects until readerClosed. Only the Google voice (Cloud) may, between Play and Stop. */
    public synchronized void readerOpened() {
        reading = true;
        end(list, "reading");
        end(download, "reading");
    }

    public synchronized void readerClosed() { reading = false; }

    /** The app left the screen. Everything stops, and nothing connects until back. */
    public synchronized void away() {
        away = true;
        end(list, "away");
        end(download, "away");
    }

    public synchronized void back() { away = false; }

    private boolean ready(String token, boolean book) {
        if (!book) end(list, "cancelled");
        if (offline) fail(token, "offline", null);
        else if (reading) fail(token, "reading", null);
        else if (away) fail(token, "away", null);
        else if (book && download != null) fail(token, "busy", "Another book is still downloading.");
        else return true;
        return false;
    }

    /** Runs the work on its own thread, after a yes when this origin is new. */
    private void start(final Call call, boolean book, final Address to, final Work work) {
        if (book) download = call;
        else list = call;
        if (!call.loginMessage.equals(LINK_LOGIN) && known(to)) {
            run(call, work);
            return;
        }
        listener.ask(to.authority(), to.home(), call.loginMessage.equals(LINK_LOGIN) && !to.home(), new YesNo() {
            private boolean replied;

            @Override public void answer(boolean yes) {
                synchronized (Online.this) {
                    if (replied || !call.live()) return;
                    replied = true;
                    if (!yes) {
                        end(call, "cancelled");
                        return;
                    }
                    if (Gutenberg.ORIGINS.contains(to.origin())) {
                        approved.addAll(Gutenberg.ORIGINS);
                        store.put("gutenberg", "1");
                    } else approved.add(to.origin());
                    run(call, work);
                }
            }
        });
    }

    private boolean known(Address to) {
        if (approved.contains(to.origin())) return true;
        for (Sources.Source s : sources.list()) if (s.address.origin().equals(to.origin())) return true;
        return false;
    }

    private void run(final Call call, final Work work) {
        Thread t = new Thread("net") {
            @Override public void run() {
                try {
                    work.run();
                } catch (Failure f) {
                    end(call, f.code);
                } catch (Throwable e) {
                    // A hostile feed must not end the app.
                    end(call, "failed");
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    /** Ends a call with an error, unless it has ended already. */
    private synchronized void end(Call call, String code) {
        if (call == null || !call.stop(code)) return;
        free(call);
        fail(call.token, code, code.equals("login") ? call.loginMessage : null);
    }

    private void free(Call call) {
        if (list == call) list = null;
        if (download == call) download = null;
    }

    // Answers

    private static String loginMessage(Address at, boolean hasLogin) {
        return at.home() ? HOME_LOGIN : hasLogin ? WRONG_LOGIN : NEEDS_LOGIN;
    }

    private void fail(String token, String code, String message) {
        say(token, json("state", "error", "code", code, "message", message != null ? message : message(code)));
    }

    private void say(String token, JSONObject o) { listener.answer(token, safe(o.toString())); }

    /** Both characters can end a line of script, and a less-than sign can end a script element. */
    private static String safe(String json) {
        return json.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029").replace("<", "\\u003c");
    }

    private static JSONObject json(Sources.Source s) {
        return json("id", s.id, "name", s.name, "kind", s.address.home() ? "home" : "web", "address", s.address.toString(), "login", s.hasLogin());
    }

    private static JSONObject json(Object... pairs) {
        try {
            JSONObject o = new JSONObject();
            for (int i = 0; i < pairs.length; i += 2) o.put((String) pairs[i], pairs[i + 1]);
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException();
        }
    }

    private static String message(String code) {
        switch (code) {
            case "offline": return "Offline is on. Turn it off to get books.";
            case "reading": return "Close the book first.";
            case "away": return "Stopped, because the app left the screen.";
            case "refused_address": return "Web addresses must start with https://. Home addresses can use http:// with a number, like http://192.168.1.20:8083.";
            case "no_answer": return "The server did not answer, or the connection was cut off.";
            case "not_secure": return "A secure connection could not be made, so nothing was sent.";
            case "login": return NEEDS_LOGIN;
            case "not_a_catalog": return "This address is not a book catalog.";
            case "not_found": return "The server does not have this page.";
            case "too_big": return "This is too big to download.";
            case "moved_away": return "The server sends you to another address. For your safety, the app does not follow.";
            case "no_room": return "There is not enough free space on this device.";
            case "not_epub": return "This file is not an EPUB or Kindle book.";
            case "locked": return "This book is locked with copy protection, so it cannot be opened here.";
            case "damaged": return "This book is damaged.";
            case "cancelled": return "Cancelled.";
            case "server": return "The server has a problem. Try again later.";
            case "busy": return "The server is busy. Try again in a few minutes.";
            default: return "Something went wrong. Try again.";
        }
    }
}
