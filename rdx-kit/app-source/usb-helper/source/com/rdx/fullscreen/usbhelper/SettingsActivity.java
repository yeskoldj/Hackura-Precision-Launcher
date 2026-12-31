package com.rdx.fullscreen.usbhelper;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Window;

/**
 * Standalone Activity host for HackuraSettingsView (when opened via Honda launcher, ADB,
 * or side-panel long press). Inside Precision Launcher, HackuraSettingsView opens directly
 * at full 1920x720 inside the TYPE_SYSTEM_ERROR overlay.
 *
 * Preserves all host-testable static APIs (AutoSave, DeviceMode, setupLabel, deviceLabel, versionLabel, etc.).
 */
public final class SettingsActivity extends Activity {
    static final String EXTRA_NO_PHONE = "no_phone";
    private static final String TAG = "RDX.SETTINGS";

    /** T100: AaOverlayService restores AA if this never comes up (Android refuses it while the car moves). */
    static volatile long lastResumeMs;
    /** T210: Settings is on screen right now (a repeat open request never counts as refused). */
    static volatile boolean resumedNow;

    private static volatile String lastLogSave = "";
    static final int LOGS_KEPT = 10;
    static final long LOG_MAX_BYTES = 8L * 1024 * 1024;
    private static final java.util.concurrent.atomic.AtomicBoolean logSaving = new java.util.concurrent.atomic.AtomicBoolean();

    private HackuraSettingsView settingsView;

    static String lastLogStatus() { return lastLogSave; }

