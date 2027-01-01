package com.ysk.hackuracast;

/**
 * What changed in every version and everything the app can do. Newest first.
 * "22|text" needs vehicle mirror22 or newer; "|text" works with any vehicle version.
 */
final class WhatsNew {
    /** Shared schema version synchronized with shared/release-notes.json & vehicle CarNews.java. */
    static final int SCHEMA_VERSION = 1;
    /** Newest vehicle version published when this app was built. */
    static final int LATEST_VEHICLE = 65;

    static final class Highlight {
        final String id, title, summary, howTo, settingsPath, icon, scope, minPhone;
        final int minVehicle;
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

        String availabilityBadge(int carVer) {
            if (minVehicle > 0 && carVer > 0 && carVer < minVehicle) {
                return "NEEDS VEHICLE MIRROR" + minVehicle;
            }
            if ("both".equals(scope)) return "VEHICLE + PHONE";
            if ("phone".equals(scope)) return "PHONE APP";
            return "VEHICLE";
        }

        boolean needsVehicleUpgrade(int carVer) {
            return minVehicle > 0 && carVer > 0 && carVer < minVehicle;
        }
    }

    static final class MinorFix {
        final int minVehicle;
        final String scope, text;
        MinorFix(int minVehicle, String scope, String text) {
            this.minVehicle = minVehicle;
            this.scope = scope;
            this.text = text;
        }
    }

    /** Synchronized with shared/release-notes.json & vehicle CarNews.java. */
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

    /** Returns only highlights published or already present on the connected car (never advertises unavailable features). */
    static java.util.List<Highlight> visibleHighlights(int car) {
        java.util.List<Highlight> out = new java.util.ArrayList<Highlight>();
        for (Highlight h : HIGHLIGHTS) {
            if (show(h.minVehicle, car)) out.add(h);
        }
        return out;
    }

    static java.util.List<MinorFix> visibleMinorFixes(int car) {
        java.util.List<MinorFix> out = new java.util.ArrayList<MinorFix>();
        for (MinorFix f : MINOR_FIXES) {
            if (show(f.minVehicle, car)) out.add(f);
        }
        return out;
    }

