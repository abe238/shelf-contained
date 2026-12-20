package io.github.abe238.reader;

import static org.junit.Assert.*;

import java.io.File;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ShelfTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private Shelf shelf;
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
}
