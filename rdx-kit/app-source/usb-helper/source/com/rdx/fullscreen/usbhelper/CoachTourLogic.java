package com.rdx.fullscreen.usbhelper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Category-aware interactive feature tour engine for Precision Launcher (vehicle).
 * Focused strictly on recent high-value features, supporting both "Skip category"
 * and "Skip all", plus per-category replay from Cockpit Menu -> System -> About.
 * Pure Java with zero Android framework dependencies for host JVM regression tests.
 */
final class CoachTourLogic {
    static final String CAT_CONTROLS = "controls";
    static final String CAT_LAYOUT = "layout";
    static final String CAT_UPDATES = "updates";

    static final String ANCHOR_SIDE_PANEL = "side_panel";
    static final String ANCHOR_CARDS = "cards";
    static final String ANCHOR_DRIVER = "driver_pill";
    static final String ANCHOR_MENU = "menu_btn";

    static final class Category {
        final String id;
        final String label;
        Category(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    static final class Tip {
        final String id;
        final String categoryId;
        final String categoryLabel;
        final String anchor;
        final String title;
        final String message;
        final String settingsPath;
        final int minVehicle;

        Tip(String id, String categoryId, String categoryLabel, String anchor,
            String title, String message, String settingsPath, int minVehicle) {
            this.id = id;
            this.categoryId = categoryId;
            this.categoryLabel = categoryLabel;
            this.anchor = anchor;
            this.title = title;
            this.message = message;
            this.settingsPath = settingsPath;
            this.minVehicle = minVehicle;
        }
    }

    static final Category[] CATEGORIES = {
        new Category(CAT_CONTROLS, "Controls & Switching"),
        new Category(CAT_LAYOUT, "Layout & Profiles"),
        new Category(CAT_UPDATES, "Updates & Cockpit"),
    };

    /** Recent flagship vehicle features grouped by category. */
    static final Tip[] TIPS = {
        new Tip(
            "veh_quick_switcher", CAT_CONTROLS, "Controls & Switching", ANCHOR_SIDE_PANEL,
            "Quick Switcher (Alt+Tab)",
            "Press the Side-Panel button to cycle screens, or hold (~0.7s) in Hybrid mode to pick Android Auto, Precision, or warm apps.",
            "Cockpit Menu -> Controls -> Side Panel Button", 36),
        new Tip(
            "veh_split_standby", CAT_CONTROLS, "Controls & Switching", ANCHOR_CARDS,
            "Split Screen & Warm Standby",
            "Launch apps here. Warm Standby resumes them right where you left off without reloading, including Split Screen.",
            "Cockpit Menu -> Controls", 25),
        new Tip(
            "veh_adaptive_layout", CAT_LAYOUT, "Layout & Profiles", ANCHOR_CARDS,
            "Adaptive App Panels",
            "Hide unused apps and let your remaining panels automatically expand to fill the 1920x720 stage.",
            "Cockpit Menu -> Home & Layout -> App Panels", 36),
        new Tip(
            "veh_multi_driver", CAT_LAYOUT, "Layout & Profiles", ANCHOR_DRIVER,
            "Multi-Driver Profiles",
            "Up to 3 drivers keep separate themes, wallpapers, layouts, and greetings — auto-switched by phone or changed in Home & Layout.",
            "Cockpit Menu -> Home & Layout -> Driver", 36),
        new Tip(
            "veh_now_playing_mid", CAT_UPDATES, "Updates & Cockpit", ANCHOR_MENU,
            "Now Playing MID (by Jono)",
            "Show album art, song title, artist & progress on the Acura speedometer MID in Media Only, Media + Speed, or Media + Road Info mode.",
            "Cockpit Menu -> Cluster & Sport -> Now Playing MID", 42),
        new Tip(
            "veh_ota_cockpit", CAT_UPDATES, "Updates & Cockpit", ANCHOR_MENU,
            "Cockpit Menu & Wi-Fi OTA",
            "Customize themes, Sport MID gauges, and welcome animations here. A header badge alerts you whenever a vehicle update is ready.",
            "Cockpit Menu -> System -> Updates", 36),
    };

    static final class Session {
        private final List<Tip> steps;
        private final Set<String> seen;
        private int index = 0;

        Session(List<Tip> steps, Set<String> seen) {
            this.steps = steps;
            this.seen = seen;
        }

        boolean isActive() { return index >= 0 && index < steps.size(); }
        int size() { return steps.size(); }
        int currentIndex() { return index; }
        Tip current() { return isActive() ? steps.get(index) : null; }

        int currentStepInCategory() {
            if (!isActive()) return 0;
            String cat = steps.get(index).categoryId;
            int n = 0;
            for (int i = 0; i <= index; i++) {
                if (cat.equals(steps.get(i).categoryId)) n++;
            }
            return n;
        }

        int currentCategoryTotal() {
            if (!isActive()) return 0;
            String cat = steps.get(index).categoryId;
            int n = 0;
            for (int i = 0; i < steps.size(); i++) {
                if (cat.equals(steps.get(i).categoryId)) n++;
            }
            return n;
        }

        boolean hasNextCategory() {
            if (!isActive()) return false;
            String cat = steps.get(index).categoryId;
            for (int i = index + 1; i < steps.size(); i++) {
                if (!cat.equals(steps.get(i).categoryId)) return true;
            }
            return false;
        }

        /** Marks current tip seen and moves to the next tip. Returns true if another tip remains. */
        boolean next() {
            if (!isActive()) return false;
            seen.add(steps.get(index).id);
            index++;
            return isActive();
        }

        /** Marks all remaining tips in the current category as seen and jumps to the next category. */
        boolean skipCategory() {
            if (!isActive()) return false;
            String cat = steps.get(index).categoryId;
            while (index < steps.size() && cat.equals(steps.get(index).categoryId)) {
                seen.add(steps.get(index).id);
                index++;
            }
            return isActive();
        }

        /** Marks every remaining tip in this session as seen and finishes immediately. */
        void skipAll() {
            while (index < steps.size()) {
                seen.add(steps.get(index).id);
                index++;
            }
        }

        String serializeSeen() { return encodeSeen(seen); }
    }

    private CoachTourLogic() { }

    static Set<String> decodeSeen(String csv) {
        Set<String> out = new LinkedHashSet<String>();
        if (csv == null || csv.trim().isEmpty()) return out;
        String[] parts = csv.split(",");
        for (int i = 0; i < parts.length; i++) {
            String s = parts[i].trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    static String encodeSeen(Set<String> ids) {
        if (ids == null || ids.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            if (id == null || id.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(id.trim());
        }
        return sb.toString();
    }

    static List<Tip> tipsFor(int installedMirror, String categoryFilter, String seenCsv, boolean includeSeen) {
        int cap = installedMirror > 0 ? installedMirror : CarNews.LATEST_VEHICLE_PUBLISHED;
        Set<String> seen = decodeSeen(seenCsv);
        List<Tip> out = new ArrayList<Tip>();
        for (int i = 0; i < TIPS.length; i++) {
            Tip t = TIPS[i];
            if (t.minVehicle > cap) continue;
            if (categoryFilter != null && !categoryFilter.isEmpty() && !categoryFilter.equals(t.categoryId)) continue;
            if (!includeSeen && seen.contains(t.id)) continue;
            out.add(t);
        }
        return out;
    }

    static Session startSession(int installedMirror, String categoryFilter, String seenCsv, boolean includeSeen) {
        return new Session(tipsFor(installedMirror, categoryFilter, seenCsv, includeSeen), decodeSeen(seenCsv));
    }

    /** Auto-shows only while parked, after safety disclaimer, when What's New is not already showing, and unseen tips exist. */
    static boolean shouldAutoShow(int installedMirror, String seenCsv, boolean safetyAccepted,
                                  boolean vehicleMoving, boolean whatsNewShowing) {
        if (!safetyAccepted || vehicleMoving || whatsNewShowing) return false;
        return !tipsFor(installedMirror, null, seenCsv, false).isEmpty();
    }
}
