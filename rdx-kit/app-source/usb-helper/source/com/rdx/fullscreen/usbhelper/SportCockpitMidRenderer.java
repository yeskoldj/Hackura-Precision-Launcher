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

    private SportCockpitMidRenderer() { }

    public static Bitmap render(int mode, TelemetryBus bus, long nowMs,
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
        Paint topBar = new Paint(Paint.ANTI_ALIAS_FLAG);
        topBar.setColor(theme.accent);
        c.drawRoundRect(new RectF(22f, 4f, 98f, 9f), 3f, 3f, topBar);

        // Big crisp digital speed
        String spTxt = String.valueOf(Math.max(0, speedVal));
        Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        sp.setColor(Color.WHITE);
        sp.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        sp.setTextAlign(Paint.Align.CENTER);
        sp.setTextSize(spTxt.length() >= 3 ? 44f : 52f);
        c.drawText(spTxt, 60f, 56f, sp);

        // Unit + live G total readout
        double totalG = gLive ? Math.hypot(rawG.value, rawG.value2) : 0d;
        Paint un = new Paint(Paint.ANTI_ALIAS_FLAG);
        un.setColor(theme.accent);
        un.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        un.setTextAlign(Paint.Align.CENTER);
        un.setTextSize(16f);
        String sub = gLive
            ? ((kmh ? "KM/H" : "MPH") + String.format(Locale.US, " %.2fG", totalG))
            : (kmh ? "KM/H" : "MPH");
        c.drawText(sub, 60f, 76f, un);

        // Thick horizontal lateral G-bar (-1.0G .. 0 .. +1.0G)
        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        track.setColor(0xFF283244);
        c.drawRoundRect(new RectF(6f, 88f, 114f, 104f), 8f, 8f, track);

        // Center zero tick
        Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        tick.setColor(0xFF94A3B8);
        tick.setStrokeWidth(2.5f);
        c.drawLine(60f, 85f, 60f, 107f, tick);

        if (gLive) {
            float norm = (float) Math.max(-1d, Math.min(1d, visG[0] / 1.0d));
            float gx = 60f + norm * 46f;
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(Math.abs(norm) >= 0.65f ? 0xFFFF0033 : theme.accent);
            if (Math.abs(gx - 60f) >= 2f) {
                float left = Math.min(60f, gx);
                float right = Math.max(60f, gx);
                c.drawRoundRect(new RectF(left, 89f, right, 103f), 6f, 6f, fill);
            }
            Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(Color.WHITE);
            c.drawCircle(gx, 96f, 5.5f, dot);
        }

        // Peak G footer
        Paint pk = new Paint(Paint.ANTI_ALIAS_FLAG);
        pk.setColor(0xFFCBD5E1);
        pk.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        pk.setTextAlign(Paint.Align.CENTER);
        pk.setTextSize(13f);
        c.drawText(gLive ? String.format(Locale.US, "PEAK %.2fG", bus.getPeakTotalG()) : "G WAIT", 60f, 118f, pk);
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

        Paint val = new Paint(Paint.ANTI_ALIAS_FLAG);
        val.setColor(totalG >= 0.50d ? 0xFFFF0033 : Color.WHITE);
        val.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        val.setTextAlign(Paint.Align.CENTER);
        val.setTextSize(22f);
        c.drawText(label, 60f, 114f, val);
    }

    /** Mode 7: IDS Drive Mode Colored Pill + Giant Digital Speed + Thick Perf Bar (120x120 1:1 crisp). */
    private static void drawIdsPerfBar(Canvas c, TelemetryBus bus, long nowMs,
            int speedVal, boolean kmh, SportCockpitTheme theme) {
        // Top IDS Drive Mode pill
        Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        pill.setColor(theme.accent);
        c.drawRoundRect(new RectF(8f, 4f, 112f, 28f), 10f, 10f, pill);

        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        pt.setColor(Color.WHITE);
        pt.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        pt.setTextAlign(Paint.Align.CENTER);
        pt.setTextSize(16f);
        c.drawText(TelemetrySample.idsModeShort(theme.idsMode), 60f, 22f, pt);

        // Giant crisp digital speed
        String spTxt = String.valueOf(Math.max(0, speedVal));
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setColor(Color.WHITE);
        num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        num.setTextAlign(Paint.Align.CENTER);
        num.setTextSize(spTxt.length() >= 3 ? 44f : 54f);
        c.drawText(spTxt, 60f, 76f, num);

        // Thick performance speed bar
        int pct = CockpitLogic.clusterSpeedPercent(speedVal, kmh, false);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(0xFF283244);
        c.drawRoundRect(new RectF(8f, 84f, 112f, 96f), 6f, 6f, bg);

        Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        fg.setColor(pct >= 75 ? 0xFFFF0033 : theme.accent);
        float fillW = Math.max(10f, 104f * (pct / 100f));
        c.drawRoundRect(new RectF(8f, 84f, 8f + fillW, 96f), 6f, 6f, fg);

        // Crisp unit + compass heading footer
        TelemetrySample bear = bus.resolveReal(TelemetrySample.CH_BEARING_DEG, nowMs);
        String dir = bear.isUsable(nowMs) ? CockpitLogic.compassHeading((float) bear.value) : "";
        Paint foot = new Paint(Paint.ANTI_ALIAS_FLAG);
        foot.setColor(0xFFE2E8F0);
        foot.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        foot.setTextAlign(Paint.Align.CENTER);
        foot.setTextSize(16f);
        String footTxt = (kmh ? "KM/H" : "MPH") + (dir.isEmpty() ? "" : (" \u00B7 " + dir));
        c.drawText(footTxt, 60f, 116f, foot);
    }

    private static void drawMiniGRadar(Canvas c, float cx, float cy, float r,
            double latG, double lonG, boolean live, double peakTotalG, SportCockpitTheme theme) {
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(0xFF101622);
        c.drawCircle(cx, cy, r, bg);

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(3.2f);
        ring.setColor(0xFF475569);
        c.drawCircle(cx, cy, r, ring);
        ring.setStrokeWidth(2.0f);
        ring.setColor(0xFF334155);
        c.drawCircle(cx, cy, r * 0.5f, ring);
        c.drawLine(cx - r, cy, cx + r, cy, ring);
        c.drawLine(cx, cy - r, cx, cy + r, ring);

        if (peakTotalG > 0.05d) {
            float pr = (float) Math.min(r, (peakTotalG / 1.0d) * r);
            Paint pk = new Paint(Paint.ANTI_ALIAS_FLAG);
            pk.setStyle(Paint.Style.STROKE);
            pk.setStrokeWidth(2.5f);
            pk.setColor(theme.accentGlow);
            c.drawCircle(cx, cy, pr, pk);
        }

        if (live) {
            float maxG = 1.0f;
            float nx = (float) Math.max(-1d, Math.min(1d, latG / maxG));
            float ny = (float) Math.max(-1d, Math.min(1d, -lonG / maxG));
            float dx = cx + nx * (r - 7f);
            float dy = cy + ny * (r - 7f);

            Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
            glow.setColor(theme.accentGlow);
            c.drawCircle(dx, dy, 13f, glow);

            Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(theme.accent);
            c.drawCircle(dx, dy, 7.5f, dot);

            Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
            core.setColor(Color.WHITE);
            c.drawCircle(dx, dy, 3.0f, core);
        } else {
            Paint off = new Paint(Paint.ANTI_ALIAS_FLAG);
            off.setColor(0xFF94A3B8);
            off.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            off.setTextAlign(Paint.Align.CENTER);
            off.setTextSize(16f);
            c.drawText("WAIT", cx, cy + 6f, off);
        }
    }

    /**
     * Renders a 512x512 Sport Cockpit graphic card for the 10.2" Zona B right-side "Now Playing" card
     * (and Advance HUD; 2021 RDX Tech has no cluster Audio MID). Active only while Hackura MediaSession
     * is the active Honda audio source.
     */
    public static Bitmap renderAudioMidCard(TelemetryBus bus, long nowMs,
            int speedVal, boolean kmh, int fallbackAccent, boolean lcdNightFallback) {
        SportCockpitTheme theme = SportCockpitTheme.resolve(bus, nowMs, fallbackAccent, lcdNightFallback, true);
        Bitmap bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(theme.surfaceBg);

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(10f);
        border.setColor(theme.accent);
        c.drawRoundRect(new RectF(16f, 16f, 496f, 496f), 36f, 36f, border);

        TelemetrySample rawG = bus.resolveReal(TelemetrySample.CH_G_FORCE, nowMs);
        double[] visG = bus.sampleVisualG(nowMs);
        drawMiniGRadar(c, 256f, 210f, 128f, visG[0], visG[1], rawG.isUsable(nowMs), bus.getPeakTotalG(), theme);

        Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        txt.setColor(Color.WHITE);
        txt.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        txt.setTextAlign(Paint.Align.CENTER);
        txt.setTextSize(42f);
        c.drawText("IDS " + TelemetrySample.idsModeLabel(theme.idsMode), 256f, 68f, txt);

        txt.setTextSize(56f);
        c.drawText(Math.max(0, speedVal) + " " + (kmh ? "KM/H" : "MPH"), 256f, 412f, txt);

        txt.setColor(theme.accent);
        txt.setTextSize(32f);
        c.drawText(String.format(Locale.US, "PEAK %.2fg", bus.getPeakTotalG()), 256f, 466f, txt);
        return bmp;
    }
}
