package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Fullscreen 1920x720 Acura Precision Settings View (shared between Precision Launcher's
 * fullscreen TYPE_SYSTEM_ERROR overlay and standalone SettingsActivity).
 *
 * Calibrated in exact physical pixels for a 10.2" dashboard display at arm's length,
 * synchronized with Precision Launcher's active theme accent and Text Size scale.
 */
final class HackuraSettingsView extends LinearLayout {
    private static final String TAG = "RDX.SETTINGS";
    static final int MAIN = 0, BUTTONS = 1, DEVICES = 2, DEVELOPER = 3;

    private static final int BG_CANVAS = 0xFF070A10;
    private static final int BG_RAIL = 0xFF0B101A;
    private static final int BG_CARD = 0xFF111826;
    private static final int BG_CARD_FOCUS = 0xFF1A2538;
    private static final int BG_PILL_OFF = 0xFF263244;
    private static final int BORDER_SUBTLE = 0x26FFFFFF;
    private static final int BORDER_DANGER = 0x99EF4444;
    private static final int BG_DANGER = 0xFF241016;
    private static final int BG_DANGER_ARMED = 0xFF7F1D1D;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int TEXT_MUTED = 0xFF94A3B8;
    private static final int TEXT_SUB = 0xFFCBD5E1;

    private static final long RESET_CONFIRM_MS = 4000L;
    private static String lastAutoAccept = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final boolean fullscreenOverlay;
    private final boolean noPhone;
    private final Runnable onClose;

    private int page = MAIN;
    private int devSubPage = 0; // 0 = Persistence & OEM (9 tiles), 1 = Wireless & Logs (9 tiles)
    private ScrollView contentScroll;
    private int accentColor = 0xFFE11D48;
    private float fontScale = 1.0f;
    private boolean resetArmed;
    private long resetArmedAt;
    private boolean clearMainArmed;
    private long clearMainArmedAt;
    private boolean dealerUninstallArmed;
    private long dealerUninstallArmedAt;
    private String deviceSetupNote = "";

    HackuraSettingsView(Context context, boolean fullscreenOverlay, boolean noPhone, Runnable onClose) {
        super(context);
        this.fullscreenOverlay = fullscreenOverlay;
        this.noPhone = noPhone;
        this.onClose = onClose;
        setOrientation(HORIZONTAL);
        setBackgroundColor(BG_CANVAS);
        setClickable(true);
        refresh();
    }

    /** Scrolls the active settings pane (driven by the Acura right-side physical scroll strip). */
    void scrollByDelta(int dy) {
        if (contentScroll != null && dy != 0) {
            contentScroll.smoothScrollBy(0, dy);
        }
    }

    /** Handles Back press: returns true if consumed (returned to Main tab), false if caller should close. */
    boolean handleBack() {
        resetArmed = false;
        clearMainArmed = false;
        dealerUninstallArmed = false;
        if (page != MAIN) {
            page = MAIN;
            refresh();
            return true;
        }
        return false;
    }

    void refresh() {
        resolveLauncherStyle();
        removeAllViews();

        int railW = fullscreenOverlay ? 340 : 260;

        // --- Left Precision Navigation Rail ---
        LinearLayout rail = new LinearLayout(getContext());
        rail.setOrientation(VERTICAL);
        rail.setBackgroundColor(BG_RAIL);
        rail.setPadding(20, 24, 20, 20);

        LinearLayout brand = new LinearLayout(getContext());
        brand.setOrientation(VERTICAL);
        brand.setPadding(10, 0, 10, 18);
        TextView brandTitle = label("HACKURA", px(26), TEXT, true);
        brandTitle.setLetterSpacing(0.14f);
        TextView brandSub = label("PRECISION SETTINGS", px(14), accentColor, true);
        brandSub.setLetterSpacing(0.12f);
        brand.addView(brandTitle);
        brand.addView(brandSub);
        rail.addView(brand);

        View topSep = new View(getContext());
        topSep.setBackgroundColor(BORDER_SUBTLE);
        rail.addView(topSep, lpMatch(1, 0, 0, 0, 16));

        rail.addView(railTab("General", MAIN, 0), lpMatchWrap(0, 0, 0, 10));
        rail.addView(railTab("Buttons & Pad", BUTTONS, 1), lpMatchWrap(0, 0, 0, 10));
        rail.addView(railTab("Phone & Devices", DEVICES, 2), lpMatchWrap(0, 0, 0, 10));
        rail.addView(railTab("Developer", DEVELOPER, 3), lpMatchWrap(0, 0, 0, 10));

        rail.addView(new View(getContext()), new LayoutParams(1, 0, 1f));

        TextView ver = label(SettingsActivity.versionLabel(installedVersion()), px(15), TEXT_MUTED, false);
        ver.setPadding(10, 6, 10, 12);
        ver.setSingleLine(true);
        ver.setEllipsize(TextUtils.TruncateAt.END);
        rail.addView(ver);

        rail.addView(railExitBtn(), lpMatchWrap(0, 0, 0, 0));
        addView(rail, new LayoutParams(railW, LayoutParams.MATCH_PARENT));

        View vDiv = new View(getContext());
        vDiv.setBackgroundColor(BORDER_SUBTLE);
        addView(vDiv, new LayoutParams(2, LayoutParams.MATCH_PARENT));

        // --- Right Workspace ---
        LinearLayout rightPane = new LinearLayout(getContext());
        rightPane.setOrientation(VERTICAL);
        rightPane.setBackgroundColor(BG_CANVAS);

        View accentBar = new View(getContext());
        accentBar.setBackgroundColor(withAlpha(accentColor, 0xDD));
        rightPane.addView(accentBar, new LayoutParams(LayoutParams.MATCH_PARENT, 4));

        ScrollView scroll = new ScrollView(getContext());
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        contentScroll = scroll;

        LinearLayout content = new LinearLayout(getContext());
        content.setOrientation(VERTICAL);
        content.setPadding(32, 22, 32, 26);
        scroll.addView(content);
        rightPane.addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        addView(rightPane, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));

