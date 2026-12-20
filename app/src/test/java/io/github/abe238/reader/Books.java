package io.github.abe238.reader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Makes small invented EPUB files for the tests. Change any part before calling bytes(). */
final class Books {
    final Map<String, byte[]> files = new LinkedHashMap<>();

    Books(String title, String author) {
        put("mimetype", "application/epub+zip");
        put("META-INF/container.xml", "<?xml version=\"1.0\"?><container xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OPS/book.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
        opf(title, author, "");
        put("OPS/nav.xhtml", nav("<li><a href=\"one.xhtml\">One</a></li><li><a href=\"two.xhtml#x\">Two</a><ol><li><a href=\"two.xhtml\">Part</a></li></ol></li>"));
        put("OPS/one.xhtml", "<html><body><p>The ferry left at dawn.</p></body></html>");
        put("OPS/two.xhtml", "<html><body><p>Nobody waved.</p></body></html>");
        put("OPS/cover.png", "not really a picture");
    }

    static String nav(String items) {
        return "<!DOCTYPE html><html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><body><nav epub:type=\"toc\"><ol>" + items + "</ol></nav></body></html>";
    }

    Books opf(String title, String author, String before) {
        return put("OPS/book.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + before + "<package xmlns=\"http://www.idpf.org/2007/opf\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><metadata><dc:title>" + title
            + "</dc:title><dc:creator>" + author + "</dc:creator><dc:language>en</dc:language></metadata><manifest><item id=\"n\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
            + "<item id=\"c\" href=\"cover.png\" media-type=\"image/png\" properties=\"cover-image\"/><item id=\"a\" href=\"one.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"b\" href=\"two.xhtml\" media-type=\"application/xhtml+xml\"/>"
            + "</manifest><spine><itemref idref=\"a\"/><itemref idref=\"b\"/></spine></package>");
    }

    Books put(String name, String text) {
        try { files.put(name, text.getBytes("UTF-8")); } catch (IOException never) { throw new AssertionError(never); }
        return this;
    }

    byte[] bytes() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> f : files.entrySet()) { z.putNextEntry(new ZipEntry(f.getKey())); z.write(f.getValue()); z.closeEntry(); }
        }
        return out.toByteArray();
    }

    InputStream stream() throws IOException { return new ByteArrayInputStream(bytes()); }
    File file(File to) throws IOException { return write(to, bytes()); }

    static File write(File to, byte[] b) throws IOException {
        try (FileOutputStream o = new FileOutputStream(to)) { o.write(b); }
        return to;
    }

    /** Overwrites every copy of a name inside a zip with another of the same length, to make names no normal tool would write. */
    static byte[] rename(byte[] zip, String from, String to) {
        if (from.length() != to.length()) throw new AssertionError("same length");
        for (int i = 0; i + from.length() <= zip.length; i++) {
            int k = 0;
            while (k < from.length() && zip[i + k] == from.charAt(k)) k++;
            if (k == from.length()) for (int j = 0; j < k; j++) zip[i + j] = (byte) to.charAt(j);
        }
        return zip;
    }
}
