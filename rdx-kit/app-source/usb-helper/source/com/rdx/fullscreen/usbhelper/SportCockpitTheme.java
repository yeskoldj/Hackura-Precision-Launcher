package com.rdx.fullscreen.usbhelper;

/**
 * Pure Java 7 theme & auto Day/Night resolver for Native Sport Cockpit v1.
 * Maps verified Acura IDS Drive Modes (Snow / Comfort / Sport / Sport+) to tailored palettes
 * and validates OEM Solar Elevation with automatic fallback to lcd_service day/night state.
 */
public final class SportCockpitTheme {
    /** User-configurable Cockpit Menu toggles (default true on experimental build). */
    public static volatile boolean idsThemeSyncEnabled = true;
    public static volatile boolean autoDayNightEnabled = true;

    public final int idsMode;
    public final boolean night;
    public final String dayNightSource; // "SOLAR" or "LCD"
    public final int accent;
    public final int accentGlow;
    public final int surfaceBg;
    public final int cardBg;
    public final int textPrimary;
    public final int textMuted;
    public final int trackBg;

    private SportCockpitTheme(int idsMode, boolean night, String dayNightSource,
            int accent, int accentGlow, int surfaceBg, int cardBg,
            int textPrimary, int textMuted, int trackBg) {
        this.idsMode = idsMode;
        this.night = night;
        this.dayNightSource = dayNightSource;
        this.accent = accent;
        this.accentGlow = accentGlow;
        this.surfaceBg = surfaceBg;
        this.cardBg = cardBg;
        this.textPrimary = textPrimary;
        this.textMuted = textMuted;
        this.trackBg = trackBg;
    }

    /**
     * Resolves Day/Night state: prefers validated OEM Solar Elevation (reliable=true, fresh)
     * with hysteresis (<= -3 deg = night, >= +2 deg = day), falling back cleanly to lcd_service.
     */
    public static boolean resolveNight(TelemetryBus bus, long nowMs, boolean lcdNightFallback, boolean prevNight) {
        TelemetrySample solar = bus.resolveReal(TelemetrySample.CH_SOLAR_ELEVATION, nowMs);
        if (solar.isUsable(nowMs) && solar.value2 >= 0.5d) {
            if (solar.value <= -3.0d) return true;
            if (solar.value >= 2.0d) return false;
            return prevNight;
        }
        TelemetrySample lcd = bus.resolveReal(TelemetrySample.CH_LCD_STATE, nowMs);
        if (lcd.isUsable(nowMs)) {
            int st = (int) Math.round(lcd.value);
            if (st == NightModeWatcher.DAY) return false;
            if (st == NightModeWatcher.NIGHT) return true;
        }
        return lcdNightFallback;
    }

    public static String resolveDayNightSource(TelemetryBus bus, long nowMs) {
        TelemetrySample solar = bus.resolveReal(TelemetrySample.CH_SOLAR_ELEVATION, nowMs);
        if (solar.isUsable(nowMs) && solar.value2 >= 0.5d) return "SOLAR";
        return "LCD";
    }

    public static int accentForIdsMode(int idsMode, int fallbackAccent) {
        switch (idsMode) {
            case TelemetrySample.IDS_SNOW:       return 0xFF38BDF8; // Ice Cyan
            case TelemetrySample.IDS_COMFORT:    return 0xFF3B82F6; // Precision Blue
            case TelemetrySample.IDS_SPORT:      return 0xFFF97316; // Performance Amber-Crimson
            case TelemetrySample.IDS_SPORT_PLUS: return 0xFFFF0033; // Type-S Racing Red
            default:                             return fallbackAccent != 0 ? fallbackAccent : 0xFFFF0033;
        }
    }

    /** Launcher color for each drive mode; null keeps the driver's own color. */
    public static String launcherThemeForIdsMode(int idsMode) {
        switch (idsMode) {
            case TelemetrySample.IDS_SNOW:       return "stealth_mono";
            case TelemetrySample.IDS_COMFORT:    return "midnight_blue";
            case TelemetrySample.IDS_SPORT:      return "amber_sport";
            case TelemetrySample.IDS_SPORT_PLUS: return "acura_precision";
            default:                             return null;
        }
    }

    public static SportCockpitTheme resolve(TelemetryBus bus, long nowMs,
            int fallbackAccent, boolean lcdNightFallback, boolean prevNight) {
        TelemetrySample ids = bus.resolveReal(TelemetrySample.CH_IDS_MODE, nowMs);
        int mode = ids.isUsable(nowMs) ? (int) Math.round(ids.value) : TelemetrySample.IDS_UNKNOWN;
        boolean night = autoDayNightEnabled ? resolveNight(bus, nowMs, lcdNightFallback, prevNight) : true;
        String src = autoDayNightEnabled ? resolveDayNightSource(bus, nowMs) : "MANUAL";

        int accent = idsThemeSyncEnabled
            ? accentForIdsMode(mode, fallbackAccent)
            : (fallbackAccent != 0 ? fallbackAccent : 0xFFFF0033);
        int glow = (accent & 0x00FFFFFF) | 0x55000000;
        if (night) {
            return new SportCockpitTheme(mode, true, src, accent, glow,
                0xFF070A10, 0xFF101622, 0xFFF8FAFC, 0xFF94A3B8, 0xFF232B3A);
        } else {
            // High-legibility daylight automotive cockpit palette (dark contrast cards avoid glare washout)
            return new SportCockpitTheme(mode, false, src, accent, glow,
                0xFF121824, 0xFF1B2434, 0xFFFFFFFF, 0xFFCBD5E1, 0xFF334155);
        }
    }
}
