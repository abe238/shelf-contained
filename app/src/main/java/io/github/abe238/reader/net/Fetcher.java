package io.github.abe238.reader.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpRetryException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.util.Collection;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocketFactory;

/** The only class that opens connections. */
class Fetcher {
    static final long MAX_FEED = 4L << 20, MAX_BOOK = 500L << 20;
    private static final int MAX_ERROR = 64 << 10;
    /** The one place that is sent text: Google's speech service, and only for a person who turned it on with a key of their own. */
    private static final Address SAY = Address.typed("https://texttospeech.googleapis.com/v1/text:synthesize", Address.RULES),
        VOICES = Address.typed("https://texttospeech.googleapis.com/v1/voices", Address.RULES);
    private static final int MAX_HOPS = 5;

    /** A user name and password. They never appear in text form. */
    static final class Login {
        private final String user, password;

        Login(String user, String password) {
            this.user = user;
            this.password = password;
        }

        String user() { return user; }

        String password() { return password; }

        private String header() { return "Basic " + base64((user + ":" + password).getBytes(StandardCharsets.UTF_8)); }
    }

    interface Progress { void at(long done, long all); }

    /** A feed and the address it finally came from. */
    static final class Page {
        final byte[] data;
        final Address at;

        Page(byte[] data, Address at) {
            this.data = data;
            this.at = at;
        }
    }

    private final SSLSocketFactory tls;
    private final String agent;
    private final Address.Rules rules;
    private final int connectMs, readMs;
    private final long maxBook;

    Fetcher(SSLSocketFactory tls, String agent, Address.Rules rules, int connectMs, int readMs, long maxBook) {
        this.tls = tls;
        this.agent = agent;
        this.rules = rules;
        this.connectMs = connectMs;
        this.readMs = readMs;
        this.maxBook = maxBook;
    }