    static void saveLogsWithCallback(final Context context, final Runnable onDone) {
        if (!logSaving.compareAndSet(false, true)) return;
        lastLogSave = "Saving\u2026";
        final Context app = context.getApplicationContext();
        final java.io.File dir = app.getExternalFilesDir("logs");
        final String settings = AppSettings.snapshot(app).describe() + " stuckProtect=" + AppSettings.feature(app, AppSettings.STUCK_PROTECT)
            + " persistent=" + PersistentMode.isEnabled(app)
            + " autoAccept=" + PersistentMode.accessibilityOn(app) + " connected=" + PermissionClickService.keysObserved;
        new Thread(new Runnable() { public void run() {
            String result;
            java.io.File out = null;
            boolean ok = false;
            try {
                if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) throw new java.io.IOException("no storage");
                String name = "hackura-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".txt";
                out = new java.io.File(dir, name);
                if (out.exists()) { out = null; throw new java.io.IOException("busy"); }
                long written = 0;
                java.io.FileOutputStream fo = new java.io.FileOutputStream(out);
                Process p = null;
                try {
                    fo.write(("Hackura log " + name + "\nSettings: " + settings + "\n\n").getBytes("UTF-8"));
                    p = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-v", "threadtime"});
                    java.io.InputStream in = p.getInputStream();
                    try {
                        byte[] buf = new byte[8192]; int n;
                        while (written < LOG_MAX_BYTES && (n = in.read(buf)) > 0) { fo.write(buf, 0, n); written += n; }
                    } finally { in.close(); }
                } finally { fo.close(); if (p != null) p.destroy(); }
                if (written == 0) throw new java.io.IOException("empty log");
                ok = true;
                java.io.File[] all = dir.listFiles();
                if (all != null && all.length > LOGS_KEPT) {
                    java.util.Arrays.sort(all);
                    for (int i = 0; i < all.length - LOGS_KEPT; i++) all[i].delete();
                }
                result = "Saved " + (out.length() / 1024) + " KB";
            } catch (Exception e) {
                String m = e.getMessage();
                result = "Failed: " + (m != null && m.length() <= 12 ? m : e.getClass().getSimpleName());
                if (!ok && out != null) out.delete();
            }
            lastLogSave = result;
            logSaving.set(false);
            Log.i(TAG, "SETTINGS_SAVE_LOGS " + result);
            if (onDone != null) new Handler(Looper.getMainLooper()).post(onDone);
        }}, "rdx-save-logs").start();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        boolean noPhone = getIntent() != null && getIntent().getBooleanExtra(EXTRA_NO_PHONE, false);
        settingsView = new HackuraSettingsView(this, false, noPhone, new Runnable() {
            @Override public void run() { finish(); }
        });
        setContentView(settingsView);
    }

    @Override
    protected void onResume() {
        super.onResume();
        lastResumeMs = SystemClock.uptimeMillis();
        resumedNow = true;
        if (settingsView != null) settingsView.refresh();
    }

    @Override
    protected void onStop() {
        resumedNow = false;
        super.onStop();
    }

    @Override
    public void onBackPressed() {
        if (settingsView != null && settingsView.handleBack()) return;
        super.onBackPressed();
    }

    static final String SETUP_HINT = "No main phone yet. 1) Disable your phone in Acura's Android Auto (Settings > Connections > Android Auto > your phone > Disable). "
        + "2) Plug it into the USB port. 3) Tap it below (Refresh if it is not listed yet). If Android Auto does not start, unplug and plug it in again.";

    static String setupLabel(String name, String serial) {
        String n = name == null || name.trim().isEmpty() ? "Device" : name.trim();
        return "Make main phone: " + n + " (" + serial + ")";
    }

    static String deviceLabel(String custom, String product, boolean isMain, String serial, boolean newest) {
        String n = HondaPhonePolicy.displayName(custom, product, isMain);
        if (isMain && custom != null && !custom.trim().isEmpty()) n += ", main phone";
        return n + " (" + serial + ")" + (newest ? " - last plugged in" : "");
    }

    static final class AutoSave {
        static final long MIN_GAP_MS = 120000;
        private static long last;
        static boolean due(long now, long lastSave) { return lastSave == 0 || now - lastSave >= MIN_GAP_MS; }
        static synchronized void request(final Context c, final String why) {
            long now = SystemClock.uptimeMillis();
            if (!due(now, last)) return;
            last = now;
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                public void run() { saveLogsNow(c.getApplicationContext(), "auto-" + why); }
            }, 20000);
        }
    }

    static void saveLogsNow(final Context c, final String why) {
        if (!logSaving.compareAndSet(false, true)) return;
        final java.io.File dir = c.getExternalFilesDir("logs");
        new Thread(new Runnable() { public void run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST);
            String result; java.io.File out = null; boolean ok = false;
            try {
                if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) throw new java.io.IOException("no storage");
                String name = "hackura-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + "-" + why.replaceAll("[^a-z0-9-]", "") + ".txt";
                out = new java.io.File(dir, name);
                long written = 0;
                java.io.FileOutputStream fo = new java.io.FileOutputStream(out);
                Process p = null;
                try {
                    fo.write(("Hackura auto log " + name + String.valueOf((char) 10)).getBytes("UTF-8"));
                    p = Runtime.getRuntime().exec(new String[]{"logcat", "-v", "threadtime", "-t", "15000"});
                    java.io.InputStream in = p.getInputStream();
                    try { byte[] buf = new byte[8192]; int n; while (written < LOG_MAX_BYTES && (n = in.read(buf)) > 0) { fo.write(buf, 0, n); written += n; } } finally { in.close(); }
                } finally { fo.close(); if (p != null) p.destroy(); }
                ok = written > 0;
                java.io.File[] all = dir.listFiles();
                if (!ok) throw new java.io.IOException("empty log");
                if (all != null && all.length > LOGS_KEPT) { java.util.Arrays.sort(all); for (int i = 0; i < all.length - LOGS_KEPT; i++) all[i].delete(); }
                result = "saved " + (out.length() / 1024) + " KB";
            } catch (Exception e) { result = "failed " + e.getClass().getSimpleName(); if (!ok && out != null) out.delete(); }
            logSaving.set(false);
            Log.i(TAG, "AUTO_SAVE_LOGS why=" + why + " " + result);
        }}, "rdx-auto-save").start();
    }

    static final class DeviceMode {
        static final int BOTH = 0, USB = 1, WIRELESS = 2, OFF = 3;
        static final String[] NAMES = {"USB + Wireless", "USB only", "Wireless only", "Off"};
        static int of(boolean usb, boolean wireless) { return usb ? (wireless ? BOTH : USB) : (wireless ? WIRELESS : OFF); }
        static int next(int m) { return (m + 1) % 4; }
        static boolean usb(int m) { return m == BOTH || m == USB; }
        static boolean wireless(int m) { return m == BOTH || m == WIRELESS; }
        static String setListed(String csv, String serial, boolean listed) {
            StringBuilder b = new StringBuilder();
            if (csv != null) for (String s : csv.split(",")) if (!s.isEmpty() && !s.equals(serial)) b.append(b.length() > 0 ? "," : "").append(s);
            if (listed) b.append(b.length() > 0 ? "," : "").append(serial);
            return b.toString();
        }
    }

    static final int MAX_TEXT_PX = 34, MIN_TEXT_PX = 20, MAX_BUTTON_PX = 120, HEADER_PX = 150;
    static int columns(int items) { return items > 12 ? 3 : 2; }
    static int buttonHeight(int screenH, int items) { int cols = columns(items); int rows = (items + cols - 1) / cols; return Math.min(MAX_BUTTON_PX, (screenH - HEADER_PX) / Math.max(1, rows) - 12); }
    static int textPx(int buttonH) { return Math.max(MIN_TEXT_PX, Math.min(MAX_TEXT_PX, buttonH * 30 / 100)); }

    static String versionLabel(String versionName) { return "Version #: " + (versionName == null || versionName.trim().isEmpty() ? "unknown" : versionName.trim()); }
}
