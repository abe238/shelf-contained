package io.github.abe238.reader.net;

import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.List;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Trusts what the system trusts, and after that the public roots inside the app, which old Android versions lack.
 * Both checks are the platform's own. Host names are checked separately by HttpsURLConnection, which stays as it is.
 */
final class Trust implements X509TrustManager {
    private final X509TrustManager system, bundled;

    private Trust(X509TrustManager system, X509TrustManager bundled) {
        this.system = system;
        this.bundled = bundled;
    }

    static SSLSocketFactory sockets(List<InputStream> roots) throws GeneralSecurityException, IOException {
        KeyStore own = KeyStore.getInstance(KeyStore.getDefaultType());
        own.load(null, null);
        CertificateFactory f = CertificateFactory.getInstance("X.509");
        int n = 0;
        for (InputStream in : roots) {
            try {
                for (Certificate c : f.generateCertificates(in)) own.setCertificateEntry("root" + n++, c);
            } finally {
                in.close();
            }
        }
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[] { new Trust(platform(null), platform(own)) }, null);
        return context.getSocketFactory();
    }

    private static X509TrustManager platform(KeyStore roots) throws GeneralSecurityException {
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        f.init(roots);
        for (TrustManager t : f.getTrustManagers()) if (t instanceof X509TrustManager) return (X509TrustManager) t;
        throw new GeneralSecurityException("no trust manager");
    }

    @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
        try {
            system.checkServerTrusted(chain, type);
        } catch (CertificateException e) {
            bundled.checkServerTrusted(chain, type);
        }
    }

    @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
        throw new CertificateException("not a server");
    }

    @Override public X509Certificate[] getAcceptedIssuers() {
        X509Certificate[] a = system.getAcceptedIssuers(), b = bundled.getAcceptedIssuers();
        X509Certificate[] all = new X509Certificate[a.length + b.length];
        System.arraycopy(a, 0, all, 0, a.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        return all;
    }
}
