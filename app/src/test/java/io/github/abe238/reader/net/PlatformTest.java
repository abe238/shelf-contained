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
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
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

    /** Settings the way Android keeps them: a write that the disk refuses is in memory all the same. */
    private static final class Saved implements SharedPreferences, SharedPreferences.Editor {
        final Map<String, String> all = new HashMap<>();
        private final Map<String, String> change = new HashMap<>();
        boolean full;

        @Override public String getString(String key, String other) { return all.containsKey(key) ? all.get(key) : other; }
        @Override public Editor edit() { change.clear(); return this; }
        @Override public Editor putString(String key, String value) { change.put(key, value); return this; }
        @Override public Editor remove(String key) { change.put(key, null); return this; }
        @Override public boolean commit() {
            for (Map.Entry<String, String> e : change.entrySet()) if (e.getValue() == null) all.remove(e.getKey()); else all.put(e.getKey(), e.getValue());
            return !full;
        }

        @Override public void apply() { throw new AssertionError("nobody would hear that the disk is full"); }
        @Override public Map<String, ?> getAll() { return all; }
        @Override public Set<String> getStringSet(String k, Set<String> o) { return o; }
        @Override public int getInt(String k, int o) { return o; }
        @Override public long getLong(String k, long o) { return o; }
        @Override public float getFloat(String k, float o) { return o; }
        @Override public boolean getBoolean(String k, boolean o) { return o; }
        @Override public boolean contains(String k) { return all.containsKey(k); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
        @Override public Editor putStringSet(String k, Set<String> v) { return this; }
        @Override public Editor putInt(String k, int v) { return this; }
        @Override public Editor putLong(String k, long v) { return this; }
        @Override public Editor putFloat(String k, float v) { return this; }
        @Override public Editor putBoolean(String k, boolean v) { return this; }
        @Override public Editor clear() { return this; }
    }

    @Test public void whatTheDiskRefusedIsNotThere() {
        Saved disk = new Saved();
        Cloud.Memory m = new Platform.Kept(disk);
        assertTrue(m.put("limit", "100"));
        disk.full = true;
        assertFalse(m.put("limit", "900"));
        assertFalse(m.put("on", "1"));
        assertEquals("100", m.get("limit"));
        assertNull(m.get("on"));
        assertFalse(m.put("limit", null));
        assertEquals("100", m.get("limit"));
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
