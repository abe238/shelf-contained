package io.github.abe238.reader;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ImporterTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private Shelf shelf;
    private Importer in;
    private long room = 1L << 40;

    @Before public void start() { shelf = new Shelf(dir.getRoot()); in = make((b, to) -> { Books.write(to, b.read(b.cover, 1000)); return true; }); }
    private Importer make(Importer.Covers c) { return new Importer(shelf, c, incoming()) { @Override long room() { return room; } }; }
    private File incoming() { return new File(dir.getRoot(), "incoming"); }

    private void nothingLeft() {
        assertEquals(0, incoming().list().length);
        assertEquals(0, new File(dir.getRoot(), "books").list().length);
        assertEquals(0, new File(dir.getRoot(), "covers").list().length);
        assertFalse(new File(dir.getRoot(), "shelf.json").exists());
    }

    private void refused(String code, InputStream s) { Importer.Result r = in.add(s, "x.epub", ""); assertEquals(code, r.code); assertFalse(r.good()); assertEquals("x.epub", r.name); nothingLeft(); }

    /** A download or a copy that stopped in the middle. */
    @Test public void refusesHalfABook() throws Exception {
        byte[] b = new Books("The Salt Road", "Ines Calder").bytes();
        refused("damaged", new ByteArrayInputStream(java.util.Arrays.copyOf(b, b.length / 2)));
    }

    @Test public void addsABook() throws Exception {
        byte[] b = new Books("The Salt Road", "Ines Calder").bytes();
        Importer.Result r = in.add(new ByteArrayInputStream(b), "any name", "src\n7");
        assertEquals(Importer.OK, r.code);
        assertTrue(Shelf.isId(r.id));
        Shelf.Entry e = new Shelf(dir.getRoot()).get(r.id);  // As after a restart.
        assertEquals("The Salt Road", e.title);
        assertEquals("Ines Calder", e.author);
        assertEquals("src\n7", e.origin);
        assertEquals(b.length, e.size);
        assertTrue(e.cover && shelf.coverFile(r.id).isFile());
        assertEquals(b.length, shelf.bookFile(r.id).length());
        assertEquals(0, incoming().list().length);
    }

    @Test public void theSameFileTwiceComesFirstAgain() throws Exception {
        String a = in.add(new Books("A", "X").stream(), "", "").id, b = in.add(new Books("B", "X").stream(), "", "").id;
        assertTrue(shelf.get(b).added > shelf.get(a).added);
        Importer.Result r = in.add(new Books("A", "X").stream(), "", "src\n1");
        assertEquals(Importer.DUPLICATE, r.code);
        assertEquals(a, r.id);
        assertTrue(shelf.get(a).added > shelf.get(b).added);
        assertEquals("src\n1", shelf.get(a).origin);
        assertEquals(2, shelf.json().length());
        assertEquals(0, incoming().list().length);
    }

    @Test public void usesTheFileNameWhenThereIsNoTitle() throws Exception {
        assertEquals("Paper Rivers", shelf.get(in.add(new Books("", "X").stream(), "Paper Rivers.EPUB", "").id).title);
        assertEquals("Untitled", shelf.get(in.add(new Books(" ", "Y").stream(), "", "").id).title);
    }

    @Test public void refusesOtherFiles() throws Exception {
        refused(Importer.NOT_EPUB, new ByteArrayInputStream("hello".getBytes()));
        refused(Importer.NOT_EPUB, new ByteArrayInputStream(new byte[0]));
        Books zip = new Books("A", "B"); zip.files.remove("META-INF/container.xml");
        refused(Importer.NOT_EPUB, zip.stream());
        refused(Importer.LOCKED, new Books("A", "B").put("META-INF/rights.xml", "<r/>").stream());
        byte[] whole = new Books("A", "B").bytes();
        refused(Importer.DAMAGED, new ByteArrayInputStream(whole, 0, whole.length / 2));
        refused(Importer.DAMAGED, new Books("A", "B").put("OPS/book.opf", "<package").stream());
    }

    @Test public void refusesTooMuch() throws Exception {
        in.most = 100;
        refused(Importer.TOO_BIG, new Books("A", "B").stream());
        in.most = 500L << 20; room = Importer.RESERVE - 1;
        refused(Importer.NO_ROOM, new Books("A", "B").stream());
    }

    @Test public void aBrokenStreamLeavesNothing() throws Exception {
        InputStream real = new Books("A", "B").stream();
        boolean[] closed = new boolean[1];
        refused(Importer.FAILED, new InputStream() {
            int n;
            @Override public int read() throws IOException { if (n++ > 300) throw new IOException("cut off"); return real.read(); }
            @Override public void close() { closed[0] = true; }
        });
        assertTrue(closed[0]);
    }

    @Test public void aBadCoverDoesNotStopTheBook() throws Exception {
        in = make((b, to) -> { throw new OutOfMemoryError(); });
        Importer.Result r = in.add(new Books("A", "B").stream(), "", "");
        assertEquals(Importer.OK, r.code);
        assertFalse(shelf.get(r.id).cover);
    }

    @Test public void clearsWhatACrashLeft() throws Exception {
        Books.write(new File(incoming(), "in1.part"), new byte[9]);
        make(null);
        assertEquals(0, incoming().list().length);
    }

    @Test public void whenTheListCannotBeSavedTheBookIsNotKept() throws Exception {
        assertTrue(new File(dir.getRoot(), "shelf.part").mkdir());
        refused(Importer.FAILED, new Books("A", "B").stream());
        assertEquals(0, shelf.json().length());
    }
}