    /** version, vehicle version published with it ("" = phone app only), then its notes. */
    private static final String[][] NOTES = {
        {"5.6.40", "65",
            "65|Seat Adjustment on Screen: Hackura steps aside while Acura shows the lumbar or seat adjustment and comes back on its own.",
            "65|G-Meter Set Zero: park on level ground and tap Set Zero in Sport View. G-Force Axes now has four directions.",
            "65|Gauge Position: move the cluster gauge to the right if it does not line up with the title above it."},
        {"5.6.39", "64",
            "64|Automatic Logs: accept once and your phone sends technical logs from the car on its own, so we can find the cause of audio cuts and freezes. App names, addresses and text are removed first. Keep as is if you prefer."},
        {"5.6.38", "63",
            "63|More Helpful Diagnostics: if you share diagnostics, you can now choose to include your Acura model, how you connect and which features were in use. Keep as is if you prefer.",
            "|Reporter Code: Community Diagnostics shows a short code you can give us so we can find your reports. Adding your name is optional."},
        {"5.6.37", "62",
            "62|Video Catches Up: after a connection pause, YouTube and other video jumps to the newest picture instead of staying seconds behind the sound."},
        {"5.6.36", "61",
            "61|Match Drive Mode: Hackura now reads Snow, Comfort, Sport and Sport+. Choose Everywhere in Cockpit Menu, Appearance to color the launcher and cluster gauges.",
            "61|Mini Map Position and Zoom: move the map left or bring it closer in Cockpit Menu, Cluster & Sport.",
            "61|Quiet Start: apps no longer open by themselves when the car starts.",
            "|Continue Where You Left Off: open YouTube, Netflix or another app and it returns to the last page for up to a week."},
        {"5.6.35", "60",
            "60|Map Stays During a Route: the cluster keeps the Mini Map or turn arrow for the whole route instead of switching to the speed gauge.",
            "60|Smoother Audio: music gets priority when the car's processor is busy.",
            "60|Android Auto Video: choose Smooth (60 fps) or Performance (30 fps, less work for the car) in Hackura Settings, General, Screen & Sound.",
            "60|Parked Screen and Volume Fixes: a still map no longer sends you to the Acura home screen, and the volume popup stays quiet on notifications."},
        {"5.6.34", "59",
            "59|Mini Map in Full Screen: the Mini Map now adjusts by itself when the Android Auto map is split screen or full screen. Nothing to set."},
        {"5.6.33", "58",
            "58|Simpler Hackura Settings: General now has Connection, Screen & Sound and Send to the Car. Turn-by-Turn moved there because the cluster arrow and Mini Map need it.",
            "58|Buttons & Pad: settings are grouped by physical button, and Side Panel shows the one thing a short press does.",
            "58|Less Clutter: settings that do nothing in your setup are hidden, and the screen tells you when one setting needs another."},
        {"5.6.32", "57",
            "57|Mini Map on the Cluster: during a route, choose Turn Arrow or Mini Map. It copies the live map from the Android Auto screen, so keep Google Maps or Waze open there.",
            "57|Simpler Cluster & Sport Menu: one group for what shows without a route and one for what shows during a route. You only see the settings of the view you picked.",
            "57|Bigger Turn Arrow: our distance bars are gone because Acura already shows its own.",
            "57|Clearer Cockpit Menu: Theme Color, Layout Preset, App Panels, Side Panel Button and Quick Actions now say what each choice changes."},
        {"5.6.31", "56",
            "56|New Turn Arrow (Beta): one solid arrow in your theme color, with five distance bars that empty as you get close to the turn. Not confirmed in every car yet, so tell us how it looks on your cluster and HUD.",
            "56|IDS Bar Tracking (Beta): the bar keeps following the dial through Snow, Comfort, Sport and Sport+ while you turn it. Individual is not supported yet.",
            "56|Cluster & Sport Fixes: MID Trip follows your MPH or KM/H setting, the 0-60 gauge is centered, and G-Force Axes can be rotated if your meter moves the wrong way.",
            "|Connection Doctor by Setup: choose how your phone connects and see the steps for that setup, including when you need Mobile Hotspot."},
        {"5.6.30", "55",
            "55|Android Auto Startup Black Screen Fix & Cleaner Session Closing: the picture no longer stays black when the car starts straight into Android Auto; ending Android Auto no longer blocks the car screen while it closes, and starting it again waits until the previous session has finished.",
            "55|Phone Link & Input Reliability: an unknown connection can no longer disconnect the phone in use, switching from one phone to another no longer leaves the old video on screen, and a busy moment no longer leaves a touch or button stuck.",
            "55|Sleep Screen Quick Action & Lighter Sport/MID Updates: turn the Hackura home screen black with one tap (tap or press Back to wake it), and Sport View and the cluster redraw only when something changes.",
            "|Ready for the New Project Home: the app accepts updates from the current GitHub address and from the future shared Hackura project, so updates keep arriving after the move.",
            "55|Clean Now Playing MID: removes the '0.0 km' that some cars showed next to the artwork in Media Only.",
            "55|Community Diagnostics (off by default): tap Share diagnostics and Accept to send a small numeric summary that helps find freezes and disconnects. No codes, VIN, location or messages. Stop or delete anytime."},
        {"5.6.29", "54",
            "54|Feature Tour & Quick Actions Freeze Fix + OEM Seat/Lumbar Popups: fixes the deterministic NumberFormatException crash when launching any Feature Tour category or Quick Actions toggle, adds crash-isolated touch dispatch and guaranteed Back-Hold escape to Acura Home without rebooting, and temporarily yields Hackura for native Acura seat, lumbar, memory, and climate/HVAC popups (auto-restoring cleanly on close).",
            "54|Pure OEM Split Screen, Volume HUD & YouTube MID Artwork Fixes: removes the red Split Screen divider line and matches native Coolwalk 1920x720 card geometry & rounded corners; suppresses false Volume HUD popups triggered by notification/guidance DSP swaps; and fixes stale YouTube/SPA album artwork on Now Playing MID when tracks change.",
            "54|Optional Continuous Diagnostic Recording & Phone Wi-Fi ZIP Export: enable rotating 16/32/64 MB crash-safe diagnostic logs under Developer / Diagnostics (OFF by default, zero overhead when disabled, privacy-sanitized) with automatic freeze/Wi-Fi/audio/IDS incident markers, and download or share sanitized ZIP reports directly from Hackura Launcher over Wi-Fi (no laptop needed).",
            "|Windows, Linux & macOS Installer Reliability Overhaul: adds a 120-second ADB RSA authorization wait without kill-server loops, 8-second post-RSA shell stall retry (eliminating 60-second hangs), macOS Bash 3.2 compatibility, Linux udev no-permissions guidance, and zero-JDK certificate pre-checks."},
        {"5.6.28", "",
            "|Full Official Acura OEM Paint Names & Factory Codes: Welcome Car Studio now shows the full official Acura paint name right on every swatch (Majestic Black Pearl, Performance Red Pearl, Apex Blue Pearl, Platinum White Pearl, Liquid Carbon Metallic, Tiger Eye Pearl, plus 6 extended OEM colors) along with verified factory OEM paint codes (NH-893P, R-568P, B-621P, NH-883P, NH-885M, YR-651P, etc.) and clear Coming Soon guidance for community-requested on-demand colors. Phone-only update (vehicle stays on mirror53)."},
        {"5.6.27", "53",
            "53|Built-in Wireless AA Anti-Freeze Hardening: eliminates the main causes of 5\u201315s built-in Wireless AA pauses by holding WIFI_MODE_FULL_HIGH_PERF WifiLock while Wireless AA runs (preventing Android 5.1 Wi-Fi radio sleep), pausing background wifi_scan_always_enabled alongside 5-minute scan intervals (restored cleanly on stop/boot), prioritizing AA TCP traffic with IPTOS_LOWDELAY + 256 KB send buffer, enabling Low (32-frame) Audio Stutter Buffer by default, and requesting an instant fresh keyframe if a >=2.5s RF stall occurs."},
        {"5.6.26", "",
            "|Real 3D Welcome Car Studio & Automotive Vector Icons: replaces synthetic car drawings and raw Unicode tab glyphs with live real-3D H.264 playback of the bundled Acura Blender clips (instant studio poster + LIVE 3D play/pause) and crisp custom automotive vector icons (Drive tachometer, Cockpit car, 2x2 Apps grid, Settings gear).",
            "|Tiger Eye Pearl (YR-651P) & 12-Color OEM Architecture: adds signature Tiger Eye Pearl 3D welcome animations for both Acura RDX and TLX Type S offline inside the app (6 core OEM colors, 3x2 swatch grid), plus on-demand GitHub download support (~2.5 MB per paint) for 6 extended OEM colors (Modern Steel, Lunar Silver, Gunmetal, Fathom Blue, Canyon Bronze, White Diamond) without bloating the APK. Phone-only update (streams automatically over Wi-Fi to mirror21+ vehicles)."},
        {"5.6.25", "52",
            "52|Startup USB Permission Reliability Fix: fixes the recurring 'Open Hackura when this USB device is connected?' dialog (UsbConfirmActivity) with a boot-time scan, two-phase verified Use-by-Default checkbox commit (so Android 5.1.1 persists defaults across ignitions), temporary overlay yield & Welcome deferral if manual confirmation is needed, no duplicate requestPermission overlap, and automatic accessibility re-bind after Wi-Fi OTA updates.",
            "|Precision 4-Tab Phone App Redesign: clean thumb-zone navigation (Drive / Cockpit / Apps / Settings), Progressive Welcome Car Studio (pick Acura RDX or TLX Type S first, then ONLY that model\u2019s OEM paint swatches with live studio preview), Contextual Update Hierarchy (always prioritizes Phone App before Vehicle OTA when both exist and collapses calmly when current), non-clipping category tabs, and progressive disclosure for Audio Sync, Network, and Advanced tools."},
        {"5.6.24", "49",
            "49|OEM IDS Individual Settings & Dynamic Mode Smoothness: holding the physical Acura IDS button now temporarily yields Hackura so Acura's native Individual Settings screen (engine, steering, suspension) opens cleanly on top without interrupting Android Auto, audio, Standby, or Split Screen, and automatically restores your session when closed; debounces accessibility IPC and pauses 1Hz clock redraws during Dynamic Mode animations to reduce stutter.",
            "49|Wireless AA Layout & Profiles Freeze Fix: eliminates hidden 1920x720 Android Auto TextureView GPU overdraw behind fullscreen Launcher/Menu/Tips, removes remaining SGX544 PathCache rounded-rect spotlight allocations, defers What's New guided-tip mount, and hoists preview font allocations out of onDraw."},
        {"5.6.23", "",
            "|Instant Release Push Notifications (Optional FCM): get notified immediately when official Hackura releases publish via Google Firebase Cloud Messaging (free Spark plan, OIDC zero-key GitHub Actions). Toggle ON/OFF anytime under Settings \u2192 Updates & Notifications; existing 2-hour OTA polling remains active as a fallback with strict deduplication so you never get duplicate alerts. Phone-only update (vehicle stays on mirror48)."},
        {"5.6.22", "48",
            "48|Independent Ignition-Based Cinematic Welcome: plays once per genuine vehicle ignition cycle across wired AA, built-in Wireless AA, dongles, Bluetooth-only, or no phone connected; Android Auto initializes silently in the background without interrupting playback and transitions smoothly to your configured startup screen (Precision Launcher or Android Auto); preserves manual skip and reverse camera / OEM safety priority.",
            "48|Vehicle-Neutral First-Time Welcome: first-time installations play a premium vehicle-neutral Hackura Precision cinematic intro until you choose your Acura model & OEM color in Phone Settings \u2192 Welcome Car, which then automatically replaces and caches your personalized 3D animation locally for future startups."},
        {"5.6.21", "47",
            "47|Native Sport Performance Timers & Full Tour Freeze Fix: adds real GPS 0\u201330, 0\u201360/0\u2013100, 1/8 mi, 1/4 mi + trap speed, 60\u20130 braking distance, and directional Peak G Hold (Lat/Accel/Brake) inside Sport View; adds selectable Volume HUD styles (Precision Pill / Compact Slim / Bottom Bar) and a theme-synced Now Playing progress bar; fixes Full Tour freeze while Wireless AA is connected (SGX544-safe 4-rect scrim + focus-safe dismiss); auto-cleans installed staged OTA APKs.",
            "|OTA Reliability & Linux/macOS Installer Parity: fixes stuck otaBusy lock on mid-transfer disconnect with a 30s watchdog & temp APK cleanup, adds GitHub Releases ETag / 304 caching to prevent rate limits, and upgrades install-hackura-launcher.sh with Universal Zero-OEM fast path and interactive phone recovery."},
        {"5.6.20", "46",
            "46|Automatic Wireless AA Pause for Vehicle Updates: tapping Install in Cockpit Menu \u2192 System \u2192 Updates now automatically toggles Hackura Wireless AA OFF, tears down overlays cleanly before Android's PackageInstaller opens, and automatically restores Wireless AA once the update completes (plus a 1-tap Pause Wireless AA control in Updates so the car reconnects to your hotspot)."},
        {"5.6.19", "45",
            "|Phone Self-Update UX & Faster Update Alerts: live download percentage progress, clear \"Preparing Android installer \u2014 please wait 3\u20135 seconds (do not tap again)\" status with locked button state to prevent duplicate taps, plus high-priority update notifications checked every 2 hours in the background and automatically when connecting to the car.",
            "45|Cleaned up in-app Now Playing MID labels across Cockpit Menu, What's New, and guided tips."},
        {"5.6.18", "44",
            "44|Now Playing MID Clean Song/Artist Alternation: replaces choppy character-stepping on Acura's static top MID line with crisp OEM-style 3.5-second Song Title \u2194 Artist alternation (clean word-boundary trimming, zero jitter)."},
        {"5.6.17", "43",
            "43|Now Playing MID v2 Layout & Scrolling Top Marquee: scrolls long Song - Artist names smoothly across Acura's native top MID line (never cut off), removes duplicate track text inside the 120x120 canvas, expands Media Only artwork to 98x98, and upgrades Media + Speed to large 72x72 artwork above a giant full-width Digital Speed readout."},
        {"5.6.16", "42",
            "42|Now Playing MID: selectable 120x120 Acura speedometer MID mode under Cockpit Menu \u2192 Cluster & Sport with Media Only, Media + Speed, and Media + Road Info (verified OEM speed limit) layouts, album artwork, song title, artist, playback progress, theme & IDS Drive Mode sync, automatic navigation priority, clean fallbacks, and per-driver persistence.",
            "42|Car Browser Artwork Sync: extracts live artwork thumbnails from Spotify, YouTube, YT Music, and Plex web sessions for both Precision Launcher and the Acura 120x120 Now Playing MID."},
        {"5.6.15", "41",
            "41|Theme-Synced Precision Volume HUD & Unified Cockpit Flow: redesigned the Volume HUD into a sharper obsidian dark-glass pill with vector speaker waves, precision bar ticks, and live theme-synced gradient fill & border that automatically match your active theme and IDS Drive Mode; unified theme accents across toasts, Day/Night popup, AA cursor dot, floating AA pill, and Split Screen seam; plus emulator-verified fixes for cold-tap YouTube touches, Android 5.1.1 What's New card heights, 1-card Quick Switcher header, and crisp monochrome icons.",
            "|Android 15/16 & Samsung Galaxy S26 Ultra Self-Update Hardening: launches update confirmation directly from the foreground Activity, checks install ownership before requesting silent install, extends download timeout to 45s, and displays exact error details including Samsung Auto Blocker guidance."},
        {"5.6.14", "40",
            "40|1-Tap YouTube Touchpad Stabilization & Smarter Defaults: added Steady Cursor (150ms aim freeze + drag deadzone) to YouTube / Car Browser taps plus 20px WebView click-slop protection so Play/Pause clicks land on the first tap; enabled OEM Digital Speed MID gauge by default; tapping Android Auto in standalone launcher auto-starts connected USB phones/SmartBox; added clear live-USB feedback when tapping Set as Main."},
        {"5.6.13", "",
            "|Precision OLED Phone Redesign: completely replaced legacy gray Android AlertDialogs, CheckBoxes, RadioButtons, and flat shadows with obsidian dark-glass modals, animated toggle switches, ripple pill buttons, OEM paint-swatch Welcome Car picker, and focus-reactive inputs — phone-only update (vehicle stays on mirror39)."},
        {"5.6.12", "39",
            "39|Quick Actions & Side-Panel Hotfix: fixed Quick Actions Layout Preset crash with automatic self-healing recovery on launch, stopped Acura's OEM 30% sidebar from opening over Hackura while pressing the Side-Panel button (preserving 3-button Diagnostics & Acura Home), made instant hold-to-open Quick Switcher (~0.65s Hybrid mode) default, and hardened Android Auto + Wi-Fi OTA against launcher UI errors."},
        {"5.6.11", "",
            "21|5-Color True-3D Welcome Lineup (10 Packs Total): adds Apex Blue Pearl, Platinum White Pearl, and Liquid Carbon Metallic for both Acura RDX (with Type S sport rims & red Brembo calipers) and Acura TLX Type S — phone-only update, streams automatically over Wi-Fi with no vehicle reinstall needed."},
        {"5.6.10", "38",
            "38|Quick Actions Drawer: customizable 1-tap shortcuts in the cockpit header for Connectivity/Reconnect, Layout Presets, Quick Switcher, Brightness (100/80/60%), Smart Resume, Driver Profile, and Vehicle Updates.",
            "38|Cockpit Layout Presets: 1-tap Minimal (4 large panels), Standard (6 adaptive panels), Full (4x2 all apps), and automatic Custom detection integrated with per-driver profiles.",
            "38|Smart Resume: safely restores your last compatible Car App, Split Screen, or Android Auto session when Standby reconnects without reloading already-active apps."},
        {"5.6.9", "37",
            "37|Interactive Feature Tour (Coach Marks): guided spotlight tips for recent cockpit and phone features with both Skip Category and Skip All controls, plus per-category replay in Cockpit Menu \u2192 System and Phone Updates.",
            "21|True-3D Cinematic Welcome Packs: real 3D studio renders of Acura RDX (with Type S sport rims & Brembo calipers) and TLX Type S in Performance Red Pearl and Majestic Black Pearl, with Sport+ camera orbits, optical Jewel Eye/Chicane bloom, and motion blur."},
        {"5.6.8", "36",
            "36|Quick Switcher (Alt+Tab): switch between Android Auto, Precision Launcher, Split Screen, and warm apps from one horizontal overlay with Direct Cycle, Quick Switcher, and Hybrid (~0.7s hold) side-panel modes (Cockpit Menu \u2192 Controls \u2192 Side Panel Button).",
            "36|Adaptive App Panel Layout: hide unused apps with ON/OFF toggles and dynamically resize remaining panels across 0\u20136+ apps with live preview (Cockpit Menu \u2192 Home & Layout \u2192 App Panels).",
            "36|Multi-Driver Profiles: up to 3 drivers share one Acura with automatic per-phone recognition, isolated themes/wallpapers/layouts/apps, and manual profile switching (Cockpit Menu \u2192 Home & Layout \u2192 Driver).",
            "|Smart Connectivity & Connection Doctor: automatic Wi-Fi/Hotspot vehicle discovery on stale IP, live Bluetooth/Hotspot/VPN/port 5299/battery diagnostics, daily background update notifications, and redesigned What\u2019s New discovery cards."},
        {"5.6.7", "",
            "|Windows 1-Click Installer (`install-hackura-launcher.cmd`): double-click guided install with automatic process-scoped ExecutionPolicy, PS 5.1/7+ ADB daemon stderr safety, automatic phone connection recovery (Retry / Skip / Cancel without reinstalling the car), and diagnostic logs.",
            "|Confirmed Acura RDX Canada firmware (`incremental 168`) compatibility profile on the single official OTA channel, plus updated Acura factory OTA prevention & connectivity documentation. Vehicle stays on mirror35."},
        {"5.6.6", "35",
            "35|Universal Zero-OEM Vehicle APK & 1-Tap GitHub Phone-to-Car OTA: download official vehicle updates straight from GitHub inside Hackura Launcher and stream them to your Acura over Wi-Fi \u2014 zero PC needed ever again after one-time setup.",
            "35|10-Second Initial Laptop Install: new installs use the prebuilt Zero-OEM universal APK directly (no JDK 17 or Android SDK download required), with a guided optional migration for existing per-owner builds."},
        {"5.6.5", "33",
            "33|Phone Wi-Fi Vehicle Updates (OTA): transfer signed vehicle APKs directly from Hackura Launcher over Wi-Fi and install on the car in Cockpit Menu \u2192 System \u2192 Updates with zero laptop needed.",
            "33|Fullscreen 6-Category Cockpit Menu & Precision Hackura Settings: redesigned 1920\u00D7720 dark-glass UI with larger driver-legible text, right-edge touchpad scrolling, 2-tab Developer view, and 2-tap Clean Uninstall (Dealer Mode).",
            "33|Native Sport Cockpit & 120\u00D7120 Sport MID: real Acura OEM G-Force meter, IDS Drive Mode theme sync, automatic Day/Night, fullscreen Sport View, and sharp 1:1 cluster gauges (G+Speed, G-Radar, IDS Bar).",
            "33|Major stability overhaul: opens Precision Launcher standalone with no phone connected, fixes SmartBox USB-only + Wireless phone switching, and resolves 13 legacy bugs across Wireless AA, audio, decoder, and Nav MID."},
        {"5.6.4", "32",
            "32|Persistent Owner Signing Key & Seamless Non-Consecutive Updates: the Windows, Linux, and macOS installers now store your signing key outside each release ZIP, auto-migrate unambiguous legacy keys, verify SHA-256 certificates before installing, and preserve all car settings, profiles, and phone pairings across version jumps (e.g. mirror26 \u2192 mirror32)."},
        {"5.6.3", "31",
            "31|Nav MID Arrow + Speed: Google Maps / Waze turn arrows inside the Acura speedometer MID now match your active Hackura theme color (e.g. Racing Red) and show live digital speed underneath by default, alongside street name and turn distance (switchable between Arrow + Speed and Arrow only in Cockpit Menu \u2192 Clock)."},
        {"5.6.2", "30",
            "30|Fixed missing Google Maps / Waze turn-by-turn arrows in the Acura speedometer MID when Cluster MID gauges are enabled: renders crisp 120x120 vector turn arrows (straight, left/right, slight/sharp, ramps, fork, merge, U-turn, roundabouts, and destination) with seamless handoff back to live gauges when guidance ends."},
        {"5.6.1", "29",
            "29|Fixed Cluster MID startup race condition when Cluster MID is already enabled on boot, added self-healing focus/registration recovery, and added Auto-rotating MID top line (cycles Time, Max Speed, Altitude, and Drive Time every 6 seconds)."},
        {"5.6", "28",
            "28|OEM Speedometer MID Gauges: turn the Acura Navigation MID into a live full-color Digital Speedometer, Sport Arc (Type S), 0-60 Timer, or Speed + Clock (Cockpit Menu \u2192 Clock; auto-yields to Google Maps / Waze).",
            "28|Configurable MID top line (Compass + Time, Max Speed, Altitude, Drive Time, or Compass), MPH / KM/H toggle, optional GPS Trip odometer, and optional Speed idle widget in the Launcher.",
            "|Updated Windows PowerShell installation & ExecutionPolicy troubleshooting documentation and added the OBD-II Bluetooth / ECU telemetry roadmap."},
        {"5.5", "27",
            "27|Adjustable Launcher Text size: choose Standard, Large, or Extra Large in Cockpit Menu \u2192 Appearance for easier reading from the driver\u2019s seat.",
            "|Updated connection guide for Wired USB Android Auto + Phone Hotspot (no dongle and no Wi-Fi Sharing required)."},
        {"5.4", "26",
            "26|Trackpad pointer mode: optional relative laptop-style cursor that stays where you leave it (Direct remains the default; switch in Cockpit Menu \u2192 Touchpad).",
            "26|Side-edge touchpad scroll overhauled: deadzone, continuous proportional accumulation, velocity scaling, and smoother scrolling across Android Auto and Car Apps.",
            "26|Android Auto 18.3+ (Cielo edge-to-edge) and Light Mode auto-detection in split-screen mode without stray taps.",
            "26|Cluster & HUD Now Playing: active media from Car Apps (YouTube, Spotify, Plex, Netflix, etc.) shows on the Launcher card and forwards to the Acura speedometer MID / HUD.",
            "26|Stability fixes: cleaner Trackpad clicks and drags in Android Auto, no scroll-strip jump on right-pane re-grab, better WebView wheel targeting, and muted preview filtering."},
        {"5.3", "25",
            "25|Split screen: your video takes one of Android Auto's two cards (Large or Small), stays visible at all times, and the touchpad reaches both sides. Turn it on with Map in the video toolbar or Cockpit Menu \u2192 Video & Audio.",
            "25|Opening a car app always starts full screen. The side-panel button cycles Android Auto, your open app, split screen, and the launcher.",
            "25|Split screen automatically switches Android Auto to its two-card dashboard when needed, and removes the floating Map button over full-screen videos.",
            "25|Welcome animation waits up to 8 seconds on slow starts, plays on every trip after a 5-minute pause, and re-downloads damaged clips automatically.",
            "25|Vehicle What's new now comes in pages with every version and feature, and About tells you when a newer vehicle update is available.",
            "25|Removed two-finger touchpad gestures (the RDX pad reports one touch at a time)."},
        {"5.2", "",
            "21|New welcome animations: Acura RDX with Type S look and Acura TLX Type S. Pick your car in Settings; the phone sends it and it shows on the next start.",
            "21|The Hackura logo in the welcome animation is sharp white on black, without glow.",
            "|This list now keeps every version and starts with everything the app can do.",
            "|If your vehicle runs an older version, the app tells you and lists what you are missing.",
            "|Screen Mirror: the phone notices within seconds when the car turns off, instead of staying connected.",
            "|Connecting by itself is more reliable while the phone is locked or the app is closed."},
        {"4.7", "22",
            "|Connects by itself when you start the car, also with wireless Android Auto adapters.",
            "|Comes back on its own after the car is turned off and on.",
            "|Audio sync starts at 180 ms, so picture and sound match from the first video.",
            "22|Side-panel button: goes through Android Auto, the launcher and the video you left open.",
            "22|Message alerts sound cleaner while a video or music plays.",
            "|This list, after every update."},
        {"4.6", "", "|The app has its own icon."},
        {"4.5", "21",
            "|Updates from this app, without a laptop.",
            "21|Welcome animation in the car, with your name.",
            "21|Steering-wheel buttons control the video on the car screen.",
            "|Audio sync: the picture waits for the car's sound.",
            "|Audio keeps playing when you leave a car app.",
            "21|Sport look, larger music card, panel on the left or right, and black and white or color icons.",
            "21|Your own wallpaper stays after the car is turned off and on."},
        {"4.0", "16",
            "|First Precision Launcher: car apps on the vehicle screen, themes, seven clocks, entrance animations and wallpapers from the phone."},
    };

