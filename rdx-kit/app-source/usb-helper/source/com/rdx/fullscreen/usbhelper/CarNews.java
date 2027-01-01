package com.rdx.fullscreen.usbhelper;

import java.util.ArrayList;
import java.util.List;

/**
 * User-focused What's New feature discovery cards synchronized with shared/release-notes.json
 * (schemaVersion = 1) and phone-app WhatsNew.java, plus separate full technical changelog pages.
 */
final class CarNews {
    static final int SCHEMA_VERSION = 1;
    static final int LATEST_VEHICLE_PUBLISHED = 65;

    static final class Highlight {
        final String id;
        final String title;
        final String summary;
        final String howTo;
        final String settingsPath;
        final String icon;
        final String scope; // "vehicle", "phone", "both"
        final int minVehicle;
        final String minPhone;
        final boolean controlChange;

        Highlight(String id, String title, String summary, String howTo, String settingsPath,
                  String icon, String scope, int minVehicle, String minPhone, boolean controlChange) {
            this.id = id;
            this.title = title;
            this.summary = summary;
            this.howTo = howTo;
            this.settingsPath = settingsPath;
            this.icon = icon;
            this.scope = scope;
            this.minVehicle = minVehicle;
            this.minPhone = minPhone;
            this.controlChange = controlChange;
        }

        String scopeBadge() {
            if ("both".equals(scope)) return "VEHICLE + PHONE";
            if ("phone".equals(scope)) return "PHONE APP";
            return "VEHICLE";
        }
    }

    static final class MinorFix {
        final int minVehicle;
        final String scope;
        final String text;
        MinorFix(int minVehicle, String scope, String text) {
            this.minVehicle = minVehicle;
            this.scope = scope;
            this.text = text;
        }
    }