    Page feed(Address from, Collection<String> origins, Login login, Call call) throws Failure {
        Body in = open(from, origins, login, call, true, null);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0;) out.write(b, 0, n);
            return new Page(out.toByteArray(), in.at);
        } catch (Failure e) {
            throw e;
        } catch (IOException e) {
            throw new Failure("no_answer");
        } finally {
            in.close();
        }
    }

    Body book(Address from, Collection<String> origins, Login login, Call call, Progress progress) throws Failure {
        return open(from, origins, login, call, false, progress);
    }

    /** The whole answer of the speech service, whatever its status. */
    static final class Answer {
        final int status;
        final byte[] data;

        Answer(int status, byte[] data) {
            this.status = status;
            this.data = data;
        }
    }

    /** Asked when the secure connection stands and before any text is sent on it. What it throws ends the call. */
    interface Gate { void pass() throws Failure; }

    /**
     * Sends text to be spoken, or with null gets the list of voices. The address is fixed and no redirect is followed. The length is
     * fixed as well, which keeps the platform from sending the same text, and so the same cost, a second time on its own.
     */
    Answer speech(byte[] text, String key, String app, String cert, int maxMs, Gate gate, Call call) throws Failure {
        // Each read has a limit of its own, but a server that sends a byte now and then never reaches it. Stopping the call closes the connection.
        ScheduledFuture<?> end = CLOCK.schedule(() -> { call.stop("no_answer"); }, maxMs, TimeUnit.MILLISECONDS);
        HttpURLConnection c = null;
        try {
            call.check();
            c = prepare(text == null ? VOICES : SAY, "application/json", "identity");
            c.setRequestProperty("X-Goog-Api-Key", key);
            c.setRequestProperty("X-Android-Package", app);
            c.setRequestProperty("X-Android-Cert", cert);
            if (text != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(text.length);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            }
            connect(c, call);
            gate.pass();
            call.check();
            if (text != null) try (OutputStream out = c.getOutputStream()) { out.write(text); }
            int status;
            try { status = c.getResponseCode(); }
            catch (HttpRetryException e) { status = e.responseCode(); }  // A 401 or a redirect, which the platform would have answered by sending again.
            call.check();
            if (status < 0) throw new Failure("no_answer");
            if (status >= 300 && status < 400) throw new Failure("moved_away");
            InputStream in = status == 200 ? new Body(c, SAY, call, MAX_FEED, null) : c.getErrorStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            try {
                for (int n; in != null && (n = in.read(b)) > 0;) {
                    out.write(b, 0, n);
                    if (status != 200 && out.size() > MAX_ERROR) break;
                }
            } catch (IOException e) {
                call.check();
                if (status == 200) throw e;  // Of an error the status alone is enough.
            }
            return new Answer(status, out.toByteArray());
        } catch (Failure e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            call.check();
            throw new Failure("no_answer");
        } finally {
            end.cancel(false);
            if (c != null && call.live()) c.disconnect();  // A stopped call closes it on a thread of its own, and that can take as long as the server likes.
        }
    }

    private static final ScheduledExecutorService CLOCK = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "net-clock");
        t.setDaemon(true);
        return t;
    });

    private Body open(Address from, Collection<String> origins, Login login, Call call, boolean feed, Progress progress) throws Failure {
        Address at = from;
        for (int hop = 0; hop <= MAX_HOPS; hop++) {
            call.check();
            // Without a list, any web address will do. Only a book from a link is fetched that way, and never with a login.
            if (origins == null ? hop > 0 && at.home() : !origins.contains(at.origin())) throw new Failure("moved_away");
            if (!rules.allows(at.scheme, at.host)) throw new Failure("refused_address");
            HttpURLConnection c = null;
            boolean keep = false;
            try {
                c = connect(at, login != null && at.origin().equals(from.origin()) ? login : null, feed, call);
                int status = c.getResponseCode();
                call.check();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    at = at.link(c.getHeaderField("Location"), ANY);
                    if (at == null) throw new Failure("moved_away");
                    continue;
                }
                judge(status);
                Body body = new Body(c, at, call, feed ? MAX_FEED : maxBook, progress);
                keep = true;
                return body;
            } catch (Failure e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                call.check();
                throw new Failure("no_answer");
            } finally {
                if (c != null && !keep) c.disconnect();
            }
        }
        throw new Failure("server");
    }

    /** A redirect is only parsed with this. The next hop checks it against the real rules and the allowed origins. */
    private static final Address.Rules ANY = new Address.Rules() {
        @Override public boolean allows(String scheme, String host) { return true; }
    };

    private HttpURLConnection connect(Address at, Login login, boolean feed, Call call) throws IOException {
        HttpURLConnection c = prepare(at, feed ? "application/atom+xml, application/xml;q=0.9, */*;q=0.1" : "application/epub+zip, */*;q=0.1", feed ? "gzip" : "identity");
        if (login != null && !at.home()) c.setRequestProperty("Authorization", login.header());
        return connect(c, call);
    }

    private HttpURLConnection prepare(Address at, String accept, String encoding) throws IOException {
        HttpURLConnection c = dial(at);
        if (c instanceof HttpsURLConnection) ((HttpsURLConnection) c).setSSLSocketFactory(tls);
        else if (!at.home()) throw new Failure("not_secure");
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        c.setRequestProperty("User-Agent", agent);
        c.setRequestProperty("Accept", accept);
        c.setRequestProperty("Accept-Encoding", encoding);
        // Nothing stays open after the answer.
        c.setRequestProperty("Connection", "close");
        return c;
    }

    private static HttpURLConnection connect(HttpURLConnection c, Call call) throws IOException {
        call.using(c);
        try {
            // Only the connection and the TLS check. The request is sent after one more look at the call.
            c.connect();
            call.check();
            return c;
        } catch (IOException e) {
            c.disconnect();
            call.check();
            throw new Failure(insecure(e) ? "not_secure" : "no_answer");
        }
    }

    /** Tests override this to lead a fixed public address to a server of their own. */
    HttpURLConnection dial(Address at) throws IOException {
        URL url = new URL(at.toString());
        // A home address is never reached through a proxy.
        return (HttpURLConnection) (at.home() ? url.openConnection(Proxy.NO_PROXY) : url.openConnection());
    }

    private static boolean insecure(Throwable e) {
        for (int i = 0; e != null && i < 10; e = e.getCause(), i++)
            if (e instanceof SSLException || e instanceof CertificateException) return true;
        return false;
    }

    private static void judge(int status) throws Failure {
        if (status == 200) return;
        if (status == 401) throw new Failure("login");
        if (status == 429 || status == 503) throw new Failure("busy");
        if (status >= 400 && status < 500) throw new Failure("not_found");
        throw new Failure(status < 0 ? "no_answer" : "server");
    }

    /**
     * The bytes of an answer. Every way to end early is an error here: stopped, too large, cut off.
     * The reason stays in failure, because the reader of the stream may only report that reading failed.
     */
    static final class Body extends InputStream {
        final Address at;
        Failure failure;
        boolean complete;
        private final HttpURLConnection connection;
        private final Call call;
        private final long max, declared;
        private final boolean zipped;
        private final Progress progress;
        private final InputStream in;
        private long done;

        Body(HttpURLConnection c, Address at, Call call, long max, Progress progress) throws IOException {
            this.connection = c;
            this.at = at;
            this.call = call;
            this.max = max;
            this.progress = progress;
            String coding = c.getHeaderField("Content-Encoding");
            zipped = "gzip".equalsIgnoreCase(coding) || "x-gzip".equalsIgnoreCase(coding);
            if (!zipped && coding != null && !coding.isEmpty() && !"identity".equalsIgnoreCase(coding)) throw new Failure("server");
            declared = zipped || c.getHeaderField("Transfer-Encoding") != null ? -1 : length(c.getHeaderField("Content-Length"));
            if (declared > max) throw new Failure("too_big");
            InputStream raw = c.getInputStream();
            in = zipped ? new GZIPInputStream(raw, 8192) : raw;
        }

        private static long length(String s) {
            return s != null && s.matches("[0-9]{1,18}") ? Long.parseLong(s) : -1;
        }

        @Override public int read() throws IOException {
            byte[] b = new byte[1];
            return read(b, 0, 1) < 0 ? -1 : b[0] & 0xff;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (failure != null) throw failure;
            if (complete) return -1;
            if (len == 0) return 0;
            try {
                call.check();
                int n;
                try {
                    n = in.read(b, off, len);
                } catch (IOException | RuntimeException e) {
                    call.check();
                    throw new Failure("no_answer");
                }
                call.check();
                if (n < 0) {
                    // Some platforms report a cut-off body as a normal end.
                    if (declared >= 0 && done != declared) throw new Failure("no_answer");
                    // A book that has arrived whole is saved even if the person taps Cancel a moment later.
                    if (progress != null) call.finish();
                    complete = true;
                    return -1;
                }
                done += n;
                if (done > max) throw new Failure("too_big");
                if (progress != null) progress.at(done, Math.max(0, declared));
                // The last byte is here, and the shelf may not have asked for the end yet. Nothing may stop the book now.
                if (progress != null && done == declared) call.finish();
                return n;
            } catch (Failure e) {
                failure = e;
                throw e;
            }
        }

        @Override public void close() { connection.disconnect(); }
    }

    // java.util.Base64 is missing before Android 8.
    private static String base64(byte[] d) {
        String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < d.length; i += 3) {
            int left = d.length - i;
            int v = (d[i] & 0xff) << 16 | (left > 1 ? (d[i + 1] & 0xff) << 8 : 0) | (left > 2 ? d[i + 2] & 0xff : 0);
            b.append(abc.charAt(v >> 18)).append(abc.charAt(v >> 12 & 63));
            b.append(left > 1 ? abc.charAt(v >> 6 & 63) : '=').append(left > 2 ? abc.charAt(v & 63) : '=');
        }
        return b.toString();
    }
}
