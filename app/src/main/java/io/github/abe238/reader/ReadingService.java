package io.github.abe238.reader;

import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * Keeps the app awake while the voice of the device reads, so it goes on with the screen off. It reads nothing itself: the page still asks for the
 * sentences, and Speaker holds the session. It starts at Play, while the app is on the screen, and is over with the session. It shows Stop on the lock
 * screen and hears the button of headphones. Neither can start a reading, so no sound begins by itself. The lock screen never names the book.
 * Known limit: in deep sleep (Doze) Android 6 disables the lock of the app that was last on the screen. There the lock that Android itself holds for sound
 * does the work. It ends about 3 seconds after the last sound, so a longer pause can last until the device wakes. The way out would be a process of its own.
 * Main thread, but for the clock.
 */
public final class ReadingService extends Service {
    private static final String STOP = "stop", CHANNEL = "reading";
    /** The lock lasts a little longer than a look at the clock, so nothing that hangs can keep the device awake. The page gets a moment to store the place. */
    private static final int LOOK_MS = 10_000, LOCK_MS = 60_000, STORE_MS = 5_000;

    private static ReadingService on;

    private Speaker speaker;
    private MediaSession session;
    private HandlerThread thread;
    private PowerManager.WakeLock lock;
    private int newest;

    /** False when Android does not allow it. The reading then ends with the screen. */
    static boolean start(Context c) {
        Intent i = new Intent(c, ReadingService.class);
        // Not startForegroundService: Play comes from the screen, so this is allowed, and Android does not end the app when the speech engine keeps the main thread busy.
        try { return c.startService(i) != null; }
        catch (IllegalStateException | SecurityException refused) { return false; }
    }

    /** The session is over. */
    static void over() { if (on != null) on.end(); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        newest = id;
        Speaker now = MainActivity.speaking();
        if (i != null && STOP.equals(i.getAction())) {
            if (now != null) now.stop("remote");
            if (speaker == null) stopSelf(id);
            return START_NOT_STICKY;
        }
        if (speaker == null) begin(now);
        try { startForeground(1, notification()); }
        catch (RuntimeException refused) { end(); return START_NOT_STICKY; }
        if (now == null || !now.dark()) end(); else { speaker = now; now.held(true); }
        return START_NOT_STICKY;
    }

    private void begin(Speaker now) {
        on = this;
        speaker = now;
        thread = new HandlerThread("reading");
        thread.start();
        Handler clock = new Handler(thread.getLooper());
        session = new MediaSession(this, "reading");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        // On the clock's thread, so Stop is heard although the main thread waits for the speech engine.
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPause() { if (now != null) now.stop("remote"); }
            @Override public void onStop() { onPause(); }
        }, clock);
        session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP)
            .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1).build());
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, getString(R.string.reading)).build());
        session.setActive(true);
        PowerManager.WakeLock l = lock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "shelf:reading");
        l.setReferenceCounted(false);
        clock.post(new Runnable() {
            @Override public void run() {
                // It looks on when there is nothing to read, because another Play may be on its way. And it lets go itself: the lock counts its time on the main thread, which can hang.
                if (now != null && now.dark()) { l.acquire(LOCK_MS); now.tick(); } else if (l.isHeld()) l.release();
                clock.postDelayed(this, LOOK_MS);
            }
        });
    }

    private void end() {
        if (speaker != null) speaker.held(false);
        speaker = null;
        if (session != null) {
            session.release();
            thread.quitSafely();
            lock.acquire(STORE_MS);
            session = null;
        }
        stopForeground(true);
        on = null;
        stopSelf(newest);  // Not when another start is on its way.
    }

    /** The app was swiped away. */
    @Override public void onTaskRemoved(Intent i) { if (speaker != null) speaker.stop("screen"); }

    @Override public void onDestroy() { if (session != null) end(); super.onDestroy(); }

    @SuppressWarnings("deprecation")  // Android before 8 has no channels.
    private Notification notification() {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? Oreo.builder(this) : new Notification.Builder(this);
        PendingIntent open = PendingIntent.getActivity(this, 0, getPackageManager().getLaunchIntentForPackage(getPackageName()), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, ReadingService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return b.setSmallIcon(R.drawable.reading).setContentTitle(getString(R.string.reading)).setContentText(getString(R.string.app_name))
            .setContentIntent(open).setVisibility(Notification.VISIBILITY_PUBLIC).setShowWhen(false).setOngoing(true)
            .addAction(new Notification.Action.Builder(R.drawable.stop, getString(R.string.stop), stop).build())
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0)).build();
    }

    /** A class of its own, because older Android does not know what is in it. */
    @TargetApi(26) private static final class Oreo {
        static Notification.Builder builder(Context c) {
            c.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.reading), NotificationManager.IMPORTANCE_LOW));
            return new Notification.Builder(c, CHANNEL);
        }
    }
}
