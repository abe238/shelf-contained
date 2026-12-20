package io.github.abe238.reader;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the reader needs from a book: parts in reading order, a contents list and files by path. */
abstract class Book implements Closeable {
    static final class Protected extends IOException {
        Protected() { super("copy-protected"); }
    }

    static final class TooBig extends IOException {
        TooBig(String what) { super("too large: " + what); }
    }

    static final class Item {
        String path, type;
        long size;
    }

    static final class Toc {
        String title, path, frag;
        int depth;
    }

    static final int MAX_CHAPTER = 16 << 20, MAX_XML = 8 << 20, MAX_IMAGE = 24 << 20;
    private static final Pattern XML_ENCODING = Pattern.compile("encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']");

    String title = "", author = "", lang = "", cover;
    final List<Item> spine = new ArrayList<>();
    final List<Toc> toc = new ArrayList<>();

    abstract boolean has(String path);
    abstract InputStream open(String path) throws IOException;

    /** Counts what really comes out, because the size a file declares can be wrong. */
    byte[] read(String path, int max) throws IOException {
        try (InputStream in = open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0;) {
                if (out.size() + n > max) throw new TooBig(path);
                out.write(b, 0, n);
            }
            return out.toByteArray();
        }
    }

    static String charset(byte[] b) {
        if (b.length > 1 && (b[0] & 255) == 0xff && (b[1] & 255) == 0xfe) return "UTF-16LE";
        if (b.length > 1 && (b[0] & 255) == 0xfe && (b[1] & 255) == 0xff) return "UTF-16BE";
        String head = new String(b, 0, Math.min(b.length, 200), java.nio.charset.StandardCharsets.ISO_8859_1);
        Matcher m = XML_ENCODING.matcher(head);
        if (head.trim().contains("<?xml") && m.find() && java.nio.charset.Charset.isSupported(m.group(1))) return m.group(1);
        return "UTF-8";
    }

    String text(String path) throws IOException { return text(path, MAX_CHAPTER); }

    String text(String path, int max) throws IOException {
        byte[] b = read(path, max);
        String s = new String(b, charset(b));
        return s.startsWith("\ufeff") ? s.substring(1) : s;
    }

    private static final String[] HIDDEN = { "head", "script", "style", "title" };
    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|[A-Za-z]{2,8});");
    private static final String[] NAMES = { "amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ", "rsquo", "\u2019", "lsquo", "\u2018",
        "ldquo", "\u201c", "rdquo", "\u201d", "mdash", "\u2014", "ndash", "\u2013", "hellip", "\u2026", "eacute", "\u00e9", "egrave", "\u00e8", "shy", "" };

    /** A chapter without its tags, its comments and the parts nobody sees. One pass, because an expression can take hours for a hostile book. */
    static String bare(String html) {
        StringBuilder out = new StringBuilder(html.length());
        boolean[] open = new boolean[HIDDEN.length];  // This one is never closed from here on, so nobody looks for its end again.
        boolean comment = false;
        int from = 0;
        for (int i = html.indexOf('<'); i >= 0; i = html.indexOf('<', from)) {
            out.append(html, from, i);
            int end = -1;
            if (!comment && html.startsWith("<!--", i)) {
                end = html.indexOf("-->", i + 4);
                if (end < 0) comment = true; else end += 3;
            }
            if (end < 0) {
                end = html.indexOf('>', i) + 1;
                if (end == 0) { from = i; break; }  // No tag ends after this.
                for (int k = 0; k < HIDDEN.length; k++) {
                    if (open[k] || html.charAt(end - 2) == '/' || !named(html, i + 1, HIDDEN[k])) continue;
                    int z = close(html, end, HIDDEN[k]);
                    if (z < 0) open[k] = true; else end = z;
                    break;
                }
            }
            from = end;
        }
        return out.append(html, from, html.length()).toString();
    }

    private static boolean named(String s, int at, String name) {
        if (!s.regionMatches(true, at, name, 0, name.length())) return false;
        int n = at + name.length();
        return n >= s.length() || !Character.isLetterOrDigit(s.charAt(n)) && s.charAt(n) != '_';
    }

    /** The place after the end tag with this name, or -1. */
    private static int close(String s, int from, String name) {
        for (int i = s.indexOf("</", from); i >= 0; i = s.indexOf("</", i + 2)) {
            if (!s.regionMatches(true, i + 2, name, 0, name.length())) continue;
            int n = i + 2 + name.length();
            while (n < s.length() && " \t\n\u000b\f\r".indexOf(s.charAt(n)) >= 0) n++;
            if (n < s.length() && s.charAt(n) == '>') return n + 1;
        }
        return -1;
    }

    /** The words of a chapter without its markup, with runs of space made one. */
    static String plain(String html) {
        String s = bare(html);
        Matcher m = ENTITY.matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            String e = m.group(1), r = " ";
            if (e.startsWith("#")) {
                int c = e.startsWith("#x") ? Integer.parseInt(e.substring(2), 16) : Integer.parseInt(e.substring(1));
                if (Character.isValidCodePoint(c)) r = new String(Character.toChars(c));
            } else for (int i = 0; i < NAMES.length; i += 2) if (NAMES[i].equals(e)) r = NAMES[i + 1];
            m.appendReplacement(b, Matcher.quoteReplacement(r));
        }
        m.appendTail(b);
        return b.toString().replace("\u00ad", "").replaceAll("[\\s\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+", " ");
    }

    /** Same length as its input: lower case, with curly quotes made straight, so typed text matches print. */
    static String fold(String s) {
        char[] c = s.toCharArray();
        for (int i = 0; i < c.length; i++) {
            char x = Character.toLowerCase(c[i]);
            c[i] = x == '\u2019' || x == '\u2018' ? '\'' : x == '\u201c' || x == '\u201d' ? '"' : x;
        }
        return new String(c);
    }

    /** Resolves a relative link against the file that contains it. Never escapes the book. */
    static String resolve(String base, String href) {
        int h = href.indexOf('#');
        if (h >= 0) href = href.substring(0, h);
        if (href.isEmpty()) return base;
        try { href = URLDecoder.decode(href.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) { }
        String joined = href.startsWith("/") ? href : base.substring(0, base.lastIndexOf('/') + 1) + href;
        ArrayList<String> parts = new ArrayList<>();
        for (String p : joined.split("/")) {
            if (p.isEmpty() || p.equals(".")) continue;
            if (p.equals("..")) { if (!parts.isEmpty()) parts.remove(parts.size() - 1); }
            else parts.add(p);
        }
        StringBuilder b = new StringBuilder();
        for (String p : parts) { if (b.length() > 0) b.append('/'); b.append(p); }
        return b.toString();
    }

    static String clean(String s) { return s == null ? "" : s.replaceAll("[\\s\\u00a0]+", " ").trim(); }
}
