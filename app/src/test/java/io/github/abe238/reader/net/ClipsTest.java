package io.github.abe238.reader.net;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collections;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ClipsTest {
    private static final String A = "aaaaaaaaaaaaaaaa", B = "bbbbbbbbbbbbbbbb", C = "cccccccccccccccc";
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private File dir() { return new File(temp.getRoot(), "aloud"); }

    /** Sets the time of a clip and of its book, so that the order does not depend on the clock. */
    private void old(String book, String hash, long day) {
        new File(dir(), book + "/" + hash + ".mp3").setLastModified(day * 86400000);
        new File(dir(), book).setLastModified(day * 86400000);
    }

    @Test public void keepsAndCounts() throws IOException {
        Clips c = new Clips(dir(), 1000);
        assertTrue(c.room());
        assertNull(c.get(A, "x"));
        File f = c.save(A, "x", new byte[100]);
        c.save(A, "x", new byte[60]);
        c.save(B, "y", new byte[10]);
        assertEquals(f, c.get(A, "x"));
        assertEquals(60, f.length());
        assertEquals(70, c.size());
        assertEquals(70, new Clips(dir(), 1000).size());
        assertEquals(1, new File(dir(), A).list().length);
        c.delete(f);
        assertEquals(10, c.size());
        c.remove(B);
        assertEquals(0, c.size());
        assertFalse(new File(dir(), B).exists());
        c.save(C, "z", new byte[5]);
        c.clear();
        assertEquals(0, c.size());
        assertEquals(0, dir().list().length);
    }

    @Test public void theBookReadLongestAgoGoesFirst() throws IOException {
        Clips c = new Clips(dir(), 100);
        c.save(A, "a1", new byte[30]);
        c.save(A, "a2", new byte[30]);
        c.save(B, "b1", new byte[30]);
        old(A, "a1", 20);
        old(A, "a2", 10);
        old(B, "b1", 5);
        new File(dir(), A).setLastModified(3 * 86400000L);
        c.save(C, "c1", new byte[40]);  // 130: the oldest clip of A is enough.
        assertNull(c.get(B, "nothing"));
        assertFalse(new File(dir(), A + "/a2.mp3").exists());
        assertTrue(new File(dir(), A + "/a1.mp3").exists());
        assertTrue(new File(dir(), B + "/b1.mp3").exists());
        assertEquals("the folder keeps its age", 3 * 86400000L, new File(dir(), A).lastModified());
        c.save(C, "c2", new byte[90]);
        assertEquals(90, c.size());
        assertArrayEquals(new String[] { C }, dir().list());
        c.save(C, "c3", new byte[150]);  // Larger than everything allowed: it is paid for, so it can still be heard.
        assertNotNull(c.get(C, "c3"));
        assertEquals(150, c.size());
    }

    @Test public void sweepsWhatACrashLeft() throws IOException {
        Clips c = new Clips(dir(), 1000);
        c.save(A, "a", new byte[10]);
        c.save(B, "b", new byte[10]);
        Files.write(new File(dir(), A + "/half.part").toPath(), new byte[500]);
        Files.write(new File(dir(), "stray").toPath(), new byte[5]);
        c.sweep(Collections.singleton(A));
        assertEquals(10, c.size());
        assertArrayEquals(new String[] { A }, dir().list());
        assertArrayEquals(new String[] { "a.mp3" }, new File(dir(), A).list());
    }

    @Test public void onlyBooksHaveFolders() {
        for (String bad : new String[] { "", "..", "../aaaaaaaaaaaaa", "AAAAAAAAAAAAAAAA" }) {
            try {
                new Clips(dir(), 1000).remove(bad);
                fail(bad);
            } catch (IllegalArgumentException good) { }
        }
    }
}