    /** Synchronized with shared/release-notes.json (verified by tests/test-whats-new.py). */
    static final Highlight[] HIGHLIGHTS = {
        new Highlight(
            "cluster_mini_map",
            "Mini Map on the Cluster",
            "During a route, show the live Google Maps or Waze map on the cluster with the next turn on top, or keep the turn arrow.",
            "Open Cockpit Menu -> Cluster & Sport -> During a Route and pick Mini Map. Keep the map open on the Android Auto screen.",
            "Cockpit Menu -> Cluster & Sport -> During a Route",
            "gauge", "vehicle", 57, "5.6.32", false),
        new Highlight(
            "independent_welcome",
            "Independent Cinematic Welcome",
            "Plays once per genuine vehicle ignition cycle across wired AA, wireless AA, dongles, Bluetooth-only, or zero phone connected — starting with a vehicle-neutral Hackura Precision intro until you choose your Acura model & color.",
            "Choose Off, Precision, or Sport in Cockpit Menu -> Appearance -> Animations, or pick your Acura model & OEM color in Phone Settings -> Welcome Car to cache its 3D intro locally.",
            "Cockpit Menu -> Appearance -> Welcome  |  Phone App -> Settings -> Welcome Car",
            "gauge", "both", 48, "5.6.22", false),
        new Highlight(
            "perf_telemetry_suite",
            "Native Sport Performance Timers",
            "Real GPS acceleration & braking timers (0-30, 0-60/0-100, 1/8 mi, 1/4 mi with trap speed, 60-0 braking distance) plus directional Peak G Hold (Lat / Accel / Brake) inside Sport View.",
            "Open Cockpit Menu -> Cluster & Sport -> Open Sport View. Uses 100% real GPS and Acura OEM G-Forces (zero simulated telemetry); tap Reset Peaks & Timers anytime.",
            "Cockpit Menu -> Cluster & Sport -> Open Sport View",
            "gauge", "vehicle", 47, "5.6.21", false),
        new Highlight(
            "now_playing_mid",
            "Now Playing MID",
            "Show live album artwork, song title, artist, and playback progress on the Acura 120x120 speedometer MID in Media Only, Media + Speed, or Media + Road Info mode.",
            "Enable under Cockpit Menu -> Cluster & Sport -> Now Playing. Works with Android Auto and Car Browser apps (Spotify, YouTube, Plex); active navigation always takes priority.",
            "Cockpit Menu -> Cluster & Sport -> Now Playing",
            "gauge", "both", 42, "5.6.16", false),
        new Highlight(
            "themed_volume_hud",
            "Theme-Synced Volume HUD & Cockpit Polish",
            "Razor-sharp obsidian glass Volume HUD with vector speaker waves, gradient fill bar, and floating cockpit overlays that automatically match your active theme and IDS Drive Mode.",
            "Turn the Acura volume knob anytime; switch themes or IDS Drive Mode to see the Volume HUD, toasts, Day/Night popup, and Split Screen seam adapt live.",
            "Cockpit Menu -> Appearance -> Theme",
            "gauge", "vehicle", 41, "5.6.15", false),
        new Highlight(
            "quick_actions",
            "Quick Actions & Layout Presets",
            "1-tap drawer for Connectivity, Layout Presets (Minimal / Standard / Full / Custom), Quick Switcher, Brightness, Smart Resume, Driver, and Updates.",
            "Tap Quick Actions in the cockpit header, or pick Minimal, Standard, or Full presets under Home & Layout.",
            "Cockpit Header -> Quick Actions  |  Cockpit Menu -> Home & Layout",
            "grid", "vehicle", 38, "5.6.10", false),
        new Highlight(
            "smart_resume",
            "Smart Resume",
            "Automatically restores your last compatible Car App, Split Screen, or Android Auto session after Standby reconnects without reloading active apps.",
            "Enabled by default; toggle ON/OFF anytime in Controls or directly inside Quick Actions.",
            "Cockpit Menu -> Controls -> Smart Resume",
            "switcher", "vehicle", 38, "5.6.10", false),
        new Highlight(
            "feature_tour",
            "Interactive Feature Tour",
            "Guided spotlight tips walk you through the newest cockpit and phone features with Skip Category and Skip All controls.",
            "Tap Show me (Tour) inside What's New, or replay Full Tour or any single category anytime from System -> Interactive Feature Tour.",
            "Cockpit Menu -> System -> Interactive Feature Tour  |  Phone App -> Updates",
            "touchpad", "both", 37, "5.6.9", false),
        new Highlight(
            "true3d_welcome",
            "True-3D Cinematic Welcome Packs",
            "Real 3D Acura RDX and TLX Type S animations in 5 OEM colors (Black, Red, Apex Blue, Platinum White, Liquid Carbon) with Sport+ orbits and Type S rims.",
            "Pick your vehicle model and color in Hackura Launcher Settings -> Name & IP -> Welcome Car; updates sync automatically to the car.",
            "Phone App -> Settings -> Welcome Car",
            "gauge", "both", 21, "5.6.9", false),
        new Highlight(
            "quick_switcher",
            "Quick Switcher",
            "Switch between Android Auto, Precision Launcher, Split Screen, and warm apps from one Alt+Tab overlay.",
            "Hybrid mode is now default: short press cycles Hackura screens (including AA + App Split Screen); hold (~0.65s) opens Quick Switcher. Press again to advance or Back to close.",
            "Cockpit Menu -> Controls -> Side Panel Button",
            "switcher", "vehicle", 36, "5.6.8", true),
        new Highlight(
            "adaptive_layout",
            "Adaptive Layout",
            "Hide unused apps and automatically resize your remaining panels to fill the 1920x720 stage.",
            "Switch Layout Mode to Adaptive, toggle any app ON/OFF, and check the live preview before leaving the menu.",
            "Cockpit Menu -> Home & Layout -> App Panels",
            "grid", "vehicle", 36, "5.6.8", false),
        new Highlight(
            "multi_driver",
            "Multi-Driver Profiles",
            "Up to 3 drivers share one Acura with separate names, themes, wallpapers, layouts, and visible apps.",
            "Install Hackura Launcher on each driver's phone; connecting Standby auto-loads their profile, or switch manually in Home & Layout.",
            "Cockpit Menu -> Home & Layout -> Driver",
            "driver", "both", 36, "5.6.8", false),
        new Highlight(
            "smart_connect",
            "Smart Connectivity & Auto-Updates",
            "Auto-discovers changed hotspot IPs, checks for updates daily with notifications, and diagnoses issues in Connection Doctor.",
            "Tap Connection Doctor on the phone app for live Bluetooth, Hotspot, VPN, port 5299, and battery checks.",
            "Phone App -> Connection Doctor  |  Updates",
            "ota", "both", 36, "5.6.8", false),
        new Highlight(
            "wifi_ota",
            "1-Tap Wi-Fi Vehicle Updates",
            "Download official Universal Zero-OEM vehicle updates on your phone and install them on your Acura over Wi-Fi.",
            "Connect in Hands-Free Standby, tap Download & Update Vehicle in the phone app, then tap Install while parked.",
            "Phone App -> Updates  |  Cockpit Menu -> System -> Updates",
            "ota", "both", 35, "5.6.6", false),
        new Highlight(
            "cluster_mid",
            "OEM Cluster MID & Sport View",
            "Show live digital speed, Sport Arc, 0-60 Timer, or turn-by-turn nav arrows directly inside the Acura speedometer MID.",
            "Pick a MID gauge style and top line; Google Maps and Waze turn arrows automatically take priority during navigation.",
            "Cockpit Menu -> Cluster & Sport -> MID Gauge",
            "gauge", "vehicle", 28, "5.6", false),
    };

