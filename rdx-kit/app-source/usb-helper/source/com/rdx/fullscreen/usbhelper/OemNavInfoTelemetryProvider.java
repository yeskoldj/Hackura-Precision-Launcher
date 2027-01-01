package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;

/**
 * $0 OEM Navigation Info Telemetry Provider (Reflection-only against com.honda.auto.navigation).
 *
 * Bytecode audit of com.honda.navigationframework.apk confirmed NavigationInfoServiceImpl has
 * ZERO signature|system checks on:
 *  - registerRoadInfoListener(String naviApp, RoadInfoChangedListener)
 *      -> onCurrentRoadInfoUpdate(street, locality, adminArea, country, speedLimit, SpeedUnits)
 *  - registerCompassListener(CompassChangedListener)
 *      -> onCompassChanged(Direction)
 *
 * Publishes real OEM Posted Speed Limit (CH_SPEED_LIMIT), current Street Name, and OEM Compass
 * (CH_OEM_COMPASS, works even at 0 mph while parked!) directly into TelemetryBus.
 */
public final class OemNavInfoTelemetryProvider implements TelemetryProvider {
    private static final String TAG = "RDX.OEMNAV";
    private static final String PKG = "com.honda.auto.navigation.";
    private static final long STALE_ROAD_MS = 300000L; // 5 min (road info is event-driven on road change)

    private final Context context;
    private final TelemetryBus bus;
    private HandlerThread thread;
    private Handler worker;
    private Object navInfoMgr;
    private Object roadListener;
    private Object compassListener;
    private String registeredRoadApp = "";
    private volatile boolean connected;
    private volatile String lastStreet = "";
    private volatile String lastLocality = "";
    private volatile String lastCompassDir = "";

    public OemNavInfoTelemetryProvider(Context context, TelemetryBus bus) {
        this.context = context.getApplicationContext();
        this.bus = bus;
    }

    @Override public int getSourceId() { return TelemetrySample.SRC_NATIVE_OEM; }
    @Override public String getName() { return "Acura OEM NavigationInfo"; }
    @Override public boolean isSimulated() { return false; }
    @Override public boolean isConnected() { return connected; }

    public String getLastStreet() { return lastStreet; }
    public String getLastLocality() { return lastLocality; }
    public String getLastCompassDir() { return lastCompassDir; }

    /** Pure, host-testable mapper from Honda Direction enum name to compass degrees (0..315, or -1). */
    public static double directionNameToDegrees(String dirName) {
        if (dirName == null) return -1d;
        String u = dirName.trim().toUpperCase(Locale.US);
        if ("NORTH".equals(u) || "N".equals(u)) return 0d;
        if ("NORTHEAST".equals(u) || "NORTH_EAST".equals(u) || "NE".equals(u)) return 45d;
        if ("EAST".equals(u) || "E".equals(u)) return 90d;
        if ("SOUTHEAST".equals(u) || "SOUTH_EAST".equals(u) || "SE".equals(u)) return 135d;
        if ("SOUTH".equals(u) || "S".equals(u)) return 180d;
        if ("SOUTHWEST".equals(u) || "SOUTH_WEST".equals(u) || "SW".equals(u)) return 225d;
        if ("WEST".equals(u) || "W".equals(u)) return 270d;
        if ("NORTHWEST".equals(u) || "NORTH_WEST".equals(u) || "NW".equals(u)) return 315d;
        return -1d;
    }

    /** Pure, host-testable speed-limit sanitizer (returns 0 if invalid/unknown; flags km/h via units name). */
    public static boolean isKmhUnitName(String unitName) {
        if (unitName == null) return false;
        String u = unitName.toUpperCase(Locale.US);
        return u.contains("KM") || u.contains("KILOMETER");
    }

    /**
     * Pure, host-testable speed limit unit converter (MPH <-> KM/H).
     * Returns 0 if the raw limit is unknown, non-positive, NaN, or out of sane bounds (>200).
     */
    public static int convertSpeedLimit(double rawLimit, boolean limitIsKmh, boolean displayKmh) {
        if (Double.isNaN(rawLimit) || Double.isInfinite(rawLimit) || rawLimit <= 0d || rawLimit > 200d) {
            return 0;
        }
        if (limitIsKmh == displayKmh) return (int) Math.round(rawLimit);
        double converted = limitIsKmh ? (rawLimit / 1.609344d) : (rawLimit * 1.609344d);
        return (int) Math.round(converted);
    }

    /**
     * Safe over-limit alert predicate: NEVER triggers an alert when speed limit is null,
     * unknown (<=0), invalid, stale, or simulated, or when vehicle speed is <=0.
     */
    public static boolean isSpeedOverLimit(int displaySpeed, TelemetrySample limitSample,
            boolean displayKmh, long nowMs, int marginUnits) {
        if (displaySpeed <= 0 || limitSample == null || limitSample.simulated || !limitSample.isUsable(nowMs)) {
            return false;
        }
        int converted = convertSpeedLimit(limitSample.value, limitSample.value2 >= 0.5d, displayKmh);
        if (converted <= 0) return false;
        return displaySpeed > (converted + Math.max(0, marginUnits));
    }

    @Override
    public synchronized void start() {
        if (thread != null) return;
        thread = new HandlerThread("RDX-OEMNAV");
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(new Runnable() {
            @Override public void run() { startOnWorker(); }
        });
    }

