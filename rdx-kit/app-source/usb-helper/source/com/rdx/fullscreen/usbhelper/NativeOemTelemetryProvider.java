package com.rdx.fullscreen.usbhelper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * $0 Native OEM Telemetry Provider for 2019-2021 Acura RDX / 2021-2023 TLX (DENSO gen1CBD_HS).
 *
 * Subscribes ONLY to verified unprotected OEM broadcasts (zero root, zero hardware):
 *  - com.honda.auto.autovcs.g_forces  (requiredPermission=null, 1 Hz VehicleGForces Parcelable in "bundle_key")
 *  - com.honda.auto.get_solar_elevation_angle (unprotected, int "bundle_key")
 *  - com.honda.auto.get_solar_angle_reliable  (unprotected, boolean "bundle_key")
 *  - com.honda.auto.get_sun_position_in_sky   (unprotected, SunPositionInSky in "bundle_key")
 *  - com.honda.auto.media.masm.AudioState     (unprotected, int "state")
 *  - com.honda.auto.media.masm.INTERRUPT_ACTIVE (unprotected, boolean EXTRA_INTERRUPT_ACTIVE)
 *  - com.honda.auto.LCD_STATUS_CHANGED        (unprotected, LCD_STATUS / PACKAGE_APP)
 *
 * Also receives real-time IDS Drive Mode updates from PermissionClickService (com.honda.ids.VehicleIDSDialog).
 */
public final class NativeOemTelemetryProvider implements TelemetryProvider {
    private static final String TAG = "RDX.OEMTEL";

    static final String ACT_G_FORCES = "com.honda.auto.autovcs.g_forces";
    static final String ACT_SOLAR_ELEV = "com.honda.auto.get_solar_elevation_angle";
    static final String ACT_SOLAR_RELIABLE = "com.honda.auto.get_solar_angle_reliable";
    static final String ACT_SUN_POS = "com.honda.auto.get_sun_position_in_sky";
    static final String ACT_AUDIO_STATE = "com.honda.auto.media.masm.AudioState";
    static final String ACT_AUDIO_INTERRUPT = "com.honda.auto.media.masm.INTERRUPT_ACTIVE";
    static final String EXTRA_AUDIO_INTERRUPT = "com.honda.auto.media.masm.EXTRA_INTERRUPT_ACTIVE";
    static final String ACT_LCD_STATUS = "com.honda.auto.LCD_STATUS_CHANGED";

    static final long STALE_G_FORCE_MS = 5000L;
    static final long STALE_SOLAR_MS = 600000L; // 10 minutes

    private final Context context;
    private final TelemetryBus bus;
    private volatile boolean registered;
    private volatile boolean solarReliable = false;
    private volatile int lastAudioState = 0;
    private volatile boolean lastAudioInterrupt = false;
    private Method mGetLatG, mGetLongG;

    public NativeOemTelemetryProvider(Context context, TelemetryBus bus) {
        this.context = context.getApplicationContext();
        this.bus = bus;
    }

    @Override public int getSourceId() { return TelemetrySample.SRC_NATIVE_OEM; }
    @Override public String getName() { return "Acura Native OEM"; }
    @Override public boolean isSimulated() { return false; }
    @Override public boolean isConnected() { return registered; }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String act = intent.getAction();
            long now = SystemClock.elapsedRealtime();