    static final MinorFix[] MINOR_FIXES = {
        new MinorFix(65, "vehicle", "Hackura steps aside while Acura shows the lumbar or seat adjustment, then comes back on its own. Sport View has Set Zero for the G-meter, G-Force Axes has four directions, and Gauge Position moves the cluster gauge to the right."),
        new MinorFix(64, "both", "Community Diagnostics can send technical logs on its own after you accept once on your phone. App names, addresses and text are removed before anything leaves the car."),
        new MinorFix(63, "both", "Community Diagnostics can share more detail, only if you accept: Acura model, how you connect and which features were in use. Your phone shows a reporter code, and adding your name is optional."),
        new MinorFix(62, "both", "YouTube and other video catches up with the sound after a connection pause instead of staying seconds behind. Update the phone app and the vehicle."),
        new MinorFix(61, "vehicle", "Match Drive Mode reads Snow, Comfort, Sport and Sport+ and can color the whole launcher, the Mini Map can move left and zoom in, and apps no longer open by themselves when the car starts."),
        new MinorFix(60, "vehicle", "The cluster keeps your navigation view for the whole route, music gets priority when the processor is busy, Android Auto Video can run at 30 fps, and a still map no longer sends you to the Acura home screen."),
        new MinorFix(59, "vehicle", "Mini Map adjusts by itself when the Android Auto map is split screen or full screen."),
        new MinorFix(58, "vehicle", "Hackura Settings is easier to follow: buttons are grouped by physical button, Turn-by-Turn is now in General, and settings that do nothing in your setup are hidden or explained."),
        new MinorFix(57, "vehicle", "Mini Map on the cluster during a route, a bigger turn arrow, and a simpler Cockpit Menu that groups the choices that replace each other."),
        new MinorFix(56, "vehicle", "New turn arrow with distance bars (Beta), IDS Bar that keeps following the dial (Beta), MID Trip in your MPH or KM/H setting, centered 0-60 gauge and an option to rotate the G-Force axes."),
        new MinorFix(0, "phone", "Welcome Car Studio polish: displays full official Acura OEM paint names (2-line uniform swatches) with verified factory paint codes (NH-893P, R-568P, B-621P, NH-883P, NH-885M, YR-651P, plus extended OEM codes) and clear Coming Soon guidance for on-demand colors rendered by community request."),
        new MinorFix(53, "vehicle", "Built-in Wireless AA Anti-Freeze Hardening: acquires WIFI_MODE_FULL_HIGH_PERF WifiLock (with WAKE_LOCK) during P2P and active TCP AA sessions to prevent Android 5.1 Wi-Fi power-save stalls, pauses background wifi_scan_always_enabled alongside 5-min scan intervals (safely restored on stop/boot), adds IPTOS_LOWDELAY QoS + 256 KB TCP send buffer, raises default Audio Stutter Buffer to Low (32 frames), and triggers instant IDR keyframe recovery after >=2.5s Wi-Fi hiccups."),
        new MinorFix(0, "phone", "Upgraded Welcome Car Studio with live real-3D H.264 playback of the actual bundled Acura Blender animations (zero extra APK overhead), custom single-family automotive vector icons across the 4-tab bottom bar (Drive tachometer, Cockpit car, Apps grid, Settings gear), Tiger Eye Pearl (YR-651P) 3D welcome packs for both Acura RDX and TLX Type S, and on-demand support for 6 additional OEM paints (Modern Steel, Lunar Silver, Gunmetal, Fathom Blue, Canyon Bronze, White Diamond)."),
        new MinorFix(52, "both", "Fixed recurring startup USB permission dialog (UsbConfirmActivity) with startup scan, two-phase verified Use-by-Default checkbox commit, temporary overlay yield & Welcome deferral for manual confirmation, and automatic accessibility re-bind after OTA updates; redesigned the Android companion app with 4-tab navigation (Drive / Cockpit / Apps / Settings), progressive Welcome Car studio (Model -> OEM paint swatches -> Animation), and contextual Update hierarchy."),
        new MinorFix(49, "vehicle", "Fixed OEM IDS Individual Settings (holding the physical IDS button) appearing behind Hackura — now temporarily yields without interrupting Android Auto, media, Standby, or Split Screen and auto-restores on close; reduced Dynamic Mode animation stutter via 450ms Binder debounce and quiet-clock pauses; eliminated occluded AA GPU overdraw and SGX544 PathCache/Typeface stalls in Layout & Profiles under Wireless AA."),
        new MinorFix(48, "both", "Decoupled the welcome animation from Android Auto and launcher visibility: upgrades aa.overlay.VIDEO in-place without interrupting playback, adds Acura OEM LCD ignition detection, prevents false replays on AA/Wi-Fi reconnects, yields immediately to reverse camera & OEM safety screens, and defaults first-time installs to a vehicle-neutral Hackura Precision intro."),
        new MinorFix(47, "both", "Fixed Full Tour freeze on Android 5.1.1 / PowerVR SGX544 (4-rect scrim + non-focus-stealing overlay + deferred mount), added selectable Volume HUD styles (Precision Pill / Compact Slim / Bottom Bar) and theme-synced Now Playing progress bar, hardened Wi-Fi OTA busy-lock & GitHub ETag 304 caching, and brought Linux/macOS installer parity."),
        new MinorFix(46, "both", "Vehicle OTA now automatically pauses Hackura Wireless AA when tapping Install (plus a 1-tap Pause Wireless AA button in System -> Updates so the car reconnects to your hotspot) and automatically restores Wireless AA after installation completes."),
        new MinorFix(44, "vehicle", "Now Playing MID v2.1 polish: replaced steppy character-shifting on Acura's static OEM top line with clean 3.5s Song Title <-> Artist alternation (word-safe trimming), paired with enlarged 98x98 Media Only artwork and spacious stacked 72x72 artwork + full-width Digital Speed."),
        new MinorFix(42, "both", "Added Car Browser album/video artwork extraction (Spotify, YouTube, YT Music, Plex) for both Precision Launcher and the 120x120 Now Playing MID, with per-driver persistence and anti-flicker progress throttling."),
        new MinorFix(41, "vehicle", "Emulator-verified fixes: cold-tap guard for YouTube/Car Browser touches (0% dropped clicks in 1,000-click test), What's New highlight cards height fix on Android 5.1.1, unclipped Quick Switcher header on 1-card views, crisp monochrome icons, and improved Android 15/16 / Samsung S26 Ultra in-app updater with Auto Blocker guidance."),
        new MinorFix(40, "both", "1-tap YouTube / Car Browser touch stabilization (Steady Cursor 150ms aim freeze + 20px click-slop guard), OEM Digital Speed MID enabled by default, smarter standalone Android Auto USB launch, and clear Set as Main troubleshooting feedback."),
        new MinorFix(39, "vehicle", "Hotfix: fixed Quick Actions Layout Preset crash (with automatic self-healing recovery), blocked Acura's OEM 30% sidebar while Hackura is active, and enabled instant hold-to-open Quick Switcher in Hybrid mode."),
        new MinorFix(36, "both", "Redesigned What's New discovery cards (auto-shows once while parked on the car) with full Technical Changelog kept separate."),
        new MinorFix(0, "phone", "Updates card accurately reports when both phone and vehicle are up to date, and moves manual APK sideload under Settings -> Developer / Tester."),
        new MinorFix(36, "vehicle", "Clearer legacy per-owner signing mismatch guidance in VehicleOtaManager plus subtle vehicle header badge when a newer OTA is ready."),
        new MinorFix(35, "both", "Windows 1-click installer (install-hackura-launcher.cmd), live interactive Step 4 prompts, and Canadian RDX firmware 168 compatibility."),
    };