    /** needs, title, explanation. Written for someone who installs the app for the first time. */
    private static final String[][] FEATURES = {
        {"", "Car apps", "YouTube, YouTube Music, Netflix, Spotify, Plex, a browser and the sites you add, on the vehicle screen. Up to four stay open, so you can switch between them."},
        {"", "Sign in on the phone", "Use App Accounts here instead of typing passwords in the car."},
        {"", "Audio sync", "Car sound arrives a little late over Bluetooth or Android Auto, so lips and voice may not match. The picture waits for it. It starts at 180 ms; change it on the main screen while a video plays."},
        {"", "Background audio", "The sound goes on when you leave a car app for Android Auto or the launcher. You can turn it off in this app."},
        {"", "Connects by itself", "Link your car's Bluetooth once and turn on auto-connect. The app connects when you start the car."},
        {"22", "Side-panel button", "Goes through Android Auto, the app you left open, split screen (mirror25) and the launcher."},
        {"25", "Split screen", "Your video and Android Auto side by side (Coolwalk, AA 18.3 Cielo, Dark & Light Mode), with touchpad control on both sides."},
        {"26", "Trackpad pointer mode", "Optional relative laptop-style cursor (Direct by default, switch anytime in Cockpit Menu \u2192 Touchpad) plus smoother side-edge scrolling."},
        {"26", "Cluster & HUD Now Playing", "What is playing in your Car Apps (YouTube, Spotify, Plex, etc.) shows on the Launcher card and the Acura speedometer MID / HUD."},
        {"27", "Adjustable Launcher Text size", "Choose Standard, Large, or Extra Large in Cockpit Menu \u2192 Appearance so app cards, Now Playing, and menus are easy to read from the driver\u2019s seat."},
        {"28", "OEM Speedometer MID Gauges", "Live Digital Speedometer, Sport Arc, 0-60 Timer, or Speed + Clock inside the Acura Navigation MID, with Auto-rotating top line and automatic Google Maps / Waze yield."},
        {"21", "Steering-wheel buttons", "Next, previous and pause control the video on the car screen."},
        {"21", "Voice search", "The talk button searches inside the open app, YouTube for example. The phone's microphone listens."},
        {"21", "Welcome animation", "Your car and your name when you start it: 3 seconds, 5 seconds or off. Acura RDX or Acura TLX, both in Type S style. Pick yours in Settings."},
        {"", "Themes and wallpaper", "Choose the color of the launcher here and send your own photo as wallpaper."},
        {"16", "Cockpit Menu", "In the car: clock design, panel side, icon style, app order, touchpad and audio."},
        {"", "Screen Mirror", "Shows the whole phone screen in the car, for apps that only exist on the phone."},
        {"38", "Quick Actions & Layout Presets", "Customizable 1-tap cockpit shortcuts drawer + Minimal / Standard / Full / Custom presets integrated with Multi-Driver profiles."},
        {"38", "Smart Resume", "Restores your last compatible Car App, Split Screen, or Android Auto session automatically after Standby reconnects."},
        {"37", "Interactive Feature Tour", "Category-aware spotlight tips on both vehicle and phone with Skip Category, Skip All, and per-category replay."},
        {"36", "Quick Switcher (Alt+Tab)", "Switch between Android Auto, Precision Launcher, Split Screen, and up to 4 Warm Standby apps from one overlay (Cockpit Menu \u2192 Controls \u2192 Side Panel Button)."},
        {"36", "Adaptive App Layout", "Hide unused apps and dynamically resize remaining panels (1\u20136+ apps) with live preview in Cockpit Menu \u2192 Home & Layout \u2192 App Panels."},
        {"36", "Multi-Driver Profiles", "Up to 3 drivers share one Acura with automatic per-phone profile loading, separate themes/wallpapers/layouts, and private Car Browser logins."},
        {"35", "1-Tap GitHub Vehicle OTA", "Download official Universal Zero-OEM vehicle updates directly from GitHub in this app and install on your Acura over Wi-Fi \u2014 never need a laptop again."},
        {"33", "Phone Wi-Fi Vehicle Updates", "Send signed vehicle updates from this app over Wi-Fi and install from Cockpit Menu \u2192 System \u2192 Updates \u2014 no laptop needed after initial setup."},
        {"33", "Native Sport Cockpit & G-Meter", "Live OEM G-Force radar, IDS Drive Mode theme sync, automatic Day/Night, fullscreen Sport View, and sharp 120\u00D7120 Sport MID gauges."},
        {"", "Updates", "This app updates itself from GitHub and can push signed vehicle updates to your Acura over Wi-Fi."},
    };

