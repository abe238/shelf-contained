package io.github.abe238.reader;

import static org.junit.Assert.*;

import android.media.MediaPlayer;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The player of the release against a MediaPlayer that does only what the test says. There is no sound: the Android classes here are the empty ones for tests. */
public class ClipPlayerTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();

    private final List<String> heard = new ArrayList<>();
    private Fake now;
    private boolean startThrows, prepareThrows;

    private final class Fake extends MediaPlayer {
        OnPreparedListener prepared;
        OnCompletionListener completed;
        OnErrorListener failed;
        int released;

        @Override public void setOnPreparedListener(OnPreparedListener l) { prepared = l; }
        @Override public void setOnCompletionListener(OnCompletionListener l) { completed = l; }
        @Override public void setOnErrorListener(OnErrorListener l) { failed = l; }
        @Override public void prepareAsync() { if (prepareThrows) throw new IllegalStateException(); }
        @Override public void start() { if (startThrows) throw new IllegalStateException(); }
        @Override public int getDuration() { return 2500; }
        @Override public void release() { released++; }
    }

    private final ClipPlayer player = new ClipPlayer() {
        @Override MediaPlayer make() { return now = new Fake(); }
    };

    private void play() throws Exception {
        File clip = new File(dir.getRoot(), "a.mp3");
        clip.createNewFile();
        player.play(clip, new CloudVoice.Heard() {
            @Override public void started(long ms) { heard.add("started " + ms); }
            @Override public void done() { heard.add("done"); }
            @Override public void broken() { heard.add("broken"); }
        });
    }

    @Test public void playsToTheEnd() throws Exception {
        play();
        now.prepared.onPrepared(now);
        now.completed.onCompletion(now);
        now.completed.onCompletion(now);
        now.failed.onError(now, 1, 1);
        assertEquals(Arrays.asList("started 2500", "done"), heard);
        assertEquals(1, now.released);
    }

    @Test public void aStartThatThrowsIsABrokenClip() throws Exception {
        startThrows = true;
        play();
        now.prepared.onPrepared(now);
        now.failed.onError(now, 1, 1);
        assertEquals(Arrays.asList("broken"), heard);
        assertEquals(1, now.released);
    }

    @Test public void otherErrorsAreToldOnce() throws Exception {
        prepareThrows = true;
        play();
        assertEquals(Arrays.asList("broken"), heard);
        heard.clear();
        prepareThrows = false;
        play();
        now.failed.onError(now, 1, 1);
        now.completed.onCompletion(now);
        now.prepared.onPrepared(now);
        assertEquals(Arrays.asList("broken"), heard);
    }

    @Test public void afterCloseNothingIsHeard() throws Exception {
        play();
        player.close();
        now.prepared.onPrepared(now);
        now.completed.onCompletion(now);
        now.failed.onError(now, 1, 1);
        assertTrue(heard.isEmpty());
    }
}
