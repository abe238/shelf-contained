package io.github.abe238.reader;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** Makes small invented Kindle-type files for the tests. Every byte is written here, so none of them comes from a real book. */
final class Kindles {
    static final byte[] JPG = { (byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 0, 16, 'J', 'F', 'I', 'F', 0, 1, 1, 0 }, PNG = { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13, 'x' };

    /** Bytes that grow. Numbers are written with the high byte first. */
    static final class Out extends ByteArrayOutputStream {
        Out u8(int... v) { for (int x : v) write(x); return this; }
        Out u16(int v) { return u8(v >> 8, v); }
        Out u32(long v) { return u16((int) (v >> 16)).u16((int) v); }
        Out all(byte[] b) { write(b, 0, b.length); return this; }
        Out text(String s) { return all(s.getBytes(Charset.forName("ISO-8859-1"))); }
        Out to(int n) { while (size() < n) write(0); return this; }
        /** Seven bits a byte, the last one marked. */
        Out num(int v) { int n = 1; while (n < 5 && v >>> 7 * n != 0) n++; while (--n > 0) u8(v >>> 7 * n & 127); return u8(v & 127 | 128); }
    }

    static void set32(byte[] b, int at, long v) { for (int i = 0; i < 4; i++) b[at + i] = (byte) (v >> 24 - 8 * i); }

    // What a test can change.
    int pack = 2, lock = 0, flags = 0, language = 9;
    Charset enc = Charset.forName("windows-1252");
    String title = "The Salt Road";
    String[] authors = { "Ines Calder", "Tove Lind" };
    boolean facts = true;
    List<byte[]> pictures = new ArrayList<>();
    { pictures.add(JPG); pictures.add(PNG); }

    static byte[] file(String type, List<byte[]> records) {
        Out o = new Out().text("Salt_Road").to(60).text(type).to(76).u16(records.size());
        int at = 78 + 8 * records.size() + 2;
        for (byte[] r : records) { o.u32(at).u32(0); at += r.length; }
        o.u16(0);
        for (byte[] r : records) o.all(r);
        return o.toByteArray();
    }

    private static Out fact(int key, byte[] v) { return new Out().u32(key).u32(8 + v.length).all(v); }

    /** Record 0 of one half. Fields: 108 first picture, 112 and 116 phrase tables, 192 flows, 244 contents, 248 pieces, 252 chapters. */
    private byte[] head(int version, byte[] text, int count, long[] fields, int boundary) {
        Out o = new Out().u16(pack).u16(0).u32(text.length).u16(count).u16(4096).u16(lock).u16(0);
        o.text("MOBI").u32(248).u32(2).u32(enc.name().equals("UTF-8") ? 65001 : 1252).u32(7).u32(version).to(264);
        byte[] h = o.toByteArray();
        set32(h, 92, language);
        for (int i = 192; i < 264; i += 4) if (i != 240) set32(h, i, 0xffffffffL);
        set32(h, 240, flags);
        for (int i = 0; i < fields.length; i += 2) set32(h, (int) fields[i], fields[i + 1]);
        o = new Out().all(h);
        if (facts) {
            set32(h, 128, 0x40);
            List<Out> all = new ArrayList<>();
            for (String a : authors) all.add(fact(100, a.getBytes(enc)));
            all.add(fact(503, title.getBytes(enc)));
            all.add(fact(201, new Out().u32(0).toByteArray()));
            if (boundary > 0) all.add(fact(121, new Out().u32(boundary).toByteArray()));
            Out x = new Out();
            for (Out f : all) x.all(f.toByteArray());
            o = new Out().all(h).text("EXTH").u32(12 + x.size()).u32(all.size()).all(x.toByteArray());
        }
        int at = o.size();
        byte[] name = title.getBytes(enc), b = o.all(name).to(at + name.length + 20).toByteArray();
        set32(b, 84, at);
        set32(b, 88, name.length);
        return b;
    }

    // ---- text records

    private List<byte[]> text(byte[] t) {
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i < t.length; i += 4096) {
            byte[] d = java.util.Arrays.copyOfRange(t, i, Math.min(t.length, i + 4096));
            Out o = new Out().all(pack == 1 ? d : pack == 2 ? palm(d) : new Phrases().pack(d));
            if ((flags & 1) != 0) o.u8(0);           // No letter goes on into the next record.
            if ((flags & 2) != 0) o.u8(7, 7, 0x83);  // Three bytes of facts for the Kindle, the last one their number.
            out.add(o.toByteArray());
        }
        return out;
    }

