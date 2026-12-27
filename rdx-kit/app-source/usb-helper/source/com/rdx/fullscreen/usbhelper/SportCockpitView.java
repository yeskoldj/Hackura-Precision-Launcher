package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * Central Screen (1920x720) Native Sport Cockpit v1 View.
 *
 * Displays:
 *  - Left card: Real-time 60 FPS interpolated G-Force Track Radar fed by real com.honda.auto.autovcs.g_forces
 *    (with Peak Hold, raw OEM Hz badge, and Reset Peaks tap zone).
 *  - Center card: Digital Speed (GPS), Heading Compass, Altitude, and live IDS Drive Mode banner
 *    (SNOW / COMFORT / SPORT / SPORT+) with automatic Day/Night Solar/LCD theme awareness.
 *  - Right card: MID Design Selector (Split G+Speed / G-Radar Pro / IDS Perf Bar — 100% real data)
 *    + Telemetry Health Monitor (source, Hz, LIVE/STALE/OFFLINE per channel) + Audio/LCD OEM status.
 */
public final class SportCockpitView extends View {
    public interface Listener {
        void onSelectMidMode(int midMode);
        void onToggleSimObd(boolean enabled);
        void onClose();
    }

    private static final long FRAME_MS = 33L; // ~30 fps smooth central cockpit UI (low CPU on Jacinto 6)

    private final TelemetryBus bus;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean running;
    private boolean kmh;
    private boolean lcdNightFallback = true;
    private boolean prevNight = true;
    private int fallbackAccent = 0xFFFF0033;
    private int activeMidMode = SportCockpitMidRenderer.MID_SPORT_G_SPEED;
    private boolean simObdEnabled = false;