    private WhatsNew() { }

    private static int needs(String mark) { return mark.isEmpty() ? 0 : Integer.parseInt(mark); }

    /** Something for a vehicle version that is not published yet only shows if this car already has it. */
    private static boolean show(int needs, int car) { return needs <= LATEST_VEHICLE || needs <= car; }

    /** Notes for every version after "seen", up to "installed". Empty if there is nothing to tell. */
    static String since(String seen, String installed, int car) {
        StringBuilder out = new StringBuilder();
        for (String[] version : NOTES) {
            if (!AppUpdater.newer(version[0], seen) || AppUpdater.newer(version[0], installed)) continue;
            StringBuilder lines = new StringBuilder();
            for (int i = 2; i < version.length; i++) {
                int bar = version[i].indexOf('|'), needs = needs(version[i].substring(0, bar));
                if (!show(needs, car)) continue;
                lines.append("\n\u2022  ").append(version[i].substring(bar + 1));
                if (needs > 0 && car > 0 && car < needs) lines.append(" (needs vehicle mirror").append(needs).append(')');
            }
            if (lines.length() == 0) continue;
            if (out.length() > 0) out.append("\n\n");
            out.append("Version ").append(version[0]).append("  \u00B7  ")
                .append(version[1].isEmpty() ? "phone app only" : "phone app and vehicle mirror" + version[1]).append(lines);
        }
        return out.toString();
    }

