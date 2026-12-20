package io.github.abe238.reader.net;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The spoken pieces that were paid for, as aloud/BOOK/HASH.mp3, so that none is paid for twice. A file under that name is always whole. */
final class Clips {
    static final long MAX = 500L << 20, SPARE = 20L << 20;
    private static final String END = ".mp3", PART = ".part";

    private final File dir;
    private final long max;
    private long size = -1;  // Not counted yet.

    Clips(File dir, long max) {
        this.dir = dir;
        this.max = max;
    }

    private File folder(String book) {
        if (!book.matches("[0-9a-f]{16}")) throw new IllegalArgumentException("book");
        return new File(dir, book);
    }

    /** The clip, or null. Also marks it and its book as used just now. */
    synchronized File get(String book, String hash) {
        File folder = folder(book), f = new File(folder, hash + END);
        if (!f.isFile() || f.length() == 0) return null;
        long now = System.currentTimeMillis();
        f.setLastModified(now);
        folder.setLastModified(now);
        return f;
    }

    /** True when there is space for another clip. Asked before paying for one. */
    boolean room() { return (dir.isDirectory() || dir.mkdirs()) && dir.getUsableSpace() > SPARE; }

    synchronized File save(String book, String hash, byte[] data) throws IOException {
        size();
        File folder = folder(book), f = new File(folder, hash + END), part = new File(folder, hash + PART);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("folder");
        try {
            try (FileOutputStream o = new FileOutputStream(part)) {
                o.write(data);
                o.getFD().sync();
            }
            long was = f.length();
            if (!part.renameTo(f)) throw new IOException("rename");
            size += data.length - was;
        } finally {
            part.delete();
        }
        if (size > max) trim(f);
        return f;
    }

    /** Deletes the clips of the book that was not read for the longest time, and so on, but never the one just made. */
    private void trim(File keep) {
        File[] books = list(dir);
        final Map<File, Long> used = new HashMap<>();  // Read once, because deleting a file changes the time of its folder.
        List<File> all = new ArrayList<>();
        for (File b : books) {
            used.put(b, b.lastModified());
            for (File f : list(b)) {
                used.put(f, f.lastModified());
                if (!f.equals(keep)) all.add(f);
            }
        }
        Collections.sort(all, (a, b) -> {
            int x = used.get(a.getParentFile()).compareTo(used.get(b.getParentFile()));
            if (x == 0) x = a.getParent().compareTo(b.getParent());
            if (x == 0) x = used.get(a).compareTo(used.get(b));
            return x != 0 ? x : a.compareTo(b);
        });
        for (File f : all) {
            if (size <= max) break;
            long n = f.length();
            if (f.delete()) size -= n;
        }
        for (File b : books) if (!b.delete()) b.setLastModified(used.get(b));  // Only an empty folder can be deleted.
    }

    synchronized void delete(File clip) {
        size();
        long n = clip.length();
        if (clip.delete()) size -= n;
    }

    synchronized void remove(String book) { empty(folder(book)); }

    synchronized void clear() { for (File b : list(dir)) empty(b); }

    /** Removes what a crash left, and the clips of books that are gone. */
    synchronized void sweep(Collection<String> books) {
        for (File b : list(dir)) {
            if (!books.contains(b.getName())) empty(b);
            else for (File f : list(b)) if (!f.getName().endsWith(END)) f.delete();
        }
        size = -1;
        size();  // Now, on this thread, so that nobody waits for it later.
    }

    synchronized long size() {
        if (size < 0) {
            size = 0;
            for (File b : list(dir)) for (File f : list(b)) size += f.length();
        }
        return size;
    }

    private void empty(File folder) {
        for (File f : list(folder)) f.delete();
        folder.delete();
        size = -1;
    }

    private static File[] list(File d) {
        File[] all = d.listFiles();
        return all == null ? new File[0] : all;
    }
}
