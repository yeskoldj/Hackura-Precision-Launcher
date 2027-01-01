package com.rdx.fullscreen.usbhelper;

import java.util.HashMap;
import java.util.Map;

/**
 * Thread-safe, extensible multi-source TelemetryBus with priority resolution,
 * automatic staleness/disconnect fallback, visual G-force interpolation (never fabricating
 * new measurements), and peak-hold tracking.
 *
 * Pure Java 7 so host unit tests exercise every fallback & interpolation path deterministically.
 */
public final class TelemetryBus {
    private static final TelemetryBus INSTANCE = new TelemetryBus();

    /** Called when the Acura drive mode dial moves to another mode. */
    static volatile Runnable driveModeChanged;
    public static TelemetryBus get() { return INSTANCE; }

    private static final int[] PRIO_G_FORCE = {
        TelemetrySample.SRC_NATIVE_OEM,
        TelemetrySample.SRC_PHONE_SENSOR,
        TelemetrySample.SRC_OBD_SIM
    };
    private static final int[] PRIO_SPEED = {
        TelemetrySample.SRC_NATIVE_OEM,
        TelemetrySample.SRC_OBD_BLE,
        TelemetrySample.SRC_GPS,
        TelemetrySample.SRC_OBD_SIM
    };
    private static final int[] PRIO_OEM_FIRST = {
        TelemetrySample.SRC_NATIVE_OEM,
        TelemetrySample.SRC_MANUAL,
        TelemetrySample.SRC_GPS,
        TelemetrySample.SRC_PHONE_SENSOR,
        TelemetrySample.SRC_OBD_BLE,
        TelemetrySample.SRC_OBD_SIM
    };
    private static final int[] PRIO_OBD_FIRST = {
        TelemetrySample.SRC_NATIVE_OEM,
        TelemetrySample.SRC_OBD_BLE,
        TelemetrySample.SRC_OBD_SIM
    };

    private final Map<Long, TelemetrySample> slots = new HashMap<Long, TelemetrySample>();
    private final Map<Long, Long> lastUpdateAt = new HashMap<Long, Long>();
    private final Map<Long, Float> ewmaHz = new HashMap<Long, Float>();

    // Real-only peak G hold (updated ONLY from non-simulated valid samples)
    private double peakLatG = 0d;
    private double peakLongG = 0d;
    private double peakTotalG = 0d;
    private final PerformanceTelemetryLogic perf = new PerformanceTelemetryLogic();

    // Visual-only smoothed G coordinates for fluid MID (7.9 fps) and Central UI (60 fps)
    private double visLatG = 0d;
    private double visLongG = 0d;
    private long lastVisTickMs = 0L;

    public TelemetryBus() { }

    /** Quarter turns from the car's axes to the screen's, 0..3. */
    private int hondaTurns;
    /** What the car reports while standing still, in its own axes. */
    private double zeroLat, zeroLong;
    private static final int STILL_SAMPLES = 3;
    private static final long STILL_WINDOW_MS = 8000L;
    private static final double STILL_SPREAD_G = 0.06d, MAX_ZERO_G = 1d;
    private final java.util.ArrayList<double[]> recentG = new java.util.ArrayList<double[]>(); // {time, lateral, longitudinal}

    synchronized void setHondaAxes(int quarterTurns) {
        int turns = quarterTurns & 3;
        if (hondaTurns == turns) return;
        hondaTurns = turns;
        resetG();
    }

    synchronized void setHondaZero(double lateral, double longitudinal) {
        if (zeroLat == lateral && zeroLong == longitudinal) return;
        zeroLat = lateral;
        zeroLong = longitudinal;
        resetG();
    }

