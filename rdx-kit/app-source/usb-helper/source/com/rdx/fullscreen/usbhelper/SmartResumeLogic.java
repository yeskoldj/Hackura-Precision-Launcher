package com.rdx.fullscreen.usbhelper;

/**
 * Pure-Java Smart Resume session state & policy for Precision Launcher (Android 5.1.1 API 22 safe,
 * zero external/org.json dependencies so host JVM & CI tests run identically everywhere).
 * Tracks the driver's last compatible cockpit session (Launcher / AA / Car App / Split Screen)
 * and decides safely whether and how to restore it on phone reconnection or clean restart without
 * unnecessary reloads or blocking OEM priority interfaces.
 */
final class SmartResumeLogic {
    static final int MODE_NONE = 0;
    static final int MODE_LAUNCHER = 1;
    static final int MODE_AA = 2;
    static final int MODE_APP = 3;
    static final int MODE_SPLIT = 4;

    static final long MAX_AGE_MS = 12L * 60L * 60L * 1000L; // 12 hours

    static final class Snapshot {
        final int mode;
        final String appId;
        final String appName;
        final String appUrl;
        final long savedAtMs;

        Snapshot(int mode, String appId, String appName, String appUrl, long savedAtMs) {
            this.mode = normalizeMode(mode);
            this.appId = safe(appId);
            this.appName = safe(appName);
            this.appUrl = safe(appUrl);
            this.savedAtMs = savedAtMs;
        }

        boolean hasApp() { return !appUrl.isEmpty(); }
    }

    static final class Decision {
        final int action; // MODE_NONE, MODE_LAUNCHER, MODE_AA
        final String appUrl;
        final String appName;
        final String reason;

        Decision(int action, String appUrl, String appName, String reason) {
            this.action = action;
            this.appUrl = safe(appUrl);
            this.appName = safe(appName);
            this.reason = safe(reason);
        }
    }

    private SmartResumeLogic() { }

    static int normalizeMode(int mode) {
        return (mode >= MODE_LAUNCHER && mode <= MODE_SPLIT) ? mode : MODE_NONE;
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static String esc(String s) {
        return safe(s).replace("\\", "\\\\").replace("|", "\\p").replace("\n", " ");
    }

    private static String unesc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(n == 'p' ? '|' : n);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static String serialize(Snapshot s) {
        if (s == null || s.mode == MODE_NONE) return "";
        return "SR1|" + s.mode + "|" + s.savedAtMs + "|" + esc(s.appId) + "|" + esc(s.appName) + "|" + esc(s.appUrl);
    }

    static Snapshot parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String[] parts = raw.split("\\|", -1);
        if (parts.length < 6 || !"SR1".equals(parts[0])) return null;
        try {
            int mode = normalizeMode(Integer.parseInt(parts[1]));
            if (mode == MODE_NONE) return null;
            long savedAt = Long.parseLong(parts[2]);
            return new Snapshot(mode, unesc(parts[3]), unesc(parts[4]), unesc(parts[5]), savedAt);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Computes a safe, idempotent resume action when Standby reconnects or the cockpit wakes.
     * Only returns to Android Auto or the launcher; never opens an app or resumes a stale session (>12h).
     */
    static Decision resolve(boolean enabled, Snapshot snap, long nowMs,
                            boolean aaAvailable,
                            boolean currentlySplit, String activeAppUrl, boolean launcherVisible) {
        if (!enabled) {
            return new Decision(MODE_NONE, "", "", "disabled");
        }
        if (snap == null || snap.mode == MODE_NONE) {
            return new Decision(MODE_NONE, "", "", "empty");
        }
        if (snap.savedAtMs > 0L && nowMs > snap.savedAtMs && (nowMs - snap.savedAtMs) > MAX_AGE_MS) {
            return new Decision(MODE_NONE, "", "", "stale");
        }
        // Apps never open by themselves: the phone keeps the page and the minute for when the driver taps them.
        if (snap.mode == MODE_APP || snap.mode == MODE_SPLIT) {
            return new Decision(MODE_NONE, "", "", "app_waits_for_tap");
        }
        String curUrl = safe(activeAppUrl);

        if (snap.mode == MODE_AA) {
            if (!aaAvailable) {
                return new Decision(MODE_LAUNCHER, "", "", "aa_unavailable");
            }
            if (!launcherVisible && !currentlySplit && curUrl.isEmpty()) {
                return new Decision(MODE_NONE, "", "", "already_aa");
            }
            return new Decision(MODE_AA, "", "", "restore_aa");
        }

        if (snap.mode == MODE_LAUNCHER) {
            if (launcherVisible) return new Decision(MODE_NONE, "", "", "already_launcher");
            return new Decision(MODE_LAUNCHER, "", "", "restore_launcher");
        }
        return new Decision(MODE_NONE, "", "", "noop");
    }
}
