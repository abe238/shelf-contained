package io.github.abe238.reader;

import static org.junit.Assert.*;

import android.media.AudioAttributes;
import android.media.MediaPlayer;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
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
    private long from;
    private boolean startThrows, prepareThrows, releaseThrows, sourceThrows, gone;
    private final List<String> order = new ArrayList<>();

    private final class Fake extends MediaPlayer {
        OnPreparedListener prepared;
        OnCompletionListener completed;
        OnErrorListener failed;
        OnSeekCompleteListener sought;
        int position;
        int released;

        @Override public void setOnPreparedListener(OnPreparedListener l) { prepared = l; }
        @Override public void setOnCompletionListener(OnCompletionListener l) { completed = l; }
        @Override public void setOnErrorListener(OnErrorListener l) { failed = l; }
        @Override public void setDataSource(FileDescriptor f) throws IOException { order.add("source"); if (sourceThrows) throw new IOException(); }
        @Override public void setAudioAttributes(AudioAttributes a) { order.add("attributes"); }
        @Override public void prepareAsync() { if (prepareThrows) throw new IllegalStateException(); }
        @Override public void start() { order.add("start"); if (startThrows) throw new IllegalStateException(); }
        @Override public void setOnSeekCompleteListener(OnSeekCompleteListener l) { sought = l; }
        @Override public void seekTo(int ms) { order.add("seek " + ms); position = ms; }
        @Override public int getCurrentPosition() { if (released > 0) throw new IllegalStateException(); return position; }
        @Override public int getDuration() { return 2500; }
        @Override public void release() { released++; if (releaseThrows) throw new IllegalStateException(); }
    }

    private final ClipPlayer player = new ClipPlayer() {
        @Override MediaPlayer make() { return now = new Fake(); }
    };

    private void play() throws Exception {
        File clip = new File(dir.getRoot(), "a.mp3");
        if (!gone) clip.createNewFile();
        player.play(clip, from, new ClipVoice.Heard() {
            @Override public void started(long ms, long from) { heard.add("started " + ms + (from > 0 ? " at " + from : "")); }
            @Override public void done() { heard.add("done"); }
            @Override public void broken() { heard.add("broken"); }
            @Override public void failed() { heard.add("failed"); }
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

    @Test public void aStartThatThrowsLeavesTheFile() throws Exception {
        startThrows = true;
        play();
        now.prepared.onPrepared(now);
        now.failed.onError(now, 1, 1);
        assertEquals(Arrays.asList("failed"), heard);
        assertEquals(1, now.released);
    }

    @Test public void otherErrorsAreToldOnce() throws Exception {
        prepareThrows = true;
        play();
        assertEquals(Arrays.asList("failed"), heard);
        assertEquals(Arrays.asList("source", "attributes"), order);
        heard.clear();
        prepareThrows = false;
        play();
        now.failed.onError(now, 1, 1);
        now.completed.onCompletion(now);
        now.prepared.onPrepared(now);
        assertEquals(Arrays.asList("broken"), heard);
    }

    /** Only an error about the sound itself may cost the clip. */
    @Test public void whatSaysNothingAboutTheFileLeavesIt() throws Exception {
        int[][] other = { { MediaPlayer.MEDIA_ERROR_SERVER_DIED, 0 }, { 1, MediaPlayer.MEDIA_ERROR_IO }, { 1, MediaPlayer.MEDIA_ERROR_TIMED_OUT } };
        int[][] file = { { 1, MediaPlayer.MEDIA_ERROR_MALFORMED }, { 1, MediaPlayer.MEDIA_ERROR_UNSUPPORTED }, { 1, Integer.MIN_VALUE } };
        for (int[] e : other) { play(); now.failed.onError(now, e[0], e[1]); }
        for (int[] e : file) { play(); now.failed.onError(now, e[0], e[1]); }
        sourceThrows = true;
        play();
        gone = true;
        assertTrue(new File(dir.getRoot(), "a.mp3").delete());
        play();
        assertEquals(Arrays.asList("failed", "failed", "failed", "broken", "broken", "broken", "broken", "failed"), heard);
    }

    @Test public void aReleaseThatThrowsChangesNothing() throws Exception {
        releaseThrows = true;
        play();
        now.prepared.onPrepared(now);
        now.completed.onCompletion(now);
        assertEquals(Arrays.asList("started 2500", "done"), heard);
        player.close();
    }

    @Test public void afterCloseNothingIsHeard() throws Exception {
        play();
        player.close();
        now.prepared.onPrepared(now);
        now.completed.onCompletion(now);
        now.failed.onError(now, 1, 1);
        assertTrue(heard.isEmpty());
    }

    @Test public void goesOnInTheMiddleAndIsSilentUntilItIsThere() throws Exception {
        from = 1700;
        play();
        assertEquals("before it plays, the place is the one it was given", 1700, player.at());
        now.prepared.onPrepared(now);
        assertEquals("not a sound from the wrong place", Arrays.asList("source", "attributes", "seek 1700"), order);
        assertTrue(heard.isEmpty());
        assertEquals(1700, player.at());
        now.sought.onSeekComplete(now);
        now.sought.onSeekComplete(now);
        assertEquals("told once", Arrays.asList("started 2500 at 1700"), heard);
        now.position = 1950;
        assertEquals(1950, player.at());
        player.close();
        assertEquals(-1, player.at());
    }

    @Test public void aPlaceBehindTheEndIsTheBeginning() throws Exception {
        from = 2500;
        play();
        now.prepared.onPrepared(now);
        assertEquals(Arrays.asList("started 2500"), heard);
    }

    @Test public void aStopWhileItMovesIsSilent() throws Exception {
        from = 100;
        play();
        now.prepared.onPrepared(now);
        player.close();
        now.sought.onSeekComplete(now);
        assertEquals(Arrays.asList("source", "attributes", "seek 100"), order);
        assertTrue(heard.isEmpty());
    }
}
