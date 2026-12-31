package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * User settings and test switches (T160 bundle). Car-passed features are options that default ON
 * (absolute touchpad, Honda audio source); new tests are switches that default OFF. Values are read
 * once per phone connection (snapshot), so a change never alters a running session; unplug/replug
 * applies it. "Remember this phone" is read when the USB popup appears. Persistent mode (start
 * without the laptop) lives in PersistentMode and applies at boot.
 */
final class AppSettings {
    static final String PREFS = "app_settings";
    static final int DPI_DEFAULT = 229;
    /** User choices: smaller UI (more map) and standard. */
    static final int[] DPI_CHOICES = {180, 229};
    /** Volume panel size: small (car-passed T34 panel), medium (car-preferred default), large. */
    static final float[] VOLUME_SCALE = {1f, 1.35f, 1.7f};
    static final String[] VOLUME_SIZE_NAMES = {"Small", "Medium", "Large"};
    static final int VOLUME_SIZE_DEFAULT = 1;

    static final String ABSOLUTE_TOUCH = "f_absolute_touch", MEDIA_SOURCE = "f_media_source", CAR_GPS = "f_car_gps",
        SIDE_SCROLL = "f_side_scroll", TRACK_INFO = "f_track_info", WIRELESS_ANNOUNCE = "f_wireless_announce",
        REMEMBER_PHONE = "f_remember_phone", TURN_BY_TURN = "f_turn_by_turn", NAV_VOLUME = "f_nav_volume",
        DRIVE_START = "f_drive_start", SIDE_ASSISTANT = "f_side_assistant", SIDE_RETURN = "f_side_return", TALK_VOICE = "f_talk_voice", TALK_HOLD = "f_talk_hold", STEADY_CURSOR = "o_steady_cursor", AUTO_DISMISS = "o_auto_dismiss", STUCK_PROTECT = "o_stuck_protect", WIRELESS_AA = "o_wireless_aa", BOOT_BLACKOUT = "f_boot_blackout", WIRELESS_TEST = "f_wireless_test", WIRELESS_BOOT_DELAY = "f_wireless_boot_delay", WIRELESS_QUIET_SCANS = "o_wireless_quiet_scans", // T310: default ON (T300 car: scans 10 s -> 5 min, no freezes)
        WARMUP_MASK = "o_warmup_mask", // T394: Hackura logo + muted audio over the first seconds of a wireless session, to hide the Wi-Fi-association stutter
        CONTINUOUS_DIAG_REC = "f_continuous_diag_rec",
        BTN_HOME = "b_home", BTN_BACK_HOLD = "b_back_hold", BTN_SIDE_HOLD = "b_side_hold", BTN_NIGHT_HOLD = "b_night_hold",
        BTN_SKIP = "b_skip", BTN_PLAY = "b_play";
    /** Car-passed options, default ON. */
    static final String[] OPTIONS = {ABSOLUTE_TOUCH, MEDIA_SOURCE, TRACK_INFO, TURN_BY_TURN, REMEMBER_PHONE, NAV_VOLUME,
        DRIVE_START, SIDE_RETURN, TALK_VOICE, STEADY_CURSOR, SIDE_SCROLL, AUTO_DISMISS, STUCK_PROTECT, WIRELESS_AA, BTN_HOME, BTN_BACK_HOLD, BTN_SIDE_HOLD, BTN_NIGHT_HOLD, BTN_SKIP, BTN_PLAY, WIRELESS_QUIET_SCANS, WARMUP_MASK};
    static final String[] OPTION_NAMES = {"Absolute touchpad", "Acura audio source (steering-wheel track buttons)",
        "Track info to Acura", "Maps turn-by-turn to Acura", "Remember this phone (no USB popups)",
        "Separate navigation volume", "Start AA when plugged in while driving", "Side-panel press returns to AA",
        "Talk button opens Gemini", "Steady cursor", "Side-strip scroll (large pane)", "Auto-dismiss Acura warning", "Stuck-screen protection", "Wireless Android Auto", "Home: Acura Home", "Hold Back: Acura screen", "Hold side panel: Settings",
        "Hold skip-forward: map colours", "Console and wheel skip", "Knob and power: play / pause", "Fewer car Wi-Fi scans", "Wireless start-up logo"};
    /** Test switches, default OFF, in Settings-screen order. */
    static final String[] FEATURES = {SIDE_ASSISTANT, TALK_HOLD, WIRELESS_ANNOUNCE, CAR_GPS, BOOT_BLACKOUT, WIRELESS_TEST, WIRELESS_BOOT_DELAY, CONTINUOUS_DIAG_REC};
    static final String[] FEATURE_NAMES = {"Side-panel press opens Gemini", "Hold talk button: Gemini",
        "Wireless announce (P3)", "Car GPS to phone (T25)", "Black screen at boot (old)", "Wireless test (P4)", "Wireless: wait 30 s after boot (test)", "Continuous diagnostic recording"};

