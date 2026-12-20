package io.github.abe238.reader;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;

/**
 * Checks the PDF part on a real device. tools/pdf-test.sh starts it and reads the result from the log.
 * Extras: run = names of tests with commas between them, or "all". file = a PDF for "web", else one is made.
 */
public final class PdfTest extends Activity {
    private static final String TAG = "PdfTest", ALL = "isolated,codes,again,refused,turns,ceiling,hang,late,nested,hog,evil,stuck,watchdog,die,idle,two,stale,close,order,sizes,picture,boxes,shifts,night,web";
    private File dir;
    private int bad, width, height;
    private WebView web;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        dir = new File(getFilesDir(), "pdftest");
        dir.mkdirs();
        DisplayMetrics m = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(m);
        width = m.widthPixels;
        height = m.heightPixels;
        say("begin " + getIntent().getStringExtra("id"));
        String run = getIntent().getStringExtra("run");
        web = new WebView(this);
        setContentView(web);
        new Thread(() -> {
            for (String name : (run == null || run.equals("all") ? ALL : run).split(",")) {
                long t = SystemClock.uptimeMillis();
                try { Method f = PdfTest.class.getDeclaredMethod(name); f.invoke(this); }
                catch (Throwable x) { bad++; Log.e(TAG, "FAILED " + name, x.getCause() == null ? x : x.getCause()); }
                say("end " + name + " " + (SystemClock.uptimeMillis() - t) + " ms");
            }
            SystemClock.sleep(200);
            check("every answer came once, on the main thread", faults.isEmpty(), faults);
            say("DONE " + bad + " failed");
        }, "test").start();
    }

    private static void say(String s) { Log.i(TAG, s); }
    private void check(String what, boolean ok, Object seen) { if (!ok) bad++; say((ok ? "ok " : "FAILED ") + what + ": " + seen); }

    // ---- PdfPages, but waiting for each answer

    private static final List<String> faults = Collections.synchronizedList(new ArrayList<>());  // Answers that came twice, or not on the main thread.

    private static final class Got { int code = -1, a, b, w, h; byte[] rgba; long ms; final AtomicInteger times = new AtomicInteger(); final CountDownLatch done = new CountDownLatch(1);
        @Override public String toString() { return "code " + code + " " + a + "x" + b + " " + ms + " ms"; } }
    private interface Ask { void of(PdfPages.Answer a); }

    private static Got start(Ask q) {
        Got g = new Got();
        long t = SystemClock.uptimeMillis();
        q.of((code, a, b, rgba) -> {
            if (Looper.myLooper() != Looper.getMainLooper()) faults.add("not on the main thread");
            if (g.times.incrementAndGet() > 1) { faults.add("answered again: " + code); return; }
            g.code = code; g.a = a; g.b = b; g.rgba = rgba; g.ms = SystemClock.uptimeMillis() - t; g.done.countDown();
        });
        return g;
    }
    private static Got end(Got g) throws Exception { if (!g.done.await(100, TimeUnit.SECONDS)) throw new Exception("no answer"); return g; }
    private static Got open(PdfPages p) throws Exception { return end(start(p::open)); }

    /** The whole page at the width of the screen, or less when it is too high. */
    private Got whole(PdfPages p, int page, boolean ahead) throws Exception {
        Got s = end(start(a -> p.size(page, a)));
        if (s.code != 0) return s;
        double z = Math.min((double) width / s.a, (double) height / s.b);
        return start(p, page, Math.max(1, (int) (s.a * z)), Math.max(1, (int) (s.b * z)), ahead);
    }
    private static Got start(PdfPages p, int page, int w, int h, boolean ahead) {
        Got g = start(a -> p.draw(page, w, h, 0, 0, w, h, ahead, a));
        g.w = w; g.h = h;
        return g;
    }
    private Got shown(PdfPages p, int page) throws Exception { Got g = whole(p, page, false); return end(g); }

    /** The page number that the pixels show, or -1. */
    private static int number(Got g) {
        if (g.rgba == null) return -1;
        int n = 0;
        if (!dark(g, 60, 760) || !dark(g, 540, 760) || dark(g, 300, 760)) return -1;
        for (int i = 0; i < 12; i++) if (dark(g, 85 + i * 37, 715)) n |= 1 << i;
        return n;
    }
    private static boolean dark(Got g, int x, int y) { return (g.rgba[((int) ((800 - y) / 800.0 * g.h) * g.w + (int) (x / 600.0 * g.w)) * 4 + 1] & 255) < 128; }

    private File numbered(int n) throws Exception { File f = new File(dir, "n" + n + ".pdf"); if (!f.exists()) PdfFiles.numbered(f, n); return f; }
    private File hanging() throws Exception { File f = new File(dir, "hang.pdf"); if (!f.exists()) PdfFiles.hanging(f, 200000); return f; }

    private static void hook(PdfPages p, int code, int n) throws Exception {
        Parcel in = Parcel.obtain();
        in.writeInt(n);
        p.link().to.transact(code, in, null, code == PdfHooks.SLEEP ? IBinder.FLAG_ONEWAY : 0);  // The others must not wait behind a page.
        in.recycle();
    }
    private static int[] stats(PdfPages p) throws Exception {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        p.link().to.transact(PdfHooks.STATS, in, out, 0);
        int[] s = { out.readInt(), out.readInt(), out.readInt() };
        in.recycle();
        out.recycle();
        return s;
    }

    private static final List<IBinder> held = new ArrayList<>();  // Without it they are cleaned away, and nobody hears of the death.

    /** The script looks after the test whether these processes are really gone. */
    private static CountDownLatch watch(PdfPages p) throws Exception {
        CountDownLatch gone = new CountDownLatch(1);
        IBinder to = p.link().to;
        held.add(to);
        to.linkToDeath(gone::countDown, 0);
        say("pid " + p.link().pid + " uid " + p.link().uid);
        return gone;
    }

    // ---- the tests

    void isolated() throws Exception {
        PdfPages p = new PdfPages(this, numbered(40), false);
        Got g = open(p);
        check("open", g.code == 0 && g.a == 40, g);
        int uid = p.link().uid;
        check("isolated uid", uid % 100000 >= 99000 && uid != android.os.Process.myUid(), uid + ", the app has " + android.os.Process.myUid());
        File secret = new File(dir, "secret");
        try (FileOutputStream f = new FileOutputStream(secret)) { f.write(1); }
        try (ServerSocket s = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            String here = PdfHooks.probe(secret.getPath(), s.getLocalPort());
            Parcel in = Parcel.obtain(), out = Parcel.obtain();
            in.writeString(secret.getPath());
            in.writeInt(s.getLocalPort());
            p.link().to.transact(PdfHooks.PROBE, in, out, 0);
            String there = out.readString();
            check("the app can", here.equals("file yes, folder yes, network yes"), here);
            check("the service cannot", "file no, folder no, network no".equals(there), there);
        }
        say("pid " + p.link().pid + " uid " + uid);
        say("rank " + p.link().pid + " " + android.os.Process.myPid());
        SystemClock.sleep(4000);  // The script reads both ranks now.
        p.close();
    }

    void codes() throws Exception {
        File f = new File(dir, "x.pdf");
        PdfFiles.locked(f);
        one("locked", f, PdfPages.LOCKED);
        PdfFiles.count(f, "0", 0);
        one("no pages", f, PdfPages.DAMAGED);
        try (FileOutputStream o = new FileOutputStream(f)) { o.write("%PDF-1.4\nnothing".getBytes()); }
        one("damaged", f, PdfPages.DAMAGED);
        PdfFiles.count(f, "2000000000", 2);
        PdfPages p = new PdfPages(this, f, false);
        Got g = open(p);
        say("a false count of 2000000000: " + g);
        if (g.code == 0) check("a page that is not there", shown(p, g.a + 5).code == PdfPages.DAMAGED, "");
        else check("a false count", g.code == PdfPages.DAMAGED || g.code == PdfPages.DIED || g.code == PdfPages.BIG, g);
        p.close();
    }
    private void one(String what, File f, int code) throws Exception {
        PdfPages p = new PdfPages(this, f, true);
        Got g = open(p);
        check(what, g.code == code, g);
        p.close();
    }

    /** A second PDF in the same process shows its own pages, also when the first one was not closed. */
    void again() throws Exception {
        File other = new File(dir, "other.pdf");
        PdfFiles.numbered(other, 50, 1000);
        PdfPages a = new PdfPages(this, numbered(40), false), b = new PdfPages(this, other, false);
        open(a);
        int first = number(shown(a, 0));
        open(b);
        Got g = shown(b, 0);
        check("the page of the second PDF", first == 0 && number(g) == 1000 && a.link().pid == b.link().pid, first + " and " + number(g));
        a.close();
        b.close();
    }

    /** A file that did not open is not tried again and again. The page makes a new PdfPages for that. */
    void refused() throws Exception {
        File f = new File(dir, "x.pdf");
        try (FileOutputStream o = new FileOutputStream(f)) { o.write("%PDF-1.4\nnothing".getBytes()); }
        PdfPages p = new PdfPages(this, f, false);
        Got g = open(p);
        PdfFiles.numbered(f, 5, 0);
        List<Got> all = new ArrayList<>();
        for (int i = 0; i < 20; i++) all.add(start(a -> p.size(1, a)));
        int same = 0;
        for (Got x : all) if (end(x).code == g.code) same++;
        check("damaged stays damaged", g.code == PdfPages.DAMAGED && same == 20 && all.get(19).ms < 100, same + " of 20, the last after " + all.get(19).ms + " ms");
        p.close();
        PdfPages q = new PdfPages(this, f, false);
        check("a new one looks again", number(shown(q, 1)) == 1, "");
        q.close();
        PdfPages none = new PdfPages(this, new File(dir, "none.pdf"), false);
        check("no file", open(none).code == PdfPages.DIED, "");
        none.close();
    }

    private static long heap() { Runtime r = Runtime.getRuntime(); r.gc(); System.runFinalization(); r.gc(); return (r.totalMemory() - r.freeMemory()) >> 10; }

    /** While the main thread is busy, pictures must not pile up on their way to it. Closing lets go of them, and no answer comes. */
    void ceiling() throws Exception {
        PdfPages p = new PdfPages(this, numbered(40), false);
        open(p);
        CountDownLatch go = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> { try { go.await(20, TimeUnit.SECONDS); } catch (InterruptedException x) { } p.close(); });
        SystemClock.sleep(200);
        long before = heap();
        int one = width * height / 256;
        List<Got> all = new ArrayList<>();
        for (int i = 0; i < 8; i++) all.add(start(p, i, width, height, true));
        SystemClock.sleep(2000);
        long full = heap() - before;
        check("pictures that wait", full >= one / 2 && full <= one * 5 / 2, full + " KB for 8 of " + one);
        go.countDown();
        SystemClock.sleep(700);
        int came = 0;
        for (Got g : all) came += g.times.get();
        long after = heap() - before;
        check("closed on the main thread, it lets go", came == 0 && after < one / 2, came + " answers, " + after + " KB");
    }

    /** The owner may close while it holds a lock that the answer wants. So close() must not wait for an answer that is being given. */
    void order() throws Exception {
        Object lock = new Object();
        CountDownLatch in = new CountDownLatch(1), out = new CountDownLatch(1);
        PdfPages p = new PdfPages(this, numbered(40), false);
        p.open((code, a, b, none) -> { in.countDown(); synchronized (lock) { out.countDown(); } });
        long t;
        synchronized (lock) {
            in.await(20, TimeUnit.SECONDS);
            t = SystemClock.uptimeMillis();
            p.close();
            t = SystemClock.uptimeMillis() - t;
        }
        check("close while an answer waits for us", t < 500 && out.await(3, TimeUnit.SECONDS), t + " ms");
    }

    /** A page nobody wants any more loses its process. The new page comes at once, and the old one is not tried again. */
    void late() throws Exception {
        PdfPages p = new PdfPages(this, hanging(), false);
        open(p);
        Got old = start(p, 1, 600, 800, false);
        SystemClock.sleep(300);
        Got next = start(p, 2, 600, 800, false);
        hook(p, PdfHooks.DIE, 0);
        end(old);
        end(next);
        check("a dead old page", old.code == PdfPages.STALE && number(next) == 2 && next.ms < 1000, old + " | " + next);
        p.close();
    }

    /** With no memory left in it, the process cannot draw. A fresh one can. */
    void hog() throws Exception {
        PdfPages p = new PdfPages(this, numbered(40), false);
        open(p);
        int pid = p.link().pid;
        hook(p, PdfHooks.HOG, 0);
        Got g = end(start(p, 3, width, height, false));
        check("no memory left", number(g) == 3 && p.link().pid != pid, g);
        p.close();
    }

    /** In place of the service, one that was taken over. It gets the pipe like the real one. */
    private static final class Evil extends Binder {
        static final String[] WAYS = { "a code nobody knows", "a page of -1 points", "a page too large", "half a head", "half a picture", "more than the picture", "nothing", "a byte now and then" };
        private final int way;
        Evil(int way) { this.way = way; }
        @Override protected boolean onTransact(int code, Parcel in, Parcel reply, int flags) {
            ParcelFileDescriptor to = in.readFileDescriptor();
            new Thread(() -> {
                try (FileOutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(to)) {
                    ByteBuffer b = ByteBuffer.allocate(12 + 600 * 800 * 4 + 5000000);
                    b.putInt(way == 0 ? 77 : 0).putInt(way == 1 ? -1 : 600).putInt(way == 2 ? Integer.MAX_VALUE : 800);
                    if (way == 6) SystemClock.sleep(8000);
                    else if (way == 7) for (int i = 0; i < 400; i++) { out.write(b.array(), i, 1); SystemClock.sleep(20); }
                    else out.write(b.array(), 0, way == 3 ? 5 : way == 4 ? 900000 : way == 5 ? b.capacity() : 12 + 600 * 800 * 4);
                } catch (Exception closed) { }
            }).start();
            return true;
        }
    }
    void evil() throws Exception {
        for (int way = 0; way < Evil.WAYS.length; way++) {
            PdfPages p = new PdfPages(this, numbered(40), false);
            open(p);
            p.link().to = new Evil(way);
            Got g = start(p, 3, 600, 800, way > 5);
            if (way > 5) SystemClock.sleep(100);
            Got next = start(p, 4, 600, 800, way > 5 ? false : true);
            end(g);
            end(next);
            boolean ok = way < 3 ? g.code == PdfPages.DAMAGED && g.rgba == null : way < 5 ? number(g) == 3 && number(next) == 4 : way == 5 ? g.code == PdfPages.OK && g.rgba.length == 600 * 800 * 4 : g.code == PdfPages.STALE && number(next) == 4 && next.ms < 3000;
            check("from a bad service: " + Evil.WAYS[way], ok, g + " | " + next);
            p.close();
        }
    }

    /** A service that does not listen when it is told to end. Only Android can end it then. */
    void stuck() throws Exception {
        PdfPages p = new PdfPages(this, numbered(40), false);
        open(p);
        int pid = p.link().pid;
        CountDownLatch gone = watch(p);
        hook(p, PdfHooks.STUCK, 0);
        p.close();
        long t = SystemClock.uptimeMillis();
        PdfPages q = new PdfPages(this, numbered(40), false);
        Got g = shown(q, 3);
        check("the next PDF comes from another process", number(g) == 3 && q.link().pid != pid, g + ", " + q.link().pid + " after " + pid);
        check("one that will not end is ended", gone.await(40, TimeUnit.SECONDS), SystemClock.uptimeMillis() - t + " ms");
        q.close();
    }

    /** The script counts the processes that draw while this waits. From in here they cannot be seen on newer Android. */
    private static void count(int n) { say("count " + n); SystemClock.sleep(5000); }

    void turns() throws Exception {
        PdfPages p = new PdfPages(this, numbered(400), false);
        open(p);
        int pid = p.link().pid, wrong = 0;
        int[] here = null, there = null;
        List<Long> ms = new ArrayList<>();
        for (int i = 0; i <= 900; i++) {  // Pages 0 to 300, and then twice again.
            Got g = shown(p, i % 301);
            ms.add(g.ms);
            if (g.code != 0 || number(g) != i % 301) wrong++;
            g.rgba = null;
            if (i == 50 || i % 150 == 0 && i > 0) {
                Runtime.getRuntime().gc(); System.runFinalization(); Runtime.getRuntime().gc();
                int[] a = PdfHooks.stats(), b = stats(p);
                say("turn " + i + " app files " + a[0] + " KB " + a[1] + " threads " + a[2] + " | service files " + b[0] + " KB " + b[1] + " threads " + b[2]);
                if (i == 450) { here = a; there = b; }  // The service keeps a little of each new page, so only pages seen before can show a leak.
                if (i == 900) {
                    check("descriptors stay flat", a[0] <= here[0] + 3 && b[0] <= there[0] + 3, a[0] - here[0] + " and " + (b[0] - there[0]) + " more");
                    check("memory stays flat", a[1] <= here[1] + 1024 && b[1] <= there[1] + 1024, a[1] - here[1] + " and " + (b[1] - there[1]) + " KB more");
                }
            }
        }
        Collections.sort(ms);
        check("900 turns show the right page", wrong == 0, wrong + " wrong, " + ms.get(450) + " ms middle, " + ms.get(900) + " worst");
        check("from one process", p.link().pid == pid, pid);
        p.close();
    }

    /** The limit of the app ends it here, long before the watchdog in the service would. */
    void hang() throws Exception {
        PdfPages p = new PdfPages(this, hanging(), false);
        open(p);
        check("page before", number(shown(p, 0)) == 0, "");
        int pid = p.link().pid;
        CountDownLatch gone = watch(p);
        Got g = start(p, 1, 600, 800, false);
        end(g);
        check("a hung page ends", g.code == PdfPages.SLOW && g.ms >= PdfPages.PAGE_MS && g.ms < PdfPages.PAGE_MS + 1000, g);
        check("its process is gone", gone.await(3, TimeUnit.SECONDS), pid);
        Got next = shown(p, 2);
        check("the next page comes from a new process", number(next) == 2 && p.link().pid != pid, p.link().pid + " after " + pid + ", " + next);
        check("it is not tried again", end(start(p, 1, 600, 800, false)).ms < 500, "");
        p.close();
        // A new page for the screen does not wait for a hanging one drawn ahead.
        PdfPages q = new PdfPages(this, hanging(), false);
        open(q);
        Got ahead = start(q, 1, 600, 800, true);
        SystemClock.sleep(500);
        Got now = end(start(q, 2, 600, 800, false));
        check("a hung page ahead lets the next one through", number(now) == 2 && now.ms < 4000 && end(ahead).code == PdfPages.STALE, now);
        q.close();
        // Nor for the size of another page that hangs, and not for the sizes behind it. Its own size stays.
        PdfPages r = new PdfPages(this, numbered(40), false);
        open(r);
        r.link().to = new Evil(6);
        Got first = start(a -> r.size(3, a));
        SystemClock.sleep(500);
        Got second = start(a -> r.size(4, a)), own = start(a -> r.size(5, a));
        Got wanted = end(start(r, 5, 600, 800, false));
        check("a hung size lets the wanted page through", number(wanted) == 5 && wanted.ms < 4000 && end(first).code == PdfPages.STALE && end(second).code == PdfPages.STALE && end(own).code == PdfPages.OK, wanted);
        r.close();
    }

    void nested() throws Exception {
        File f = new File(dir, "nested.pdf");
        PdfFiles.nested(f);
        PdfPages p = new PdfPages(this, f, false);
        open(p);
        Got g = shown(p, 1);
        check("10^12 forms", g.code == PdfPages.DIED || g.code == PdfPages.SLOW, g);
        check("the page after it", number(shown(p, 2)) == 2, "");
        p.close();
    }

    /** Without PdfPages, so that nobody ends the process but itself. */
    void watchdog() throws Exception {
        CountDownLatch up = new CountDownLatch(1), gone = new CountDownLatch(1);
        IBinder[] to = new IBinder[1];
        ServiceConnection c = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, IBinder b) { if (to[0] == null) { to[0] = b; up.countDown(); } }
            @Override public void onServiceDisconnected(ComponentName n) { gone.countDown(); }
        };
        getApplicationContext().bindService(new Intent(this, PdfService.class), c, Context.BIND_AUTO_CREATE);
        try {
            check("connected", up.await(20, TimeUnit.SECONDS), "");
            ParcelFileDescriptor[] a = ParcelFileDescriptor.createPipe(), b = ParcelFileDescriptor.createPipe();
            Parcel p = Parcel.obtain();
            p.writeFileDescriptor(a[1].getFileDescriptor());
            try (ParcelFileDescriptor f = ParcelFileDescriptor.open(hanging(), ParcelFileDescriptor.MODE_READ_ONLY)) { p.writeFileDescriptor(f.getFileDescriptor()); }
            to[0].transact(PdfService.OPEN, p, null, IBinder.FLAG_ONEWAY);
            p.recycle();
            p = Parcel.obtain();
            p.writeFileDescriptor(b[1].getFileDescriptor());
            for (int n : new int[] { 1, 600, 800, 0, 0, 600, 800 }) p.writeInt(n);
            long t = SystemClock.uptimeMillis();
            to[0].transact(PdfService.DRAW, p, null, IBinder.FLAG_ONEWAY);
            boolean ended = gone.await(PdfPages.PAGE_MS + 9000, TimeUnit.MILLISECONDS);
            long ms = SystemClock.uptimeMillis() - t;
            check("a process nobody ends ends itself", ended && ms > PdfPages.PAGE_MS + 4000, ms + " ms");
            for (ParcelFileDescriptor x : new ParcelFileDescriptor[] { a[0], a[1], b[0], b[1] }) x.close();
        } finally { getApplicationContext().unbindService(c); }
    }

    /** The process dies in the middle of a page: once, then every time. */
    void die() throws Exception {
        File f = new File(dir, "slow.pdf");
        PdfFiles.hanging(f, 60);
        PdfPages p = new PdfPages(this, f, false);
        open(p);
        long ms = shown(p, 1).ms;
        PdfFiles.hanging(f, (int) Math.max(60, 60 * 1500 / Math.max(1, ms)));  // About a second and a half on this device.
        p.close();
        p = new PdfPages(this, f, false);
        open(p);
        int pid = p.link().pid;
        CountDownLatch gone = watch(p);
        hook(p, PdfHooks.DIE, 300);
        Got g = end(start(p, 1, 600, 800, false));
        check("killed in the middle of a page, it comes all the same", gone.getCount() == 0 && number(g) == 1 && p.link().pid != pid, g + ", " + p.link().pid + " after " + pid);
        Set<Integer> pids = new HashSet<>();
        Got h = start(p, 1, 600, 800, false);
        for (int last = 0; h.done.getCount() > 0; SystemClock.sleep(10)) {
            PdfPages.Link l = p.link();
            if (l == null || l.pid == 0 || l.pid == last) continue;
            pids.add(last = l.pid);
            try { hook(p, PdfHooks.DIE, 250); } catch (Exception gone2) { }
        }
        check("killed each time, it gives up", h.code == PdfPages.DIED && pids.size() == 3, h + ", processes " + pids);
        SystemClock.sleep(2500);  // Android starts a dead service again after a second, if somebody is still bound.
        check("and nothing starts again", p.link() == null, "");
        count(0);
        check("another page", number(shown(p, 2)) == 2, "");
        p.close();
    }

    void idle() throws Exception {
        PdfPages p = new PdfPages(this, numbered(40), false);
        open(p);
        int pid = p.link().pid;
        CountDownLatch gone = watch(p);
        count(1);
        hook(p, PdfHooks.DIE, 0);
        gone.await(3, TimeUnit.SECONDS);
        SystemClock.sleep(2500);
        check("killed while idle, nothing starts by itself", p.link() == null, "");
        count(0);
        Got g = shown(p, 7);
        check("and the next page comes", number(g) == 7 && p.link().pid != pid, g);
        p.close();
    }

    /** A bad book that is being added does not disturb the open one. */
    void two() throws Exception {
        PdfPages reader = new PdfPages(this, numbered(400), false), add = new PdfPages(this, hanging(), true);
        open(reader);
        open(add);
        int pid = reader.link().pid;
        check("two processes", add.link().pid != pid && add.link().uid != reader.link().uid, pid + " and " + add.link().pid);
        CountDownLatch gone = watch(add);
        Got h = start(add, 1, 600, 800, false);
        int right = 0, all = 0;
        long worst = 0;
        for (; h.done.getCount() > 0; all++) { Got g = shown(reader, all % 400); if (number(g) == all % 400) right++; worst = Math.max(worst, g.ms); }
        check("the reader goes on", h.code == PdfPages.SLOW && right == all && all > 10 && reader.link().pid == pid, right + " of " + all + " pages, worst " + worst + " ms");
        check("the hung one is gone", gone.await(3, TimeUnit.SECONDS), "");
        add.close();
        reader.close();
    }

    /** Three quick turns while the service is slow. Only the last page is drawn, and each picture is of the page that was asked for. */
    void stale() throws Exception {
        PdfPages p = new PdfPages(this, numbered(40), false);
        open(p);
        hook(p, PdfHooks.SLEEP, 900);
        Got a = start(p, 3, 600, 800, false), x = start(p, 9, 600, 800, true);
        SystemClock.sleep(50);
        Got b = start(p, 4, 600, 800, false), c = start(p, 5, 600, 800, false);
        end(a); end(b); end(c); end(x);
        check("quick turns", number(a) == 3 && b.code == PdfPages.STALE && x.code == PdfPages.STALE && number(c) == 5, a + " | " + b + " | " + c);
        p.close();
    }

    void close() throws Exception {
        PdfPages p = new PdfPages(this, hanging(), false);
        open(p);
        CountDownLatch gone = watch(p);
        Got g = start(p, 1, 600, 800, false);
        SystemClock.sleep(500);
        long t = SystemClock.uptimeMillis();
        p.close();
        long took = SystemClock.uptimeMillis() - t;
        check("close in the middle of a page", took < 200 && gone.await(3, TimeUnit.SECONDS), took + " ms, gone after " + (SystemClock.uptimeMillis() - t));
        check("and no answer after it", !g.done.await(1, TimeUnit.SECONDS), "");
        for (int i = 0; i < 20; i++) { PdfPages q = new PdfPages(this, numbered(40), false); start(q::open); SystemClock.sleep(i * 10); q.close(); }
        PdfPages q = new PdfPages(this, numbered(40), false);
        check("after 20 quick ones", number(shown(q, 3)) == 3, "");
        q.close();
    }

    void sizes() throws Exception {
        File f = new File(dir, "sizes.pdf");
        PdfFiles.sizes(f);
        PdfPages p = new PdfPages(this, f, false);
        open(p);
        for (int i = 0; i < PdfFiles.SIZES.length; i++) {
            Got g = shown(p, i);
            check("size " + PdfFiles.SIZES[i], g.code == 0 ? g.a > 0 && g.a <= 14400 && g.b > 0 && g.b <= 14400 && g.rgba.length == g.w * g.h * 4 : g.code == PdfPages.DAMAGED, g);
        }
        Got g = new Got();  // The end of the tall page, at the full width of the screen.
        g = end(start(a -> p.draw(0, width, width * 100, 0, width * 100 - height, width, height, false, a)));
        int at = ((height - width / 4) * width + width / 4) * 4, up = width / 4 * 4;
        check("the end of a tall page", g.code == 0 && (g.rgba[at] & 255) < 50 && (g.rgba[up] & 255) > 200, g);
        check("a full screen", true, width + "x" + height);
        try { p.draw(0, 99999, 99999, 0, 0, width + 1, height, false, (c, a, b, d) -> { }); check("more than the screen", false, ""); }
        catch (IllegalArgumentException x) { check("more than the screen", true, "refused"); }
        for (int[] n : new int[][] { { Integer.MIN_VALUE, 800, 1, 0 }, { 600, Integer.MIN_VALUE, 0, 1 }, { 0, 0, 0, 0 }, { 600, 800, Integer.MAX_VALUE, 0 } })
            try { p.draw(0, n[0], n[1], n[2], n[3], 10, 10, false, (c, a, b, d) -> { }); check("numbers without sense", false, n[0] + " " + n[1]); }
            catch (IllegalArgumentException x) { check("numbers without sense", true, "refused"); }
        g = end(start(a -> p.draw(6, 600, 800, 10, 10, 100, 100, false, a)));
        check("a part of a page without a width", g.code == PdfPages.DAMAGED, g);
        // The same tall page upside down: the dark corner is at the right end of the top.
        int upside = PdfFiles.SIZES.length + 1;
        g = end(start(a -> p.draw(upside, width, width * 100, 0, 0, width, height, false, a)));
        check("the top of a tall page that is turned", g.code == 0 && (g.rgba[(width / 4 * width + width * 3 / 4) * 4] & 255) < 80 && (g.rgba[(width / 4 * width + width / 4) * 4] & 255) > 200, g);
        g = end(start(a -> p.draw(upside, width, width * 100, 0, width * 99 - height, width, height, false, a)));
        check("the rest of it is empty", g.code == 0 && (g.rgba[(width / 4 * width + width * 3 / 4) * 4] & 255) > 200, g);
        check("the page after them", number(shown(p, PdfFiles.SIZES.length)) == PdfFiles.SIZES.length, "");
        p.close();
    }

    void picture() throws Exception {
        for (int side : new int[] { 8000, 16000 }) {
            File f = new File(dir, "picture.pdf");
            PdfFiles.picture(f, side);
            PdfPages p = new PdfPages(this, f, false);
            open(p);
            Got g = shown(p, 1);
            say("picture of " + side + "x" + side + " in " + f.length() / 1024 + " KB: " + g);
            check("the page after it", number(shown(p, 2)) == 2, "");
            p.close();
        }
    }

    /** A part of a page is the same as that part cut from the whole page, also when the page is turned or cut. */
    void boxes() throws Exception {
        File f = new File(dir, "boxes.pdf");
        PdfFiles.boxes(f);
        PdfPages p = new PdfPages(this, f, false);
        open(p);
        for (int i = 0; i < PdfFiles.BOXES.length; i++) {
            int page = i;
            Got s = end(start(a -> p.size(page, a)));
            int w = s.a > s.b ? 780 : 520, h = s.a > s.b ? 520 : 780;
            Got all = end(start(p, i, w, h, false)), part = end(start(a -> p.draw(page, w, h, 130, 90, 300, 250, false, a)));
            double same = differs(all.rgba, w, part.rgba, 300, 250, 130, 90), other = differs(all.rgba, w, part.rgba, 300, 250, 136, 90);
            int wide = s.a * 2, high = s.b * 2;
            if (wide <= width && high <= height) {  // The same at twice the size.
                Got big = end(start(p, i, wide, high, false)), cut = end(start(a -> p.draw(page, wide, high, 330, 290, 300, 250, false, a)));
                same = Math.max(same, differs(big.rgba, wide, cut.rgba, 300, 250, 330, 290));
            }
            check("part of " + PdfFiles.BOXES[i], same < 6 && other > 10, s.a + "x" + s.b + " off by " + (int) same + ", by " + (int) other + " when moved 6 pixels, " + part.ms + " ms");
        }
        p.close();
    }
    private static double differs(byte[] all, int wide, byte[] part, int w, int h, int x, int y) {
        long sum = 0;
        for (int i = 0; i < h; i++) for (int j = 0; j < w * 4; j++) sum += Math.abs((all[((y + i) * wide + x) * 4 + j] & 255) - (part[i * w * 4 + j] & 255));
        return (double) sum / (w * h * 4);
    }

    /** The same for pages that are cut by a few points only, which Android 6 is not told and has to be found out. */
    void shifts() throws Exception {
        File f = new File(dir, "shifts.pdf");
        PdfFiles.shifts(f);
        PdfPages p = new PdfPages(this, f, false);
        open(p);
        int n = PdfFiles.SHIFTS.length * 3, wrong = 0;
        StringBuilder seen = new StringBuilder();
        for (int i = 0; i < n * 4; i++) {
            int page = i;
            Got all = end(start(p, i, 595, 789, false)), part = end(start(a -> p.draw(page, 595, 789, 70, 110, 400, 400, false, a)));
            double least = 999;
            int off = 0;
            if (i >= n * 3) {  // On a smooth picture a place cannot be told, only a color.
                if (differs(all.rgba, 595, part.rgba, 400, 400, 70, 110) > 2) wrong++;
                continue;
            }
            for (int x = -3; x <= 3; x++) for (int y = -3; y <= 3; y++) {
                double d = differs(all.rgba, 595, part.rgba, 400, 400, 70 + x, 110 + y);
                if (d < least) { least = d; off = Math.max(Math.abs(x), Math.abs(y)); }
            }
            if (off > (i < n ? 1 : 2)) wrong++;  // Text must be in its place. On lines alone a cut of 3 points is at the limit of what can be told.
            seen.append(off).append(' ');
        }
        check("pages cut by 0 to 20 points", wrong == 0, "moved by " + seen + "pixels");
        p.close();
    }

    /** How long the whole page, a part at twice the size, and the next part of the same page take. */
    void zoom() throws Exception {
        String name = getIntent().getStringExtra("file");
        PdfPages p = new PdfPages(this, name == null ? numbered(40) : new File(dir, name), false);
        Got o = open(p);
        for (int i = 2; i < Math.min(o.a, getIntent().getIntExtra("turns", 8)); i++) {
            int page = i;
            Got g = shown(p, i);
            if (g.code != 0) { say("zoom page " + i + ": " + g); continue; }
            Got[] part = new Got[3];
            for (int k = 0; k < 3; k++) {
                int x = k * 40;
                part[k] = end(start(a -> p.draw(page, g.w * 2, g.h * 2, x, x, g.w, g.h, false, a)));
            }
            CRC32 c = new CRC32();  // The pixels of an older version can be compared with this.
            c.update(g.rgba);
            for (Got x : part) c.update(x.rgba);
            say("zoom page " + i + ": whole " + g.ms + ", twice " + part[0].ms + ", moved " + part[1].ms + ", " + part[2].ms + " ms, pixels " + Long.toHexString(c.getValue()));
        }
        p.close();
    }

    void night() throws Exception {
        PdfPages p = new PdfPages(this, numbered(40), false);
        open(p);
        Got g = shown(p, 5);
        int clear = 0;
        for (int i = 3; i < g.rgba.length; i += 4) if (g.rgba[i] != -1) clear++;
        check("paper is white and nothing is see-through", g.rgba[0] == -1 && clear == 0, clear + " clear pixels");
        p.close();
    }

    // ---- the page drawn inside a web page

    private PdfPages pages;
    private final Map<String, Got> drawn = Collections.synchronizedMap(new HashMap<>());
    private volatile CountDownLatch step;
    private volatile String value;
    private volatile int missed;

    @SuppressLint("SetJavaScriptEnabled")
    void web() throws Exception {
        String name = getIntent().getStringExtra("file");
        pages = new PdfPages(this, name == null ? numbered(400) : new File(dir, name), false);
        Got o = open(pages);
        check("open", o.code == 0, o);
        int turns = Math.min(o.a, getIntent().getIntExtra("turns", 60));
        step = new CountDownLatch(1);
        runOnUiThread(() -> {
            web.getSettings().setJavaScriptEnabled(true);
            web.setWebViewClient(new Client());
            web.addJavascriptInterface(new Page(), "Native");
            web.loadUrl("https://reader.local/app/pdftest.html");
        });
        check("web page", step.await(30, TimeUnit.SECONDS), web(this, "navigator.userAgent"));
        step = new CountDownLatch(1);
        missed = -1;
        js("measure(" + turns + ",function(bad){Native.measured(bad)})");
        check("turns in the web page", step.await(300, TimeUnit.SECONDS) && missed == 0, missed + " pages missing");
        for (boolean night : new boolean[] { false, true }) {
            step = new CountDownLatch(1);
            js("night=" + night + ";show(0,function(){Native.up()})");
            step.await(20, TimeUnit.SECONDS);
            js("dress(ready[0])");
            String ink = web(this, "pixel(Math.round(" + width + "*.1),Math.round(" + width + "*.0667))"), paper = web(this, "pixel(2,2)"), black = "\"0,0,0,255\"", white = "\"255,255,255,255\"";
            check("screen " + (night ? "night" : "day"), name != null || ink.equals(night ? white : black) && paper.equals(night ? black : white), "ink " + ink + " paper " + paper);
            SystemClock.sleep(getIntent().getIntExtra("look", 0));  // The script takes a picture of the screen now.
        }
        // It stays open for a hand to try. Leaving the screen ends it.
    }
    private static String web(PdfTest t, String js) throws Exception {
        CountDownLatch l = new CountDownLatch(1);
        t.runOnUiThread(() -> t.web.evaluateJavascript(js, v -> { t.value = v; l.countDown(); }));
        return l.await(10, TimeUnit.SECONDS) ? t.value : "no answer";
    }
    private void js(String s) { runOnUiThread(() -> web.evaluateJavascript(s, null)); }

    @Override protected void onDestroy() {
        if (pages != null) pages.close();
        web.destroy();
        super.onDestroy();
    }

    final class Page {
        @JavascriptInterface public void log(String s) { say(s); }
        @JavascriptInterface public void measured(int bad) { missed = bad; step.countDown(); }
        @JavascriptInterface public void up() { step.countDown(); }
        @JavascriptInterface public void turned(int n) throws Exception {
            if (n % 25 != 0 || pages.link() == null) return;
            int[] a = PdfHooks.stats(), b = stats(pages);
            say("turn " + n + " app files " + a[0] + " KB " + a[1] + " | service files " + b[0] + " KB " + b[1]);
        }
        @JavascriptInterface public void draw(int n, boolean ahead, String token) {
            pages.size(n, (code, a, b, none) -> {
                if (code != 0) { js("onDrawn(" + token + "," + code + ")"); return; }
                int w = width, h = (int) ((long) w * b / a);
                if (h > height) { h = height; w = (int) ((long) h * a / b); }
                Got g = new Got();
                g.w = w;
                g.h = h;
                pages.draw(n, w, h, 0, 0, w, h, ahead, (c, x, y, rgba) -> {
                    g.rgba = rgba;
                    if (c == 0) drawn.put(token, g);
                    js("onDrawn(" + token + "," + c + "," + g.w + "," + g.h + ")");
                });
            });
        }
    }

    private final class Client extends WebViewClient {
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            String p = r.getUrl().getPath();
            try {
                if (p.startsWith("/app/")) return new WebResourceResponse(p.endsWith(".js") ? "application/javascript" : "text/html", "UTF-8", getAssets().open(p.substring(5)));
                Got g = drawn.remove(p.substring(p.lastIndexOf('/') + 1));
                if (g == null) return null;
                return new WebResourceResponse("application/octet-stream", null, new ByteArrayInputStream(g.rgba));
            } catch (Exception x) { return null; }
        }
    }
}
