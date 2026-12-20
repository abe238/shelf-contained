package io.github.abe238.reader;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.DisplayMetrics;
import android.util.SparseIntArray;
import android.view.Display;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * One open PDF. The pages are drawn by PdfService, whose answers are not trusted: they are numbers and pixels, checked here.
 * When its process dies or takes too long, it is dropped, and the next question starts a new one.
 * Every question is answered exactly once, on the main thread, unless close() or forget() comes first.
 * One at a time for each of the two services: close the old one before the new one opens.
 * What failed is not tried again for ever: a file that did not open, and a page that took too long or ended its process three times, get
 * the same answer until the end. For "Try again" the page opens the PDF again, with a new PdfPages.
 */
final class PdfPages {
    /** SLOW: no answer in time. DIED: the process ended, also when tried again. STALE: not answered, because a newer page was asked for. BIG: more pages than MOST_PAGES. */
    static final int OK = PdfService.OK, LOCKED = PdfService.LOCKED, DAMAGED = PdfService.DAMAGED, SLOW = 3, DIED = 4, STALE = 5, BIG = 6;
    static final int OPEN_MS = 20000, PAGE_MS = 15000, HURRY_MS = 2000;
    static final int MOST_PAGES = 10000, MOST_POINTS = 14400;
    private static final int OPEN_TRIES = 2, PAGE_TRIES = 3;

    /** a and b: the number of pages and 0, or the width and height of a page in points. rgba: the pixels of a drawn page, else null. */
    interface Answer { void got(int code, int a, int b, byte[] rgba); }

    private static final class Job {
        int what, page, bytes;
        int[] area = {};
        boolean ahead;
        Answer then;
    }

    private final Context app;
    private final File file;
    private final Class<?> service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Job> jobs = new ArrayDeque<>();
    private final SparseIntArray failed = new SparseIntArray();  // How often the process ended on a page.
    private Job running;
    private Link link;
    private int count, refused, pictures;  // Pages of the file. Why it did not open, or OK. Pictures on their way to the main thread.
    private boolean asked;  // The running question is with the service. Before that the file is opened, which helps the next question too.
    private volatile boolean closed, hurry;
    private volatile long until;

    PdfPages(Context c, File file, boolean importing) {
        app = c.getApplicationContext();  // An activity would take the connection down with it, at a time of its own.
        this.file = file;
        service = importing ? PdfService.Import.class : PdfService.class;
        Thread t = new Thread(this::work, "pdf");
        t.setDaemon(true);
        t.start();
    }

    void open(Answer then) { ask(PdfService.OPEN, 0, false, then); }

    /** The size of a page in points, as it is shown: turned, and without what its crop box hides. Pages count from 0. */
    void size(int page, Answer then) { ask(PdfService.SIZE, page, false, then); }

