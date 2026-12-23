package com.rdx.fullscreen.usbhelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Pure functions shared by the launcher and host-side tests. */
final class CockpitLogic {
    static int cursorDelay(int choice) {
        return choice == 0 ? 1800 : choice == 2 ? 6000 : 3500;
    }

    static String key(int driver, String name) {
        return driver == 0 ? name : "driver" + driver + "." + name;
    }

    static List<String> arrange(List<String> catalog, List<String> saved, Set<String> favorites) {
        List<String> merged = new ArrayList<String>();
        for (String id : saved) if (catalog.contains(id) && !merged.contains(id)) merged.add(id);
        for (String id : catalog) if (!merged.contains(id)) merged.add(id);
        List<String> result = new ArrayList<String>();
        for (String id : merged) if (favorites.contains(id)) result.add(id);
        for (String id : merged) if (!favorites.contains(id)) result.add(id);
        return result;
    }

    static boolean move(List<String> ids, int pos, int direction, Set<String> favorites) {
        int to = pos + direction;
        if (pos < 0 || pos >= ids.size() || to < 0 || to >= ids.size()
                || favorites.contains(ids.get(pos)) != favorites.contains(ids.get(to))) return false;
        java.util.Collections.swap(ids, pos, to);
        return true;
    }

    // Absolute pad: retain all four edges and the center at every sensitivity.
    static float map(float value, int response) {
        if (response == 1) return value;
        float offset = 2f * value - 1f;
        return value + (response == 0 ? -0.18f : 0.18f) * offset * (1f - Math.abs(offset));
    }

    /** The connected phone's owner: the first name it sent (older phones sent up to three). "" = none. */
    static String ownerName(String... names) {
        if (names != null) for (String name : names) {
            String trimmed = name == null ? "" : name.trim();
            if (!trimmed.isEmpty()) return trimmed.length() > 18 ? trimmed.substring(0, 18).trim() : trimmed;
        }
        return "";
    }

    static String greeting(int hour24, String name) {
        int h = ((hour24 % 24) + 24) % 24;
        String prefix = (h >= 5 && h < 12) ? "GOOD MORNING"
            : (h >= 12 && h < 18) ? "GOOD AFTERNOON"
            : (h >= 18 && h < 22) ? "GOOD EVENING"
            : "GOOD NIGHT";
        String owner = ownerName(name);
        return owner.isEmpty() ? prefix : prefix + "  \u00B7  " + owner.toUpperCase(java.util.Locale.US);
    }

    static int normalizeEntrance(int mode) {
        return (mode < 0 || mode > 5) ? 2 : mode;
    }

    static final int SCREEN_AUTO = 0, SCREEN_LAUNCHER = 1, SCREEN_VIDEO = 2;

    /** Side-panel button: Android Auto, launcher and, if a car app is open on the phone, that app. */
    static int nextScreen(int now, boolean appOpen) {
        if (now == SCREEN_AUTO) return SCREEN_LAUNCHER;
        return now == SCREEN_LAUNCHER && appOpen ? SCREEN_VIDEO : SCREEN_AUTO;
    }

    static final int WELCOME_OFF = 0, WELCOME_PRECISION = 1, WELCOME_SPORT = 2;
    /** The car has just started: later than this the welcome is skipped, because the car could be moving and nothing here can tell. */
    static final long WELCOME_WINDOW_MS = 180000L;

    /** 21 from "0.9-T400-mirror21"; 0 if it is not there. */
    static int mirrorVersion(String name) {
        int at = name == null ? -1 : name.lastIndexOf("mirror");
        try { return at < 0 ? 0 : Integer.parseInt(name.substring(at + 6)); } catch (NumberFormatException e) { return 0; }
    }

    static int normalizeWelcome(int mode) {
        return (mode < WELCOME_OFF || mode > WELCOME_SPORT) ? WELCOME_PRECISION : mode;
    }

    /** Name of the clip in res/raw. Any unknown car shows the RDX. */
    static String welcomeClip(int style) {
        return style == WELCOME_SPORT ? "welcome_rdx_sport" : "welcome_rdx_precision";
    }

    /** Milliseconds from the first frame. They match the clips in res/raw (hackura-welcome/src/timeline.py). */
    static long welcomeGreetingAt(int style) { return style == WELCOME_SPORT ? 3700L : 1800L; }
    static long welcomeLeaveAt(int style) { return style == WELCOME_SPORT ? 4636L : 2664L; }

    /** Off for less than this is not a new start. */
    static final long WELCOME_MIN_OFF_MS = 15000L;

    /**
     * Once per car start, only right after it. The head unit does not always reboot between two starts: it can sleep or
     * only turn its screen off, so a start is also a wake-up. Times are elapsedRealtime; startedAt is 0 for the boot itself.
     * An unknown boot counts as already played.
     */
    static boolean welcomeDue(int mode, String boot, String playedBoot, long playedAt, long startedAt, long now) {
        if (mode == WELCOME_OFF || boot == null || boot.isEmpty()) return false;
        boolean newStart = !boot.equals(playedBoot) || startedAt > playedAt;
        return newStart && now >= startedAt && now - startedAt <= WELCOME_WINDOW_MS;
    }

    static int normalizeClockStyle(int mode) {
        return (mode < 0 || mode > 6) ? 0 : mode;
    }

    static int normalizeWidgetMode(int mode) {
        return (mode < 0 || mode > 3) ? 0 : mode;
    }

    static String formatDriveTime(long elapsedMs) {
        long totalSec = Math.max(0L, elapsedMs / 1000L);
        long hours = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hours > 0) {
            return hours + "h " + (mins < 10 ? "0" : "") + mins + "m";
        }
        return (mins < 10 ? "0" : "") + mins + ":" + (secs < 10 ? "0" : "") + secs;
    }

    static int pageCount(int appCount) {
        return Math.max(1, (Math.max(0, appCount) + 7) / 8);
    }

    static int clampPage(int page, int totalPages) {
        return Math.max(0, Math.min(Math.max(1, totalPages) - 1, page));
    }
}