    static byte[] palm(byte[] d) {
        Out o = new Out();
        for (int i = 0; i < d.length; ) {
            int far = 0, len = 0;
            for (int k = Math.max(0, i - 2000); k < i; k++) {
                int n = 0;
                while (n < 10 && i + n < d.length && d[k + n] == d[i + n]) n++;
                if (n > len) { len = n; far = i - k; }
            }
            if (len >= 3) { o.u16(0x8000 | far << 3 | len - 3); i += len; }
            else if (d[i] == ' ' && i + 1 < d.length && d[i + 1] >= 0x40) { o.u8(d[i + 1] ^ 0x80); i += 2; }
            else if (d[i] >= 9) o.u8(d[i++]);
            else { o.u8(1, d[i++]); }
        }
        return o.toByteArray();
    }

    /**
     * The rare packing. Codes of 8 bits from 0x80 up name phrases 0 to 127, codes of 10 bits below that name 128 to 639.
     * Three phrase records. Some phrases are packed themselves, one of them twice.
     */
    static final class Phrases {
        final String[] say = new String[640];
        final boolean[] packed = new boolean[640];
        Phrases() {
            String[] own = { " the ", "ferry", "<p>", "</p>", "and ", "the ferry left at dawn" };
            for (int i = 0; i < 640; i++) say[i] = i >= 384 ? String.valueOf((char) (i - 384)) : "~" + i + "~";
            System.arraycopy(own, 0, say, 0, 5);
            say[200] = own[5]; packed[200] = true;                 // Made of other phrases.
            say[300] = own[5] + " and " + own[5]; packed[300] = true;  // Made of phrase 200.
        }
        byte[] pack(byte[] d) { return pack(new String(d, Charset.forName("ISO-8859-1")), 640); }
        private byte[] pack(String s, int not) {
            StringBuilder bits = new StringBuilder();
            for (int i = 0; i < s.length(); ) {
                int best = -1;
                for (int k = 0; k < 640; k++) if (k != not && !(packed[k] && not < 640 && k >= not) && s.startsWith(say[k], i) && (best < 0 || say[k].length() > say[best].length())) best = k;
                int code = best < 128 ? 255 - best : 639 - best;
                String b = Integer.toBinaryString(code);
                for (int n = b.length(); n < (best < 128 ? 8 : 10); n++) bits.append('0');
                bits.append(b);
                i += say[best].length();
            }
            while (bits.length() % 8 != 0) bits.append('0');
            Out o = new Out();
            for (int i = 0; i < bits.length(); i += 8) o.u8(Integer.parseInt(bits.substring(i, i + 8), 2));
            return o.toByteArray();
        }
        List<byte[]> tables() {
            List<byte[]> out = new ArrayList<>();
            Out h = new Out().text("HUFF").u32(24).u32(24).u32(24 + 1024).u32(0).u32(0);
            for (int i = 0; i < 256; i++) h.u32(i >= 128 ? 255L << 8 | 0x80 | 8 : 9);
            for (int len = 1; len <= 32; len++) h.u32(len == 9 ? 0x100 : 0).u32(len == 10 ? 639 : 0);
            out.add(h.toByteArray());
            for (int r = 0; r < 3; r++) {
                int n = Math.min(256, 640 - 256 * r), at = 2 * n;
                Out o = new Out().text("CDIC").u32(16).u32(640).u32(8), body = new Out();
                for (int i = 0; i < n; i++) {
                    int k = 256 * r + i;
                    byte[] b = packed[k] ? pack(say[k], k) : say[k].getBytes(Charset.forName("ISO-8859-1"));
                    o.u16(at + body.size());
                    body.u16(b.length | (packed[k] ? 0 : 0x8000)).all(b);
                }
                out.add(o.all(body.toByteArray()).toByteArray());
            }
            return out;
        }
    }

