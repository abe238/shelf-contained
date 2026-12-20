package io.github.abe238.reader.net;

import java.io.StringReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.SAXParserFactory;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/** Reads OPDS 1.2 (Atom) feeds and OpenSearch descriptions. */
final class Opds {
    static final String ATOM = "application/atom+xml", EPUB = "application/epub+zip";
    static final int MAX_DEPTH = 64, MAX_ENTRIES = 2000, MAX_TEXT = 4096, MAX_NAME = 300, MAX_NOTE = 300;  // A favorite keeps a title and an author of 300, like a book on the shelf.
    static final String ELSEWHERE = "On another site";
    private static final int MAX_LINKS = 200;
    private static final String ATOM_SPACE = "http://www.w3.org/2005/Atom", ACQUIRE = "http://opds-spec.org/acquisition";
    private static final String XML_SPACE = "http://www.w3.org/XML/1998/namespace";

    private Opds() {}

    static Feed feed(Fetcher.Page page, Address.Rules rules) throws Failure {
        FeedReader r = new FeedReader(page.at, rules);
        parse(page.data, r);
        return r.feed;
    }

    /** The first Atom template of an OpenSearch description, or null. */
    static String template(byte[] description) throws Failure {
        final String[] found = new String[1];
        parse(description, new Limits() {
            @Override void open(String space, String name, Attributes a, int depth) throws SAXException {
                if (depth == 1 && !name.equals("OpenSearchDescription")) throw new SAXException("not a description");
                String t = a.getValue("template");
                if (depth == 2 && name.equals("Url") && found[0] == null && type(a.getValue("type")).equals(ATOM) && t != null && t.length() <= 4000 && t.contains("{searchTerms}"))
                    found[0] = t;
            }
        });
        return found[0];
    }

    /** The template with the words filled in, or null when it needs something this app does not know. */
    static String fill(String template, String words) {
        String t = template.replaceAll("[^?&\\{\\}]+=\\{[A-Za-z:]+\\?\\}(&|$)", "").replaceAll("\\{[A-Za-z:]+\\?\\}", "").replaceAll("[?&]+$", "");
        t = t.replace("{startPage}", "1").replace("{startIndex}", "1").replace("{count}", "50").replace("{language}", "*")
            .replace("{inputEncoding}", "UTF-8").replace("{outputEncoding}", "UTF-8");
        if (!t.contains("{searchTerms}") || t.replace("{searchTerms}", "").indexOf('{') >= 0) return null;
        return t.replace("{searchTerms}", Address.encode(words));
    }

    static String type(String s) {
        if (s == null) return "";
        int semi = s.indexOf(';');
        return (semi < 0 ? s : s.substring(0, semi)).trim().toLowerCase(Locale.ROOT);
    }

    /** One line of text without control characters. */
    static String line(String s, int max) {
        String t = s.replaceAll("[\\s\\p{Cntrl}\\u00a0\\u2028\\u2029]+", " ").trim();
        if (t.length() <= max) return t;
        if (Character.isHighSurrogate(t.charAt(max - 1))) max--;
        return t.substring(0, max);
    }

    private static void parse(byte[] data, Limits handler) throws Failure {
        String text = decode(data);
        if (text == null || !plainStart(text)) throw new Failure("not_a_catalog");
        try {
            SAXParserFactory f = SAXParserFactory.newInstance();
            f.setNamespaceAware(true);
            XMLReader r = f.newSAXParser().getXMLReader();
            r.setContentHandler(handler);
            r.setErrorHandler(handler);
            r.setEntityResolver(handler);
            r.parse(new InputSource(new StringReader(text)));
        } catch (Exception e) {
            throw new Failure("not_a_catalog");
        }
    }

