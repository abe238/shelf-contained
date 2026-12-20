package io.github.abe238.reader;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The books on this tablet: books/ID.epub (books/ID.pdf for a PDF), covers/ID.jpg and a list of them in shelf.json. Only Importer adds to it. */
final class Shelf {
    static final class Entry {
        String id = "", title = "", author = "", origin = "";
        boolean cover, pdf;
        long size, added;

        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject().put("id", id).put("title", title).put("author", author).put("cover", cover)
                .put("size", size).put("added", added).put("origin", origin);
            return pdf ? o.put("kind", "pdf") : o;  // Only a PDF says what it is, so a list without PDFs is what version 1.1 wrote.
        }
    }

    private final File books, covers, index, part;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private long newest;

    Shelf(File dir) {
        books = new File(dir, "books");
        covers = new File(dir, "covers");
        index = new File(dir, "shelf.json");
        part = new File(dir, "shelf.part");
        books.mkdirs();
        covers.mkdirs();
        try {
            JSONArray a = new JSONObject(text(index)).getJSONArray("books");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry();
                e.id = o.getString("id");
                e.title = o.optString("title");
                e.author = o.optString("author");
                e.cover = o.optBoolean("cover");
                e.size = o.optLong("size");
                e.added = o.optLong("added");
                e.origin = o.optString("origin");
                e.pdf = "pdf".equals(o.optString("kind"));
                if (isId(e.id) && (e.pdf ? pdfFile(e.id) : epubFile(e.id)).isFile()) keep(e);
            }
        } catch (IOException | JSONException gone) { }  // recover() finds the books again.
    }

    static boolean isId(String id) { return id != null && id.matches("[0-9a-f]{16}"); }
    private File epubFile(String id) { return new File(books, id + ".epub"); }
    File pdfFile(String id) { return new File(books, id + ".pdf"); }
    /** The file of a book on the list, or the place where an EPUB of this id would go. */
    synchronized File bookFile(String id) { Entry e = entries.get(id); return e != null && e.pdf ? pdfFile(id) : epubFile(id); }
    File coverFile(String id) { return new File(covers, id + ".jpg"); }

    private void keep(Entry e) { entries.put(e.id, e); newest = Math.max(newest, e.added); }

    /** A moment later than every book already here, so that books added together keep their order. */
    synchronized long now() { return newest = Math.max(System.currentTimeMillis(), newest + 1); }

    synchronized Entry get(String id) { return entries.get(id); }

    /** The book that came from this place on a server, or an empty string. */
    synchronized String find(String origin) {
        if (!origin.isEmpty()) for (Entry e : entries.values()) if (e.origin.equals(origin)) return e.id;
        return "";
    }

    synchronized JSONArray json() throws JSONException {
        JSONArray a = new JSONArray();
        for (Entry e : entries.values()) a.put(e.json());
        return a;
    }

    /** The list for the page. Where a book came from can be an address, and the page never gets one from a catalog. */
    JSONArray page() throws JSONException {
        JSONArray a = json();
        for (int i = 0; i < a.length(); i++) a.getJSONObject(i).remove("origin");
        return a;
    }

    /** Puts a book on the list, or changes it there. When the list cannot be saved, nothing changes. */
    synchronized void put(Entry e) throws IOException {
        Entry was = entries.get(e.id);
        keep(e);
        try { save(); } catch (IOException x) { if (was == null) entries.remove(e.id); else entries.put(e.id, was); throw x; }
    }

    synchronized boolean remove(String id) {
        if (!entries.containsKey(id)) return false;
        // The file goes first: a list without a file corrects itself, a file without a list would bring the book back.
        if (!bookFile(id).delete() && bookFile(id).exists()) return false;
        coverFile(id).delete();
        entries.remove(id);
        try { save(); } catch (IOException ignored) { }
        return true;
    }

    /** Books that are in the folder but not on the list, after a crash or a damaged list. True when there were any. A PDF is never opened here, so it comes back as Untitled, and only when it begins like one. */
    boolean recover() {
        File[] all = books.listFiles();
        boolean news = false;
        if (all != null) for (File f : all) {
            boolean pdf = f.getName().endsWith(".pdf");
            String id = f.getName().replace(pdf ? ".pdf" : ".epub", "");
            if (!isId(id) || !f.equals(pdf ? pdfFile(id) : epubFile(id)) || get(id) != null) continue;
            if (pdf) try { if (!Importer.isPdf(f)) continue; } catch (IOException unread) { continue; }
            Entry e = new Entry();
            e.id = id;
            e.pdf = pdf;
            e.size = f.length();
            e.added = f.lastModified();
            e.cover = coverFile(id).isFile();
            if (!pdf) try (Epub b = new Epub(f)) { e.title = b.title; e.author = b.author; } catch (Throwable broken) { }
            if (e.title.isEmpty()) e.title = "Untitled";
            try { put(e); news = true; } catch (IOException full) { return news; }
        }
        return news;
    }

    /** The ids of all books in the folder, also of those that are not on the list, or null when the folder cannot be read. */
    List<String> ids() {
        File[] all = books.listFiles();
        if (all == null) return null;
        List<String> ids = new ArrayList<>();
        for (File f : all) {
            String id = f.getName().replace(".epub", "");
            if (isId(id) && f.equals(bookFile(id))) ids.add(id);
        }
        return ids;
    }

    private void save() throws IOException {
        try (FileOutputStream o = new FileOutputStream(part)) {
            o.write(new JSONObject().put("books", json()).toString().getBytes("UTF-8"));
            o.getFD().sync();
        } catch (JSONException x) { throw new IOException(x); }
        if (!part.renameTo(index)) throw new IOException("list not saved");
    }

    private static String text(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0;) out.write(b, 0, n);
            return out.toString("UTF-8");
        }
    }
}