        switch (page) {
            case BUTTONS: buildButtonsPage(content); break;
            case DEVICES: buildDevicesPage(content); break;
            case DEVELOPER: buildDeveloperPage(content); break;
            default: buildMainPage(content); break;
        }
    }

    private void open(int p) {
        resetArmed = false;
        clearMainArmed = false;
        dealerUninstallArmed = false;
        page = p;
        refresh();
    }

    private void resolveLauncherStyle() {
        accentColor = 0xFFE11D48;
        fontScale = fullscreenOverlay ? 1.0f : 0.86f;
        try {
            SharedPreferences lp = getContext().getSharedPreferences("hackura_launcher_prefs", Context.MODE_PRIVATE);
            int drv = lp.getInt("driver", 0);
            String themeId = lp.getString("local_theme_override", "");
            if (themeId == null || themeId.isEmpty()) themeId = lp.getString("d" + drv + "_theme", "");
            if ("midnight_blue".equals(themeId)) accentColor = 0xFF38BDF8;
            else if ("emerald_carbon".equals(themeId)) accentColor = 0xFF10B981;
            else if ("amber_sport".equals(themeId)) accentColor = 0xFFF59E0B;
            else if ("stealth_mono".equals(themeId)) accentColor = 0xFFE2E8F0;

            int textMode = lp.getInt("d" + drv + "_text_size", lp.getInt("text_size", 0));
            float mScale = CockpitLogic.menuTextScale(textMode); // 1.0 / 1.15 / 1.28
            fontScale = (fullscreenOverlay ? 1.0f : 0.86f) * mScale;
        } catch (RuntimeException ignored) { }
    }

    // --- Pages ---------------------------------------------------------------------------------

    private void buildMainPage(LinearLayout content) {
        final Context ctx = getContext();
        final boolean wOn = AppSettings.feature(ctx, AppSettings.WIRELESS_AA);
        String wStatus = wOn ? WirelessProbeService.status : "Off";
        boolean wReady = wOn && (wStatus.startsWith("ready") || wStatus.startsWith("ANDROID AUTO") || wStatus.startsWith("PHONE"));
        addPageHeader(content, "General",
            noPhone ? "No phone detected. Plug in your phone or enable Wireless Android Auto."
                    : "Changes apply on the next connection.",
            "Wireless AA \u00B7 " + wStatus,
            wReady ? 0xFF22C55E : (wOn ? 0xFFF59E0B : TEXT_MUTED));

        int cols = fullscreenOverlay ? 3 : 2;
        addSubHeader(content, "CONNECTION");
        addTileGrid(content, cols,
            toggleTile("Wireless Android Auto",
                wOn ? ("Status: " + WirelessProbeService.status) : "Disabled \u2014 USB only",
                wOn, new OnClickListener() {
                    @Override public void onClick(View v) {
                        boolean next = !AppSettings.feature(ctx, AppSettings.WIRELESS_AA);
                        log("SETTINGS_WIRELESS_AA=" + next + " ok=" + AppSettings.setFeature(ctx, AppSettings.WIRELESS_AA, next));
                        if (next) WirelessProbeService.startDaily(ctx);
                        else WirelessProbeService.stop(ctx);
                        handler.postDelayed(new Runnable() { public void run() { refresh(); } }, next ? 4000 : 800);
                    }
                }),
            featureToggleTile("Stuck-Screen Guard", "Turn off with a wireless adapter (dongle)", AppSettings.STUCK_PROTECT),
            featureToggleTile("Start AA While Driving", "Open when the phone is plugged in", AppSettings.DRIVE_START));

        addSubHeader(content, "SCREEN & SOUND");
        final boolean volOn = AppSettings.volumeDisplay(ctx);
        List<View> screen = new ArrayList<View>();
        screen.add(valueTile("Map Day / Night", "Auto follows the car",
                AppSettings.NIGHT_NAMES[AppSettings.nightOverride(ctx)], new OnClickListener() {
                    @Override public void onClick(View v) {
                        int next = AppSettings.nextNight(AppSettings.nightOverride(ctx));
                        log("SETTINGS_NIGHT=" + AppSettings.NIGHT_NAMES[next] + " ok=" + AppSettings.setNightOverride(ctx, next));
                        AaSessionService.nightOverrideChanged();
                        refresh();
                    }
                }));
        screen.add(valueTile("AA Screen Density", "Size of everything in Android Auto",
                    AppSettings.dpi(ctx) < AppSettings.DPI_DEFAULT ? "Smaller" : "Standard", new OnClickListener() {
                        @Override public void onClick(View v) {
                            int next = AppSettings.dpi(ctx) < AppSettings.DPI_DEFAULT ? AppSettings.DPI_DEFAULT : AppSettings.DPI_CHOICES[0];
                            log("SETTINGS_DPI=" + next + " ok=" + AppSettings.setDpi(ctx, next));
                            refresh();
                        }
                    }));
        final boolean light = AppSettings.videoFps(ctx) == 30;
        screen.add(valueTile("Android Auto Video", light ? "30 fps, less work for the car" : "60 fps, more fluid but heavier",
            light ? "Performance" : "Smooth", new OnClickListener() {
                @Override public void onClick(View v) {
                    log("SETTINGS_VIDEO_FPS=" + (light ? 60 : 30) + " ok=" + AppSettings.setVideoFps(ctx, light ? 60 : 30));
                    refresh();
                }
            }));
        screen.add(featureToggleTile("Separate Navigation Volume", "Voice directions get their own volume", AppSettings.NAV_VOLUME));
        screen.add(toggleTile("Volume Popup", "Style is in Cockpit Menu > Appearance",
                AppSettings.volumeDisplay(ctx), new OnClickListener() {
                    @Override public void onClick(View v) {
                        boolean on = !AppSettings.volumeDisplay(ctx);
                        log("SETTINGS_VOLUME_DISPLAY=" + on + " ok=" + AppSettings.setVolumeDisplay(ctx, on));
                        refresh();
                    }
                }));
        if (volOn) screen.add(valueTile("Volume Popup Size", "Size of the on-screen volume overlay",
                AppSettings.VOLUME_SIZE_NAMES[AppSettings.volumeSize(ctx)], new OnClickListener() {
                    @Override public void onClick(View v) {
                        int next = (AppSettings.volumeSize(ctx) + 1) % AppSettings.VOLUME_SIZE_NAMES.length;
                        log("SETTINGS_VOLUME_SIZE=" + next + " ok=" + AppSettings.setVolumeSize(ctx, next));
                        refresh();
                    }
                }));
        addTileGrid(content, cols, screen.toArray(new View[screen.size()]));

        addSubHeader(content, "SEND TO THE CAR  \u00B7  TURN ON ANY YOU WANT");
        addTileGrid(content, cols,
            featureToggleTile("Turn-by-Turn", "Turns and Mini Map on cluster and HUD", AppSettings.TURN_BY_TURN),
            featureToggleTile("Track Info", "Song and artist, also for Now Playing", AppSettings.TRACK_INFO),
            featureToggleTile("Acura Audio Source", "Lets wheel and knob control the music", AppSettings.MEDIA_SOURCE));
    }

    /**
     * Explicit user-confirmed Dealer Mode cleanup: restores all Hackura-modified system settings
     * (Wi-Fi scans/networks, Accessibility, Unknown Sources back to 0), wipes temp logs/OTA/OEM cache,
     * closes overlays, and opens Android's native Uninstall confirmation dialog.
     */
    private void performDealerCleanUninstall(Context ctx) {
        log("DEALER_CLEAN_UNINSTALL starting");
        try { WirelessProbeService.stop(ctx); } catch (RuntimeException ignored) { }
        try { PersistentMode.setEnabled(ctx, false); } catch (RuntimeException ignored) { }
        try { PersistentMode.removeAccessibility(ctx); } catch (RuntimeException ignored) { }
        if (PersistentMode.canWrite(ctx)) {
            try {
                android.provider.Settings.Secure.putInt(
                    ctx.getContentResolver(),
                    android.provider.Settings.Secure.INSTALL_NON_MARKET_APPS,
                    0);
                log("DEALER_CLEAN_UNINSTALL unknown_sources=0");
            } catch (RuntimeException e) {
                log("DEALER_CLEAN_UNINSTALL unknown_sources_err=" + e.getClass().getSimpleName());
            }
        }
        try { ctx.startService(new Intent(ctx, SportCockpitService.class).setAction(SportCockpitService.ACT_STOP)); } catch (RuntimeException ignored) { }
        try { ctx.startService(new Intent(ctx, AaSessionService.class).setAction("aa.session.STOP")); } catch (RuntimeException ignored) { }
        try {
            java.io.File ext = ctx.getExternalFilesDir(null);
            if (ext != null) {
                deleteRecursive(new java.io.File(ext, "ota"));
                deleteRecursive(new java.io.File(ext, "logs"));
                new java.io.File(ext, "update.apk").delete();
            }
            deleteRecursive(ctx.getDir("oem", Context.MODE_PRIVATE));
        } catch (RuntimeException ignored) { }
        if (onClose != null) onClose.run();
        try { ctx.startService(new Intent(ctx, AaOverlayService.class).setAction("aa.overlay.STOP")); } catch (RuntimeException ignored) { }
        try {
            Intent del = new Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:" + ctx.getPackageName()));
            del.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(del);
            log("DEALER_CLEAN_UNINSTALL prompt_launched");
        } catch (RuntimeException e) {
            log("DEALER_CLEAN_UNINSTALL launch_failed=" + e.getClass().getSimpleName());
            Toast.makeText(ctx, "Cleanup done. Finish uninstall in Acura Settings > Apps.", Toast.LENGTH_LONG).show();
        }
    }

    private static void deleteRecursive(java.io.File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            java.io.File[] children = f.listFiles();
            if (children != null) {
                for (int i = 0; i < children.length; i++) deleteRecursive(children[i]);
            }
        }
        f.delete();
    }

    private int launcherSetting(String name, int fallback) {
        SharedPreferences lp = getContext().getSharedPreferences("hackura_launcher_prefs", Context.MODE_PRIVATE);
        return lp.getInt(CockpitLogic.key(lp.getInt("driver", 0), name), fallback);
    }
    private int sidePanelMode() { return QuickSwitcherLogic.normalizeMode(launcherSetting("side_btn_mode", QuickSwitcherLogic.MODE_HYBRID)); }
    private boolean trackpadPointer() { return launcherSetting("pointer_mode", 0) == 1; }

    private void buildButtonsPage(LinearLayout content) {
        final Context ctx = getContext();
        int cols = fullscreenOverlay ? 3 : 2;
        addPageHeader(content, "Buttons & Pad",
            "Side Panel and Talk changes apply the next time you plug in.",
            null, 0);

        // The short press does one thing: Cockpit Menu's Button Mode or Gemini. One tile shows which.
        final boolean gemini = AppSettings.feature(ctx, AppSettings.SIDE_ASSISTANT);
        int mode = sidePanelMode();
        addSubHeader(content, "SIDE PANEL BUTTON");
        List<View> side = new ArrayList<View>();
        side.add(valueTile("Short Press",
            gemini ? "Button Mode in Cockpit Menu is not used" : "Set in Cockpit Menu > Controls",
            gemini ? "Gemini" : QuickSwitcherLogic.MODE_NAMES[mode], new OnClickListener() {
                @Override public void onClick(View v) {
                    log("SETTINGS_FEATURE " + AppSettings.SIDE_ASSISTANT + "=" + !gemini + " ok=" + AppSettings.setFeature(ctx, AppSettings.SIDE_ASSISTANT, !gemini));
                    refresh();
                }
            }));
        boolean hybrid = mode == QuickSwitcherLogic.MODE_HYBRID; // there, holding opens Quick Switcher while Hackura is visible
        side.add(featureToggleTile("Hold → Hackura Settings", hybrid ? "With Hybrid, only while Hackura is hidden" : "Long press opens this screen", AppSettings.BTN_SIDE_HOLD));
        side.add(featureToggleTile("Return to Android Auto", "Short press while Hackura is hidden", AppSettings.SIDE_RETURN));
        addTileGrid(content, cols, side.toArray(new View[side.size()]));

        addSubHeader(content, "TALK BUTTON");
        addTileGrid(content, cols,
            featureToggleTile("Press → Gemini", "Replaces the Acura voice assistant", AppSettings.TALK_VOICE),
            featureToggleTile("Hold → Gemini", "Long press opens Gemini", AppSettings.TALK_HOLD));

        addSubHeader(content, "HOME & BACK");
        addTileGrid(content, cols,
            featureToggleTile("Home → Acura Home", "Hides Hackura and shows Acura", AppSettings.BTN_HOME),
            featureToggleTile("Hold Back → Acura Screen", "Long press returns to Acura", AppSettings.BTN_BACK_HOLD));

        addSubHeader(content, "MUSIC BUTTONS");
        addTileGrid(content, cols,
            featureToggleTile("Previous / Next", "Console and steering wheel", AppSettings.BTN_SKIP),
            featureToggleTile("Knob & Power → Play / Pause", "Center knob", AppSettings.BTN_PLAY),
            featureToggleTile("Hold Next → Map Colors", "Switches Auto, Day and Night", AppSettings.BTN_NIGHT_HOLD));
        if (!AppSettings.feature(ctx, AppSettings.MEDIA_SOURCE)) content.addView(infoBanner("Acura Audio Source is off in General, so Play / Pause and some wheel buttons do not work."), lpMatchWrap(0, 0, 0, 14));

        addSubHeader(content, "TOUCHPAD");
        boolean absolute = AppSettings.feature(ctx, AppSettings.ABSOLUTE_TOUCH);
        List<View> pad = new ArrayList<View>();
        pad.add(featureToggleTile("Absolute Touchpad", "Android Auto follows your finger 1:1", AppSettings.ABSOLUTE_TOUCH));
        if (!trackpadPointer()) pad.add(featureToggleTile("Steady Cursor", "Holds the cursor still while you press", AppSettings.STEADY_CURSOR));
        if (absolute) pad.add(featureToggleTile("Side-Strip Scroll", "Scroll lists on the right edge", AppSettings.SIDE_SCROLL));
        addTileGrid(content, cols, pad.toArray(new View[pad.size()]));
    }

    private void buildDevicesPage(LinearLayout content) {
        final Context ctx = getContext();
        final SharedPreferences p = ctx.getSharedPreferences("honda_phone_policy", Context.MODE_PRIVATE);
        final String phone = p.getString("phoneSerial", null);

        addPageHeader(content, "Phone & Devices",
            "Disabled devices are ignored. Keep each phone on Disabled/Never inside Acura\u2019s Android Auto menu.",
            phone != null ? "Main Phone Set" : "Setup Mode",
            phone != null ? 0xFF22C55E : 0xFFF59E0B);

        if (phone == null && UsbHelperService.setupMode(ctx)) {
            content.addView(infoBanner(deviceSetupNote.isEmpty() ? SettingsActivity.SETUP_HINT : deviceSetupNote), lpMatchWrap(0, 0, 0, 14));
            addSubHeader(content, "DETECTED USB DEVICES");
            java.util.ArrayList<View> tiles = new java.util.ArrayList<View>();
            boolean first = true;
            for (String[] e : HondaPhonePolicy.parseRecent(p.getString("recentDevices", ""))) {
                if (HondaPhonePolicy.isSystemDevice(e[1])) continue;
                final String serial = e[0];
                String shown = HondaPhonePolicy.displayName(HondaPhonePolicy.nameFor(p.getString(HondaPhonePolicy.DEVICE_NAMES, ""), serial), e[1], false);
                tiles.add(valueTile(shown + (first ? "  \u00B7  Last plugged in" : ""),
                    "Serial: " + serial, "Set as Main", new OnClickListener() {
                        @Override public void onClick(View v) {
                            log("SETTINGS_MAIN_PHONE_CHOSEN");
                            deviceSetupNote = "Setting Main Phone\u2026";
                            usbDevice(UsbHelperService.ACTION_SET_MAIN, serial);
                            handler.postDelayed(new Runnable() {
                                @Override public void run() {
                                    String nowMain = ctx.getSharedPreferences("honda_phone_policy", Context.MODE_PRIVATE).getString("phoneSerial", null);
                                    if (nowMain == null) {
                                        deviceSetupNote = "Device not live on USB right now. Unplug & replug your phone/SmartBox (or restart the car if leaving ADB mode), then tap Refresh \u2192 Set as Main.";
                                        Toast.makeText(ctx, "Unplug & replug phone/SmartBox, then tap Set as Main", Toast.LENGTH_LONG).show();
                                        refresh();
                                    } else {
                                        deviceSetupNote = "";
                                        Toast.makeText(ctx, "Main Phone configured!", Toast.LENGTH_SHORT).show();
                                        refresh();
                                    }
                                }
                            }, 600);
                        }
                    }));
                first = false;
            }
            tiles.add(valueTile("Refresh USB List", "Scan connected devices again", "Refresh", new OnClickListener() {
                @Override public void onClick(View v) { deviceSetupNote = ""; refresh(); }
            }));
            addTileGrid(content, 2, tiles.toArray(new View[0]));
        } else if (phone == null) {
            content.addView(infoBanner("No main phone configured yet. Run the initial setup from your computer first."), lpMatchWrap(0, 0, 0, 14));
        } else {
            addSubHeader(content, "PAIRED & RECENT DEVICES (TAP TO CYCLE MODE)");
            HondaPhonePolicy policy = new HondaPhonePolicy(phone, p.getString("extraSerials", ""));
            java.util.LinkedHashMap<String, String> devices = new java.util.LinkedHashMap<String, String>();
            devices.put(phone, "");
            java.util.List<String[]> recent = HondaPhonePolicy.parseRecent(p.getString("recentDevices", ""));
            final String newest = recent.isEmpty() ? null : recent.get(0)[0];
            for (String[] e : recent) if (!HondaPhonePolicy.isSystemDevice(e[1])) devices.put(e[0], e[1]);
            for (String serial : p.getString("extraSerials", "").split(",")) {
                if (policy.isExtra(serial) && !devices.containsKey(serial)) devices.put(serial, "");
            }

            java.util.ArrayList<View> tiles = new java.util.ArrayList<View>();
            for (java.util.Map.Entry<String, String> d : devices.entrySet()) {
                final String serial = d.getKey();
                final boolean isMain = serial.equals(phone);
                String customName = HondaPhonePolicy.nameFor(p.getString(HondaPhonePolicy.DEVICE_NAMES, ""), serial);
                String displayTitle = HondaPhonePolicy.displayName(customName, d.getValue(), isMain);
                String sub = (isMain ? "Main Phone" : "Extra Device") + " \u00B7 " + serial
                    + (serial.equals(newest) ? " \u00B7 Last plugged in" : "");

                final boolean usbOn = isMain ? !p.getBoolean(UsbHelperService.MAIN_DISABLED, false) : policy.isExtra(serial);
                final boolean wOn = !WirelessProbeService.Peers.listed(p.getString(WirelessProbeService.WIRELESS_OFF, ""), serial);
                final int mode = SettingsActivity.DeviceMode.of(usbOn, wOn);
                final boolean listFull = policy.extraCount() >= HondaPhonePolicy.MAX_EXTRA;

                int badgeColor = mode == SettingsActivity.DeviceMode.BOTH ? accentColor
                    : mode == SettingsActivity.DeviceMode.USB ? 0xFF38BDF8
                    : mode == SettingsActivity.DeviceMode.WIRELESS ? 0xFF22C55E
                    : 0xFF475569;

                tiles.add(coloredBadgeTile(displayTitle, sub, SettingsActivity.DeviceMode.NAMES[mode], badgeColor, new OnClickListener() {
                    @Override public void onClick(View v) {
                        int next = SettingsActivity.DeviceMode.next(mode);
                        if (!isMain && !usbOn && SettingsActivity.DeviceMode.usb(next) && listFull) next = SettingsActivity.DeviceMode.WIRELESS;
                        log("SETTINGS_DEVICE_MODE " + (isMain ? "main" : "extra") + " -> " + SettingsActivity.DeviceMode.NAMES[next]);
                        String off = p.getString(WirelessProbeService.WIRELESS_OFF, "");
                        SharedPreferences.Editor edit = p.edit().putString(
                            WirelessProbeService.WIRELESS_OFF, SettingsActivity.DeviceMode.setListed(off, serial, !SettingsActivity.DeviceMode.wireless(next)));
                        if (isMain) edit.putBoolean(UsbHelperService.MAIN_DISABLED, !SettingsActivity.DeviceMode.usb(next));
                        if (!edit.commit()) {
                            log("T240_POLICY_SAVE_FAILED");
                            Toast.makeText(ctx, "Device setting could not be saved", Toast.LENGTH_SHORT).show();
                            refresh();
                            return;
                        }
                        if (!isMain && !SettingsActivity.DeviceMode.wireless(next)) WirelessProbeService.unlinkDevice(ctx, serial);
                        WirelessProbeService.policyChanged(ctx);
                        if (SettingsActivity.DeviceMode.usb(next) != usbOn) {
                            if (isMain) refresh();
                            else usbDevice(SettingsActivity.DeviceMode.usb(next) ? "usb.ADD_PHONE" : "usb.REMOVE_PHONE", serial);
                        } else {
                            refresh();
                        }
                    }
                }));
            }
            addTileGrid(content, 2, tiles.toArray(new View[0]));

            addSubHeader(content, "RESET DEVICE OWNERSHIP");
            addTileGrid(content, 2,
                dangerTile(
                    clearMainArmed ? "Tap Again to Clear Main Phone" : "Clear Main Phone (Start Over)",
                    clearMainArmed ? "Clears pairings & returns to USB setup" : "Use if the wrong phone was set as Main",
                    clearMainArmed, new OnClickListener() {
                        @Override public void onClick(View v) {
                            long now = SystemClock.uptimeMillis();
                            if (!clearMainArmed || now - clearMainArmedAt > RESET_CONFIRM_MS) {
                                clearMainArmed = true;
                                clearMainArmedAt = now;
                                refresh();
                                handler.postDelayed(new Runnable() { public void run() {
                                    if (clearMainArmed && SystemClock.uptimeMillis() - clearMainArmedAt >= RESET_CONFIRM_MS) {
                                        clearMainArmed = false;
                                        refresh();
                                    }
                                }}, RESET_CONFIRM_MS + 50);
                                return;
                            }
                            clearMainArmed = false;
                            log("SETTINGS_MAIN_PHONE_CLEARED");
                            usbDevice(UsbHelperService.ACTION_CLEAR_MAIN, phone);
                        }
                    }));
        }
    }

    private void buildDeveloperPage(LinearLayout content) {
        final Context ctx = getContext();
        boolean a11yOn = PersistentMode.accessibilityOn(ctx);
        boolean grantOk = PersistentMode.canWrite(ctx);
        String statusLine = "Auto-accept: " + (a11yOn ? "ON" : "OFF")
            + (PermissionClickService.keysObserved ? " (Connected)" : " (Not Connected)")
            + (grantOk ? "  \u00B7  Secure Grant: OK" : "  \u00B7  Needs laptop grant")
            + (lastAutoAccept.isEmpty() ? "" : ("  \u00B7  Last: " + lastAutoAccept));

        addPageHeader(content, "Developer & Diagnostics", statusLine,
            a11yOn && PermissionClickService.keysObserved ? "A11y Active" : "Check A11y",
            a11yOn && PermissionClickService.keysObserved ? 0xFF22C55E : 0xFFF59E0B);

        int cols = fullscreenOverlay ? 3 : 2;
        LinearLayout subTabs = new LinearLayout(getContext());
        subTabs.setOrientation(HORIZONTAL);
        subTabs.addView(devSubTab("Startup & Reset", 0), new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        View spacer = new View(getContext());
        subTabs.addView(spacer, new LayoutParams(14, 1));
        subTabs.addView(devSubTab("Wireless & Logs", 1), new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        content.addView(subTabs, lpMatchWrap(0, 2, 0, 14));

        if (devSubPage == 0) {
            addSubHeader(content, "STARTUP");
        addTileGrid(content, cols,
            toggleTile("Start Without Laptop", "Re-enable auto-accept at boot", PersistentMode.isEnabled(ctx), new OnClickListener() {
                    @Override public void onClick(View v) {
                        boolean next = !PersistentMode.isEnabled(ctx);
                        log("SETTINGS_PERSISTENT=" + next + " ok=" + PersistentMode.setEnabled(ctx, next));
                        refresh();
                    }
                }),
            valueTile("Enable Auto-Accept", "Apply accessibility now", a11yOn ? "Active" : "Turn On", new OnClickListener() {
                    @Override public void onClick(View v) {
                        lastAutoAccept = PersistentMode.ensureAccessibilityResult(ctx);
                        log("SETTINGS_AUTO_ACCEPT_NOW " + lastAutoAccept);
                        handler.postDelayed(new Runnable() { public void run() { refresh(); } }, 1500);
                    }
                }),
            featureToggleTile("Auto-Dismiss Warning", "Closes the car's start notice", AppSettings.AUTO_DISMISS),
            featureToggleTile("Remember This Phone", "Ticks the USB permission box", AppSettings.REMEMBER_PHONE),
            featureToggleTile("Car GPS to Phone", "Sends the car location to the phone", AppSettings.CAR_GPS));
            addSubHeader(content, "RESET & UNINSTALL");
        addTileGrid(content, 2,
            dangerTile(
                resetArmed ? "Tap Again to Reset All" : "Reset All Settings",
                resetArmed ? "Restores defaults & persistent mode" : "Restores factory Hackura preferences",
                resetArmed, new OnClickListener() {
                    @Override public void onClick(View v) {
                        long now = SystemClock.uptimeMillis();
                        if (!resetArmed || now - resetArmedAt > RESET_CONFIRM_MS) {
                            resetArmed = true;
                            resetArmedAt = now;
                            refresh();
                            handler.postDelayed(new Runnable() { public void run() {
                                if (resetArmed && SystemClock.uptimeMillis() - resetArmedAt >= RESET_CONFIRM_MS) {
                                    resetArmed = false;
                                    refresh();
                                }
                            }}, RESET_CONFIRM_MS + 50);
                            return;
                        }
                        resetArmed = false;
                        boolean ok = AppSettings.resetAll(ctx);
                        boolean persist = PersistentMode.setEnabled(ctx, true);
                        AaSessionService.nightOverrideChanged();
                        log("SETTINGS_RESET_ALL ok=" + ok + " persistentOn=" + persist);
                        refresh();
                    }
                }),
            dangerTile(
                dealerUninstallArmed ? "Tap Again: Clean & Uninstall" : "Clean Uninstall (Dealer Mode)",
                dealerUninstallArmed ? "Restores stock Wi-Fi/A11y/Unknown Sources & opens Uninstall"
                                     : "Removes traces & opens Android Uninstall (no laptop)",
                dealerUninstallArmed, new OnClickListener() {
                    @Override public void onClick(View v) {
                        long now = SystemClock.uptimeMillis();
                        if (!dealerUninstallArmed || now - dealerUninstallArmedAt > RESET_CONFIRM_MS) {
                            dealerUninstallArmed = true;
                            dealerUninstallArmedAt = now;
                            refresh();
                            handler.postDelayed(new Runnable() { public void run() {
                                if (dealerUninstallArmed && SystemClock.uptimeMillis() - dealerUninstallArmedAt >= RESET_CONFIRM_MS) {
                                    dealerUninstallArmed = false;
                                    refresh();
                                }
                            }}, RESET_CONFIRM_MS + 50);
                            return;
                        }
                        dealerUninstallArmed = false;
                        performDealerCleanUninstall(ctx);
                    }
                }));
        } else {
            if (AppSettings.feature(ctx, AppSettings.WIRELESS_AA)) {
                addSubHeader(content, "WIRELESS ANDROID AUTO  \u00B7  TURN IT OFF AND ON TO APPLY");
        addTileGrid(content, cols,
            valueTile("Wireless Channel", "Try the other one if it freezes",
                    "Ch " + AppSettings.wirelessChannel(ctx), new OnClickListener() {
                        @Override public void onClick(View v) {
                            int next = (AppSettings.wirelessChannelIndex(ctx) + 1) % AppSettings.WIRELESS_CHANNELS.length;
                            log("SETTINGS_WIRELESS_CHANNEL=" + AppSettings.WIRELESS_CHANNELS[next] + " ok=" + AppSettings.setWirelessChannelIndex(ctx, next));
                            log("SETTINGS_APPLIES_AFTER wireless off/on");
                            refresh();
                        }
                    }),
            valueTile("Audio Stutter Fix", "Higher rides out longer Wi-Fi gaps",
                    AppSettings.STUTTER_NAMES[AppSettings.stutterIndex(ctx)], new OnClickListener() {
                        @Override public void onClick(View v) {
                            int next = (AppSettings.stutterIndex(ctx) + 1) % AppSettings.STUTTER_FRAMES.length;
                            log("SETTINGS_STUTTER_FIX=" + AppSettings.STUTTER_NAMES[next] + " frames=" + AppSettings.STUTTER_FRAMES[next] + " ok=" + AppSettings.setStutterIndex(ctx, next));
                            log("SETTINGS_APPLIES_AFTER wireless off/on");
                            refresh();
                        }
                    }),
            featureToggleTile("Fewer Wi-Fi Scans", "Fewer pauses", AppSettings.WIRELESS_QUIET_SCANS),
            featureToggleTile("Wireless Start Logo", "Covers the first seconds", AppSettings.WARMUP_MASK),
            featureToggleTile("Boot Delay (30 s)", "Waits after the car starts", AppSettings.WIRELESS_BOOT_DELAY));
            } else {
                content.addView(infoBanner("Wireless Android Auto is off, so its tuning is hidden. Turn it on in General."), lpMatchWrap(0, 0, 0, 14));
            }
            final boolean wtOn = AppSettings.feature(ctx, AppSettings.WIRELESS_TEST);
            String logLabel = SettingsActivity.lastLogStatus();
            addSubHeader(content, "LOGS");
        addTileGrid(content, cols,
            valueTile("Save Diagnostic Logs", logLabel.isEmpty() ? "Write logs to app storage" : logLabel,
                    "Save", new OnClickListener() {
                        @Override public void onClick(View v) {
                            SettingsActivity.saveLogsWithCallback(ctx, new Runnable() {
                                @Override public void run() { if (page == DEVELOPER) refresh(); }
                            });
                            refresh();
                        }
                    }),
            toggleTile("Continuous Recording", DiagRecorder.uiSummary(ctx),
                    AppSettings.feature(ctx, AppSettings.CONTINUOUS_DIAG_REC) || CommunityVehicle.active(), new OnClickListener() {
                        @Override public void onClick(View v) {
                            boolean next = !CommunityVehicle.active() && !AppSettings.feature(ctx, AppSettings.CONTINUOUS_DIAG_REC);
                            DiagRecorder.setEnabled(ctx, next, "settings-toggle");
                            log("SETTINGS_CONTINUOUS_DIAG_REC=" + next);
                            handler.postDelayed(new Runnable() { public void run() { if (page == DEVELOPER) refresh(); } }, 350);
                        }
                    }),
            valueTile("Recording Limit", "Rotating cap (oldest removed)",
                    AppSettings.diagStorageLimitMb(ctx) + " MB", new OnClickListener() {
                        @Override public void onClick(View v) {
                            int next = DiagRecorderLogic.nextStorageMb(AppSettings.diagStorageLimitMb(ctx));
                            AppSettings.setDiagStorageLimitMb(ctx, next);
                            DiagRecorderLogic.enforceStorageCap(DiagRecorder.storageDir(ctx),
                                (long) next * 1024L * 1024L, null);
                            log("SETTINGS_DIAG_LIMIT_MB=" + next);
                            refresh();
                        }
                    }));
            addSubHeader(content, "TESTING ONLY");
        addTileGrid(content, cols,
            toggleTile("Wireless Test (P4)", wtOn ? WirelessProbeService.status : "30 min dev session", wtOn, new OnClickListener() {
                    @Override public void onClick(View v) {
                        boolean next = !AppSettings.feature(ctx, AppSettings.WIRELESS_TEST);
                        log("SETTINGS_WIRELESS_TEST=" + next + " ok=" + AppSettings.setFeature(ctx, AppSettings.WIRELESS_TEST, next));
                        if (next) WirelessProbeService.start(ctx);
                        else WirelessProbeService.stop(ctx);
                        handler.postDelayed(new Runnable() { public void run() { refresh(); } }, next ? 5000 : 800);
                    }
                }));
        }
    }

    private View devSubTab(String title, final int idx) {
        boolean sel = (devSubPage == idx);
        LinearLayout btn = new LinearLayout(getContext());
        btn.setGravity(Gravity.CENTER);
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setPadding(16, 14, 16, 14);
        btn.setBackground(makeInteractiveBg(
            sel ? withAlpha(accentColor, 0x34) : BG_CARD,
            sel ? accentColor : BORDER_SUBTLE,
            BG_CARD_FOCUS,
            withAlpha(accentColor, 0x66),
            14, 2));
        btn.addView(label(title, px(19), sel ? TEXT : TEXT_SUB, true));
        btn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                devSubPage = idx;
                refresh();
            }
        });
        return btn;
    }

    // --- Precision UI Primitives (Exact PX sizing for 1920x720 dash legibility) ----------------

    private View railTab(String title, final int targetPage, final int iconKind) {
        final boolean selected = (page == targetPage);
        LinearLayout tab = new LinearLayout(getContext());
        tab.setOrientation(HORIZONTAL);
        tab.setGravity(Gravity.CENTER_VERTICAL);
        tab.setClickable(true);
        tab.setFocusable(true);
        tab.setPadding(16, 18, 16, 18);
        tab.setBackground(makeInteractiveBg(
            selected ? withAlpha(accentColor, 0x30) : Color.TRANSPARENT,
            selected ? withAlpha(accentColor, 0xCC) : 0,
            BG_CARD_FOCUS,
            withAlpha(accentColor, 0x66),
            14, selected ? 2 : 1));

        View bar = new View(getContext());
        bar.setBackground(makeRounded(selected ? accentColor : Color.TRANSPARENT, 3, 0, 0));
        tab.addView(bar, new LayoutParams(5, 30));

        NavIcon icon = new NavIcon(getContext(), iconKind, selected ? accentColor : TEXT_MUTED);
        LayoutParams ilp = new LayoutParams(28, 28);
        ilp.setMargins(12, 0, 14, 0);
        tab.addView(icon, ilp);

        TextView tv = label(title, px(22), selected ? TEXT : TEXT_SUB, selected);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tab.addView(tv, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        tab.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { open(targetPage); }
        });
        return tab;
    }

    private View railExitBtn() {
        LinearLayout btn = new LinearLayout(getContext());
        btn.setOrientation(HORIZONTAL);
        btn.setGravity(Gravity.CENTER);
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setPadding(16, 16, 16, 16);
        btn.setBackground(makeInteractiveBg(BG_CARD, BORDER_SUBTLE, BG_CARD_FOCUS, withAlpha(accentColor, 0x55), 14, 1));
        btn.addView(label(fullscreenOverlay ? "\u2039   Back to Launcher" : "\u2039   Back to Car", px(20), TEXT, true));
        btn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (onClose != null) onClose.run(); }
        });
        return btn;
    }

    private void addPageHeader(LinearLayout parent, String title, String subtitle, String statusText, int statusColor) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(getContext());
        left.setOrientation(VERTICAL);
        left.addView(label(title, px(32), TEXT, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = label(subtitle, px(17), TEXT_MUTED, false);
            sub.setPadding(0, 4, 0, 0);
            left.addView(sub);
        }
        row.addView(left, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        if (statusText != null && !statusText.isEmpty()) {
            LinearLayout pill = new LinearLayout(getContext());
            pill.setOrientation(HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setPadding(18, 10, 18, 10);
            pill.setBackground(makeRounded(BG_CARD, 24, withAlpha(statusColor, 0x99), 2));
            TextView dot = label("\u25CF  ", px(15), statusColor, true);
            TextView st = label(statusText, px(17), TEXT, true);
            st.setSingleLine(true);
            st.setEllipsize(TextUtils.TruncateAt.END);
            pill.addView(dot);
            pill.addView(st);
            LayoutParams plp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            plp.setMargins(14, 0, 0, 0);
            row.addView(pill, plp);
        }

        parent.addView(row, lpMatchWrap(0, 0, 0, 14));
    }

    private void addSubHeader(LinearLayout parent, String text) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = label(text, px(15), accentColor, true);
        tv.setLetterSpacing(0.12f);
        row.addView(tv);
        View line = new View(getContext());
        line.setBackgroundColor(BORDER_SUBTLE);
        LayoutParams llp = new LayoutParams(0, 1, 1f);
        llp.setMargins(14, 0, 0, 0);
        row.addView(line, llp);
        parent.addView(row, lpMatchWrap(0, 10, 0, 12));
    }

    private View infoBanner(String text) {
        TextView tv = label(text, px(18), TEXT_SUB, false);
        tv.setBackground(makeRounded(BG_CARD, 14, withAlpha(accentColor, 0x66), 1));
        tv.setPadding(20, 16, 20, 16);
        return tv;
    }

    private View featureToggleTile(String title, String subtitle, final String key) {
        final Context ctx = getContext();
        final boolean on = AppSettings.feature(ctx, key);
        return toggleTile(title, subtitle, on, new OnClickListener() {
            @Override public void onClick(View v) {
                log("SETTINGS_FEATURE " + key + "=" + !on + " ok=" + AppSettings.setFeature(ctx, key, !on));
                refresh();
            }
        });
    }

    private View toggleTile(String title, String subtitle, boolean on, OnClickListener listener) {
        LinearLayout card = baseTile(
            on ? withAlpha(accentColor, 0x1A) : BG_CARD,
            on ? withAlpha(accentColor, 0x88) : BORDER_SUBTLE,
            listener);
        card.addView(tileTextCol(title, subtitle), new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        SwitchPill pill = new SwitchPill(getContext(), on, accentColor);
        LayoutParams plp = new LayoutParams(66, 36);
        plp.setMargins(14, 0, 0, 0);
        card.addView(pill, plp);
        return card;
    }

    private View valueTile(String title, String subtitle, String badgeText, OnClickListener listener) {
        return coloredBadgeTile(title, subtitle, badgeText, accentColor, listener);
    }

    private View coloredBadgeTile(String title, String subtitle, String badgeText, int badgeColor, OnClickListener listener) {
        LinearLayout card = baseTile(BG_CARD, BORDER_SUBTLE, listener);
        card.addView(tileTextCol(title, subtitle), new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = label(badgeText, px(18), TEXT, true);
        badge.setSingleLine(true);
        badge.setPadding(16, 8, 16, 8);
        badge.setBackground(makeRounded(withAlpha(badgeColor, 0x34), 16, withAlpha(badgeColor, 0xBB), 2));
        LayoutParams blp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        blp.setMargins(12, 0, 0, 0);
        card.addView(badge, blp);
        return card;
    }

    private View dangerTile(String title, String subtitle, boolean armed, OnClickListener listener) {
        LinearLayout card = baseTile(
            armed ? BG_DANGER_ARMED : BG_DANGER,
            armed ? 0xFFFCA5A5 : BORDER_DANGER,
            listener);
        card.addView(tileTextCol(title, subtitle), new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = label(armed ? "CONFIRM" : (title.contains("Uninstall") ? "UNINSTALL" : "RESET"), px(16), armed ? TEXT : 0xFFFCA5A5, true);
        badge.setPadding(16, 8, 16, 8);
        badge.setBackground(makeRounded(armed ? 0xFFDC2626 : 0x33EF4444, 16, BORDER_DANGER, 2));
        LayoutParams blp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        blp.setMargins(12, 0, 0, 0);
        card.addView(badge, blp);
        return card;
    }

    private LinearLayout baseTile(int fill, int border, OnClickListener listener) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setMinimumHeight(fullscreenOverlay ? 84 : 74);
        card.setPadding(20, 14, 20, 14);
        card.setBackground(makeInteractiveBg(fill, border, BG_CARD_FOCUS, withAlpha(accentColor, 0x55), 16, 2));
        card.setOnClickListener(listener);
        return card;
    }

    private LinearLayout tileTextCol(String title, String subtitle) {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        TextView t = label(title, px(21), TEXT, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = label(subtitle, px(16), TEXT_MUTED, false);
            s.setSingleLine(true);
            s.setEllipsize(TextUtils.TruncateAt.END);
            s.setPadding(0, 3, 0, 0);
            col.addView(s);
        }
        return col;
    }

    private void addTileGrid(LinearLayout parent, int cols, View... tiles) {
        int gap = 12;
        for (int i = 0; i < tiles.length; i += cols) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                int idx = i + c;
                LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
                lp.setMargins(c == 0 ? 0 : gap / 2, 0, c == cols - 1 ? 0 : gap / 2, 0);
                if (idx < tiles.length) row.addView(tiles[idx], lp);
                else row.addView(new android.widget.Space(getContext()), lp); // a plain View here stretches the row
            }
            parent.addView(row, lpMatchWrap(0, 0, 0, gap));
        }
    }

    private void usbDevice(String action, String serial) {
        log("SETTINGS_USB_DEVICE " + action);
        getContext().startService(new Intent(getContext(), UsbHelperService.class).setAction(action).putExtra("phoneSerial", serial));
        handler.postDelayed(new Runnable() { public void run() { refresh(); } }, 500);
    }

    private String installedVersion() {
        try { return getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0).versionName; }
        catch (Exception e) { return null; }
    }

    private float px(float basePx) {
        return Math.min(44f, basePx * fontScale);
    }

    private TextView label(String text, float textPx, int color, boolean bold) {
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private GradientDrawable makeRounded(int fill, int radius, int strokeColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokePx > 0 && strokeColor != 0) d.setStroke(strokePx, strokeColor);
        return d;
    }

    private StateListDrawable makeInteractiveBg(int normalFill, int normalBorder, int focusFill, int pressFill, int radius, int strokePx) {
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[] { android.R.attr.state_pressed },
            makeRounded(pressFill, radius, accentColor, Math.max(2, strokePx)));
        sld.addState(new int[] { android.R.attr.state_focused },
            makeRounded(focusFill, radius, accentColor, Math.max(2, strokePx)));
        sld.addState(new int[] { android.R.attr.state_hovered },
            makeRounded(focusFill, radius, withAlpha(accentColor, 0xCC), Math.max(2, strokePx)));
        sld.addState(new int[0], makeRounded(normalFill, radius, normalBorder, strokePx));
        return sld;
    }

    private static int withAlpha(int rgb, int alpha) {
        return ((alpha & 0xFF) << 24) | (rgb & 0x00FFFFFF);
    }

    private LayoutParams lpMatchWrap(int l, int t, int r, int b) {
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private LayoutParams lpMatch(int h, int l, int t, int r, int b) {
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, h);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private static void log(String s) { Log.i(TAG, s); }

    private static final class SwitchPill extends View {
        private final boolean on;
        private final int accent;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        SwitchPill(Context c, boolean on, int accent) {
            super(c);
            this.on = on;
            this.accent = accent;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            rect.set(0f, 0f, w, h);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(on ? accent : BG_PILL_OFF);
            canvas.drawRoundRect(rect, r, r, paint);
            paint.setColor(on ? 0xFFFFFFFF : 0xFF94A3B8);
            float pad = h * 0.14f;
            float tr = (h - pad * 2f) / 2f;
            float cx = on ? (w - pad - tr) : (pad + tr);
            canvas.drawCircle(cx, h / 2f, tr, paint);
        }
    }

    private static final class NavIcon extends View {
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        NavIcon(Context c, int kind, int color) {
            super(c);
            this.kind = kind;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h);
            p.setStrokeWidth(Math.max(2.5f, s * 0.10f));
            if (kind == 0) {
                float[] ys = new float[] { h * 0.25f, h * 0.50f, h * 0.75f };
                float[] ks = new float[] { w * 0.65f, w * 0.35f, w * 0.60f };
                for (int i = 0; i < 3; i++) {
                    c.drawLine(w * 0.12f, ys[i], w * 0.88f, ys[i], p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(ks[i], ys[i], s * 0.11f, p);
                    p.setStyle(Paint.Style.STROKE);
                }
            } else if (kind == 1) {
                c.drawCircle(w * 0.5f, h * 0.5f, s * 0.38f, p);
                c.drawCircle(w * 0.5f, h * 0.5f, s * 0.11f, p);
                c.drawLine(w * 0.16f, h * 0.5f, w * 0.39f, h * 0.5f, p);
                c.drawLine(w * 0.61f, h * 0.5f, w * 0.84f, h * 0.5f, p);
                c.drawLine(w * 0.5f, h * 0.61f, w * 0.5f, h * 0.86f, p);
            } else if (kind == 2) {
                RectF r = new RectF(w * 0.26f, h * 0.10f, w * 0.74f, h * 0.90f);
                c.drawRoundRect(r, s * 0.12f, s * 0.12f, p);
                c.drawLine(w * 0.42f, h * 0.78f, w * 0.58f, h * 0.78f, p);
            } else {
                c.drawLine(w * 0.34f, h * 0.30f, w * 0.14f, h * 0.50f, p);
                c.drawLine(w * 0.14f, h * 0.50f, w * 0.34f, h * 0.70f, p);
                c.drawLine(w * 0.66f, h * 0.30f, w * 0.86f, h * 0.50f, p);
                c.drawLine(w * 0.86f, h * 0.50f, w * 0.66f, h * 0.70f, p);
                c.drawLine(w * 0.56f, h * 0.24f, w * 0.44f, h * 0.76f, p);
            }
        }
    }
}