    /**
     * Draws w x h pixels from x, y on, of a page that is wide x high pixels as a whole. Never more than the screen has.
     * A page for the screen takes the place of all that still wait, except for its own size. One drawn ahead waits for its turn.
     */
    void draw(int page, int wide, int high, int x, int y, int w, int h, boolean ahead, Answer then) {
        DisplayMetrics d = new DisplayMetrics();
        ((DisplayManager) app.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(d);
        if (x < 0 || y < 0 || w < 1 || h < 1 || (long) x + w > wide || (long) y + h > high || (long) w * h > (long) d.widthPixels * d.heightPixels) throw new IllegalArgumentException("area");
        ask(PdfService.DRAW, page, ahead, then, wide, high, x, y, w, h);
    }

    private synchronized void ask(int what, int page, boolean ahead, Answer then, int... area) {
        if (closed) return;
        Job j = new Job();
        j.what = what;
        j.page = page;
        j.ahead = ahead;
        j.then = then;
        j.area = area;
        if (what == PdfService.DRAW) j.bytes = area[4] * area[5] * 4;
        if (what == PdfService.DRAW && !ahead) {
            for (Iterator<Job> i = jobs.iterator(); i.hasNext(); ) {
                Job old = i.next();
                if (old.what == PdfService.DRAW || old.what == PdfService.SIZE && old.page != page) { i.remove(); tell(old, STALE, 0, 0, null); }
            }
            if (running != null && (running.what == PdfService.DRAW || running.what == PdfService.SIZE && running.page != page) && !hurry) {  // Often it is nearly done. A hanging one must not hold up the new one.
                hurry = true;
                if (asked) until = Math.min(until, SystemClock.uptimeMillis() + HURRY_MS);
            }
        }
        jobs.add(j);
        notifyAll();
    }

    /** Lets go of a question that still waits for its turn. No answer comes. One that is running goes on. */
    synchronized void forget(Answer then) {
        for (Iterator<Job> i = jobs.iterator(); i.hasNext(); ) if (i.next().then == then) i.remove();
    }

    /**
     * Ends the process, also in the middle of a page, and lets go of all pictures. Returns at once. After it no answer comes when it is called on
     * the main thread. On another thread, one answer that is just being given may still be under way. It is not waited for, because the
     * caller may hold a lock which that answer wants.
     */
    void close() {
        synchronized (this) { closed = true; jobs.clear(); main.removeCallbacksAndMessages(null); notifyAll(); }
        drop();
    }

    private synchronized void tell(Job j, int code, int a, int b, byte[] rgba) {
        if (closed) return;
        if (rgba != null) pictures++;
        main.post(() -> {
            if (!closed) j.then.got(code, a, b, rgba);
            if (rgba != null) synchronized (this) { pictures--; notifyAll(); }
        });
    }

    // ---- from here on, the thread of this PDF

    private void work() {
        for (;;) {
            Job j;
            synchronized (this) {
                running = null;
                // The next picture is made when the last one has arrived. A busy main thread would let them pile up, at several MB each.
                try { while (!closed && (jobs.isEmpty() || pictures > 0 && jobs.peek().what == PdfService.DRAW)) wait(); } catch (InterruptedException never) { return; }
                if (closed) return;
                j = running = jobs.remove();
                hurry = false;
            }
            try { run(j); }
            catch (IOException | RuntimeException | OutOfMemoryError x) { MainActivity.log("pdf", x); drop(); tell(j, DIED, 0, 0, null); }
        }
    }

    private void run(Job j) throws IOException {
        for (;;) {
            int n = failed.get(j.page);
            if (j.what != PdfService.OPEN && n >= PAGE_TRIES) { tell(j, n > PAGE_TRIES ? SLOW : DIED, 0, 0, null); return; }
            synchronized (this) { asked = false; }
            int code = ready();
            if (code != OK || j.what == PdfService.OPEN) { tell(j, code, code == OK ? count : 0, 0, null); return; }
            Link l;
            synchronized (this) {
                if (hurry) { tell(j, STALE, 0, 0, null); return; }
                l = link;
                asked = true;
                until = SystemClock.uptimeMillis() + PAGE_MS;
            }
            int[] head = new int[3];
            byte[] rgba = l == null ? null : l.ask(j.what, j.bytes, head, j);
            if (rgba != null) {
                failed.delete(j.page);
                boolean fits = head[0] == OK && head[1] > 0 && head[1] <= MOST_POINTS && head[2] > 0 && head[2] <= MOST_POINTS;
                if (fits) tell(j, OK, head[1], head[2], j.what == PdfService.DRAW ? rgba : null); else tell(j, DAMAGED, 0, 0, null);
                return;
            }
            boolean late = left() == 0;
            drop();
            if (closed) return;
            if (hurry) { tell(j, STALE, 0, 0, null); return; }
            failed.put(j.page, late ? PAGE_TRIES + 1 : n + 1);  // What hung once would hang again.
        }
    }

    /** Starts a process and opens the file in it, if there is none. */
    private int ready() {
        for (int i = 1; ; i++) {
            Link l;
            synchronized (this) {
                if (closed) return DIED;
                if (link != null && !link.over) return OK;
                if (refused != OK) return refused;
                l = link = new Link();
                until = SystemClock.uptimeMillis() + OPEN_MS;
            }
            int[] head = new int[3];
            boolean heard = false;
            try { heard = l.start() && l.ask(PdfService.OPEN, 0, head, null) != null; }
            catch (IOException | RuntimeException x) { MainActivity.log("pdf", x); i = OPEN_TRIES; }  // No such file, or no process without rights.
            if (heard) {
                count = head[1];
                int code = opened(head[0], count);
                if (code == OK) return OK;
                drop();
                return refused = code;
            }
            boolean late = left() == 0;
            drop();
            if (late || i == OPEN_TRIES) return refused = late ? SLOW : DIED;
        }
    }

    /** What the answer of the service to OPEN means. */
    static int opened(int status, int count) {
        if (status == OK && count > 0) return count <= MOST_PAGES ? OK : BIG;
        return status == LOCKED ? LOCKED : DAMAGED;
    }

    private long left() { return closed ? 0 : Math.max(0, until - SystemClock.uptimeMillis()); }

    /** Lets the process go. Without this, Android would start a dead one again by itself. */
    private void drop() {
        Link l;
        synchronized (this) { l = link; link = null; }
        if (l != null) l.end();
    }

    /** For the test screen. */
    synchronized Link link() { return link; }

    /** The connection to one process. */
    final class Link implements ServiceConnection {
        IBinder to;
        int uid, pid;
        private boolean bound;
        private volatile boolean over;

        @Override public synchronized void onServiceConnected(ComponentName n, IBinder b) { to = b; notifyAll(); }

        @Override public void onServiceDisconnected(ComponentName n) {
            end();
            synchronized (PdfPages.this) { if (link == this) link = null; }
        }

        boolean start() throws IOException {
            synchronized (this) {
                if (over) return false;
                bound = true;
                if (!app.bindService(new Intent(app, service), this, Context.BIND_AUTO_CREATE)) return false;
            }
            synchronized (this) {
                while (!over && left() > 0 && to == null) try { wait(Math.min(left() + 1, 100)); } catch (InterruptedException never) { return false; }
                if (over || to == null) return false;
            }
            // This checks the manifest. A new process has seen no file yet, so its word is good. It gets nothing to call us by: a process that was taken over could flood us through it.
            int[] head = new int[3];
            if (ask(PdfService.HELLO, 0, head, null) == null) return false;
            uid = head[1];
            pid = head[2];
            if (uid % 100000 < 99000) throw new SecurityException("not isolated: " + uid);  // Android gives these numbers to processes without rights.
            return true;
        }

        /** Null when no whole answer came in time. The numbers go to head, and the pixels are what it returns. */
        byte[] ask(int what, int bytes, int[] head, Job j) throws IOException {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            try {
                Parcel p = Parcel.obtain();
                try (ParcelFileDescriptor pdf = what == PdfService.OPEN ? ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) : null) {
                    p.writeFileDescriptor(pipe[1].getFileDescriptor());
                    if (pdf != null) p.writeFileDescriptor(pdf.getFileDescriptor());
                    if (j != null) { p.writeInt(j.page); for (int n : j.area) p.writeInt(n); }
                    to.transact(what, p, null, IBinder.FLAG_ONEWAY);
                }
                catch (RemoteException x) { return null; }
                finally { p.recycle(); pipe[1].close(); }  // With this end open, the death of the other side would not be heard.
                byte[] b = read(pipe[0], 12);
                if (b == null) return null;
                ByteBuffer.wrap(b).asIntBuffer().get(head);
                return head[0] == OK ? read(pipe[0], bytes) : b;
            } finally { pipe[0].close(); }
        }

        private byte[] read(ParcelFileDescriptor from, int bytes) {
            byte[] b = new byte[bytes];
            StructPollfd f = new StructPollfd();
            f.fd = from.getFileDescriptor();
            f.events = (short) OsConstants.POLLIN;
            for (int at = 0; at < bytes; ) try {
                if (left() == 0) return null;
                if (Os.poll(new StructPollfd[] { f }, (int) Math.min(left() + 1, 100)) == 0) continue;
                int n = Os.read(f.fd, b, at, bytes - at);
                if (n <= 0) return null;
                at += n;
            }
            catch (ErrnoException | IOException x) { if (!(x instanceof ErrnoException) || ((ErrnoException) x).errno != OsConstants.EINTR) return null; }
            return b;
        }

        synchronized void end() {
            if (bound && !over) app.unbindService(this);
            over = true;
            notifyAll();
        }
    }
}