    // Interactive touch zones computed on draw
    private final RectF btnResetPeak = new RectF();
    private final RectF btnMode5 = new RectF();
    private final RectF btnMode6 = new RectF();
    private final RectF btnMode7 = new RectF();
    private final RectF btnClose = new RectF();

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            invalidate();
            main.postDelayed(this, FRAME_MS);
        }
    };

    public SportCockpitView(Context context, TelemetryBus bus, Listener listener) {
        super(context);
        this.bus = bus;
        this.listener = listener;
        setClickable(true);
    }

    public void setConfig(boolean kmh, int fallbackAccent, boolean lcdNightFallback, int activeMidMode, boolean simObdEnabled) {
        this.kmh = kmh;
        this.fallbackAccent = fallbackAccent;
        this.lcdNightFallback = lcdNightFallback;
        this.activeMidMode = activeMidMode;
        this.simObdEnabled = simObdEnabled;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        main.removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        long now = SystemClock.elapsedRealtime();

        SportCockpitTheme theme = SportCockpitTheme.resolve(bus, now, fallbackAccent, lcdNightFallback, prevNight);
        prevNight = theme.night;

        // Background
        c.drawColor(theme.surfaceBg);

        float pad = 28f;
        float headerH = 74f;
        drawHeader(c, w, pad, headerH, theme, now);

        float bodyTop = pad + headerH + 16f;
        float bodyH = h - bodyTop - pad;
        float colW = (w - pad * 4f) / 3f;

        drawGForceCard(c, pad, bodyTop, colW, bodyH, theme, now);
        drawDriveCard(c, pad * 2f + colW, bodyTop, colW, bodyH, theme, now);
        drawControlHealthCard(c, pad * 3f + colW * 2f, bodyTop, colW, bodyH, theme, now);
    }

    private void drawHeader(Canvas c, int w, float pad, float headerH, SportCockpitTheme theme, long now) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(theme.cardBg);
        c.drawRoundRect(new RectF(pad, pad, w - pad, pad + headerH), 18f, 18f, paint);

        // Accent left bar
        paint.setColor(theme.accent);
        c.drawRoundRect(new RectF(pad, pad, pad + 8f, pad + headerH), 4f, 4f, paint);

        text.setColor(theme.textPrimary);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(30f);
        c.drawText("SPORT COCKPIT", pad + 26f, pad + 47f, text);

        // IDS Mode Badge
        String idsTxt = "IDS: " + TelemetrySample.idsModeLabel(theme.idsMode);
        paint.setColor(theme.accent);
        c.drawRoundRect(new RectF(pad + 270f, pad + 16f, pad + 460f, pad + headerH - 16f), 14f, 14f, paint);
        text.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(21f);
        c.drawText(idsTxt, pad + 365f, pad + 45f, text);

        // Solar/LCD Day/Night + Audio OEM status pill
        TelemetrySample audio = bus.resolveReal(TelemetrySample.CH_AUDIO_STATE, now);
        String audioTxt = audio.isUsable(now)
            ? (audio.value2 >= 0.5d ? "AUDIO INT" : "AUDIO #" + (int) Math.round(audio.value))
            : "AUDIO OEM";
        String envTxt = (theme.night ? "NIGHT" : "DAY") + " (" + theme.dayNightSource + ")  |  " + audioTxt;
        text.setColor(theme.textMuted);
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTextSize(20f);
        c.drawText(envTxt, w - pad - 150f, pad + 45f, text);

        // Close button
        btnClose.set(w - pad - 124f, pad + 14f, w - pad - 14f, pad + headerH - 14f);
        paint.setColor(0xFF283244);
        c.drawRoundRect(btnClose, 12f, 12f, paint);
        text.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(20f);
        c.drawText("CLOSE", btnClose.centerX(), btnClose.centerY() + 7f, text);
    }

    private void drawGForceCard(Canvas c, float x, float y, float cw, float ch, SportCockpitTheme theme, long now) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(theme.cardBg);
        c.drawRoundRect(new RectF(x, y, x + cw, y + ch), 20f, 20f, paint);

        TelemetrySample rawG = bus.resolveReal(TelemetrySample.CH_G_FORCE, now);
        boolean live = rawG.isUsable(now);
        double[] visG = bus.sampleVisualG(now);

        text.setColor(theme.textMuted);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(18f);
        c.drawText("NATIVE G-METER", x + 22f, y + 34f, text);

        // Provenance + Hz badge
        text.setColor(live ? 0xFF22C55E : 0xFFF59E0B);
        text.setTextAlign(Paint.Align.RIGHT);
        String badge = live
            ? String.format(Locale.US, "%s %.1fHz LIVE", rawG.sourceLabel(), rawG.updateHz)
            : rawG.sourceLabel() + " " + rawG.statusBadge(now);
        c.drawText(badge, x + cw - 22f, y + 34f, text);

        // Radar circle
        float r = Math.min(cw * 0.34f, ch * 0.28f);
        float cx = x + cw * 0.5f;
        float cy = y + 54f + r + 10f;

        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(theme.trackBg);
        paint.setStrokeWidth(3f);
        c.drawCircle(cx, cy, r, paint);
        paint.setStrokeWidth(2f);
        c.drawCircle(cx, cy, r * 0.5f, paint);
        c.drawLine(cx - r, cy, cx + r, cy, paint);
        c.drawLine(cx, cy - r, cx, cy + r, paint);

        if (bus.getPeakTotalG() > 0.04d) {
            float pr = (float) Math.min(r, bus.getPeakTotalG() * r);
            paint.setColor(theme.accentGlow);
            paint.setStrokeWidth(4f);
            c.drawCircle(cx, cy, pr, paint);
        }

        paint.setStyle(Paint.Style.FILL);
        if (live) {
            float dx = cx + (float) Math.max(-1d, Math.min(1d, visG[0])) * (r - 12f);
            float dy = cy + (float) Math.max(-1d, Math.min(1d, -visG[1])) * (r - 12f);
            paint.setColor(theme.accentGlow);
            c.drawCircle(dx, dy, 22f, paint);
            paint.setColor(theme.accent);
            c.drawCircle(dx, dy, 11f, paint);
        }

        // Numeric readouts strictly show REAL raw OEM values (never interpolated dot coords)
        float statsY = cy + r + 42f;
        text.setColor(theme.textPrimary);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(26f);
        c.drawText(live ? String.format(Locale.US, "LAT %+.2fg   LONG %+.2fg", rawG.value, rawG.value2) : "WAITING FOR OEM G-FORCES",
            cx, statsY, text);

        text.setColor(theme.accent);
        text.setTextSize(22f);
        c.drawText(String.format(Locale.US, "PEAK  %.2fg  (LAT %.2f / LONG %.2f)",
            bus.getPeakTotalG(), bus.getPeakLatG(), bus.getPeakLongG()), cx, statsY + 34f, text);

        btnResetPeak.set(x + 24f, y + ch - 62f, x + cw - 24f, y + ch - 16f);
        paint.setColor(theme.trackBg);
        c.drawRoundRect(btnResetPeak, 12f, 12f, paint);
        text.setColor(theme.textPrimary);
        text.setTextSize(19f);
        c.drawText("RESET PEAK G", btnResetPeak.centerX(), btnResetPeak.centerY() + 7f, text);
    }

    private void drawDriveCard(Canvas c, float x, float y, float cw, float ch, SportCockpitTheme theme, long now) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(theme.cardBg);
        c.drawRoundRect(new RectF(x, y, x + cw, y + ch), 20f, 20f, paint);

        TelemetrySample spd = bus.resolveReal(TelemetrySample.CH_SPEED_MPS, now);
        TelemetrySample alt = bus.resolveReal(TelemetrySample.CH_ALTITUDE_M, now);
        TelemetrySample bear = bus.resolveReal(TelemetrySample.CH_BEARING_DEG, now);
        int dispSpd = spd.isUsable(now) ? CockpitLogic.speedDisplay((float) spd.value, kmh) : 0;

        text.setColor(theme.textMuted);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(18f);
        c.drawText("SPEED & NAVIGATION TELEMETRY", x + 22f, y + 34f, text);

        text.setColor(spd.isUsable(now) ? 0xFF22C55E : 0xFFF59E0B);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(spd.sourceLabel() + " " + spd.statusBadge(now), x + cw - 22f, y + 34f, text);

        // Big central digital speed
        text.setColor(theme.textPrimary);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(118f);
        c.drawText(spd.isUsable(now) ? String.valueOf(dispSpd) : "--", x + cw * 0.5f, y + 180f, text);

        text.setColor(theme.accent);
        text.setTextSize(26f);
        c.drawText(kmh ? "KM/H" : "MPH", x + cw * 0.5f, y + 216f, text);

        // Altitude + Compass + OEM Speed Limit row (with unit conversion & staleness guard)
        TelemetrySample lim = bus.resolveReal(TelemetrySample.CH_SPEED_LIMIT, now);
        int limVal = lim.isUsable(now)
            ? OemNavInfoTelemetryProvider.convertSpeedLimit(lim.value, lim.value2 >= 0.5d, kmh) : 0;
        boolean overLim = OemNavInfoTelemetryProvider.isSpeedOverLimit(dispSpd, lim, kmh, now, 5);
        String altTxt = alt.isUsable(now) ? Math.round(alt.value) + " m" : "--";
        String dirTxt = bear.isUsable(now) ? CockpitLogic.compassHeading((float) bear.value) + " (" + Math.round(bear.value) + "\u00B0)" : "--";
        String limTxt = limVal > 0 ? ("  |  LIM " + limVal) : "";
        text.setColor(overLim ? 0xFFFF0033 : theme.textPrimary);
        text.setTextSize(23f);
        c.drawText("ALT " + altTxt + "  |  HDG " + dirTxt + limTxt, x + cw * 0.5f, y + 286f, text);

        // Optional real OBD-II strip (real sensors only — never simulated)
        TelemetrySample rpm = bus.resolveReal(TelemetrySample.CH_RPM, now);
        TelemetrySample boost = bus.resolveReal(TelemetrySample.CH_BOOST_PSI, now);
        TelemetrySample cool = bus.resolveReal(TelemetrySample.CH_COOLANT_C, now);

        RectF engBox = new RectF(x + 20f, y + ch - 160f, x + cw - 20f, y + ch - 18f);
        paint.setColor(theme.surfaceBg);
        c.drawRoundRect(engBox, 14f, 14f, paint);

        text.setColor(theme.textMuted);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(16f);
        c.drawText("OBD-II EXTENSION  (OPTIONAL - REAL ONLY)",
            engBox.left + 14f, engBox.top + 26f, text);

        text.setColor(theme.textPrimary);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(26f);
        String line = (boost.isUsable(now) ? String.format(Locale.US, "%.1f PSI", boost.value) : "-- PSI")
            + "  |  " + (rpm.isUsable(now) ? Math.round(rpm.value) + " RPM" : "-- RPM")
            + "  |  " + (cool.isUsable(now) ? Math.round(cool.value) + "C" : "--C");
        c.drawText(line, engBox.centerX(), engBox.top + 82f, text);
    }

    private void drawControlHealthCard(Canvas c, float x, float y, float cw, float ch, SportCockpitTheme theme, long now) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(theme.cardBg);
        c.drawRoundRect(new RectF(x, y, x + cw, y + ch), 20f, 20f, paint);

        text.setColor(theme.textMuted);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(18f);
        c.drawText("MID CLUSTER DESIGNS (120\u00D7120 NATIVE)", x + 22f, y + 34f, text);

        float bw = (cw - 56f) * 0.5f;
        float bh = 54f;
        drawModeBtn(c, btnMode5, x + 20f, y + 52f, bw, bh, "G + SPEED", SportCockpitMidRenderer.MID_SPORT_G_SPEED, theme);
        drawModeBtn(c, btnMode6, x + 36f + bw, y + 52f, bw, bh, "G-RADAR PRO", SportCockpitMidRenderer.MID_G_RADAR_PRO, theme);
        drawModeBtn(c, btnMode7, x + 20f, y + 118f, cw - 40f, bh, "IDS PERF BAR", SportCockpitMidRenderer.MID_IDS_PERF_BAR, theme);

        // Telemetry Health Table
        float hy = y + 206f;
        text.setColor(theme.textMuted);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(16f);
        c.drawText("TELEMETRY BUS HEALTH", x + 22f, hy, text);
        hy += 28f;
        drawHealthRow(c, x + 22f, cw - 44f, hy, "G-Force", bus.resolveReal(TelemetrySample.CH_G_FORCE, now), now, theme); hy += 28f;
        drawHealthRow(c, x + 22f, cw - 44f, hy, "Speed", bus.resolveReal(TelemetrySample.CH_SPEED_MPS, now), now, theme); hy += 28f;
        drawHealthRow(c, x + 22f, cw - 44f, hy, "IDS Mode", bus.resolveReal(TelemetrySample.CH_IDS_MODE, now), now, theme); hy += 28f;
        drawHealthRow(c, x + 22f, cw - 44f, hy, "Solar", bus.resolveReal(TelemetrySample.CH_SOLAR_ELEVATION, now), now, theme); hy += 26f;
        drawHealthRow(c, x + 22f, cw - 44f, hy, "OEM Limit", bus.resolveReal(TelemetrySample.CH_SPEED_LIMIT, now), now, theme); hy += 26f;
        drawHealthRow(c, x + 22f, cw - 44f, hy, "OBD-II", bus.resolveReal(TelemetrySample.CH_RPM, now), now, theme);
    }

    private void drawModeBtn(Canvas c, RectF r, float x, float y, float w, float h, String label, int modeId, SportCockpitTheme theme) {
        r.set(x, y, x + w, y + h);
        paint.setColor(activeMidMode == modeId ? theme.accent : theme.trackBg);
        c.drawRoundRect(r, 12f, 12f, paint);
        text.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(18f);
        c.drawText(label, r.centerX(), r.centerY() + 6f, text);
    }

    private void drawHealthRow(Canvas c, float x, float w, float y, String name, TelemetrySample s, long now, SportCockpitTheme theme) {
        text.setColor(theme.textPrimary);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(17f);
        c.drawText(name, x, y, text);

        String status = s.statusBadge(now);
        text.setColor("LIVE".equals(status) ? 0xFF22C55E : ("SIM".equals(status) ? 0xFFF59E0B : 0xFF94A3B8));
        text.setTextAlign(Paint.Align.RIGHT);
        String detail = s.sourceLabel() + " | " + status + (s.updateHz > 0.05f ? String.format(Locale.US, " %.1fHz", s.updateHz) : "");
        c.drawText(detail, x + w, y, text);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getAction() != MotionEvent.ACTION_UP) return true;
        float tx = ev.getX(), ty = ev.getY();
        if (btnResetPeak.contains(tx, ty)) {
            bus.resetPeaks();
            invalidate();
        } else if (btnMode5.contains(tx, ty)) {
            selectMode(SportCockpitMidRenderer.MID_SPORT_G_SPEED);
        } else if (btnMode6.contains(tx, ty)) {
            selectMode(SportCockpitMidRenderer.MID_G_RADAR_PRO);
        } else if (btnMode7.contains(tx, ty)) {
            selectMode(SportCockpitMidRenderer.MID_IDS_PERF_BAR);
        } else if (btnClose.contains(tx, ty)) {
            if (listener != null) listener.onClose();
        }
        return true;
    }

    private void selectMode(int m) {
        activeMidMode = m;
        if (listener != null) listener.onSelectMidMode(m);
        invalidate();
    }
}