    // ---- tables

    /** A table of entries: a name, a control byte and numbers. The tags are four numbers each. */
    static List<byte[]> table(int[] tags, Object[][] rows, String... labels) {
        List<byte[]> out = new ArrayList<>();
        Out h = new Out().text("INDX").u32(192).to(24).u32(rows.length > 2 ? 2 : 1).to(52).u32(labels.length == 0 ? 0 : 1).to(192).text("TAGX").u32(12 + tags.length + 4).u32(1);
        out.add(h.u8(tags).u8(0, 0, 0, 1).toByteArray());
        int half = rows.length > 2 ? rows.length / 2 : rows.length;
        for (int a = 0; a < rows.length || a == 0; a = a == 0 ? half : rows.length) {
            int z = a == 0 ? half : rows.length;
            Out o = new Out().to(192), ends = new Out().text("IDXT");
            for (int i = a; i < z; i++) {
                ends.u16(o.size());
                String name = (String) rows[i][0];
                o.u8(name.length()).text(name).u8((Integer) rows[i][1]);
                for (int k = 2; k < rows[i].length; k++) o.num((Integer) rows[i][k]);
            }
            int at = o.size();
            byte[] b = o.all(ends.toByteArray()).toByteArray();
            System.arraycopy("INDX".getBytes(), 0, b, 0, 4);
            set32(b, 20, at);
            set32(b, 24, z - a);
            out.add(b);
            if (z == rows.length) break;
        }
        if (labels.length > 0) { Out c = new Out(); for (String l : labels) { byte[] b = l.getBytes(Charset.forName("UTF-8")); c.num(b.length).all(b); } out.add(c.toByteArray()); }
        return out;
    }

    static int label(int n, String... labels) { int at = 0; for (int i = 0; i < n; i++) { int l = labels[i].getBytes(Charset.forName("UTF-8")).length; at += new Out().num(l).size() + l; } return at; }

    // ---- whole files

    /** The older kind. In the text, {name} becomes the place of [name], written as ten digits. */
    byte[] old(String text) { return file("BOOKMOBI", oldHalf(text, 0)); }

    private List<byte[]> oldHalf(String text, int boundary) {
        byte[] t = places(text);
        List<byte[]> rec = text(t), all = new ArrayList<>();
        int n = rec.size();
        all.add(null);
        all.addAll(rec);
        long huff = 0, picture = 0;
        if (pack == 17480) { huff = all.size(); all.addAll(new Phrases().tables()); }
        if (!pictures.isEmpty()) { picture = all.size(); all.addAll(pictures); }
        all.set(0, head(6, t, n, new long[] { 108, picture, 112, huff, 116, huff > 0 ? 4 : 0 }, boundary < 0 ? all.size() + 1 : 0));
        return all;
    }