    /**
     * Settings version. T190 (operator request): an update KEEPS every switch the owner set; only switches that are new
     * since the last version get their default, and retired keys are dropped. (Before T190 every update reset all switches.)
     */
    static final int SCHEMA = 190;
    static final String[] RETIRED_KEYS = {"layout_probe", "touch_centered", "f_self_recovery", "f_tile_return", "f_talk_assistant", "f_dash_refresh"};

    static int validDpi(int dpi) {
        for (int d : DPI_CHOICES) if (d == dpi) return d;
        return DPI_DEFAULT;
    }

    static int validVolumeSize(int size) { return size >= 0 && size < VOLUME_SCALE.length ? size : VOLUME_SIZE_DEFAULT; }

    private static SharedPreferences prefs(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (p.getInt("schema", 0) < SCHEMA) migrate(p);
        return p;
    }

    /** Keeps the owner's switches: writes defaults only for missing switches, drops retired keys. */
    private static void migrate(SharedPreferences p) {
        SharedPreferences.Editor e = p.edit().putInt("schema", SCHEMA);
        for (String k : RETIRED_KEYS) e.remove(k);
        for (String k : missingDefaults(p.getAll().keySet())) e.putBoolean(k, isOption(k));
        e.commit();
    }

    /** The switches with no stored value yet (new since the last version); everything else is left as the owner set it. Pure, host-tested. */
    static java.util.List<String> missingDefaults(java.util.Set<String> present) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (String o : OPTIONS) if (!present.contains(o)) out.add(o);
        for (String f : FEATURES) if (!present.contains(f)) out.add(f);
        return out;
    }

    static int dpi(Context c) { return validDpi(prefs(c).getInt("dpi", DPI_DEFAULT)); }
    static boolean setDpi(Context c, int dpi) { return prefs(c).edit().putInt("dpi", validDpi(dpi)).commit(); }

    /** T110: map colours. 0 = follow the car (Honda's display mode), 1 = always day, 2 = always night. */
    static final String[] NIGHT_NAMES = {"Auto", "Day", "Night"};
    static final String NIGHT_LABEL = "Day / Night / Auto";
    static int nightOverride(Context c) { int v = prefs(c).getInt("night_override", 0); return v >= 0 && v < 3 ? v : 0; }
    static int nextNight(int v) { return (v + 1) % 3; }
    /**
     * Wireless test variant (CODEX-BT-TRIGGER.md, CODEX-WIRELESS2.md): 0 secure listener, 1 insecure listener,
     * 2 secure + one headset nudge after unplug, 3 insecure + head unit's own Wi-Fi joining paused (T180),
     * 4 = 3 + ask for a 5 GHz group (T180).
     */
    static final String[] WIRELESS_VARIANTS = {"Secure", "Insecure", "Nudge", "Quiet Wi-Fi", "Quiet + 5 GHz", "Honda reconnect"};
    static int wirelessVariant(Context c) { int v = prefs(c).getInt("wireless_variant", 0); return v >= 0 && v < WIRELESS_VARIANTS.length ? v : 0; }
    static boolean setWirelessVariant(Context c, int v) { return prefs(c).edit().putInt("wireless_variant", v >= 0 && v < WIRELESS_VARIANTS.length ? v : 0).commit(); }
    /** T290 (AAWireless advice, CODEX-DROPOUT-RESEARCH): 5 GHz channel for the wireless group. Index 0 = 36 (the T180-T280 behaviour). */
    static final int[] WIRELESS_CHANNELS = {36, 149};
    static final int WIRELESS_CHANNEL_DEFAULT = 1; // T300: 149 (T290 car test: fewer freezes than 36)
    static int wirelessChannelIndex(Context c) { int v = prefs(c).getInt("wireless_channel", WIRELESS_CHANNEL_DEFAULT); return v >= 0 && v < WIRELESS_CHANNELS.length ? v : WIRELESS_CHANNEL_DEFAULT; }
    static int wirelessChannel(Context c) { return WIRELESS_CHANNELS[wirelessChannelIndex(c)]; }
    static boolean setWirelessChannelIndex(Context c, int v) { return prefs(c).edit().putInt("wireless_channel", v >= 0 && v < WIRELESS_CHANNELS.length ? v : WIRELESS_CHANNEL_DEFAULT).commit(); }
    /** T300: Android scan-interval settings the "fewer car Wi-Fi scans" test changes, and what they were before (restored at stop and boot). */
    static String savedScanSettings(Context c) { return prefs(c).getString("p4_saved_scan_settings", ""); }
    static boolean setSavedScanSettings(Context c, String v) { return prefs(c).edit().putString("p4_saved_scan_settings", v).commit(); }
    /**
     * T290 "stutter fix" (AAWireless Audio Stutter Fix / aa-proxy audio_max_unacked): how many music frames the phone may send
     * ahead of the car's acknowledgements, so it can catch up faster after a Wi-Fi gap.
     * mirror53: defaults to Low (32 frames) so built-in Wireless AA rides out brief 5 GHz RF hiccups without stalling.
     */
    static final String[] STUTTER_NAMES = {"Off", "Low", "High", "Max"};
    static final int[] STUTTER_FRAMES = {16, 32, 64, 128};
    static final int STUTTER_DEFAULT = 1;
    static int stutterIndex(Context c) { int v = prefs(c).getInt("stutter_fix", STUTTER_DEFAULT); return v >= 0 && v < STUTTER_FRAMES.length ? v : STUTTER_DEFAULT; }
    static boolean setStutterIndex(Context c, int v) { return prefs(c).edit().putInt("stutter_fix", v >= 0 && v < STUTTER_FRAMES.length ? v : STUTTER_DEFAULT).commit(); }
    static boolean variantInsecure(int v) { return v == 1 || v >= 3; }
    static boolean variantQuiet(int v) { return v >= 3; }
    static boolean variant5GHz(int v) { return v == 4 || v == 5; }
    /** T210: after unplugging, Honda's own Bluetooth service reconnects the phone's calls once (Quiet + 5 GHz otherwise). */
    static boolean variantHondaReconnect(int v) { return v == 5; }
    /** T180: saved-network ids paused by the wireless test, restored when it stops (survives a crash: restored at the next start). */
    static String pausedNetworks(Context c) { return prefs(c).getString("p4_paused_networks", ""); }
    static boolean setPausedNetworks(Context c, String ids) { return prefs(c).edit().putString("p4_paused_networks", ids).commit(); }
    /** T180: the 5 GHz channel request is in force (reset at stop, after boot, or at the next start). */
    static boolean p2pChannelsSet(Context c) { return prefs(c).getBoolean("p4_channels_set", false); }
    static boolean setP2pChannelsSet(Context c, boolean on) { return prefs(c).edit().putBoolean("p4_channels_set", on).commit(); }
    static boolean setNightOverride(Context c, int v) { return prefs(c).edit().putInt("night_override", v >= 0 && v < 3 ? v : 0).commit(); }
    /** Night as reported to the phone; carNight null = the car has not reported yet. */
    static Boolean effectiveNight(int override, Boolean carNight) { return override == 1 ? Boolean.FALSE : override == 2 ? Boolean.TRUE : carNight; }

    static boolean volumeDisplay(Context c) { return prefs(c).getBoolean("volume_display", true); }
    static boolean setVolumeDisplay(Context c, boolean on) { return prefs(c).edit().putBoolean("volume_display", on).commit(); }

    static int volumeSize(Context c) { return validVolumeSize(prefs(c).getInt("volume_size", VOLUME_SIZE_DEFAULT)); }
    static boolean setVolumeSize(Context c, int size) { return prefs(c).edit().putInt("volume_size", validVolumeSize(size)).commit(); }

    static int diagStorageLimitMb(Context c) {
        return DiagRecorderLogic.validStorageMb(prefs(c).getInt("diag_storage_mb", DiagRecorderLogic.DEFAULT_STORAGE_MB));
    }
    static boolean setDiagStorageLimitMb(Context c, int mb) {
        return prefs(c).edit().putInt("diag_storage_mb", DiagRecorderLogic.validStorageMb(mb)).commit();
    }

    static boolean isOption(String key) {
        for (String o : OPTIONS) if (o.equals(key)) return true;
        return false;
    }

    static boolean isKnownFeature(String key) {
        if (isOption(key)) return true;
        for (String f : FEATURES) if (f.equals(key)) return true;
        return false;
    }

    /** Options default on, test switches default off. */
    static boolean feature(Context c, String key) { return isKnownFeature(key) && prefs(c).getBoolean(key, isOption(key)); }
    static boolean setFeature(Context c, String key, boolean on) {
        return isKnownFeature(key) && prefs(c).edit().putBoolean(key, on).commit();
    }

    private static final String KEY_OTA_RESTORE_WIRELESS = "ota_restore_wireless";

    /** True when Hackura temporarily paused Wireless AA so a vehicle OTA update can complete cleanly. */
    static boolean wirelessPausedForOta(Context c) {
        return prefs(c).getBoolean(KEY_OTA_RESTORE_WIRELESS, false);
    }

    /**
     * Temporarily disables Hackura Wireless AA (stopping Wi-Fi Direct / P2P station pause and, when
     * stopActiveAa is true, ending any active AA session) so Wi-Fi OTA transfer and Android's
     * PackageInstaller prompt are never blocked or obscured. Automatically restored after update.
     */
    static boolean pauseWirelessForOta(Context c, boolean stopActiveAa) {
        if (c == null) return false;
        boolean wasOn = feature(c, WIRELESS_AA);
        if (wasOn) {
            prefs(c).edit()
                .putBoolean(KEY_OTA_RESTORE_WIRELESS, true)
                .putBoolean(WIRELESS_AA, false)
                .commit();
            try { WirelessProbeService.stop(c); } catch (RuntimeException ignored) { }
            try { WirelessProbeService.restoreAfterBoot(c); } catch (RuntimeException ignored) { }
        }
        if (stopActiveAa) {
            try { c.stopService(new android.content.Intent(c, AaSessionService.class)); } catch (RuntimeException ignored) { }
        }
        return wasOn;
    }

    /** Restores Hackura Wireless AA automatically after an OTA update completes or Hackura reopens. */
    static boolean restoreWirelessAfterOta(Context c) {
        if (c == null) return false;
        SharedPreferences p = prefs(c);
        if (!p.getBoolean(KEY_OTA_RESTORE_WIRELESS, false)) return false;
        p.edit()
            .putBoolean(KEY_OTA_RESTORE_WIRELESS, false)
            .putBoolean(WIRELESS_AA, true)
            .commit();
        try { WirelessProbeService.startDaily(c); } catch (RuntimeException ignored) { }
        return true;
    }

    /** Back to the defaults: options on, test switches off, standard density, volume display on, medium panel. */
    /** Pictures per second asked from Android Auto: 60 (Smooth) or 30 (Performance, half the work). Applies on the next connection. */
    static int videoFps(Context c) { return prefs(c).getInt("video_fps", 60) == 30 ? 30 : 60; }
    static boolean setVideoFps(Context c, int fps) { return prefs(c).edit().putInt("video_fps", fps == 30 ? 30 : 60).commit(); }

    static boolean resetAll(Context c) {
        SharedPreferences.Editor e = prefs(c).edit().putInt("dpi", DPI_DEFAULT)
            .putBoolean("volume_display", true).putInt("volume_size", VOLUME_SIZE_DEFAULT).putInt("night_override", 0).putInt("video_fps", 60);
        for (String o : OPTIONS) e.putBoolean(o, true);
        for (String f : FEATURES) e.putBoolean(f, false);
        return e.commit();
    }

    /** Values fixed for one phone connection. */
    static final class Snapshot {
        final boolean absoluteTouch, mediaSource, carGps, sideScroll, trackInfo, turnByTurn, wirelessAnnounce, navVolume, sideAssistant, sideReturn, talkVoice, volumeDisplay;
        final int volumeSize, dpi;
        Snapshot(boolean absoluteTouch, boolean mediaSource, boolean carGps, boolean sideScroll, boolean trackInfo,
                 boolean turnByTurn, boolean wirelessAnnounce, boolean navVolume, boolean sideAssistant, boolean sideReturn, boolean talkVoice, boolean volumeDisplay, int volumeSize, int dpi) {
            this.absoluteTouch = absoluteTouch; this.mediaSource = mediaSource; this.carGps = carGps;
            this.sideScroll = sideScroll; this.trackInfo = trackInfo; this.turnByTurn = turnByTurn; this.wirelessAnnounce = wirelessAnnounce;
            this.navVolume = navVolume; this.sideAssistant = sideAssistant; this.sideReturn = sideReturn; this.talkVoice = talkVoice;
            this.volumeDisplay = volumeDisplay; this.volumeSize = validVolumeSize(volumeSize); this.dpi = validDpi(dpi);
        }
        /** No phone connected yet: options on, test switches off, standard density, volume display on. */
        static final Snapshot DEFAULTS = new Snapshot(true, true, false, true, true, true, false, true, false, true, true, true, VOLUME_SIZE_DEFAULT, DPI_DEFAULT);
        float volumeScale() { return VOLUME_SCALE[volumeSize]; }
        String describe() {
            return "absoluteTouch=" + absoluteTouch + " mediaSource=" + mediaSource + " carGps=" + carGps
                + " sideScroll=" + sideScroll + " trackInfo=" + trackInfo + " turnByTurn=" + turnByTurn + " wirelessAnnounce=" + wirelessAnnounce + " navVolume=" + navVolume
                + " sideAssistant=" + sideAssistant + " sideReturn=" + sideReturn + " talkVoice=" + talkVoice
                + " volumeDisplay=" + volumeDisplay + " volumeSize=" + VOLUME_SIZE_NAMES[volumeSize] + " dpi=" + dpi;
        }
    }

    static Snapshot snapshot(Context c) {
        return new Snapshot(feature(c, ABSOLUTE_TOUCH), feature(c, MEDIA_SOURCE), feature(c, CAR_GPS),
            feature(c, SIDE_SCROLL), feature(c, TRACK_INFO), feature(c, TURN_BY_TURN), feature(c, WIRELESS_ANNOUNCE),
            feature(c, NAV_VOLUME), feature(c, SIDE_ASSISTANT), feature(c, SIDE_RETURN), feature(c, TALK_VOICE), volumeDisplay(c), volumeSize(c), dpi(c));
    }
}
