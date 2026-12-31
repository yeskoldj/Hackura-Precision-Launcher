package com.rdx.fullscreen.usbhelper;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.util.Locale;

/**
 * Sport Cockpit v1 Instrument Cluster (MID) Renderer for channel 0x0c.
 *
 * Renders 1:1 native 120x120 square ARGB_8888 frames matching the Acura RDX CombiMeter's
 * exact physical slot aspect ratio (eliminating the 50% horizontal downscale blur of 240x120),
 * delivering identical pixel sharpness to the production Digital & Sport Arc gauges.
 *
 *  - Modes 5..7 render 100% real $0 vehicle/GPS telemetry only (no simulated engine mode).
 *  - NEVER overrides active Google Maps / Waze turn-by-turn navigation (caller checks navActive first).
 */
public final class SportCockpitMidRenderer {
    /** Extended Cluster MID modes (1..4 standard production gauges; 5..7 Sport Cockpit v1 100% real data). */
    public static final int MID_SPORT_G_SPEED = 5;   // Bold Digital Speed + Live Horizontal G-Bar (120x120 1:1)
    public static final int MID_G_RADAR_PRO = 6;     // Full-Size 120x120 G-Meter Radar + Bold Peak/Live G Readout
    public static final int MID_IDS_PERF_BAR = 7;    // IDS Drive Mode Pill + Giant Digital Speed + Perf Bar (120x120 1:1)

    private static final int SIZE = 120;
    private static final Typeface CONDENSED_BOLD = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint STROKE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint TEXT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF TMP = new RectF();
    static {
        STROKE.setStyle(Paint.Style.STROKE);
        TEXT.setTypeface(CONDENSED_BOLD);
        TEXT.setTextAlign(Paint.Align.CENTER);
    }

    private SportCockpitMidRenderer() { }

    /**
     * Pure frame signature for dirty-checking Sport MID frames so HondaNavBridge skips
     * redundant Binder/Bitmap/PNG work when speed, G-forces, IDS mode, and heading are unchanged.
     * Must mirror everything the renderers actually display: G values at hundredths (the two-decimal
     * readouts), the 0.05G PK-label switch, the 0.50G label color switch, and the 0.65G bar color
     * switch, so no visible change can hide behind an unchanged signature.
     */
    public static String sportFrameSignature(int mode, TelemetryBus bus, long nowMs,
            int gpsSpeedDisplay, boolean kmh, int fallbackAccent, boolean lcdNightFallback) {
        SportCockpitTheme theme = SportCockpitTheme.resolve(bus, nowMs, fallbackAccent, lcdNightFallback, true);
        TelemetrySample rawG = bus.resolveReal(TelemetrySample.CH_G_FORCE, nowMs);
        boolean gLive = rawG.isUsable(nowMs);
        double[] visG = gLive ? bus.sampleVisualG(nowMs) : new double[] { 0d, 0d };
        double totalG = gLive ? Math.hypot(rawG.value, rawG.value2) : 0d;
        double peakG = bus.getPeakTotalG();
        TelemetrySample bear = bus.resolveReal(TelemetrySample.CH_BEARING_DEG, nowMs);
        String dir = bear.isUsable(nowMs) ? CockpitLogic.compassHeading((float) bear.value) : "";
        return mode + "|" + Math.max(0, gpsSpeedDisplay) + "|" + (kmh ? 1 : 0)
            + "|" + theme.idsMode + "|" + theme.accent + "|" + (gLive ? 1 : 0)
            + "|" + Math.round(visG[0] * 100d) + "|" + Math.round(visG[1] * 100d)
            + "|" + Math.round(totalG * 100d) + "|" + Math.round(peakG * 100d)
            + "|" + (totalG >= 0.05d ? 1 : 0) + "|" + (totalG >= 0.50d ? 1 : 0)
            + "|" + (Math.abs(visG[0]) >= 0.65d ? 1 : 0) + "|" + dir;
    }

    public static synchronized Bitmap render(int mode, TelemetryBus bus, long nowMs,
            int gpsSpeedDisplay, boolean kmh, int fallbackAccent,
            boolean lcdNightFallback, boolean allowSimulated) {
        SportCockpitTheme theme = SportCockpitTheme.resolve(bus, nowMs, fallbackAccent, lcdNightFallback, true);
        Bitmap bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.TRANSPARENT);

