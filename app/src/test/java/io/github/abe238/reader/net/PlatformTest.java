package io.github.abe238.reader.net;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Resources;

import io.github.abe238.reader.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import org.junit.Test;

public class PlatformTest {
    /** Just enough of Android: the roots come from the project, and there are no settings. */
    private static final class App extends ContextWrapper {
        App() { super(null); }

        @Override public Context getApplicationContext() { return this; }

        @Override public String getPackageName() { return "app.test"; }

        @Override public File getFilesDir() { return new File("does-not-exist"); }

        @Override public SharedPreferences getSharedPreferences(String name, int mode) { return null; }

        @Override public Resources getResources() {
            return new Resources(null, null, null) {
                @Override public InputStream openRawResource(int id) {
                    try {
                        for (Field f : R.raw.class.getFields()) if (f.getInt(null) == id) return new FileInputStream("src/main/res/raw/" + f.getName() + ".pem");
                    } catch (Exception e) { throw new AssertionError(e); }
                    throw new AssertionError("root " + id);
                }
            };
        }
    }

    /** Two of them would count apart and pay twice. */
    @Test public void thereIsOneGoogleVoiceInAProcess() throws Exception {
        Set<Cloud> all = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
        CountDownLatch go = new CountDownLatch(1);
        Thread[] screens = new Thread[8];
        try (FakeGoogle g = new FakeGoogle()) {
            for (int i = 0; i < screens.length; i++) {
                screens[i] = new Thread(() -> {
                    try { go.await(); } catch (InterruptedException e) { return; }
                    all.add(Platform.cloud(new App(), g.online));
                });
                screens[i].start();
            }
            go.countDown();
            for (Thread t : screens) t.join(20000);
            assertEquals(1, all.size());
            // A second Online leads to the same one.
            g.restart();
            assertTrue(all.contains(Platform.cloud(new App(), g.online)));
        }
    }
}
