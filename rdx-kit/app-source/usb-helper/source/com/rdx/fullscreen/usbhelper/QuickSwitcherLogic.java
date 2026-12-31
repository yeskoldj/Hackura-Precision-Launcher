package com.rdx.fullscreen.usbhelper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

/**
 * Pure Quick Switcher (Alt+Tab style) session list, button dispatch, MRU warm-session tracker,
 * and preference normalization. Zero Android dependencies so every edge case is host-tested.
 */
final class QuickSwitcherLogic {
    static final int MODE_DIRECT = 0;         // Classic direct screen cycle; hold (1.5s) opens Hackura Settings
    static final int MODE_QUICK_SWITCHER = 1; // Short press opens Quick Switcher overlay
    static final int MODE_HYBRID = 2;         // Short press cycles Hackura screens (incl. Split Screen); hold (~0.65s) opens Quick Switcher (default)

    /** Same names as Cockpit Menu > Controls > Button Mode, by mode. */
    static final String[] MODE_NAMES = {"Direct Cycle", "Quick Switcher", "Hybrid"};

    static final int TIMEOUT_OFF = 0;
    static final int TIMEOUT_5S = 1;
    static final int TIMEOUT_8S = 2;  // default
    static final int TIMEOUT_12S = 3;
    static final int TIMEOUT_20S = 4;

    static final int ORDER_RECENT = 0; // MRU Alt+Tab ordering (default)
    static final int ORDER_FIXED = 1;  // Deterministic fixed ordering

    static final int MAX_WARM_APPS = 4; // Matches phone CarBrowserPresentation.MAX_WARM_APPS

    static final int KIND_AA = 0;
    static final int KIND_LAUNCHER = 1;
    static final int KIND_SPLIT = 2;
    static final int KIND_ACTIVE_APP = 3;
    static final int KIND_WARM_APP = 4;

    static final int ACT_NONE = 0;
    static final int ACT_DIRECT_CYCLE = 1;
    static final int ACT_OPEN_SWITCHER = 2;
    static final int ACT_ADVANCE_SWITCHER = 3;
    static final int ACT_OPEN_SETTINGS = 4;

    private QuickSwitcherLogic() { }

    static int normalizeMode(int mode) {
        return (mode < MODE_DIRECT || mode > MODE_HYBRID) ? MODE_HYBRID : mode;
    }

    static int normalizeTimeoutChoice(int choice) {
        return (choice < TIMEOUT_OFF || choice > TIMEOUT_20S) ? TIMEOUT_8S : choice;
    }

    static long timeoutMs(int choice) {
        switch (normalizeTimeoutChoice(choice)) {
            case TIMEOUT_OFF: return 0L;
            case TIMEOUT_5S:  return 5000L;
            case TIMEOUT_12S: return 12000L;
            case TIMEOUT_20S: return 20000L;
            default:          return 8000L;
        }
    }

    static int normalizeOrder(int order) {
        return order == ORDER_FIXED ? ORDER_FIXED : ORDER_RECENT;
    }

    /** Long-press hold threshold for the side-panel button in the active mode. */
    static long sidePanelLongMs(int mode, boolean overlayActive, boolean minimized) {
        if (normalizeMode(mode) == MODE_HYBRID && overlayActive && !minimized) {
            return HomeToggle.SidePanel.HYBRID_LONG_MS;
        }
        return HomeToggle.SidePanel.LONG_MS;
    }

    /**
     * Resolves a physical side-panel button event (SHORT or LONG) with zero delay on normal short presses:
     * - While Quick Switcher is already open: any SHORT press advances selection to the next card.
     * - MODE_DIRECT: SHORT cycles screens; LONG opens Hackura Settings.
     * - MODE_QUICK_SWITCHER: SHORT opens Quick Switcher; LONG opens Hackura Settings.
     * - MODE_HYBRID: SHORT cycles screens immediately; LONG opens Quick Switcher (when overlay is visible & not minimized).
     */
    static int resolveSidePanel(int mode, boolean isLong, boolean switcherOpen, boolean minimized) {
        int m = normalizeMode(mode);
        if (minimized) {
            return isLong ? ACT_OPEN_SETTINGS : ACT_NONE;
        }
        if (switcherOpen) {
            return isLong ? ACT_NONE : ACT_ADVANCE_SWITCHER;
        }
        if (m == MODE_QUICK_SWITCHER) {
            return isLong ? ACT_OPEN_SETTINGS : ACT_OPEN_SWITCHER;
        }
        if (m == MODE_HYBRID) {
            return isLong ? ACT_OPEN_SWITCHER : ACT_DIRECT_CYCLE;
        }
        return isLong ? ACT_OPEN_SETTINGS : ACT_DIRECT_CYCLE;
    }

