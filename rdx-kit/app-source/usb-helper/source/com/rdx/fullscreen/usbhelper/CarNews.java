package com.rdx.fullscreen.usbhelper;

import java.util.ArrayList;
import java.util.List;

/**
 * User-focused What's New feature discovery cards synchronized with shared/release-notes.json
 * (schemaVersion = 1) and phone-app WhatsNew.java, plus separate full technical changelog pages.
 */
final class CarNews {
    static final int SCHEMA_VERSION = 1;
    static final int LATEST_VEHICLE_PUBLISHED = 35;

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
            "quick_switcher",
            "Quick Switcher",
            "Switch between Android Auto, Precision Launcher, Split Screen, and warm apps from one Alt+Tab overlay.",
            "In Hybrid mode, press the side-panel button to cycle or hold (~0.7s) to open the switcher. Press again to advance or Back to close.",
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
        new Highlight(
            "trackpad_scroll",
            "Trackpad Mode & Side-Edge Scroll",
            "Use an optional laptop-style relative cursor and smooth right-edge scrolling across Android Auto and Car Apps.",
            "Slide anywhere on the touchpad to move the cursor and press to click, or keep Direct 1:1 mode as default.",
            "Cockpit Menu -> Controls -> Pointer Mode",
            "touchpad", "vehicle", 26, "5.4", true),
        new Highlight(
            "split_screen",
            "Split Screen (AA + Car App)",
            "Keep your streaming app visible beside Android Auto maps with full touchpad control on both sides.",
            "Tap Map in the video bar or press the side-panel button while a Car App is open to switch between Fullscreen and Split.",
            "Cockpit Menu -> Apps & Media -> Split Screen Size",
            "split", "both", 25, "5.3", false),
    };

    static final MinorFix[] MINOR_FIXES = {
        new MinorFix(36, "both", "Redesigned What's New discovery cards (parked-only auto-show on the car) with full technical changelog kept separate."),
        new MinorFix(0, "phone", "Updates card accurately reports when both phone and vehicle are up to date, and moves manual APK sideload under Settings -> Developer / Tester."),
        new MinorFix(35, "both", "Windows 1-click installer (install-hackura-launcher.cmd), live interactive install prompts, and verified Canadian RDX firmware 168 support."),
        new MinorFix(35, "vehicle", "Auto-release overlay before PackageInstaller so Android's Install button responds on the first touchpad tap while parked."),
    };

    /** Full technical changelog kept accessible separately from the Highlights view. */
    static final String[][] PAGES = {
        {"Technical Changelog",
            "mirror36 (next): Quick Switcher Alt+Tab overlay (Direct Cycle / Quick Switcher / Hybrid hold on side-panel button), Adaptive App Panel Layout (0-6+ apps + live preview), and redesigned What's New.",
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
