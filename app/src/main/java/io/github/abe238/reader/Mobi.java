package io.github.abe238.reader;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Turns a Kindle-type book without copy protection (MOBI, PRC, AZW, AZW3) into an EPUB, once, when it is added.
 * Plain Java with no Android classes, so it can be tested on a computer.
 *
 * The file is a list of records. Record 0 describes the book, the next ones hold the text as one long run of bytes, and
 * links point at byte positions in that run. So the text stays bytes here, and only one part at a time becomes characters:
 * an old tablet has no memory for a whole book as a String. Every count and offset in the file can be a lie.
 *
 * Reading places, bookmarks and highlights are kept as a part and a letter in it. A change to where parts are cut or to
 * the text moves them in books that are added again, so such a change needs a new id for converted books.
 */
final class Mobi implements Closeable {
    static final int MAX_TEXT = 32 << 20;
    private static final int NONE = -1, PART = 60000, MAX_UNPACKED = 1 << 16, MAX_ENTRIES = 50000, MAX_TARGETS = 100000, MAX_PARTS = 15000, MAX_WORK = 88 << 20, MAX_RECORD = 2 << 20, MAX_PHRASES = 8 << 20;

    private final RandomAccessFile in;
    private final int[] at;         // Where each record starts, and the end of the file.
    private final byte[] first;     // Record 0.
    private final String palmName;
    private final boolean mobi;     // Otherwise it is the plain text kind of the first Palm readers.
    private final int images;       // The record with the first picture.
    private final int newer;        // A file can hold the book twice. The newer kind starts at this record, or NONE.

    // The half in use.
    private byte[] head;
    private int base;
    private boolean kf8;
    private Charset enc;

    private byte[] raw = new byte[0];
    private int size;               // How much of raw is text.
    private final List<int[]> flows = new ArrayList<>(), parts = new ArrayList<>(), toc = new ArrayList<>();
    private final List<String> names = new ArrayList<>();
    private int[] frags = new int[0], targets = new int[0];

