package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Parcelable;
import android.util.Log;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * T74: Maps turn-by-turn from the phone into Honda's navigation framework (the same calls the stock
 * head-unit app makes in GalNavigationFocusManagerService), so Honda's own screens and the instrument
 * display can show the next turn. The framework library (com.honda.auto.navigation, a system shared
 * library) is used through reflection only: nothing Honda-specific is compiled into this app, and if
 * the library or a call is missing the bridge logs it and does nothing. All framework calls run on one
 * background thread (they are binder calls). The pure mapping helpers are host-tested.
 */
final class HondaNavBridge {
    private static final String TAG = "RDX.NAV";
    private static final String PKG = "com.honda.auto.navigation.";
    static final String APP_NAME = "Hackura";

    // --- Pure mapping (stock GalNavigationFocusManagerService.translateEvent and onNextTurnDistance) ---

    /** Protos NextTurnEnum and TurnSide wire values. */
    static final int DEPART = 1, NAME_CHANGE = 2, SLIGHT_TURN = 3, TURN = 4, SHARP_TURN = 5, U_TURN = 6, ON_RAMP = 7, OFF_RAMP = 8,
        FORK = 9, MERGE = 10, ROUNDABOUT_ENTER = 11, ROUNDABOUT_EXIT = 12, ROUNDABOUT_ENTER_AND_EXIT = 13, STRAIGHT = 14,
        FERRY_BOAT = 16, FERRY_TRAIN = 17, DESTINATION = 19;
    static final int LEFT = 1, RIGHT = 2, UNSPECIFIED = 3;

    /** Honda ManeuverType name for a phone turn event. */
    static String maneuver(int event, int side, int turnNumber) {
        boolean l = side == LEFT, r = side == RIGHT;
        switch (event) {
            case DEPART: return "DRIVE_TO";
            case DESTINATION: return l ? "ARRIVING_LEFT" : r ? "ARRIVING_RIGHT" : "ARRIVING";
            case FERRY_BOAT: return "FERRY";
            case FERRY_TRAIN: return "TRAIN_FERRY";
            case FORK: return l ? "TRIFURCATION_LEFT" : r ? "TRIFURCATION_RIGHT" : side == UNSPECIFIED ? "TRIFURCATION_STRAIGHT" : "INVALID";
            case MERGE: return l ? "MERGE_LEFT" : r ? "MERGE_RIGHT" : side == UNSPECIFIED ? "CONTINUE" : "INVALID";
            case NAME_CHANGE: case STRAIGHT: return "CONTINUE";
            case OFF_RAMP: return l ? "EXIT_LEFT" : r ? "EXIT_RIGHT" : "INVALID";
            case ON_RAMP: return l ? "ENTER_MOTORWAY_LEFT" : r ? "ENTER_MOTORWAY_RIGHT" : "INVALID";
            case ROUNDABOUT_ENTER: return l ? "ROUNDABOUT_EURO_ENTER" : r ? "ROUNDABOUT_ENTER" : side == UNSPECIFIED ? "ROUNDABOUT_GENERIC" : "INVALID";
            case ROUNDABOUT_EXIT: return l ? "ROUNDABOUT_EURO_EXIT" : r ? "ROUNDABOUT_EXIT" : side == UNSPECIFIED ? "ROUNDABOUT_GENERIC" : "INVALID";
            case ROUNDABOUT_ENTER_AND_EXIT:
                if (l) return turnNumber >= 1 && turnNumber <= 8 ? "ROUNDABOUT_EURO_" + (turnNumber * 45) : "ROUNDABOUT_EURO_GENERIC";
                if (r) return turnNumber >= 1 && turnNumber <= 8 ? "ROUNDABOUT_" + (turnNumber * 45) : "ROUNDABOUT_GENERIC";
                return "ROUNDABOUT_GENERIC";
            case SHARP_TURN: return l ? "SHARP_LEFT" : r ? "SHARP_RIGHT" : "INVALID";
            case SLIGHT_TURN: return l ? "GENTLE_LEFT" : r ? "GENTLE_RIGHT" : "INVALID";
            case U_TURN: return l ? "UTURN_LEFT" : r ? "UTURN_RIGHT" : "INVALID";
            case TURN: return l ? "LEFT" : r ? "RIGHT" : "INVALID";
            default: return "INVALID";
        }
    }

    /** Protos DistanceUnits: 1 m, 2 km, 3 km (1 decimal), 4 mi, 5 mi (1 decimal), 6 ft, 7 yd. Honda DistanceUnits name. */
    static String units(int displayUnit) {
        if (displayUnit == 6) return "FEET";
        if (displayUnit == 4 || displayUnit == 5) return "MILES";
        if (displayUnit == 2 || displayUnit == 3) return "KILOMETERS";
        return "METERS";
    }

