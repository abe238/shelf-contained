package io.github.abe238.reader;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class MobiTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private Shelf shelf;
    private Importer in;
    private long room = 1L << 40;

    private static final String OLD = "<html><head><guide><reference type=\"toc\" title=\"Contents\" filepos={toc} /></guide></head><body>"
        + "<h1 align=\"center\">The caf\u00e9 \u2013 \u201cSalt\u201d</h1><p>na&iuml;ve &amp; filepos=12 stays</p><mbp:pagebreak/>"
        + "[one]<h1>One</h1><p align=center>The ferry left at dawn.</p><p>Go to <a filepos={two}>two</a>.</p><img recindex=\"00002\" align=\"left\"><img recindex=\"00009\"><mbp:pagebreak/>"
        + "<h1>[two]Two</h1><p>Nobody waved.</p><mbp:pagebreak/><mbp:pagebreak/>"
        + "<p>[toc]Contents</p><p><a filepos={one}>One</a></p><p><a filepos={two}><b>Two</b></a></p></body></html>";

    @Before public void start() {
        shelf = new Shelf(dir.getRoot());
        in = new Importer(shelf, (b, to) -> { Books.write(to, b.read(b.cover, 1000)); return true; }, new File(dir.getRoot(), "incoming")) { @Override long room() { return room; } };
    }

    private Importer.Result add(byte[] b) { return in.add(new ByteArrayInputStream(b), "x.mobi", ""); }

    private Epub open(byte[] b) throws Exception {
        Importer.Result r = add(b);
        assertEquals(Importer.OK, r.code);
        return new Epub(shelf.bookFile(r.id));
    }

    private static String words(Epub b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (Book.Item i : b.spine) s.append(Book.plain(b.text(i.path))).append(" | ");
        return Book.clean(s.toString());
    }

    /** The words right after the place a link or an entry of the contents list points at. */
    private static String at(Epub b, String path, String frag) throws Exception {
        String t = b.text(path), mark = "id=\"" + frag + "\"></span>";
        assertTrue(path + "#" + frag, t.contains(mark));
        return Book.plain(t.substring(t.indexOf(mark) + mark.length())).trim();
    }

    private static void links(Epub b, String... want) throws Exception {
        int n = 0;
        for (Book.Item i : b.spine) for (Matcher m = Pattern.compile("href=\"(part\\d+\\.html)#(fp\\d+)\"").matcher(b.text(i.path)); m.find(); n++) assertTrue(want[n], at(b, m.group(1), m.group(2)).startsWith(want[n]));
        assertEquals(want.length, n);
    }

    private void checkOld(Epub b) throws Exception {
        assertEquals("The Salt Road", b.title);
        assertEquals("Ines Calder, Tove Lind", b.author);
        assertEquals("en", b.lang);
        assertEquals("img/1.jpg", b.cover);
        assertArrayEquals(Kindles.JPG, b.read(b.cover, 1000));
        assertArrayEquals(Kindles.PNG, b.read("img/2.png", 1000));
        assertEquals("The caf\u00e9 \u2013 \u201cSalt\u201d na\u00efve & filepos=12 stays | One The ferry left at dawn. Go to two. | Two Nobody waved. | Contents One Two |", words(b));
        links(b, "Two Nobody", "One The ferry", "Two Nobody");
        assertEquals(2, b.toc.size());
        assertEquals("Two", b.toc.get(1).title);
        assertEquals("part3.html", b.toc.get(1).path);
        assertTrue(at(b, b.toc.get(0).path, b.toc.get(0).frag).startsWith("One The ferry"));
        String one = b.text("part2.html");
        assertTrue(one, one.contains("<p style=\"text-align:center\">The ferry"));
        assertTrue(one, one.contains("src=\"img/2.png\""));
        assertFalse("a picture that is not there", one.contains("recindex") || one.contains("src=\"\""));
        b.close();
    }

    @Test public void readsTheOlderKindInEveryPacking() throws Exception {
        for (int pack : new int[] { 1, 2, 17480 }) for (int flags = 0; flags < 4; flags++) {
            Kindles k = new Kindles();
            k.pack = pack; k.flags = flags;
            start();
            checkOld(open(k.old(OLD)));
            k.enc = Charset.forName("UTF-8");
            checkOld(open(k.old(OLD)));
        }
    }

    private void checkNew(Epub b) throws Exception {
        assertEquals("The Salt Road", b.title);
        assertEquals("One The caf\u00e9 ferry left at dawn. See two . | \u20ac Two Nobody waved. Part kindle:embed:0001 stays a word. |".replaceAll(" ", ""), words(b).replaceAll(" ", ""));
        links(b, "\u20ac Two");
        assertEquals(3, b.toc.size());
        assertEquals("Two \u2013 caf\u00e9 & tea", b.toc.get(1).title);
        assertTrue(at(b, b.toc.get(1).path, b.toc.get(1).frag).startsWith("Two"));
        assertEquals(1, b.toc.get(2).depth);
        assertTrue(at(b, b.toc.get(2).path, b.toc.get(2).frag).startsWith("Part"));
        assertTrue(b.text("part1.html").contains("src=\"img/2.png\""));
        assertTrue(b.text("part1.html").contains("href=\"flow/1.css\""));
        assertEquals(".q{font-style:italic}", b.text("flow/1.css"));
        assertEquals("img/1.jpg", b.cover);
        assertArrayEquals(Kindles.PNG, b.read("img/2.png", 1000));
        b.close();
    }

    @Test public void readsTheNewerKindInEveryPacking() throws Exception {
        for (int pack : new int[] { 1, 2, 17480 }) { Kindles k = new Kindles(); k.pack = pack; k.flags = 3; checkNew(open(k.newer())); }
    }

    @Test public void takesTheNewerHalfAndFallsBackToTheOlder() throws Exception {
        Kindles k = new Kindles();
        byte[] b = k.both(OLD);
        checkNew(open(b));
        int at = find(b, "FDST");
        b[at + 18] = 127;  // A flow that ends behind the text.
        checkOld(open(b));
    }

    private static int find(byte[] b, String s) { return new String(b, Charset.forName("ISO-8859-1")).indexOf(s); }

    @Test public void readsPlainText() throws Exception {
        Epub b = open(new Kindles().plain("First <line>\n\nFish & chips\r\n  caf\u00e9"));
        assertEquals("<p>First &lt;line></p>\n<p>Fish &amp; chips</p>\n<p>caf\u00e9</p>\n".replaceAll("\n", ""), b.text("part1.html").replaceAll("(?s).*<body>|</body>.*|\n", ""));
        assertEquals("Salt Road", b.title);
        b.close();
    }

    @Test public void cutsALongStretchButNoTable() throws Exception {
        StringBuilder s = new StringBuilder("<html><body>");
        for (int i = 0; i < 9000; i++) s.append("<p>Line ").append(i).append(" of it.</p>");
        s.append("<table>");
        for (int i = 0; i < 5000; i++) s.append("<tr><td><p>Cell ").append(i).append("</p></td></tr>");
        Kindles k = new Kindles(); k.pack = 1;
        Epub b = open(k.old(s.append("</table></body></html>").toString()));
        assertTrue(b.spine.size() > 3 && b.spine.size() < 8);
        String all = words(b);
        for (int i = 0; i < 9000; i += 97) assertTrue(all.contains("Line " + i + " of it."));
        for (Book.Item i : b.spine) { String t = b.text(i.path); assertEquals(t.contains("<table"), t.contains("</table")); }
        b.close();
    }

    @Test public void aBookWithoutFactsUsesTheHeader() throws Exception {
        Kindles k = new Kindles();
        k.facts = false; k.language = 7; k.title = "Stra\u00dfe & Meer\u0001";
        Epub b = open(k.old("<html><body><p>Ein Boot.</p></body></html>"));
        assertEquals("Stra\u00dfe & Meer", b.title);
        assertEquals("de", b.lang);
        b.close();
    }

    @Test public void theSameFileTwiceIsOneBookAndItsSizeIsTheSizeOnDisk() throws Exception {
        byte[] b = new Kindles().old(OLD);
        Importer.Result r = add(b);
        assertEquals(shelf.bookFile(r.id).length(), shelf.get(r.id).size);
        assertEquals(Importer.DUPLICATE, add(b).code);
        Kindles k = new Kindles(); k.title = " "; k.pictures.clear();
        assertEquals("Salt Road", shelf.get(add(k.old(OLD)).id).title);
    }

    // ---- files that are locked, damaged or made to do harm

    private void refused(String code, byte[] b) {
        Importer.Result r = add(b);
        assertEquals(code, r.code);
        assertEquals(0, new File(dir.getRoot(), "incoming").list().length);
        assertEquals(0, new File(dir.getRoot(), "books").list().length);
    }

    @Test public void refusesLockedBooks() throws Exception {
        for (int lock = 1; lock < 3; lock++) { Kindles k = new Kindles(); k.lock = lock; refused(Importer.LOCKED, k.old(OLD)); refused(Importer.LOCKED, k.newer()); refused(Importer.LOCKED, k.both(OLD)); }
        refused(Importer.LOCKED, new Kindles.Out().u32(0xea44524dL).u32(0x494f4eeeL).to(200).toByteArray());
    }

    @Test public void refusesWhatHasNoTextOfItsOwn() throws Exception {
        refused(Importer.NOT_EPUB, new Kindles().old("%MOP pages of a PDF"));
        refused(Importer.DAMAGED, new Kindles().old("<html><body> </body></html>"));
        refused(Importer.DAMAGED, Arrays.copyOf(new Kindles().old(OLD), 90));
    }

    @Test public void stopsWhenTheDiskIsFull() throws Exception {
        byte[] b = new Kindles().old(OLD);
        in = new Importer(shelf, (c, to) -> true, new File(dir.getRoot(), "incoming")) { int n; @Override long room() { return n++ == 0 ? room : 0; } };
        refused(Importer.NO_ROOM, b);
    }

    /** Phrases made of two phrases each, and the last one empty: four billion steps without one letter. */
    @Test(timeout = 10000) public void phrasesWithoutEndStop() throws Exception {
        Kindles k = new Kindles(); k.pack = 17480;
        byte[] b = k.old(OLD);
        int c = find(b, "CDIC");
        // Phrase i is at table entry i. Make 0 to 60 name the next one twice, and 61 empty. All have codes of 8 bits.
        for (int i = 0; i < 62; i++) {
            int at = 0x400 + 4 * i;
            b[c + 16 + 2 * i] = (byte) (at >> 8); b[c + 17 + 2 * i] = (byte) at;
            b[c + 16 + at] = (byte) (i == 61 ? 0x80 : 0); b[c + 17 + at] = (byte) (i == 61 ? 0 : 2);
            b[c + 18 + at] = b[c + 19 + at] = (byte) (254 - i);
        }
        Importer.Result r = add(b);
        assertEquals(Importer.DAMAGED, r.code);
    }

    @Test(timeout = 60000) public void everyCutOffFileIsRefusedOrRead() throws Exception {
        for (byte[] b : new byte[][] { new Kindles().old(OLD), new Kindles().newer(), new Kindles().both(OLD) })
            for (int n = 0; n < b.length; n += 1 + n / 60) sane(Arrays.copyOf(b, n));
    }

    @Test(timeout = 120000) public void everyDamagedFileIsRefusedOrRead() throws Exception {
        Random r = new Random(238);
        Kindles huff = new Kindles(), huff8 = new Kindles(); huff.pack = huff8.pack = 17480;
        byte[][] all = { new Kindles().old(OLD), new Kindles().newer(), new Kindles().both(OLD), huff.old(OLD), huff8.newer(), new Kindles().plain("One\nTwo") };
        int read = 0;
        for (int i = 0; i < 6000; i++) {
            byte[] b = all[i % all.length].clone();
            for (int k = 1 + r.nextInt(6); k > 0; k--) {
                int at = r.nextInt(b.length);
                int how = r.nextInt(3);
                if (how == 0) b[at] = (byte) r.nextInt(256);
                else if (how == 1) Arrays.fill(b, at, Math.min(b.length, at + 4), (byte) (r.nextBoolean() ? 0xff : 0));
                else b[at] ^= 1 << r.nextInt(8);
            }
            if (sane(b)) read++;
        }
        assertTrue("the changes were too rough to test anything: " + read, read > 500);
    }

    /** Converts without the importer, which would hide a surprise. Only the errors it knows may come out, and a result always opens. */
    private boolean sane(byte[] b) throws Exception {
        File f = Books.write(new File(dir.getRoot(), "f"), b);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try { if (!Mobi.is(f)) return false; Mobi.convert(f, out); } catch (java.io.IOException refused) { return false; }
        assertTrue(out.size() < 1 << 20);
        try (Epub e = new Epub(Books.write(new File(dir.getRoot(), "e"), out.toByteArray()))) { for (Book.Item i : e.spine) e.text(i.path); }
        return true;
    }

    // ---- found by review

    private static void set(byte[] b, int at, int v) { Kindles.set32(b, at, v); }
    private static int zero(byte[] b) { return (b[78] & 255) << 24 | (b[79] & 255) << 16 | (b[80] & 255) << 8 | b[81] & 255; }

    @Test public void aMissingChapterIsNotAWholeBook() throws Exception {
        byte[] b = new Kindles().newer();
        set(b, new String(b, "ISO-8859-1").lastIndexOf("INDX", find(b, "SKEL0000000000")) + 24, 1);
        refused(Importer.DAMAGED, b);
        b = new Kindles().both(OLD);
        set(b, new String(b, "ISO-8859-1").lastIndexOf("INDX", find(b, "SKEL0000000000")) + 24, 1);
        checkOld(open(b));
    }

    @Test public void aCutOffTextIsNotAWholeBook() throws Exception {
        Kindles k = new Kindles(); k.pack = 1;
        byte[] b = k.plain("First\nLast");
        refused(Importer.DAMAGED, Arrays.copyOf(b, b.length - 5));
    }

    @Test public void aSavedPlaceIsNotALock() throws Exception {
        byte[] b = new Kindles().plain("First\nLast");
        set(b, zero(b) + 12, 70000);
        assertEquals("First Last |", words(open(b)));
    }

    @Test public void plainTextMayTalkAboutMarkup() throws Exception {
        assertEquals("How to write <p> in HTML. |", words(open(new Kindles().plain("How to write <p> in HTML."))));
        String s = "In HTML, <body> starts the page. The <title> tag sets the label.";
        assertEquals(s + " |", words(open(new Kindles().plain(s))));
        assertEquals("Real page |", words(open(new Kindles().plain("\n<html><body><p>Real page</p></body></html>"))));
    }

    @Test public void aPictureHasOneAddressAndAQuotedSignEndsNoTag() throws Exception {
        Epub b = open(new Kindles().old("<html><body><!-- inches = \" --><img recindex=2><p>Go <a title=\"A > B\" filepos={two}>there</a>.<img src=\"old.png\" recindex=\"1\"></p><mbp:pagebreak/><p title='c > d'>[two]Two</p></body></html>"));
        String t = b.text("part1.html");
        assertTrue(t, t.contains("<img src=\"img/1.jpg\"") && !t.contains("old.png") && t.contains("<img src=\"img/2.png\""));
        links(b, "Two");
        b.close();
    }

    @Test public void contentsInCapitalsWithNamedLetters() throws Exception {
        Epub b = open(new Kindles().old("<HTML><HEAD><TITLE>The Trip</TITLE><GUIDE><REFERENCE TYPE=\"toc\" FILEPOS={toc}></GUIDE></HEAD><BODY><mbp:pagebreak/><P>[one]Start</P><mbp:pagebreak/><P>[toc]<A\nFILEPOS={one}>Na&iuml;ve</A></P></BODY></HTML>"));
        assertEquals(1, b.toc.size());
        assertEquals("Na\u00efve", b.toc.get(0).title);
        assertEquals("no empty first chapter", 2, b.spine.size());
        b.close();
    }

    /** Places to find in a long text without tags, and a contents page without ends. Both once took time that grows with the square. */
    @Test(timeout = 20000) public void manyPlacesInALongTextAreQuick() throws Exception {
        StringBuilder s = new StringBuilder("<html><head><guide><reference type=\"toc\" filepos=0000000100 /></guide></head><body>");
        for (int i = 0; i < 60000; i++) s.append("<a filepos=").append(String.format("%010d", 6000000 + i * 20)).append(">");
        for (int i = 0; i < 300000; i++) s.append("<a>");
        while (s.length() < 8000000) s.append("word and word again ");
        Kindles k = new Kindles(); k.pack = 1;
        add(k.old(s.append("</a></body></html>").toString()));
        s = new StringBuilder("<html><body>");
        for (int i = 0; i < 1000000; i++) s.append("<a b=\">");
        add(k.old(s.append("x</body></html>").toString()));
    }

    @Test public void anEpubKeepsItsOwnFileName() throws Exception {
        assertEquals("History", Importer.kindleName("History.mobi"));
        assertEquals("History.epub", Importer.kindleName("History.epub"));
    }

    @Test public void attributesThatAreThereAlreadyGiveWay() throws Exception {
        Epub b = open(new Kindles().old("<html><body><p style=\"font-style:italic\" align=\"center\">Go <a href=\"#old\" filepos={two}>there</a>.</p><mbp:pagebreak/><p>[two]Two</p></body></html>"));
        String t = b.text("part1.html");
        assertTrue(t, t.contains("<p style=\"text-align:center;font-style:italic\">") && !t.contains("#old"));
        links(b, "Two");
        b.close();
    }

    @Test public void anEmptyNameDoesNotEndTheContents() throws Exception {
        byte[] b = new Kindles().newer();
        // The first name becomes an empty one, and what it held becomes one name of the rest of its length.
        String s = new String(b, "ISO-8859-1");
        int at = s.lastIndexOf((char) (128 | Kindles.LABELS[0].getBytes("UTF-8").length) + new String(Kindles.LABELS[0].getBytes("UTF-8"), "ISO-8859-1"));
        assertTrue(at > 0);
        b[at + 1] = (byte) (128 | Kindles.LABELS[0].getBytes("UTF-8").length - 1);
        b[at] = (byte) 128;
        Epub e = open(b);
        assertEquals("Two \u2013 caf\u00e9 & tea", e.toc.get(0).title);
        assertEquals(2, e.toc.size());
        e.close();
    }

    /** A chapter that the table leaves out is noticed also when it starts with a lot of space. */
    @Test public void aMissingChapterBehindSpaceIsNoticed() throws Exception {
        Kindles k = new Kindles(); k.pack = 1;
        byte[] b = k.newer();
        String s = new String(b, "ISO-8859-1");
        int two = s.indexOf("<html", s.indexOf("<html") + 5), end = s.indexOf(".q{font-style");
        assertTrue(two > 0 && end > two);
        set(b, s.lastIndexOf("INDX", find(b, "SKEL0000000000")) + 24, 1);
        Arrays.fill(b, two, end - 1, (byte) ' ');
        b[end - 1] = 'x';
        refused(Importer.DAMAGED, b);
    }

    @Test public void aQuoteWithoutEndSwallowsNoText() throws Exception {
        Epub b = open(new Kindles().old("<html><body bgcolor=\"#ffffff><p>First words.</p><p class=\"x\">More words.</p></body></html>"));
        assertEquals("First words. More words. |", words(b));
        b.close();
    }

    @Test public void theContentsPageCanStartWithABreakAndHoldNames() throws Exception {
        Epub b = open(new Kindles().old("<html><head><guide><reference type=\"toc\" filepos={toc}></guide></head><body><p>[one]Start</p>[toc]<a id=\"toc\"></a><mbp:pagebreak/><p><a id=\"x\"/><a filepos={one}>First</a></p><p><a filepos={two}>Last</a></p><mbp:pagebreak/><p>[two]End <a filepos={one}>not an entry</a></p></body></html>"));
        assertEquals(2, b.toc.size());
        assertEquals("First", b.toc.get(0).title);
        assertEquals("Last", b.toc.get(1).title);
        b.close();
    }

    /** The answer for a tag without a value is kept, so the second one of each must come out like the first. */
    @Test public void aTagThatComesAgainIsTreatedTheSame() throws Exception {
        String line = "<P>One<br></br>two<BR/>three</P><mbp:nu>four</mbp:nu><body><i>five</i></body>";
        Epub b = open(new Kindles().old("<html><body>" + line + line + "</body></html>"));
        String want = "<P>One<br>\n</br>two<BR/>\nthree</P>\nfour<i>five</i>";
        assertEquals("<html><head><title></title></head><body>" + want + want + "</body></html>", b.text("part1.html"));
        b.close();
    }

    /** The tag is damaged, but it still becomes a link, so the place it points at needs its mark. */
    @Test public void aLinkWithoutItsSignStillHasATarget() throws Exception {
        Kindles k = new Kindles(); k.pack = 1;
        byte[] d = k.newer();
        String s = new String(d, "ISO-8859-1");
        int at = s.indexOf("href=\"kindle:pos");
        assertTrue(at > 0);
        d[at + 4] = ' ';
        Epub b = open(d);
        Matcher m = Pattern.compile("href \"(part\\d+\\.html)#(fp\\d+)\"").matcher(b.text("part1.html"));
        assertTrue(m.find());
        assertTrue(at(b, m.group(1), m.group(2)).startsWith("\u20ac Two"));
        b.close();
    }
}
