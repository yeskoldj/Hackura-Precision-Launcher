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
        final String code;      // "black", "red", "blue", "white", "gray"
        final String label;     // Short label for swatch chip
        final String fullName;  // Full OEM Acura paint name
        final int fillColor;
        final int glowColor;
        final String packId;

        PaintOption(String code, String label, String fullName, int fillColor, int glowColor, String packId) {
            this.code = code;
            this.label = label;
            this.fullName = fullName;
            this.fillColor = fillColor;
            this.glowColor = glowColor;
            this.packId = packId;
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
        return "black";
    }

    static String carIdFor(String model, String colorCode) {
        if (MODEL_NEUTRAL.equals(model) || model == null) return WelcomeCars.NEUTRAL_ID;
        String prefix = MODEL_TLX.equals(model) ? "tlxs" : "rdxs";
        if (colorCode == null || "black".equals(colorCode) || colorCode.isEmpty()) return prefix;
        if ("red".equals(colorCode) || "blue".equals(colorCode) || "white".equals(colorCode) || "gray".equals(colorCode)) {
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

    /** Returns ONLY the 5 OEM colors for the chosen Acura model (empty list for Vehicle-Neutral). */
    static List<PaintOption> colorsForModel(String model) {
        List<PaintOption> out = new ArrayList<PaintOption>();
        if (!MODEL_RDX.equals(model) && !MODEL_TLX.equals(model)) return out;
        String p = MODEL_TLX.equals(model) ? "tlxs" : "rdxs";
        out.add(new PaintOption("black", "Black",  "Majestic Black Pearl",   0xFF1D232E, 0xFF64748B, p));
        out.add(new PaintOption("red",   "Red",    "Performance Red Pearl",  0xFFC8102E, 0xFFE11D48, p + "-red"));
        out.add(new PaintOption("blue",  "Blue",   "Apex Blue Pearl",        0xFF0057B8, 0xFF38BDF8, p + "-blue"));
        out.add(new PaintOption("white", "White",  "Platinum White Pearl",   0xFFE2E8F0, 0xFFCBD5E1, p + "-white"));
        out.add(new PaintOption("gray",  "Carbon", "Liquid Carbon Metallic", 0xFF5B6370, 0xFF94A3B8, p + "-gray"));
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

    private PhoneUiPolicy() { }
}
