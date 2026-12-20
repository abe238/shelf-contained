package io.github.abe238.reader.net;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A web address in one fixed form. Everything the app connects to is parsed here by hand and then written out again,
 * so the Java and Android address parsers never see an unusual spelling of a host.
 */
final class Address {
    /** Decides which hosts may be used. Production code always uses RULES. */
    interface Rules { boolean allows(String scheme, String host); }

    /** Plain http only for private IPv4 numbers; https for every valid host. */
    static final Rules RULES = new Rules() {
        @Override public boolean allows(String scheme, String host) {
            return "https".equals(scheme) || "http".equals(scheme) && privateNumber(host);
        }
    };

    private static final int MAX = 4000;

    final String scheme, host;
    final int port;
    /** Path and query, always starting with a slash, ASCII only. */
    final String path;

    private Address(String scheme, String host, int port, String path) {
        this.scheme = scheme;
        this.host = host;
        this.port = port;
        this.path = path;
    }

    boolean home() { return "http".equals(scheme); }

    /** The host as a person would read it, with the port when it is unusual. */
    String authority() { return port == (home() ? 80 : 443) ? host : host + ":" + port; }

    String origin() { return scheme + "://" + host + ":" + port; }

    @Override public String toString() { return scheme + "://" + authority() + path; }

    /** What a person typed. Null when it is not an address this app may use. */
    static Address typed(String text, Rules rules) {
        if (text == null) return null;
        String s = text.trim();
        if (s.indexOf('#') >= 0) return null;
        if (!s.contains("://")) {
            Address a = whole("http://" + s, rules);
            s = (a != null && privateNumber(a.host) ? "http://" : "https://") + s;
        }
        return whole(s, rules);
    }

    /** A link found on a page at this address. Null when it is empty, broken or not allowed. */
    Address link(String href, Rules rules) {
        if (href == null) return null;
        String s = href.trim();
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        if (s.isEmpty() || s.length() > MAX) return null;
        if (scheme(s) != null) return whole(s, rules);
        if (s.startsWith("//")) return whole(scheme + ":" + s, rules);
        String full;
        int q = path.indexOf('?');
        String here = q < 0 ? path : path.substring(0, q);
        if (s.startsWith("/")) full = s;
        else if (s.startsWith("?")) full = here + s;
        else full = here.substring(0, here.lastIndexOf('/') + 1) + s;
        String p = cleanPath(full);
        return p == null ? null : new Address(scheme, host, port, p);
    }