    /**
     * The bytes are turned into text here, once, so the DOCTYPE check and the parser always see the same characters.
     * Null for an encoding that feeds do not use.
     */
    private static String decode(byte[] d) {
        int a = d.length > 0 ? d[0] & 0xff : -1, b = d.length > 1 ? d[1] & 0xff : -1, c = d.length > 2 ? d[2] & 0xff : -1;
        if (a == 0xef && b == 0xbb && c == 0xbf) return new String(d, 3, d.length - 3, StandardCharsets.UTF_8);
        if (a == 0xfe && b == 0xff) return new String(d, 2, d.length - 2, StandardCharsets.UTF_16BE);
        if (a == 0xff && b == 0xfe) return new String(d, 2, d.length - 2, StandardCharsets.UTF_16LE);
        if (a == 0 && b == '<') return new String(d, StandardCharsets.UTF_16BE);
        if (a == '<' && b == 0) return new String(d, StandardCharsets.UTF_16LE);
        String head = new String(d, 0, Math.min(d.length, 200), StandardCharsets.ISO_8859_1);
        Matcher m = Pattern.compile("^\\s*<\\?xml[^>]*\\sencoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']").matcher(head);
        String name = m.find() ? m.group(1).toUpperCase(Locale.ROOT) : "UTF-8";
        if (!name.matches("UTF-?8|US-ASCII|ISO-8859-[0-9]{1,2}|WINDOWS-125[0-9]")) return null;
        try {
            return new String(d, Charset.forName(name));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** A DOCTYPE can only stand before the first element. Only comments and processing instructions may. */
    private static boolean plainStart(String s) {
        int i = 0;
        while (true) {
            while (i < s.length() && s.charAt(i) <= ' ') i++;
            String end = s.startsWith("<?", i) ? "?>" : s.startsWith("<!--", i) ? "-->" : null;
            if (end == null) return s.startsWith("<", i) && !s.startsWith("<!", i);
            i = s.indexOf(end, i + (end.length() == 3 ? 4 : 2));
            if (i < 0) return false;
            i += end.length();
        }
    }

    /** Counts depth and refuses anything outside the document. */
    private abstract static class Limits extends DefaultHandler {
        private int depth;

        abstract void open(String space, String name, Attributes a, int depth) throws SAXException;

        void close(int depth) {}

        @Override public final void startElement(String space, String local, String full, Attributes a) throws SAXException {
            if (++depth > MAX_DEPTH) throw new SAXException("too deep");
            open(space == null ? "" : space, local == null || local.isEmpty() ? full : local, a, depth);
        }

        @Override public final void endElement(String space, String local, String full) { close(depth--); }

        @Override public InputSource resolveEntity(String name, String address) { return new InputSource(new StringReader("")); }

        @Override public void fatalError(org.xml.sax.SAXParseException e) throws SAXException { throw e; }
    }

    private static final class Link {
        String rel, type, title;
        Address at;
        long size;
    }

    private static final class FeedReader extends Limits {
        final Feed feed = new Feed();
        private final Address page;
        private final Address.Rules rules;
        /** The xml:base in force at each open element. */
        private final Deque<Address> bases = new ArrayDeque<>();
        private Feed.Entry entry;
        private final List<Link> links = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private String field;
        private int fieldDepth, entryDepth, authorDepth;
        private boolean plain, skipping;

        FeedReader(Address page, Address.Rules rules) {
            this.page = page;
            this.rules = rules;
        }

        @Override void open(String space, String name, Attributes a, int depth) throws SAXException {
            boolean atom = space.equals(ATOM_SPACE) || space.isEmpty();
            if (depth == 1 && !(atom && name.equals("feed"))) throw new SAXException("not a feed");
            Address base = bases.isEmpty() ? page : bases.peek();
            String own = a.getValue(XML_SPACE, "base");
            if (own == null) own = a.getValue("xml:base");
            Address moved = own == null ? null : base.link(own, rules);
            bases.push(moved == null ? base : moved);
            if (!atom || field != null) return;
            if (depth == 2 && name.equals("entry")) {
                skipping = feed.entries.size() >= MAX_ENTRIES;
                entry = new Feed.Entry();
                entryDepth = depth;
                links.clear();
                return;
            }
            boolean top = entry == null && depth == 2, child = entry != null && depth == entryDepth + 1;
            if (!top && !child) {
                if (authorDepth > 0 && depth == authorDepth + 1 && name.equals("name")) start("author", depth);
                return;
            }
            if (name.equals("link")) link(a, bases.peek(), child);
            else if (name.equals("title")) start("title", depth);
            else if (child && name.equals("id")) start("id", depth);
            else if (child && name.equals("author")) authorDepth = depth;
            else if (child && name.equals("content")) {
                start("note", depth);
                String t = type(a.getValue("type"));
                plain = t.isEmpty() || t.equals("text");
            }
        }

        private void start(String what, int depth) {
            field = what;
            fieldDepth = depth;
            text.setLength(0);
        }

        @Override public void characters(char[] c, int from, int n) {
            if (field != null) text.append(c, from, Math.min(n, MAX_TEXT - text.length()));
        }

        @Override void close(int depth) {
            bases.pop();
            if (field != null && depth == fieldDepth) {
                keep(field, line(text.toString(), MAX_TEXT));
                field = null;
            }
            if (depth == authorDepth) authorDepth = 0;
            if (entry != null && depth == entryDepth) {
                if (!skipping) finish();
                entry = null;
            }
        }

        private void keep(String what, String value) {
            if (entry == null) feed.title = value;
            else if (what.equals("title")) entry.title = line(value, MAX_NAME);
            else if (what.equals("id")) entry.id = value;
            else if (what.equals("note")) entry.note = plain ? line(value, MAX_NOTE) : "";
            else if (!value.isEmpty()) entry.author = line(entry.author.isEmpty() ? value : entry.author + ", " + value, MAX_NAME);
        }

        private void link(Attributes a, Address base, boolean child) {
            String rel = a.getValue("rel"), href = a.getValue("href"), type = type(a.getValue("type"));
            rel = rel == null ? "" : rel.trim();
            if (href == null) return;
            if (child) {
                if (links.size() >= MAX_LINKS) return;
                Link l = new Link();
                l.rel = rel;
                l.type = type;
                l.title = a.getValue("title") == null ? "" : line(a.getValue("title"), 80);
                String size = a.getValue("length");
                l.size = size != null && size.matches("[0-9]{1,15}") ? Long.parseLong(size) : 0;
                l.at = base.link(href, rules);
                links.add(l);
            } else if (rel.equals("next")) {
                if (type.isEmpty() || type.equals(ATOM)) feed.next = base.link(href, rules);
            } else if (rel.equals("search")) {
                boolean template = type.equals(ATOM) && href.length() <= MAX_TEXT && fill(href, "x") != null;
                Feed.Search s = new Feed.Search();
                s.base = base;
                if (template) s.template = href;
                else if (type.equals("application/opensearchdescription+xml")) s.description = base.link(href, rules);
                if (s.template != null || s.description != null && (feed.search == null || feed.search.template == null)) feed.search = s;
            }
        }

        private void finish() {
            List<String> others = new ArrayList<>();
            boolean files = false, lead = false;
            for (Link l : links) {
                if (l.rel.equals(ACQUIRE) || l.rel.equals(ACQUIRE + "/open-access")) {
                    if (l.type.equals(EPUB)) {
                        files = true;
                        Feed.File f = new Feed.File();
                        f.label = l.title.isEmpty() ? "EPUB" : l.title;
                        f.size = l.size;
                        f.at = l.at;
                        if (l.at != null) entry.files.add(f);
                    } else {
                        String name = format(l.type);
                        if (!others.contains(name)) others.add(name);
                    }
                } else if (!lead && l.type.equals(ATOM) && leads(l.rel)) {
                    lead = true;
                    entry.to = l.at;
                }
            }
            entry.book = !entry.files.isEmpty();
            if (entry.book || files || !others.isEmpty()) entry.to = null;
            if (!entry.book && entry.to == null) {
                // A list this app may not open is left out.
                if (lead && !files && others.isEmpty()) return;
                if (files) entry.note = ELSEWHERE;
                else if (others.isEmpty() || others.contains("")) entry.note = "No EPUB";
                else {
                    StringBuilder b = new StringBuilder();
                    for (String o : others) b.append(b.length() == 0 ? "" : ", ").append(o);
                    entry.note = b.append(" only").toString();
                }
            } else if (entry.book) entry.note = "";
            if (entry.title.isEmpty()) entry.title = "Untitled";
            feed.entries.add(entry);
        }

        /** Links that open another list. The rest of the Atom links are about the entry itself. */
        private static boolean leads(String rel) {
            return rel.isEmpty() || rel.equals("subsection") || rel.equals("start") || rel.equals("collection")
                || rel.startsWith("http://opds-spec.org/") && !rel.startsWith(ACQUIRE) && !rel.startsWith("http://opds-spec.org/image");
        }

        private static String format(String type) {
            if (type.equals("application/pdf")) return "PDF";
            if (type.contains("mobipocket") || type.contains("amazon")) return "Kindle";
            if (type.contains("comicbook") || type.contains("cbz") || type.contains("cbr")) return "Comic";
            if (type.startsWith("audio/")) return "Audio";
            if (type.startsWith("text/")) return "Text";
            return "";
        }
    }
}
