package io.github.abe238.reader;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class EpubTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();

    private Epub open(Books b) throws IOException { return new Epub(b.file(dir.newFile())); }
    private Epub open(byte[] b) throws IOException { return new Epub(Books.write(dir.newFile(), b)); }
    private static String repeat(String s, int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(s); return b.toString(); }

    private <T extends Throwable> void refuses(Class<T> type, byte[] b) throws IOException {
        try (Epub e = open(b)) { fail("opened: " + e.title); } catch (IOException x) { assertTrue(x.toString(), type.isInstance(x)); }
    }

    @Test public void readsTheParts() throws Exception {
        try (Epub e = open(new Books("The  Salt\n Road", "Ines Calder"))) {
            assertEquals("The Salt Road", e.title);
            assertEquals("Ines Calder", e.author);
            assertEquals("en", e.lang);
            assertEquals("OPS/cover.png", e.cover);
            assertEquals(2, e.spine.size());
            assertEquals("OPS/one.xhtml", e.spine.get(0).path);
            assertEquals(3, e.toc.size());
            assertEquals("x", e.toc.get(1).frag);
            assertEquals(1, e.toc.get(2).depth);
            assertTrue(e.text("ops/ONE.xhtml").contains("ferry"));
            assertFalse(e.has("OPS/none"));
        }
    }

    @Test public void cannotReachOutsideFiles() throws Exception {
        File secret = Books.write(dir.newFile("secret.txt"), "SECRET".getBytes());
        for (String doctype : new String[] {
                "<!DOCTYPE package [<!ENTITY x SYSTEM \"" + secret.toURI() + "\">]>",
                "<!doctype package [<!-- it's ]> here --><!ENTITY x SYSTEM \"" + secret.toURI() + "\">]>",
                "<!-- <!DOCTYPE a> --><!DOCTYPE package [<!ENTITY x SYSTEM \"" + secret.toURI() + "\">]>" })
            try (Epub e = open(new Books("", "").opf("Title &x; end", "Nobody", doctype))) { assertEquals("Title end", e.title); }
    }

    /** Taking out the inner one must not leave a whole one behind. */
    @Test public void aDoctypeInsideADoctypeIsRefused() throws Exception {
        File secret = Books.write(dir.newFile("inner.txt"), "SECRET".getBytes());
        String nested = "<!DOC<!DOCTYPE x>TYPE package [<!ENTITY x SYSTEM \"" + secret.toURI() + "\">]>";
        try (Epub e = open(new Books("", "").opf("Title &x; end", "Nobody", nested))) { fail("opened: " + e.title); }
        catch (AssertionError x) { throw x; }
        catch (Exception refused) { }
    }

    /** The text without markup is the same as with the expression that was here before, which was far too slow for a hostile chapter. */
    @Test(timeout = 20000) public void markupIsTakenOutInOnePass() {
        java.util.regex.Pattern old = java.util.regex.Pattern.compile("(?is)<(head|script|style|title)\\b[^>]*(?<!/)>.*?</\\1\\s*>|<!--.*?-->|<[^>]*>");
        String[] bits = { "<title>", "</title>", "</TITLE \n>", "<title/>", "<header>", "<head a='1'>", "</head>", "<style", ">", "/", "<", "</", "<!--", "-->", "--", "<p>", "a", " b ", "<script>", "</script", "</script>", "\n", "<!-->", "<title_>" };
        java.util.Random r = new java.util.Random(7);
        for (int n = 0; n < 200000; n++) {
            StringBuilder b = new StringBuilder();
            for (int k = r.nextInt(12); k >= 0; k--) b.append(bits[r.nextInt(bits.length)]);
            assertEquals(b.toString(), old.matcher(b).replaceAll(""), Book.bare(b.toString()));
        }
        for (String s : new String[] { "<title>", "<!--", "<", "</title", "<title></head>", "<title>x</title ", "<head><script><style>" }) Book.plain(repeat(s, 1000000));
    }

    @Test public void entitiesCannotGrow() throws Exception {
        String bomb = "<!DOCTYPE p [<!ENTITY a \"" + repeat("ha", 1000) + "\"><!ENTITY b \"" + repeat("&a;", 1000) + "\"><!ENTITY c \"" + repeat("&b;", 1000) + "\">]>";
        try (Epub e = open(new Books("", "").opf("Laugh &c;", "Nobody", bomb))) { assertEquals("Laugh", e.title); }
    }

    /** A contents list 5,000 deep must not end the app. */
    @Test public void deepContentsDoNotBreakTheBook() throws Exception {
        String deep = repeat("<li><a href=\"one.xhtml\">In</a><ol>", 5000) + repeat("</ol></li>", 5000);
        try (Epub e = open(new Books("A", "B").put("OPS/nav.xhtml", Books.nav(deep)))) {
            assertEquals(2, e.spine.size());
            assertTrue(e.toc.size() <= 5000);
        }
    }

    @Test public void doctypesGo() {
        assertEquals("<a/>", Epub.noDoctype("<!DOCTYPE a PUBLIC \"x>y\" 'z'><a/>"));
        assertEquals("<a><!-- b --></a>", Epub.noDoctype("<a><!-- b --></a>"));
        assertEquals("<a/>", Epub.noDoctype("<a/><!DOCTYPE never ends [ "));
        assertEquals(0, Epub.noDoctype(repeat("<!DOCTYPE", 200000)).length());  // At once, not in an hour.
    }

    @Test public void refusesWhatIsNoEpub() throws Exception {
        Books other = new Books("A", "B");
        other.files.remove("META-INF/container.xml");
        refuses(Epub.NotEpub.class, other.bytes());
        refuses(IOException.class, "plain words".getBytes());
        byte[] whole = new Books("A", "B").bytes();
        refuses(IOException.class, java.util.Arrays.copyOf(whole, whole.length / 2));
    }

    @Test public void refusesTwoFilesWithOneName() throws Exception {
        refuses(IOException.class, Books.rename(new Books("A", "B").put("OPS/twins.one", "1").put("OPS/twins.two", "2").bytes(), "OPS/twins.two", "OPS/twins.one"));
    }

    @Test public void refusesNamesThatLeaveTheBook() throws Exception {
        refuses(IOException.class, new Books("A", "B").put("../../evil.txt", "x").bytes());
        refuses(IOException.class, new Books("A", "B").put("OPS/..", "x").bytes());
        refuses(IOException.class, new Books("A", "B").put("/etc/evil", "x").bytes());
        try (Epub e = open(new Books("A", "B").put("OPS/wait...what.txt", "x"))) { assertTrue(e.has("OPS/wait...what.txt")); }
    }

    @Test public void refusesTooManyFiles() throws Exception {
        Books b = new Books("A", "B");
        for (int i = 0; i <= 20000; i++) b.files.put("x" + i, new byte[0]);
        refuses(Book.TooBig.class, b.bytes());
    }

    @Test public void refusesAHugePackageFile() throws Exception {
        refuses(Book.TooBig.class, new Books("A", "B").opf("A", "B", repeat(" ", (8 << 20) + 1)).bytes());
    }

    @Test public void countsWhatComesOut() throws Exception {
        Books b = new Books("A", "B");
        b.files.put("OPS/one.xhtml", new byte[(16 << 20) + 1]);
        try (Epub e = open(b)) {
            try { e.text("OPS/one.xhtml"); fail("read it all"); } catch (Book.TooBig ok) { }
            assertEquals(13, e.read("OPS/two.xhtml", 100000).length - "<html><body><p></p></body></html>".length());
        }
    }

    @Test public void knowsLockedBooks() throws Exception {
        String head = "<encryption xmlns:enc=\"http://www.w3.org/2001/04/xmlenc#\"><enc:EncryptedData><enc:EncryptionMethod Algorithm=", tail = "/></enc:EncryptedData></encryption>";
        refuses(Book.Protected.class, new Books("A", "B").put("META-INF/encryption.xml", head + "\"http://www.w3.org/2001/04/xmlenc#aes128-cbc\"" + tail).bytes());
        refuses(Book.Protected.class, new Books("A", "B").put("META-INF/encryption.xml", head + "'http://www.w3.org/2001/04/xmlenc#aes128-cbc'" + tail).bytes());
        refuses(Book.Protected.class, new Books("A", "B").put("META-INF/rights.xml", "<r/>").bytes());
        open(new Books("A", "B").put("META-INF/encryption.xml", head + "\"http://www.idpf.org/2008/embedding\"" + tail)).close();
    }

    @Test public void tagsInsideTagsDoNotStopTheApp() throws Exception {
        refuses(IOException.class, new Books("A", "B").opf("A", "B", "").put("META-INF/container.xml", repeat("<a>", 100000) + repeat("</a>", 100000)).bytes());
        // A bad contents list is left out, and the book still opens.
        try (Epub e = open(new Books("A", "B").put("OPS/nav.xhtml", Books.nav(repeat("<li>", 100000) + repeat("</li>", 100000))))) { assertEquals(2, e.spine.size()); assertTrue(e.toc.isEmpty()); }
    }

    @Test public void aMissingChapterKeepsItsPlace() throws Exception {
        for (String gone : new String[] { "one", "two" }) {
            Books b = new Books("A", "B");
            b.files.remove("OPS/" + gone + ".xhtml");
            try (Epub e = open(b)) {
                assertEquals(2, e.spine.size());
                Book.Item i = e.spine.get(gone.equals("one") ? 0 : 1);
                assertEquals("OPS/" + gone + ".xhtml", i.path);
                assertEquals(1, i.size);
                try { e.text(i.path); fail(); } catch (java.io.IOException expected) { }
            }
        }
        Books none = new Books("A", "B");
        none.files.remove("OPS/one.xhtml");
        none.files.remove("OPS/two.xhtml");
        refuses(java.io.IOException.class, none.bytes());
    }

    @Test public void deepContentsDoNotStopABook() throws Exception {
        String in = "<li><a href=\"one.xhtml\">x</a><ol>", out = "</ol></li>";
        try (Epub e = open(new Books("A", "B").put("OPS/nav.xhtml", Books.nav(repeat(in, 5000) + repeat(out, 5000))))) { assertEquals(2, e.spine.size()); }
    }

    @Test public void cutsLongLists() throws Exception {
        try (Epub e = open(new Books(repeat("long ", 1000), "B").put("OPS/nav.xhtml", Books.nav(repeat("<li><a href=\"one.xhtml\">x</a></li>", 5000))))) {
            assertEquals(2000, e.toc.size());
            assertEquals(300, e.title.length());
        }
    }

    @Test public void linksStayInside() {
        assertEquals("etc/x y.png", Book.resolve("OPS/text/a.xhtml", "../../../../etc/x%20y.png#z"));
        assertEquals("OPS/b+c.png", Book.resolve("OPS/a.xhtml", "b+c.png"));
    }
}
