package io.github.abe238.reader;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;

/** The one way in for a book, wherever it comes from. Nothing reaches the shelf before it has been opened and checked. */
class Importer {
    static final String OK = "ok", DUPLICATE = "duplicate", NOT_EPUB = "not_epub", LOCKED = "locked", DAMAGED = "damaged",
        TOO_BIG = "too_big", NO_ROOM = "no_room", FAILED = "failed";
    static final long RESERVE = 50L << 20;

    /** Draws the cover of a book as a small picture. The only step that needs Android. */
    interface Covers { boolean save(Book b, File to) throws Exception; }

    static final class Result {
        final String code, id, name;  // The id is empty unless the code is ok or duplicate.
        Result(String code, String id, String name) { this.code = code; this.id = id; this.name = name; }
        boolean good() { return !id.isEmpty(); }
    }

    long most = 500L << 20;
    private final Shelf shelf;
    private final Covers covers;
    private final File dir;

    /** dir must be on the same disk as the shelf. Whatever a crash left there is removed, so a book that stops the app is not tried again. */
    Importer(Shelf shelf, Covers covers, File dir) {
        this.shelf = shelf;
        this.covers = covers;
        this.dir = dir;
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
    }

    /** Room on the disk, in bytes. */
    long room() { return dir.getUsableSpace(); }

    /** Takes one book. Closes the stream. The name is only shown to people, and origin says which server it came from, or is empty. */
    Result add(InputStream from, String name, String origin) {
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
            return install(temp, hex(sha.digest()), size, name, origin);
        } catch (Throwable x) {
            return new Result(room() < RESERVE ? NO_ROOM : FAILED, "", name);
        } finally {
            if (temp != null) temp.delete();
        }
    }

    /** One at a time, but only from here on: a slow download must not keep a file from this tablet waiting. */
    private synchronized Result install(File temp, String id, long size, String name, String origin) throws IOException {
        Shelf.Entry e = new Shelf.Entry();
        synchronized (shelf) {  // The person may be removing this book right now. Then it is a new one.
            Shelf.Entry had = shelf.get(id);
            if (had != null) {
                e.id = id; e.title = had.title; e.author = had.author; e.cover = had.cover; e.size = had.size;
                e.origin = origin.isEmpty() ? had.origin : origin;
                e.added = shelf.now();
                shelf.put(e);
                return new Result(DUPLICATE, id, e.title);
            }
        }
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
