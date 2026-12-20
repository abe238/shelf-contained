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

    /** What belongs to a book is deleted when its id is missing here. So the folder counts and not the list, and a folder that cannot be read is no empty one. */
    @Test public void theIdsOfAllBooksInTheFolder() throws Exception {
        File root = dir.newFolder(), books = new File(root, "books");
        Shelf s = new Shelf(root);
        assertTrue(s.ids().isEmpty());
        for (String n : new String[] { "0123456789abcdef.epub", "0123456789abcdee.part", "other.epub" }) assertTrue(new File(books, n).createNewFile());
        assertEquals(java.util.Collections.singletonList("0123456789abcdef"), s.ids());
        for (File f : books.listFiles()) assertTrue(f.delete());
        assertTrue(books.delete());
        assertNull(s.ids());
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

    // ---- PDFs: books/ID.pdf, and "kind" on the list for them only

    private static final String P = "00000000000000b1";

    private Shelf.Entry pdf() throws Exception {
        Shelf.Entry e = entry(P, "Field Guide", 99);
        e.pdf = true;
        Books.write(shelf.pdfFile(P), "%PDF-1.4 not opened here".getBytes());
        Books.write(shelf.coverFile(P), new byte[4]);
        shelf.put(e);
        return e;
    }

    @Test public void kindIsWrittenForPdfsOnly() throws Exception {
        pdf();
        org.json.JSONArray l = shelf.json();
        assertEquals(3, l.length());
        assertFalse(l.getJSONObject(0).has("kind") || l.getJSONObject(1).has("kind"));
        assertEquals("pdf", l.getJSONObject(2).getString("kind"));
        assertEquals("pdf", shelf.page().getJSONObject(2).getString("kind"));
        Shelf s = again();  // As after a restart.
        assertTrue(s.get(P).pdf);
        assertFalse(s.get(a).pdf);
        assertEquals(new File(dir.getRoot(), "books/" + P + ".pdf"), s.bookFile(P));
        assertEquals(new File(dir.getRoot(), "books/" + a + ".epub"), s.bookFile(a));
    }

    @Test public void aPdfListedWithoutItsFileIsNotShown() throws Exception {
        pdf();
        assertTrue(shelf.pdfFile(P).delete());
        assertNull(again().get(P));
        assertNotNull(again().get(a));
    }

    @Test public void removesAPdfWithItsCoverAndForGood() throws Exception {
        pdf();
        assertTrue(shelf.remove(P));
        assertFalse(shelf.remove(P));
        assertEquals(sorted(a + ".epub", b + ".epub"), sorted(new File(dir.getRoot(), "books")));
        assertEquals(sorted(a + ".jpg", b + ".jpg"), sorted(new File(dir.getRoot(), "covers")));
        assertNull(again().get(P));
        assertFalse(again().recover());
    }

    private static java.util.List<String> sorted(String... n) { java.util.List<String> l = new java.util.ArrayList<>(java.util.Arrays.asList(n)); java.util.Collections.sort(l); return l; }
    private static java.util.List<String> sorted(File d) { return sorted(d.list()); }

    @Test public void findsAPdfAgainWithoutOpeningIt() throws Exception {
        pdf();
        Books.write(new File(dir.getRoot(), "shelf.json"), "{\"books\":[{\"id".getBytes());
        Books.write(new File(dir.getRoot(), "books/notes.pdf"), new byte[3]);
        String q = "00000000000000b2";
        Books.write(shelf.pdfFile(q), "%PDF-1.4 nothing more".getBytes());  // Only the start is looked at.
        String[] others = { "00000000000000c1", "00000000000000c2", "00000000000000c3", "00000000000000c4" };  // Named like a PDF, and none by the rule of the importer.
        new Books("An EPUB in disguise", "X").file(shelf.pdfFile(others[0]));
        Books.write(shelf.pdfFile(others[1]), new byte[0]);
        Books.write(shelf.pdfFile(others[2]), " %PDF-1.4".getBytes());
        byte[] kindle = new Kindles().old("<html><body><p>Hello.</p></body></html>");
        System.arraycopy("%PDF-".getBytes(), 0, kindle, 0, 5);
        Books.write(shelf.pdfFile(others[3]), kindle);
        Shelf s = again();
        assertNull(s.get(P));
        assertTrue(s.recover());
        assertEquals("Untitled", s.get(q).title);
        for (String o : others) { assertNull(o, s.get(o)); assertTrue("nothing is deleted", s.pdfFile(o).isFile()); }
        assertFalse(s.recover());
        assertTrue(s.get(P).pdf);
        assertEquals("Untitled", s.get(P).title);  // Nothing opens a PDF here, so there is no title to find.
        assertTrue(s.get(P).cover);
        assertEquals(P + ".pdf", s.bookFile(P).getName());
        assertEquals(4, again().json().length());
        assertEquals(2, again().json().toString().split("\"kind\":\"pdf\"", -1).length - 1);
    }
}