    private byte[] places(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\[(\\w+)\\]").matcher(s);
        List<String> names = new ArrayList<>(); List<Integer> at = new ArrayList<>();
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(b, "");
            names.add(m.group(1));
            at.add(b.toString().replaceAll("\\{\\w+\\}", "0123456789").getBytes(enc).length);
        }
        s = m.appendTail(b).toString();
        for (int i = 0; i < names.size(); i++) s = s.replace("{" + names.get(i) + "}", String.format("%010d", at.get(i)));
        return s.getBytes(enc);
    }

    static final String[] LABELS = { "One", "Two \u2013 caf\u00e9 & tea", "A part of two" };
    static final String FRAME = "<?xml version=\"1.0\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>x</title><link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/></head><body aid=\"0\"></body></html>";
    static final String[][] CHAPTERS = {
        { "<h1 aid=\"1\">One</h1><p>The caf\u00e9 ferry left at dawn.</p>", "<p>See <a href=\"kindle:pos:fid:0002:off:0000000004\">two</a>.</p><img src=\"kindle:embed:0002?mime=image/png\" alt=\"\"/>" },
        { "<p>\u20ac</p><h1 aid=\"2\">Two</h1><p>Nobody waved.</p>", "<h2>Part</h2><p>kindle:embed:0001 stays a word.</p>" } };

    /** The newer kind: two chapters, each a frame with two pieces, and a style sheet. */
    byte[] newer() { enc = Charset.forName("UTF-8"); return file("BOOKMOBI", newHalf(true)); }

    private List<byte[]> newHalf(boolean alone) {
        Out raw = new Out();
        int body = FRAME.indexOf("</body>"), w = 0, piece = 0;
        List<Object[]> frames = new ArrayList<>(), pieces = new ArrayList<>();
        int[] starts = new int[4];
        for (String[] c : CHAPTERS) {
            raw.all(FRAME.getBytes(enc));
            frames.add(new Object[] { String.format("SKEL%010d", frames.size()), 10, c.length, c.length, w, FRAME.length(), w, FRAME.length() });
            int in = w + body;
            for (String p : c) {
                byte[] b = p.getBytes(enc);
                raw.all(b);
                starts[piece] = in;
                pieces.add(new Object[] { String.format("%010d", in), 15, 0, frames.size() - 1, piece++, 0, b.length });
                in += b.length;
            }
            w = raw.size();
        }
        raw.text(".q{font-style:italic}");
        byte[] t = raw.toByteArray();
        List<byte[]> all = new ArrayList<>(), rec = text(t);
        all.add(null);
        all.addAll(rec);
        long huff = 0, picture = 0xffffffffL;
        if (pack == 17480) { huff = all.size(); all.addAll(new Phrases().tables()); }
        if (alone) { picture = all.size(); all.addAll(pictures); }
        int flows = all.size();
        all.add(new Out().text("FDST").u32(12).u32(2).u32(0).u32(w).u32(w).u32(t.length).toByteArray());
        int chapters = all.size();
        all.addAll(table(new int[] { 1, 1, 3, 0, 6, 2, 12, 0 }, frames.toArray(new Object[0][])));
        int parts = all.size();
        all.addAll(table(new int[] { 2, 1, 1, 0, 3, 1, 2, 0, 4, 1, 4, 0, 6, 2, 8, 0 }, pieces.toArray(new Object[0][])));
        int contents = all.size();
        int two = "<p>\u20ac</p>".getBytes(enc).length;
        // As Kindle files do it: first the chapters, then the sections.
        all.addAll(table(new int[] { 3, 1, 1, 0, 4, 1, 2, 0, 6, 2, 4, 0 }, new Object[][] {
            { "000", 7, label(0, LABELS), 0, 0, 0 }, { "001", 7, label(1, LABELS), 0, 2, two }, { "002", 7, label(2, LABELS), 1, 3, 0 } }, LABELS));
        all.set(0, head(8, t, rec.size(), new long[] { 108, picture, 112, huff, 116, huff > 0 ? 4 : 0, 192, flows, 244, contents, 248, parts, 252, chapters }, 0));
        return all;
    }

    /** Both kinds in one file. The pictures stand only once, before the newer half. */
    byte[] both(String oldText) {
        enc = Charset.forName("UTF-8");
        List<byte[]> all = oldHalf(oldText, -1);
        all.add("BOUNDARY".getBytes());
        all.addAll(newHalf(false));
        return file("BOOKMOBI", all);
    }

    /** Plain text for the first Palm readers. */
    byte[] plain(String text) {
        byte[] t = text.getBytes(enc);
        List<byte[]> all = new ArrayList<>(), rec = text(t);
        all.add(new Out().u16(pack).u16(0).u32(t.length).u16(rec.size()).u16(4096).u32(0).toByteArray());
        all.addAll(rec);
        return file("TEXtREAd", all);
    }
}
