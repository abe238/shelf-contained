package io.github.abe238.reader.net;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import io.github.abe238.reader.BuildConfig;
import io.github.abe238.reader.R;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.SSLSocketFactory;

/** Connects Online to Android: settings, the Keystore key and the bundled roots. */
public final class Platform {
    private Platform() {}

    public static Online online(Context context, Online.Listener listener, Online.BookSink sink) {
        try {
            return new Online(listener, sink, new Settings(context), new Keys(), sockets(context), BuildConfig.VERSION_NAME);
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Cloud cloud;

    /**
     * The Google voice. There is one in a process, because two would each count for themselves and could pay twice for a clip.
     * It obeys the Offline switch of online from here on. It connects to nothing before a reading begins.
     */
    public static synchronized Cloud cloud(Context context, Online online) {
        try {
            if (cloud == null) cloud = new Cloud(new Kept(context.getSharedPreferences("cloud", Context.MODE_PRIVATE)), new Settings(context), new Keys(), Wire.fetcher(context, sockets(context), Online.agent(BuildConfig.VERSION_NAME)),
                new File(context.getFilesDir(), "aloud"), Clips.MAX, System::currentTimeMillis, context.getPackageName(), signer(context));
            online.obey(cloud);
            return cloud;
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The SHA-1 of the certificate this very app file is signed with, as Google wants it. Someone who builds the app has another one. Empty when Android does not tell: the app has to start all the same. */
    @SuppressWarnings("deprecation") @SuppressLint("PackageManagerGetSignatures")  // Read for our own app, and only to name it.
    private static String signer(Context context) {
        PackageManager p = context.getPackageManager();
        try {
            Signature[] all = Build.VERSION.SDK_INT >= 28 ? Pie.signers(p, context.getPackageName()) : p.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
            return Sources.hex(MessageDigest.getInstance("SHA-1").digest(all[0].toByteArray())).toUpperCase(Locale.ROOT);
        } catch (PackageManager.NameNotFoundException | GeneralSecurityException | RuntimeException e) {
            return "";
        }
    }

    /** A class of its own, because older Android does not know what is in it. */
    @TargetApi(28) private static final class Pie {
        static Signature[] signers(PackageManager p, String name) throws PackageManager.NameNotFoundException {
            return p.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo.getApkContentsSigners();
        }
    }

    private static SSLSocketFactory sockets;

    /** One for both parts, because reading the roots takes a while on old devices. */
    private static synchronized SSLSocketFactory sockets(Context context) throws GeneralSecurityException, IOException {
        if (sockets != null) return sockets;
        List<InputStream> roots = new ArrayList<>();
        for (int id : new int[] { R.raw.isrg_root_x1, R.raw.isrg_root_x2, R.raw.sslcom_root_rsa, R.raw.sslcom_tls_ecc_2022, R.raw.sslcom_tls_rsa_2022,
                R.raw.gts_root_r1, R.raw.gts_root_r2, R.raw.gts_root_r3, R.raw.gts_root_r4 })
            roots.add(context.getResources().openRawResource(id));
        return sockets = Trust.sockets(roots);
    }

    private static final class Settings implements Online.Store {
        private final SharedPreferences saved;

        Settings(Context c) { saved = c.getSharedPreferences("net", Context.MODE_PRIVATE); }

        @Override public String get(String key) { return saved.getString(key, null); }

        @Override public void put(String key, String value) { saved.edit().putString(key, value).apply(); }
    }

    /** What the Google voice keeps. A file of its own, so neither the page nor a backup that is put back can write it. */
    static final class Kept implements Cloud.Memory {
        private final SharedPreferences saved;

        Kept(SharedPreferences saved) { this.saved = saved; }

        @Override public String get(String key) { return saved.getString(key, null); }

        /** Android keeps the new value in memory even when the disk refused it. Then the old one is put back, as Bridge.storeAll does. */
        @SuppressLint("ApplySharedPref") @Override public synchronized boolean put(String key, String value) {
            String old = saved.getString(key, null);
            if (saved.edit().putString(key, value).commit()) return true;
            saved.edit().putString(key, old).commit();
            return false;
        }
    }

    /** AES-GCM with a key that never leaves the Keystore. The sealed form is the 12-byte IV and then the data. */
    private static final class Keys implements Online.Vault {
        private static final String STORE = "AndroidKeyStore", NAME = "logins", FORM = "AES/GCM/NoPadding";
        private static final int IV = 12;

        private static Key key(boolean make) throws GeneralSecurityException, IOException {
            KeyStore s = KeyStore.getInstance(STORE);
            s.load(null);
            Key k = s.getKey(NAME, null);
            if (k != null) return k;
            if (!make) throw new GeneralSecurityException("no key");
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
            g.init(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
            return g.generateKey();
        }

        @Override public byte[] seal(String id, byte[] plain) throws Exception {
            Cipher c = Cipher.getInstance(FORM);
            c.init(Cipher.ENCRYPT_MODE, key(true));
            c.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            byte[] data = c.doFinal(plain), iv = c.getIV();
            if (iv.length != IV) throw new GeneralSecurityException("unexpected IV");
            byte[] out = new byte[IV + data.length];
            System.arraycopy(iv, 0, out, 0, IV);
            System.arraycopy(data, 0, out, IV, data.length);
            return out;
        }

        @Override public byte[] open(String id, byte[] sealed) throws Exception {
            Cipher c = Cipher.getInstance(FORM);
            c.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, sealed, 0, IV));
            c.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            return c.doFinal(sealed, IV, sealed.length - IV);
        }
    }
}
