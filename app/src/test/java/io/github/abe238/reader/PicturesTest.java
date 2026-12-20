package io.github.abe238.reader;

import static org.junit.Assert.*;

import org.junit.Test;

/** The cover of a PDF: raw pixels in, a small opaque picture out. The part that needs Android is only the file at the end. */
public class PicturesTest {
    /** w x h pixels of bytes R, G, B, A, all alike. */
    private static byte[] fill(int w, int h, int r, int g, int b, int a) {
        byte[] p = new byte[w * h * 4];
        for (int i = 0; i < p.length; i += 4) { p[i] = (byte) r; p[i + 1] = (byte) g; p[i + 2] = (byte) b; p[i + 3] = (byte) a; }
        return p;
    }

    private static void put(byte[] p, int w, int x, int y, int r, int g, int b, int a) {
        int i = (y * w + x) * 4;
        p[i] = (byte) r; p[i + 1] = (byte) g; p[i + 2] = (byte) b; p[i + 3] = (byte) a;
    }

    @Test public void aPageWithoutABackgroundIsWhiteNotBlack() {
        int[] c = Pictures.cover(fill(600, 800, 0, 0, 0, 0), 600, 800);  // Nothing was painted, so every pixel is clear.
        assertEquals(300 * 400, c.length);
        for (int v : c) assertEquals(0xffffffff, v);
    }

    @Test public void blackTextOnClearStaysBlackAndHalfClearBlackIsGray() {
        byte[] p = fill(100, 100, 0, 0, 0, 0);
        put(p, 100, 5, 5, 0, 0, 0, 255);
        put(p, 100, 6, 5, 0, 0, 0, 128);  // Premultiplied, as Android keeps it: half-clear black is r = g = b = 0.
        int[] c = Pictures.cover(p, 100, 100);
        assertEquals(100 * 100, c.length);  // A small page is not enlarged.
        assertEquals(0xff000000, c[5 * 100 + 5]);
        assertEquals(0xff7f7f7f, c[5 * 100 + 6]);
        assertEquals(0xffffffff, c[0]);
    }

    @Test public void shrinksByAveraging() {
        byte[] p = fill(600, 800, 255, 255, 255, 255);
        for (int y = 0; y < 800; y++) for (int x = 0; x < 300; x++) put(p, 600, x, y, 200, 0, 0, 255);  // Red left half, white right half.
        put(p, 600, 301, 0, 0, 0, 0, 255);  // One black pixel in the first 2 x 2 block of the right half.
        int[] c = Pictures.cover(p, 600, 800);
        assertEquals(0xffc80000, c[0]);
        assertEquals(0xffc80000, c[149]);
        assertEquals(0xffffffff, c[300 * 399 + 299]);
        assertEquals(0xffbfbfbf, c[150]);  // (0 + 255 * 3) / 4 = 191 on all three.
    }

    @Test public void keepsTheShapeOfTheColorsAndOfOddSizes() {
        byte[] p = fill(301, 997, 10, 20, 30, 255);
        int[] c = Pictures.cover(p, 301, 997);
        assertEquals(300 * (997 * 300 / 301), c.length);
        for (int v : c) assertEquals(0xff0a141e, v);
        byte[] tall = fill(50, 4000, 0, 255, 0, 255);
        int[] t = Pictures.cover(tall, 50, 4000);
        assertEquals(50 * 4000, t.length);
        assertEquals(0xff00ff00, t[t.length - 1]);
    }

    @Test public void turnsDownWhatIsNotAPicture() {
        assertNull(Pictures.cover(null, 100, 100));
        assertNull(Pictures.cover(new byte[100 * 100 * 4 - 1], 100, 100));
        assertNull(Pictures.cover(new byte[100 * 100 * 4 + 1], 100, 100));
        assertNull(Pictures.cover(new byte[0], 0, 0));
        assertNull(Pictures.cover(new byte[0], -100, -100));
        assertNull(Pictures.cover(fill(39, 100, 0, 0, 0, 255), 39, 100));  // As small as an EPUB cover may be.
        assertNull(Pictures.cover(fill(100, 39, 0, 0, 0, 255), 100, 39));
        assertNotNull(Pictures.cover(fill(40, 40, 0, 0, 0, 255), 40, 40));
        assertNull(Pictures.cover(new byte[16], 46341, 46341));  // The size in bytes does not fit in an int, and does not match.
    }
}
