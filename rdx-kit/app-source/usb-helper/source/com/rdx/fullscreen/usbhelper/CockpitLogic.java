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

    /**
     * Automatic multi-driver profile recognition (slots 0..2):
     * - Existing bound phoneId always resolves back to its exact slot.
     * - First phone binds to currentDriver if unbound (preserves single-driver users 100%).
     * - Second/third authorized phone auto-claims the next free slot without overwriting Driver 1.
     */
    static int resolveDriverSlot(String[] boundIds, String incomingId, int currentDriver) {
        int cur = Math.max(0, Math.min(2, currentDriver));
        if (boundIds == null || boundIds.length < 3 || incomingId == null || incomingId.trim().isEmpty()) return cur;
        String id = incomingId.trim();
        for (int i = 0; i < 3; i++) {
            if (id.equals(boundIds[i])) return i;
        }
        if (boundIds[cur] == null || boundIds[cur].isEmpty()) {
            boundIds[cur] = id;
            return cur;
        }
        for (int i = 0; i < 3; i++) {
            if (boundIds[i] == null || boundIds[i].isEmpty()) {
                boundIds[i] = id;
                return i;
            }
        }
        return cur;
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

    static final int SCREEN_AUTO = 0, SCREEN_LAUNCHER = 1, SCREEN_VIDEO = 2, SCREEN_SPLIT = 3;

    /**
     * Side-panel button cycle:
     * - No streaming app open: Android Auto <-> Launcher.
     * - Streaming app open: Android Auto -> App (full screen) -> Split (AA + App) -> Launcher -> Android Auto.
     */
    static int nextScreen(int now, boolean appOpen) {
        if (!appOpen) return now == SCREEN_AUTO ? SCREEN_LAUNCHER : SCREEN_AUTO;
        if (now == SCREEN_AUTO) return SCREEN_VIDEO;
        if (now == SCREEN_VIDEO) return SCREEN_SPLIT;
        if (now == SCREEN_SPLIT) return SCREEN_LAUNCHER;
        return SCREEN_AUTO;
    }

    /**
     * Android Auto Coolwalk two cards on 1920x720 (measured pixel-exact across live 1920x720 AA 18.x captures):
     * Left rail x=[19..96], Primary card x=[115..1280] (w=1165), pure black gutter x=[1280..1293] (w=13),
     * Secondary card x=[1293..1906] (w=613), right black margin x=[1906..1920] (w=14).
     */
    static final int[] AA_CARDS = {115, 1280, 1293, 1906};
    /** Exact Coolwalk vertical black frame margin on 1920x720 (y=[14..706], card height=692px). */
    static final int AA_CARD_MARGIN_Y = 14;
    /** Coolwalk rounded card corner radius on 1920x720 (229 dpi). */
    static final int AA_CARD_CORNER_RADIUS = 24;

    /**
     * Android Auto 18.3+ "Cielo" edge-to-edge fallback on 1920x720 (229 dpi = 1341dp, w806dp):
     * floating_vertical_rail_space_width = 96dp (~137px), keeping the floating vertical rail unobstructed
     * and leaving room for edge-to-edge maps + draggable dashboard card (324dp = ~464px).
     */
    static final int[] AA_CIELO_CARDS = {138, 1290, 1306, 1898};

    private static boolean isDarkPixel(int c) {
        return ((c >> 16) & 255) <= 20 && ((c >> 8) & 255) <= 20 && (c & 255) <= 20;
    }

    /** True if every pixel in column x (middle 60% vertically) is near-black (Coolwalk dark canvas). */
    private static boolean isDarkColumn(int[] argb, int w, int h, int x) {
        for (int y = h / 5; y < h * 4 / 5; y++) {
            if (!isDarkPixel(argb[y * w + x])) return false;
        }
        return true;
    }

    /**
     * Detects a uniform neutral Light Mode canvas color (Coolwalk / M3 light background) from the outer right margin.
     * Returns packed RGB (>= 0) when the right outer margin (x=w-6..w-1) is one flat bright achromatic color AND
     * a matching light gutter column also appears in the rail/card border zone (x=0..260); returns -1 for Dark Mode
     * or Cielo edge-to-edge maps.
     */
    private static int lightCanvasRgb(int[] argb, int w, int h) {
        if (w < 64 || h < 10) return -1;
        int ref = argb[(h / 2) * w + (w - 2)];
        int rr = (ref >> 16) & 255, rg = (ref >> 8) & 255, rb = ref & 255;
        int hi = Math.max(rr, Math.max(rg, rb)), lo = Math.min(rr, Math.min(rg, rb));
        if (lo < 190 || hi - lo > 20) return -1;
        int[] rightXs = {w - 6, w - 4, w - 2, w - 1};
        for (int x : rightXs) {
            for (int y = h / 5; y < h * 4 / 5; y++) {
                int c = argb[y * w + x];
                if (Math.abs(((c >> 16) & 255) - rr) > 10
                        || Math.abs(((c >> 8) & 255) - rg) > 10
                        || Math.abs((c & 255) - rb) > 10) return -1;
            }
        }
        int rgb = (rr << 16) | (rg << 8) | rb;
        // Require a matching light canvas gutter somewhere in the left rail/margin zone (0..260)
        // so a rail with a slightly different shade still works, while flat edge-to-edge maps without a rail border don't.
        for (int x = 0; x <= Math.min(260, w - 1); x += 4) {
            if (isGutterColumn(argb, w, h, x, rgb)) return rgb;
        }
        return -1;
    }

    /** True if every pixel in column x (middle 60% vertically) matches the detected canvas color (dark or light). */
    private static boolean isGutterColumn(int[] argb, int w, int h, int x, int lightRgb) {
        if (lightRgb < 0) return isDarkColumn(argb, w, h, x);
        int rr = (lightRgb >> 16) & 255, rg = (lightRgb >> 8) & 255, rb = lightRgb & 255;
        for (int y = h / 5; y < h * 4 / 5; y++) {
            int c = argb[y * w + x];
            if (Math.abs(((c >> 16) & 255) - rr) > 14
                    || Math.abs(((c >> 8) & 255) - rg) > 14
                    || Math.abs((c & 255) - rb) > 14) return false;
        }
        return true;
    }

    /**
     * Finds Android Auto's two-card boundaries in a picture (w columns, h rows):
     * supports both classic Dark Mode (black gutters) and Android Auto 18+ Light Mode (uniform neutral gutters).
     * Returns null when two cards are not present (single full-width app or Cielo edge-to-edge maps).
     */
    static int[] aaCards(int[] argb, int w, int h) {
        int[] dark = scanTwoCards(argb, w, h, -1);
        if (dark != null) return dark;
        int light = lightCanvasRgb(argb, w, h);
        return light >= 0 ? scanTwoCards(argb, w, h, light) : null;
    }

    private static int[] scanTwoCards(int[] argb, int w, int h, int lightRgb) {
        int left = -1, gapStart = -1, gapEnd = -1, right = -1, run = 0;
        for (int x = 0; x <= w; x++) {
            boolean gutter = x < w && isGutterColumn(argb, w, h, x, lightRgb);
            if (gutter) { run++; continue; }
            if (run > 0 && x >= 60 && x <= 260) left = x;
            if (run >= 4 && run <= 40 && x > w / 4 && x < w * 4 / 5) {
                if (gapEnd >= 0) return null; // two gaps: not the layout we know
                gapStart = x - run; gapEnd = x;
            }
            if (x < w) right = x + 1;
            run = 0;
        }
        if (left < 0 || gapEnd < 0 || right < w * 9 / 10) return null;
        return new int[]{left, gapStart, gapEnd, right};
    }

    /**
     * Left edge of a single full-width Coolwalk app when the two-card dashboard is not showing (Dark or Light Mode).
     * Requires a Coolwalk outer right margin (at least 6px of canvas gutter) so Cielo edge-to-edge maps are never
     * mistaken for a Coolwalk single-app screen. Returns -1 for blank screens, 2-card dashboards, or Cielo edge-to-edge.
     */
    static int aaSingleCardLeft(int[] argb, int w, int h) {
        if (aaCards(argb, w, h) != null) return -1;
        int light = lightCanvasRgb(argb, w, h);
        int left = -1, right = -1, lit = 0, run = 0;
        for (int x = 0; x <= w; x++) {
            boolean gutter = x < w && isGutterColumn(argb, w, h, x, light);
            if (gutter) { run++; continue; }
            if (run > 0 && x >= 60 && x <= 260) left = x;
            if (x < w) { right = x + 1; lit++; }
            run = 0;
        }
        boolean hasRightMargin = right > 0 && right <= w - 6;
        return (left > 0 && hasRightMargin && right >= w * 9 / 10 && lit >= w / 2) ? left : -1;
    }

    /**
     * True when Android Auto is rendering the 18.3+ "Cielo" edge-to-edge layout (Dark or Light Mode):
     * no two-card gutter separator, and active content extends all the way to the right screen edge (within 5px)
     * across at least half the width (so blank/loading frames return false).
     */
    static boolean isCieloEdgeToEdge(int[] argb, int w, int h) {
        if (aaCards(argb, w, h) != null) return false;
        if (lightCanvasRgb(argb, w, h) >= 0) return false; // uniform light Coolwalk outer canvas, not edge-to-edge
        int right = -1, lit = 0;
        for (int x = 0; x < w; x++) {
            if (!isDarkColumn(argb, w, h, x)) {
                right = x + 1;
                lit++;
            }
        }
        return right > w - 6 && lit >= w / 2;
    }

    /**
     * OEM-exact split-screen card bounds matching Android Auto Coolwalk geometry:
     * returns {x, y, w, h, encW} where (x, y, w, h) matches the exact AA card slot (never overflowing
     * into the 13px black gutter or top/bottom 14px margins) and encW is the largest 16px-aligned
     * encoder width <= w (avoiding legacy 1024 -> 0x81 collision).
     */
    static int[] splitCardBounds(int[] cards, boolean small) {
        boolean first = (cards[1] - cards[0] >= cards[3] - cards[2]) != small;
        int x = Math.max(0, cards[first ? 0 : 2]);
        int w = Math.max(16, cards[first ? 1 : 3] - x);
        int encW = Math.max(16, (w / 16) * 16);
        if (encW == 1024) encW = 1008; // 1024 would read as the old "1280 wide" 0x81 byte
        return new int[]{ x, AA_CARD_MARGIN_Y, w, 720 - AA_CARD_MARGIN_Y * 2, encW };
    }

    /** Where the video goes: {x, width} over the large or the small card. The width is a multiple of 16, as it is sent to the phone. */
    static int[] splitVideo(int[] cards, boolean small) {
        boolean first = (cards[1] - cards[0] >= cards[3] - cards[2]) != small;
        int x = cards[first ? 0 : 2], w = cards[first ? 1 : 3] - x, wide = Math.round(w / 16f) * 16;
        if (wide == 1024) wide = 1040; // 1024 would read as the old "1280 wide" message
        return new int[]{Math.max(0, x + (w - wide) / 2), wide};
    }

    /** Message byte: bit 0 on, the rest the width / 16. Phone app 4.8 reads only bit 0. */
    static int splitByte(boolean on, int width) { return on ? (width / 16 << 1 | 1) & 0xFF : 0x80; }

    /** Used only to skip the welcome animation if the car is already moving (>= 5 mph). */
    static boolean carMoving(float metersPerSecond) {
        return metersPerSecond >= 2.2f;
    }

    static final int WELCOME_OFF = 0, WELCOME_PRECISION = 1, WELCOME_SPORT = 2;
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

    /** Off for less than this is not a new ignition cycle. */
    static final long WELCOME_MIN_OFF_MS = 15000L;

    /** Coalesce simultaneous boot / sleep / screen / OEM LCD wake signals into a single ignition cycle. */
    static final long WELCOME_COALESCE_MS = 10000L;

    /** Retained constant for legacy callers; ordinary reconnect pauses must NOT replay without an ignition cycle. */
    static final long WELCOME_REPEAT_MS = 300000L;

    static boolean isGenuineIgnitionOff(long offMs) {
        return offMs >= WELCOME_MIN_OFF_MS;
    }

    /**
     * True once per genuine vehicle ignition cycle:
     * - A new cold boot (kernel boot_id changed), OR
     * - A genuine ignition wake-up recorded by CarStart (deep sleep, screen-off >=15s, or OEM LCD off->on >=15s)
     *   whose timestamp is newer than the last played animation.
     * Ordinary AA/Wi-Fi reconnections or app switches (even after 5+ minutes of continuous driving) NEVER replay.
     */
    static boolean welcomeDue(int mode, String boot, String playedBoot, long playedAt, long startedAt, long pauseMs, boolean moving) {
        if (mode == WELCOME_OFF || moving) return false;
        boolean otherBoot = boot != null && !boot.isEmpty() && !boot.equals(playedBoot);
        if (otherBoot) return true;
        return startedAt > 0L && startedAt > playedAt;
    }

    /** True when an existing live overlay can be upgraded in-place on aa.overlay.VIDEO without tearing down WelcomeLayer. */
    static boolean shouldUpgradeOverlayInPlace(boolean hasContainer, boolean testMode, boolean destroyed) {
        return hasContainer && !testMode && !destroyed;
    }

    /**
     * Detects Honda/Acura priority vehicle safety & camera windows (reverse camera, multi-view camera,
     * system warnings, OEM disclaimers) that must NEVER be obstructed by the welcome animation.
     */
    static boolean isOemPriorityPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String p = pkg.toLowerCase(java.util.Locale.US);
        return p.contains("rearcamera")
            || p.contains("rearview")
            || p.contains("multiviewcamera")
            || p.contains("camera") && p.startsWith("com.honda.")
            || p.contains("backupcam")
            || p.equals("com.honda.disclaimer")
            || p.equals("com.honda.safety")
            || p.contains("systemwarning")
            || p.contains("emergency");
    }

    static final int IDS_WIN_NONE = 0, IDS_WIN_DIALOG = 1, IDS_WIN_INDIVIDUAL = 2;

    /**
     * Classifies Acura IDS (Dynamic Mode) windows from Accessibility events:
     * - IDS_WIN_DIALOG: transient dial overlay (com.honda.ids.VehicleIDSDialog — already draws above Hackura)
     * - IDS_WIN_INDIVIDUAL: full-screen Individual Mode settings activity (com.honda.ids.PersonalIDSActivity —
     *   a normal Activity that would be hidden behind TYPE_SYSTEM_ERROR unless Hackura temporarily yields)
     */
    static int classifyIdsWindow(String pkg, String cls) {
        String p = pkg == null ? "" : pkg.trim();
        String c = cls == null ? "" : cls.trim();
        String cl = c.toLowerCase(java.util.Locale.US);
        if (cl.contains("personalids")) return IDS_WIN_INDIVIDUAL;
        if (!"com.honda.ids".equals(p)) return IDS_WIN_NONE;
        if (cl.contains("vehicleidsdialog") || cl.contains("dialog")) return IDS_WIN_DIALOG;
        return IDS_WIN_INDIVIDUAL;
    }

    static final int OEM_WIN_NONE = 0, OEM_WIN_TRANSIENT_DIALOG = 1, OEM_WIN_YIELD_INTERACTIVE = 2, OEM_WIN_SAFETY_PRIORITY = 3;

    /**
     * Classifies Acura/Honda OEM windows for overlay-yield coordination:
     * - OEM_WIN_SAFETY_PRIORITY: reverse/multi-view cameras, OEM disclaimers, system warnings (highest priority).
     * - OEM_WIN_TRANSIENT_DIALOG: Dynamic Mode dial animation (VehicleIDSDialog — quiet Hackura redraws).
     * - OEM_WIN_YIELD_INTERACTIVE: IDS Individual Settings + native comfort popups (lumbar, seat adjustment,
     *   bolster/thigh, seat memory, HVAC/climate, heated/ventilated seat overlays) that render below TYPE_SYSTEM_ERROR
     *   unless Hackura temporarily yields and restores when closed.
     * Strictly scoped to Honda/Acura/SystemUI packages; never matches third-party apps, PackageInstaller,
     * StatusBar, VolumeDialog, Keyguard, USB dialogs, or TJBALauncher.
     */
    static int classifyOemWindow(String pkg, String cls) {
        String p = pkg == null ? "" : pkg.trim();
        String c = cls == null ? "" : cls.trim();
        if (p.isEmpty() && c.isEmpty()) return OEM_WIN_NONE;
        if ("com.android.packageinstaller".equals(p)) return OEM_WIN_NONE;
        if (isOemPriorityPackage(p)) return OEM_WIN_SAFETY_PRIORITY;
        int ids = classifyIdsWindow(p, c);
        if (ids == IDS_WIN_INDIVIDUAL) return OEM_WIN_YIELD_INTERACTIVE;
        if (ids == IDS_WIN_DIALOG) return OEM_WIN_TRANSIENT_DIALOG;

        String pl = p.toLowerCase(java.util.Locale.US);
        String cl = c.toLowerCase(java.util.Locale.US);
        boolean trustedOemPkg = pl.startsWith("com.honda.") || pl.startsWith("com.acura.") || "com.android.systemui".equals(pl);
        if (!trustedOemPkg) return OEM_WIN_NONE;
        if ("com.honda.tjba.launcher".equals(pl)
                || "com.honda.androidauto.projection.sink".equals(pl)
                || "com.honda.carplay".equals(pl)) return OEM_WIN_NONE;
        // Never yield for persistent SystemUI chrome, volume HUD, USB dialogs (handled separately), or notifications
        if ("com.android.systemui".equals(pl)) {
            if (cl.isEmpty() || cl.contains("statusbar") || cl.contains("navigationbar")
                    || cl.contains("keyguard") || cl.contains("volume") || cl.contains("toast")
                    || cl.contains("usb") || cl.contains("notification") || cl.contains("recents")) {
                return OEM_WIN_NONE;
            }
        }
        if (isOemComfortPopupMatch(pl, cl)) return OEM_WIN_YIELD_INTERACTIVE;
        return OEM_WIN_NONE;
    }

    /** True when a playback report adds nothing to the last one sent: same state, and the position moved with the clock. */
    static boolean samePlayback(int sentState, int sentSeconds, long sinceMs, int state, int seconds, boolean playing) {
        if (state != sentState || sinceMs < 0L || sinceMs >= 5000L) return false;
        long expected = sentSeconds + (playing ? Math.round(sinceMs / 1000d) : 0L);
        return Math.abs(seconds - expected) <= 1L;
    }

    /** Matches OEM seat/lumbar/bolster/memory/HVAC/climate/heated-ventilated seat popups under trusted Honda/Acura/SystemUI packages. */
    static boolean isOemComfortPopupMatch(String pkgLower, String clsLower) {
        String combined = (pkgLower == null ? "" : pkgLower) + " " + (clsLower == null ? "" : clsLower);
        return combined.contains("lumbar")
            || combined.contains("bolster")
            || combined.contains("seatadjust")
            || combined.contains("seat_adjust")
            || combined.contains("seatmemory")
            || combined.contains("seat_memory")
            || combined.contains("memoryseat")
            || combined.contains("seatheat")
            || combined.contains("seatvent")
            || combined.contains("seatclimate")
            || combined.contains("heatedseat")
            || combined.contains("ventilatedseat")
            || combined.contains("driverposition")
            || combined.contains("massage")
            || (combined.contains("seat") && (combined.contains("popup") || combined.contains("dialog")
                || combined.contains("overlay") || combined.contains("panel") || combined.contains("activity")
                || combined.contains("control") || combined.contains("comfort") || combined.contains("thigh")))
            || combined.contains("hvac")
            || combined.contains("climate")
            || combined.contains("aircon");
    }

    static final int SEAT_DRIVER = 1, SEAT_PASSENGER = 2;

    /**
     * Seat adjustment popup named in Acura's LCD_STATUS_CHANGED notice, 0 for anything else. The notice is needed
     * because SystemUI draws the popup as a plain android.app.Dialog: its window event never says "seat".
     */
    static int seatPopup(String source) {
        if (source == null) return 0;
        if (source.endsWith(".HondaSeatDriverDialog")) return SEAT_DRIVER;
        return source.endsWith(".HondaBZoneSeatCard") ? SEAT_PASSENGER : 0;
    }

    /** Parsed Cockpit Menu option command ("action" or "action:arg") that never throws NumberFormatException. */
    static final class OptionCommand {
        final String action;
        final String arg;
        final int intValue;
        final boolean hasArg;
        final boolean hasIntValue;

        OptionCommand(String action, String arg, int intValue, boolean hasArg, boolean hasIntValue) {
            this.action = action;
            this.arg = arg;
            this.intValue = intValue;
            this.hasArg = hasArg;
            this.hasIntValue = hasIntValue;
        }
    }

    /**
     * Safely parses Cockpit Menu commands like "tour:all", "tour:layout", "qa_toggle:connect", "theme:3", or "close".
     * Never throws NumberFormatException on non-numeric string arguments.
     */
    static OptionCommand parseOptionCommand(String command) {
        if (command == null || command.isEmpty()) {
            return new OptionCommand("", "", 0, false, false);
        }
        int sep = command.indexOf(':');
        if (sep < 0) {
            return new OptionCommand(command, "", 0, false, false);
        }
        String action = command.substring(0, sep);
        String arg = command.substring(sep + 1);
        int parsed = 0;
        boolean hasInt = false;
        if (!arg.isEmpty()) {
            try {
                parsed = Integer.parseInt(arg);
                hasInt = true;
            } catch (NumberFormatException ignored) {
                parsed = 0;
                hasInt = false;
            }
        }
        return new OptionCommand(action, arg, parsed, true, hasInt);
    }

    /** True for transient system UI overlays (volume/toasts) that must not prematurely end an OEM IDS yield. */
    static boolean isTransientSystemPackage(String pkg) {
        return "com.android.systemui".equals(pkg) || "android".equals(pkg);
    }

    static final int USB_ACT_IGNORE = 0, USB_ACT_YIELD_MANUAL = 1, USB_ACT_TICK_CHECKBOX = 2, USB_ACT_CLICK_OK = 3;
    static final int USB_MAX_CHECKBOX_TRIES = 3;

    /**
     * Matches Android 5.1.1 SystemUI USB authorization/confirm dialogs:
     * - UsbPermissionActivity ("Allow the app Hackura to access the USB device?")
     * - UsbConfirmActivity ("Open Hackura when this USB device is connected?" + "Use by default")
     * - UsbResolverActivity (chooser if another app matches)
     * - android.app.Dialog emitted by com.android.systemui AlertActivity
     * Never matches PackageInstaller or non-SystemUI packages.
     */
    static boolean isSystemUiUsbDialogClass(String pkg, String cls) {
        String p = pkg == null ? "" : pkg.trim();
        String c = cls == null ? "" : cls.trim();
        if (!"com.android.systemui".equals(p)) return false;
        return "com.android.systemui.usb.UsbPermissionActivity".equals(c)
            || "com.android.systemui.usb.UsbConfirmActivity".equals(c)
            || "com.android.systemui.usb.UsbResolverActivity".equals(c)
            || "android.app.Dialog".equals(c);
    }

    /**
     * Two-phase USB dialog authorization policy:
     * 1) Never clicks a dialog that doesn't explicitly contain "USB" + Hackura's label.
     * 2) If Remember Phone is ON and the checkbox is unchecked, ticks the checkbox FIRST and waits
     *    for SystemUI to commit isChecked()==true before clicking OK (so usb_device_manager.xml persists).
     * 3) If auto-accept is not allowed (e.g. setup mode without a configured main device) or checkbox
     *    cannot be verified checked after USB_MAX_CHECKBOX_TRIES, yields cleanly for manual user confirmation.
     */
    static int nextUsbDialogAction(boolean namesHackura, boolean hasUsbText, boolean autoAcceptAllowed,
                                   boolean rememberPhone, boolean hasCheckbox, boolean checkboxChecked,
                                   int checkboxAttempts) {
        if (!namesHackura || !hasUsbText) return USB_ACT_IGNORE;
        if (!autoAcceptAllowed) return USB_ACT_YIELD_MANUAL;
        if (rememberPhone && hasCheckbox && !checkboxChecked) {
            if (checkboxAttempts < USB_MAX_CHECKBOX_TRIES) return USB_ACT_TICK_CHECKBOX;
            return USB_ACT_YIELD_MANUAL;
        }
        return USB_ACT_CLICK_OK;
    }

    /**
     * Pure state machine governing temporary overlay yield for native Acura OEM IDS Individual Settings
     * (without terminating Android Auto, media playback, or Standby) and automatic session restore on close.
     */
    static final class OemYieldState {
        private boolean yielded;
        private String pkg = "";
        private long yieldedAtMs;

        boolean isYielded() { return yielded; }
        String yieldedPkg() { return pkg; }
        long yieldedAtMs() { return yieldedAtMs; }

        /** Begins temporary yield only when Hackura is currently visible and not manually minimized. */
        boolean beginYield(String targetPkg, boolean overlayVisible, boolean alreadyMinimized, long nowMs) {
            if (!overlayVisible || alreadyMinimized || yielded) return false;
            yielded = true;
            pkg = targetPkg == null ? "" : targetPkg;
            yieldedAtMs = nowMs;
            return true;
        }

        /** User explicitly pressed physical Home while yielded -> cancel auto-restore so Honda Home stays up. */
        boolean onUserHome() {
            if (!yielded) return false;
            reset();
            return true;
        }

        /** Evaluates a foreground window change while yielded; returns true when Hackura should auto-restore. */
        boolean shouldRestoreOnWindow(String nextPkg, String nextCls, boolean homePressed) {
            if (!yielded) return false;
            if (homePressed) {
                reset();
                return false;
            }
            if (nextPkg == null || nextPkg.isEmpty()) return false;
            int oemKind = classifyOemWindow(nextPkg, nextCls);
            if (oemKind == OEM_WIN_YIELD_INTERACTIVE || oemKind == OEM_WIN_SAFETY_PRIORITY || oemKind == OEM_WIN_TRANSIENT_DIALOG) {
                return false;
            }
            if (isTransientSystemPackage(nextPkg) || isOemPriorityPackage(nextPkg)) return false;
            reset();
            return true;
        }

        /** Evaluates window-list polling while yielded; returns true once IDS activity disappears safely. */
        boolean shouldRestoreWhenAbsent(boolean idsWindowPresent, boolean oemPriorityPresent) {
            if (!yielded || idsWindowPresent || oemPriorityPresent) return false;
            reset();
            return true;
        }

        void reset() {
            yielded = false;
            pkg = "";
            yieldedAtMs = 0L;
        }
    }

    static int normalizeClockStyle(int mode) {
        return (mode < 0 || mode > 6) ? 0 : mode;
    }

    /** 0=Quick, 1=Trip, 2=Status, 3=Clean, 4=Speed (Digital Speedometer). */
    static int normalizeWidgetMode(int mode) {
        return (mode < 0 || mode > 4) ? 0 : mode;
    }

    /** Converts GPS speed (m/s) to rounded MPH or KM/H, suppressing parked GPS jitter below 0.5 m/s. */
    static int speedDisplay(float metersPerSecond, boolean kmh) {
        if (metersPerSecond < 0.5f || Float.isNaN(metersPerSecond) || Float.isInfinite(metersPerSecond)) return 0;
        return Math.round(metersPerSecond * (kmh ? 3.6f : 2.2369363f));
    }

    private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    /** Maps a bearing in degrees to an 8-point compass direction. */
    static String compassHeading(float bearingDegrees) {
        if (Float.isNaN(bearingDegrees) || Float.isInfinite(bearingDegrees)) return "--";
        float norm = ((bearingDegrees % 360f) + 360f) % 360f;
        return COMPASS[((int) Math.floor((norm + 22.5f) / 45f)) & 7];
    }

    /** 0 = Standard, 1 = Large, 2 = Extra Large (for far-dash readability). */
    static int normalizeTextSize(int mode) {
        return (mode < 0 || mode > 2) ? 0 : mode;
    }

    /** 0 = Off (stock compass), 1 = Digital, 2 = Sport Arc, 3 = 0-60 Timer, 4 = Speed + Clock. */
    static int normalizeClusterMode(int mode) {
        return (mode < 0 || mode > 4) ? 0 : mode;
    }

    /** 0 = Auto (rotates Time / Max Spd / Altitude / Drive), 1 = Time, 2 = Max Speed, 3 = Altitude, 4 = Compass only. */
    static int normalizeClusterTop(int mode) {
        return (mode < 0 || mode > 4) ? 0 : mode;
    }

    /** Resolves Auto mode (0) into a rotating concrete slot (1=Time, 2=Max, 3=Alt, 4=Drive) every 6 seconds. */
    static int effectiveClusterTop(int topMode, long elapsedMs, boolean hasAlt, int maxSpeed) {
        int m = normalizeClusterTop(topMode);
        if (m != 0) return m;
        int phase = (int) ((Math.max(0L, elapsedMs) / 6000L) % 4L);
        if (phase == 0) return 1; // Compass + Time
        if (phase == 1) return maxSpeed > 0 ? 2 : 1; // Max Speed (skip if still 0)
        if (phase == 2) return hasAlt ? 3 : 5; // Altitude (fallback Drive Time if no alt)
        return 5; // Drive Time
    }

    private static final String[] COMPASS_FULL = {
        "NORTH", "NORTH EAST", "EAST", "SOUTH EAST", "SOUTH", "SOUTH WEST", "WEST", "NORTH WEST"
    };

    /** Full cardinal name (<= 10 chars) for clean Compass-only MID mode. */
    static String compassFull(float bearingDegrees) {
        if (Float.isNaN(bearingDegrees) || Float.isInfinite(bearingDegrees)) return "MOVING";
        float norm = ((bearingDegrees % 360f) + 360f) % 360f;
        return COMPASS_FULL[((int) Math.floor((norm + 22.5f) / 45f)) & 7];
    }

    /** Formats a 0-60 MPH (or 0-100 KM/H) run time in seconds, e.g. "5.8s". */
    static String formatSprintTime(long ms) {
        if (ms <= 0L) return "--";
        long tenths = Math.round(ms / 100.0);
        return (tenths / 10L) + "." + (tenths % 10L) + "s";
    }

    /**
     * Top OEM MID line (kept <= 14 chars so the RDX CombiMeter never clips the last letter).
     * Never wastes space on branding; shows actionable driving info (Auto-cycling or pinned stat, or 0-60 sprint).
     */
    static String clusterTopLine(int topMode, int gaugeMode, int speedVal, int maxSpeed, boolean kmh,
                                 boolean hasFix, float bearingDegrees, boolean hasAlt, double altitudeMeters,
                                 String shortTime, long driveElapsedMs, boolean sprintRunning, long sprintElapsedMs, long bestSprintMs) {
        if (!hasFix) return "GPS WAITING";
        // Mode 3 (0-60 Timer) prioritizes live sprint timer / best run on the top line
        if (gaugeMode == 3) {
            if (sprintRunning) return (kmh ? "0-100 " : "0-60 ") + formatSprintTime(sprintElapsedMs);
            if (bestSprintMs > 0L) return "BEST " + formatSprintTime(bestSprintMs);
            return speedVal <= 0 ? (kmh ? "READY 0-100" : "READY 0-60") : "STOP TO ARM";
        }
        int slot = effectiveClusterTop(topMode, driveElapsedMs, hasAlt, maxSpeed);
        String dir = speedVal <= 0 ? "PARKED" : compassHeading(bearingDegrees);
        String clock = shortTime == null ? "" : shortTime.trim();
        if (slot == 1) { // Compass + Time
            if (speedVal <= 0) return clock.isEmpty() ? "PARKED" : ("PARKED " + clock);
            if (clock.isEmpty()) return compassFull(bearingDegrees);
            return ("--".equals(dir) ? clock : (dir + " \u00B7 " + clock));
        }
        if (slot == 2) { // Max Speed
            if (speedVal <= 0) return maxSpeed > 0 ? ("MAX " + maxSpeed + (kmh ? " KM/H" : " MPH")) : "PARKED";
            return ("--".equals(dir) ? "" : (dir + " \u00B7 ")) + "MAX " + maxSpeed;
        }
        if (slot == 3) { // Altitude
            if (!hasAlt) return speedVal <= 0 ? "PARKED" : compassFull(bearingDegrees);
            long alt = kmh ? Math.round(altitudeMeters) : Math.round(altitudeMeters * 3.28084d);
            String altStr = alt + (kmh ? " M" : " FT");
            if (speedVal <= 0) return "ALT " + altStr;
            return ("--".equals(dir) ? "ALT " : (dir + " \u00B7 ")) + altStr;
        }
        if (slot == 5) { // Drive Time (part of Auto rotation)
            String dt = formatDriveTime(driveElapsedMs);
            if (speedVal <= 0) return "TRIP " + dt;
            return ("--".equals(dir) ? "TRIP " : (dir + " \u00B7 ")) + dt;
        }
        // slot == 4: Compass only
        return speedVal <= 0 ? "PARKED" : compassFull(bearingDegrees);
    }

    /** Arc fill percentage (0..100): in 0-60 Timer mode fills 0..60 MPH (or 0..100 KM/H); otherwise 0..120 MPH (or 0..200 KM/H). */
    static int clusterSpeedPercent(int speedVal, boolean kmh, boolean sprintMode) {
        int cap = sprintMode ? (kmh ? 100 : 60) : (kmh ? 200 : 120);
        if (speedVal <= 0) return 0;
        return Math.min(100, Math.round(speedVal * 100f / cap));
    }

    /** Launcher body, app card, greeting, and widget text scale. */
    static float textScale(int mode) {
        int m = normalizeTextSize(mode);
        return m == 2 ? 1.42f : (m == 1 ? 1.22f : 1.0f);
    }

    /** Tighter scale for Cockpit Menu rows, dock pills, and multi-column controls so nothing clips. */
    static float menuTextScale(int mode) {
        int m = normalizeTextSize(mode);
        return m == 2 ? 1.28f : (m == 1 ? 1.15f : 1.0f);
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

    static final int LAYOUT_FIXED = 0, LAYOUT_ADAPTIVE = 1;
    static final int FIXED_PER_PAGE = 8;
    static final int ADAPTIVE_PER_PAGE = 6;
    static final int STAGE_WIDTH = 1362;
    static final int STAGE_HEIGHT = 558;
    static final int STAGE_GAP = 22;

    /** 0 = Fixed (classic 4x2, 8 per page), 1 = Adaptive (dynamic 1..6 per page). */
    static int normalizeLayoutMode(int mode) {
        return mode == LAYOUT_ADAPTIVE ? LAYOUT_ADAPTIVE : LAYOUT_FIXED;
    }

    static int appsPerPage(int layoutMode) {
        return normalizeLayoutMode(layoutMode) == LAYOUT_ADAPTIVE ? ADAPTIVE_PER_PAGE : FIXED_PER_PAGE;
    }

    static int pageCount(int appCount) {
        return pageCount(appCount, LAYOUT_FIXED);
    }

    static int pageCount(int appCount, int layoutMode) {
        int per = appsPerPage(layoutMode);
        return Math.max(1, (Math.max(0, appCount) + per - 1) / per);
    }

    /** Number of visible apps on a 0-based page index (0 when totalApps <= 0). */
    static int pageAppCount(int totalApps, int pageIndex, int layoutMode) {
        if (totalApps <= 0) return 0;
        int per = appsPerPage(layoutMode);
        int start = Math.max(0, pageIndex) * per;
        if (start >= totalApps) return 0;
        return Math.min(per, totalApps - start);
    }

    /** Exact rectangle for one app panel inside a stage page (pixels at 1920x720 or preview canvas). */
    static final class PanelSlot {
        final int x, y, width, height;
        final boolean expanded;
        PanelSlot(int x, int y, int width, int height, boolean expanded) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.expanded = expanded;
        }
    }

    /**
     * Computes exact panel rectangles for 0..6 apps on one Adaptive page (stageW x stageH, spacing gap):
     * - 0 apps: empty array (caller renders clean empty state with Manage Apps action).
     * - 1 app:  fills full available app panel area.
     * - 2 apps: two large full-height panels side by side.
     * - 3 apps: two top panels + final panel expanding across the full bottom row.
     * - 4 apps: 2 columns x 2 rows with larger panels.
     * - 5 apps: three top panels + bottom-left panel + final panel expanding to fill remaining row space.
     * - 6 apps: 3 columns x 2 rows.
     */
    static PanelSlot[] adaptiveSlots(int countOnPage, int stageW, int stageH, int gap) {
        if (countOnPage <= 0 || stageW <= 0 || stageH <= 0) return new PanelSlot[0];
        int n = Math.min(countOnPage, ADAPTIVE_PER_PAGE);
        int g = Math.max(0, gap);
        int rowH0 = (stageH - g) / 2;
        int rowH1 = stageH - g - rowH0;
        int rowY1 = rowH0 + g;

        int col2W0 = (stageW - g) / 2;
        int col2W1 = stageW - g - col2W0;
        int col2X1 = col2W0 + g;

        int col3W0 = (stageW - 2 * g) / 3;
        int col3W1 = col3W0;
        int col3W2 = stageW - 2 * g - col3W0 - col3W1;
        int col3X1 = col3W0 + g;
        int col3X2 = col3X1 + col3W1 + g;

        switch (n) {
            case 1:
                return new PanelSlot[] {
                    new PanelSlot(0, 0, stageW, stageH, true)
                };
            case 2:
                return new PanelSlot[] {
                    new PanelSlot(0, 0, col2W0, stageH, true),
                    new PanelSlot(col2X1, 0, col2W1, stageH, true)
                };
            case 3:
                return new PanelSlot[] {
                    new PanelSlot(0, 0, col2W0, rowH0, false),
                    new PanelSlot(col2X1, 0, col2W1, rowH0, false),
                    new PanelSlot(0, rowY1, stageW, rowH1, true)
                };
            case 4:
                return new PanelSlot[] {
                    new PanelSlot(0, 0, col2W0, rowH0, false),
                    new PanelSlot(col2X1, 0, col2W1, rowH0, false),
                    new PanelSlot(0, rowY1, col2W0, rowH1, false),
                    new PanelSlot(col2X1, rowY1, col2W1, rowH1, false)
                };
            case 5:
                return new PanelSlot[] {
                    new PanelSlot(0, 0, col3W0, rowH0, false),
                    new PanelSlot(col3X1, 0, col3W1, rowH0, false),
                    new PanelSlot(col3X2, 0, col3W2, rowH0, false),
                    new PanelSlot(0, rowY1, col3W0, rowH1, false),
                    new PanelSlot(col3X1, rowY1, stageW - col3X1, rowH1, true)
                };
            default: // 6
                return new PanelSlot[] {
                    new PanelSlot(0, 0, col3W0, rowH0, false),
                    new PanelSlot(col3X1, 0, col3W1, rowH0, false),
                    new PanelSlot(col3X2, 0, col3W2, rowH0, false),
                    new PanelSlot(0, rowY1, col3W0, rowH1, false),
                    new PanelSlot(col3X1, rowY1, col3W1, rowH1, false),
                    new PanelSlot(col3X2, rowY1, col3W2, rowH1, false)
                };
        }
    }

    /** Fixed 4x2 page geometry (column-major, matching classic Fixed layout) for previews and tests. */
    static PanelSlot[] fixedSlots(int countOnPage, int stageW, int stageH, int gap) {
        if (countOnPage <= 0 || stageW <= 0 || stageH <= 0) return new PanelSlot[0];
        int n = Math.min(countOnPage, FIXED_PER_PAGE);
        int g = Math.max(0, gap);
        int rowH0 = (stageH - g) / 2;
        int rowH1 = stageH - g - rowH0;
        int rowY1 = rowH0 + g;
        int colW = (stageW - 3 * g) / 4;
        PanelSlot[] out = new PanelSlot[n];
        for (int i = 0; i < n; i++) {
            int col = i / 2;
            int row = i % 2;
            int x = col * (colW + g);
            int w = (col == 3) ? (stageW - x) : colW;
            out[i] = new PanelSlot(x, row == 0 ? 0 : rowY1, w, row == 0 ? rowH0 : rowH1, false);
        }
        return out;
    }

    static final int PRESET_MINIMAL = 0;
    static final int PRESET_STANDARD = 1;
    static final int PRESET_FULL = 2;
    static final int PRESET_CUSTOM = 3;

    static final class PresetSpec {
        final int id;
        final String label;
        final int layoutMode;
        final int widgetMode;
        final int maxVisibleApps; // -1 = all apps visible

        PresetSpec(int id, String label, int layoutMode, int widgetMode, int maxVisibleApps) {
            this.id = id;
            this.label = label;
            this.layoutMode = layoutMode;
            this.widgetMode = widgetMode;
            this.maxVisibleApps = maxVisibleApps;
        }
    }

    static int normalizePreset(int preset) {
        return (preset >= PRESET_MINIMAL && preset <= PRESET_CUSTOM) ? preset : PRESET_FULL;
    }

    static PresetSpec presetSpec(int preset) {
        switch (normalizePreset(preset)) {
            case PRESET_MINIMAL:
                return new PresetSpec(PRESET_MINIMAL, "Minimal", LAYOUT_ADAPTIVE, 3, 4);
            case PRESET_STANDARD:
                return new PresetSpec(PRESET_STANDARD, "Standard", LAYOUT_ADAPTIVE, 0, 6);
            case PRESET_FULL:
                return new PresetSpec(PRESET_FULL, "Full", LAYOUT_FIXED, 0, -1);
            default:
                return new PresetSpec(PRESET_CUSTOM, "Custom", LAYOUT_ADAPTIVE, 0, -1);
        }
    }

    static int nextBuiltInPreset(int currentPreset) {
        int cur = normalizePreset(currentPreset);
        if (cur == PRESET_MINIMAL) return PRESET_STANDARD;
        if (cur == PRESET_STANDARD) return PRESET_FULL;
        return PRESET_MINIMAL;
    }

    /** Returns the ordered set of app IDs to hide when applying a built-in preset (Minimal=top 4, Standard=top 6, Full=all). */
    static java.util.Set<String> hiddenForPreset(int preset, java.util.List<String> orderedAppIds) {
        java.util.Set<String> out = new java.util.LinkedHashSet<String>();
        PresetSpec spec = presetSpec(preset);
        if (spec.maxVisibleApps < 0 || orderedAppIds == null) return out;
        for (int i = spec.maxVisibleApps; i < orderedAppIds.size(); i++) {
            String id = orderedAppIds.get(i);
            if (id != null && !id.isEmpty()) out.add(id);
        }
        return out;
    }

    /** Detects whether the current (layoutMode, widgetMode, hiddenIds) matches Minimal, Standard, Full, or Custom. */
    static int detectPreset(int layoutMode, int widgetMode, java.util.Set<String> hiddenIds, java.util.List<String> orderedAppIds) {
        int lm = normalizeLayoutMode(layoutMode);
        java.util.Set<String> h = hiddenIds != null ? hiddenIds : new java.util.LinkedHashSet<String>();
        for (int p = PRESET_MINIMAL; p <= PRESET_FULL; p++) {
            PresetSpec spec = presetSpec(p);
            if (spec.layoutMode == lm && spec.widgetMode == widgetMode
                && hiddenForPreset(p, orderedAppIds).equals(h)) {
                return p;
            }
        }
        return PRESET_CUSTOM;
    }

    static int clampPage(int page, int totalPages) {
        return Math.max(0, Math.min(Math.max(1, totalPages) - 1, page));
    }

    static final int VOL_HUD_PILL = 0, VOL_HUD_COMPACT = 1, VOL_HUD_BOTTOM = 2;

    /** 0 = Precision Pill (top), 1 = Compact Slim (top), 2 = Bottom Bar. */
    static int normalizeVolumeHudStyle(int mode) {
        return (mode >= VOL_HUD_PILL && mode <= VOL_HUD_BOTTOM) ? mode : VOL_HUD_PILL;
    }

    /**
     * Exact preference keys reset by "Reset to Default" for each of the 6 Cockpit Menu categories:
     * 0=Appearance, 1=Home & Layout, 2=Cluster & Sport, 3=Apps & Media, 4=Controls, 5=System.
     * NEVER includes driver profiles, driver names, saved wallpaper files, synced phone config, or pairings.
     */
    static String[] categoryResetKeys(int category) {
        switch (category) {
            case 0: return new String[] { "local_theme_override", "ids_theme_sync", "auto_day_night", "dim", "text_size", "vol_hud_style", "wall", "entrance" };
            case 1: return new String[] { "clock_style", "analog", "hours", "date", "widget", "side", "layout_mode", "layout_preset", "local_boot_launcher" };
            case 2: return new String[] { "cluster_mid", "cluster_np_style", "cluster_top", "speed_kmh", "cluster_trip", "cluster_nav_speed", "cluster_nav_view", "cluster_map_shift", "cluster_map_zoom", "cluster_gauge_shift", "g_axes" };
            case 3: return new String[] { "order", "favorites", "hidden", "icons", "split_small", "gain" };
            case 4: return new String[] { "pointer_mode", "response", "cursor", "side_btn_mode", "switcher_timeout", "switcher_thumbs", "switcher_order", "smart_resume", "qa_hidden" };
            default: return new String[0];
        }
    }
}