    /** Stock progress bar: 0..100 over the last kilometre, -1 further out. */
    static int progress(int distanceMeters) { return distanceMeters >= 0 && distanceMeters <= 1000 ? 100 - distanceMeters * 100 / 1000 : -1; }

    // --- Runtime bridge (reflection; every failure is logged and disables the bridge for this session) ---

    private final Context context;
    private final HandlerThread thread = new HandlerThread("RDX-NAV");
    private final Handler worker;
    private Object appManager, focusListener;
    private boolean registered, dead;
    private volatile boolean focused; // written by the listener proxy, read on the worker
    private long maneuverId = -1;
    /** Latest data, also served to the framework through HondaNavProviderService. */
    static volatile Object currentManeuver, currentRouteInfo, currentGuidance;

    HondaNavBridge(Context c) {
        context = c.getApplicationContext();
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    private Class<?> cls(String name) throws ClassNotFoundException { return Class.forName(PKG + name, true, context.getClassLoader()); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object enumValue(String type, String name) throws Exception { return Enum.valueOf((Class) cls(type), name); }

    private void fail(String step, Throwable e) {
        dead = true;
        Log.w(TAG, "NAV_BRIDGE_OFF step=" + step + " " + e.getClass().getSimpleName() + ": " + e.getMessage());
    }

    /** Registers Hackura as a Honda navigation app (once per session). */
    void start() {
        worker.post(new Runnable() { public void run() {
            if (dead || registered) return;
            try {
                Object manager = cls("managers.NavigationManager").getMethod("getInstance", Context.class).invoke(null, context);
                appManager = manager.getClass().getMethod("getNavigationAppManager").invoke(manager);
                Class<?> attrClass = cls("navigationapps.NaviAppAttribute");
                Object attr = attrClass.getConstructor(String.class, String.class).newInstance(APP_NAME, HondaNavProviderService.class.getName());
                attrClass.getMethod("setManeuverAttribute", boolean.class).invoke(attr, true);
                attrClass.getMethod("setRouteInfoVolatile", boolean.class).invoke(attr, true);
                attrClass.getMethod("setHasManeuverTypeImage", boolean.class).invoke(attr, false);
                attrClass.getMethod("setHasManeuverMapImageUpdate", boolean.class).invoke(attr, false);
                attrClass.getMethod("setCanCancelRoute", boolean.class).invoke(attr, false);
                int result = (Integer) appManager.getClass().getMethod("registerNaviApp", attrClass).invoke(appManager, attr);
                registered = result == 0 || result == -3; // stock accepts 0 and -3 (already registered)
                Log.i(TAG, "NAV_REGISTER result=" + result + " registered=" + registered);
                if (!registered) dead = true;
            } catch (Throwable e) { fail("register", e); }
        }});
    }

    /** Phone guidance became active: take Honda's guiding focus; inactive/unavailable: give it back. */
    void status(final int status) {
        worker.post(new Runnable() { public void run() {
            if (dead || !registered) return;
            try {
                if (status == com.google.android.projection.protocol.NavigationStatus.STATUS_ACTIVE && !focused) {
                    final Class<?> listenerClass = cls("managers.NavigationAppManager$GuidingFocusListener");
                    if (focusListener == null) focusListener = Proxy.newProxyInstance(listenerClass.getClassLoader(), new Class<?>[]{listenerClass},
                        new InvocationHandler() { public Object invoke(Object p, Method m, Object[] a) {
                            if ("onGuidingFocusLost".equals(m.getName())) { focused = false; Log.i(TAG, "NAV_FOCUS_LOST"); }
                            else if ("hashCode".equals(m.getName())) return System.identityHashCode(p);
                            else if ("equals".equals(m.getName())) return p == a[0];
                            else if ("toString".equals(m.getName())) return "HackuraGuidingFocus";
                            return null;
                        }});
                    int r = (Integer) appManager.getClass().getMethod("requestGuidingFocus", listenerClass).invoke(appManager, focusListener);
                    focused = r == 1;
                    Log.i(TAG, "NAV_FOCUS_REQUEST result=" + r);
                    if (focused) setGuidance("GUIDANCE_ON_ROUTE");
                } else if (status != com.google.android.projection.protocol.NavigationStatus.STATUS_ACTIVE && focused) {
                    release("phone status " + status);
                }
            } catch (Throwable e) { fail("focus", e); }
        }});
    }

    private void setGuidance(String name) throws Exception {
        Object g = enumValue("navigationinfo.GuidanceStatus", name);
        currentGuidance = g;
        int r = (Integer) appManager.getClass().getMethod("setGuidanceStatus", g.getClass()).invoke(appManager, g);
        Log.i(TAG, "NAV_GUIDANCE " + name + " result=" + r);
    }

    void nextTurn(final String road, final int side, final int event, final int turnNumber) {
        worker.post(new Runnable() { public void run() {
            if (dead || !registered) return;
            try {
                Class<?> mc = cls("navigationinfo.Maneuver");
                Object m = mc.getConstructor().newInstance();
                maneuverId++;
                mc.getMethod("setId", long.class).invoke(m, maneuverId);
                String type = maneuver(event, side, turnNumber);
                Object t = enumValue("navigationinfo.ManeuverType", type);
                mc.getMethod("setManeuverType", t.getClass()).invoke(m, t);
                mc.getMethod("setStreet", String.class).invoke(m, road == null ? "" : road);
                currentManeuver = m;
                if (!focused) { Log.i(TAG, "NAV_TURN " + type + " held (no guiding focus)"); return; }
                List<Object> list = new ArrayList<Object>();
                list.add(m);
                int r = (Integer) appManager.getClass().getMethod("setManeuvers", List.class).invoke(appManager, list);
                Log.i(TAG, "NAV_TURN " + type + " roadLen=" + (road == null ? 0 : road.length()) + " result=" + r);
            } catch (Throwable e) { fail("turn", e); }
        }});
    }

    void distance(final int meters, final int seconds, final int displayE3, final int unit) {
        worker.post(new Runnable() { public void run() {
            if (dead || !registered || meters < 0 || maneuverId < 0) return;
            try {
                Class<?> dc = cls("navigationinfo.Distance");
                Object d = dc.getConstructor().newInstance();
                Object u = enumValue("navigationinfo.DistanceUnits", units(unit));
                dc.getMethod("setUnits", u.getClass()).invoke(d, u);
                float shown = displayE3 * 0.001f;
                if (unit == 3 || unit == 5) shown = Math.nextUp(shown); // stock rounding for 1-decimal units
                dc.getMethod("setValue", double.class).invoke(d, (double) shown);
                Class<?> rc = cls("navigationinfo.RouteInfoVolatile");
                Object ri = rc.getConstructor().newInstance();
                rc.getMethod("setManeuverId", long.class).invoke(ri, maneuverId);
                rc.getMethod("setDistanceToManeuver", dc).invoke(ri, d);
                rc.getMethod("setTimeToManeuver", int.class).invoke(ri, seconds);
                rc.getMethod("setManeuverProgress", int.class).invoke(ri, progress(meters));
                currentRouteInfo = ri;
                if (!focused) return;
                appManager.getClass().getMethod("setRouteInfoVolatile", rc).invoke(appManager, ri);
            } catch (Throwable e) { fail("distance", e); }
        }});
    }

    private void release(String why) {
        if (!focused || appManager == null) return;
        try { setGuidance("IDLE"); } catch (Throwable e) { Log.w(TAG, "NAV_IDLE_FAILED " + e.getClass().getSimpleName()); }
        try {
            Class<?> listenerClass = cls("managers.NavigationAppManager$GuidingFocusListener");
            int r = (Integer) appManager.getClass().getMethod("abandonGuidingFocus", listenerClass).invoke(appManager, focusListener);
            Log.i(TAG, "NAV_FOCUS_ABANDON why=" + why + " result=" + r);
        } catch (Throwable e) { Log.w(TAG, "NAV_ABANDON_FAILED " + e.getClass().getSimpleName()); }
        focused = false;
    }

    /** Session over: give guiding focus back, unregister and stop the worker. */
    void stop() {
        worker.post(new Runnable() { public void run() {
            release("session end");
            if (registered && appManager != null) {
                try {
                    int r = (Integer) appManager.getClass().getMethod("unregisterNaviApp", String.class).invoke(appManager, APP_NAME); // stock unregisters by app name ("Android Auto")
                    Log.i(TAG, "NAV_UNREGISTER result=" + r);
                } catch (Throwable e) { Log.w(TAG, "NAV_UNREGISTER_FAILED " + e.getClass().getSimpleName()); }
            }
            registered = false;
            currentManeuver = currentRouteInfo = currentGuidance = null;
            thread.quitSafely();
        }});
    }

    /** For the provider binder: writes a Parcelable (or null) the way AIDL does. */
    static void writeParcelable(android.os.Parcel reply, Object value) {
        if (value instanceof Parcelable) { reply.writeInt(1); ((Parcelable) value).writeToParcel(reply, 1); }
        else reply.writeInt(0);
    }
}
