package io.github.abe238.reader.net;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import io.github.abe238.reader.BuildConfig;
import io.github.abe238.reader.R;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;

/** Connects Online to Android: settings, the Keystore key and the bundled roots. */
public final class Platform {
    private Platform() {}

    public static Online online(Context context, Online.Listener listener, Online.BookSink sink) {
        List<InputStream> roots = new ArrayList<>();
        for (int id : new int[] { R.raw.isrg_root_x1, R.raw.isrg_root_x2, R.raw.sslcom_root_rsa, R.raw.sslcom_tls_ecc_2022, R.raw.sslcom_tls_rsa_2022 })
            roots.add(context.getResources().openRawResource(id));
        try {
            return new Online(listener, sink, new Settings(context), new Keys(), Trust.sockets(roots), BuildConfig.VERSION_NAME);
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Settings implements Online.Store {
        private final SharedPreferences saved;

        Settings(Context c) { saved = c.getSharedPreferences("net", Context.MODE_PRIVATE); }

        @Override public String get(String key) { return saved.getString(key, null); }

        @Override public void put(String key, String value) { saved.edit().putString(key, value).apply(); }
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
