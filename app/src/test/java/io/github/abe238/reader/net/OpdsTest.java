package io.github.abe238.reader.net;

import static org.junit.Assert.*;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class OpdsTest {
    static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<feed xmlns=\"http://www.w3.org/2005/Atom\">";

    private static Feed read(byte[] d) throws Failure {
        return Opds.feed(new Fetcher.Page(d, Address.typed("https://example.com/opds/new?offset=30", Address.RULES)), Address.RULES);
    }

    private static Feed read(String s) throws Failure { return read(s.getBytes(StandardCharsets.UTF_8)); }

    private static void refused(String name, byte[] d) {
        try {
            read(d);
            fail("accepted " + name);
        } catch (Failure f) {
            assertEquals("not_a_catalog", f.code);
        }
    }

    private static void refused(String s) { refused(s.substring(0, Math.min(80, s.length())), s.getBytes(StandardCharsets.UTF_8)); }

    @Test public void homeServerFeed() throws Exception {
        Feed f = read(HEAD + "<id>urn:x</id><title>Example Shelf</title>"
            + "<link rel=\"self\" href=\"/opds?\" type=\"application/atom+xml;profile=opds-catalog;type=feed;kind=navigation\"/>"
            + "<link rel=\"next\" href=\"/opds/new?offset=60\" type=\"application/atom+xml;profile=opds-catalog\"/>"
            + "<link rel=\"search\" href=\"/opds/osd\" type=\"application/opensearchdescription+xml\"/>"
            + "<link type=\"application/atom+xml\" rel=\"search\" title=\"Search\" href=\"/opds/search/{searchTerms}\"/>"
            + "<author><name>The Server</name></author>"
            + "<entry><title>By  letter\n</title><link href=\"/opds/books\" type=\"application/atom+xml;profile=opds-catalog\"/><id>/opds/books</id>"
            + "<content type=\"text\">Books sorted by letter</content></entry>"
            + "<entry><title>The Paper Lighthouse</title><id>urn:uuid:1</id><author><name>Ada Example</name></author><author><uri>x</uri></author>"
            + "<author><name>Ben Sample</name></author><content type=\"xhtml\"><div xmlns=\"http://www.w3.org/1999/xhtml\"><title>no</title>long text</div></content>"
            + "<link type=\"image/jpeg\" href=\"/opds/cover/1\" rel=\"http://opds-spec.org/image\"/>"
            + "<link rel=\"http://opds-spec.org/acquisition\" href=\"/opds/download/1/epub/\" length=\"2048\" mtime=\"2020-01-01T00:00:00+00:00\" type=\"application/epub+zip\"/>"
            + "<link rel=\"http://opds-spec.org/acquisition\" href=\"/opds/download/1/pdf/\" length=\"9\" type=\"application/pdf\"/></entry></feed>");
        assertEquals("Example Shelf", f.title);
        assertEquals("https://example.com/opds/new?offset=60", f.next.toString());
        assertEquals("/opds/search/{searchTerms}", f.search.template);
        Feed.Entry nav = f.entries.get(0), book = f.entries.get(1);
        assertEquals("By letter", nav.title);
        assertEquals("https://example.com/opds/books", nav.to.toString());
        assertEquals("Books sorted by letter", nav.note);
        assertFalse(nav.book);
        assertTrue(book.book);
        assertNull(book.to);
        assertEquals("The Paper Lighthouse", book.title);
        assertEquals("Ada Example, Ben Sample", book.author);
        assertEquals("", book.note);
        assertEquals(1, book.files.size());
        assertEquals("EPUB", book.files.get(0).label);
        assertEquals(2048, book.files.get(0).size);
        assertEquals("https://example.com/opds/download/1/epub/", book.files.get(0).at.toString());
    }

    private static String entry(String links) { return HEAD + "<entry><title>T</title><id>1</id>" + links + "</entry></feed>"; }

    private static String link(String rel, String type) { return "<link rel=\"" + rel + "\" type=\"" + type + "\" href=\"/x\"/>"; }

    @Test public void kindsOfEntries() throws Exception {
        String a = "http://opds-spec.org/acquisition";
        assertEquals("PDF only", read(entry(link(a, "application/pdf"))).entries.get(0).note);
        assertEquals("PDF, Kindle only", read(entry(link(a, "application/pdf") + link(a, "application/x-mobipocket-ebook"))).entries.get(0).note);
        assertTrue(read(entry(link(a + "/open-access", "application/epub+zip; charset=x"))).entries.get(0).book);
        for (String kind : new String[] { "/buy", "/borrow", "/subscribe", "/sample", "/preview", "/indirect" }) {
            Feed.Entry e = read(entry(link(a + kind, "application/epub+zip"))).entries.get(0);
            assertFalse(kind, e.book);
            assertEquals("No EPUB", e.note);
        }
        assertFalse(read(entry(link(a, "application/vnd.adobe.adept+xml"))).entries.get(0).book);
        assertFalse(read(entry(link(a, "application/atom+xml;type=entry;profile=opds-catalog"))).entries.get(0).book);
        for (String rel : new String[] { "subsection", "start", "http://opds-spec.org/sort/new", "http://opds-spec.org/featured" })
            assertNotNull(rel, read(entry(link(rel, "application/atom+xml"))).entries.get(0).to);
        for (String rel : new String[] { "self", "related", "alternate", "up" })
            assertNull(rel, read(entry(link(rel, "application/atom+xml"))).entries.get(0).to);
        assertNull(read(entry("<link href=\"/x\" type=\"text/html\"/>")).entries.get(0).to);
        // A list on a plain http site is left out; a book there is shown without a download.
        assertEquals(0, read(entry("<link href=\"http://example.com/x\" type=\"application/atom+xml\"/>")).entries.size());
        assertEquals("On another site", read(entry("<link rel=\"" + a + "\" href=\"http://example.com/x\" type=\"application/epub+zip\"/>")).entries.get(0).note);
        assertEquals("Untitled", read(HEAD + "<entry/></feed>").entries.get(0).title);
    }

    @Test public void xmlBase() throws Exception {
        Feed f = read("<feed xmlns='http://www.w3.org/2005/Atom' xml:base='/a/b/'><link rel='next' href='n'/>"
            + "<entry xml:base='c/'><link href='x' type='application/atom+xml'/></entry><entry><link href='y' type='application/atom+xml'/></entry></feed>");
        assertEquals("https://example.com/a/b/n", f.next.toString());
        assertEquals("https://example.com/a/b/c/x", f.entries.get(0).to.toString());
        assertEquals("https://example.com/a/b/y", f.entries.get(1).to.toString());
    }

    @Test public void encodings() throws Exception {
        String body = "<feed xmlns=\"http://www.w3.org/2005/Atom\"><title>Caf\u00e9</title></feed>";
        assertEquals("Caf\u00e9", read(body).title);
        assertEquals("Caf\u00e9", read("\ufeff" + body).title);
        assertEquals("Caf\u00e9", read(("<?xml version='1.0' encoding='iso-8859-1'?>" + body).getBytes("ISO-8859-1")).title);
        assertEquals("Caf\u00e9", read(("<?xml version='1.0' encoding='windows-1252'?>" + body).getBytes("windows-1252")).title);
        assertEquals("Caf\u00e9", read(("\ufeff" + body).getBytes("UTF-16LE")).title);
        assertEquals("Caf\u00e9", read(("\ufeff<?xml version='1.0' encoding='UTF-16'?>" + body).getBytes("UTF-16BE")).title);
        assertEquals("Caf\u00e9", read(body.getBytes("UTF-16LE")).title);
        refused("unknown encoding", ("<?xml version='1.0' encoding='x-none'?>" + body).getBytes("UTF-8"));
    }

    @Test public void doctypeIsRefusedInEveryEncoding() throws Exception {
        String evil = "<!DOCTYPE feed [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&a;&a;&a;&a;\"><!ENTITY x SYSTEM \"file:///etc/hosts\">]>"
            + "<feed xmlns=\"http://www.w3.org/2005/Atom\"><title>&b;&x;</title></feed>";
        for (String name : new String[] { "UTF-8", "UTF-16LE", "UTF-16BE", "ISO-8859-1", "windows-1252", "UTF-32LE", "UTF-32BE", "IBM037" }) {
            Charset c = Charset.forName(name);
            refused(name, ("<?xml version=\"1.0\" encoding=\"" + name + "\"?>" + evil).getBytes(c));
            refused(name + " mark", ("\ufeff" + evil).getBytes(c));
            refused(name + " bare", evil.getBytes(c));
        }
        refused("utf-7", "<?xml version=\"1.0\" encoding=\"UTF-7\"?>+ADw-+ACE-DOCTYPE feed+AD4-<feed/>".getBytes("US-ASCII"));
        refused("<!-- a --><?b c?>\n<!-- <feed> -->" + evil);
        refused("<!---->" + evil);
        refused("<!--->" + evil);
        refused(HEAD + "<!DOCTYPE feed></feed>");
        refused(HEAD + "<title>&b;</title></feed>");
        assertEquals("ok", read("<!-- <!DOCTYPE x> --><?a b?><feed xmlns='http://www.w3.org/2005/Atom'><title>ok</title></feed>").title);
        // Text about a DOCTYPE is only text.
        assertEquals("<!DOCTYPE html>", read(HEAD + "<title><![CDATA[<!DOCTYPE html>]]></title></feed>").title);
    }

    @Test public void notFeeds() {
        refused("");
        refused("hello");
        refused("{\"metadata\":{}}");
        refused("<!DOCTYPE html><html><body>Sign in</body></html>");
        refused("<html><body>Sign in</body></html>");
        refused("<rss><channel/></rss>");
        refused("<feed xmlns='urn:other'/>");
        refused(HEAD + "<entry>");
        refused(HEAD + "<entry></feed>");
    }

    private static String times(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(s);
        return b.toString();
    }

    @Test public void limits() throws Exception {
        refused(HEAD + times("<a>", 64) + times("</a>", 64) + "</feed>");
        assertNotNull(read(HEAD + times("<a>", 63) + times("</a>", 63) + "</feed>"));
        refused(times("<a>", 1000000));
        Feed f = read(HEAD + times("<entry><title>x</title><link href='/x' type='application/atom+xml'/></entry>", 2500) + "<link rel='next' href='/n'/></feed>");
        assertEquals(2000, f.entries.size());
        assertNotNull(f.next);
        f = read(HEAD + "<title>" + times("word ", 100000) + "</title><entry><title>" + times("\ud83d\ude00", 5000) + "</title><id>" + times("i", 9000) + "</id>"
            + times("<author><name>" + times("n", 3000) + "</name></author>", 50) + "<content>" + times("c", 9000) + "</content>"
            + "<link type='application/atom+xml' href='/" + times("h", 9000) + "'/><link type='application/atom+xml' href='/ok'/></entry></feed>");
        assertTrue(f.title.length() <= 4096);
        // The first list link decides, and it is too long to use.
        assertEquals(0, f.entries.size());
    }

    @Test public void longTextIsCut() throws Exception {
        Feed.Entry e = read(HEAD + "<entry><title>" + times("\ud83d\ude00", 5000) + "</title><id>" + times("i", 9000) + "</id>"
            + times("<author><name>" + times("n", 3000) + "</name></author>", 50) + "<content>" + times("c", 9000) + "</content>"
            + "<link type='application/atom+xml' href='/ok'/></entry></feed>").entries.get(0);
        assertEquals(300, e.title.length());
        assertEquals(4096, e.id.length());
        assertEquals(300, e.author.length());
        assertEquals(300, e.note.length());
    }

    @Test public void searchTemplates() throws Exception {
        assertEquals("/s/a%20b%26c", Opds.fill("/s/{searchTerms}", "a b&c"));
        assertEquals("/s?q=x", Opds.fill("/s?page={startPage?}&q={searchTerms}&n={count?}&a={atom:author?}", "x"));
        assertEquals("/s?q=x&p=1&e=UTF-8", Opds.fill("/s?q={searchTerms}&p={startPage}&e={inputEncoding}", "x"));
        assertEquals("/s/x/", Opds.fill("/s/{searchTerms}/{startPage?}", "x"));
        assertNull(Opds.fill("/s?q={searchTerms}&k={key}", "x"));
        assertNull(Opds.fill("/s", "x"));
        // Words that look like a template stay words.
        assertEquals("/s?q=%7BstartPage%7D%7BsearchTerms%7D", Opds.fill("/s?q={searchTerms}", "{startPage}{searchTerms}"));
    }

    @Test public void searchDescriptions() throws Exception {
        String open = "<OpenSearchDescription xmlns=\"http://a9.com/-/spec/opensearch/1.1/\"><ShortName>S</ShortName>";
        String html = "<Url type=\"text/html\" template=\"/search?q={searchTerms}\"/>", atom = "<Url type=\"application/atom+xml;profile=opds-catalog\" template=\"/opds/search?q={searchTerms}\"/>";
        assertEquals("/opds/search?q={searchTerms}", Opds.template((open + html + atom + "</OpenSearchDescription>").getBytes("UTF-8")));
        assertNull(Opds.template((open + html + "</OpenSearchDescription>").getBytes("UTF-8")));
        for (String bad : new String[] { "<html/>", open, "", "<!DOCTYPE x><OpenSearchDescription/>" }) {
            try {
                Opds.template(bad.getBytes("UTF-8"));
                fail(bad);
            } catch (Failure f) {
                assertEquals("not_a_catalog", f.code);
            }
        }
    }
}
