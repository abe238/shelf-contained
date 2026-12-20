package io.github.abe238.reader;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The PDF that is open, for those who have to wait for an answer: the threads of the WebView that ask for /pdf/..., and the importer.
 * PdfPages answers on the main thread, so nothing that waits here may be called there.
 */
final class PdfBook {
    /** What PdfPages can do. Only there so that a test can stand in for it. */
    interface Pages {
        void open(PdfPages.Answer then);
        void size(int page, PdfPages.Answer then);
        void draw(int page, int wide, int high, int x, int y, int w, int h, boolean ahead, PdfPages.Answer then);
        void forget(PdfPages.Answer then);
        void close();
    }

    static Pages pages(Context c, File file, boolean importing) {
        PdfPages p = new PdfPages(c, file, importing);
        return new Pages() {
            @Override public void open(PdfPages.Answer then) { p.open(then); }
            @Override public void size(int page, PdfPages.Answer then) { p.size(page, then); }
            @Override public void draw(int page, int wide, int high, int x, int y, int w, int h, boolean ahead, PdfPages.Answer then) { p.draw(page, wide, high, x, y, w, h, ahead, then); }
            @Override public void forget(PdfPages.Answer then) { p.forget(then); }
            @Override public void close() { p.close(); }
        };
    }

    /** A question that somebody waits for. The first answer counts. */
    private static final class Question implements PdfPages.Answer {
        final int[] draws;  // The numbers of the picture, without AHEAD, or null when it is no picture.
        private final CountDownLatch done = new CountDownLatch(1);
        int code = PdfPages.SLOW, a, b;
        byte[] rgba;

        final int page;
        boolean ahead;  // A picture that nobody needs yet.

        Question() { this(0, false); }
        Question(int page, boolean ahead, int... draws) { this.page = page; this.ahead = ahead; this.draws = draws.length == 0 ? null : draws; }

        @Override public synchronized void got(int code, int a, int b, byte[] rgba) {
            if (done.getCount() == 0) return;
            this.code = code; this.a = a; this.b = b; this.rgba = rgba;
            done.countDown();
        }

        /** The code of the answer, or SLOW when there is none in time. */
        int await(long ms) {
            try { return done.await(ms, TimeUnit.MILLISECONDS) ? code : PdfPages.SLOW; } catch (InterruptedException never) { return PdfPages.SLOW; }
        }
    }

    /** The answer to a request of the page: an HTTP status, and with 200 either the size of a page as JSON or its pixels. */
    static final class Reply {
        final int status;
        final String json;
        final byte[] rgba;
        Reply(int status, String json, byte[] rgba) { this.status = status; this.json = json; this.rgba = rgba; }
    }

    // T/PAGE/size or T/PAGE/WIDE/HIGH/X/Y/W/H/AHEAD. Nine digits always fit into an int.
    private static final Pattern ASKED = Pattern.compile("/pdf/([0-9]{1,9})/([0-9]{1,9})/(?:size|([0-9]{1,9})/([0-9]{1,9})/([0-9]{1,9})/([0-9]{1,9})/([0-9]{1,9})/([0-9]{1,9})/([01]))");

    /** A WebView on four cores answers about six requests at once. The seventh waits a second, also when it is a cover or the page that is wanted now. */
    private static final int MOST_WAITING = 4;

    final int key;  // The T in the addresses.
    long wait = PdfPages.PAGE_MS;
    private final Pages pages;
    private final List<Question> waiting = new ArrayList<>();  // In the order they were asked. One stands here once for each thread that waits for it.
    private boolean closed;
    private volatile int count;

    PdfBook(int key, Pages pages) { this.key = key; this.pages = pages; }

    /** Returns at once. Later then.got has the number of pages, on the main thread, unless the book was closed. */
    void open(PdfPages.Answer then) {
        pages.open((code, n, b, none) -> {
            if (code == PdfPages.OK) count = n;
            then.got(code, n, b, none);
        });
    }

    /** Ends the process, and lets everybody go who still waits. */
    void close() {
        pages.close();  // From here on PdfPages answers nobody.
        synchronized (this) {
            closed = true;
            for (Question q : waiting) q.got(PdfPages.STALE, 0, 0, null);
        }
    }