    /** Full technical changelog kept accessible separately from the Highlights view. */
    static final String[][] PAGES = {
        {"Technical Changelog",
            "mirror65: Seat adjustment shows over the launcher, G-meter Set Zero and cluster Gauge Position.",
            "mirror64: Automatic logs for Community Diagnostics, only if you accept.",
            "mirror63: Community Diagnostics with optional detail, a reporter code and an optional name.",
            "mirror62: Video catches up with the sound after a connection pause (shorter queues, jumps to the newest picture).",
            "mirror61: Match Drive Mode for the launcher and cluster gauges, Mini Map position and zoom, apps wait for a tap when the car starts.",
            "mirror60: Navigation view stays during a route, lighter Mini Map, audio priority, 60 or 30 fps Android Auto video, parked screen and volume popup fixes.",
            "mirror59: Mini Map crop follows the split screen or full screen map layout.",
            "mirror58: Hackura Settings reorganized by what each choice does, and clearer Acura wording.",
            "mirror57: Mini Map on the cluster, bigger turn arrow and a simpler Cockpit Menu.",
            "mirror56: New turn arrow with distance bars (Beta), IDS Bar that follows the dial (Beta), MID Trip units, centered 0-60 gauge and G-Force axes option.",
            "mirror55: Reliability release — fixes the black picture when the car starts straight into Android Auto; closes Android Auto without blocking the screen and starts the next session only after the previous one has finished; keeps the phone in use connected when an unknown device connects and hands the screen over cleanly between phones; prevents stuck touches and buttons; adds the Sleep Screen quick action; redraws Sport View and the cluster only when something changes; removes the '0.0 km' that some cars showed in Now Playing Media Only; and adds Community Diagnostics, off by default.",
            "mirror54: Consolidated Stability, Installer & Continuous Diagnostics Release — fixes P0 Interactive Feature Tour & Quick Actions NumberFormatException crash (safe OptionCommand parser + crash-isolated touch dispatch + guaranteed Back-Hold->Acura Home zero-reboot recovery); adds P1 OEM Seat/Lumbar/HVAC/Comfort popup temporary overlay yield & auto-restore (plus privacy-safe OEM_WIN_EVENT diagnostic logging); removes the red Split Screen divider seam and matches exact OEM Coolwalk 1920x720 card geometry & rounded corners; suppresses false Volume HUD popups on notification/guidance DSP preset swaps; eliminates stale YouTube/SPA album artwork on Now Playing MID track changes; adds optional Continuous Diagnostic Recording (disabled by default under Developer / Diagnostics, rotating 16/32/64 MB logs, crash-safe recovery, incident markers, strict privacy sanitization, and laptop-free Wi-Fi ZIP download/share in Hackura Launcher); and hardens Windows/Linux/macOS installers with a 120s ADB RSA authorization wait (zero kill-server loop), 8s post-RSA shell stall retry, macOS Bash 3.2 compatibility, Linux udev no-permissions guidance, and zero-JDK certificate pre-checks.",
            "mirror53: Built-in Wireless AA Anti-Freeze Hardening — adds WAKE_LOCK permission and non-reference-counted WIFI_MODE_FULL_HIGH_PERF WifiLock in both WirelessProbeService and AaSessionService (released cleanly on stop/shutdown/destroy) to prevent Android 5.1 Wi-Fi PS-Poll/DTIM sleep stalls; extends quietScans() to pause background wifi_scan_always_enabled=0 alongside 300s scan intervals (restored cleanly on stop/crash/boot); configures IPTOS_LOWDELAY (0x10) QoS + 256 KB send buffer on Wireless AA TCP sockets; changes default Audio Stutter Buffer from Off (16) to Low (32 frames); and triggers immediate pictureLost() IDR keyframe recovery when a >=2.5s Wi-Fi stall recovers.",
            "mirror52: Startup USB Authorization Fix (Jeff & Jono report) — matches com.android.systemui.usb.UsbConfirmActivity alongside UsbPermissionActivity/UsbResolverActivity, adds onServiceConnected() startup scan for pre-existing boot dialogs, introduces two-phase checkbox commit (tick Use-by-Default -> wait 200ms -> verify isChecked()==true before clicking OK so usb_device_manager.xml persists), yields Hackura overlay and defers Welcome Animation while a USB dialog is active (auto-restoring on close), prevents duplicate requestPermission calls while UsbConfirmActivity is visible, and restarts PersistentBootService on ACTION_MY_PACKAGE_REPLACED after OTA updates. Note: versionCode jumps 49->52 to reserve 50/51 for isolated experimental & rollback testing builds.",
            "mirror49: OEM IDS Individual Settings & Wireless AA GPU/Layout Freeze Fix — classifies com.honda.ids.PersonalIDSActivity vs com.honda.ids.VehicleIDSDialog (CockpitLogic.OemYieldState), temporarily yields Hackura's overlay (non-focusable/non-touchable/alpha=0) while holding the physical IDS knob so native Individual settings work normally without interrupting AA, audio, Standby, or Split Screen and auto-restores on close (cancels on physical Home); debounces VehicleIDSDialog accessibility IPC by 450ms and pauses 1Hz clock redraws for 3.2s during Dynamic Mode animations; eliminates occluded 1920x720 TextureView overdraw behind fullscreen Launcher/Menu/Tour, replaces CoachTourOverlayView drawRoundRect PathCache with pure axis-aligned drawRect borders + LAYER_TYPE_NONE, defers What's New Tour mount, and hoists Typeface.create out of AppPanelPreviewView & QuickSwitcherPreviewView onDraw.",
            "mirror48: Independent Cinematic Welcome Experience — decoupled WelcomeLayer onto container above both AA and Launcher, upgraded aa.overlay.VIDEO in-place without tearing down live welcome playback, improved genuine ignition-cycle detection with Acura OEM LCD_STATUS_CHANGED + 10s wake coalescing (eliminating false 5-min AA/Wi-Fi reconnect replays), added cold-boot zero-phone cached welcome startup, reverse camera / OEM safety yield, in-car Welcome selector (Off/Precision/Sport), and a vehicle-neutral Hackura Precision intro for first-time installs before a vehicle model/color is chosen.",
            "mirror47: Fixed Full Tour freeze on PowerVR SGX544/API 22 (replaced full-screen EVEN_ODD path cutout with 4-rect scrim, prevented key focus stealing, deferred layout/mount, added tap-outside escape); added Native Sport Performance Timers (0-30, 0-60/0-100, 1/8 mi, 1/4 mi + trap, 60-0 braking, directional Peak G Hold) fed strictly by real GPS + OEM G-Forces; added selectable Volume HUD styles (Precision Pill / Compact Slim / Bottom Bar) and theme-synced Now Playing progress bar; added auto-cleanup of installed staged OTA APKs, CastService otaBusy disconnect/watchdog reset, GitHub ETag 304 caching, and Linux/macOS installer parity.",
            "mirror46: Automatically pauses Hackura Wireless AA (stopping P2P/AA session & restoring Wi-Fi station) and releases overlays cleanly 350ms before launching Android's PackageInstaller when Install is tapped, then auto-restores Wireless AA on MY_PACKAGE_REPLACED / next launch; also adds a 1-tap Pause/Resume Wireless AA control inside Cockpit Menu -> System -> Updates.",
            "mirror45: Cleaned up Now Playing MID labels across Cockpit Menu, What's New, and Interactive Feature Tour.",
            "mirror44: Now Playing MID v2.1 — replaced choppy character-shifting on Acura's static OEM top text line with crisp OEM-style 3.5s Song Title <-> Artist page alternation (word-boundary trimming, static when no distinct artist), keeping the enlarged 98x98 Media Only cover and spacious 72x72 + full-width Digital Speed layout.",
            "mirror43: Now Playing MID v2 — added smooth step-marquee scrolling on Acura's native top OEM text line for long Song - Artist titles (pauses at start/end, static when <= 16 chars), removed duplicate track text from inside the 120x120 graphic, enlarged Media Only album cover to 98x98, stacked Media + Speed to 72x72 artwork + giant full-width 35px Digital Speed, and enlarged Media + Road Info artwork & OEM speed limit sign.",
            "mirror42: Added selectable Now Playing MID mode under Cockpit Menu -> Cluster & Sport with Media Only, Media + Speed, and Media + Road Info (verified OEM speed limit) styles; supports Android Auto and Car Browser apps (Spotify, YouTube, YT Music, Plex) including album artwork, playback progress, clean fallbacks, IDS/theme sync, automatic navigation priority, change-driven anti-flicker throttling, and per-driver persistence.",
            "mirror41: Redesigned Volume HUD into a sharper obsidian glass pill with vector speaker/wave icon, recessed precision track, live theme-synced gradient fill bar & glow, and zero per-frame allocations; unified theme accents across launcher toasts, Day/Night popup, AA Direct cursor dot, floating AA pill, and Split Screen divider seam; fixed cold-tap touch recovery, Android 5.1.1 What's New highlight card collapse, 1-card Quick Switcher Close clipping, and monochrome Quick Actions icons.",
            "mirror40: Added Steady Cursor click stabilization (150ms aim freeze + 50px drag threshold) to Car Browser / YouTube touchpad taps so Play/Pause clicks register on the first tap; enabled OEM Digital Speed MID gauge by default; auto-triggers USB AA launch from standalone Precision Launcher & HelperActivity; added clear Set as Main live-USB feedback in Hackura Settings.",
            "mirror39: Urgent hotfix — fixed Quick Actions Layout Preset ClassCastException crash (with automatic SharedPreferences self-heal on boot), consumed solitary Side-Panel button (KEYCODE_GUIDE) while Hackura is visible so Acura's stock 30% OEM sidebar never opens over Hackura (preserving 3-button Diagnostics & Acura Home), fixed instant ~0.65s hold-to-open Quick Switcher with Hybrid default, prevented standalone launcher side-panel minimize, and hardened AA + Wi-Fi OTA against launcher UI faults.",
            "mirror38: Smart Resume (auto-restores last compatible App / Split Screen / AA session on Standby reconnect with 12h staleness guard), customizable Quick Actions drawer (Connectivity, Layout Presets, Switcher, Brightness 100/80/60%, Smart Resume, Driver, Updates), and per-driver Cockpit Layout Presets (Minimal / Standard / Full / Custom).",
            "mirror37: Interactive Feature Tour (category-aware spotlight coach marks with Skip Category & Skip All, replay by category in Cockpit Menu -> System, parked-only auto-show), plus upgraded built-in True-3D Cinematic RDX welcome clips.",
            "mirror36: Adaptive App Panel Layout (0-6+ apps + live preview), Quick Switcher Alt+Tab overlay (Direct / Quick Switcher / Hybrid ~0.7s hold), Multi-Driver 3-profile auto-switching, vehicle update pill, and redesigned What's New.",
            "mirror35: Universal Zero-OEM vehicle APK (runtime OemAssetLoader, zero bundled OEM binaries), 1-tap GitHub Wi-Fi OTA, auto-release PackageInstaller overlay, and verified Canadian RDX inc168 profile.",
            "mirror33: Fullscreen 6-category Cockpit Menu, Precision Dark-Glass Hackura Settings, 2-tap Clean Uninstall, Native Sport Cockpit + 120x120 Sport MID, and standalone launcher boot.",
            "mirror32: Persistent owner signing key outside release ZIP with SHA-256 verification and non-consecutive upgrade safety.",
            "mirror30-31: Nav MID themed turn arrows + live digital speed, Cluster MID startup race fix, and Auto-rotating MID top line."},
        {"Earlier Technical History",
            "mirror28-29: OEM Speedometer MID gauges (Digital, Sport Arc, 0-60 Timer, Speed+Clock), MPH/KM/H units, GPS Trip, and Speed idle widget.",
            "mirror27: Adjustable Launcher Text size (Standard / Large / Extra Large) and Wired USB + Hotspot setup.",
            "mirror26: Trackpad relative pointer mode, side-edge scroll overhaul, AA 18.3 Cielo & Light Mode split-screen detection, and Cluster/HUD Now Playing.",
            "mirror25: Split screen beside Android Auto, updated side-panel cycle, reliable welcome animation, and single-touch paging.",
            "mirror16-22: Precision Launcher foundation, themes, seven clocks, custom wallpapers, steering-wheel controls, and voice search."},
    };

