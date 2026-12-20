package io.github.abe238.reader;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.Arrays;

/** The one way in for a book, wherever it comes from. Nothing reaches the shelf before it has been opened and checked. */
class Importer {
    static final String OK = "ok", DUPLICATE = "duplicate", NOT_EPUB = "not_epub", LOCKED = "locked", DAMAGED = "damaged",
        TOO_BIG = "too_big", NO_ROOM = "no_room", FAILED = "failed",
        STOPPED = "stopped";  // The PDF process died or did not answer. That says nothing about the book, so it is not DAMAGED.
    static final long RESERVE = 50L << 20;
    static final int MAX_PAGES = 10000;

    /** Draws the cover of a book as a small picture. The only step that needs Android. */
    interface Covers {
        boolean save(Book b, File to) throws Exception;
        /** The cover of a PDF, from the pixels of its first page: w x h x 4 bytes, R G B A, premultiplied. False when there is none to draw. */
        default boolean save(byte[] pixels, int w, int h, File to) throws Exception { return false; }
    }

    /** What the PDF process says about a stored file. Only Pdfs makes one. */
    static final class Info {
        final String code;   // OK, or why not: DAMAGED, LOCKED (a password), STOPPED (it died or did not answer), TOO_BIG, NO_ROOM. Anything else counts as FAILED.
        final int pages;     // Counted from 1.
        final int w, h;      // The size of the cover in pixels.
        final byte[] pixels; // The cover, w x h x 4 bytes, or null when the page could not be drawn. A book without a cover is still a book.
        Info(String code, int pages, int w, int h, byte[] pixels) { this.code = code; this.pages = pages; this.w = w; this.h = h; this.pixels = pixels; }
    }

    /** Opens a PDF in a process of its own, outside this one. The only step that needs the PDF service. May take as long as the service takes, and is never called with the importer locked. */
    interface Pdfs { Info look(File pdf) throws Exception; }

    static final class Result {
        final String code, id, name;  // The id is empty unless the code is ok or duplicate.
        Result(String code, String id, String name) { this.code = code; this.id = id; this.name = name; }
        boolean good() { return !id.isEmpty(); }
    }

    long most = 500L << 20;
    private final Shelf shelf;
    private final Covers covers;
    private final Pdfs pdfs;  // Null: this build takes no PDFs.
    private final File dir;

    /** dir must be on the same disk as the shelf. Whatever a crash left there is removed, so a book that stops the app is not tried again. */
    Importer(Shelf shelf, Covers covers, File dir) { this(shelf, covers, null, dir); }

    Importer(Shelf shelf, Covers covers, Pdfs pdfs, File dir) {
        this.shelf = shelf;
        this.covers = covers;
        this.pdfs = pdfs;
        this.dir = dir;
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
    }

    /** Room on the disk, in bytes. */
    long room() { return dir.getUsableSpace(); }

    /** Takes one EPUB or Kindle book. Closes the stream. The name is only shown to people, and origin says which server it came from, or is empty. */
    Result add(InputStream from, String name, String origin) { return add(from, name, origin, false); }

    /** The same, and with pdf set also a PDF. Only a file that the person chose themself may be one: nothing from a book server or a link. */
    Result add(InputStream from, String name, String origin, boolean pdf) {
        File temp = null;
        try (InputStream in = from) {
            temp = File.createTempFile("new", ".part", dir);
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            long size = 0, check = 0;
            try (FileOutputStream out = new FileOutputStream(temp)) {
                byte[] b = new byte[65536];
                for (int n; (n = in.read(b)) >= 0;) {
                    size += n;
                    if (size > most) return new Result(TOO_BIG, "", name);
                    if (size >= check) { if (room() < RESERVE) return new Result(NO_ROOM, "", name); check = size + (1 << 20); }
                    out.write(b, 0, n);
                    sha.update(b, 0, n);
                }
                out.getFD().sync();
            }
            String id = hex(sha.digest());
            if (pdf && pdfs != null && isPdf(temp)) return installPdf(temp, id, size, name, origin);
            return install(temp, id, size, name, origin, pdf && pdfs != null);
        } catch (Throwable x) {
            return new Result(room() < RESERVE ? NO_ROOM : FAILED, "", name);
        } finally {
            if (temp != null) temp.delete();
        }
    }

    /** One at a time, but only from here on: a slow download must not keep a file from this tablet waiting. */
    private synchronized Result install(File temp, String id, long size, String name, String origin, boolean pdf) throws IOException {
        Result again = duplicate(id, name, origin, pdf);
        if (again != null) return again;
        Shelf.Entry e = new Shelf.Entry();
        File made = null;
        try {
            if (!zip(temp)) {
                if (locked(temp)) return new Result(LOCKED, "", name);
                if (!Mobi.is(temp)) return new Result(NOT_EPUB, "", name);
                made = File.createTempFile("new", ".part", dir);
                String bad = convert(temp, made);
                if (bad != null) return new Result(bad, "", name);
                size = made.length();
            }
            return made == null ? install(temp, e, id, size, name, origin) : install(made, e, id, size, kindleName(name), origin);
        } finally {
            if (made != null) made.delete();
        }
    }

