package io.github.abe238.reader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Makes the PDFs for the test screen, good and bad ones. */
final class PdfFiles {
    private final List<byte[]> parts = new ArrayList<>();  // Object 1 is the catalog and 2 the list of pages.
    private final StringBuilder kids = new StringBuilder();
    private int pages;
    private String trailer = "", count;

    private PdfFiles() { parts.add(null); parts.add(null); }

    private int add(String s) { return add(bytes(s)); }
    private int add(byte[] b) { parts.add(b); return parts.size(); }
    private static byte[] bytes(String s) { byte[] b = new byte[s.length()]; for (int i = 0; i < b.length; i++) b[i] = (byte) s.charAt(i); return b; }

    private int stream(String dict, byte[] data) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        put(o, bytes("<<" + dict + "/Length " + data.length + ">>stream\n"));
        put(o, data);
        put(o, bytes("\nendstream"));
        return add(o.toByteArray());
    }
    private static void put(ByteArrayOutputStream o, byte[] b) { o.write(b, 0, b.length); }

    private void page(String box, String resources, String content) {
        int c = stream("", bytes(content));
        kids.append(add("<</Type/Page/Parent 2 0 R" + box + "/Resources<<" + resources + ">>/Contents " + c + " 0 R>>")).append(" 0 R ");
        pages++;
    }

    private void save(File f) throws IOException {
        parts.set(0, bytes("<</Type/Catalog/Pages 2 0 R>>"));
        parts.set(1, bytes("<</Type/Pages/Kids[" + kids + "]/Count " + (count == null ? "" + pages : count) + ">>"));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        put(o, bytes("%PDF-1.4\n"));
        StringBuilder x = new StringBuilder("xref\n0 " + (parts.size() + 1) + "\n0000000000 65535 f \n");
        for (int i = 0; i < parts.size(); i++) {
            x.append(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", o.size()));
            put(o, bytes((i + 1) + " 0 obj\n"));
            put(o, parts.get(i));
            put(o, bytes("\nendobj\n"));
        }
        int at = o.size();
        put(o, bytes(x + "trailer<</Size " + (parts.size() + 1) + "/Root 1 0 R" + trailer + ">>\nstartxref\n" + at + "\n%%EOF\n"));
        try (FileOutputStream out = new FileOutputStream(f)) { o.writeTo(out); }
    }

    /** Twelve squares near the top say the page number, so that a picture can be read by a program. Black on nothing. */
    private static String number(int n) {
        StringBuilder s = new StringBuilder("0 g 40 740 40 40 re 520 740 40 40 re ");
        for (int i = 0; i < 12; i++) if ((n >> i & 1) == 1) s.append(70 + i * 37).append(" 700 30 30 re ");
        return s.append("f BT /F 60 Tf 60 400 Td (Page ").append(n + 1).append(") Tj ET\n").toString();
    }
    private static final String BOX = "/MediaBox[0 0 600 800]", FONT = "/Font<</F<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>",
        SHADE = "/Shading<</S<</ShadingType 2/ColorSpace/DeviceRGB/Coords[0 0 600 800]/Extend[true true]/Function<</FunctionType 2/Domain[0 1]/C0[1 1 0]/C1[0 1 1]/N 1.7>>>>>>";

    static void numbered(File f, int n) throws IOException { numbered(f, n, 0); }
    static void numbered(File f, int n, int first) throws IOException {
        PdfFiles p = new PdfFiles();
        StringBuilder text = new StringBuilder("BT /F 11 Tf 40 360 Td 13 TL ");
        for (int i = 0; i < 25; i++) text.append("(The quick brown fox jumps over the lazy dog, and the dog does not mind it at all today.) ' ");
        for (int i = 0; i < n; i++) p.page(BOX, FONT, number(first + i) + text + "ET");
        p.save(f);
    }

    /** Page 0 and 2 are good, and page 1 paints so often that it takes minutes. No memory is needed for it, only time. */
    static void hanging(File f, int times) throws IOException {
        PdfFiles p = new PdfFiles();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < times; i++) s.append("/S sh ");
        p.page(BOX, FONT, number(0));
        p.page(BOX, FONT + SHADE, s + number(1));
        p.page(BOX, FONT, number(2));
        p.save(f);
    }

    /** Page 1 draws a form that draws a form ten times, and so on: 10^12 in the end. */
    static void nested(File f) throws IOException {
        PdfFiles p = new PdfFiles();
        int form = p.stream("/Type/XObject/Subtype/Form/BBox[0 0 600 800]", bytes("0 0 9 9 re f"));
        for (int i = 0; i < 12; i++) form = p.stream("/Type/XObject/Subtype/Form/BBox[0 0 600 800]/Resources<</XObject<</X " + form + " 0 R>>>>", bytes("/X Do /X Do /X Do /X Do /X Do /X Do /X Do /X Do /X Do /X Do"));
        p.page(BOX, FONT, number(0));
        p.page(BOX, "/XObject<</X " + form + " 0 R>>", "/X Do");
        p.page(BOX, FONT, number(2));
        p.save(f);
    }

    /** Page 1 has a picture of side x side pixels in a few KB. */
    static void picture(File f, int side) throws IOException {
        PdfFiles p = new PdfFiles();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        Deflater fast = new Deflater(9);
        try (DeflaterOutputStream z = new DeflaterOutputStream(o, fast, 65536)) { byte[] row = new byte[side]; for (int i = 0; i < side * 3; i++) z.write(row); }
        fast.end();
        int i = p.stream("/Type/XObject/Subtype/Image/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/FlateDecode/Width " + side + "/Height " + side, o.toByteArray());
        p.page(BOX, FONT, number(0));
        p.page(BOX, "/XObject<</X " + i + " 0 R>>", "600 0 0 800 0 0 cm /X Do");
        p.page(BOX, FONT, number(2));
        p.save(f);
    }

    static final String[] SIZES = { "[0 0 100 10000]", "[0 0 1 1]", "[0 0 200000 200000]", "[0 0 0 0]", "[600 800 0 0]", "[0 0 1e30 1e30]", "[0 0 0.001 800]", "[0 0 99999999999999999999 5]", "[(a) /b 3]" };
    static void sizes(File f) throws IOException {
        PdfFiles p = new PdfFiles();
        for (String s : SIZES) p.page("/MediaBox" + s, "", "0 g 0 0 50 50 re f");
        p.page(BOX, FONT, number(SIZES.length));
        p.page("/MediaBox" + SIZES[0] + "/Rotate 180", "", "0 g 0 0 50 50 re f");
        p.save(f);
    }

    /** Each shows the same 400 x 600 points, or them turned, of a larger sheet with many colored squares. */
    static final String[] BOXES = { "/MediaBox[0 0 400 600]", "/MediaBox[0 0 600 800]/CropBox[100 50 500 650]", "/MediaBox[-300 -200 100 400]", "/MediaBox[0 0 400 600]/Rotate 90",
        "/MediaBox[0 0 400 600]/Rotate 180", "/MediaBox[0 0 400 600]/Rotate 270", "/MediaBox[0 0 600 800]/CropBox[100 50 500 650]/Rotate 90", "/MediaBox[-300 -200 100 400]/Rotate 270",
        "/MediaBox[0 0 600 800]/CropBox[100 50 500 650]/Rotate 180", "/MediaBox[0 0 400.6 600.4]" };
    static void boxes(File f) throws IOException {
        PdfFiles p = new PdfFiles();
        StringBuilder s = new StringBuilder();
        Random r = new Random(7);
        for (int x = -300; x < 600; x += 25) for (int y = -200; y < 800; y += 25)
            s.append(r.nextInt(10) / 10f).append(' ').append(r.nextInt(10) / 10f).append(' ').append(r.nextInt(10) / 10f).append(" rg ").append(x).append(' ').append(y).append(" 25 25 re f ");
        for (String b : BOXES) p.page(b, "", s.toString());
        p.save(f);
    }

    /** Text, lines across, lines down, then one smooth picture, each cut by a little more: this many points from the left, from below, and both. */
    static final int[] SHIFTS = { 0, 2, 3, 4, 6, 10, 20 };
    static void shifts(File f) throws IOException {
        PdfFiles p = new PdfFiles();
        StringBuilder t = new StringBuilder("0 g BT /F 11 Tf 60 700 Td 13 TL ");
        for (int i = 0; i < 45; i++) t.append("(The quick brown fox jumps over the lazy dog, and the dog does not mind it at all.) ' ");
        StringBuilder across = new StringBuilder("0 g "), down = new StringBuilder("0 g ");
        for (int i = 60; i < 740; i += 8) across.append("150 ").append(i).append(" 300 4 re f ");
        for (int i = 60; i < 540; i += 8) down.append(i).append(" 200 4 400 re f ");
        String[] shows = { t + "ET", across.toString(), down.toString(), "/S sh" };
        for (String show : shows) for (int d : SHIFTS) for (int k = 0; k < 3; k++)
            p.page("/MediaBox[0 0 610 810]/CropBox[" + (k == 1 ? 0 : d) + " " + (k == 0 ? 0 : d) + " " + (595.3 + (k == 1 ? 0 : d)) + " " + (789.6 + (k == 0 ? 0 : d)) + "]", FONT + SHADE, show);
        p.save(f);
    }

    static void count(File f, String count, int real) throws IOException {
        PdfFiles p = new PdfFiles();
        for (int i = 0; i < real; i++) p.page(BOX, FONT, number(i));
        p.count = count;
        p.save(f);
    }

    static void locked(File f) throws IOException {
        PdfFiles p = new PdfFiles();
        p.page(BOX, FONT, number(0));
        String x = "<" + new String(new char[32]).replace("\0", "5a") + ">";
        p.trailer = "/ID[" + x + x + "]/Encrypt " + p.add("<</Filter/Standard/V 1/R 2/P -4/O" + x + "/U" + x + ">>") + " 0 R";
        p.save(f);
    }
}
