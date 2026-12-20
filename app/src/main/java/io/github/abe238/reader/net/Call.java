package io.github.abe238.reader.net;

import java.net.HttpURLConnection;

/**
 * One thing the person asked for. It ends once: with an answer, or by being stopped.
 * After that nothing from its connection is used, even when the connection itself takes longer to close.
 */
final class Call {
    final String token, source;
    /** What to say when the server wants a login. */
    final String loginMessage;
    private String stopped;
    private boolean ended;
    private HttpURLConnection connection;

    Call(String token, String source, String loginMessage) {
        this.token = token;
        this.source = source;
        this.loginMessage = loginMessage;
    }

    /** True for the one caller that ended it. */
    synchronized boolean stop(String code) {
        if (ended) return false;
        ended = true;
        stopped = code;
        final HttpURLConnection c = connection;
        connection = null;
        // Closing can wait for the network, and the caller may be the main thread.
        if (c != null) new Thread("net-close") {
            @Override public void run() { c.disconnect(); }
        }.start();
        return true;
    }

    /** From here on it can no longer be stopped. Fails when it already was. */
    synchronized void finish() throws Failure {
        check();
        ended = true;
    }

    synchronized boolean live() { return !ended; }

    synchronized void check() throws Failure {
        if (stopped != null) throw new Failure(stopped);
    }

    synchronized void using(HttpURLConnection c) throws Failure {
        check();
        connection = c;
    }
}
