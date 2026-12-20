package io.github.abe238.reader.net;

import android.content.Context;

import javax.net.ssl.SSLSocketFactory;

/** How the Google voice reaches Google. This folder is in release builds only. Its twin in src/debug goes to a server for tests. */
final class Wire {
    private Wire() {}

    static Fetcher fetcher(Context context, SSLSocketFactory tls, String agent) { return new Fetcher(tls, agent, Address.RULES, 10000, 15000, 0); }
}
