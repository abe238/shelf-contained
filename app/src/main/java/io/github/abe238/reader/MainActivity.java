package io.github.abe238.reader;

import android.Manifest;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Insets;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import io.github.abe238.reader.net.Cloud;
import io.github.abe238.reader.net.Online;
import io.github.abe238.reader.net.Platform;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MainActivity extends Activity {
    private static final String HOST = "reader.local";
    private static final int OLDEST_WEBVIEW = 60, PICK = 1, READ_FILES = 2, SAVE_BACKUP = 3, PICK_BACKUP = 4, MAX_BACKUP = 4 << 20;
    // The same rules as in index.html. Here they also cover every other answer.
    private static final String RULES = "default-src 'none'; script-src https://reader.local/app/; style-src https://reader.local/app/ 'unsafe-inline'; "
        + "font-src https://reader.local/app/; img-src https://reader.local data:; connect-src https://reader.local; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";

    // One for the whole app, because an import goes on while Android closes this screen and makes a new one.
    static Shelf shelf;
    private static Importer importer;
    static Online online;
    static Cloud cloud;  // The Google voice. Off until the person turns it on.
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    static final AtomicInteger adding = new AtomicInteger();
    private static final List<String> news = new ArrayList<>();  // Import results the page has not heard yet. Main thread only.
    private static String link;  // The address of a book another app handed over, until the page can hear it. Main thread only.
    private static Uri backupTo;  // The place chosen for a backup, until the page sends the text. Main thread only.
    private static volatile byte[] backupIn;  // The backup chosen last, until the page reads it.
    private static volatile int backupKey;  // Says which one it is, because a slow one can arrive after the person chose another.
    private static String backupNews;  // What the page has not heard yet about a backup. Main thread only.
    private static volatile MainActivity live;

    SharedPreferences prefs;
    private static final long WARN_AGAIN = 60000;
    volatile float room = -1;
    private WebView web;
    private FrameLayout root;
    private View warmth;
    private boolean ready;
    private Book book;
    private volatile String bookId = "";
    private volatile PdfBook pdf;  // Instead of book, when a PDF is open.
    private static final AtomicInteger opened = new AtomicInteger();  // One count for all screens, so that a new page never takes an old answer for its own.
    private volatile int searchToken;
    GoogleWindows google;
    Speaker speaker;  // Reads aloud. Starts nothing until the page asks.
    private List<Uri> asked;  // file: addresses that wait for permission.
    private boolean askedOpen;

    static void log(String what, Throwable t) { if (BuildConfig.DEBUG) Log.w("Reader", what, t); }

    /** Calls a function of the page, if it is there. */
    static void tell(String fn, String args) {
        MainActivity a = live;
        if (a == null || a.web == null) return;
        String js = "window." + fn + "&&" + fn + "(" + args.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029") + ")";
        a.runOnUiThread(() -> { if (a.web != null) a.web.evaluateJavascript(js, null); });
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("reader", MODE_PRIVATE);
        if (chrome(this) < OLDEST_WEBVIEW) { tooOld(); return; }
        if (live != null) live.closePdf();  // Two screens for a moment must not share the process that draws.
        live = this;
        if (shelf == null) {
            shelf = new Shelf(getFilesDir());
            Context app = getApplicationContext();
            importer = new Importer(shelf, new Pictures(), f -> PdfBook.look(PdfBook.pages(app, f, true)), new File(getFilesDir(), "incoming"));
            online = Platform.online(getApplicationContext(), new Net(), new Incoming());
            cloud = Platform.cloud(getApplicationContext(), online);
            worker.execute(() -> {
                if (shelf.recover()) tell("onLibrary", "");
                List<String> books = shelf.ids();
                if (books != null) cloud.sweep(books);
            });
        }
        root = new FrameLayout(this);
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true);  // Older WebViews do not turn it on by themselves.
        web = new WebView(this);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        // No selection of the browser's own, except in a text box, where holding brings up Paste.
        web.setOnLongClickListener(v -> web.getHitTestResult().getType() != WebView.HitTestResult.EDIT_TEXT_TYPE);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true);
        s.setTextZoom(100);
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                if (BuildConfig.DEBUG) Log.i("Reader", m.message() + " @" + m.lineNumber());
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(this), "Native");
        google = new GoogleWindows(this, cloud);
        // Debug builds have a DeviceVoice and a ClipPlayer of their own, without sound.
        speaker = new Speaker((e, how) -> how == Speaker.PLAIN ? new DeviceVoice(this, e)
                : how == Speaker.DEVICE || !cloud.on() ? new ClipVoice(new DeviceClips(this, e), ClipVoice.NONE, new ClipPlayer(), e, MAIN)
                : new ClipVoice(new CloudClips(cloud, bookId), new SoundGuard(this, e), new ClipPlayer(), e, MAIN),
            new Speaker.Sink() {
                @Override public void event(String json) { main.post(() -> tell("onSpeech", json)); volume(); }  // Always behind the ones before it. What comes on the main thread would pass those of the speech thread.
                @Override public void changed() { main.post(MainActivity.this::serve); }
            }) { @Override long now() { return SystemClock.elapsedRealtime(); } };  // It counts on while the device sleeps.
        // A light amber layer over the page is far cheaper for a weak graphics chip than a CSS blend.
        warmth = new View(this);
        warmth.setClickable(false);
        root.addView(web);
        root.addView(warmth);
        paper();
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, in) -> {
                Insets i = in.getInsets(WindowInsets.Type.displayCutout() | WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        } else getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(flags -> {
            // The keyboard brings the navigation bar back. Hide it again once it is gone, or it covers the page.
            if ((flags & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0) fullScreen();
        });
        if (Build.VERSION.SDK_INT >= 30) {  // Android 9 and 10 keep the window out of the notch, because nothing here would.
            WindowManager.LayoutParams p = getWindow().getAttributes();
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(p);
        }
        if (Build.VERSION.SDK_INT >= 33) Back.listen(this);
        online.drop();  // Nobody is left to hear about what an earlier page started.
        web.loadUrl("https://" + HOST + "/app/index.html");
        // Android hands the same intent over again when it makes this screen anew, or when the app is opened from the recent ones.
        boolean seen = state != null && state.getBoolean("taken") || (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0;
        if (!seen) take(getIntent());
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putBoolean("taken", shelf != null); }

    @Override protected void onDestroy() {
        if (live == this) live = null;
        if (google != null) google.close();
        if (web != null) { closeBook(); web.destroy(); }
        super.onDestroy();
    }

    // ---- an Android System WebView from before 2017 cannot draw the page

    private static int chrome(Context c) {
        try {
            Matcher m = Pattern.compile("Chrome/(\\d{1,6})").matcher(WebSettings.getDefaultUserAgent(c));
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        } catch (RuntimeException none) { return 0; }  // There is no WebView at all.
    }

    private void tooOld() {
        int pad = (int) (32 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(pad, pad, pad, pad);
        box.setBackgroundColor(Color.rgb(0xf8, 0xf9, 0xf8));
        TextView say = new TextView(this);
        say.setText(R.string.old_webview);
        say.setTextSize(18);
        say.setTextColor(Color.rgb(0x1d, 0x23, 0x22));
        say.setGravity(Gravity.CENTER);
        say.setPadding(0, 0, 0, pad);
        Button again = new Button(this);
        again.setText(R.string.try_again);
        again.setOnClickListener(v -> recreate());
        box.addView(say);
        box.addView(again, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        setContentView(box);
    }

    // ---- the window

    /** The color around and behind the page, as the page was last time, so it does not start with a white flash. */
    void paper() {
        int c = "true".equals(prefs.getString("s:night", "")) ? Color.rgb(0x17, 0x11, 0x0d) : Color.rgb(0xf8, 0xf9, 0xf8);
        if (web != null) web.setBackgroundColor(c);
        root.setBackgroundColor(c);
    }

    void fullScreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsets.Type.systemBars());
        } else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && web != null) fullScreen();
    }

    void light(double bright, double warm) {
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.screenBrightness = bright < 0 ? -1f : (float) Math.max(0.01, Math.min(1, bright));
        getWindow().setAttributes(p);
        warmth.setBackgroundColor(Color.argb((int) (Math.max(0, Math.min(1, warm)) * 80), 255, 140, 30));
    }

    void awake(boolean on) {
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** Back on Android 13 and newer. A class of its own, because older ones do not know the interface. */
    @TargetApi(33) private static final class Back {
        static void listen(MainActivity a) {
            a.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, a::back);
        }
    }

    @SuppressLint("GestureBackNavigation")  // Still called below Android 13.
    @Override public void onBackPressed() { if (web == null) super.onBackPressed(); else back(); }

    private void back() {
        if (web == null) return;
        web.evaluateJavascript("window.back?back():false", handled -> { if (!"true".equals(handled)) moveTaskToBack(true); });
    }

    // ---- the volume buttons, when the person wants them to turn pages

    volatile boolean volumeTurns;
    private int heldKey;  // The volume button that is down and was taken from Android, or 0.

    @SuppressLint("RestrictedApi")
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k != KeyEvent.KEYCODE_VOLUME_UP && k != KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            heldKey = volumeTurns && web != null && !speaker.hasButtons() ? k : 0;
            if (heldKey != 0) web.evaluateJavascript("window.volumeKey?volumeKey(" + (k == KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1) + "):false", taken -> {
                // No book is open, or something lies over the page, so the button does what it always does.
                if ("true".equals(taken)) return;
                heldKey = 0;  // While it is held, too.
                ((AudioManager) getSystemService(AUDIO_SERVICE)).adjustSuggestedStreamVolume(
                    k == KeyEvent.KEYCODE_VOLUME_DOWN ? AudioManager.ADJUST_LOWER : AudioManager.ADJUST_RAISE, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
            });
        }
        return heldKey == k || super.dispatchKeyEvent(e);  // All of one press goes the same way, also when the reading begins or ends in the middle.
    }

    // ---- room light, for the automatic night mode

    private final SensorEventListener lux = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) {
            room = e.values[0];  // Kept, because in a steady room there is only one event and the page may not be ready for it.
            tell("onLight", "" + room);
        }
        @Override public void onAccuracyChanged(Sensor s, int a) { }
    };

    private void watchLight(boolean on) {
        SensorManager m = (SensorManager) getSystemService(SENSOR_SERVICE);
        m.unregisterListener(lux);
        Sensor s = m.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (on && s != null) m.registerListener(lux, s, SensorManager.SENSOR_DELAY_NORMAL);
    }

    private boolean inFront, gone;

    @Override protected void onResume() {
        super.onResume();
        inFront = true;
        if (gone) { gone = false; recreate(); }
        if (web != null) { web.onResume(); watchLight(true); }
    }

    @Override protected void onStart() {
        super.onStart();
        if (online != null) online.back();
        if (speaker != null) speaker.screen(true);
    }

    /** Nothing new connects while the app is off the screen. Only a piece that the Google voice has already sent may still arrive. A rotation is no reason to stop a download. */
    @Override protected void onStop() {
        if (speaker != null) speaker.screen(false);
        if (online != null && live == this && !isChangingConfigurations()) online.away();
        if (question != null) question.cancel();  // Its connection has ended.
        question = null;
        super.onStop();
    }

    @Override protected void onPause() {
        inFront = false;
        if (web != null) { web.evaluateJavascript("window.save&&save()", null); if (!speaker.goesOn()) web.onPause(); watchLight(false); }
        super.onPause();
    }

    // ---- books coming in

    void pageReady() { ready = true; showNews(); }

    /** apply() never says that a full device kept nothing. So a few seconds after the last change, one write waits for the answer. */
    void checkSaved() {
        saves.removeCallbacks(saveCheck);
        saves.postDelayed(saveCheck, 3000);
    }

    private static final Handler saves;
    static {
        HandlerThread t = new HandlerThread("saves");
        t.start();
        saves = new Handler(t.getLooper());
    }
    private static long saved, warned = -WARN_AGAIN;
    private final Runnable saveCheck = () -> {
        // A new number each time, because older Android answers yes without writing when nothing changed.
        if (prefs.edit().putLong("saved", ++saved + System.currentTimeMillis()).commit()) return;
        if (SystemClock.elapsedRealtime() - warned < WARN_AGAIN) return;
        warned = SystemClock.elapsedRealtime();
        runOnUiThread(() -> Toast.makeText(this, "Your place and notes could not be saved. The device may be full.", Toast.LENGTH_LONG).show());
    };

    private static void showNews() {
        MainActivity a = live;
        if (a == null || !a.ready) return;
        for (String s : news) tell("onAdded", s);
        news.clear();
        if (link != null) tell("onLink", JSONObject.quote(link));
        link = null;
        if (backupNews != null) tell("onBackup", backupNews);
        backupNews = null;
    }

    void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")  // Many apps give an EPUB another type. The importer looks inside.
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, PICK); }
        catch (ActivityNotFoundException x) { say(new JSONArray(), bad(new JSONArray(), "", "no_picker"), false); }
    }

    // ---- backup

    void saveBackup() {
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "shelf-contained-backup-" + day + ".json");
        try { startActivityForResult(i, SAVE_BACKUP); }
        catch (ActivityNotFoundException x) { backupNews("{\"saved\":false}"); }
    }

    void pickBackup() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(i, PICK_BACKUP); }
        catch (ActivityNotFoundException x) { backupNews("{\"picked\":false}"); }
    }

    /** The page may be new, because Android can close this screen while the person chooses. */
    private static void backupNews(String s) {
        backupNews = s;
        showNews();
    }

    void writeBackup(String text) {
        Uri to = backupTo;
        backupTo = null;
        Context app = getApplicationContext();
        if (to != null) new Thread(() -> writeBackup(app, to, text)).start();
    }

    private static void writeBackup(Context app, Uri to, String text) {
        boolean ok = false, empty = false;
        try (InputStream in = app.getContentResolver().openInputStream(to)) { empty = in.read() < 0; }
        catch (Exception x) { log("backup", x); }
        try {
            byte[] b = text.getBytes("UTF-8");
            try (OutputStream out = app.getContentResolver().openOutputStream(to, "wt")) { out.write(b); }
            // Some places say yes and keep only a part, or leave the end of an older file. Only what can be read again is saved.
            try (InputStream in = app.getContentResolver().openInputStream(to)) { ok = Arrays.equals(b, upTo(in, b.length + 1)); }
        } catch (Exception x) { log("backup", x); }
        // A new file that did not work goes away again. One that had something in it is not ours to delete.
        if (!ok && empty) try { DocumentsContract.deleteDocument(app.getContentResolver(), to); } catch (Exception x) { log("backup", x); }
        tellBackup("{\"saved\":" + ok + "}");
    }

    private static void readBackup(Context app, Uri from, int key) {
        byte[] b = null;
        try (InputStream in = app.getContentResolver().openInputStream(from)) { b = upTo(in, MAX_BACKUP + 1); }
        catch (Exception x) { log("backup", x); }
        synchronized (MainActivity.class) {
            if (key != backupKey) return;  // The person chose another one in the meantime.
            backupIn = b;
        }
        tellBackup("{\"picked\":" + (b != null) + ",\"key\":" + key + "}");
    }

    private static void tellBackup(String s) { new Handler(Looper.getMainLooper()).post(() -> backupNews(s)); }

    private static byte[] upTo(InputStream in, int most) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] part = new byte[16384];
        for (int n; out.size() < most && (n = in.read(part, 0, Math.min(part.length, most - out.size()))) >= 0; ) out.write(part, 0, n);
        return out.toByteArray();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == SAVE_BACKUP || request == PICK_BACKUP) {
            if (result != RESULT_OK || data == null || data.getData() == null) return;
            Uri u = data.getData();
            Context app = getApplicationContext();
            if (request == SAVE_BACKUP) {
                backupTo = u;
                backupNews("{\"chosen\":true}");
                return;
            }
            int key;
            synchronized (MainActivity.class) { key = ++backupKey; backupIn = null; }
            new Thread(() -> readBackup(app, u, key)).start();  // Not behind a large book that is coming in.
            return;
        }
        if (request != PICK || result != RESULT_OK || data == null || shelf == null) return;
        List<Uri> all = new ArrayList<>();
        ClipData c = data.getClipData();
        if (c != null) for (int i = 0; i < c.getItemCount(); i++) all.add(c.getItemAt(i).getUri());
        else all.add(data.getData());
        take(all, false);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (online != null) online.back();  // A shared link can arrive before onStart.
        setIntent(i);
        if (shelf != null) take(i);  // Also while there is no page. The next one hears about it.
    }

    @SuppressWarnings("deprecation")
    private void take(Intent i) {
        List<Uri> all = new ArrayList<>();
        try {
            CharSequence text = Intent.ACTION_VIEW.equals(i.getAction()) ? i.getDataString() : Intent.ACTION_SEND.equals(i.getAction()) && !i.hasExtra(Intent.EXTRA_STREAM) ? i.getCharSequenceExtra(Intent.EXTRA_TEXT) : null;
            // Without the part after #, and without the end of the sentence the link stands in.
            Matcher m = Pattern.compile("(?i)\\bhttps?://[^\\s#]{0,3999}[^\\s#.,;:!?)\\]'\"\u201d\u2019>]").matcher(text == null ? "" : text);
            if (Intent.ACTION_VIEW.equals(i.getAction()) ? m.lookingAt() : "text/plain".equals(i.getType()) && !i.hasExtra(Intent.EXTRA_STREAM)) {
                if (m.reset().find()) link = m.group(); else link = "";
                showNews();
                return;
            }
            if (Intent.ACTION_VIEW.equals(i.getAction())) all.add(i.getData());
            else if (Intent.ACTION_SEND.equals(i.getAction())) all.add((Uri) i.getParcelableExtra(Intent.EXTRA_STREAM));
            else if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
                List<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (l != null) for (Object o : l) if (o instanceof Uri) all.add((Uri) o);
            } else return;
        } catch (RuntimeException x) { log("intent", x); }  // Another app can put anything in there.
        take(all, Intent.ACTION_VIEW.equals(i.getAction()));
    }

    /** Adds books in the background. One that was opened from another app is also opened here. */
    private void take(List<Uri> all, boolean open) {
        boolean file = false;
        for (Uri u : all) if (u != null && "file".equals(u.getScheme())) file = true;
        if (file && Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            asked = all;
            askedOpen = open;
            requestPermissions(new String[] { Manifest.permission.READ_EXTERNAL_STORAGE }, READ_FILES);
            return;
        }
        add(all, open);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (code != READ_FILES || asked == null) return;
        List<Uri> all = asked;
        asked = null;
        add(all, askedOpen);
    }

    private void add(List<Uri> all, boolean open) {
        Context app = getApplicationContext();
        work(() -> {
            JSONArray ok = new JSONArray(), bad = new JSONArray();
            for (Uri u : all) {
                String name = name(app, u);
                InputStream in = null;
                String why = Importer.FAILED;
                try {
                    boolean file = u != null && "file".equals(u.getScheme());
                    if (file) why = "no_access";
                    if (file || u != null && "content".equals(u.getScheme())) in = app.getContentResolver().openInputStream(u);
                } catch (Exception | Error x) { log("no access", x); }
                if (in == null) { bad(bad, name, why); continue; }
                Importer.Result r = importer.add(in, name, "", true);
                if (r.good()) { ok.put(r.id); tell("onLibrary", ""); } else bad(bad, r.name, r.code);
            }
            say(ok, bad, open && all.size() == 1);
        });
    }

    void addSample() {
        Context app = getApplicationContext();
        work(() -> {
            JSONArray ok = new JSONArray(), bad = new JSONArray();
            try {
                Importer.Result r = importer.add(app.getAssets().open("sample.epub"), "The sample book", "");
                if (r.good()) ok.put(r.id); else bad(bad, "The sample book", r.code);
            } catch (IOException missing) { bad(bad, "The sample book", Importer.FAILED); }
            say(ok, bad, false);
        });
    }

    private static void work(Runnable r) {
        adding.incrementAndGet();
        tell("onLibrary", "");
        worker.execute(() -> {
            try { r.run(); } catch (Throwable t) { log("adding", t); } finally { adding.decrementAndGet(); tell("onLibrary", ""); }
        });
    }

    private static JSONArray bad(JSONArray to, String name, String code) {
        try { return to.put(new JSONObject().put("name", name).put("code", code)); } catch (JSONException never) { return to; }
    }

    /** Tells the page what became of the books, as soon as it can hear it. */
    private static void say(JSONArray ok, JSONArray bad, boolean open) {
        String s = "{\"ok\":" + ok + ",\"bad\":" + bad + ",\"show\":true,\"open\":" + (open && ok.length() == 1) + "}";
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { news.add(s); showNews(); });
    }

    /** The name another app gives a file. Only for people to read, never a path. */
    private static String name(Context c, Uri u) {
        String s = null;
        if (u != null && ContentResolver.SCHEME_CONTENT.equals(u.getScheme()))
            try (Cursor q = c.getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
                if (q != null && q.moveToFirst()) s = q.getString(0);
            } catch (Exception x) { log("name", x); }
        else if (u != null) s = u.getLastPathSegment();
        return s == null ? "" : Epub.cut(Book.clean(s));
    }

    // ---- the open book

    synchronized Book openBook(String id) throws IOException {
        speaker.book(false);
        reading(true);
        closePdf();
        if (book != null) book.close();
        book = null;
        bookId = "";
        book = new Epub(shelf.bookFile(id));
        bookId = id;
        speaker.book(true);
        return book;
    }

    synchronized void closeBook() {
        if (speaker != null) speaker.book(false);
        searchToken = -1;
        bookId = "";
        try { if (book != null) book.close(); } catch (IOException ignored) { }
        book = null;
        closePdf();
        reading(false);
    }

    private synchronized void closePdf() {
        if (pdf != null) pdf.close();
        pdf = null;
    }

    /** Returns the number that stands for this PDF in the addresses of its pages. The page hears through onPdf when it is open, or why it is not. */
    synchronized int openPdf(String id) {
        closeBook();
        reading(true);
        PdfBook p = pdf = new PdfBook(opened.incrementAndGet(), PdfBook.pages(this, shelf.pdfFile(id), false));
        p.open((code, count, b, none) -> {
            synchronized (this) {
                if (pdf != p) return;
                if (code != PdfPages.OK) closeBook();
            }
            tell("onPdf", "{\"t\":" + p.key + (code == PdfPages.OK ? ",\"pages\":" + count : ",\"fail\":\"" + PdfBook.why(code) + "\"") + "}");
        });
        return p.key;
    }

    /** While a book is open nothing may connect, except for the Google voice between Play and stop. True also stops every call. */
    private static void reading(boolean on) { if (on) online.readerOpened(); else online.readerClosed(); }

    void search(String query, int token) {
        Book e;
        synchronized (this) { e = book; }
        searchToken = token;
        if (e == null) return;
        new Thread(() -> {
            JSONArray hits = new JSONArray();
            int missed = 0;
            try {
                String q = Book.fold(query);
                for (int i = 0; i < e.spine.size() && hits.length() < 200 && token == searchToken && !q.isEmpty(); i++) {
                    String t;
                    try { t = Book.plain(e.text(e.spine.get(i).path)); } catch (Exception x) { missed++; continue; }
                    String f = Book.fold(t);
                    int n = 0;
                    for (int at = f.indexOf(q); at >= 0 && hits.length() < 200; at = f.indexOf(q, at + q.length()), n++) {
                        int a = Math.max(0, at - 45), z = Math.min(t.length(), at + q.length() + 60);
                        // Start and end on whole words.
                        while (a > 0 && a < at && t.charAt(a - 1) != ' ') a++;
                        while (z < t.length() && z > at + q.length() && t.charAt(z) != ' ') z--;
                        hits.put(new JSONObject().put("s", i).put("k", n).put("g", at / (double) Math.max(1, t.length()))
                            .put("a", t.substring(a, at)).put("m", t.substring(at, at + q.length())).put("z", t.substring(at + q.length(), z)));
                    }
                }
            } catch (Throwable x) { log("search", x); missed++; }
            if (token == searchToken) tell("onFound", token + "," + hits + "," + missed);
        }).start();
    }

    // ---- read aloud

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ClipVoice.Main MAIN = new ClipVoice.Main() {
        @Override public void execute(Runnable r) { if (Looper.myLooper() == Looper.getMainLooper()) r.run(); else main.post(r); }
        @Override public void after(long ms, Runnable r) { main.postDelayed(r, ms); }
    };

    /** The reading of the open app, for ReadingService. */
    static Speaker speaking() { MainActivity a = live; return a == null ? null : a.speaker; }

    private boolean served;

    /** A session came or went. The service follows it, and a page that nobody sees and nobody hears rests, once it has stored the place. */
    private void serve() {
        boolean dark = speaker.dark();
        if (dark == served) return;
        if (served = dark) { served = ReadingService.start(this); return; }
        ReadingService.over();
        main.postDelayed(() -> { if (!inFront && web != null && !speaker.goesOn()) web.onPause(); }, 3000);
    }

    int speakStart(String lang, int how) {
        int s = speaker.start(lang, how);
        volume();
        return s;
    }

    /** The volume keys change the volume of the voice from Play on, also between two pieces, and are Android's own again after it. */
    private void volume() { runOnUiThread(() -> setVolumeControlStream(speaker.active() ? AudioManager.STREAM_MUSIC : AudioManager.USE_DEFAULT_STREAM_TYPE)); }

    /** Opens the page of Android where a person picks the speech engine and its voice, or the first page of the settings. False when neither is there. */
    boolean chooseVoice() {
        for (String page : new String[] { "com.android.settings.TTS_SETTINGS", Settings.ACTION_SETTINGS })
            try { startActivity(new Intent(page)); return true; }
            catch (ActivityNotFoundException | SecurityException x) { log("settings", x); }
        return false;
    }

    // ---- outside

    boolean link(String name) {
        String to;
        switch (name) {
            case "gutenberg": to = "https://www.gutenberg.org/"; break;
            case "gutenberg-terms": to = "https://www.gutenberg.org/policy/terms_of_use.html"; break;
            case "standard": to = "https://standardebooks.org/ebooks"; break;
            case "archive": to = "https://archive.org/details/texts"; break;
            case "manybooks": to = "https://manybooks.net/"; break;
            case "libby": to = "https://libbyapp.com/"; break;
            case "sherpa": to = "https://f-droid.org/packages/org.woheller69.ttsengine/"; break;
            case "source": to = "https://github.com/abe238/shelf-contained"; break;
            default: return false;
        }
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(to)).addCategory(Intent.CATEGORY_BROWSABLE)); return true; }
        catch (ActivityNotFoundException x) { return false; }
    }

    /** Takes the answers and questions of the network part to whichever screen is there now. */
    private static final class Net implements Online.Listener {
        @Override public void answer(String token, String json) { tell("onNet", JSONObject.quote(token) + "," + json); }
        @Override public void ask(String host, boolean plain, boolean onward, Online.YesNo reply) {
            MainActivity a = live;
            if (a == null) reply.answer(false); else a.ask(host, plain, onward, reply);
        }
    }

    private static final class Incoming implements Online.BookSink {
        @Override public Online.ImportResult save(InputStream in, String name, String origin) {
            Importer.Result r = importer.add(in, name, origin);
            if (r.good()) tell("onLibrary", "");  // The page that asked for it may be gone.
            return new Online.ImportResult(r.code, r.id);
        }
        @Override public String find(String origin) { return shelf.find(origin); }
    }

    private AlertDialog question;  // Main thread only.

    /** Asks before the first connection to a place. Not part of the page, so nothing in a page can answer it. */
    private void ask(String host, boolean plain, boolean onward, Online.YesNo reply) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) { reply.answer(false); return; }
            if (question != null) question.cancel();
            question = new AlertDialog.Builder(this).setTitle(host.isEmpty() ? getString(R.string.ask_online) : getString(R.string.ask_connect, host)).setMessage(plain ? R.string.ask_plain : onward ? R.string.ask_onward : R.string.ask_safe)
                .setPositiveButton(host.isEmpty() ? R.string.turn_off : R.string.connect, (d, w) -> reply.answer(true))
                .setNegativeButton(R.string.not_now, (d, w) -> reply.answer(false))
                .setOnCancelListener(d -> reply.answer(false)).show();
        });
    }

    // ---- every request of the page is answered here

    private final class Client extends WebViewClient {
        /** Android ended the part that draws the page, for lack of memory. Without this it would end the whole app. The book is closed, so it cannot happen in a circle. */
        @Override @TargetApi(26) public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
            closeBook();
            awake(false);  // The page that held the screen on is gone.
            root.removeView(v);
            web = null;
            ready = false;  // News for the page, such as the place picked for a backup, waits for the next one.
            v.destroy();
            if (inFront) recreate(); else gone = true;  // In the background a new one would only use memory that is short.
            return true;
        }

        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
        @Override @SuppressWarnings("deprecation") public boolean shouldOverrideUrlLoading(WebView v, String url) { return true; }

        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            String path = r.getUrl().getPath(), id = bookId;
            try {
                if (HOST.equals(r.getUrl().getHost()) && path != null) {
                    if (path.equals("/app/index.html")) return reply("text/html", "UTF-8", front(), RULES);
                    if (path.startsWith("/pdf/")) return pdf(PdfBook.answer(pdf, path));
                    if (path.equals("/backup")) return backup(String.valueOf(r.getUrl().getQuery()));
                    if (path.startsWith("/app/") && !path.contains("..")) return reply(type(path), "UTF-8", getAssets().open(path.substring(5)), RULES);
                    if (path.matches("/cover/[0-9a-f]{16}")) return reply("image/jpeg", null, new FileInputStream(shelf.coverFile(path.substring(7))), RULES);
                    if (!id.isEmpty() && path.startsWith("/book/" + id + "/")) return part(Book.resolve("", path.substring(7 + id.length()).replace("%", "%25").replace("#", "%23")));
                }
            } catch (Exception x) { log("missing " + path, null); }
            return answer(404, "Not Found", "text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]), RULES);
        }

        private WebResourceResponse pdf(PdfBook.Reply r) throws IOException {
            if (r.status != 200) return answer(r.status, "No Page", "text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]), RULES);
            if (r.json != null) return reply("application/json", "UTF-8", new ByteArrayInputStream(r.json.getBytes("UTF-8")), RULES);
            return reply("application/octet-stream", null, new ByteArrayInputStream(r.rgba), RULES);
        }

        private WebResourceResponse backup(String key) {
            byte[] b = null;
            synchronized (MainActivity.class) {
                if (key.equals(String.valueOf(backupKey))) { b = backupIn; backupIn = null; }
            }
            if (b == null) return answer(404, "Not Found", "text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]), RULES);
            if (b.length > MAX_BACKUP) return answer(413, "Too Large", "text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]), RULES);
            return reply("text/plain", "UTF-8", new ByteArrayInputStream(b), RULES);
        }

        private WebResourceResponse part(String p) throws IOException {
            Book e;
            synchronized (MainActivity.this) { e = book; }
            if (e == null) throw new IOException("closed");
            String t = type(p), rules = RULES + "; sandbox";
            if (t.startsWith("image/")) {
                byte[] b = e.read(p, Book.MAX_IMAGE);
                if (!t.equals("image/svg+xml") && Pictures.size(b) == null) throw new IOException("picture");
                return reply(t, null, new ByteArrayInputStream(b), rules);
            }
            // Text only: the page cleans it before use, and it can never run as a document of its own.
            // As UTF-8, because the page reads it as that whatever the answer says.
            return reply("text/plain", "UTF-8", new ByteArrayInputStream(e.text(p).getBytes("UTF-8")), rules);
        }
    }

    /** The page with the app's name, and with the covers of last time's first screen asked for at once. */
    private InputStream front() throws IOException {
        StringBuilder l = new StringBuilder();
        Matcher m = Pattern.compile("\"(/cover/[0-9a-f]{16})\"").matcher(prefs.getString("s:first", ""));
        Set<String> had = new HashSet<>();
        while (m.find()) if (had.add(m.group(1))) l.append("<link rel=\"preload\" as=\"image\" href=\"").append(m.group(1)).append("\">\n");
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        try (InputStream page = getAssets().open("index.html")) {
            byte[] b = new byte[16384];
            for (int n; (n = page.read(b)) > 0; ) all.write(b, 0, n);
        }
        return new ByteArrayInputStream(all.toString("UTF-8").replace("{{app}}", android.text.TextUtils.htmlEncode(getString(R.string.app_name))).replace("</head>", l + "</head>").getBytes("UTF-8"));
    }

    private static WebResourceResponse reply(String type, String enc, InputStream in, String rules) { return answer(200, "OK", type, enc, in, rules); }

    private static WebResourceResponse answer(int code, String say, String type, String enc, InputStream in, String rules) {
        Map<String, String> h = new HashMap<>();
        h.put("Cache-Control", "no-store");
        h.put("X-Content-Type-Options", "nosniff");
        h.put("Content-Security-Policy", rules);
        return new WebResourceResponse(type, enc, code, say, h, in);
    }

    private static String type(String p) {
        p = p.toLowerCase(Locale.ROOT);
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "application/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".woff2")) return "font/woff2";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".gif")) return "image/gif";
        if (p.endsWith(".webp")) return "image/webp";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) return "image/jpeg";
        return "text/plain";
    }
}
