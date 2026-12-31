package com.rdx.fullscreen.usbhelper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure-Java model for the customizable Quick Actions shortcuts menu in Precision Launcher.
 * Keeps controls focused on non-duplicated high-frequency cockpit actions:
 * connectivity/reconnect, layout preset, app switcher, brightness dimmer, smart resume,
 * driver profile switch, and vehicle update status.
 */
final class QuickActionsLogic {
    static final String ACT_CONNECT = "connect";
    static final String ACT_PRESET = "preset";
    static final String ACT_SWITCHER = "switcher";
    static final String ACT_BRIGHTNESS = "brightness";
    static final String ACT_SMART_RESUME = "smart_resume";
    static final String ACT_DRIVER = "driver";
    static final String ACT_SLEEP = "sleep_screen";
    static final String ACT_UPDATES = "updates";

    static final class ActionSpec {
        final String id;
        final String title;
        final String defaultSub;
        ActionSpec(String id, String title, String defaultSub) {
            this.id = id;
            this.title = title;
            this.defaultSub = defaultSub;
        }
    }

    static final ActionSpec[] ALL_ACTIONS = {
        new ActionSpec(ACT_CONNECT,      "Connectivity",  "Reconnect / Refresh"),
        new ActionSpec(ACT_PRESET,       "Layout Preset", "Minimal / Standard / Full"),
        new ActionSpec(ACT_SWITCHER,     "Quick Switcher","Open Alt+Tab overlay"),
        new ActionSpec(ACT_BRIGHTNESS,   "Brightness",    "Cycle screen dim"),
        new ActionSpec(ACT_SMART_RESUME, "Smart Resume",  "Auto-restore session"),
        new ActionSpec(ACT_DRIVER,       "Driver Profile","Switch active driver"),
        new ActionSpec(ACT_UPDATES,      "Vehicle Updates","Check / Install OTA"),
        new ActionSpec(ACT_SLEEP, "Sleep Screen", "Tap or Back to wake"),
    };

    private QuickActionsLogic() { }

    static Set<String> decodeHidden(String csv) {
        Set<String> out = new LinkedHashSet<String>();
        if (csv == null || csv.trim().isEmpty()) return out;
        String[] parts = csv.split(",");
        for (int i = 0; i < parts.length; i++) {
            String s = parts[i].trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    static String encodeHidden(Set<String> hidden) {
        if (hidden == null || hidden.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String id : hidden) {
            if (id == null || id.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(id.trim());
        }
        return sb.toString();
    }

    static List<ActionSpec> visibleActions(String hiddenCsv) {
        Set<String> hidden = decodeHidden(hiddenCsv);
        List<ActionSpec> out = new ArrayList<ActionSpec>();
        for (int i = 0; i < ALL_ACTIONS.length; i++) {
            if (!hidden.contains(ALL_ACTIONS[i].id)) out.add(ALL_ACTIONS[i]);
        }
        return out;
    }

    static String toggleHidden(String hiddenCsv, String actionId) {
        Set<String> hidden = decodeHidden(hiddenCsv);
        if (hidden.contains(actionId)) {
            hidden.remove(actionId);
        } else {
            // Never allow hiding EVERY action (keep at least 1 shortcut active)
            if (ALL_ACTIONS.length - hidden.size() <= 1) return encodeHidden(hidden);
            hidden.add(actionId);
        }
        return encodeHidden(hidden);
    }

    /** Cycles CarLauncherView's 3-step screen brightness: 2 (100%) -> 1 (80%) -> 0 (60%) -> 2. */
    static int nextDimLevel(int curDim) {
        int c = Math.max(0, Math.min(2, curDim));
        return c == 2 ? 1 : (c == 1 ? 0 : 2);
    }

    static String dimLabel(int dimLevel) {
        if (dimLevel == 0) return "60% Night";
        if (dimLevel == 1) return "80% Dim";
        return "100% Bright";
    }
}
