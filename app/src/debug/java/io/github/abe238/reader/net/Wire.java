package io.github.abe238.reader.net;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.util.Collections;

import javax.net.ssl.SSLSocketFactory;

/**
 * The Google voice of a debug build never reaches Google: every request goes to port 8443 of the device itself, where a server for tests can
 * listen (adb reverse). Its certificate has to come from files/fake-root.pem. A debug build is silent, so a real request would only cost money.
 * This folder is in debug builds only, and its twin in src/release goes to Google.
 */
final class Wire {
    private Wire() {}

    static Fetcher fetcher(Context context, SSLSocketFactory tls, String agent) throws GeneralSecurityException, IOException {
        File root = new File(context.getFilesDir(), "fake-root.pem");
        return new Fetcher(root.isFile() ? Trust.sockets(Collections.singletonList(new FileInputStream(root))) : tls, agent, Address.RULES, 10000, 15000, 0) {
            @Override HttpURLConnection dial(Address at) throws IOException { return (HttpURLConnection) new URL("https://localhost:8443" + at.path).openConnection(Proxy.NO_PROXY); }
        };
    }
}