    /** True when preview thumbnails are permitted (user enabled AND vehicle is parked). */
    static boolean allowThumbnails(boolean settingEnabled, boolean vehicleMoving) {
        return settingEnabled && !vehicleMoving;
    }

    /** Metadata for a tracked Car Browser / Warm Standby app session. */
    static final class WarmApp {
        final String id;
        final String name;
        final String subtitle;
        final String url;
        final String icon;
        final int color;

        WarmApp(String id, String name, String subtitle, String url, String icon, int color) {
            this.id = id != null ? id : "";
            this.name = name != null ? name : "App";
            this.subtitle = subtitle != null ? subtitle : "Car Browser";
            this.url = url != null ? url : "";
            this.icon = icon != null ? icon : "A";
            this.color = color;
        }
    }

    /** One selectable card in the Quick Switcher overlay. */
    static final class SwitchItem {
        final String key;
        final int kind;
        final String title;
        final String badge;
        final String url;
        final String iconKey;
        final int accentColor;
        final boolean active;

        SwitchItem(String key, int kind, String title, String badge, String url, String iconKey, int accentColor, boolean active) {
            this.key = key;
            this.kind = kind;
            this.title = title;
            this.badge = badge;
            this.url = url;
            this.iconKey = iconKey;
            this.accentColor = accentColor;
            this.active = active;
        }
    }

    /** Bounded MRU session tracker (mirrors phone-side warmPool of up to 4 apps + screen recency). */
    static final class SessionTracker {
        private final LinkedList<WarmApp> warmApps = new LinkedList<WarmApp>();
        private final LinkedList<String> recentKeys = new LinkedList<String>();
        private String activeAppUrl = "";

        synchronized void recordScreen(String key) {
            if (key == null || key.isEmpty()) return;
            recentKeys.remove(key);
            recentKeys.addFirst(key);
            while (recentKeys.size() > 12) recentKeys.removeLast();
        }

        synchronized void recordAppOpened(WarmApp app) {
            if (app == null || app.url.isEmpty()) return;
            String k = appKey(app.url);
            for (int i = warmApps.size() - 1; i >= 0; i--) {
                if (appKey(warmApps.get(i).url).equals(k)) warmApps.remove(i);
            }
            warmApps.addFirst(app);
            while (warmApps.size() > MAX_WARM_APPS) warmApps.removeLast();
            activeAppUrl = app.url;
            recordScreen(k);
        }

        synchronized String activeAppUrl() { return activeAppUrl; }

        synchronized List<WarmApp> warmAppsSnapshot() {
            return new ArrayList<WarmApp>(warmApps);
        }

        synchronized List<String> recentKeysSnapshot() {
            return new ArrayList<String>(recentKeys);
        }

        synchronized void onPhoneDisconnected() {
            warmApps.clear();
            activeAppUrl = "";
        }

        synchronized void clearAll() {
            warmApps.clear();
            recentKeys.clear();
            activeAppUrl = "";
        }
    }

    static String appKey(String url) {
        if (url == null) return "app:";
        String norm = url.trim().toLowerCase(java.util.Locale.US);
        int q = norm.indexOf('#');
        if (q >= 0) norm = norm.substring(0, q);
        if (norm.endsWith("/")) norm = norm.substring(0, norm.length() - 1);
        return "app:" + norm;
    }

