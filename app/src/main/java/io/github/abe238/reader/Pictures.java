package io.github.abe238.reader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;

/** Looks at the size of a picture before anything draws it, and makes the small covers for the shelf. */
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
}
