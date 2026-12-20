package io.github.abe238.reader;

import static org.junit.Assert.*;

import java.io.File;

import org.json.JSONObject;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ShelfTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private Shelf shelf;
    private static final String OLD_BYTES = "{\"books\":[{\"cover\":true,\"size\":7,\"added\":5,\"author\":\"A\",\"origin\":\"\",\"id\":\"00000000000000a1\",\"title\":\"One\"},{\"cover\":true,\"size\":7,\"added\":6,\"author\":\"A\",\"origin\":\"\",\"id\":\"00000000000000a2\",\"title\":\"Two \u00e9\"},{\"cover\":true,\"size\":7,\"added\":9,\"author\":\"A\",\"origin\":\"s1\\nhttps://x.example/a.epub\",\"id\":\"00000000000000a3\",\"title\":\"Three\"}]}";
    private String a, b;

    private Shelf again() { return new Shelf(dir.getRoot()); }

    @Before public void twoBooks() throws Exception {
        shelf = again();
        Importer in = new Importer(shelf, (x, to) -> { Books.write(to, new byte[5]); return true; }, new File(dir.getRoot(), "incoming"));
        a = in.add(new Books("Northern Bees", "Oskar Lind").stream(), "", "").id;
        b = in.add(new Books("Basalt", "Mira Quill").stream(), "", "").id;
    }

    @Test public void removes() {
        assertTrue(shelf.remove(a));
        assertFalse(shelf.remove(a));
        assertFalse(shelf.bookFile(a).exists() || shelf.coverFile(a).exists());
        assertNull(again().get(a));
        assertNotNull(again().get(b));
    }

    @Test public void aMissingFileIsNotShown() {
        assertTrue(shelf.bookFile(a).delete());
        assertNull(again().get(a));
        assertNotNull(again().get(b));
    }

    @Test public void findsTheBooksAgainWhenTheListIsDamaged() throws Exception {
        Books.write(new File(dir.getRoot(), "shelf.json"), "{\"books\":[{\"id".getBytes());
        Books.write(new File(dir.getRoot(), "books/notes.txt"), new byte[3]);
        Shelf s = again();
        assertNull(s.get(a));
        assertTrue(s.recover());
        assertFalse(s.recover());
        assertEquals("Northern Bees", s.get(a).title);
        assertTrue(s.get(a).cover);
        assertEquals("Mira Quill", again().get(b).author);
        assertEquals(2, again().json().length());
    }

    @Test public void thePageDoesNotHearWhereABookCameFrom() throws Exception {
        String from = "s1\nhttps://books.example/a.epub";
        shelf.get(a).origin = from;
        shelf.put(shelf.get(a));
        assertFalse(shelf.page().toString().contains("origin") || shelf.page().toString().contains("books.example"));
        assertEquals("Northern Bees", shelf.page().getJSONObject(0).getString("title"));
        assertEquals(a, again().find(from));
    }

    @Test public void idsArePlain() {
        assertTrue(Shelf.isId("0123456789abcdef"));
        for (String s : new String[] { null, "", "../../shelf", "0123456789abcde", "0123456789ABCDEF", "0123456789abcdef\n" }) assertFalse(Shelf.isId(s));
    }

    @Test public void laterIsAlwaysLater() { long t = shelf.now(); assertTrue(shelf.now() > t && again().now() > shelf.get(b).added); }

    private static Shelf.Entry entry(String id, String title, long added) {
        Shelf.Entry e = new Shelf.Entry();
        e.id = id; e.title = title; e.author = "A"; e.cover = true; e.size = 7; e.added = added; e.origin = "";
        return e;
    }

    /** A shelf without PDFs must write the very bytes that version 1.1 wrote. The text below came from the code before PDFs. */
    @Test public void aListWithoutPdfsIsTheSameBytesAsBefore() throws Exception {
        File plain = new File(dir.getRoot(), "plain");
        Shelf s = new Shelf(plain);
        s.put(entry("00000000000000a1", "One", 5));
        s.put(entry("00000000000000a2", "Two \u00e9", 6));
        Shelf.Entry o = entry("00000000000000a3", "Three", 9);
        o.origin = "s1\nhttps://x.example/a.epub";
        s.put(o);
        assertEquals(OLD_BYTES, new String(java.nio.file.Files.readAllBytes(new File(plain, "shelf.json").toPath()), "UTF-8"));
        assertEquals(OLD_BYTES, new JSONObject().put("books", s.json()).toString());
    }
}
