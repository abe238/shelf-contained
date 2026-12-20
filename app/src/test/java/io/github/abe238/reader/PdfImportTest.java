package io.github.abe238.reader;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Importing PDFs with a fake in place of the PDF service. EPUB and Kindle files must go the way they always did. */
public class PdfImportTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private Shelf shelf;
    private Importer in;
    private long room = 1L << 40;

    /** What the fake service answers, and what it was asked. */
    private Importer.Info answer = ok(12);
    private final List<File> asked = java.util.Collections.synchronizedList(new ArrayList<>());
    private boolean locked;  // Whether the importer was locked while the service was asked.
    private boolean fileThere;
    private Exception breaks;
    private Runnable inside = () -> { };

    private static Importer.Info ok(int pages) {
        byte[] px = new byte[100 * 150 * 4];  // A page that was never painted: all transparent.
        return new Importer.Info(Importer.OK, pages, 100, 150, px);
    }

    private final Importer.Pdfs service = f -> {
        asked.add(f);
        locked = Thread.holdsLock(in);
        fileThere = f.isFile() && f.getParentFile().equals(incoming());
        inside.run();
        if (breaks != null) throw breaks;
        return answer;
    };

    /** Saves a cover as the bytes it was given, so that a test can see what reached it. */
    private final List<int[]> shots = new ArrayList<>();
    private final Importer.Covers covers = new Importer.Covers() {
        @Override public boolean save(Book b, File to) throws Exception { Books.write(to, new byte[2]); return true; }
        @Override public boolean save(byte[] px, int w, int h, File to) throws Exception { shots.add(new int[] { px.length, w, h }); Books.write(to, new byte[3]); return true; }
    };

    @Before public void start() { shelf = new Shelf(dir.getRoot()); in = make(covers); }
    private Importer make(Importer.Covers c) { return new Importer(shelf, c, service, incoming()) { @Override long room() { return room; } }; }
    private File incoming() { return new File(dir.getRoot(), "incoming"); }
    private static byte[] pdf(String tag) { return ("%PDF-1.7\n% " + tag + "\n%%EOF\n").getBytes(); }
    private Importer.Result add(byte[] b, String name) { return in.add(new ByteArrayInputStream(b), name, "", true); }
    private List<String> names(String sub) { File[] l = new File(dir.getRoot(), sub).listFiles(); List<String> n = new ArrayList<>(); if (l != null) for (File f : l) n.add(f.getName()); java.util.Collections.sort(n); return n; }

    private void nothingLeft() {
        assertEquals(0, incoming().list().length);
        assertEquals(0, new File(dir.getRoot(), "books").list().length);
        assertEquals(0, new File(dir.getRoot(), "covers").list().length);
        assertFalse(new File(dir.getRoot(), "shelf.json").exists());
    }

    private void refused(String code, byte[] b) {
        Importer.Result r = add(b, "x.pdf");
        assertEquals(code, r.code);
        assertFalse(r.good());
        assertEquals("x.pdf", r.name);
        nothingLeft();
    }

    // ---- the way in

    @Test public void addsAPdf() throws Exception {
        byte[] b = pdf("one");
        Importer.Result r = add(b, "A Field Guide.PDF");
        assertEquals(Importer.OK, r.code);
        assertEquals("A Field Guide", r.name);
        assertTrue(Shelf.isId(r.id));
        Shelf.Entry e = new Shelf(dir.getRoot()).get(r.id);  // As after a restart.
        assertTrue(e.pdf);
        assertEquals("A Field Guide", e.title);
        assertEquals("", e.author);
        assertEquals(b.length, e.size);
        assertTrue(e.cover && shelf.coverFile(r.id).isFile());
        assertEquals(Arrays.asList(r.id + ".pdf"), names("books"));
        assertEquals(b.length, shelf.bookFile(r.id).length());
        assertEquals(0, incoming().list().length);
        assertEquals(1, shots.size());
        assertArrayEquals(new int[] { 100 * 150 * 4, 100, 150 }, shots.get(0));
        assertEquals(Arrays.asList(r.id + ".jpg"), names("covers"));
    }

    @Test public void theServiceGetsTheStoredCopyAndTheImporterIsFree() throws Exception {
        assertEquals(Importer.OK, add(pdf("one"), "a.pdf").code);
        assertEquals(1, asked.size());
        assertTrue(fileThere);  // The copy in the importer's own folder, not one that is on the shelf yet.
        assertFalse(locked);
        assertFalse(asked.get(0).exists());
    }

    @Test public void aSlowPdfDoesNotHoldUpAnEpub() throws Exception {
        CountDownLatch inService = new CountDownLatch(1), go = new CountDownLatch(1);
        inside = () -> { inService.countDown(); try { go.await(10, TimeUnit.SECONDS); } catch (InterruptedException x) { throw new AssertionError(x); } };
        Importer.Result[] slow = new Importer.Result[1];
        Thread t = new Thread(() -> slow[0] = add(pdf("slow"), "slow.pdf"));
        t.start();
        try {
            assertTrue(inService.await(10, TimeUnit.SECONDS));
            Importer.Result[] fast = new Importer.Result[1];
            Thread e = new Thread(() -> { try { fast[0] = in.add(new Books("A", "B").stream(), "a.epub", ""); } catch (IOException never) { throw new AssertionError(never); } });
            e.start();
            e.join(5000);  // The PDF is still in the service, and the EPUB is done.
            assertFalse(e.isAlive());
            assertEquals(Importer.OK, fast[0].code);
        } finally { go.countDown(); }
        t.join(10000);
        assertFalse(t.isAlive());
        assertEquals(Importer.OK, slow[0].code);
        assertEquals(2, shelf.json().length());
    }

    @Test public void theSameFileOnTwoThreadsIsOneBook() throws Exception {
        CyclicBarrier both = new CyclicBarrier(2);
        inside = () -> { try { both.await(10, TimeUnit.SECONDS); } catch (Exception x) { throw new AssertionError(x); } };
        String[] code = new String[2];
        Thread[] t = new Thread[2];
        for (int i = 0; i < 2; i++) { int n = i; t[i] = new Thread(() -> code[n] = add(pdf("twice"), "t.pdf").code); t[i].start(); }
        for (Thread x : t) { x.join(15000); assertFalse(x.isAlive()); }
        Arrays.sort(code);
        assertArrayEquals(new String[] { Importer.DUPLICATE, Importer.OK }, code);
        assertEquals(1, shelf.json().length());
        assertEquals(1, names("books").size());
        assertEquals(1, names("covers").size());
        assertEquals(0, incoming().list().length);
    }

    @Test public void thePagesCountedFromOneToTenThousand() throws Exception {
        answer = ok(1);
        assertEquals(Importer.OK, add(pdf("1"), "a.pdf").code);
        answer = ok(10000);
        assertEquals(Importer.OK, add(pdf("10000"), "a.pdf").code);
        shelf = new Shelf(dir.getRoot());
        assertEquals(2, shelf.json().length());
        for (int n : new int[] { 0, -1 }) { answer = ok(n); assertEquals(Importer.DAMAGED, add(pdf("n" + n), "a.pdf").code); }
        answer = ok(10001);
        assertEquals(Importer.TOO_BIG, add(pdf("big"), "a.pdf").code);
        assertEquals(2, names("books").size());
    }

    // ---- what the service can say

    @Test public void whatTheServiceRefusesIsRefused() throws Exception {
        for (String code : new String[] { Importer.DAMAGED, Importer.LOCKED, Importer.STOPPED }) {
            answer = new Importer.Info(code, 0, 0, 0, null);
            refused(code, pdf(code));
        }
        assertNotEquals(Importer.DAMAGED, Importer.STOPPED);  // A process that died says nothing about the book.
        assertEquals("stopped", Importer.STOPPED);
    }

    @Test public void aServiceThatBreaksLeavesNothing() throws Exception {
        breaks = new IOException("pipe");
        refused(Importer.FAILED, pdf("a"));
        breaks = null;
        answer = new Importer.Info("something else", 3, 0, 0, null);
        refused(Importer.FAILED, pdf("b"));
        answer = null;
        refused(Importer.FAILED, pdf("c"));
    }

    @Test public void noCoverIsNoReasonToRefuse() throws Exception {
        answer = new Importer.Info(Importer.OK, 5, 0, 0, null);  // Pixels that do not fit their size are Pictures' to turn down: see PicturesTest.
        Importer.Result first = add(pdf("n"), "a.pdf");
        assertEquals(Importer.OK, first.code);
        assertFalse(shelf.get(first.id).cover);
        assertFalse(shelf.coverFile(first.id).exists());
        assertTrue(shots.isEmpty());
        answer = ok(5);
        in = make((b, to) -> true);  // A cover step that says no, and one that breaks halfway after writing.
        Importer.Result r = add(pdf("no"), "a.pdf");
        assertEquals(Importer.OK, r.code);
        assertFalse(shelf.get(r.id).cover);
        in = make(new Importer.Covers() {
            @Override public boolean save(Book b, File to) { return false; }
            @Override public boolean save(byte[] px, int w, int h, File to) throws Exception { Books.write(to, new byte[1]); throw new OutOfMemoryError(); }
        });
        r = add(pdf("oom"), "a.pdf");
        assertEquals(Importer.OK, r.code);
        assertFalse(shelf.get(r.id).cover);
        assertFalse(shelf.coverFile(r.id).exists());  // No half a picture is left to be taken for a cover.
    }

    @Test public void usesTheFileNameAsTheTitle() throws Exception {
        assertEquals("Paper Rivers", shelf.get(add(pdf("1"), "Paper Rivers.Pdf").id).title);
        assertEquals("Untitled", shelf.get(add(pdf("2"), "").id).title);
        assertEquals("notes.txt", shelf.get(add(pdf("3"), "notes.txt").id).title);
    }

    @Test public void refusesTooMuchAndWhenTheListCannotBeSaved() throws Exception {
        in.most = 10;
        refused(Importer.TOO_BIG, pdf("big"));
        in.most = 500L << 20; room = Importer.RESERVE - 1;
        refused(Importer.NO_ROOM, pdf("room"));
        room = 1L << 40;
        assertTrue(new File(dir.getRoot(), "shelf.part").mkdir());
        Importer.Result r = add(pdf("list"), "x.pdf");
        assertEquals(Importer.FAILED, r.code);
        assertEquals(0, names("books").size() + names("covers").size() + incoming().list().length);
        assertEquals(0, shelf.json().length());
    }

    // ---- the same file again, and gone for good

    @Test public void theSamePdfTwiceComesFirstAgainAndKeepsItsKind() throws Exception {
        String p = add(pdf("p"), "p.pdf").id, e = in.add(new Books("E", "X").stream(), "", "").id;
        assertTrue(shelf.get(e).added > shelf.get(p).added);
        Importer.Result r = in.add(new ByteArrayInputStream(pdf("p")), "other name.pdf", "src\n1", true);
        assertEquals(Importer.DUPLICATE, r.code);
        assertEquals(p, r.id);
        assertEquals(1, asked.size());  // The service is not asked about what is on the shelf already.
        assertTrue(shelf.get(p).added > shelf.get(e).added);
        assertTrue(shelf.get(p).pdf);
        assertEquals("p", shelf.get(p).title);
        assertEquals("src\n1", shelf.get(p).origin);
        assertEquals(2, shelf.json().length());
        assertEquals(1, shelf.json().toString().split("\"kind\"", -1).length - 1);
        assertEquals(0, incoming().list().length);
    }

    @Test public void addedAgainRestartedOpenedAndRemovedStaysGone() throws Exception {
        byte[] b = pdf("life");
        String id = add(b, "a.pdf").id;
        assertEquals(Importer.DUPLICATE, add(b, "a.pdf").code);
        shelf = new Shelf(dir.getRoot());  // A restart.
        in = make(covers);
        assertTrue(shelf.get(id).pdf);
        assertEquals(b.length, shelf.bookFile(id).length());  // What opening it reads.
        assertEquals(Importer.DUPLICATE, add(b, "a.pdf").code);
        assertTrue(shelf.remove(id));
        shelf = new Shelf(dir.getRoot());  // Another restart.
        assertFalse(shelf.recover());
        assertEquals(0, shelf.json().length());
        nothingLeftButTheList();
        assertEquals(Importer.OK, add(b, "a.pdf").code);  // And it can be added again.
        assertEquals(1, names("books").size());
    }

    private void nothingLeftButTheList() {
        assertEquals(0, names("books").size() + names("covers").size() + incoming().list().length);
    }

    @Test public void aPdfThatIsHereIsStillNoneForAServer() throws Exception {
        String id = add(pdf("here"), "here.pdf").id;
        in.add(new Books("E", "X").stream(), "", "");
        String before = shelf.json().toString();
        Importer bare = new Importer(shelf, covers, incoming());
        for (Importer.Result r : new Importer.Result[] { in.add(new ByteArrayInputStream(pdf("here")), "x.pdf", "src\n1"), in.add(new ByteArrayInputStream(pdf("here")), "x.pdf", "src\n1", false), bare.add(new ByteArrayInputStream(pdf("here")), "x.pdf", "src\n1", true) }) {
            assertEquals(Importer.NOT_EPUB, r.code);
            assertFalse(r.good());
            assertEquals("x.pdf", r.name);
        }
        assertEquals("not moved to the front, and no new origin", before, shelf.json().toString());
        assertEquals(1, asked.size());
        assertTrue(shelf.bookFile(id).isFile());
        assertEquals(0, incoming().list().length);
    }

    // ---- everything else goes the way it went

    @Test public void aPdfIsOnlyAskedForWhenTheCallerAsks() throws Exception {
        Importer.Result r = in.add(new ByteArrayInputStream(pdf("net")), "x.pdf", "src\n2");
        assertEquals(Importer.NOT_EPUB, r.code);
        r = in.add(new ByteArrayInputStream(pdf("net")), "x.pdf", "src\n2", false);
        assertEquals(Importer.NOT_EPUB, r.code);
        assertTrue(asked.isEmpty());
        nothingLeft();
        Importer bare = new Importer(shelf, covers, incoming());  // A build without the service.
        r = bare.add(new ByteArrayInputStream(pdf("net")), "x.pdf", "", true);
        assertEquals(Importer.NOT_EPUB, r.code);
        assertTrue(asked.isEmpty());
        nothingLeft();
    }

    @Test public void otherFilesAreStillRefusedAsTheyWere() throws Exception {
        refused(Importer.NOT_EPUB, "hello".getBytes());
        refused(Importer.NOT_EPUB, new byte[0]);
        refused(Importer.NOT_EPUB, "%PDF".getBytes());  // Too short to be one.
        refused(Importer.NOT_EPUB, " %PDF-1.4".getBytes());  // It must begin with the mark.
        refused(Importer.NOT_EPUB, "%pdf-1.4".getBytes());
        assertTrue(asked.isEmpty());
        byte[] drm = new byte[100];
        System.arraycopy(new byte[] { (byte) 0xea, 'D', 'R', 'M', 'I', 'O', 'N', (byte) 0xee }, 0, drm, 0, 8);
        refused(Importer.LOCKED, drm);
        assertTrue(asked.isEmpty());
    }

    @Test public void aPdfMarkInsideAnEpubChangesNothing() throws Exception {
        Importer.Result r = in.add(new Books("A", "B").put("OPS/doc.pdf", "%PDF-1.4 inside").stream(), "a.epub", "", true);
        assertEquals(Importer.OK, r.code);
        assertFalse(shelf.get(r.id).pdf);
        assertEquals(r.id + ".epub", names("books").get(0));
        assertTrue(asked.isEmpty());
        assertFalse(shelf.json().toString().contains("kind"));
    }

    @Test public void aPdfMarkAtTheStartOfAKindleBookChangesNothing() throws Exception {
        byte[] k = new Kindles().old("<html><body><p>The ferry left at dawn.</p></body></html>");
        System.arraycopy("%PDF-".getBytes(), 0, k, 0, 5);  // The name field of a Kindle file is free text.
        Importer.Result r = in.add(new ByteArrayInputStream(k), "x.mobi", "", true);
        assertEquals(Importer.OK, r.code);
        assertFalse(shelf.get(r.id).pdf);
        assertEquals("The Salt Road", shelf.get(r.id).title);
        assertEquals(r.id + ".epub", names("books").get(0));
        assertTrue(asked.isEmpty());
        // A damaged Kindle book with the mark is damaged as before, not a PDF that the service could not open.
        byte[] bad = Arrays.copyOf(k, 200);
        Importer.Result d = in.add(new ByteArrayInputStream(bad), "y.mobi", "", true);
        Importer.Result plain = in.add(new ByteArrayInputStream(withName(bad, "Salt_")), "y.mobi", "", true);
        assertEquals(plain.code, d.code);
        assertNotEquals(Importer.OK, d.code);
        assertTrue(asked.isEmpty());
    }

    private static byte[] withName(byte[] b, String name) { byte[] c = b.clone(); System.arraycopy(name.getBytes(), 0, c, 0, 5); return c; }

    @Test public void epubsAndKindleBooksAreTheSameWithTheServiceOrWithout() throws Exception {
        byte[] epub = new Books("The Salt Road", "Ines Calder").bytes(), kindle = new Kindles().old("<html><body><p>Hello.</p></body></html>");
        File other = dir.newFolder("other");
        Shelf s2 = new Shelf(other);
        Importer without = new Importer(s2, (b, to) -> { Books.write(to, new byte[2]); return true; }, new File(other, "incoming")) { @Override long room() { return room; } };
        in = make((b, to) -> { Books.write(to, new byte[2]); return true; });
        for (byte[] b : new byte[][] { epub, kindle, epub }) {
            Importer.Result x = in.add(new ByteArrayInputStream(b), "n.epub", "o\n1", true), y = without.add(new ByteArrayInputStream(b), "n.epub", "o\n1");
            assertEquals(y.code, x.code);
            assertEquals(y.id, x.id);
            assertEquals(y.name, x.name);
        }
        assertTrue(asked.isEmpty());
        assertEquals(strip(s2.json().toString()), strip(shelf.json().toString()));
        assertFalse(shelf.json().toString().contains("kind"));
    }

    private static String strip(String json) { return json.replaceAll("\"added\":\\d+", "\"added\":0"); }
}