            if (ACT_G_FORCES.equals(act)) {
                handleGForces(intent, now);
            } else if (ACT_SOLAR_RELIABLE.equals(act)) {
                solarReliable = intent.getBooleanExtra("bundle_key", false);
            } else if (ACT_SOLAR_ELEV.equals(act)) {
                if (intent.hasExtra("bundle_key")) {
                    int deg = intent.getIntExtra("bundle_key", 0);
                    boolean sane = deg >= -90 && deg <= 90;
                    bus.publish(TelemetrySample.CH_SOLAR_ELEVATION, TelemetrySample.SRC_NATIVE_OEM,
                        deg, solarReliable ? 1d : 0d, now, STALE_SOLAR_MS, sane, false);
                }
            } else if (ACT_SUN_POS.equals(act)) {
                try {
                    Object pos = intent.getExtras() != null ? intent.getExtras().get("bundle_key") : null;
                    if (pos != null) {
                        String name = pos.toString().toUpperCase(Locale.US);
                        if (name.contains("NIGHT") || name.contains("BELOW")) {
                            bus.publish(TelemetrySample.CH_SOLAR_ELEVATION, TelemetrySample.SRC_NATIVE_OEM,
                                -10d, 1d, now, STALE_SOLAR_MS, true, false);
                        } else if (name.contains("DAY") || name.contains("ABOVE")) {
                            bus.publish(TelemetrySample.CH_SOLAR_ELEVATION, TelemetrySample.SRC_NATIVE_OEM,
                                20d, 1d, now, STALE_SOLAR_MS, true, false);
                        }
                    }
                } catch (Throwable ignored) { }
            } else if (ACT_AUDIO_STATE.equals(act)) {
                lastAudioState = intent.getIntExtra("state", lastAudioState);
                bus.publish(TelemetrySample.CH_AUDIO_STATE, TelemetrySample.SRC_NATIVE_OEM,
                    lastAudioState, lastAudioInterrupt ? 1d : 0d, now, 0L, true, false);
            } else if (ACT_AUDIO_INTERRUPT.equals(act)) {
                lastAudioInterrupt = intent.getBooleanExtra(EXTRA_AUDIO_INTERRUPT, false);
                bus.publish(TelemetrySample.CH_AUDIO_STATE, TelemetrySample.SRC_NATIVE_OEM,
                    lastAudioState, lastAudioInterrupt ? 1d : 0d, now, 0L, true, false);
            } else if (ACT_LCD_STATUS.equals(act)) {
                int st = intent.getIntExtra("LCD_STATUS", 3);
                bus.publish(TelemetrySample.CH_LCD_STATE, TelemetrySample.SRC_NATIVE_OEM,
                    st, 0d, now, 0L, true, false);
            }
        }
    };

    static final int ZERO_SET = 0, ZERO_MOVING = 1, ZERO_WAIT = 2;
    private static final String ZERO_PREFS = "g_meter";

    /** Takes what the car reports standing still as zero and keeps it. It belongs to the car, not to a driver. */
    static int setGZero(Context ctx, TelemetryBus bus, long nowMs) {
        TelemetrySample speed = bus.resolveReal(TelemetrySample.CH_SPEED_MPS, nowMs);
        if (speed.isUsable(nowMs) && speed.value > 0.9d) return ZERO_MOVING;
        double[] g = bus.stillG(nowMs);
        if (g == null) return ZERO_WAIT;
        ctx.getSharedPreferences(ZERO_PREFS, Context.MODE_PRIVATE).edit()
            .putFloat("lat", (float) g[0]).putFloat("long", (float) g[1]).apply();
        loadGZero(ctx, bus);
        Log.i(TAG, "G_ZERO_SET lat=" + g[0] + " long=" + g[1]);
        return ZERO_SET;
    }

    static void clearGZero(Context ctx, TelemetryBus bus) {
        ctx.getSharedPreferences(ZERO_PREFS, Context.MODE_PRIVATE).edit().clear().apply();
        loadGZero(ctx, bus);
    }

    static void loadGZero(Context ctx, TelemetryBus bus) {
        android.content.SharedPreferences p = ctx.getSharedPreferences(ZERO_PREFS, Context.MODE_PRIVATE);
        bus.setHondaZero(p.getFloat("lat", 0f), p.getFloat("long", 0f));
    }

    private void handleGForces(Intent intent, long nowMs) {
        try {
            // Ensure system boot ClassLoader (which hosts honda-manager.jar / VehicleGForces) is used.
            intent.setExtrasClassLoader(ClassLoader.getSystemClassLoader());
            Parcelable p = intent.getParcelableExtra("bundle_key");
            if (p == null) return;
            if (mGetLatG == null || mGetLongG == null) {
                Class<?> c = p.getClass();
                mGetLatG = c.getMethod("getLateralGForce");
                mGetLongG = c.getMethod("getLongitudinalGForce");
            }
            double lat = ((Number) mGetLatG.invoke(p)).doubleValue();
            double lon = ((Number) mGetLongG.invoke(p)).doubleValue();
            boolean valid = !Double.isNaN(lat) && !Double.isNaN(lon)
                && Math.abs(lat) <= 4.0d && Math.abs(lon) <= 4.0d;
            bus.publishHondaG(lat, lon, nowMs, STALE_G_FORCE_MS, valid);
        } catch (Throwable t) {
            Log.w(TAG, "G_FORCE_DECODE_ERR: " + t.getMessage());
        }
    }

    @Override
    public synchronized void start() {
        if (registered) return;
        try {
            loadGZero(context, bus);
            IntentFilter f = new IntentFilter();
            f.addAction(ACT_G_FORCES);
            f.addAction(ACT_SOLAR_ELEV);
            f.addAction(ACT_SOLAR_RELIABLE);
            f.addAction(ACT_SUN_POS);
            f.addAction(ACT_AUDIO_STATE);
            f.addAction(ACT_AUDIO_INTERRUPT);
            f.addAction(ACT_LCD_STATUS);
            context.registerReceiver(receiver, f);
            registered = true;
            Log.i(TAG, "OEM_TELEMETRY_STARTED");
        } catch (Throwable t) {
            Log.w(TAG, "OEM_TELEMETRY_START_FAIL: " + t.getMessage());
        }
    }

    @Override
    public synchronized void stop() {
        if (!registered) return;
        registered = false;
        try { context.unregisterReceiver(receiver); } catch (Throwable ignored) { }
        bus.disconnectSource(TelemetrySample.SRC_NATIVE_OEM);
    }

    /** Called by PermissionClickService when com.honda.ids.VehicleIDSDialog updates. */
    public static void onIdsModeObserved(TelemetryBus bus, int mode, long nowMs) {
        if (mode == TelemetrySample.IDS_UNKNOWN) return;
        TelemetrySample before = bus.resolveReal(TelemetrySample.CH_IDS_MODE, nowMs);
        boolean changed = !before.isUsable(nowMs) || (int) Math.round(before.value) != mode;
        bus.publish(TelemetrySample.CH_IDS_MODE, TelemetrySample.SRC_NATIVE_OEM,
            mode, 0d, nowMs, 0L, true, false);
        Runnable r = TelemetryBus.driveModeChanged;
        if (changed && r != null) r.run();
    }

    /** The dial was used but its mode could not be read: show no mode instead of the previous one. */
    public static void onIdsModeUnreadable(TelemetryBus bus, long nowMs) {
        bus.publish(TelemetrySample.CH_IDS_MODE, TelemetrySample.SRC_NATIVE_OEM,
            TelemetrySample.IDS_UNKNOWN, 0d, nowMs, 0L, false, false);
    }

    /**
     * Pure, host-testable parser for selected IDS Drive Mode text or highlighted label.
     * Note: VehicleIDSDialog's full window text lists all 4 modes ("SNOW COMFORT SPORT SPORT+");
     * call this on the focused/selected node text or dedicated status label.
     */
    public static int parseIdsModeLabel(String text) {
        if (text == null) return TelemetrySample.IDS_UNKNOWN;
        String u = text.trim().toUpperCase(Locale.US);
        if (u.isEmpty()) return TelemetrySample.IDS_UNKNOWN;
        // Reject composite header containing multiple modes at once
        int hits = 0;
        if (u.contains("SNOW")) hits++;
        if (u.contains("COMFORT")) hits++;
        if (u.contains("SPORT")) hits++;
        if (hits > 1) return TelemetrySample.IDS_UNKNOWN;
        if (u.contains("SPORT+") || u.contains("SPORT PLUS") || u.contains("SPORTPLUS")) {
            return TelemetrySample.IDS_SPORT_PLUS;
        }
        if (u.contains("SPORT")) return TelemetrySample.IDS_SPORT;
        if (u.contains("COMFORT")) return TelemetrySample.IDS_COMFORT;
        if (u.contains("SNOW")) return TelemetrySample.IDS_SNOW;
        return TelemetrySample.IDS_UNKNOWN;
    }

    /**
     * Acura never marks a label as selected: it shows one highlight behind the active mode
     * ("ids_second_mode_selected_background") and the label lives in "ids_second_mode_text_view".
     * Ordinals with a visible highlight + ordinal/label pairs in, mode out. Two highlights = mid-change.
     */
    public static int idsModeFromHighlight(java.util.List<String> highlighted, java.util.Map<String, String> labels) {
        if (highlighted.size() != 1) return TelemetrySample.IDS_UNKNOWN;
        return parseIdsModeLabel(labels.get(highlighted.get(0)));
    }

    /** "com.honda.ids:id/ids_second_mode_text_view" + "_mode_text_view" -> "second"; null when it is another view. */
    public static String idsRowOf(String viewId, String suffix) {
        String head = "com.honda.ids:id/ids_";
        if (viewId == null || !viewId.startsWith(head) || !viewId.endsWith(suffix)) return null;
        if (viewId.length() <= head.length() + suffix.length()) return null;
        return viewId.substring(head.length(), viewId.length() - suffix.length());
    }

    /** Maps a raw VehicleIDSDialog knob step direction (+1 up / -1 down) from a known mode. */
    public static int stepIdsMode(int currentMode, int delta) {
        int cur = currentMode == TelemetrySample.IDS_UNKNOWN ? TelemetrySample.IDS_COMFORT : currentMode;
        int next = cur + delta;
        if (next < TelemetrySample.IDS_SNOW) next = TelemetrySample.IDS_SNOW;
        if (next > TelemetrySample.IDS_SPORT_PLUS) next = TelemetrySample.IDS_SPORT_PLUS;
        return next;
    }
}
