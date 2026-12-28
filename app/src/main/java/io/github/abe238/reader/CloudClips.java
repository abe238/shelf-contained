package io.github.abe238.reader;

import io.github.abe238.reader.net.Cloud;

import java.io.File;

/** The clips of the Google voice, for ClipVoice. */
final class CloudClips implements ClipVoice.Source {
    /** In UTF-16 units. Three bytes each at most, so a piece stays well below the 5000 bytes of a request. */
    static final int LIMIT = 1200;

    private final Cloud cloud;
    private final String book;
    private volatile Cloud.Reading reading;  // Made on main. end() comes from any thread.
    private volatile boolean over;

    CloudClips(Cloud cloud, String book) {
        this.cloud = cloud;
        this.book = book;
    }

    @Override public void open(String lang, Speaker.Opened done) {
        Cloud.Reading r = reading = cloud.begin(book);
        if (over) r.end();  // end() came in between, and may have found no reading.
        else r.voice(lang, (code, voice) -> done.result(code, voice, LIMIT));
    }

    @Override public void clip(String text, Cloud.Clip to) { reading.clip(text, to); }
    @Override public ClipVoice.Early early(String text) { return null; }  // Google sends a clip whole.
    @Override public void broken(File clip) { reading.broken(clip); }
    @Override public boolean spare() { return true; }

    @Override public void end() {
        over = true;
        Cloud.Reading r = reading;
        if (r != null) r.end();
    }
}
