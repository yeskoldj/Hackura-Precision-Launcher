package com.rdx.fullscreen.usbhelper;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * "Hackura settings" (T120 layout, SETTINGS-SPEC.md): a main page and three submenus (Buttons, Phone & devices,
 * Developer), two columns of compact buttons so nothing needs scrolling in Honda's app area. Back returns from a
 * submenu. Button mappings apply at once; session options apply at the next phone connection (unplug/replug).
 */
public final class SettingsActivity extends Activity {
    static final String EXTRA_NO_PHONE = "no_phone";
    private static final String TAG = "RDX.SETTINGS";
    private static final int MAIN = 0, BUTTONS = 1, DEVICES = 2, DEVELOPER = 3;
    private static final int TEXT = 0xFFFFFFFF, DIM = 0xFFAAAAB4; // literals: host tests load this class

    /** T100: AaOverlayService restores AA if this never comes up (Android refuses it while the car moves). */
    static volatile long lastResumeMs;

    private LinearLayout root;
    private boolean resetArmed;
    private long resetArmedAt;
    private static final long RESET_CONFIRM_MS = 4000;
    private static String lastAutoAccept = "";
    private static volatile String lastLogSave = "";
    static final int LOGS_KEPT = 10; // T270: one limit for the button and the automatic saves
    /** Upper bound per saved file, so LOGS_KEPT files are a real size limit. */
    static final long LOG_MAX_BYTES = 8L * 1024 * 1024;
    private static final java.util.concurrent.atomic.AtomicBoolean logSaving = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * T150: saves Hackura's own log (Android lets an app read only its own lines) plus the current settings to
     * Android/data/com.rdx.fullscreen.usbhelper/files/logs on the head unit, for a bug report without a laptop.
     * The newest LOGS_KEPT files are kept, each at most LOG_MAX_BYTES; a failed save leaves no file.
     */
    private void saveLogs() {
        if (!logSaving.compareAndSet(false, true)) return; // one save at a time
        lastLogSave = "saving...";
        show();
        final java.io.File dir = getExternalFilesDir("logs");
        final String settings = AppSettings.snapshot(this).describe() + " stuckProtect=" + AppSettings.feature(this, AppSettings.STUCK_PROTECT)
            + " persistent=" + PersistentMode.isEnabled(this)
            + " autoAccept=" + PersistentMode.accessibilityOn(this) + " connected=" + PermissionClickService.keysObserved;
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
                result = "saved " + (out.length() / 1024) + " KB";
            } catch (Exception e) {
                String m = e.getMessage();
                result = "failed: " + (m != null && m.length() <= 12 ? m : e.getClass().getSimpleName());
                if (!ok && out != null) out.delete(); // no partial files
            }
            lastLogSave = result;
            logSaving.set(false);
            log("SETTINGS_SAVE_LOGS " + result);
            runOnUiThread(new Runnable() { public void run() { if (page == DEVELOPER) show(); } });
        }}, "rdx-save-logs").start();
    }
    private int page = MAIN;
    private boolean noPhone;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        noPhone = getIntent() != null && getIntent().getBooleanExtra(EXTRA_NO_PHONE, false);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(24, 26, 31));
        root.setPadding(32, 12, 32, 12);
        setContentView(root);
        show();
    }

    @Override
    protected void onResume() { super.onResume(); lastResumeMs = android.os.SystemClock.uptimeMillis(); resumedNow = true; show(); }
    /** T210: Settings is on screen right now (a repeat open request never counts as refused). */
    static volatile boolean resumedNow;
    @Override protected void onStop() { resumedNow = false; super.onStop(); }

    @Override
    public void onBackPressed() {
        resetArmed = false;
        if (page != MAIN) { page = MAIN; show(); return; }
        super.onBackPressed();
    }

    private void open(int p) { resetArmed = false; page = p; show(); }

    private void show() {
        root.removeAllViews();
        switch (page) {
            case BUTTONS: buttonsPage(); break;
            case DEVICES: devicesPage(); break;
            case DEVELOPER: developerPage(); break;
            default: mainPage(); break;
        }
    }

    // --- Pages ---------------------------------------------------------------------------------

    private void mainPage() {
        // T330 (operator): version number in the top right of the main page. The one source is android:versionName (1.0 at release).
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text("Hackura settings", 30, TEXT), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView version = text(versionLabel(installedVersion()), 16, Color.rgb(150, 155, 165));
        version.setGravity(Gravity.END);
        header.addView(version, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(header);
        if (noPhone) root.addView(text("No phone detected. From Honda Home, plug in your phone.", 20, Color.rgb(255, 200, 120)));
        else root.addView(text("Changes apply at the next plug-in. Leave with Back.", 20, DIM));
        final int dpi = AppSettings.dpi(this);
        final boolean wOn = AppSettings.feature(this, AppSettings.WIRELESS_AA);
        grid(
            button("Wireless Android Auto: " + (wOn ? "ON · " + WirelessProbeService.status : "off"), new View.OnClickListener() { public void onClick(View v) {
                boolean next = !AppSettings.feature(SettingsActivity.this, AppSettings.WIRELESS_AA);
                log("SETTINGS_WIRELESS_AA=" + next + " ok=" + AppSettings.setFeature(SettingsActivity.this, AppSettings.WIRELESS_AA, next));
                if (next) WirelessProbeService.startDaily(SettingsActivity.this); else WirelessProbeService.stop(SettingsActivity.this);
                v.postDelayed(new Runnable() { public void run() { show(); } }, next ? 4000 : 800);
            }}),
            button("Volume popup: " + onOff(AppSettings.volumeDisplay(this)), new View.OnClickListener() { public void onClick(View v) {
                boolean on = !AppSettings.volumeDisplay(SettingsActivity.this);
                log("SETTINGS_VOLUME_DISPLAY=" + on + " ok=" + AppSettings.setVolumeDisplay(SettingsActivity.this, on)); show();
            }}),
            button("Volume popup size: " + AppSettings.VOLUME_SIZE_NAMES[AppSettings.volumeSize(this)], new View.OnClickListener() { public void onClick(View v) {
                int next = (AppSettings.volumeSize(SettingsActivity.this) + 1) % AppSettings.VOLUME_SIZE_NAMES.length;
                log("SETTINGS_VOLUME_SIZE=" + next + " ok=" + AppSettings.setVolumeSize(SettingsActivity.this, next)); show();
            }}),
            button(AppSettings.NIGHT_LABEL + ": " + AppSettings.NIGHT_NAMES[AppSettings.nightOverride(this)], new View.OnClickListener() { public void onClick(View v) {
                int next = AppSettings.nextNight(AppSettings.nightOverride(SettingsActivity.this));
                log("SETTINGS_NIGHT=" + AppSettings.NIGHT_NAMES[next] + " ok=" + AppSettings.setNightOverride(SettingsActivity.this, next));
                AaSessionService.nightOverrideChanged(); show();
            }}),
            toggle("Absolute touchpad", AppSettings.ABSOLUTE_TOUCH),
            toggle("Steady cursor", AppSettings.STEADY_CURSOR),
            toggle("Side-strip scroll", AppSettings.SIDE_SCROLL),
            toggle("Separate navigation volume", AppSettings.NAV_VOLUME),
            button("Buttons  >", go(BUTTONS)),
            button("Phone & devices  >", go(DEVICES)),
            button("Developer  >", go(DEVELOPER)),
            button(resetArmed ? "Tap again to reset everything" : "Reset all", new View.OnClickListener() { public void onClick(View v) {
                // T130: "Are you sure?" as a second tap within RESET_CONFIRM_MS (big, touchpad friendly; no small dialog).
                long now = android.os.SystemClock.uptimeMillis();
                if (!resetArmed || now - resetArmedAt > RESET_CONFIRM_MS) {
                    resetArmed = true; resetArmedAt = now; show();
                    // Only the newest arming may expire the prompt (an older timer must not cancel a newer one).
                    root.postDelayed(new Runnable() { public void run() {
                        if (resetArmed && android.os.SystemClock.uptimeMillis() - resetArmedAt >= RESET_CONFIRM_MS) { resetArmed = false; show(); }
                    }}, RESET_CONFIRM_MS + 50);
                    return;
                }
                resetArmed = false;
                boolean ok = AppSettings.resetAll(SettingsActivity.this);
                boolean persist = PersistentMode.setEnabled(SettingsActivity.this, true);
                AaSessionService.nightOverrideChanged();
                log("SETTINGS_RESET_ALL ok=" + ok + " persistentOn=" + persist); show();
            }}));
    }

    private void buttonsPage() {
        root.addView(text("Buttons", 30, TEXT));
        root.addView(text("Side-panel press and talk button changes apply at the next plug-in.", 20, DIM));
        grid(
            toggle("Home: Honda Home", AppSettings.BTN_HOME),
            toggle("Hold Back: Honda screen", AppSettings.BTN_BACK_HOLD),
            toggle("Side panel, AA hidden: back to AA", AppSettings.SIDE_RETURN),
            toggle("Side panel, AA showing: Gemini", AppSettings.SIDE_ASSISTANT),
            toggle("Hold side panel: Settings", AppSettings.BTN_SIDE_HOLD),
            toggle("Hold skip-forward: map colours", AppSettings.BTN_NIGHT_HOLD),
            toggle("Console and wheel skip: tracks", AppSettings.BTN_SKIP),
            toggle("Knob and power: play / pause", AppSettings.BTN_PLAY),
            toggle("Talk button press: Gemini", AppSettings.TALK_VOICE),
            toggle("Talk button hold: Gemini", AppSettings.TALK_HOLD),
            button("<  Back", go(MAIN)));
    }

    private void devicesPage() {
        root.addView(text("Phone & devices", 30, TEXT));
        root.addView(text("A disabled device is ignored. Each needs Honda's Android Auto setting on Disabled/Never.", 20, DIM));
        final android.content.SharedPreferences p = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
        final String phone = p.getString("phoneSerial", null);
        java.util.ArrayList<View> rows = new java.util.ArrayList<View>();
        if (phone == null && UsbHelperService.setupMode(this)) {
            // T340: choose the main phone on the car. The helper lists plugged-in devices while no main phone is set.
            rows.add(text(SETUP_HINT, 16, DIM));
            boolean first = true;
            for (String[] e : HondaPhonePolicy.parseRecent(p.getString("recentDevices", ""))) {
                if (HondaPhonePolicy.isSystemDevice(e[1])) continue; // T393: never offer the car's own Gen2TCU telematics unit as a main phone
                final String serial = e[0];
                String shown = HondaPhonePolicy.displayName(HondaPhonePolicy.nameFor(p.getString(HondaPhonePolicy.DEVICE_NAMES, ""), serial), e[1], false);
                rows.add(button(setupLabel(shown, serial) + (first ? " - last plugged in" : ""), new View.OnClickListener() { public void onClick(View v) {
                    log("SETTINGS_MAIN_PHONE_CHOSEN");
                    usbDevice(UsbHelperService.ACTION_SET_MAIN, serial);
                }}));
                first = false;
            }
            rows.add(button("Refresh list", new View.OnClickListener() { public void onClick(View v) { show(); } }));
        } else if (phone == null) {
            rows.add(text("No main phone yet: set it up from the laptop first.", 16, DIM));
        } else {
            HondaPhonePolicy policy = new HondaPhonePolicy(phone, p.getString("extraSerials", ""));
            java.util.LinkedHashMap<String, String> devices = new java.util.LinkedHashMap<String, String>();
            devices.put(phone, "");
            java.util.List<String[]> recent = HondaPhonePolicy.parseRecent(p.getString("recentDevices", ""));
            final String newest = recent.isEmpty() ? null : recent.get(0)[0];
            for (String[] e : recent) if (!HondaPhonePolicy.isSystemDevice(e[1])) devices.put(e[0], e[1]); // T393: hide the car's own Gen2TCU telematics unit
            for (String serial : p.getString("extraSerials", "").split(",")) if (policy.isExtra(serial) && !devices.containsKey(serial)) devices.put(serial, "");
            for (java.util.Map.Entry<String, String> d : devices.entrySet()) {
                final String serial = d.getKey();
                // T340: the owner's name (set from the installer) and a marker on the most recently plugged-in device.
                String name = deviceLabel(HondaPhonePolicy.nameFor(p.getString(HondaPhonePolicy.DEVICE_NAMES, ""), serial), d.getValue(),
                    serial.equals(phone), serial, serial.equals(newest));
                // T230: one button per device cycles USB + Wireless -> USB only -> Wireless only -> Off.
                final boolean isMain = serial.equals(phone);
                final boolean usbOn = isMain ? !p.getBoolean(UsbHelperService.MAIN_DISABLED, false) : policy.isExtra(serial);
                final boolean wOn = !WirelessProbeService.Peers.listed(p.getString(WirelessProbeService.WIRELESS_OFF, ""), serial);
                final int mode = DeviceMode.of(usbOn, wOn);
                final boolean listFull = policy.extraCount() >= HondaPhonePolicy.MAX_EXTRA;
                rows.add(button(name + ": " + DeviceMode.NAMES[mode], new View.OnClickListener() { public void onClick(View v) {
                    int next = DeviceMode.next(mode);
                    // CODEX-T230: with the extra USB list full, a device that is off can still go wireless-only.
                    if (!isMain && !usbOn && DeviceMode.usb(next) && listFull) next = DeviceMode.WIRELESS;
                    log("SETTINGS_DEVICE_MODE " + (isMain ? "main" : "extra") + " -> " + DeviceMode.NAMES[next]);
                    String off = p.getString(WirelessProbeService.WIRELESS_OFF, "");
                    android.content.SharedPreferences.Editor edit = p.edit().putString(WirelessProbeService.WIRELESS_OFF, DeviceMode.setListed(off, serial, !DeviceMode.wireless(next)));
                    if (isMain) edit.putBoolean(UsbHelperService.MAIN_DISABLED, !DeviceMode.usb(next));
                    if (!edit.commit()) { log("T240_POLICY_SAVE_FAILED"); android.widget.Toast.makeText(SettingsActivity.this, "Device setting could not be saved", android.widget.Toast.LENGTH_SHORT).show(); show(); return; }
                    WirelessProbeService.policyChanged(SettingsActivity.this);
                    if (DeviceMode.usb(next) != usbOn) {
                        if (isMain) { show(); }
                        else usbDevice(DeviceMode.usb(next) ? "usb.ADD_PHONE" : "usb.REMOVE_PHONE", serial);
                    } else show();
                }}));
            }
            // T340 (CODEX-T340 F2): recover on the car if the wrong phone was chosen - clear it and re-run setup.
            rows.add(button("Clear main phone (start over)", new View.OnClickListener() { public void onClick(View v) {
                log("SETTINGS_MAIN_PHONE_CLEARED");
                usbDevice(UsbHelperService.ACTION_CLEAR_MAIN, phone);
            }}));
        }
        // T220: everyday wireless Android Auto (on by default). Status comes from the wireless service.
        rows.add(button("<  Back", go(MAIN)));
        grid(rows.toArray(new View[0]));
    }

    static final String SETUP_HINT = "No main phone yet. 1) Disable your phone in Honda's Android Auto (Settings > Connections > Android Auto > your phone > Disable). "
        + "2) Plug it into the USB port. 3) Tap it below (Refresh if it is not listed yet). If Android Auto does not start, unplug and plug it in again.";
    /** T340: button text for a listed device in setup mode (host-tested). */
    static String setupLabel(String name, String serial) {
        String n = name == null || name.trim().isEmpty() ? "Device" : name.trim();
        return "Make main phone: " + n + " (" + serial + ")";
    }
    /** T340: device row text: name, serial, and "last plugged in" on the newest one (the car clock is not reliable, so no times). */
    static String deviceLabel(String custom, String product, boolean isMain, String serial, boolean newest) {
        String n = HondaPhonePolicy.displayName(custom, product, isMain);
        if (isMain && custom != null && !custom.trim().isEmpty()) n += ", main phone";
        return n + " (" + serial + ")" + (newest ? " - last plugged in" : "");
    }

    /** T270: saves the logs automatically after a long stall, a lost hands-free link or a call (at most once per 2 minutes). */
    static final class AutoSave {
        static final long MIN_GAP_MS = 120000;
        private static long last;
        static boolean due(long now, long lastSave) { return lastSave == 0 || now - lastSave >= MIN_GAP_MS; }
        static synchronized void request(final android.content.Context c, final String why) {
            long now = android.os.SystemClock.uptimeMillis();
            if (!due(now, last)) return;
            last = now;
            // Wait 20 s so the log includes what follows the event.
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() { public void run() { saveLogsNow(c.getApplicationContext(), "auto-" + why); } }, 20000);
        }
    }
    /** Same output as the Save logs button, callable without the Settings screen. */
    static void saveLogsNow(final android.content.Context c, final String why) {
        if (!logSaving.compareAndSet(false, true)) return;
        final java.io.File dir = c.getExternalFilesDir("logs");
        new Thread(new Runnable() { public void run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST); // T280: the logcat child inherits this, so a save cannot starve the AA stream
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
                    p = Runtime.getRuntime().exec(new String[]{"logcat", "-v", "threadtime", "-t", "15000"}); // T280: recent lines only
                    java.io.InputStream in = p.getInputStream();
                    try { byte[] buf = new byte[8192]; int n; while (written < LOG_MAX_BYTES && (n = in.read(buf)) > 0) { fo.write(buf, 0, n); written += n; } } finally { in.close(); }
                } finally { fo.close(); if (p != null) p.destroy(); }
                ok = written > 0;
                java.io.File[] all = dir.listFiles();
                if (!ok) throw new java.io.IOException("empty log"); // an empty save never prunes older evidence
                if (all != null && all.length > LOGS_KEPT) { java.util.Arrays.sort(all); for (int i = 0; i < all.length - LOGS_KEPT; i++) all[i].delete(); }
                result = "saved " + (out.length() / 1024) + " KB";
            } catch (Exception e) { result = "failed " + e.getClass().getSimpleName(); if (!ok && out != null) out.delete(); }
            logSaving.set(false);
            log("AUTO_SAVE_LOGS why=" + why + " " + result);
        }}, "rdx-auto-save").start();
    }

    /** T230: per-device connection mode. Pure, host-tested. */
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

    private void developerPage() {
        root.addView(text("Developer", 30, TEXT));
        boolean on = PersistentMode.accessibilityOn(this);
        root.addView(text("Auto-accept is " + (on ? "ON" : "OFF") + (PermissionClickService.keysObserved ? ", connected" : ", not connected")
            + (PersistentMode.canWrite(this) ? "" : " (Start without laptop needs the one-time laptop grant)")
            + (lastAutoAccept.isEmpty() ? "" : ". Last attempt: " + lastAutoAccept), 18, DIM));
        grid(
            toggle("Honda audio source", AppSettings.MEDIA_SOURCE),
            toggle("Track info to Honda", AppSettings.TRACK_INFO),
            toggle("Turn-by-turn to Honda", AppSettings.TURN_BY_TURN),
            toggle("Remember this phone", AppSettings.REMEMBER_PHONE),
            toggle("Start AA while driving", AppSettings.DRIVE_START),
            button("Start without laptop: " + onOff(PersistentMode.isEnabled(this)), new View.OnClickListener() { public void onClick(View v) {
                boolean next = !PersistentMode.isEnabled(SettingsActivity.this);
                log("SETTINGS_PERSISTENT=" + next + " ok=" + PersistentMode.setEnabled(SettingsActivity.this, next)); show();
            }}),
            button("Turn auto-accept on now", new View.OnClickListener() { public void onClick(View v) {
                lastAutoAccept = PersistentMode.ensureAccessibilityResult(SettingsActivity.this);
                log("SETTINGS_AUTO_ACCEPT_NOW " + lastAutoAccept);
                v.postDelayed(new Runnable() { public void run() { show(); } }, 1500);
            }}),
            toggle("Auto-dismiss Honda warning", AppSettings.AUTO_DISMISS),
            toggle("Stuck-screen protection", AppSettings.STUCK_PROTECT),
            // T250: Screen size moved here from the main page (room for Wireless Android Auto there).
            button("Screen size: " + (AppSettings.dpi(this) < AppSettings.DPI_DEFAULT ? "Smaller" : "Standard"), new View.OnClickListener() { public void onClick(View v) {
                int next = AppSettings.dpi(SettingsActivity.this) < AppSettings.DPI_DEFAULT ? AppSettings.DPI_DEFAULT : AppSettings.DPI_CHOICES[0];
                log("SETTINGS_DPI=" + next + " ok=" + AppSettings.setDpi(SettingsActivity.this, next)); show();
            }}),
            button("Save logs" + (lastLogSave.isEmpty() ? "" : ": " + lastLogSave), new View.OnClickListener() { public void onClick(View v) { saveLogs(); } }),
            toggle("Car GPS to phone", AppSettings.CAR_GPS),
            toggle("Wireless: wait 30 s after boot (test)", AppSettings.WIRELESS_BOOT_DELAY),
            toggle("Fewer car Wi-Fi scans", AppSettings.WIRELESS_QUIET_SCANS),
            toggle("Wireless start-up logo", AppSettings.WARMUP_MASK),
            button("Wireless channel: " + AppSettings.wirelessChannel(this) + " (Wireless AA off/on)", new View.OnClickListener() { public void onClick(View v) {
                int next = (AppSettings.wirelessChannelIndex(SettingsActivity.this) + 1) % AppSettings.WIRELESS_CHANNELS.length;
                log("SETTINGS_WIRELESS_CHANNEL=" + AppSettings.WIRELESS_CHANNELS[next] + " ok=" + AppSettings.setWirelessChannelIndex(SettingsActivity.this, next));
                log("SETTINGS_APPLIES_AFTER wireless off/on"); show();
            }}),
            button("Audio stutter fix: " + AppSettings.STUTTER_NAMES[AppSettings.stutterIndex(this)] + " (Wireless AA off/on)", new View.OnClickListener() { public void onClick(View v) {
                int next = (AppSettings.stutterIndex(SettingsActivity.this) + 1) % AppSettings.STUTTER_FRAMES.length;
                log("SETTINGS_STUTTER_FIX=" + AppSettings.STUTTER_NAMES[next] + " frames=" + AppSettings.STUTTER_FRAMES[next] + " ok=" + AppSettings.setStutterIndex(SettingsActivity.this, next));
                log("SETTINGS_APPLIES_AFTER wireless off/on"); show();
            }}),
            button("Wireless test: " + (AppSettings.feature(this, AppSettings.WIRELESS_TEST) ? WirelessProbeService.status : "off"), new View.OnClickListener() { public void onClick(View v) {
                // T160 P4: on = the head unit's own Wi-Fi group, Bluetooth start-up and a TCP listener for 30 min (see WirelessProbeService).
                boolean next = !AppSettings.feature(SettingsActivity.this, AppSettings.WIRELESS_TEST);
                log("SETTINGS_WIRELESS_TEST=" + next + " ok=" + AppSettings.setFeature(SettingsActivity.this, AppSettings.WIRELESS_TEST, next));
                if (next) WirelessProbeService.start(SettingsActivity.this); else WirelessProbeService.stop(SettingsActivity.this);
                v.postDelayed(new Runnable() { public void run() { show(); } }, next ? 5000 : 800);
            }}),
            button("<  Back", go(MAIN)));
    }

    // --- Helpers -------------------------------------------------------------------------------

    /** Add-Phone without the laptop: the same usb.ADD_PHONE / usb.REMOVE_PHONE the helper already handles. */
    private void usbDevice(String action, String serial) {
        log("SETTINGS_USB_DEVICE " + action);
        startService(new android.content.Intent(this, UsbHelperService.class).setAction(action).putExtra("phoneSerial", serial));
        root.postDelayed(new Runnable() { public void run() { show(); } }, 500);
    }

    private View.OnClickListener go(final int p) { return new View.OnClickListener() { public void onClick(View v) { open(p); } }; }

    private Button toggle(final String label, final String key) {
        final boolean on = AppSettings.feature(this, key);
        return button(label + ": " + onOff(on), new View.OnClickListener() { public void onClick(View v) {
            log("SETTINGS_FEATURE " + key + "=" + !on + " ok=" + AppSettings.setFeature(SettingsActivity.this, key, !on)); show();
        }});
    }

    private static String onOff(boolean on) { return on ? "ON" : "off"; }

    /**
     * Two columns, filled top to bottom: left half first, then right. T130: buttons grow to fill the screen height
     * (text up to MAX_TEXT_PX), so a page never scrolls (car, Nov 8: the old text was far too small).
     */
    static final int MAX_TEXT_PX = 34, MIN_TEXT_PX = 20, MAX_BUTTON_PX = 120, HEADER_PX = 150;
    /** T260: pages with more than 12 buttons use three columns so every button and its text stay large. */
    static int columns(int items) { return items > 12 ? 3 : 2; }
    static int buttonHeight(int screenH, int items) { int cols = columns(items); int rows = (items + cols - 1) / cols; return Math.min(MAX_BUTTON_PX, (screenH - HEADER_PX) / Math.max(1, rows) - 12); }
    static int textPx(int buttonH) { return Math.max(MIN_TEXT_PX, Math.min(MAX_TEXT_PX, buttonH * 30 / 100)); }
    private void grid(View... items) {
        int h = buttonHeight(getResources().getDisplayMetrics().heightPixels, items.length), px = textPx(h);
        for (View v : items) {
            if (v instanceof Button) { Button b = (Button) v; b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px); b.setMinHeight(h); b.setMinimumHeight(h); }
            else if (v instanceof TextView) ((TextView) v).setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px * 80 / 100);
        }
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        int n = columns(items.length), per = (items.length + n - 1) / n;
        LinearLayout[] col = new LinearLayout[n];
        for (int c = 0; c < n; c++) col[c] = column();
        for (int i = 0; i < items.length; i++) col[i / per].addView(items[i]); // filled top to bottom, column by column
        for (int c = 0; c < n; c++) cols.addView(col[c], new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(cols);
    }

    private LinearLayout column() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(6, 0, 6, 0);
        return c;
    }

    private static void log(String s) { Log.i(TAG, s); }

    /** Pure, host-tested: the top-right label. */
    static String versionLabel(String versionName) { return "Version #: " + (versionName == null || versionName.trim().isEmpty() ? "unknown" : versionName.trim()); }

    private String installedVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return null; }
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color); t.setPadding(0, 6, 0, 6);
        return t;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label); b.setTextSize(16); b.setAllCaps(false); b.setOnClickListener(l);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setMinHeight(64); b.setMinimumHeight(64); b.setPadding(20, 4, 20, 4);
        return b;
    }
}