    /** Average of the latest car samples, or null when there are too few or they moved: the car must be still. */
    synchronized double[] stillG(long nowMs) {
        double lat = 0d, lon = 0d, minLat = 9d, maxLat = -9d, minLong = 9d, maxLong = -9d;
        int n = 0;
        for (double[] g : recentG) {
            if (nowMs - g[0] > STILL_WINDOW_MS) continue;
            lat += g[1]; lon += g[2]; n++;
            minLat = Math.min(minLat, g[1]); maxLat = Math.max(maxLat, g[1]);
            minLong = Math.min(minLong, g[2]); maxLong = Math.max(maxLong, g[2]);
        }
        if (n < STILL_SAMPLES || maxLat - minLat > STILL_SPREAD_G || maxLong - minLong > STILL_SPREAD_G) return null;
        lat /= n; lon /= n;
        return Math.abs(lat) > MAX_ZERO_G || Math.abs(lon) > MAX_ZERO_G ? null : new double[] { lat, lon };
    }

    private void resetG() {
        slots.remove(slotKey(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_NATIVE_OEM));
        visLatG = visLongG = peakLatG = peakLongG = peakTotalG = 0d;
        lastVisTickMs = 0L;
        perf.resetGPeaks(); // never discard sprint times when changing orientation
    }

