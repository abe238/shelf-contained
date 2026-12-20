package io.github.abe238.reader;

import android.app.ActivityManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.pdf.PdfRenderer;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * Draws the pages of one PDF, in a process of its own that has no files, no network and no rights. The part of Android that reads
 * a PDF may be years old, so a bad PDF could take over the process it is read in. This one has nothing to take.
 * Each question brings a pipe. The answer is three numbers, then for a page its pixels. PdfPages is the other side.
 */
public class PdfService extends Service {
    /** The same again, for books that are being added. Android 6 runs each service once, so one for both would end the open book with a bad new one. */
    public static final class Import extends PdfService { }

    static final int HELLO = 1, OPEN = 2, SIZE = 3, DRAW = 4;
    static final int OK = 0, LOCKED = 1, DAMAGED = 2;

    private Handler watch;
    private RandomAccessFile memory;
    private long most, until;  // Bytes, and the time when a question has taken too long, or 0 while there is none.
    private PdfRenderer pdf;
    private PdfRenderer.Page page;
    private Bitmap bitmap;
    private ByteBuffer pixels;
    private Boolean skew;  // Whether this page is drawn in the wrong place when a part of it is asked for.

    @Override public void onCreate() {
        super.onCreate();
        HandlerThread t = new HandlerThread("watch");
        t.start();
        watch = new Handler(t.getLooper());
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);
        most = Math.max(160L << 20, m.totalMem / 8);
        try { memory = new RandomAccessFile("/proc/self/statm", "r"); } catch (IOException x) { end(); }
    }

    @Override public IBinder onBind(Intent i) { return questions; }

    /** A page that never ends cannot be stopped, but its process can. */
    @Override public void onDestroy() { end(); }

    private static void end() { Process.killProcess(Process.myPid()); }

    /**
     * While a question is answered, looks every 20 ms whether it takes too long or too much memory. A few KB of PDF can ask for all the memory
     * there is, and Android would end the app along with this process. The time is a little longer than the other side waits, for the case that nobody ends us.
     */
    private final Runnable look = this::look;
    private synchronized void look() {
        if (until == 0) return;
        try {
            memory.seek(0);
            String[] pages = memory.readLine().split(" ");  // All, in memory, and of that shared with others.
            if (SystemClock.uptimeMillis() > until || (Long.parseLong(pages[1]) - Long.parseLong(pages[2])) * Os.sysconf(OsConstants._SC_PAGESIZE) > most) end();
        } catch (IOException x) { end(); }
        watch.postDelayed(look, 20);
    }
    private synchronized void watch(long ms) {
        until = ms == 0 ? 0 : SystemClock.uptimeMillis() + ms;
        watch.removeCallbacks(look);
        if (ms > 0) watch.post(look);
    }

    /** Android hands over questions that wait for no reply one after the other, so this needs no thread and no lock. */
    private final Binder questions = new Binder() {
        @Override protected boolean onTransact(int code, Parcel in, Parcel reply, int flags) throws RemoteException {
            if (code == HELLO) {  // The other side learns from Android, not from us, who answers.
                Parcel p = Parcel.obtain();
                try { return in.readStrongBinder().transact(HELLO, p, null, 0); } finally { p.recycle(); }
            }
            if (BuildConfig.DEBUG && code > DRAW) return hook(code, in, reply);
            if (code < OPEN || code > DRAW) return false;
            watch((code == OPEN ? PdfPages.OPEN_MS : PdfPages.PAGE_MS) + 5000);
            try (FileOutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(in.readFileDescriptor())) { answer(code, in, out.getChannel()); }
            catch (IOException gone) { }  // Nobody waits for this any more.
            finally { watch(0); }
            return true;
        }
    };

    private void answer(int code, Parcel in, FileChannel out) throws IOException {
        int say = OK, a = 0, b = 0;
        try {
            if (code == OPEN) {
                pdf = new PdfRenderer(in.readFileDescriptor());
                a = pdf.getPageCount();
            } else {
                turn(in.readInt());
                a = page.getWidth();
                b = page.getHeight();
                if (code == DRAW) draw(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt());
            }
        }
        catch (SecurityException x) { say = LOCKED; }
        catch (Exception | OutOfMemoryError x) { say = DAMAGED; }
        ByteBuffer head = ByteBuffer.allocate(12);
        head.putInt(say).putInt(a).putInt(b).flip();
        send(out, head);
        if (code == DRAW && say == OK) send(out, pixels);
    }

    private static void send(FileChannel out, ByteBuffer b) throws IOException { while (b.hasRemaining()) out.write(b); }

    /** The page stays open, because its size is asked for first and it may take long to read. */
    private void turn(int n) {
        if (page != null && page.getIndex() == n) return;
        if (page != null) page.close();
        page = null;
        skew = null;
        page = pdf.openPage(n);
    }

    /** A part of the page, w x h pixels from x, y on, of a page that is wide x high pixels as a whole. */
    private void draw(int wide, int high, int x, int y, int w, int h) {
        if (bitmap == null || bitmap.getWidth() != w || bitmap.getHeight() != h) {
            if (bitmap != null) bitmap.recycle();
            bitmap = null;
            pixels = null;
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            pixels = ByteBuffer.allocateDirect(bitmap.getByteCount());
        }
        bitmap.eraseColor(Color.WHITE);  // Most pages bring no paper of their own.
        if (x == 0 && y == 0 && w == wide && h == high) paint(bitmap, null);
        else if (Build.VERSION.SDK_INT >= 29 || !skewed()) {
            Matrix m = scale(wide, high);
            m.postTranslate(-x, -y);
            paint(bitmap, m);
        } else {  // Then the whole page is drawn, as sharp as four screens of pixels allow, and the part is cut from it.
            double z = Math.min(1, Math.sqrt(4.0 * w * h / wide / high));
            Bitmap all = Bitmap.createBitmap(Math.max(1, (int) (wide * z)), Math.max(1, (int) (high * z)), Bitmap.Config.ARGB_8888);
            all.eraseColor(Color.WHITE);
            paint(all, null);
            new Canvas(bitmap).drawBitmap(all, null, new Rect(-x, -y, wide - x, high - y), new Paint(Paint.FILTER_BITMAP_FLAG));
            all.recycle();
        }
        pixels.clear();
        bitmap.copyPixelsToBuffer(pixels);
        pixels.flip();
    }

    private void paint(Bitmap to, Matrix m) { page.render(to, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); }

    private Matrix scale(int wide, int high) {
        Matrix m = new Matrix();
        m.setScale((float) wide / page.getWidth(), (float) high / page.getHeight());
        return m;
    }

    /**
     * Android 6 forgets how a page is turned and cut when it draws with a matrix, and does not tell. So the page is drawn small in both
     * ways. What differs is compared with the contrast of the page, which gives about the pixels it is moved by. Less than one is rounding.
     */
    private boolean skewed() {
        if (skew != null) return skew;
        float z = 300f / Math.max(page.getWidth(), page.getHeight());
        int w = Math.max(1, Math.round(page.getWidth() * z)), h = Math.max(1, Math.round(page.getHeight() * z));
        int[][] seen = new int[2][w * h];
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        for (int i = 0; i < 2; i++) {
            b.eraseColor(Color.WHITE);
            paint(b, i == 0 ? null : scale(w, h));
            b.getPixels(seen[i], 0, w, 0, 0, w, h);
        }
        b.recycle();
        long off = 0, contrast = 0;
        for (int i = 0; i < w * h; i++) for (int c = 0; c < 24; c += 8) {
            int p = seen[0][i] >> c & 255;
            off += Math.abs(p - (seen[1][i] >> c & 255));
            if (i % w > 0) contrast += Math.abs(p - (seen[0][i - 1] >> c & 255));
            if (i >= w) contrast += Math.abs(p - (seen[0][i - w] >> c & 255));
        }
        return skew = off * 3 > contrast;
    }

    /** For the test screen. There is nothing of it in a release. */
    private boolean hook(int code, Parcel in, Parcel reply) {
        try { return (Boolean) Class.forName("io.github.abe238.reader.PdfHooks").getMethod("run", int.class, Parcel.class, Parcel.class).invoke(null, code, in, reply); }
        catch (ReflectiveOperationException x) { return false; }
    }
}