    /** The scheme of an absolute address, or null for a relative one. */
    private static String scheme(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ':') return i == 0 ? null : s.substring(0, i).toLowerCase(Locale.ROOT);
            boolean ok = letter(c) || i > 0 && (digit(c) || c == '+' || c == '-' || c == '.');
            if (!ok) return null;
        }
        return null;
    }

    private static Address whole(String s, Rules rules) {
        if (s.length() > MAX) return null;
        String scheme = scheme(s);
        if (!"http".equals(scheme) && !"https".equals(scheme)) return null;
        String rest = s.substring(scheme.length() + 1);
        if (!rest.startsWith("//")) return null;
        rest = rest.substring(2);
        int end = 0;
        while (end < rest.length() && rest.charAt(end) != '/' && rest.charAt(end) != '?') end++;
        String name = rest.substring(0, end);
        int port = "http".equals(scheme) ? 80 : 443;
        int colon = name.startsWith("[") ? name.indexOf("]:") + 1 : name.indexOf(':');
        if (colon > 0) {
            port = number(name.substring(colon + 1), 5, 65535);
            if (port < 1) return null;
            name = name.substring(0, colon);
        }
        String host = host(name);
        if (host == null || !rules.allows(scheme, host)) return null;
        String tail = rest.substring(end);
        String path = cleanPath(tail.startsWith("/") ? tail : "/" + tail);
        return path == null ? null : new Address(scheme, host, port, path);
    }

    /** Lower-case host, or null. A host that looks like a number must be four plain decimal parts. */
    private static String host(String s) {
        if (s.startsWith("[")) return six(s) ? s.toLowerCase(Locale.ROOT) : null;
        if (s.isEmpty() || s.length() > 253) return null;
        String[] labels = s.split("\\.", -1);
        for (String l : labels) {
            if (l.isEmpty() || l.length() > 63 || l.startsWith("-") || l.endsWith("-")) return null;
            for (int i = 0; i < l.length(); i++) {
                char c = l.charAt(i);
                if (!letter(c) && !digit(c) && c != '-' && c != '_') return null;
            }
        }
        // Other programs read 127.1, 0x7f000001 and 2130706433 as numbers, so such names are refused.
        if (digit(labels[labels.length - 1].charAt(0)) && four(s) == null) return null;
        return s.toLowerCase(Locale.ROOT);
    }

    private static boolean six(String s) {
        if (!s.endsWith("]") || s.length() > 47) return false;
        String in = s.substring(1, s.length() - 1);
        int gap = in.indexOf("::");
        if (gap >= 0 && in.indexOf("::", gap + 1) >= 0) return false;
        int groups = 0;
        String[] sides = gap < 0 ? new String[] { in } : new String[] { in.substring(0, gap), in.substring(gap + 2) };
        for (String side : sides) {
            if (side.isEmpty() && gap >= 0) continue;
            for (String g : side.split(":", -1)) {
                if (g.isEmpty() || g.length() > 4) return false;
                for (int i = 0; i < g.length(); i++) if (hex(g.charAt(i)) < 0) return false;
                groups++;
            }
        }
        return gap < 0 ? groups == 8 : groups < 8;
    }

    /** The four parts of a plain decimal IPv4 number, or null. */
    private static int[] four(String s) {
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) return null;
        int[] n = new int[4];
        for (int i = 0; i < 4; i++) {
            n[i] = number(parts[i], 3, 255);
            if (n[i] < 0 || parts[i].length() > 1 && parts[i].charAt(0) == '0') return null;
        }
        return n;
    }

    static boolean privateNumber(String host) {
        int[] n = four(host);
        return n != null && (n[0] == 10 || n[0] == 172 && n[1] >= 16 && n[1] <= 31 || n[0] == 192 && n[1] == 168);
    }

    /** Plain decimal digits only, or -1. */
    private static int number(String s, int maxDigits, int max) {
        if (s.isEmpty() || s.length() > maxDigits) return -1;
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (!digit(s.charAt(i))) return -1;
            n = n * 10 + s.charAt(i) - '0';
        }
        return n <= max ? n : -1;
    }

    /** Percent-encodes what needs it, removes dot parts, and refuses backslashes and control characters. */
    private static String cleanPath(String s) {
        StringBuilder b = new StringBuilder();
        for (byte raw : s.getBytes(StandardCharsets.UTF_8)) {
            int c = raw & 0xff;
            if (c < 0x20 || c == 0x7f || c == '\\') return null;
            if (c > 0x7f || c == ' ' || "\"<>^`{|}".indexOf(c) >= 0) percent(b, c);
            else b.append((char) c);
        }
        for (int i = b.indexOf("%"); i >= 0; i = b.indexOf("%", i + 1))
            if (i + 2 >= b.length() || hex(b.charAt(i + 1)) < 0 || hex(b.charAt(i + 2)) < 0) b.insert(i + 1, "25");
        String all = b.toString(), query = "";
        int q = all.indexOf('?');
        if (q >= 0) {
            query = all.substring(q);
            all = all.substring(0, q);
        }
        List<String> out = new ArrayList<>();
        String[] parts = all.split("/", -1);
        for (int i = 1; i < parts.length; i++) {
            boolean last = i == parts.length - 1;
            if (parts[i].equals("..")) {
                if (!out.isEmpty()) out.remove(out.size() - 1);
                if (last) out.add("");
            } else if (parts[i].equals(".")) {
                if (last) out.add("");
            } else out.add(parts[i]);
        }
        StringBuilder p = new StringBuilder();
        for (String o : out) p.append('/').append(o);
        if (p.length() == 0) p.append('/');
        return p.append(query).toString();
    }

    /** Words for a search address, as UTF-8 percent codes. */
    static String encode(String words) {
        StringBuilder b = new StringBuilder();
        for (byte raw : words.getBytes(StandardCharsets.UTF_8)) {
            int c = raw & 0xff;
            if (c < 0x80 && (letter((char) c) || digit((char) c) || "-._~".indexOf(c) >= 0)) b.append((char) c);
            else percent(b, c);
        }
        return b.toString();
    }

    private static void percent(StringBuilder b, int c) {
        b.append('%').append("0123456789ABCDEF".charAt(c >> 4)).append("0123456789ABCDEF".charAt(c & 15));
    }

    // Character.isDigit and isLetter also accept digits and letters of other scripts.
    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    private static boolean letter(char c) { return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'; }

    private static int hex(char c) {
        return digit(c) ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
    }
}
