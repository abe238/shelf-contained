package io.github.abe238.reader.net;

import java.util.ArrayList;
import java.util.List;

/** One page of a catalog, without anything specific to OPDS 1.2. Addresses are absolute; some may be on other sites. */
final class Feed {
    String title = "";
    /** The next page, or null. */
    Address next;
    /** How to search, or null. */
    Search search;
    final List<Entry> entries = new ArrayList<>();

    static final class Entry {
        String id = "", title = "", author = "", note = "";
        /** Where a tap leads: another list, or for a book without files the page that has them. */
        Address to;
        /** True for a book, even when its files are not known yet. */
        boolean book;
        final List<File> files = new ArrayList<>();
    }

    static final class File {
        String label = "";
        Address at;
        long size;
    }

    /** Either a ready template, or the address of a description that holds one. Both belong to the page at base. */
    static final class Search {
        Address base;
        String template;
        Address description;
    }
}