    /**
     * Builds the deduplicated list of currently available switcher cards:
     * - Fullscreen Android Auto (only when an AA session is running, not standalone).
     * - Precision Launcher (always available).
     * - Active Split Screen session (only when Split Screen is currently active AND phone + AA are connected).
     * - Active Car Browser app + Warm Standby apps (only when phone Standby is connected; never duplicates).
     */
    static List<SwitchItem> buildItems(
            boolean aaAvailable,
            boolean phoneConnected,
            int currentScreen,
            boolean splitActive,
            String activeAppUrl,
            List<WarmApp> warmApps,
            List<String> recentKeys,
            int orderMode) {
        List<SwitchItem> fixed = new ArrayList<SwitchItem>();
        Set<String> seen = new HashSet<String>();

        if (aaAvailable) {
            seen.add("aa");
            fixed.add(new SwitchItem("aa", KIND_AA, "Android Auto",
                currentScreen == CockpitLogic.SCREEN_AUTO ? "ACTIVE" : "FULLSCREEN",
                "action://android-auto", "aa", 0xFF38BDF8,
                currentScreen == CockpitLogic.SCREEN_AUTO));
        }

        seen.add("launcher");
        fixed.add(new SwitchItem("launcher", KIND_LAUNCHER, "Precision Launcher",
            currentScreen == CockpitLogic.SCREEN_LAUNCHER ? "ACTIVE" : "HOME",
            "action://launcher", "launcher", 0xFFE0002D,
            currentScreen == CockpitLogic.SCREEN_LAUNCHER));

        boolean hasApp = (activeAppUrl != null && !activeAppUrl.isEmpty()) || (warmApps != null && !warmApps.isEmpty());
        if (aaAvailable && phoneConnected && (splitActive || hasApp)) {
            seen.add("split");
            fixed.add(new SwitchItem("split", KIND_SPLIT, "Split Screen",
                currentScreen == CockpitLogic.SCREEN_SPLIT ? "ACTIVE" : "AA + APP",
                "action://split", "split", 0xFF22C55E,
                currentScreen == CockpitLogic.SCREEN_SPLIT));
        }

        if (phoneConnected && warmApps != null) {
            String activeKey = (activeAppUrl != null && !activeAppUrl.isEmpty()) ? appKey(activeAppUrl) : "";
            for (int i = 0; i < warmApps.size() && i < MAX_WARM_APPS; i++) {
                WarmApp wa = warmApps.get(i);
                if (wa == null || wa.url.isEmpty()) continue;
                String k = appKey(wa.url);
                if (!seen.add(k)) continue;
                boolean isCurrentVideo = (currentScreen == CockpitLogic.SCREEN_VIDEO) && k.equals(activeKey);
                boolean isActiveApp = isCurrentVideo || (currentScreen == CockpitLogic.SCREEN_SPLIT && k.equals(activeKey));
                fixed.add(new SwitchItem(
                    k,
                    isActiveApp ? KIND_ACTIVE_APP : KIND_WARM_APP,
                    wa.name,
                    isCurrentVideo ? "ACTIVE" : (isActiveApp ? "IN SPLIT" : "WARM STANDBY"),
                    wa.url,
                    wa.id.isEmpty() ? wa.icon : wa.id,
                    wa.color != 0 ? wa.color : 0xFF6366F1,
                    isCurrentVideo));
            }
        }

        if (normalizeOrder(orderMode) == ORDER_FIXED || recentKeys == null || recentKeys.isEmpty()) {
            return fixed;
        }

        // MRU ordering: place currently active item first (index 0), then most-recently-used items, then remaining.
        List<SwitchItem> ordered = new ArrayList<SwitchItem>(fixed.size());
        Set<String> placed = new HashSet<String>();
        for (int i = 0; i < fixed.size(); i++) {
            SwitchItem it = fixed.get(i);
            if (it.active && placed.add(it.key)) ordered.add(it);
        }
        for (int r = 0; r < recentKeys.size(); r++) {
            String rk = recentKeys.get(r);
            for (int i = 0; i < fixed.size(); i++) {
                SwitchItem it = fixed.get(i);
                if (it.key.equals(rk) && placed.add(it.key)) ordered.add(it);
            }
        }
        for (int i = 0; i < fixed.size(); i++) {
            SwitchItem it = fixed.get(i);
            if (placed.add(it.key)) ordered.add(it);
        }
        return ordered;
    }

    /**
     * Initial highlighted card when Quick Switcher opens (Windows Alt+Tab ergonomics):
     * highlights the most-recently-used OTHER screen/app (index 1 when index 0 is active and count > 1).
     */
    static int initialSelection(List<SwitchItem> items) {
        if (items == null || items.isEmpty()) return -1;
        if (items.size() == 1) return 0;
        for (int i = 0; i < items.size(); i++) {
            if (!items.get(i).active) return i;
        }
        return 0;
    }

    /** Advances selection circularly on subsequent side-panel presses. */
    static int advanceSelection(int currentIndex, int itemCount) {
        if (itemCount <= 0) return -1;
        if (currentIndex < 0 || currentIndex >= itemCount) return 0;
        return (currentIndex + 1) % itemCount;
    }
}
