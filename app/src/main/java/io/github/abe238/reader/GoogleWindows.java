package io.github.abe238.reader;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import io.github.abe238.reader.net.Cloud;

import java.util.Locale;

/**
 * The windows of the Google voice. It is turned on, gets its key and its limit here and nowhere else. They are not part of the page, so the page
 * can only ask for one of them and never sees what is typed. One at a time, and it stays while the person gets the key from another app.
 * Main thread only.
 */
final class GoogleWindows {
    private interface Typed { String refuse(String text); }

    private final MainActivity app;
    private final Cloud cloud;
    private AlertDialog open;

    GoogleWindows(MainActivity app, Cloud cloud) {
        this.app = app;
        this.cloud = cloud;
    }

    /** on, off, key, limit, remove, clear or copy. */
    void show(String what) {
        if (app.isFinishing() || app.isDestroyed() || open != null && open.isShowing()) return;
        switch (what) {
            case "on":
                String warning = app.getString(R.string.google_warning) + (Build.VERSION.SDK_INT < 24 ? "\n\n" + app.getString(R.string.google_old) : "");
                ask(R.string.google_on, warning, R.string.google_agree, () -> { if (cloud.hasKey()) done(cloud.setOn(true)); else key(true); });
                break;
            case "off": ask(R.string.google_off, app.getString(R.string.google_off_text), R.string.turn_off, () -> { quiet(); done(cloud.setOn(false)); }); break;
            case "key": key(false); break;
            case "limit":
                type(R.string.google_limit, app.getString(R.string.google_limit_text, number(Cloud.MOST)), "" + cloud.limit(), InputType.TYPE_CLASS_NUMBER, text -> {
                    long n = text.matches("[0-9]{1,9}") ? Long.parseLong(text) : -1;
                    if (n < 0 || n > Cloud.MOST) return app.getString(R.string.google_limit_bad, number(Cloud.MOST));
                    done(cloud.setLimit(n));
                    return null;
                });
                break;
            case "remove":
                ask(R.string.google_remove, app.getString(R.string.google_remove_text), R.string.google_remove_yes, () -> {
                    quiet();
                    boolean gone = cloud.removeKey();
                    done(cloud.setOn(false) && gone);
                });
                break;
            case "clear": ask(R.string.google_clear, app.getString(R.string.google_clear_text), R.string.google_clear_yes, () -> { quiet(); cloud.clear(() -> MainActivity.tell("onGoogle", "")); }); break;
            case "copy":
                ((ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("SHA-1", cloud.cert()));
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(app, R.string.google_copied, Toast.LENGTH_SHORT).show();  // Newer Android says so itself.
                break;
            default:
        }
    }

    void close() {
        if (open != null) open.dismiss();
        open = null;
    }

    /** What comes next can cut the Google voice, so the reading ends first and nothing falls back. */
    private void quiet() { app.speaker.stop("pause"); }

    private void done(boolean saved) {
        if (!saved) Toast.makeText(app, R.string.google_not_saved, Toast.LENGTH_LONG).show();
        MainActivity.tell("onGoogle", "");
    }

    private void ask(int title, String text, int yes, Runnable go) {
        open = new AlertDialog.Builder(app).setTitle(title).setMessage(text).setPositiveButton(yes, (d, w) -> { open = null; go.run(); }).setNegativeButton(R.string.not_now, null).show();
    }

    private void key(boolean turnOn) {
        type(R.string.google_key, app.getString(R.string.google_key_text), "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, text -> {
            quiet();
            if (!cloud.setKey(text)) return app.getString(R.string.google_key_bad);
            done(!turnOn || cloud.setOn(true));
            return null;
        });
    }

    /** A window with one field. It stays until what was typed is accepted. Nobody can take a picture of it, and Android keeps nothing of it. */
    private void type(int title, String text, String now, int kind, Typed go) {
        EditText field = new EditText(app);
        field.setInputType(kind);
        field.setText(now);
        field.setSelection(now.length());
        field.setSingleLine(true);
        field.setInputType(kind);  // Again, because a single line shows a password.
        field.setContentDescription(app.getString(title));
        field.setSaveEnabled(false);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | 0x1000000);  // IME_FLAG_NO_PERSONALIZED_LEARNING, from Android 8 on.
        if (Build.VERSION.SDK_INT >= 26) field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        FrameLayout box = new FrameLayout(app);
        int side = (int) (20 * app.getResources().getDisplayMetrics().density);
        box.setPadding(side, 0, side, 0);
        box.addView(field);
        AlertDialog d = open = new AlertDialog.Builder(app).setTitle(title).setMessage(text).setView(box).setPositiveButton(R.string.save, null).setNegativeButton(R.string.not_now, null).create();
        d.setCanceledOnTouchOutside(false);
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String no = go.refuse(field.getText().toString().trim());
            if (no != null) { field.setError(no); return; }
            field.setText("");
            d.dismiss();
        });
    }

    private static String number(long n) { return String.format(Locale.US, "%,d", n); }
}
