package com.ysk.hackuracast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Category-aware interactive feature tour engine for Hackura Launcher (phone app).
 * Highlights the newest features with both "Skip category" and "Skip all" controls,
 * plus per-category replay from Settings / Updates. Pure Java for host JVM testing.
 */
final class PhoneCoachLogic {
    static final String CAT_CONNECTIVITY = "connectivity";
    static final String CAT_UPDATES = "updates";
    static final String CAT_PERSONALIZATION = "personalization";

    static final String ANCHOR_STANDBY = "standby";
    static final String ANCHOR_DOCTOR = "doctor";
    static final String ANCHOR_UPDATES = "updates";
    static final String ANCHOR_THEMES = "themes";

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
        final String hintPath;

        Tip(String id, String categoryId, String categoryLabel, String anchor,
            String title, String message, String hintPath) {
            this.id = id;
            this.categoryId = categoryId;
            this.categoryLabel = categoryLabel;
            this.anchor = anchor;
            this.title = title;
            this.message = message;
            this.hintPath = hintPath;
        }
    }

    static final Category[] CATEGORIES = {
        new Category(CAT_CONNECTIVITY, "Smart Connectivity"),
        new Category(CAT_UPDATES, "Smart Updates"),
        new Category(CAT_PERSONALIZATION, "Personalization"),
    };

    static final Tip[] TIPS = {
        new Tip(
            "ph_standby_auto", CAT_CONNECTIVITY, "Smart Connectivity", ANCHOR_STANDBY,
            "Hands-Free Standby & Auto-Discovery",
            "Connects Precision Launcher over hotspot Wi-Fi and automatically recovers if your vehicle's WLAN IP changes.",
            "Keep Auto-connect ON for hands-free startup"),
        new Tip(
            "ph_conn_doctor", CAT_CONNECTIVITY, "Smart Connectivity", ANCHOR_DOCTOR,
            "Connection Doctor",
            "Run a live 1-tap check for Bluetooth, Hotspot, VPN interference, port 5299 reachability, and battery limits.",
            "Tap anytime Wi-Fi standby won't link"),
        new Tip(
            "ph_smart_updates", CAT_UPDATES, "Smart Updates", ANCHOR_UPDATES,
            "Daily Checks & 1-Tap Wi-Fi Vehicle OTA",
            "Checks GitHub daily with notifications and sends official Universal vehicle updates straight to your Acura over Wi-Fi.",
            "Manual developer APKs moved to Settings -> Advanced"),
        new Tip(
            "ph_themes_driver", CAT_PERSONALIZATION, "Personalization", ANCHOR_THEMES,
            "Themes, Wallpapers & Driver Profile",
            "Choose your theme, custom wallpaper, welcome car, and driver name — synced live to your vehicle profile.",
            "Settings -> Name & IP for Driver Slot & Welcome Car"),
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

        boolean next() {
            if (!isActive()) return false;
            seen.add(steps.get(index).id);
            index++;
            return isActive();
        }

        boolean skipCategory() {
            if (!isActive()) return false;
            String cat = steps.get(index).categoryId;
            while (index < steps.size() && cat.equals(steps.get(index).categoryId)) {
                seen.add(steps.get(index).id);
                index++;
            }
            return isActive();
        }

        void skipAll() {
            while (index < steps.size()) {
                seen.add(steps.get(index).id);
                index++;
            }
        }

        String serializeSeen() { return encodeSeen(seen); }
    }

    private PhoneCoachLogic() { }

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

    static List<Tip> tipsFor(String categoryFilter, String seenCsv, boolean includeSeen) {
        Set<String> seen = decodeSeen(seenCsv);
        List<Tip> out = new ArrayList<Tip>();
        for (int i = 0; i < TIPS.length; i++) {
            Tip t = TIPS[i];
            if (categoryFilter != null && !categoryFilter.isEmpty() && !categoryFilter.equals(t.categoryId)) continue;
            if (!includeSeen && seen.contains(t.id)) continue;
            out.add(t);
        }
        return out;
    }

    static Session startSession(String categoryFilter, String seenCsv, boolean includeSeen) {
        return new Session(tipsFor(categoryFilter, seenCsv, includeSeen), decodeSeen(seenCsv));
    }

    static boolean shouldAutoShow(String seenCsv, boolean safetyAccepted, boolean whatsNewShownThisLaunch) {
        if (!safetyAccepted || whatsNewShownThisLaunch) return false;
        return !tipsFor(null, seenCsv, false).isEmpty();
    }
}
