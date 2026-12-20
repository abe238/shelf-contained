package io.github.abe238.reader;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Test;

/** The requests of the page for a PDF, and the look at a new one, with a fake in place of PdfPages. */
public class PdfBookTest {
    /** Answers a page only when told to, like a slow one. */
    private static final class Fake implements PdfBook.Pages {
        int open = PdfPages.OK, count = 12, w = 600, h = 800, size = PdfPages.OK, draw = PdfPages.OK;
        boolean slow, closed;
        final List<String> asked = Collections.synchronizedList(new ArrayList<>());
        final List<PdfPages.Answer> held = Collections.synchronizedList(new ArrayList<>());
        @Override public void open(PdfPages.Answer then) { then.got(open, open == PdfPages.OK ? count : 0, 0, null); }
        @Override public void size(int page, PdfPages.Answer then) { asked.add("size " + page); if (slow) held.add(then); else then.got(size, w, h, null); }
        @Override public void draw(int page, int wide, int high, int x, int y, int w, int h, boolean ahead, PdfPages.Answer then) {
            if (w < 1 || h < 1 || w > wide - x || h > high - y || (long) w * h > 720 * 1280) throw new IllegalArgumentException("area");
            asked.add(page + " " + wide + "x" + high + " " + x + "," + y + " " + w + "x" + h + (ahead ? " ahead" : ""));
            if (slow) held.add(then); else then.got(draw, this.w, this.h, draw == PdfPages.OK ? new byte[w * h * 4] : null);
        }
        @Override public void close() { closed = true; }
    }

    private final Fake fake = new Fake();
    private final PdfBook book = new PdfBook(7, fake);
    private final ExecutorService web = Executors.newCachedThreadPool();
    @After public void stop() { web.shutdownNow(); }

    private void open() { book.open((code, a, b, none) -> { }); }
    private int status(String path) { return PdfBook.answer(book, path).status; }
    private Future<Integer> ask(String path) throws Exception {
        int had = fake.held.size();
        Future<Integer> f = web.submit(() -> status(path));
        for (long end = System.nanoTime() + 5000000000L; fake.held.size() == had && System.nanoTime() < end; ) Thread.sleep(2);
        assertEquals("not asked", had + 1, fake.held.size());
        return f;
    }
    private static int get(Future<Integer> f) throws Exception { return f.get(5, TimeUnit.SECONDS); }

    @Test public void aSizeAndAPart() {
        open();
        PdfBook.Reply r = PdfBook.answer(book, "/pdf/7/3/size");
        assertEquals(200, r.status);
        assertEquals("{\"w\":600,\"h\":800}", r.json);
        r = PdfBook.answer(book, "/pdf/7/11/1440/1920/10/20/300/400/1");
        assertEquals(200, r.status);
        assertEquals(300 * 400 * 4, r.rgba.length);
        assertEquals("[size 3, 11 1440x1920 10,20 300x400 ahead]", fake.asked.toString());
    }

    @Test public void wrongNumbersAreRefusedAndNeverThrow() {
        open();
        for (String s : new String[] { "", "/", "/7", "/7/0", "/7/0/", "/7/0/size/", "/7/-1/size", "/7/12/size", "/7/x/size", "/7/9999999999/size", "/99999999999999999999/0/size", "/7/0/SIZE", "/7/\u0663/size",
            "/7/0/600/800/0/0/600/800", "/7/0/600/800/0/0/600/800/2", "/7/0/600/800/0/0/600/800/0/0", "/7/0/600/800/-1/0/600/800/0", "/7/0/600/800/0/0/600.5/800/0", "/7/0/1e3/800/0/0/600/800/0",
            "/7/0/600/800/1/0/600/800/0", "/7/0/600/800/0/1/600/800/0", "/7/0/600/800/0/0/0/800/0", "/7/0/0/0/0/0/0/0/0", "/7/12/600/800/0/0/600/800/0", "/7/0/999999999/999999999/0/0/999999999/999999999/0", "/7/0/2000/2000/0/0/2000/2000/0" })
            assertEquals(s, 400, status("/pdf" + s));
        assertEquals("[]", fake.asked.toString());
    }

    @Test public void onlyTheOpenPdfAnswers() {
        assertEquals("not open yet", 400, status("/pdf/7/0/size"));
        open();
        assertEquals(409, status("/pdf/6/0/size"));
        assertEquals(409, PdfBook.answer(null, "/pdf/7/0/size").status);
        book.close();
        assertTrue(fake.closed);
        assertEquals(409, status("/pdf/7/0/size"));
    }

    @Test public void everyFailureHasItsStatus() {
        open();
        int[][] all = { { PdfPages.DAMAGED, 422 }, { PdfPages.LOCKED, 422 }, { PdfPages.SLOW, 504 }, { PdfPages.DIED, 502 }, { PdfPages.STALE, 409 } };
        for (int[] c : all) {
            fake.size = fake.draw = c[0];
            assertEquals(c[1], status("/pdf/7/0/size"));
            assertEquals(c[1], status("/pdf/7/0/60/80/0/0/60/80/0"));
        }
    }

    @Test public void aNewerPageLetsTheOlderOnesGo() throws Exception {
        open();
        fake.slow = true;
        Future<Integer> first = ask("/pdf/7/1/60/80/0/0/60/80/0"), ahead = ask("/pdf/7/2/60/80/0/0/60/80/1"), size = ask("/pdf/7/4/size");
        assertFalse("one drawn ahead takes nobody's place", first.isDone());
        Future<Integer> next = ask("/pdf/7/3/60/80/0/0/60/80/0");
        assertEquals(409, get(first));
        assertEquals(409, get(ahead));
        fake.held.get(0).got(PdfPages.OK, 600, 800, new byte[4]);  // Too late, and nobody hears it.
        assertFalse(size.isDone() || next.isDone());
        fake.held.get(2).got(PdfPages.OK, 600, 800, null);
        fake.held.get(3).got(PdfPages.OK, 600, 800, new byte[60 * 80 * 4]);
        assertEquals(200, get(size));
        assertEquals(200, get(next));
    }