    // Apply calibration once, before smoothing, directional peaks and both displays.
    synchronized void publishHondaG(double lateral, double longitudinal, long now, long ttl, boolean valid) {
        if (valid) {
            recentG.add(new double[] { now, lateral, longitudinal });
            if (recentG.size() > STILL_SAMPLES + 2) recentG.remove(0);
        }
        double x = lateral - zeroLat, y = longitudinal - zeroLong;
        for (int i = 0; i < hondaTurns; i++) { double t = x; x = y; y = -t; }
        publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_NATIVE_OEM,
            x, y, now, ttl, valid, false);
    }

    // Canvas Y increases downwards. Positive acceleration moves the bubble down.
    static float radarOffset(double g) {
        return (float) Math.max(-1d, Math.min(1d, g));
    }

    private static long slotKey(int channel, int source) {
        return (((long) channel) << 32) | (source & 0xffffffffL);
    }

    public synchronized void clear() {
        slots.clear();
        lastUpdateAt.clear();
        ewmaHz.clear();
        resetPeaks();
        visLatG = 0d;
        visLongG = 0d;
        lastVisTickMs = 0L;
    }

    public synchronized void resetPeaks() {
        peakLatG = 0d;
        peakLongG = 0d;
        peakTotalG = 0d;
        perf.reset();
    }

    public PerformanceTelemetryLogic performance() { return perf; }

    /** Publishes a sample and computes its empirical EWMA update rate (Hz). */
    public synchronized TelemetrySample publish(
            int channel,
            int source,
            double value,
            double value2,
            long nowMs,
            long staleAfterMs,
            boolean valid,
            boolean simulated) {
        long key = slotKey(channel, source);
        Long prevTs = lastUpdateAt.get(key);
        float hz = 0f;
        if (prevTs != null && nowMs > prevTs.longValue()) {
            long dt = nowMs - prevTs.longValue();
            float instHz = 1000f / Math.max(1L, dt);
            Float prevHz = ewmaHz.get(key);
            hz = prevHz == null ? instHz : (prevHz.floatValue() * 0.7f + instHz * 0.3f);
            ewmaHz.put(key, Float.valueOf(hz));
        } else {
            Float prevHz = ewmaHz.get(key);
            if (prevHz != null) hz = prevHz.floatValue();
        }
        lastUpdateAt.put(key, Long.valueOf(nowMs));

        TelemetrySample s = new TelemetrySample(
            channel, source, value, value2, nowMs, hz, staleAfterMs, true, valid, simulated);
        slots.put(key, s);

        if (channel == TelemetrySample.CH_G_FORCE && valid && !simulated) {
            double absLat = Math.abs(value);
            double absLong = Math.abs(value2);
            double total = Math.sqrt(value * value + value2 * value2);
            if (absLat > peakLatG) peakLatG = absLat;
            if (absLong > peakLongG) peakLongG = absLong;
            if (total > peakTotalG) peakTotalG = total;
            perf.onGForceSample(value, value2, nowMs);
        } else if (channel == TelemetrySample.CH_SPEED_MPS && valid && !simulated) {
            perf.onSpeedSample(value, value2, nowMs);
        }
        return s;
    }

    /** Marks a provider disconnected so fallback activates immediately without waiting for timeout. */
    public synchronized void disconnectSource(int source) {
        for (Map.Entry<Long, TelemetrySample> e : slots.entrySet()) {
            TelemetrySample cur = e.getValue();
            if (cur != null && cur.source == source) {
                e.setValue(new TelemetrySample(
                    cur.channel, cur.source, cur.value, cur.value2, cur.timestampMs,
                    0f, cur.staleAfterMs, false, false, cur.simulated));
            }
        }
    }

    private static int[] priorityFor(int channel) {
        if (channel == TelemetrySample.CH_G_FORCE) return PRIO_G_FORCE;
        if (channel == TelemetrySample.CH_SPEED_MPS) return PRIO_SPEED;
        if (channel >= TelemetrySample.CH_RPM) return PRIO_OBD_FIRST;
        return PRIO_OEM_FIRST;
    }

    /**
     * Resolves the highest-priority USABLE sample for a channel.
     * - Automatically falls back when a higher-priority source is disconnected, invalid, or stale.
     * - NEVER returns a simulated sample when allowSimulated is false.
     * - If no usable source exists, returns the most recent non-simulated stale sample (so callers
     *   can show STALE/OFFLINE honestly) or TelemetrySample.unavailable(channel).
     */
    public synchronized TelemetrySample resolve(int channel, long nowMs, boolean allowSimulated) {
        int[] prio = priorityFor(channel);
        TelemetrySample staleFallback = null;
        for (int i = 0; i < prio.length; i++) {
            int src = prio[i];
            TelemetrySample s = slots.get(slotKey(channel, src));
            if (s == null) continue;
            if (s.simulated && !allowSimulated) continue;
            if (s.isUsable(nowMs)) return s;
            if (staleFallback == null && (!s.simulated || allowSimulated)) {
                staleFallback = s;
            }
        }
        return staleFallback != null ? staleFallback : TelemetrySample.unavailable(channel);
    }

    /** Convenience overload: strictly real telemetry only (allowSimulated = false). */
    public TelemetrySample resolveReal(int channel, long nowMs) {
        return resolve(channel, nowMs, false);
    }

    /**
     * Visual-only smooth exponential interpolation toward the latest REAL G-Force sample.
     * Does NOT write back to TelemetryBus and does NOT fabricate timestamps or Hz.
     * When real G-Force is stale/offline, decays smoothly back to (0, 0).
     */
    public synchronized double[] sampleVisualG(long nowMs) {
        TelemetrySample raw = resolveReal(TelemetrySample.CH_G_FORCE, nowMs);
        double targetLat = raw.isUsable(nowMs) ? raw.value : 0d;
        double targetLong = raw.isUsable(nowMs) ? raw.value2 : 0d;
        if (lastVisTickMs <= 0L || nowMs <= lastVisTickMs) {
            visLatG = targetLat;
            visLongG = targetLong;
        } else {
            long dt = Math.min(500L, nowMs - lastVisTickMs);
            // Smooth visual filter (tau = 160ms -> silky transitions between 1 Hz real OEM updates)
            double alpha = 1.0 - Math.exp(-dt / 160.0);
            visLatG += (targetLat - visLatG) * alpha;
            visLongG += (targetLong - visLongG) * alpha;
        }
        lastVisTickMs = nowMs;
        return new double[] { visLatG, visLongG };
    }

    public synchronized double getPeakLatG() { return peakLatG; }
    public synchronized double getPeakLongG() { return peakLongG; }
    public synchronized double getPeakTotalG() { return peakTotalG; }
}