    /** The book is on the shelf already: it moves to the front, and keeps what it is. Null when it is new. Without pdf, a PDF is refused here like any other, and nothing changes. */
    private Result duplicate(String id, String name, String origin, boolean pdf) throws IOException {
        synchronized (shelf) {  // The person may be removing this book right now. Then it is a new one.
            Shelf.Entry had = shelf.get(id), e = new Shelf.Entry();
            if (had == null) return null;
            if (had.pdf && !pdf) return new Result(NOT_EPUB, "", name);
            e.id = id; e.title = had.title; e.author = had.author; e.cover = had.cover; e.size = had.size; e.pdf = had.pdf;
            e.origin = origin.isEmpty() ? had.origin : origin;
            e.added = shelf.now();
            shelf.put(e);
            return new Result(DUPLICATE, id, e.title);
        }
    }

    /**
     * A PDF, which the service opens and counts. The service is asked outside the lock, so that a PDF that hangs for its whole time limit
     * holds up no other book. Only putting it on the shelf is done one at a time, and by then it may have arrived a second time.
     */
    private Result installPdf(File temp, String id, long size, String name, String origin) throws Exception {
        Result known = duplicate(id, name, origin, true);  // Not worth asking the service about, and not worth waiting for a Kindle book that is being converted.
        if (known != null) return known;
        Info i = pdfs.look(temp);
        if (!OK.equals(i.code)) return new Result(Arrays.asList(DAMAGED, LOCKED, STOPPED, TOO_BIG, NO_ROOM).contains(i.code) ? i.code : FAILED, "", name);
        if (i.pages < 1) return new Result(DAMAGED, "", name);
        if (i.pages > MAX_PAGES) return new Result(TOO_BIG, "", name);
        synchronized (this) {
            Result again = duplicate(id, name, origin, true);
            if (again != null) return again;
            Shelf.Entry e = new Shelf.Entry();
            File cover = shelf.coverFile(id), book = shelf.pdfFile(id);
            e.title = bare(name.replaceFirst("(?i)\\.pdf$", ""));
            try { e.cover = i.pixels != null && covers.save(i.pixels, i.w, i.h, cover); } catch (Exception | OutOfMemoryError plain) { }
            if (!e.cover) cover.delete();
            e.id = id;
            e.pdf = true;
            e.size = size;
            e.origin = origin;
            e.added = shelf.now();
            try {
                if (!temp.renameTo(book)) throw new IOException("not moved");
                shelf.put(e);
            } catch (IOException x) { book.delete(); cover.delete(); throw x; }
            return new Result(OK, id, e.title);
        }
    }

    /** Turns a Kindle-type book into an EPUB, once. From then on it is a book like any other. Null when that worked. */
    private String convert(File from, File to) {
        try (FileOutputStream file = new FileOutputStream(to)) {
            BufferedOutputStream out = new BufferedOutputStream(new FilterOutputStream(file) {
                private long size, check;
                @Override public void write(byte[] b, int at, int n) throws IOException {
                    size += n;
                    if (size > most) throw new Book.TooBig("converted book");
                    if (size >= check) { if (room() < RESERVE) throw new IOException("no room"); check = size + (1 << 20); }
                    out.write(b, at, n);
                }
            }, 65536);
            Mobi.convert(from, out);
            out.flush();
            file.getFD().sync();
            return null;
        }
        catch (Book.Protected x) { return LOCKED; }
        catch (Epub.NotEpub x) { return NOT_EPUB; }
        catch (Book.TooBig | OutOfMemoryError x) { return TOO_BIG; }
        catch (Throwable x) { return room() < RESERVE ? NO_ROOM : DAMAGED; }
    }

    private Result install(File temp, Shelf.Entry e, String id, long size, String name, String origin) throws IOException {
        File cover = shelf.coverFile(id), book = shelf.bookFile(id);
        try (Epub b = new Epub(temp)) {
            e.title = b.title.isEmpty() ? bare(name) : b.title;
            e.author = b.author;
            try { e.cover = b.cover != null && covers.save(b, cover); } catch (Exception | OutOfMemoryError plain) { }
        }
        catch (Book.Protected x) { return new Result(LOCKED, "", name); }
        catch (Book.TooBig x) { return new Result(TOO_BIG, "", name); }
        catch (Epub.NotEpub x) { return new Result(NOT_EPUB, "", name); }
        catch (Throwable x) { return new Result(DAMAGED, "", name); }
        e.id = id;
        e.size = size;
        e.origin = origin;
        e.added = shelf.now();
        try {
            if (!temp.renameTo(book)) throw new IOException("not moved");
            shelf.put(e);
        } catch (IOException x) { book.delete(); cover.delete(); throw x; }
        return new Result(OK, id, e.title);
    }

    /** Not a ZIP, a locked or a Kindle book, which are told first: those are what they were, whatever else they hold. Then the mark of a PDF at the very start. */
    static boolean isPdf(File f) throws IOException {
        if (zip(f) || locked(f) || Mobi.is(f)) return false;
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) { return r.length() >= 5 && r.readInt() == 0x25504446 && r.readByte() == '-'; }
    }

    private static boolean zip(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) { return r.length() > 4 && r.readInt() == 0x504b0304; }
    }

    /** The newest Kindle books. They start with "DRMION", and there is no way to open them. */
    private static boolean locked(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) { return r.length() > 8 && r.readLong() == 0xea44524d494f4eeeL; }
    }

    static String kindleName(String name) { return name.replaceFirst("(?i)\\.(mobi|prc|azw3?|pdb)$", ""); }

    private static String bare(String name) {
        String s = Epub.cut(Book.clean(name.replaceFirst("(?i)\\.epub$", "")));
        return s.isEmpty() ? "Untitled" : s;
    }

    private static String hex(byte[] d) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) b.append(Character.forDigit(d[i] >> 4 & 15, 16)).append(Character.forDigit(d[i] & 15, 16));
        return b.toString();
    }
}