    @Test public void aPageThatIsBeingDrawnAheadIsNotAskedForAgain() throws Exception {
        open();
        fake.slow = true;
        Future<Integer> ahead = ask("/pdf/7/2/60/80/0/0/60/80/1"), other = ask("/pdf/7/3/60/80/0/0/60/80/1");
        Future<Integer> now = web.submit(() -> status("/pdf/7/2/60/80/0/0/60/80/0"));
        assertEquals("whoever waits for another page goes", 409, get(other));
        assertEquals(2, fake.held.size());
        assertFalse(ahead.isDone() || now.isDone());
        fake.held.get(0).got(PdfPages.OK, 600, 800, new byte[60 * 80 * 4]);
        assertEquals(200, get(ahead));
        assertEquals(200, get(now));
    }

    @Test public void onlyThePageThatIsBeingDrawnIsWaitedFor() throws Exception {
        open();
        fake.slow = true;
        Future<Integer> hangs = ask("/pdf/7/1/60/80/0/0/60/80/0"), ahead = ask("/pdf/7/2/60/80/0/0/60/80/1");
        Future<Integer> now = ask("/pdf/7/2/60/80/0/0/60/80/0");  // Asked again, because only that ends the hanging one.
        assertEquals(409, get(hangs));
        assertEquals(409, get(ahead));
        ask("/pdf/7/2/60/80/0/0/60/60/0");  // Other numbers are another picture.
        assertEquals(409, get(now));
    }

    @Test public void closingFreesAllWhoWaitForOnePage() throws Exception {
        open();
        fake.slow = true;
        Future<Integer> ahead = ask("/pdf/7/2/60/80/0/0/60/80/1"), other = ask("/pdf/7/3/60/80/0/0/60/80/1");
        Future<Integer> now = web.submit(() -> status("/pdf/7/2/60/80/0/0/60/80/0"));
        get(other);
        book.close();
        assertEquals(409, get(ahead));
        assertEquals(409, get(now));
    }

    @Test public void aWrongAreaTakesNobodysPlace() throws Exception {
        open();
        fake.slow = true;
        Future<Integer> first = ask("/pdf/7/1/60/80/0/0/60/80/0");
        assertEquals(400, status("/pdf/7/1/60/80/0/0/61/80/0"));
        fake.held.get(0).got(PdfPages.OK, 600, 800, new byte[4]);
        assertEquals(200, get(first));
    }

    @Test public void onlyAFewAreDrawnAheadAtOnce() throws Exception {
        open();
        fake.slow = true;
        for (int i = 0; i < 4; i++) ask("/pdf/7/" + i + "/60/80/0/0/60/80/1");
        assertEquals(409, status("/pdf/7/5/60/80/0/0/60/80/1"));
        ask("/pdf/7/5/size");
        ask("/pdf/7/5/60/80/0/0/60/80/0");
    }

    @Test public void closingLetsEverybodyGo() throws Exception {
        open();
        fake.slow = true;
        Future<Integer> page = ask("/pdf/7/1/60/80/0/0/60/80/0"), size = ask("/pdf/7/2/size");
        book.close();
        assertEquals(409, get(page));
        assertEquals(409, get(size));
    }

    @Test public void aWaitHasAnEnd() {
        open();
        fake.slow = true;
        book.wait = 50;
        assertEquals(504, status("/pdf/7/1/size"));
    }

    // ---- a new PDF

    private Importer.Info look() { Importer.Info i = PdfBook.look(fake); assertTrue("left open", fake.closed); return i; }

    @Test public void aNewPdfGivesItsPagesAndACover() {
        Importer.Info i = look();
        assertEquals(Importer.OK, i.code);
        assertEquals(12, i.pages);
        assertEquals("300x400 " + 300 * 400 * 4, i.w + "x" + i.h + " " + i.pixels.length);
    }

    @Test public void onlyOpeningDecidesAboutTheBook() {
        int[] codes = { PdfPages.LOCKED, PdfPages.DAMAGED, PdfPages.SLOW, PdfPages.DIED, 99 };
        String[] said = { Importer.LOCKED, Importer.DAMAGED, Importer.STOPPED, Importer.STOPPED, Importer.FAILED };
        for (int i = 0; i < codes.length; i++) { fake.open = codes[i]; assertEquals(said[i], look().code); }
        fake.open = PdfPages.OK;
        for (int c : codes) {
            fake.size = c; fake.draw = PdfPages.OK;
            assertEquals(Importer.OK, look().code);
            assertNull(look().pixels);
            fake.size = PdfPages.OK; fake.draw = c;
            assertEquals(Importer.OK, look().code);
            assertNull(look().pixels);
        }
    }

    @Test public void aCoverOfAnyShapeFits() {
        int[][] all = { { 100, 10000, 500 }, { 1, 14400, 500 }, { 14400, 1, 1 }, { 1, 1, 300 }, { 595, 842, 425 } };
        for (int[] s : all) {
            fake.w = s[0]; fake.h = s[1];
            Importer.Info i = look();
            assertEquals(300, i.w);
            assertEquals(s[2], i.h);
            assertEquals(i.w * i.h * 4, i.pixels.length);
        }
    }
}
