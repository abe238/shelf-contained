package io.github.abe238.reader.net;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

/** Makes certificates with keytool in a temporary folder, once for all tests. */
final class Certs {
    private static final String WORD = "changeit";
    private static Certs made;

    final SSLContext good, expired, wrongHost, selfSigned, otherRoot;
    private final File dir;
    private final byte[] root, other;

    static synchronized Certs get() throws Exception {
        if (made == null) made = new Certs();
        return made;
    }

    private Certs() throws Exception {
        dir = Files.createTempDirectory("certs").toFile();
        root("root");
        root("other");
        root = Files.readAllBytes(new File(dir, "root.pem").toPath());
        other = Files.readAllBytes(new File(dir, "other.pem").toPath());
        good = site("good", "root", "san=dns:localhost,ip:127.0.0.1", "-1d");
        expired = site("expired", "root", "san=dns:localhost,ip:127.0.0.1", "-30d");
        wrongHost = site("wrong", "root", "san=dns:books.example.com", "-1d");
        otherRoot = site("stranger", "other", "san=dns:localhost,ip:127.0.0.1", "-1d");
        key("self", "san=dns:localhost,ip:127.0.0.1");
        selfSigned = context("self");
        for (File f : dir.listFiles()) f.delete();
        dir.delete();
    }

    /** The app's own trust code, with the test root in the place of the bundled roots. */
    SSLSocketFactory client() throws Exception { return trusting(root); }

    SSLSocketFactory clientWithOtherRoot() throws Exception { return trusting(other); }

    private static SSLSocketFactory trusting(byte[] pem) throws Exception {
        return Trust.sockets(Collections.<InputStream>singletonList(new ByteArrayInputStream(pem)));
    }

    private void root(String name) throws Exception {
        key(name, "bc:c=ca:true");
        tool("-exportcert", "-rfc", "-alias", name, "-keystore", name + ".p12", "-file", name + ".pem");
    }

    private void key(String name, String extension) throws Exception {
        tool("-genkeypair", "-alias", name, "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=Test " + name, "-validity", "20",
            "-ext", extension, "-keystore", name + ".p12");
    }

    private SSLContext site(String name, String signer, String extension, String start) throws Exception {
        key(name, extension);
        tool("-certreq", "-alias", name, "-keystore", name + ".p12", "-file", name + ".csr");
        tool("-gencert", "-rfc", "-alias", signer, "-keystore", signer + ".p12", "-infile", name + ".csr", "-outfile", name + ".pem",
            "-ext", extension, "-startdate", start, "-validity", "10");
        tool("-importcert", "-noprompt", "-alias", signer, "-keystore", name + ".p12", "-file", signer + ".pem");
        tool("-importcert", "-noprompt", "-alias", name, "-keystore", name + ".p12", "-file", name + ".pem");
        return context(name);
    }

    private SSLContext context(String name) throws Exception {
        KeyStore s = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(new File(dir, name + ".p12"))) { s.load(in, WORD.toCharArray()); }
        KeyManagerFactory k = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        k.init(s, WORD.toCharArray());
        SSLContext c = SSLContext.getInstance("TLS");
        c.init(k.getKeyManagers(), null, null);
        return c;
    }

    private void tool(String... args) throws Exception {
        List<String> all = new ArrayList<>();
        all.add(System.getProperty("java.home") + "/bin/keytool");
        all.addAll(Arrays.asList(args));
        all.addAll(Arrays.asList("-storetype", "PKCS12", "-storepass", WORD));
        Process p = new ProcessBuilder(all).directory(dir).redirectErrorStream(true).redirectOutput(new File(dir, "log")).start();
        if (p.waitFor() != 0) throw new IllegalStateException(new String(Files.readAllBytes(new File(dir, "log").toPath())));
    }
}