    private void startOnWorker() {
        try {
            ClassLoader cl = context.getClassLoader();
            Class<?> mgrCls = Class.forName(PKG + "managers.NavigationInfoManager", true, cl);
            Method getInst = mgrCls.getMethod("getInstance", Context.class);
            navInfoMgr = getInst.invoke(null, context);
            if (navInfoMgr == null) {
                Log.w(TAG, "OEMNAV_NO_MANAGER");
                return;
            }

            // Try to find active/OEM navigation app name (e.g. "com.honda.tjba.navigation" or active app)
            String targetApp = "com.honda.tjba.navigation";
            try {
                Method mActive = mgrCls.getMethod("getActiveNaviApp");
                Object active = mActive.invoke(navInfoMgr);
                if (active != null && !active.toString().isEmpty() && !"Hackura".equals(active.toString())) {
                    targetApp = active.toString();
                }
            } catch (Throwable ignored) { }

            Class<?> roadCls = Class.forName(PKG + "managers.NavigationInfoManager$RoadInfoChangedListener", true, cl);
            roadListener = Proxy.newProxyInstance(cl, new Class<?>[] { roadCls }, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) {
                    if ("onCurrentRoadInfoUpdate".equals(method.getName()) && args != null && args.length >= 6) {
                        String street = args[0] != null ? args[0].toString().trim() : "";
                        String locality = args[1] != null ? args[1].toString().trim() : "";
                        int limit = args[4] instanceof Number ? ((Number) args[4]).intValue() : 0;
                        String unitStr = args[5] != null ? args[5].toString() : "MPH";
                        boolean isKmh = isKmhUnitName(unitStr);
                        lastStreet = street;
                        lastLocality = locality;
                        long now = SystemClock.elapsedRealtime();
                        boolean validLimit = limit > 0 && limit <= 200;
                        bus.publish(TelemetrySample.CH_SPEED_LIMIT, TelemetrySample.SRC_NATIVE_OEM,
                            limit, isKmh ? 1d : 0d, now, STALE_ROAD_MS, validLimit, false);
                        Log.i(TAG, "OEM_ROAD streetLen=" + (street == null ? 0 : street.length()) + " limit=" + limit + " unit=" + unitStr);
                    }
                    return null;
                }
            });

            int rcRoad = -1;
            try {
                Method regRoad = mgrCls.getMethod("registerRoadInfoListener", String.class, roadCls);
                Object r = regRoad.invoke(navInfoMgr, targetApp, roadListener);
                rcRoad = r instanceof Number ? ((Number) r).intValue() : 0;
                registeredRoadApp = targetApp;
            } catch (Throwable t) {
                Log.w(TAG, "OEMNAV_ROAD_REG_ERR: " + t.getMessage());
            }

            Class<?> compCls = Class.forName(PKG + "managers.NavigationInfoManager$CompassChangedListener", true, cl);
            compassListener = Proxy.newProxyInstance(cl, new Class<?>[] { compCls }, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) {
                    if ("onCompassChanged".equals(method.getName()) && args != null && args.length >= 1 && args[0] != null) {
                        String dir = args[0].toString();
                        lastCompassDir = dir;
                        double deg = directionNameToDegrees(dir);
                        if (deg >= 0d) {
                            bus.publish(TelemetrySample.CH_BEARING_DEG, TelemetrySample.SRC_NATIVE_OEM,
                                deg, 0d, SystemClock.elapsedRealtime(), 0L, true, false);
                        }
                    }
                    return null;
                }
            });

            int rcComp = -1;
            try {
                Method regComp = mgrCls.getMethod("registerCompassListener", compCls);
                Object r = regComp.invoke(navInfoMgr, compassListener);
                rcComp = r instanceof Number ? ((Number) r).intValue() : 0;
            } catch (Throwable t) {
                Log.w(TAG, "OEMNAV_COMPASS_REG_ERR: " + t.getMessage());
            }

            connected = (rcRoad == 0 || rcComp == 0);
            Log.i(TAG, "OEMNAV_STARTED app=" + targetApp + " rcRoad=" + rcRoad + " rcComp=" + rcComp);
        } catch (Throwable t) {
            Log.w(TAG, "OEMNAV_START_FAIL: " + t.getMessage());
        }
    }

    @Override
    public synchronized void stop() {
        connected = false;
        final Object mgr = navInfoMgr;
        final Object rl = roadListener;
        final Object clObj = compassListener;
        final String app = registeredRoadApp;
        navInfoMgr = null;
        roadListener = null;
        compassListener = null;
        if (worker != null && mgr != null) {
            worker.post(new Runnable() {
                @Override public void run() {
                    try {
                        Class<?> mgrCls = mgr.getClass();
                        if (rl != null) {
                            Class<?> roadCls = Class.forName(PKG + "managers.NavigationInfoManager$RoadInfoChangedListener",
                                true, context.getClassLoader());
                            mgrCls.getMethod("unregisterRoadInfoListener", String.class, roadCls).invoke(mgr, app, rl);
                        }
                        if (clObj != null) {
                            Class<?> compCls = Class.forName(PKG + "managers.NavigationInfoManager$CompassChangedListener",
                                true, context.getClassLoader());
                            mgrCls.getMethod("unregisterCompassListener", compCls).invoke(mgr, clObj);
                        }
                    } catch (Throwable ignored) { }
                }
            });
        }
        if (thread != null) {
            thread.quitSafely();
            thread = null;
            worker = null;
        }
    }
}
