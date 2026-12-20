package io.github.abe238.reader.net;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The built-in source. Its feeds are Atom, but books are marked as lists and one book is several entries. */
final class Gutenberg {
    static final String ID = "gutenberg", NAME = "Project Gutenberg", HOST = "www.gutenberg.org";
    static final Collection<String> ORIGINS = Arrays.asList("https://www.gutenberg.org:443", "https://gutenberg.org:443");
    private static final String SEARCH = "https://www.gutenberg.org/ebooks/search.opds/?query=";
    private static final Pattern BOOK = Pattern.compile("/ebooks/([0-9]{1,9})\\.opds");

    private Gutenberg() {}

    static Address search(String words) { return Address.typed(SEARCH + Address.encode(words), Address.RULES); }

    /** The book number of a detail page, or null for any other page. */
    static String number(Address a) {
        Matcher m = BOOK.matcher(a.path);
        return m.matches() ? m.group(1) : null;
    }

    /** Search results: books only, without the rows that lead to subjects and authors. */
    static Feed results(Feed page) {
        Feed out = new Feed();
        out.title = page.title;
        out.next = page.next != null && page.next.path.startsWith("/ebooks/search.opds/") ? page.next : null;
        for (Feed.Entry e : page.entries) {
            String n = e.to == null || !ORIGINS.contains(e.to.origin()) ? null : number(e.to);
            if (n == null) continue;
            e.id = n;
            e.book = true;
            // The text line is the author. A book without one shows how often it was downloaded.
            e.author = e.note.matches("[0-9.,]+ downloads?") ? "" : e.note;
            e.note = "";
            out.entries.add(e);
        }
        return out;
    }

    /** The page of one book: one entry with every EPUB file, the smallest first. */
    static Feed book(Feed page, String number, String title, String author) {
        Feed out = new Feed();
        Feed.Entry book = new Feed.Entry();
        book.id = number;
        book.title = title;
        book.author = author;
        for (Feed.Entry e : page.entries) {
            for (Feed.File f : e.files) {
                if (!ORIGINS.contains(f.at.origin())) continue;
                if (f.at.path.endsWith(".noimages")) f.label = "No pictures";
                else if (f.at.path.endsWith(".epub3.images")) f.label = "With pictures";
                else if (f.at.path.endsWith(".epub.images")) f.label = "With pictures, for older readers";
                book.files.add(f);
            }
        }
        Collections.sort(book.files, new Comparator<Feed.File>() {
            @Override public int compare(Feed.File a, Feed.File b) {
                return Long.compare(a.size == 0 ? Long.MAX_VALUE : a.size, b.size == 0 ? Long.MAX_VALUE : b.size);
            }
        });
        book.book = !book.files.isEmpty();
        if (!book.book) book.note = "No EPUB";
        out.title = title;
        out.entries.add(book);
        return out;
    }
}