    /** Waits for the answer to a request of the page, on the thread of that request. open is the PDF that is open now, or null. */
    static Reply answer(PdfBook open, String path) {
        Matcher m = ASKED.matcher(path);
        if (!m.matches()) return new Reply(400, null, null);
        int[] n = new int[m.groupCount()];  // T, PAGE, WIDE, HIGH, X, Y, W, H, AHEAD
        for (int i = 0; i < n.length; i++) if (m.group(i + 1) != null) n[i] = Integer.parseInt(m.group(i + 1));
        return open == null || open.key != n[0] ? new Reply(409, null, null) : open.answer(m.group(3) != null, n);
    }

    private Reply answer(boolean draws, int[] n) {
        if (n[1] >= count) return new Reply(400, null, null);
        Question q = draws ? new Question(n[1], n[8] == 1, Arrays.copyOf(n, 8)) : new Question(n[1], false);
        synchronized (this) {
            if (closed || n[8] == 1 && waiting.size() >= MOST_WAITING) return new Reply(409, null, null);
            // The first one waiting is the one being drawn. A page that only waits behind another is asked for again, because that ends the other.
            boolean drawn = draws && n[8] == 0 && !waiting.isEmpty() && Arrays.equals(waiting.get(0).draws, q.draws);
            if (drawn) { q = waiting.get(0); q.ahead = false; }
            if (!draws) {
                // The newest size is the one that is wanted. Older ones, and then pictures drawn ahead, make room for it.
                for (Question old; waiting.size() >= MOST_WAITING && (old = oldest()) != null; ) { waiting.remove(old); pages.forget(old); old.got(PdfPages.STALE, 0, 0, null); }
                pages.size(n[1], q);
            } else {
                if (!drawn) try { pages.draw(n[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8] == 1, q); }
                catch (IllegalArgumentException area) { return new Reply(400, null, null); }  // Not on the page, or more than the screen has.
                // PdfPages lets a page that it is drawing go on for a moment. Whoever waits for it need not.
                if (n[8] == 0) for (Iterator<Question> i = waiting.iterator(); i.hasNext(); ) {
                    Question old = i.next();
                    if (old != q && (old.draws != null || old.page != n[1])) { i.remove(); old.got(PdfPages.STALE, 0, 0, null); }
                }
            }
            waiting.add(q);
        }
        int code = q.await(wait);
        synchronized (this) { waiting.remove(q); }
        switch (code) {
            case PdfPages.OK: return draws ? new Reply(200, null, q.rgba) : new Reply(200, "{\"w\":" + q.a + ",\"h\":" + q.b + "}", null);
            case PdfPages.STALE: return new Reply(409, null, null);
            case PdfPages.SLOW: return new Reply(504, null, null);
            case PdfPages.DIED: return new Reply(502, null, null);
            default: return new Reply(422, null, null);
        }
    }

    /** What is wanted least of all that wait, or null. Never the first, which PdfPages has begun with. */
    private Question oldest() {
        for (int i = 1; i < waiting.size(); i++) if (waiting.get(i).draws == null) return waiting.get(i);
        for (int i = 1; i < waiting.size(); i++) if (waiting.get(i).ahead) return waiting.get(i);
        return null;
    }

    /** Why a PDF did not open, in the words of the page. */
    static String why(int code) {
        switch (code) {
            case PdfPages.LOCKED: return Importer.LOCKED;
            case PdfPages.DAMAGED: return Importer.DAMAGED;
            case PdfPages.BIG: return Importer.TOO_BIG;
            case PdfPages.SLOW: case PdfPages.DIED: return Importer.STOPPED;
            default: return Importer.FAILED;
        }
    }

    // ---- a PDF that is being added

    private static final int COVER = 300, TALLEST = 500;  // Together fewer pixels than the smallest screen has.

    /** Opens a new PDF, draws the top of its first page for the cover, and closes it. A page that cannot be drawn is no reason to refuse the book. */
    static Importer.Info look(Pages p) {
        try {
            Question open = new Question(), size = new Question(), draw = new Question();
            p.open(open);
            int code = open.await(2 * PdfPages.OPEN_MS);  // It may be tried twice.
            if (code != PdfPages.OK) return new Importer.Info(why(code), 0, 0, 0, null);
            p.size(0, size);
            if (size.await(PdfPages.PAGE_MS) != PdfPages.OK) return new Importer.Info(Importer.OK, open.a, 0, 0, null);
            int high = (int) Math.max(1, Math.round((double) COVER * size.b / size.a)), h = Math.min(TALLEST, high);
            p.draw(0, COVER, high, 0, 0, COVER, h, false, draw);
            return new Importer.Info(Importer.OK, open.a, COVER, h, draw.await(PdfPages.PAGE_MS) == PdfPages.OK ? draw.rgba : null);
        } finally { p.close(); }
    }
}
