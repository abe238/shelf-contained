package io.github.abe238.reader.net;

import static org.junit.Assert.*;
import org.junit.Test;

public class AddressTest {
    private static String typed(String s) {
        Address a = Address.typed(s, Address.RULES);
        return a == null ? null : a.toString();
    }

    private static void refused(String... all) {
        for (String s : all) assertNull(s, typed(s));
    }

    @Test public void homeAddresses() {
        assertEquals("http://192.168.0.20:8083/", typed("192.168.0.20:8083"));
        assertEquals("http://192.168.0.20:8083/opds", typed("  http://192.168.0.20:8083/opds "));
        assertEquals("http://10.0.0.0/", typed("HTTP://10.0.0.0"));
        assertEquals("http://172.16.0.1/", typed("172.16.0.1:80"));
        assertEquals("http://172.31.255.255/", typed("172.31.255.255"));
        assertTrue(Address.typed("192.168.0.20", Address.RULES).home());
        assertEquals("https://192.168.0.20/", typed("https://192.168.0.20"));
    }

    @Test public void plainHttpIsOnlyForPrivateNumbers() {
        refused("http://books.example.com", "http://localhost:8083", "http://192.0.2.5", "http://127.0.0.1", "http://169.254.1.1",
            "http://224.0.0.1", "http://0.0.0.0", "http://172.15.0.1", "http://172.32.0.1", "http://192.169.0.1", "http://11.0.0.1",
            "http://[::1]/", "http://[fe80::1]", "http://[::ffff:192.168.0.1]", "http://192.168.0.20.example.com");
    }

    @Test public void oddNumbersAreRefused() {
        refused("http://192.168.0.020", "http://0300.0250.0.1", "http://0xC0A80014", "http://0xC0.0xA8.0.0x14", "http://3232235540",
            "http://192.168.20", "http://192.168.0.20.", "http://192.168.0.256", "http://192.168.0.1.1", "http://192.168..1",
            "http://192.168.0.+1", "http://192.168.0.-1", "http://192.168.0. 1", "https://127.1", "https://0x7f000001", "https://2130706433",
            "https://example.0x7f", "http://192.168.0.\u0661", "http://\uff11\uff19\uff12.168.0.1", "http://192\u3002168\u30020\u30021",
            "http://192.168.0.20%2e", "http://192.168.0.%32");
    }

    @Test public void tricksAreRefused() {
        refused("", "   ", null, "http://", "https://", "https:///opds", "https:example.com", "ftp://example.com", "javascript:alert(1)", "file:///etc/hosts",
            "content://books/1", "https://reader@example.com", "http://192.168.0.20@example.com", "http://example.com@192.168.0.20",
            "http://192.168.0.20\\@example.com", "https://example.com\\.example.org", "https:\\\\example.com", "http:/\\192.168.0.20",
            "https://example.com/a\\b", "https://example.com/a\nb", "https://exam\tple.com", "https://example.com/\u0000x",
            "https://example.com/#part", "https://example.com.", "https://.example.com", "https://-a.example.com", "https://a b.example.com",
            "https://ex\u00e4mple.com", "https://example.com:0", "https://example.com:65536", "https://example.com:-1", "https://example.com:",
            "https://example.com:+80", "https://example.com:080000", "https://example.com:80:80", "https://example.com:\u0668\u0660",
            "https://[::1", "https://[]", "https://[::1%25eth0]", "https://[1::2::3]", "https://[1:2:3]", "https://[12345::]", "https://[::1]x");
    }

    @Test public void webAddresses() {
        assertEquals("https://books.example.com/", typed("books.example.com"));
        assertEquals("https://books.example.com:8443/opds", typed("Books.Example.COM:8443/opds"));
        assertEquals("https://books.example.com/", typed("https://books.example.com:443"));
        assertEquals("https://books.example.com/Opds?a=B", typed("HTTPS://books.example.com/Opds?a=B"));
        assertEquals("https://[2001:db8::1]:8443/", typed("https://[2001:DB8::1]:8443"));
        assertEquals("https://192.0.2.5/", typed("192.0.2.5"));
        assertEquals("https://example.com:443", Address.typed("example.com", Address.RULES).origin());
        assertEquals("example.com", Address.typed("example.com", Address.RULES).authority());
    }

    private static String link(String base, String href) {
        Address a = Address.typed(base, Address.RULES).link(href, Address.RULES);
        return a == null ? null : a.toString();
    }

    @Test public void links() {
        String b = "https://example.com/opds/new?offset=30";
        assertEquals("https://example.com/opds/new?offset=60", link(b, "?offset=60"));
        assertEquals("https://example.com/opds/hot", link(b, "hot"));
        assertEquals("https://example.com/hot", link(b, "../hot"));
        assertEquals("https://example.com/x", link(b, "../../../x"));
        assertEquals("https://example.com/opds/", link(b, "."));
        assertEquals("https://example.com/a/b?c=../d", link(b, "/a/./b?c=../d#e"));
        assertEquals("https://example.com/opds?", link(b, "/opds?"));
        assertEquals("https://other.example.com/x", link(b, "//other.example.com/x"));
        assertEquals("https://example.com/a%20b/%C3%A4?q=%7Bx%7D", link(b, "/a b/\u00e4?q={x}"));
        assertEquals("https://example.com/100%25/%41", link(b, "/100%/%41"));
        for (String bad : new String[] { "", " ", "#top", "data:image/png;base64,AA", "javascript:1", "http://example.com/x", "/a\\b", "//a@b/", "\\\\other.example.com/x" })
            assertNull(bad, link(b, bad));
        assertNull(link("http://192.168.0.20/opds", "http://192.0.2.5/x"));
    }

    @Test public void words() {
        assertEquals("a%20b%26c%3D%22%C3%A9%22%2B%23%2F%3F", Address.encode("a b&c=\"\u00e9\"+#/?"));
    }
}