    /** Everything the app does, for a first install and for the Updates card. */
    static String features(int car) {
        StringBuilder out = new StringBuilder("WHAT YOU CAN DO");
        for (String[] f : FEATURES) {
            int needs = needs(f[0]);
            if (!show(needs, car)) continue;
            out.append("\n\n").append(f[1]);
            if (needs > 0 && car > 0 && car < needs) out.append(" (needs vehicle mirror").append(needs).append(')');
            out.append("\n").append(f[2]);
        }
        return out.toString();
    }

    static String everything(String installed, int car) {
        return features(car) + "\n\n\nALL VERSIONS\n\n" + since("0", installed, car);
    }

    /** True when the connected vehicle runs an older version than the newest published one. */
    static boolean vehicleBehind(int car, int latest) { return car > 0 && car < latest; }

    /** What to do and what does not work until the vehicle is updated. */
    static String vehicleNotice(int car, int latest) {
        StringBuilder missing = new StringBuilder();
        for (String[] f : FEATURES) {
            int needs = needs(f[0]);
            if (needs > car && needs <= Math.min(latest, LATEST_VEHICLE)) missing.append("\n\u2022  ").append(f[1]);
        }
        for (String[] version : NOTES) for (int i = 2; i < version.length; i++) {
            int bar = version[i].indexOf('|'), needs = needs(version[i].substring(0, bar));
            boolean listed = false; // as a feature, above
            for (String[] f : FEATURES) listed |= needs(f[0]) > car && version[i].startsWith(f[1], bar + 1);
            if (!listed && needs > car && needs <= Math.min(latest, LATEST_VEHICLE)) missing.append("\n\u2022  ").append(version[i].substring(bar + 1));
        }
        String text = "Your vehicle has mirror" + car + ". mirror" + latest + " is available.\n\n"
            + "Update it when you can, with the car parked and a computer: download the project from GitHub and run the installer. Your settings are kept. "
            + "Everything else in this app keeps working.";
        return missing.length() == 0 ? text : text + "\n\nUntil then you will not have:" + missing;
    }
}