    private CarNews() { }

    /**
     * Returns only feature cards actually available for the installed vehicle build so unavailable
     * features are never advertised as functional.
     */
    static List<Highlight> highlightsForVehicle(int installedMirror) {
        int cap = installedMirror > 0 ? installedMirror : LATEST_VEHICLE_PUBLISHED;
        List<Highlight> out = new ArrayList<Highlight>();
        for (int i = 0; i < HIGHLIGHTS.length; i++) {
            if (HIGHLIGHTS[i].minVehicle <= cap) out.add(HIGHLIGHTS[i]);
        }
        return out;
    }

    static List<MinorFix> minorFixesForVehicle(int installedMirror) {
        int cap = installedMirror > 0 ? installedMirror : LATEST_VEHICLE_PUBLISHED;
        List<MinorFix> out = new ArrayList<MinorFix>();
        for (int i = 0; i < MINOR_FIXES.length; i++) {
            if (MINOR_FIXES[i].minVehicle <= cap) out.add(MINOR_FIXES[i]);
        }
        return out;
    }

    /** True only when the car has updated to a new version, accepted safety, AND is parked. */
    static boolean shouldAutoShow(int installedMirror, int seenMirror, boolean safetyAccepted, boolean vehicleMoving) {
        return installedMirror > 0 && seenMirror != installedMirror && safetyAccepted && !vehicleMoving;
    }

    static int page(int wanted) { return Math.max(0, Math.min(PAGES.length - 1, wanted)); }

    static String title(int page, int version) { return page == 0 ? PAGES[0][0] + (version > 0 ? "  \u00B7  mirror" + version : "") : PAGES[page][0]; }

    static String body(int page) {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < PAGES[page].length; i++) out.append(i > 1 ? "\n" : "").append("\u2022  ").append(PAGES[page][i]);
        return out.toString();
    }
}