    /** The first bytes tell. Names and types are often wrong. */
    static boolean is(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            if (r.length() < 86) return false;
            byte[] h = new byte[68];
            r.readFully(h);
            return tag(h, 60, "BOOKMOBI") || tag(h, 60, "TEXtREAd");
        }
    }

    /** Writes the book as an EPUB. Closes neither side. Throws Protected or TooBig, and IOException for anything broken. */
    static void convert(File from, OutputStream to) throws IOException {
        try (Mobi m = new Mobi(from)) {
            IOException why = null;
            boolean done = false;
            if (m.newer != NONE) {
                try { m.use(m.newer); m.load(); done = true; }
                catch (Book.Protected | Book.TooBig | Epub.NotEpub x) { throw x; }
                catch (IOException | RuntimeException x) { why = new IOException("newer half: " + x, x); }  // The older half may still be whole.
            }
            if (!done) {
                try { m.use(0); m.load(); } catch (IOException x) { if (why != null && !(x instanceof Book.Protected)) x.addSuppressed(why); throw x; }
            }
            m.write(to);
        } catch (RuntimeException x) { throw new IOException("bad Kindle book: " + x, x); }  // An offset that points nowhere.
    }

    private Mobi(File f) throws IOException {
        in = new RandomAccessFile(f, "r");
        boolean ok = false;
        try {
            byte[] h = new byte[78];
            in.readFully(h);
            int n = u16(h, 76);
            long end = in.length();
            if (n == 0 || end > Integer.MAX_VALUE) throw new IOException("no records");
            byte[] list = new byte[n * 8];
            in.readFully(list);
            at = new int[n + 1];
            for (int i = 0; i < n; i++) {
                at[i] = u32(list, i * 8);
                if (at[i] < (i == 0 ? 78 + n * 8 : at[i - 1]) || at[i] > end) throw new IOException("records out of order");
            }
            at[n] = (int) end;
            first = record(0);
            if (first.length < 16) throw new IOException("no header");
            mobi = tag(h, 60, "BOOKMOBI") && first.length >= 132 && tag(first, 16, "MOBI");
            if (tag(h, 60, "BOOKMOBI") && u16(first, 12) != 0) throw new Book.Protected();  // The plain kind keeps the reading place there.
            images = mobi ? u32(first, 108) : NONE;
            palmName = new String(h, 0, 32, StandardCharsets.ISO_8859_1).replaceAll("(?s)\0.*", "").replace('_', ' ');
            int half = NONE;
            if (mobi && u32(first, 36) < 8) {
                List<byte[]> v = extra(first).get(121);
                int k = v == null || v.get(0).length < 4 ? NONE : u32(v.get(0), 0);
                if (k > 0 && k < n) { byte[] r = record(k); if (r.length >= 132 && tag(r, 16, "MOBI")) half = k; }
            }
            newer = half;
            ok = true;
        } catch (RuntimeException x) { throw new IOException("bad Kindle book: " + x, x);
        } finally { if (!ok) in.close(); }
    }

    private void use(int from) throws IOException {
        base = from;
        head = from == 0 ? first : record(from);
        if (mobi && u16(head, 12) != 0) throw new Book.Protected();
        kf8 = mobi && u32(head, 36) >= 8;
        enc = mobi && u32(head, 28) == 65001 ? StandardCharsets.UTF_8 : Charset.forName("windows-1252");
        raw = new byte[0];
        size = 0;
        flows.clear(); parts.clear(); toc.clear(); names.clear();
        frags = targets = new int[0];
    }

    // ---- bytes

    private static int u16(byte[] b, int i) { return (b[i] & 255) << 8 | b[i + 1] & 255; }
    private static int u32(byte[] b, int i) { return u16(b, i) << 16 | u16(b, i + 2); }
    private static boolean tag(byte[] b, int i, String s) {
        if (i < 0 || i + s.length() > b.length) return false;
        for (int k = 0; k < s.length(); k++) if (b[i + k] != s.charAt(k)) return false;
        return true;
    }
    private static byte[] slice(byte[] b, int from, int len) {
        return from < 0 || len < 0 || from > b.length || len > b.length - from ? new byte[0] : Arrays.copyOfRange(b, from, from + len);
    }

    private byte[] record(int i) throws IOException { return record(i, MAX_RECORD); }  // Text and tables come in records of some thousand bytes.

    private byte[] record(int i, int most) throws IOException {
        if (i < 0 || i >= at.length - 1) throw new IOException("no record " + i);
        if (at[i + 1] - at[i] > most) throw new Book.TooBig("record");
        byte[] b = new byte[at[i + 1] - at[i]];
        in.seek(at[i]);
        in.readFully(b);
        return b;
    }

    /** A number of the header, or NONE when this header is too short to have it. */
    private int field(int i) { return mobi && 16 + u32(head, 20) >= i + 4 && head.length >= i + 4 ? u32(head, i) : NONE; }

    /** Title, author and other facts that follow the header, by their number. */
    private static Map<Integer, List<byte[]>> extra(byte[] h) {
        Map<Integer, List<byte[]>> m = new HashMap<>();
        if (!tag(h, 16, "MOBI") || h.length < 132 || (u32(h, 128) & 0x40) == 0) return m;
        int p = 16 + u32(h, 20);
        if (!tag(h, p, "EXTH") || p + 12 > h.length) return m;
        int n = u32(h, p + 8);
        p += 12;
        for (int i = 0; i < n && p <= h.length - 8; i++) {
            int len = u32(h, p + 4);
            if (len < 8 || len > h.length - p) break;
            int key = u32(h, p);
            if (key == 100 || key == 121 || key == 201 || key == 503 || key == 524) {
                List<byte[]> l = m.get(key);
                if (l == null) m.put(key, l = new ArrayList<>());
                if (l.size() < 100) l.add(slice(h, p + 8, len - 8));
            }
            p += len;
        }
        return m;
    }

    private String fact(Map<Integer, List<byte[]>> x, int key) {
        StringBuilder b = new StringBuilder();
        if (x.containsKey(key)) for (byte[] v : x.get(key)) {
            String s = Book.clean(Book.plain(new String(v, enc)));
            if (!s.isEmpty() && b.length() < 1000) b.append(b.length() == 0 ? "" : ", ").append(s);
            if (key != 100) break;  // Only authors come one by one.
        }
        return b.toString();
    }

    // ---- the text

    private void room(int more) throws IOException {
        if (more > MAX_TEXT - size) throw new Book.TooBig("text");
        if (size + more > raw.length) raw = Arrays.copyOf(raw, Math.min(MAX_TEXT, Math.max(size + more, raw.length + raw.length / 2)));
    }

    private void load() throws IOException {
        int pack = u16(head, 0), count = u16(head, 8), flags = field(240) == NONE ? 0 : u16(head, 242);
        if (pack != 1 && pack != 2 && pack != 17480) throw new IOException("unknown packing " + pack);
        Huff huff = pack == 17480 ? new Huff() : null;
        raw = new byte[Math.max(0, Math.min(MAX_TEXT, u32(head, 4))) + 16];
        for (int i = 1; i <= count; i++) {
            byte[] d = record(base + i);
            int n = trimmed(d, flags);
            if (pack == 1) { room(n); System.arraycopy(d, 0, raw, size, n); size += n; }
            else if (pack == 2) unpack(d, n);
            else huff.unpack(d, n);
        }
        if (base + count + 2 == at.length && size < u32(head, 4)) throw new IOException("cut off");  // Nothing follows the text, so only its length can tell.
        if (size > 4 && tag(raw, 0, "%MOP")) throw new Epub.NotEpub("pages of a PDF");
        if (kf8) assemble();
        else {
            if (!mobi && !marked()) paragraphs();
            cut();
        }
        if (parts.isEmpty()) throw new IOException("no readable text");
        if (parts.size() > MAX_PARTS) throw new Book.TooBig("parts");
        for (int[] p : parts) if (raw.length + 8L * (p[1] - p[0]) > MAX_WORK) throw new Book.TooBig("chapter");  // Two bytes a letter, as a String, a builder, and the builder when it grows.
        find();
    }

    /** Records can end with facts for the Kindle that are not text. Each kind has a bit, and says its size at its end. */
    private static int trimmed(byte[] d, int flags) {
        int n = d.length;
        for (int k = Integer.bitCount(flags >> 1); k > 0; k--) {
            int size = 0;
            for (int i = Math.max(0, n - 4); i < n; i++) { if ((d[i] & 0x80) != 0) size = 0; size = size << 7 | d[i] & 0x7f; }
            n = Math.max(0, n - size);
        }
        if ((flags & 1) != 0 && n > 0) n = Math.max(0, n - (d[n - 1] & 3) - 1);
        return n;
    }

    /** The usual packing: plain bytes, a space with a letter, or a piece of the text just before. */
    private void unpack(byte[] d, int n) throws IOException {
        room(Math.min(n * 8, MAX_TEXT - size));  // Two bytes make ten at most, one byte two.
        int w = size, start = size;
        for (int i = 0; i < n; ) {
            int c = d[i++] & 255;
            if (w + 10 > raw.length) { size = w; room(10); }
            if (c == 0 || c >= 9 && c < 0x80) raw[w++] = (byte) c;
            else if (c <= 8) while (c-- > 0 && i < n) raw[w++] = d[i++];
            else if (c >= 0xc0) { raw[w++] = ' '; raw[w++] = (byte) (c ^ 0x80); }
            else if (i < n) {
                int v = (c << 8 | d[i++] & 255) & 0x3fff, far = v >> 3;
                if (far == 0 || far > w - start) throw new IOException("bad text record");
                for (int k = (v & 7) + 3; k > 0; k--, w++) raw[w] = raw[w - far];
            }
        }
        size = w;
    }

    /** The rare packing: bits that name phrases, and phrases that can be packed the same way. */
    private final class Huff {
        private final int[] table = new int[256];
        private final long[] low = new long[33], high = new long[33];
        private final List<byte[]> books = new ArrayList<>();
        private int bits, phrases, steps, limit;
        private long all;

        Huff() throws IOException {
            int from = field(112), n = field(116);
            if (from <= 0 || n < 2 || n > 4096) throw new IOException("no phrase tables");
            byte[] h = record(base + from);
            if (!tag(h, 0, "HUFF")) throw new IOException("no code table");
            int a = u32(h, 8), b = u32(h, 12);
            for (int i = 0; i < 256; i++) {
                table[i] = u32(h, a + 4 * i);
                if ((table[i] & 31) == 0) throw new IOException("bad code table");
            }
            for (int i = 1; i <= 32; i++) {
                low[i] = (u32(h, b + 8 * i - 8) & 0xffffffffL) << 32 - i;
                high[i] = ((u32(h, b + 8 * i - 4) & 0xffffffffL) + 1 << 32 - i) - 1;
            }
            long room = 0;
            for (int i = 1; i < n; i++) {
                byte[] c = record(base + from + i);
                if (!tag(c, 0, "CDIC")) throw new IOException("no phrases");
                if (i == 1) { phrases = u32(c, 8); bits = u32(c, 12); if (bits < 1 || bits > 16) throw new IOException("bad phrases"); }
                if ((room += c.length) > MAX_PHRASES) throw new Book.TooBig("phrases");
                books.add(c);
            }
        }

        void unpack(byte[] d, int n) throws IOException {
            steps = 0;
            limit = size + MAX_UNPACKED;
            bits(d, 0, n, 0);
        }

        private void bits(byte[] d, int from, int to, int depth) throws IOException {
            if (depth > 32) throw new IOException("phrases without end");
            long left = (to - from) * 8L, window = 0;
            int have = 0;
            for (int p = from; ; ) {
                // A phrase can be made of nothing but phrases that are empty, so steps are counted as well as bytes.
                if (++steps > 400000 || ++all > 60000000) throw new IOException("phrases without end");
                while (have < 32) { window = window << 8 | (p < to ? d[p] & 255 : 0); p++; have += 8; }
                long code = window >>> have - 32 & 0xffffffffL;
                int t = table[(int) (code >>> 24)], len = t & 31;
                long top;
                if ((t & 0x80) != 0) top = ((t >>> 8) + 1L << 32 - len) - 1;
                else {
                    while (len < 32 && code < low[len]) len++;
                    top = high[len];
                }
                if ((left -= len) < 0) return;
                have -= len;
                long r = top - code >> 32 - len;
                if (r < 0 || r >= phrases) throw new IOException("no such phrase");
                int book = (int) (r >> bits), i = (int) r & (1 << bits) - 1;
                if (book >= books.size()) throw new IOException("no such phrase");
                byte[] c = books.get(book);
                int o = 16 + u16(c, 16 + 2 * i), k = u16(c, o), l = k & 0x7fff;
                o += 2;
                if (l > c.length - o) throw new IOException("bad phrase");
                if ((k & 0x8000) == 0) { bits(c, o, o + l, depth + 1); continue; }
                if (size + l > limit) throw new IOException("text record too long");
                room(l);
                System.arraycopy(c, o, raw, size, l);
                size += l;
            }
        }
    }

    private static final Pattern MARKUP = Pattern.compile("(?i)<(?:(html|body)|p|br|div)\\b");

    /** A text about HTML can name any tag, so only a text that starts with one, or holds several, is taken for HTML. */
    private boolean marked() {
        Matcher m = MARKUP.matcher(new String(raw, 0, Math.min(size, 1 << 16), StandardCharsets.ISO_8859_1));
        int start = 0;
        while (start < size && raw[start] >= 0 && raw[start] <= ' ') start++;
        for (int n = 0; m.find(); ) if (m.group(1) != null && start < size && raw[start] == '<' || ++n == 5) return true;
        return false;
    }

    /** Plain text: a line is a paragraph. */
    private void paragraphs() throws IOException {
        byte[] from = raw;
        int n = size;
        raw = new byte[Math.min(MAX_TEXT, n + n / 8 + 16)];
        size = 0;
        for (int i = 0, z; i < n; i = z + 1) {
            for (z = i; z < n && from[z] != '\n' && from[z] != '\r'; ) z++;
            boolean open = false;
            for (int k = i; k < z; k++) {
                byte c = from[k];
                if (c == 0 || !open && c == ' ') continue;
                if (!open) { put("<p>"); open = true; }
                if (c == '<') put("&lt;"); else if (c == '&') put("&amp;"); else { if (size == raw.length) room(1); raw[size++] = c; }
            }
            if (open) put("</p>\n");
        }
    }

    private void put(String s) throws IOException {
        room(s.length());
        for (int i = 0; i < s.length(); i++) raw[size++] = (byte) s.charAt(i);
    }

    // ---- parts

    /** True when these lower case letters stand here, whatever their case in the text. */
    private boolean here(int i, String s) {
        if (i < 0 || i + s.length() > size) return false;
        for (int k = 0; k < s.length(); k++) { int c = raw[i + k]; if (c != s.charAt(k) && (c < 'A' || c > 'Z' || c + 32 != s.charAt(k))) return false; }
        return true;
    }

    private static final String[] BLOCKS = { "p", "div", "blockquote", "h1", "h2", "h3", "h4", "h5", "h6" };

    private boolean block(int i) {
        for (String b : BLOCKS) if (here(i + 1, b)) { int n = i + 1 + b.length(); if (n >= size || !Character.isLetterOrDigit(raw[n])) return true; }
        return false;
    }

    /** The older kind marks page breaks. A very long stretch is also cut, so that the tablet never lays out a whole book at once. */
    private void cut() {
        int from = 0;
        boolean worth = false, tag = false, title = false;  // Is there anything to see since the last cut?
        int tables = 0;
        for (int i = 0; i < size; i++) {
            byte c = raw[i];
            if (c == '>') { tag = false; continue; }
            if (c != '<') { if (!title && !tag && (c > ' ' || c < 0)) worth = true; continue; }
            tag = true;
            title = here(i + 1, "title");
            boolean stop = here(i + 1, "mbp:pagebreak");
            if (here(i + 1, "table")) tables++; else if (here(i + 1, "/table") && tables > 0) tables--;
            if (worth && (stop || i - from > PART && tables == 0 && block(i) || i - from > 8 * PART)) {
                parts.add(new int[] { from, i });
                from = i;
                worth = false;
            }
            if (here(i + 1, "img")) worth = true;
        }
        if (worth) parts.add(new int[] { from, size });
        else if (!parts.isEmpty()) parts.get(parts.size() - 1)[1] = size;
    }

    /**
     * The newer kind stores each chapter as a frame and the pieces that belong inside it, one after the other. A chapter takes
     * the same stretch of bytes before and after, so it is put together where it stands.
     */
    private void assemble() throws IOException {
        int text = size, f = field(196) == 0 || field(196) == 1 ? NONE : field(192);  // With one flow, the number at 192 can mean something else.
        if (f != NONE) {
            byte[] d = record(base + f);
            if (tag(d, 0, "FDST")) for (int i = 0, n = Math.min(u32(d, 8), (d.length - 12) / 8); i < n; i++) {
                int a = u32(d, 12 + 8 * i), z = u32(d, 16 + 8 * i);
                if (a < (flows.isEmpty() ? 0 : flows.get(flows.size() - 1)[1]) || z < a || z > size) throw new IOException("bad flow");  // Two flows on the same bytes could make a small file huge.
                flows.add(new int[] { a, z });
                if (i == 0) text = z;
            }
        }
        if (field(252) == NONE) throw new IOException("no chapters");
        List<Entry> pieces = field(248) == NONE ? new ArrayList<Entry>() : index(base + field(248), null);
        frags = new int[pieces.size()];
        for (int i = 0; i < frags.length; i++) frags[i] = Integer.parseInt(pieces.get(i).text.trim());
        int next = 0, w = 0;
        long moved = 0;
        for (Entry k : index(base + field(252), null)) {
            int start = k.tag(6, 0), end = start + k.tag(6, 1);
            if (start != w || end < start || end > text) throw new IOException("bad chapter");
            for (int i = k.tag(1, 0); i > 0; i--, next++) {
                int to = frags[next], n = pieces.get(next).tag(6, 1);
                if (n < 0 || n > text - end || to < start || to > end) throw new IOException("bad piece");
                if ((moved += n + end - to) > 2L << 30) throw new Book.TooBig("pieces");
                byte[] piece = Arrays.copyOfRange(raw, end, end + n);
                System.arraycopy(raw, to, raw, to + n, end - to);
                System.arraycopy(piece, 0, raw, to, n);
                end += n;
            }
            if (end > start) parts.add(new int[] { start, end });
            w = end;
        }
        if (next < frags.length) throw new IOException("pieces without a chapter");
        for (int i = w; i < text; i++) if (raw[i] > ' ' || raw[i] < 0) throw new IOException("text without a chapter");
        size = w;
    }

    // ---- the tables inside the file

    private static final class Entry {
        String text;
        final Map<Integer, int[]> tags = new HashMap<>();
        int tag(int t, int i) { int[] v = tags.get(t); return v != null && i < v.length ? v[i] : 0; }
        boolean has(int t) { return tags.containsKey(t); }
    }

    /** A number of seven bits a byte. The last byte has its top bit set. Gives the number and its length. */
    private static int[] number(byte[] d, int p) {
        int v = 0, n = 0;
        while (p + n < d.length && n < 5) { int c = d[p + n++] & 255; v = v << 7 | c & 0x7f; if ((c & 0x80) != 0) break; }
        return new int[] { v, n };
    }

    /** Reads one table. Names, when asked for, come from the records that follow it. */
    private List<Entry> index(int from, Map<Integer, String> labels) throws IOException {
        List<Entry> out = new ArrayList<>();
        byte[] h = record(from);
        if (!tag(h, 0, "INDX")) throw new IOException("no table");
        int p = u32(h, 4), recs = u32(h, 24), texts = u32(h, 52);
        if (!tag(h, p, "TAGX")) throw new IOException("no tag list");
        int end = p + u32(h, p + 4), control = u32(h, p + 8);
        if (end < p || end > h.length || end - p > 1024 || control < 0 || control > 64) throw new IOException("bad tag list");
        long total = 0;
        for (int r = 1; r <= recs; r++) {
            byte[] d = record(from + r);
            if (!tag(d, 0, "INDX")) throw new IOException("no table");
            int table = u32(d, 20), n = u32(d, 24);
            if (n < 0 || out.size() + n > MAX_ENTRIES) throw new Book.TooBig("table");
            for (int i = 0; i < n; i++) {
                int s = u16(d, table + 4 + 2 * i), z = i + 1 < n ? u16(d, table + 6 + 2 * i) : table, len = d[s] & 255;
                Entry e = new Entry();
                e.text = new String(d, s + 1, len, StandardCharsets.ISO_8859_1);
                int c = s + 1 + len, q = c + control;
                List<int[]> todo = new ArrayList<>();  // Tag, values for each, how often or NONE, bytes.
                for (int t = p + 12; t + 4 <= end; t += 4) {
                    if (h[t + 3] == 1) { c++; continue; }
                    int mask = h[t + 2] & 255, v = d[c] & mask;
                    if (v == 0) continue;
                    if (v == mask && Integer.bitCount(mask) > 1) { int[] k = number(d, q); q += k[1]; todo.add(new int[] { h[t], h[t + 1], NONE, k[0] }); }
                    else todo.add(new int[] { h[t], h[t + 1], v >> Integer.numberOfTrailingZeros(mask), 0 });
                }
                for (int[] t : todo) {
                    int stop = t[2] == NONE ? q + t[3] : z;
                    int[] v = new int[4];
                    int k = 0;
                    for (; q < stop && q < d.length && (t[2] == NONE || k < t[2] * t[1]); k++) {
                        int[] x = number(d, q);
                        q += x[1];
                        if (k == v.length) v = Arrays.copyOf(v, k * 2);
                        v[k] = x[0];
                    }
                    if ((total += Math.max(1, k)) > 8 * MAX_ENTRIES) throw new Book.TooBig("table");
                    e.tags.put(t[0], Arrays.copyOf(v, k));
                }
                out.add(e);
            }
        }
        if (labels != null) for (int r = 0; r < texts && r < 4096; r++) {
            byte[] d = record(from + recs + 1 + r);
            for (int q = 0; q < d.length && labels.size() < MAX_ENTRIES; ) {
                int[] len = number(d, q);
                if (len[0] < 0 || len[0] > d.length - q - len[1]) break;
                if (len[0] > 0) labels.put(r * 0x10000 + q, new String(d, q + len[1], Math.min(len[0], 1200), enc));  // The reader shows 300 letters. An empty name is allowed.
                q += len[1] + len[0];
            }
        }
        return out;
    }

    // ---- links

    private static final Pattern FILEPOS = Pattern.compile("(?i)\\bfilepos\\s*=\\s*[\"']?0*(\\d{1,9})(?!\\d)[\"']?"),
        POS = Pattern.compile("kindle:pos:fid:([0-9A-V]{4}):off:([0-9A-V]{10})"),
        IMAGE = Pattern.compile("(?i)\\brecindex\\s*=\\s*[\"']?0*(\\d{1,6})(?!\\d)[\"']?"),
        EMBED = Pattern.compile("kindle:embed:([0-9A-V]{4})(?:\\?mime=[A-Za-z0-9/+.-]*)?"),
        FLOW = Pattern.compile("kindle:flow:([0-9A-V]{4})(?:\\?mime=([A-Za-z0-9/+.-]*))?"),
        ALIGN = Pattern.compile("(?i)\\salign\\s*=\\s*[\"']?(center|right)\\b[\"']?"),
        SRC = Pattern.compile("(?i)\\ssrc\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)"),
        HREF = Pattern.compile("(?i)\\shref\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)"),
        STYLE = Pattern.compile("(?i)(\\sstyle\\s*=\\s*[\"'])"),
        DRAWN = Pattern.compile("(?i)<(?:\\w+:)?(path|text|line|rect|circle|ellipse|poly\\w+|use)\\b"),
        CLOSE = Pattern.compile("(?i)</(p|div|h[1-6]|li|td|th|blockquote)\\s*>|<br\\s*/?>"),
        AID = Pattern.compile("\\said=\"[0-9A-V]{1,8}\"");

    private int target(Matcher m) {
        if (m.groupCount() == 1) return Integer.parseInt(m.group(1));
        int f = Integer.parseInt(m.group(1), 32);
        return f < frags.length ? (int) Math.min(Integer.MAX_VALUE, frags[f] + Long.parseLong(m.group(2), 32)) : Integer.MAX_VALUE;
    }

    private Matcher link(String tag) { return (kf8 ? POS : FILEPOS).matcher(tag); }

    /** One part as characters, one for each byte, so that places in it stay places in the text. */
    private String bytes(int[] part) { return new String(raw, part[0], part[1] - part[0], StandardCharsets.ISO_8859_1); }

    private interface Tags { String tag(String t); }

    private int strays;  // Quotes that never end. After many of them quotes are ignored, or a hostile book takes hours.

    /** The place after the tag that starts here, or 0. A quoted value can hold the sign that ends a tag. */
    private int tagEnd(String s, int i) {
        if (strays < 1000) {
            if (s.startsWith("<!--", i)) {
                int e = s.indexOf("-->", i + 4);
                if (e >= 0) return e + 3;
                strays++;
                return s.indexOf('>', i) + 1;
            }
            char quote = 0;
            boolean value = false;
            int first = 0;  // A quote that is never closed ends where the next tag starts.
            for (int k = i + 1, n = Math.min(s.length(), i + PART); k < n; k++) {
                char c = s.charAt(k);
                if (quote != 0) {
                    if (c == quote) { quote = 0; value = false; }
                    else if (c == '>' && first == 0) first = k + 1;
                    else if (c == '<' && first > 0) return first;
                    continue;
                }
                if (c == '>') return k + 1;
                if (value && (c == '"' || c == '\'')) quote = c;
                if (c > ' ') value = c == '=';
            }
            strays++;
        }
        return s.indexOf('>', i) + 1;
    }

    /** Hands over each tag, and keeps what comes back. Words that only look like a link stay as they are. */
    private String tags(String s, Tags to) {
        StringBuilder b = new StringBuilder(s.length() + 256);
        int from = 0;
        for (int i = s.indexOf('<'); i >= 0; i = s.indexOf('<', from)) {
            int z = tagEnd(s, i);
            if (z == 0) break;
            b.append(s, from, i).append(s.startsWith("<!--", i) ? s.substring(i, z) : to.tag(s.substring(i, z)));
            from = z;
        }
        return b.append(s, from, s.length()).toString();
    }

    private int partOf(int pos) {
        int a = 0, z = parts.size() - 1;
        while (a < z) { int m = (a + z) / 2; if (pos < parts.get(m)[1]) z = m; else a = m + 1; }
        return a;
    }

    /** Every place that something points at, and the contents list. */
    private void find() {
        final TreeSet<Integer> all = new TreeSet<>();
        final Matcher m = link("");
        for (int[] p : parts) tags(bytes(p), t -> {
            if ((kf8 ? t.contains("kindle:pos:") : t.indexOf('=') > 0) && all.size() < MAX_TARGETS) for (m.reset(t); m.find(); ) all.add(target(m));
            return "";
        });
        try { contents(); } catch (IOException | RuntimeException x) { toc.clear(); names.clear(); }  // Damaged, or not there.
        if (toc.isEmpty() && !kf8) guide();
        for (int[] t : toc) all.add(t[0]);
        targets = new int[all.size()];
        int n = 0;
        for (int t : all) if (t >= 0 && t < size) targets[n++] = t;
        targets = Arrays.copyOf(targets, n);
    }

    /** The contents list that the Kindle menu shows. */
    private void contents() throws IOException {
        int n = field(244);
        if (n == NONE) return;
        Map<Integer, String> text = new HashMap<>();
        List<Object[]> rows = new ArrayList<>();
        for (Entry e : index(base + n, text)) {
            int f = e.tag(6, 0), pos = e.tag(1, 0);
            if (kf8 && e.has(6)) { if (f < 0 || f >= frags.length) continue; pos = frags[f] + e.tag(6, 1); }
            String t = e.has(3) ? text.get(e.tag(3, 0)) : null;
            if (t != null && pos >= 0 && pos < size) rows.add(new Object[] { pos, e.tag(4, 0), Book.clean(Book.plain(t)) });
        }
        // The file lists all chapters before their sections. Readers expect them in the order of the book.
        java.util.Collections.sort(rows, (a, b) -> {
            int c = Integer.compare((Integer) a[0], (Integer) b[0]);
            return c != 0 ? c : Integer.compare((Integer) a[1], (Integer) b[1]);
        });
        for (Object[] r : rows) if (!((String) r[2]).isEmpty()) { toc.add(new int[] { (Integer) r[0], (Integer) r[1] }); names.add((String) r[2]); }
    }

    private static final Pattern TOC = Pattern.compile("(?i)\\btype\\s*=\\s*[\"']?toc\\b");

    private static final Pattern BREAK = Pattern.compile("(?i)<mbp:pagebreak"), ANCHOR = Pattern.compile("<a\\s");

    /** Older books have only a page with the contents. Its links become the list. */
    private void guide() {
        final int[] page = { NONE };
        for (int i = 0; i < parts.size() && page[0] == NONE; i++) tags(bytes(parts.get(i)), t -> {
            Matcher m = t.regionMatches(true, 0, "<reference", 0, 10) && TOC.matcher(t).find() ? link(t) : null;
            if (m != null && m.find()) page[0] = target(m);
            return "";
        });
        if (page[0] < 0 || page[0] >= size) return;
        String s = bytes(new int[] { page[0], Math.min(size, page[0] + 8 * PART) });  // A long list can go on in the next part.
        Matcher stop = BREAK.matcher(s), some = link(s);
        if (some.find() && stop.find(some.end())) s = s.substring(0, stop.start());  // The page can start with a break of its own.
        String low = s.toLowerCase(Locale.ROOT);
        if (low.length() != s.length()) return;
        Matcher a = ANCHOR.matcher(low);
        for (int e = 0; toc.size() < 2000 && a.find(e); ) {
            int i = a.start(), z = tagEnd(s, i) - 1;
            if (z < 0) break;
            if (!link(s.substring(i, z)).find()) { e = z; continue; }  // Only a name for this place.
            e = low.indexOf("</a", z);
            if (e < 0) break;
            Matcher m = link(s.substring(i, z));
            String name = Book.clean(Book.plain(letters(new String(s.substring(z + 1, e).getBytes(StandardCharsets.ISO_8859_1), enc))));
            if (m.find() && target(m) < size && !name.isEmpty()) { toc.add(new int[] { target(m), 0 }); names.add(name); }
        }
    }

    // ---- the EPUB

    private static String name(int part) { return "part" + (part + 1) + ".html"; }

    private final Map<Integer, String> pictures = new HashMap<>();  // By number: the name in the EPUB, or an empty string when it is no picture.
    private final List<Integer> used = new ArrayList<>();

    /** The name for a picture of the file. Looks at its first bytes for the type. */
    private String picture(int n) {
        int r = images + n - 1;
        if (images <= 0 || n <= 0 || r <= 0 || r >= at.length - 1) return "";
        String had = pictures.get(n);
        if (had != null) return had;
        String type = "";
        if (at[r + 1] - at[r] > 12 && at[r + 1] - at[r] <= Book.MAX_IMAGE) try {
            byte[] b = new byte[12];
            in.seek(at[r]);
            in.readFully(b);
            if ((b[0] & 255) == 0xff && (b[1] & 255) == 0xd8 || b[0] == 'B' && b[1] == 'M') type = ".jpg";  // The reader looks at the bytes again, so a BMP is fine too.
            else if (tag(b, 1, "PNG")) type = ".png";
            else if (tag(b, 0, "GIF8")) type = ".gif";
            else if (tag(b, 0, "RIFF") && tag(b, 8, "WEBP")) type = ".webp";
        } catch (IOException unreadable) { }
        String s = type.isEmpty() ? "" : "img/" + n + type;
        pictures.put(n, s);
        if (!s.isEmpty()) used.add(n);
        return s;
    }

    private final Map<Integer, String> wraps = new HashMap<>();  // By number of the drawing: the picture that it wraps, or an empty string.

    private final Map<String, String> plain = new HashMap<>();
    private final Matcher aid = AID.matcher(""), outer = OUTER.matcher("");

    /** What becomes of a tag. Android 6 takes long to make a Matcher, and a book can hold 350,000 tags, so the answer for a tag without a value is kept. */
    private String tag(String t) {
        if (t.indexOf('=') >= 0) return !kf8 && outer.reset(t).matches() ? "" : rewrite(t);
        String s = plain.get(t);
        if (s != null) return s;
        s = !kf8 && outer.reset(t).matches() ? "" : CLOSE.matcher(t).matches() ? t + "\n" : rewrite(t);  // Often nothing stands between two paragraphs, and search would join their words.
        if (t.length() < 20 && plain.size() < 1000) plain.put(t, s);
        return s;
    }

    private String rewrite(String t) {
        StringBuffer b = new StringBuffer();
        if (!kf8) {
            if (t.regionMatches(true, 0, "<mbp:", 0, 5) || t.regionMatches(true, 0, "</mbp:", 0, 6)) return "";
            Matcher m = FILEPOS.matcher(t);
            if (m.find()) { t = HREF.matcher(t).replaceAll(""); m = FILEPOS.matcher(t); }
            if (m.find(0)) { m.appendReplacement(b, href(target(m))); t = m.appendTail(b).toString(); }
            m = IMAGE.matcher(t);
            if (m.find() && picture(Integer.parseInt(m.group(1))).isEmpty()) return "";  // No picture there. The reader would show a broken one.
            if (m.find(0)) { t = SRC.matcher(t).replaceAll(""); m = IMAGE.matcher(t); }
            if (m.find(0)) t = new StringBuilder(t).replace(m.start(), m.end(), "src=\"" + picture(Integer.parseInt(m.group(1))) + "\"").toString();
            m = ALIGN.matcher(t);
            if (!m.find()) return t;
            Matcher s = STYLE.matcher(t);
            if (!s.find()) return m.replaceFirst(" style=\"text-align:$1\"");
            String side = m.group(1);
            return ALIGN.matcher(s.replaceFirst("$1text-align:" + side + ";")).replaceFirst("");
        }
        if (t.indexOf("aid=") > 0) t = aid.reset(t).replaceFirst("");
        if (!t.contains("kindle:")) return t;
        Matcher m = POS.matcher(t);
        while (m.find()) m.appendReplacement(b, place(target(m)));
        t = m.appendTail(b).toString();
        m = FLOW.matcher(t);
        b = new StringBuffer();
        while (m.find()) {
            int n = Integer.parseInt(m.group(1), 32);
            String to = "flow/" + n + ".css";
            // A drawing that only wraps a picture becomes that picture. The reader cannot show any other, so it says that one is missing.
            if (m.group(2) != null && m.group(2).contains("svg")) {
                to = "";
                if (wraps.containsKey(n)) to = wraps.get(n);
                else if (n < flows.size()) {
                    if (flows.get(n)[1] - flows.get(n)[0] <= PART) {
                        String d = bytes(flows.get(n));
                        Matcher e = EMBED.matcher(d);
                        if (e.find()) to = e.group();
                        boolean more = e.find();
                        for (String hidden : new String[] { "defs", "clipPath" }) {  // Shapes in there only cut the picture to size.
                            int a = d.indexOf("<" + hidden), z = d.lastIndexOf("</" + hidden);
                            if (a >= 0 && z > a) d = d.substring(0, a) + d.substring(z);
                        }
                        if (more || DRAWN.matcher(d).find()) to = "";
                    }
                    wraps.put(n, to);
                }
                if (to.isEmpty() && t.startsWith("<img")) return "<i>[Drawing]</i>";
            }
            m.appendReplacement(b, Matcher.quoteReplacement(to));
        }
        t = m.appendTail(b).toString();
        m = EMBED.matcher(t);
        b = new StringBuffer();
        boolean gone = false;
        while (m.find()) { String p = picture(Integer.parseInt(m.group(1), 32)); gone |= p.isEmpty(); m.appendReplacement(b, p); }
        return gone && t.startsWith("<img") ? "" : m.appendTail(b).toString();
    }

    private String place(int t) { return t < size ? name(partOf(t)) + "#fp" + t : ""; }
    private String href(int t) { return t < size ? "href=\"" + place(t) + "\"" : ""; }

    private static final Pattern BODY = Pattern.compile("(?i)<body\\b[^>]*>"), OUTER = Pattern.compile("(?i)</?(html|body|head|guide|reference)\\b.*", Pattern.DOTALL);

    /** One part with a mark at every place that something points at. */
    private String html(int i) {
        int from = parts.get(i)[0];
        String s = bytes(parts.get(i));
        int a = 0, z = s.length();
        if (kf8) {  // Only what stands in the body is shown.
            Matcher m = BODY.matcher(s);
            if (m.find()) a = m.end();
            int e = s.lastIndexOf("</body");
            if (e >= a) z = e;
        }
        StringBuilder b = new StringBuilder(s.length() + 1000);
        int done = 0, lt = s.indexOf('<'), gt = lt < 0 ? 0 : tagEnd(s, lt), k = Arrays.binarySearch(targets, from);
        for (k = k < 0 ? -k - 1 : k; k < targets.length && targets[k] < parts.get(i)[1]; k++) {
            int t = targets[k] - from;
            while (gt > 0 && gt <= t) { lt = s.indexOf('<', gt); gt = lt < 0 ? 0 : tagEnd(s, lt); }
            int p = Math.max(done, Math.max(a, Math.min(z, gt > 0 && lt < t ? lt : t)));  // A place inside a tag moves to the start of that tag.
            while (p > done && p < s.length() && enc == StandardCharsets.UTF_8 && (s.charAt(p) & 0xc0) == 0x80) p--;  // Nor does it split a letter.
            b.append(s, done, p).append("<span id=\"fp").append(targets[k]).append("\"></span>");  // A link would end the link around it.
            done = p;
        }
        s = tags(b.append(s, done, s.length()).toString(), this::tag);
        aid.reset(""); outer.reset("");  // They would hold on to the last tag, and in a damaged book that can be megabytes.
        s = letters(new String(s.getBytes(StandardCharsets.ISO_8859_1), enc).replace("\0", ""));
        return kf8 ? s.replaceFirst("^\\s*<\\?xml[^>]*\\?>", "") : "<html><head><title></title></head><body>" + s + "</body></html>";
    }

    // The names for U+00A0 to U+00FF in order, then pairs of a name and its number.
    private static final String[] LATIN = ("nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest "
        + "Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig "
        + "agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml").split(" "),
        OTHERS = ("OElig 338 oelig 339 Scaron 352 scaron 353 Yuml 376 fnof 402 circ 710 tilde 732 ensp 8194 emsp 8195 thinsp 8201 ndash 8211 mdash 8212 lsquo 8216 rsquo 8217 sbquo 8218 ldquo 8220 rdquo 8221 bdquo 8222 "
        + "dagger 8224 Dagger 8225 bull 8226 hellip 8230 permil 8240 prime 8242 Prime 8243 lsaquo 8249 rsaquo 8250 euro 8364 trade 8482 minus 8722").split(" ");
    private static final Map<String, String> LETTERS = new HashMap<>();
    static {
        for (int i = 0; i < LATIN.length; i++) LETTERS.put(LATIN[i], String.valueOf((char) (160 + i)));
        for (int i = 0; i < OTHERS.length; i += 2) LETTERS.put(OTHERS[i], String.valueOf((char) Integer.parseInt(OTHERS[i + 1])));
    }
    private static final Pattern NAMED = Pattern.compile("&([A-Za-z]{2,8}[0-9]{0,2});");

    /** Letters written as names become letters. Search looks for the letter, and a page with such a name is not XML. */
    private static String letters(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = NAMED.matcher(s);
        StringBuffer b = new StringBuffer(s.length());
        while (m.find()) { String l = LETTERS.get(m.group(1)); m.appendReplacement(b, Matcher.quoteReplacement(l == null ? m.group() : l)); }
        return m.appendTail(b).toString();
    }

    private static String xml(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '&') b.append("&amp;"); else if (c == '<') b.append("&lt;"); else if (c == '>') b.append("&gt;"); else if (c == '"') b.append("&quot;");
            else if (c >= ' ' && c < 0xfffe) b.append(c);
        }
        return b.toString();
    }

    // The main languages of Windows numbers. Without one the reader would split words as in English.
    private static final String LANGS = " 1=ar 3=ca 5=cs 6=da 7=de 8=el 9=en 10=es 11=fi 12=fr 13=he 14=hu 16=it 17=ja 18=ko 19=nl 20=no 21=pl 22=pt 24=ro 25=ru 26=hr 27=sk 29=sv 31=tr 34=uk 36=sl 42=vi 4=zh ";

    private String language(Map<Integer, List<byte[]>> x) {
        String s = fact(x, 524).toLowerCase(Locale.ROOT);
        if (s.matches("[a-z]{2,3}(-[a-z0-9]+)*")) return s;
        Matcher m = Pattern.compile(" " + (field(92) == NONE ? 0 : field(92) & 255) + "=(..)").matcher(LANGS);
        return m.find() ? m.group(1) : "";
    }

    private void write(OutputStream to) throws IOException {
        Map<Integer, List<byte[]>> x = extra(head);
        if (x.isEmpty()) x = extra(first);
        String title = fact(x, 503);
        if (title.isEmpty() && mobi) title = Book.clean(new String(slice(head, u32(head, 84), u32(head, 88)), enc));
        if (title.isEmpty()) title = Book.clean(palmName);
        ZipOutputStream z = new ZipOutputStream(to);
        z.setLevel(Deflater.BEST_SPEED);
        stored(z, "mimetype", "application/epub+zip".getBytes(StandardCharsets.US_ASCII));
        file(z, "META-INF/container.xml", "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
            + "<rootfile full-path=\"book.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
        StringBuilder items = new StringBuilder(), spine = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            file(z, name(i), html(i));
            items.append("<item id=\"p").append(i).append("\" href=\"").append(name(i)).append("\" media-type=\"application/xhtml+xml\"/>");
            spine.append("<itemref idref=\"p").append(i).append("\"/>");
        }
        for (int i = 1; i < flows.size() && i < 1000; i++) {
            if (flows.get(i)[1] - flows.get(i)[0] > 1 << 20 || flows.get(i)[1] > flows.get(i)[0] && raw[flows.get(i)[0]] == '<') continue;  // The reader takes no larger style sheet. The other kind is a drawing.
            file(z, "flow/" + i + ".css", new String(bytes(flows.get(i)).getBytes(StandardCharsets.ISO_8859_1), enc));
            items.append("<item id=\"f").append(i).append("\" href=\"flow/").append(i).append(".css\" media-type=\"text/css\"/>");
        }
        raw = new byte[0];  // Pictures can be large.
        List<byte[]> c = x.get(201);
        String cover = c == null || c.get(0).length < 4 || u32(c.get(0), 0) < 0 || u32(c.get(0), 0) > 65535 ? "" : picture(u32(c.get(0), 0) + 1);
        for (int n : used) {
            String p = pictures.get(n);
            stored(z, p, record(images + n - 1, Book.MAX_IMAGE));
            items.append("<item id=\"i").append(n).append("\" href=\"").append(p).append("\" media-type=\"image/").append(p.endsWith("jpg") ? "jpeg" : p.substring(p.lastIndexOf('.') + 1))
                .append(p.equals(cover) ? "\" properties=\"cover-image" : "").append("\"/>");
        }
        ncx(z);
        file(z, "book.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><package version=\"3.0\" unique-identifier=\"id\" xmlns=\"http://www.idpf.org/2007/opf\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
            + "<dc:identifier id=\"id\">converted</dc:identifier><dc:title>" + xml(title) + "</dc:title><dc:creator>" + xml(fact(x, 100)) + "</dc:creator><dc:language>" + xml(language(x)) + "</dc:language></metadata>"
            + "<manifest><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>" + items + "</manifest><spine toc=\"ncx\">" + spine + "</spine></package>");
        z.finish();
    }

    private void ncx(ZipOutputStream z) throws IOException {
        StringBuilder b = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><navMap>");
        int open = 0;
        int[] levels = new int[9];  // What the file calls the levels that are open. It can start at 1, or leave one out.
        for (int i = 0; i < toc.size() && i < 2000; i++) {
            while (open > 0 && (levels[open - 1] >= toc.get(i)[1] || open > 8)) { b.append("</navPoint>"); open--; }
            levels[open] = toc.get(i)[1];
            b.append("<navPoint id=\"n").append(i).append("\"><navLabel><text>").append(xml(Epub.cut(names.get(i)))).append("</text></navLabel><content src=\"").append(place(toc.get(i)[0])).append("\"/>");
            open++;
        }
        while (open-- > 0) b.append("</navPoint>");
        file(z, "toc.ncx", b.append("</navMap></ncx>").toString());
    }

    private static void file(ZipOutputStream z, String name, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        if (b.length > Book.MAX_CHAPTER) throw new Book.TooBig(name);  // The reader would refuse it later, without a word now.
        z.putNextEntry(new ZipEntry(name));
        z.write(b);
        z.closeEntry();
    }

    /** Pictures are packed already. Packing them again costs an old tablet seconds. */
    private static void stored(ZipOutputStream z, String name, byte[] b) throws IOException {
        ZipEntry e = new ZipEntry(name);
        CRC32 c = new CRC32();
        c.update(b);
        e.setMethod(ZipEntry.STORED);
        e.setSize(b.length);
        e.setCompressedSize(b.length);
        e.setCrc(c.getValue());
        z.putNextEntry(e);
        z.write(b);
        z.closeEntry();
    }

    @Override public void close() throws IOException { in.close(); }
}