        if (mode == MID_G_RADAR_PRO) {
            drawGRadarPro(c, bus, nowMs, theme);
        } else if (mode == MID_IDS_PERF_BAR) {
            drawIdsPerfBar(c, bus, nowMs, gpsSpeedDisplay, kmh, theme);
        } else {
            drawSplitGSpeed(c, bus, nowMs, gpsSpeedDisplay, kmh, theme);
        }
        return bmp;
    }

    /** Mode 5: Giant Digital Speed + Bold Horizontal Live Lateral G-Meter Bar (120x120 1:1 crisp). */
    private static void drawSplitGSpeed(Canvas c, TelemetryBus bus, long nowMs,
            int speedVal, boolean kmh, SportCockpitTheme theme) {
        TelemetrySample rawG = bus.resolveReal(TelemetrySample.CH_G_FORCE, nowMs);
        boolean gLive = rawG.isUsable(nowMs);
        double[] visG = bus.sampleVisualG(nowMs);

        // Top subtle accent bar
        FILL.setColor(theme.accent);
        TMP.set(22f, 4f, 98f, 9f);
        c.drawRoundRect(TMP, 3f, 3f, FILL);

        // Big crisp digital speed
        String spTxt = String.valueOf(Math.max(0, speedVal));
        TEXT.setColor(Color.WHITE);
        TEXT.setTextSize(spTxt.length() >= 3 ? 44f : 52f);
        c.drawText(spTxt, 60f, 56f, TEXT);

        // Unit + live G total readout
        double totalG = gLive ? Math.hypot(rawG.value, rawG.value2) : 0d;
        TEXT.setColor(theme.accent);
        TEXT.setTextSize(16f);
        String sub = gLive
            ? ((kmh ? "KM/H" : "MPH") + String.format(Locale.US, " %.2fG", totalG))
            : (kmh ? "KM/H" : "MPH");
        c.drawText(sub, 60f, 76f, TEXT);

        // Thick horizontal lateral G-bar (-1.0G .. 0 .. +1.0G)
        FILL.setColor(0xFF283244);
        TMP.set(6f, 88f, 114f, 104f);
        c.drawRoundRect(TMP, 8f, 8f, FILL);

        // Center zero tick
        STROKE.setColor(0xFF94A3B8);
        STROKE.setStrokeWidth(2.5f);
        c.drawLine(60f, 85f, 60f, 107f, STROKE);

        if (gLive) {
            float norm = (float) Math.max(-1d, Math.min(1d, visG[0] / 1.0d));
            float gx = 60f + norm * 46f;
            FILL.setColor(Math.abs(norm) >= 0.65f ? 0xFFFF0033 : theme.accent);
            if (Math.abs(gx - 60f) >= 2f) {
                TMP.set(Math.min(60f, gx), 89f, Math.max(60f, gx), 103f);
                c.drawRoundRect(TMP, 6f, 6f, FILL);
            }
            FILL.setColor(Color.WHITE);
            c.drawCircle(gx, 96f, 5.5f, FILL);
        }

        // Peak G footer
        TEXT.setColor(0xFFCBD5E1);
        TEXT.setTextSize(13f);
        c.drawText(gLive ? String.format(Locale.US, "PEAK %.2fG", bus.getPeakTotalG()) : "G WAIT", 60f, 118f, TEXT);
    }

    /** Mode 6: Full-Size 120x120 G-Radar + Single Bold High-Contrast Readout (1:1 crisp). */
    private static void drawGRadarPro(Canvas c, TelemetryBus bus, long nowMs, SportCockpitTheme theme) {
        TelemetrySample rawG = bus.resolveReal(TelemetrySample.CH_G_FORCE, nowMs);
        boolean gLive = rawG.isUsable(nowMs);
        double[] visG = bus.sampleVisualG(nowMs);

        // Large 1:1 circular radar filling top 78% of the 120x120 slot
        drawMiniGRadar(c, 60f, 47f, 42f, visG[0], visG[1], gLive, bus.getPeakTotalG(), theme);

        // Single bold crisp bottom readout
        double totalG = gLive ? Math.hypot(rawG.value, rawG.value2) : 0d;
        double shownG = totalG >= 0.05d ? totalG : bus.getPeakTotalG();
        String label = !gLive ? "NO G"
            : (totalG >= 0.05d ? String.format(Locale.US, "%.2f G", shownG)
                               : String.format(Locale.US, "PK %.2fG", shownG));

        TEXT.setColor(totalG >= 0.50d ? 0xFFFF0033 : Color.WHITE);
        TEXT.setTextSize(22f);
        c.drawText(label, 60f, 114f, TEXT);
    }

    /** Mode 7: IDS Drive Mode Colored Pill + Giant Digital Speed + Thick Perf Bar (120x120 1:1 crisp). */
    private static void drawIdsPerfBar(Canvas c, TelemetryBus bus, long nowMs,
            int speedVal, boolean kmh, SportCockpitTheme theme) {
        // Top IDS Drive Mode pill
        FILL.setColor(theme.accent);
        TMP.set(8f, 4f, 112f, 28f);
        c.drawRoundRect(TMP, 10f, 10f, FILL);

        TEXT.setColor(Color.WHITE);
        TEXT.setTextSize(16f);
        c.drawText(TelemetrySample.idsModeShort(theme.idsMode), 60f, 22f, TEXT);

        // Giant crisp digital speed
        String spTxt = String.valueOf(Math.max(0, speedVal));
        TEXT.setColor(Color.WHITE);
        TEXT.setTextSize(spTxt.length() >= 3 ? 44f : 54f);
        c.drawText(spTxt, 60f, 76f, TEXT);

        // Thick performance speed bar
        int pct = CockpitLogic.clusterSpeedPercent(speedVal, kmh, false);
        FILL.setColor(0xFF283244);
        TMP.set(8f, 84f, 112f, 96f);
        c.drawRoundRect(TMP, 6f, 6f, FILL);

        FILL.setColor(pct >= 75 ? 0xFFFF0033 : theme.accent);
        float fillW = Math.max(10f, 104f * (pct / 100f));
        TMP.set(8f, 84f, 8f + fillW, 96f);
        c.drawRoundRect(TMP, 6f, 6f, FILL);

        // Crisp unit + compass heading footer
        TelemetrySample bear = bus.resolveReal(TelemetrySample.CH_BEARING_DEG, nowMs);
        String dir = bear.isUsable(nowMs) ? CockpitLogic.compassHeading((float) bear.value) : "";
        TEXT.setColor(0xFFE2E8F0);
        TEXT.setTextSize(16f);
        String footTxt = (kmh ? "KM/H" : "MPH") + (dir.isEmpty() ? "" : (" \u00B7 " + dir));
        c.drawText(footTxt, 60f, 116f, TEXT);
    }

    private static void drawMiniGRadar(Canvas c, float cx, float cy, float r,
            double latG, double lonG, boolean live, double peakTotalG, SportCockpitTheme theme) {
        FILL.setColor(0xFF101622);
        c.drawCircle(cx, cy, r, FILL);

        STROKE.setStrokeWidth(3.2f);
        STROKE.setColor(0xFF475569);
        c.drawCircle(cx, cy, r, STROKE);
        STROKE.setStrokeWidth(2.0f);
        STROKE.setColor(0xFF334155);
        c.drawCircle(cx, cy, r * 0.5f, STROKE);
        c.drawLine(cx - r, cy, cx + r, cy, STROKE);
        c.drawLine(cx, cy - r, cx, cy + r, STROKE);

        if (peakTotalG > 0.05d) {
            float pr = (float) Math.min(r, (peakTotalG / 1.0d) * r);
            STROKE.setStrokeWidth(2.5f);
            STROKE.setColor(theme.accentGlow);
            c.drawCircle(cx, cy, pr, STROKE);
        }

        if (live) {
            float maxG = 1.0f;
            float nx = (float) Math.max(-1d, Math.min(1d, latG / maxG));
            float ny = (float) Math.max(-1d, Math.min(1d, -lonG / maxG));
            float dx = cx + nx * (r - 7f);
            float dy = cy + ny * (r - 7f);

            FILL.setColor(theme.accentGlow);
            c.drawCircle(dx, dy, 13f, FILL);

            FILL.setColor(theme.accent);
            c.drawCircle(dx, dy, 7.5f, FILL);

            FILL.setColor(Color.WHITE);
            c.drawCircle(dx, dy, 3.0f, FILL);
        } else {
            TEXT.setColor(0xFF94A3B8);
            TEXT.setTextSize(16f);
            c.drawText("WAIT", cx, cy + 6f, TEXT);
        }
    }

    /**
     * Renders a 512x512 Sport Cockpit graphic card for the 10.2" Zona B right-side "Now Playing" card
     * (and Advance HUD; 2021 RDX Tech has no cluster Audio MID). Active only while Hackura MediaSession
     * is the active Honda audio source.
     */
    public static synchronized Bitmap renderAudioMidCard(TelemetryBus bus, long nowMs,
            int speedVal, boolean kmh, int fallbackAccent, boolean lcdNightFallback) {
        SportCockpitTheme theme = SportCockpitTheme.resolve(bus, nowMs, fallbackAccent, lcdNightFallback, true);
        Bitmap bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(theme.surfaceBg);

        STROKE.setStrokeWidth(10f);
        STROKE.setColor(theme.accent);
        TMP.set(16f, 16f, 496f, 496f);
        c.drawRoundRect(TMP, 36f, 36f, STROKE);

        TelemetrySample rawG = bus.resolveReal(TelemetrySample.CH_G_FORCE, nowMs);
        double[] visG = bus.sampleVisualG(nowMs);
        drawMiniGRadar(c, 256f, 210f, 128f, visG[0], visG[1], rawG.isUsable(nowMs), bus.getPeakTotalG(), theme);

        TEXT.setColor(Color.WHITE);
        TEXT.setTextSize(42f);
        c.drawText("IDS " + TelemetrySample.idsModeLabel(theme.idsMode), 256f, 68f, TEXT);

        TEXT.setTextSize(56f);
        c.drawText(Math.max(0, speedVal) + " " + (kmh ? "KM/H" : "MPH"), 256f, 412f, TEXT);

        TEXT.setColor(theme.accent);
        TEXT.setTextSize(32f);
        c.drawText(String.format(Locale.US, "PEAK %.2fg", bus.getPeakTotalG()), 256f, 466f, TEXT);
        return bmp;
    }
}
