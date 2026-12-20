package io.github.abe238.reader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;

/** Looks at the size of a picture before anything draws it, and makes the small covers for the shelf: from the picture of an EPUB, or from the pixels of the first page of a PDF. */
final class Pictures implements Importer.Covers {
    private static final long MAX_PIXELS = 40000000;
    private static final int WIDTH = 300;

    /** Width and height, or null when the picture is broken or so large that it could stop the app. */
    static BitmapFactory.Options size(byte[] b) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        return o.outWidth > 0 && o.outHeight > 0 && (long) o.outWidth * o.outHeight <= MAX_PIXELS ? o : null;
    }

    @Override public boolean save(Book book, File to) throws Exception {
        byte[] b = book.read(book.cover, Book.MAX_IMAGE);
        BitmapFactory.Options o = size(b);
        if (o == null || o.outWidth < 40 || o.outHeight < 40) return false;
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= WIDTH) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap m = BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (m == null) return false;
        int w = Math.min(WIDTH, m.getWidth());
        Bitmap t = Bitmap.createScaledBitmap(m, w, Math.max(1, (int) ((long) m.getHeight() * w / m.getWidth())), true);
        try (FileOutputStream f = new FileOutputStream(to)) { return t.compress(Bitmap.CompressFormat.JPEG, 88, f); }
    }

    /** A cover from the first page of a PDF: w x h pixels as bytes R, G, B, A, premultiplied (the memory of an ARGB_8888 bitmap). */
    @Override public boolean save(byte[] px, int w, int h, File to) throws Exception {
        int[] c = cover(px, w, h);
        if (c == null) return false;
        int tw = Math.min(WIDTH, w);
        Bitmap t = Bitmap.createBitmap(c, tw, c.length / tw, Bitmap.Config.ARGB_8888);
        try (FileOutputStream f = new FileOutputStream(to)) { return t.compress(Bitmap.CompressFormat.JPEG, 88, f); }
    }

    /**
     * The page as opaque pixels, no wider than a cover, each the average of the pixels it stands for, or null when px is not
     * w x h x 4 bytes or is too large or too small. A page nobody painted is clear, and JPEG has no clear: it goes on white.
     */
    static int[] cover(byte[] px, int w, int h) {
        if (px == null || w < 40 || h < 40 || (long) w * h > MAX_PIXELS || (long) w * h * 4 != px.length) return null;
        int tw = Math.min(WIDTH, w), th = Math.max(1, (int) ((long) h * tw / w));
        int[] out = new int[tw * th];
        for (int y = 0; y < th; y++) {
            int y0 = (int) ((long) y * h / th), y1 = Math.max(y0 + 1, (int) ((long) (y + 1) * h / th));
            for (int x = 0; x < tw; x++) {
                int x0 = (int) ((long) x * w / tw), x1 = Math.max(x0 + 1, (int) ((long) (x + 1) * w / tw));
                long r = 0, g = 0, b = 0;
                for (int j = y0; j < y1; j++) for (int i = x0; i < x1; i++) {
                    int at = (j * w + i) * 4, clear = 255 - (px[at + 3] & 255);
                    r += Math.min(255, (px[at] & 255) + clear);
                    g += Math.min(255, (px[at + 1] & 255) + clear);
                    b += Math.min(255, (px[at + 2] & 255) + clear);
                }
                int n = (y1 - y0) * (x1 - x0);
                out[y * tw + x] = 0xff000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
            }
        }
        return out;
    }
}
