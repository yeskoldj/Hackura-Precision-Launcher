package com.ysk.hackuracast;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure Java UX policy helpers for the redesigned Precision Launcher Android companion app:
 * 1) Contextual Update Hierarchy (prioritizing Phone App before Vehicle Wi-Fi OTA when both are available,
 *    and collapsing cleanly when both are up to date).
 * 2) Progressive Welcome Car model/color mapping (Model -> ONLY that model's OEM paint swatches -> Animation),
 *    100% compatible with existing WelcomeCars pack IDs and saved AppCatalog preferences.
 */
final class PhoneUiPolicy {

    // --- Contextual Update Hierarchy ---
    static final int UPDATE_UP_TO_DATE   = 0;
    static final int UPDATE_PHONE_ONLY   = 1;
    static final int UPDATE_VEHICLE_ONLY = 2;
    static final int UPDATE_BOTH         = 3;

    static final class UpdatePlan {
        final int mode;
        final String badge;
        final String headline;
        final String detail;
        final String primaryAction;
        final String secondaryNote;
        final boolean phonePrimary;
        final boolean vehiclePrimary;
        final boolean showVehicleOtaBtn;
        final boolean compact;

        UpdatePlan(int mode, String badge, String headline, String detail,
                   String primaryAction, String secondaryNote,
                   boolean phonePrimary, boolean vehiclePrimary,
                   boolean showVehicleOtaBtn, boolean compact) {
            this.mode = mode;
            this.badge = badge;
            this.headline = headline;
            this.detail = detail;
            this.primaryAction = primaryAction;
            this.secondaryNote = secondaryNote;
            this.phonePrimary = phonePrimary;
            this.vehiclePrimary = vehiclePrimary;
            this.showVehicleOtaBtn = showVehicleOtaBtn;
            this.compact = compact;
        }
    }

    /**
     * Evaluates phone + vehicle versions into a single unambiguous update priority plan:
     * - Both available: Phone update is ALWAYS Step 1 Primary CTA; Vehicle OTA is Step 2 secondary/guided.
     * - Phone only: Phone update is Primary CTA.
     * - Vehicle only: Wi-Fi Vehicle OTA is Primary CTA (with parked + power-cycle guidance).
     * - Both current: Compact calm single-row status with zero competing buttons.
     */
    static UpdatePlan evaluateUpdates(String installedPhone, String availablePhone,
                                      int installedCar, int availableCar,
                                      boolean hasGithubVehicleApk) {
        boolean phoneUpd = availablePhone != null && !availablePhone.trim().isEmpty();
        boolean vehUpd = availableCar > 0 && installedCar > 0 && availableCar > installedCar;
        String carStr = installedCar > 0 ? ("mirror" + installedCar) : "not connected yet";

        if (phoneUpd && vehUpd) {
            return new UpdatePlan(
                UPDATE_BOTH,
                "2 UPDATES \u00B7 STEP 1 OF 2",
                "Update Phone App first (v" + availablePhone + ")",
                "Phone v" + installedPhone + " \u2192 v" + availablePhone + "  \u00B7  Vehicle mirror" + installedCar + " \u2192 mirror" + availableCar,
                "Step 1: Update Phone to v" + availablePhone,
                "Step 2 after phone restarts: connect Standby over Wi-Fi and send Vehicle mirror" + availableCar + " (parked, power cycle car after install).",
                true, false, hasGithubVehicleApk, false);
        }
        if (phoneUpd) {
            return new UpdatePlan(
                UPDATE_PHONE_ONLY,
                "PHONE UPDATE READY",
                "Hackura Launcher v" + availablePhone + " is ready",
                "Installed: v" + installedPhone + "  \u00B7  Vehicle: " + carStr,
                "Update Phone to v" + availablePhone,
                "Downloads from GitHub and opens Android\u2019s installer (wait 3\u20135s after download).",
                true, false, false, false);
        }
        if (vehUpd) {
            String note = installedCar < 35
                ? "Legacy pre-mirror35 build requires one final laptop USB install to enable 1-tap Wi-Fi OTA."
                : "Connect Hands-Free Standby over Wi-Fi while parked. Power-cycle your Acura after install completes.";
            return new UpdatePlan(
                UPDATE_VEHICLE_ONLY,
                "VEHICLE WI-FI OTA",
                "Vehicle update mirror" + availableCar + " is ready",
                "Phone v" + installedPhone + " is up to date  \u00B7  Car on mirror" + installedCar,
                "Download & Update Vehicle to mirror" + availableCar,
                note,
                false, true, hasGithubVehicleApk, false);
        }
        return new UpdatePlan(
            UPDATE_UP_TO_DATE,
            "UP TO DATE",
            "Everything is up to date",
            "Phone v" + installedPhone + "  \u00B7  Vehicle " + carStr,
            "Check",
            "",
            false, false, false, true);
    }

    // --- Progressive Welcome Car Selection ---
    static final String MODEL_NEUTRAL = "neutral";
    static final String MODEL_RDX     = "rdx";
    static final String MODEL_TLX     = "tlx";

    static final class PaintOption {
        final String code;      // "black", "red", "blue", "white", "gray", "tiger", "steel", "silver", "gunmetal", "fathom", "bronze", "diamond"
        final String label;     // Full OEM paint name formatted cleanly for 2-line swatch display
        final String fullName;  // Full OEM Acura paint name
        final String oemCode;   // Verified Acura factory paint code (e.g., NH-893P, YR-651P)
        final int fillColor;
        final int glowColor;
        final String packId;
        final boolean onDemand; // false = bundled offline inside APK; true = 2.5 MB on-demand download from GitHub

        PaintOption(String code, String label, String fullName, String oemCode, int fillColor, int glowColor, String packId, boolean onDemand) {
            this.code = code;
            this.label = label;
            this.fullName = fullName;
            this.oemCode = oemCode;
            this.fillColor = fillColor;
            this.glowColor = glowColor;
            this.packId = packId;
            this.onDemand = onDemand;
        }
    }

    static String modelForCarId(String carId) {
        if (carId == null || carId.trim().isEmpty()) return MODEL_NEUTRAL;
        String s = carId.trim().toLowerCase(java.util.Locale.US);
        if (s.startsWith("tlx")) return MODEL_TLX;
        if (s.startsWith("rdx")) return MODEL_RDX;
        return MODEL_NEUTRAL;
    }

    static String colorCodeForCarId(String carId) {
        if (carId == null || carId.trim().isEmpty()) return "black";
        String s = carId.trim().toLowerCase(java.util.Locale.US);
        if (s.endsWith("-red")) return "red";
        if (s.endsWith("-blue")) return "blue";
        if (s.endsWith("-white")) return "white";
        if (s.endsWith("-gray") || s.endsWith("-carbon")) return "gray";
        if (s.endsWith("-tiger")) return "tiger";
        if (s.endsWith("-steel")) return "steel";
        if (s.endsWith("-silver")) return "silver";
        if (s.endsWith("-gunmetal")) return "gunmetal";
        if (s.endsWith("-fathom")) return "fathom";
        if (s.endsWith("-bronze")) return "bronze";
        if (s.endsWith("-diamond")) return "diamond";
        return "black";
    }

    static String carIdFor(String model, String colorCode) {
        if (MODEL_NEUTRAL.equals(model) || model == null) return WelcomeCars.NEUTRAL_ID;
        String prefix = MODEL_TLX.equals(model) ? "tlxs" : "rdxs";
        if (colorCode == null || "black".equals(colorCode) || colorCode.isEmpty()) return prefix;
        if ("red".equals(colorCode) || "blue".equals(colorCode) || "white".equals(colorCode)
                || "gray".equals(colorCode) || "tiger".equals(colorCode)
                || "steel".equals(colorCode) || "silver".equals(colorCode) || "gunmetal".equals(colorCode)
                || "fathom".equals(colorCode) || "bronze".equals(colorCode) || "diamond".equals(colorCode)) {
            return prefix + "-" + colorCode;
        }
        return prefix;
    }

    static String modelDisplayName(String model) {
        if (MODEL_RDX.equals(model)) return "Acura RDX";
        if (MODEL_TLX.equals(model)) return "Acura TLX Type S";
        return "Hackura Precision";
    }

    static String modelYearBadge(String model) {
        if (MODEL_RDX.equals(model)) return "2019\u20132021";
        if (MODEL_TLX.equals(model)) return "2021\u20132023";
        return "Vehicle-Neutral";
    }

    /** Returns the 6 core offline OEM paints bundled inside the APK for the chosen model. */
    static List<PaintOption> coreColorsForModel(String model) {
        List<PaintOption> out = new ArrayList<PaintOption>();
        if (!MODEL_RDX.equals(model) && !MODEL_TLX.equals(model)) return out;
        String p = MODEL_TLX.equals(model) ? "tlxs" : "rdxs";
        out.add(new PaintOption("black", "Majestic Black\nPearl",   "Majestic Black Pearl",   "NH-893P", 0xFF1D232E, 0xFF64748B, p,            false));
        out.add(new PaintOption("red",   "Performance\nRed Pearl", "Performance Red Pearl",  "R-568P",  0xFFC8102E, 0xFFE11D48, p + "-red",   false));
        out.add(new PaintOption("blue",  "Apex Blue\nPearl",       "Apex Blue Pearl",        "B-621P",  0xFF0057B8, 0xFF38BDF8, p + "-blue",  false));
        out.add(new PaintOption("white", "Platinum White\nPearl",  "Platinum White Pearl",   "NH-883P", 0xFFE2E8F0, 0xFFCBD5E1, p + "-white", false));
        out.add(new PaintOption("gray",  "Liquid Carbon\nMetallic","Liquid Carbon Metallic", "NH-885M", 0xFF5B6370, 0xFF94A3B8, p + "-gray",  false));
        out.add(new PaintOption("tiger", "Tiger Eye\nPearl",       "Tiger Eye Pearl",        "YR-651P", 0xFFB57A10, 0xFFF59E0B, p + "-tiger", false));
        return out;
    }

    /** Returns the 6 extended OEM paints hosted on-demand (~2.5 MB each) so the APK stays lean. */
    static List<PaintOption> extendedColorsForModel(String model) {
        List<PaintOption> out = new ArrayList<PaintOption>();
        if (!MODEL_RDX.equals(model) && !MODEL_TLX.equals(model)) return out;
        String p = MODEL_TLX.equals(model) ? "tlxs" : "rdxs";
        out.add(new PaintOption("steel",    "Modern Steel\nMetallic",  "Modern Steel Metallic",  "NH-797M", 0xFF403E3F, 0xFF94A3B8, p + "-steel",    true));
        out.add(new PaintOption("silver",   "Lunar Silver\nMetallic",  "Lunar Silver Metallic",  "NH-830M", 0xFFA7A9A8, 0xFFCBD5E1, p + "-silver",   true));
        out.add(new PaintOption("gunmetal", "Gunmetal\nMetallic",      "Gunmetal Metallic",      "PB-88M",  0xFF3A4146, 0xFF64748B, p + "-gunmetal", true));
        out.add(new PaintOption("fathom",   "Fathom Blue\nPearl",      "Fathom Blue Pearl",      "B-588P",  0xFF1B2A40, 0xFF3B82F6, p + "-fathom",   true));
        out.add(new PaintOption("bronze",   "Canyon Bronze\nMetallic", "Canyon Bronze Metallic", "YR-632M", 0xFF8C5E3C, 0xFFD97706, p + "-bronze",   true));
        out.add(new PaintOption("diamond",  "White Diamond\nPearl",    "White Diamond Pearl",    "NH-603P", 0xFFF0EEED, 0xFFE2E8F0, p + "-diamond",  true));
        return out;
    }

    /** Returns all 12 OEM paints (6 core offline + 6 extended on-demand) for the chosen model. */
    static List<PaintOption> colorsForModel(String model) {
        List<PaintOption> out = coreColorsForModel(model);
        out.addAll(extendedColorsForModel(model));
        return out;
    }

    static PaintOption findPaint(String carId) {
        String model = modelForCarId(carId);
        String code = colorCodeForCarId(carId);
        for (PaintOption po : colorsForModel(model)) {
            if (po.code.equals(code)) return po;
        }
        return null;
    }

    /**
     * Extracts an 11-character YouTube video ID from watch/shorts/youtu.be URLs.
     * Returns "" for non-YouTube URLs or YouTube Music (which uses its own album artwork).
     */
    static String extractYoutubeVideoId(String url) {
        if (url == null || url.isEmpty()) return "";
        String lower = url.toLowerCase(java.util.Locale.US);
        if (lower.contains("music.youtube.com")) return "";
        if (!(lower.contains("youtube.com") || lower.contains("youtu.be"))) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(?:[?&]v=|/shorts/|youtu\\.be/|/embed/)([A-Za-z0-9_-]{11})(?:[&#?/]|$)")
            .matcher(url);
        return m.find() ? m.group(1) : "";
    }

    /**
     * Resolves the authoritative live album/video artwork URL for Car Browser media without
     * allowing stale YouTube SPA og:image / MediaSession artwork from a prior song to stick.
     */
    static String resolveCarMediaArtworkUrl(String pageUrl, String msArt, String domArt, String ogArt,
                                            String title, String prevTitle, String prevArtUrl) {
        String ms = msArt == null ? "" : msArt.trim();
        String dom = domArt == null ? "" : domArt.trim();
        String og = ogArt == null ? "" : ogArt.trim();
        String t = title == null ? "" : title.trim();
        String pt = prevTitle == null ? "" : prevTitle.trim();
        String prevArt = prevArtUrl == null ? "" : prevArtUrl.trim();
        boolean trackChanged = !t.isEmpty() && !pt.isEmpty() && !t.equals(pt);

        // 1) YouTube Watch / Shorts / youtu.be: the live URL videoId is 100% authoritative.
        //    Never let initial-load <meta property="og:image"> or lagging MediaSession art stick on SPA navigation.
        String ytId = extractYoutubeVideoId(pageUrl);
        if (!ytId.isEmpty()) {
            if (!ms.isEmpty() && ms.contains(ytId)) return ms;
            if (!dom.isEmpty() && dom.contains(ytId)) return dom;
            return "https://i.ytimg.com/vi/" + ytId + "/hqdefault.jpg";
        }

        String lowerUrl = pageUrl == null ? "" : pageUrl.toLowerCase(java.util.Locale.US);
        boolean isYtMusic = lowerUrl.contains("music.youtube.com");

        // 2) Live MediaSession or live DOM player-bar artwork (preferred for YT Music, Spotify, Plex, etc.)
        String live = !ms.isEmpty() ? ms : dom;
        if (!live.isEmpty()) {
            // If song title just changed on a SPA and MediaSession hasn't updated its art URL yet,
            // wait cleanly instead of flashing the previous song's album cover.
            if (trackChanged && live.equals(prevArt) && isYtMusic) return "";
            return live;
        }

        // 3) Static og:image fallback: NEVER use on YT Music, and NEVER reuse identical og:image across a track change.
        if (isYtMusic || og.isEmpty()) return "";
        if (trackChanged && og.equals(prevArt)) return "";
        return og;
    }

    private PhoneUiPolicy() { }
}
