package io.github.abe238.reader;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/** Reads an EPUB's structure. Plain Java with no Android classes, so it can be tested on a computer. */
final class Epub extends Book {
    private static final int MAX_ENTRIES = 20000, MAX_CONTENTS = 2000, MAX_LABEL = 300;
    private static final long MAX_TOTAL = 1L << 30;

    /** A file that is not an EPUB at all, in contrast to one that is broken. */
    static final class NotEpub extends IOException {
        NotEpub(String why) { super("not an epub: " + why); }
    }

    private final ZipFile zip;
    private final Map<String, ZipEntry> exact = new HashMap<>(), lower = new HashMap<>();

    Epub(File f) throws IOException {
        zip = new ZipFile(f);
        boolean ok = false;
        try {
            index();
            if (!has("META-INF/container.xml")) throw new NotEpub("no container");
            checkProtection();
            parse();
            ok = true;
        } catch (IOException e) {
            throw e;
        } catch (Exception | StackOverflowError e) {  // Tags inside tags a hundred thousand deep run the parser out of stack.
            throw new IOException("bad epub: " + e, e);
        } finally {
            if (!ok) zip.close();
        }
    }

    private void index() throws IOException {
        long total = 0;
        for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements();) {
            ZipEntry z = e.nextElement();
            String name = z.getName();
            if (name.startsWith("/") || ("/" + name + "/").contains("/../")) throw new IOException("unsafe name");
            if (exact.put(name, z) != null) throw new IOException("two files with one name");
            if (exact.size() > MAX_ENTRIES) throw new TooBig("files");
            total += Math.max(0, Math.min(MAX_TOTAL, z.getSize()));
            if (total > MAX_TOTAL) throw new TooBig("contents");
            String low = name.toLowerCase(java.util.Locale.ROOT);
            if (!lower.containsKey(low)) lower.put(low, z);
        }
    }

    private ZipEntry entry(String path) {
        ZipEntry e = exact.get(path);
        return e != null ? e : lower.get(path.toLowerCase(java.util.Locale.ROOT));
    }

    @Override boolean has(String path) { return entry(path) != null; }

    @Override InputStream open(String path) throws IOException {
        ZipEntry e = entry(path);
        if (e == null) throw new IOException("missing " + path);
        return zip.getInputStream(e);
    }

    /** Parses without DOCTYPE or named entities, so a book cannot pull in outside files. */
    private Document xml(String path) throws Exception {
        String s = noDoctype(text(path, MAX_XML));
        if (!noDoctype(s).equals(s)) throw new IOException("a DOCTYPE inside another one");  // The outer halves became a new one.
        s = s.trim().replaceFirst("(?s)^<\\?xml.*?\\?>", "");
        s = s.replaceAll("&(?!(amp|lt|gt|quot|apos|#[0-9]+|#x[0-9a-fA-F]+);)[A-Za-z0-9]+;", " ");
        s = s.replaceAll("&(?!(amp|lt|gt|quot|apos|#[0-9]+|#x[0-9a-fA-F]+);)", "&amp;");
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setExpandEntityReferences(false);
        DocumentBuilder b = f.newDocumentBuilder();
        b.setEntityResolver((name, address) -> new InputSource(new StringReader("")));  // Nothing outside the book is ever read.
        return b.parse(new ByteArrayInputStream(s.trim().getBytes("UTF-8")));
    }

    /** Removes every DOCTYPE, also a second one or one hidden behind a comment. Without one no entity can be declared. */
    static String noDoctype(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int from = 0;
        for (int i = s.indexOf("<!"); i >= 0; i = s.indexOf("<!", Math.max(i + 2, from))) {
            if (!s.regionMatches(true, i + 2, "DOCTYPE", 0, 7)) continue;
            int end = i, depth = 0;
            char quote = 0;
            for (; end < s.length(); end++) {
                char c = s.charAt(end);
                if (quote != 0) { if (c == quote) quote = 0; }
                else if (c == '<' && s.startsWith("<!--", end)) { int z = s.indexOf("-->", end); end = z < 0 ? s.length() : z + 2; }
                else if (c == '"' || c == '\'') quote = c;
                else if (c == '[') depth++;
                else if (c == ']') depth--;
                else if (c == '>' && depth <= 0) break;
            }
            out.append(s, from, i);
            from = Math.min(s.length(), end + 1);
        }
        return out.append(s, from, s.length()).toString();
    }

    private void checkProtection() throws Exception {
        if (has("META-INF/rights.xml") || has("META-INF/sinf.xml")) throw new Protected();
        if (!has("META-INF/encryption.xml")) return;
        // Scrambled fonts are harmless (we use our own). Any other algorithm means the text is locked.
        for (Element e : all(xml("META-INF/encryption.xml"), "EncryptionMethod")) {
            String a = e.getAttribute("Algorithm");
            if (!a.isEmpty() && !a.contains("ns.adobe.com/pdf/enc#RC") && !a.contains("idpf.org/2008/embedding")) throw new Protected();
        }
    }

    private static List<Element> all(Node root, String local) {
        List<Element> out = new ArrayList<>();
        walk(root, local, out);
        return out;
    }

    private static void walk(Node n, String local, List<Element> out) {
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c.getNodeType() != Node.ELEMENT_NODE) continue;
            if (local.equals(c.getLocalName())) out.add((Element) c);
            walk(c, local, out);
        }
    }

    private static String first(Document d, String local) {
        for (Element e : all(d, local)) {
            String t = clean(e.getTextContent());
            if (!t.isEmpty()) return cut(t);
        }
        return "";
    }

    static String cut(String s) { return s.length() <= MAX_LABEL ? s : s.substring(0, MAX_LABEL - 1) + "\u2026"; }

    private void parse() throws Exception {
        List<Element> roots = all(xml("META-INF/container.xml"), "rootfile");
        if (roots.isEmpty()) throw new NotEpub("no rootfile");
        String opf = resolve("", roots.get(0).getAttribute("full-path"));
        Document d = xml(opf);
        title = first(d, "title");
        author = first(d, "creator");
        lang = first(d, "language");

        Map<String, Item> items = new LinkedHashMap<>();
        String nav = null, ncx = null, coverId = null;
        for (Element m : all(d, "meta")) if ("cover".equals(m.getAttribute("name"))) coverId = m.getAttribute("content");
        for (Element e : all(d, "item")) {
            Item i = new Item();
            i.path = resolve(opf, e.getAttribute("href"));
            i.type = e.getAttribute("media-type");
            items.put(e.getAttribute("id"), i);
            String p = " " + e.getAttribute("properties") + " ";
            if (p.contains(" nav ")) nav = i.path;
            if (p.contains(" cover-image ")) cover = i.path;
            if (i.type.contains("dtbncx")) ncx = i.path;
        }
        if (cover == null && coverId != null) {
            Item c = items.get(coverId);
            if (c != null) cover = c.path;
            else if (has(resolve(opf, coverId))) cover = resolve(opf, coverId);
        }
        if (cover == null || !cover.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(jpe?g|png|gif|webp)") || !has(cover)) {
            cover = null;
            for (Item i : items.values())
                if (i.type.startsWith("image/") && !i.type.contains("svg") && i.path.toLowerCase(java.util.Locale.ROOT).contains("cover") && has(i.path)) { cover = i.path; break; }
        }
        boolean readable = false;
        for (Element e : all(d, "itemref")) {
            Item i = items.get(e.getAttribute("idref"));
            if (i == null || !(i.type.contains("html") || i.type.contains("xml") || i.type.isEmpty())) continue;
            // A chapter whose file is missing keeps its place. The reader then says so, and the book does not skip it in silence.
            boolean there = has(i.path);
            readable |= there;
            i.size = there ? Math.max(1, Math.min(MAX_CHAPTER, entry(i.path).getSize())) : 1;
            spine.add(i);
            if (spine.size() > MAX_ENTRIES) throw new TooBig("chapters");
        }
        if (!readable) throw new IOException("no readable chapters");
        // A damaged contents list must not stop the book from opening.
        try { if (nav != null && has(nav)) readNav(nav); } catch (Exception | StackOverflowError ignored) { toc.clear(); }
        try { if (toc.isEmpty() && ncx != null && has(ncx)) readNcx(ncx); } catch (Exception | StackOverflowError ignored) { toc.clear(); }
    }

    private void add(String base, String href, String label, int depth) {
        label = cut(clean(label));
        if (label.isEmpty() || href.isEmpty() || toc.size() >= MAX_CONTENTS) return;
        Toc t = new Toc();
        t.title = label;
        t.path = resolve(base, href);
        t.frag = href.contains("#") ? href.substring(href.indexOf('#') + 1) : "";
        t.depth = depth;
        toc.add(t);
    }

    private void readNav(String path) throws Exception {
        for (Element n : all(xml(path), "nav")) {
            String type = n.getAttributeNS("http://www.idpf.org/2007/ops", "type");
            if (!type.isEmpty() && !type.equals("toc")) continue;
            for (Element a : all(n, "a")) {
                if (toc.size() >= MAX_CONTENTS) return;
                int depth = -1;
                for (Node p = a; p != n; p = p.getParentNode()) if ("ol".equals(p.getLocalName())) depth++;
                add(path, a.getAttribute("href"), a.getTextContent(), Math.max(0, depth));
            }
            return;
        }
    }

    private void readNcx(String path) throws Exception {
        for (Element p : all(xml(path), "navPoint")) {
            if (toc.size() >= MAX_CONTENTS) return;
            int depth = 0;
            for (Node n = p.getParentNode(); n != null; n = n.getParentNode()) if ("navPoint".equals(n.getLocalName())) depth++;
            String label = "", src = "";
            NodeList kids = p.getChildNodes();
            for (int i = 0; i < kids.getLength(); i++) {
                Node k = kids.item(i);
                if ("navLabel".equals(k.getLocalName())) label = k.getTextContent();
                if ("content".equals(k.getLocalName())) src = ((Element) k).getAttribute("src");
            }
            add(path, src, label, depth);
        }
    }

    @Override public void close() throws IOException { zip.close(); }
}
