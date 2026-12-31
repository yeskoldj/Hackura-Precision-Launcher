package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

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

    /** Single process-wide serial worker so AaSessionService and CarLauncherView NEVER race on registerNaviApp/unregisterNaviApp. */
    private static final HandlerThread SHARED_THREAD;
    private static final Handler SHARED_WORKER;
    static {
        SHARED_THREAD = new HandlerThread("RDX-NAV");
        SHARED_THREAD.start();
        SHARED_WORKER = new Handler(SHARED_THREAD.getLooper());
    }

    private final Context context;
    private final Handler worker = SHARED_WORKER;
    private Object appManager, focusListener;
    private boolean registered, registeredBitmaps, dead, stopped;
    private volatile boolean focused; // written by the listener proxy, read on the worker
    private volatile boolean aaNavActive;
    private long maneuverId = -1;
    private long lastRecoverAt;
    /** Latest data, also served to the framework through HondaNavProviderService. */
    static volatile Object currentManeuver, currentRouteInfo, currentGuidance;
    /** Active session/standalone bridge (always manipulated serially on SHARED_WORKER). */
    private static volatile HondaNavBridge activeBridge;

    // Saved Cluster MID Gauge preferences (applied live whenever AA navigation is idle)
    private static volatile int wantedGaugeMode = 0;
    private static volatile int wantedNowPlayingStyle = NowPlayingMidLogic.STYLE_MEDIA_ONLY;
    private static volatile int wantedTopMode = 0;
    private static volatile boolean wantedGaugeKmh = false;
    private static volatile boolean wantedShowTrip = false;
    private static volatile boolean wantedNavSpeed = true;
    private static volatile boolean wantedFull24h = false;
    private static volatile int wantedGaugeAccent = 0xFFFF0033;

    // Latest active AA turn-by-turn & distance state (for live speed overlay refresh without losing distance)
    private String lastNavRoad = "";
    private int lastNavEvent = STRAIGHT, lastNavSide = UNSPECIFIED, lastNavTurnNumber = 0;
    private boolean hasLastNavTurn;
    private int lastNavSpeedShown = Integer.MIN_VALUE;
    private long lastNavSpeedPushAt;
    private int lastDistMeters = -1, lastDistSeconds, lastDistDisplayE3, lastDistUnit;
    private boolean hasLastNavDist;
    private long lastDistAt;
    private int lastCueStep = Integer.MIN_VALUE;
    private boolean cueScheduled;
    /** Keeps the arrow growing smoothly between two distances from the phone. Stops itself when idle. */
    private final Runnable cueTick = new Runnable() { public void run() {
        cueScheduled = false;
        if (dead || stopped || !registeredBitmaps || !aaNavActive || !hasLastNavTurn || !hasLastNavDist) return;
        long now = SystemClock.elapsedRealtime();
        if (NavCue.step(cueDistance(now)) != lastCueStep && now - lastNavSpeedPushAt >= NavCue.TICK_MS - 20L) pushNavFrame(true);
        if (now - lastDistAt < NavCue.MAX_FILL_MS) scheduleCue();
    }};

    private boolean mapScheduled;
    /** Refreshes the Mini Map while guidance is active and that view is selected. Stops itself otherwise. */
    private final Runnable mapTick = new Runnable() { public void run() {
        mapScheduled = false;
        if (dead || stopped || !registeredBitmaps || !aaNavActive || !hasLastNavTurn
                || HondaNavProviderService.liveNavView != HondaNavProviderService.NAV_VIEW_MAP) {
            HondaNavProviderService.liveNavMap = null;
            return;
        }
        AaOverlayService.captureNavMap(worker, mapReady);
        scheduleMap();
    }};
    private final Runnable mapReady = new Runnable() { public void run() {
        if (SystemClock.elapsedRealtime() - lastNavSpeedPushAt >= NavCue.TICK_MS - 20L) pushNavFrame(true);
    }};

    private void scheduleMap() {
        if (mapScheduled || HondaNavProviderService.liveNavView != HondaNavProviderService.NAV_VIEW_MAP) return;
        mapScheduled = true;
        worker.postDelayed(mapTick, AaOverlayService.navMapPace.waitMs());
    }

    // Live GPS + sprint + trip state for Cluster MID Gauge (managed on worker thread)
    private boolean gaugeRunning;
    private boolean gaugeGpsRegistered;
    private boolean gaugeHasFix;
    private float gaugeSpeedMps;
    private float gaugeMaxSpeedMps;
    private float gaugeBearing = Float.NaN;
    private boolean gaugeHasAlt;
    private double gaugeAltMeters;
    private Location lastTripLoc;
    private double tripMeters;
    private long gaugeDriveStartMs = SystemClock.elapsedRealtime();
    private int sprintState; // 0=stop to arm, 1=armed, 2=running, 3=finished
    private long sprintStartMs;
    private long lastSprintMs;
    private long bestSprintMs;
    private int gaugeSlot;
    private int lastGaugeSpeed = Integer.MIN_VALUE;
    private String lastGaugeTop = "";
    private String lastGaugeClock = "";
    private int lastGaugeMode = -1;
    private int lastGaugeSprintState = -1;
    private boolean lastGaugeKmh;
    private boolean lastGaugeTrip;
    private int lastGaugeTripTenths = -1;
    private int lastGaugeAccent;
    private String lastMediaSig = "";
    private String lastSportSig = "";
    private String lastMarqueeKey = "";
    private int mediaMarqueeTick = 0;
    private long lastMarqueeStepAt = 0L;
    private long lastGaugePushAt;
    private final SimpleDateFormat fmt12 = new SimpleDateFormat("h:mm", Locale.US);
    private final SimpleDateFormat fmt24 = new SimpleDateFormat("HH:mm", Locale.US);

    private final Runnable gaugePeriodicTick = new Runnable() {
        @Override public void run() {
            if (!gaugeRunning || aaNavActive || dead) return;
            boolean sportMode = wantedGaugeMode >= SportCockpitMidRenderer.MID_SPORT_G_SPEED
                && wantedGaugeMode <= SportCockpitMidRenderer.MID_IDS_PERF_BAR;
            boolean nowPlaying = wantedGaugeMode == NowPlayingMidLogic.MID_NOW_PLAYING;
            pushGaugeFrame(false);
            long interval = sportMode ? 200L : (nowPlaying ? 1500L : ((wantedGaugeMode == 3 && sprintState == 2) ? 250L : 1000L));
            worker.postDelayed(this, interval);
        }
    };

    private final LocationListener gaugeGpsListener = new LocationListener() {
        @Override public void onLocationChanged(final Location loc) {
            if (loc == null) return;
            worker.post(new Runnable() { @Override public void run() {
                gaugeHasFix = true;
                float spd = loc.hasSpeed() ? Math.max(0f, loc.getSpeed()) : 0f;
                gaugeSpeedMps = spd;
                if (spd > gaugeMaxSpeedMps && spd < 120f) gaugeMaxSpeedMps = spd;
                if (loc.hasBearing() && spd >= 1.0f) gaugeBearing = loc.getBearing();
                if (loc.hasAltitude()) {
                    gaugeHasAlt = true;
                    gaugeAltMeters = loc.getAltitude();
                }
                long nowMs = SystemClock.elapsedRealtime();
                TelemetryBus bus = TelemetryBus.get();
                bus.publish(TelemetrySample.CH_SPEED_MPS, TelemetrySample.SRC_GPS,
                    spd, loc.hasAccuracy() ? loc.getAccuracy() : -1d, nowMs, 5000L, true, false);
                if (loc.hasAltitude()) {
                    bus.publish(TelemetrySample.CH_ALTITUDE_M, TelemetrySample.SRC_GPS,
                        loc.getAltitude(), 0d, nowMs, 10000L, true, false);
                }
                if (loc.hasBearing() && spd >= 1.0f) {
                    bus.publish(TelemetrySample.CH_BEARING_DEG, TelemetrySample.SRC_GPS,
                        loc.getBearing(), 0d, nowMs, 10000L, true, false);
                }
                if (lastTripLoc != null && spd >= 1.0f && (!loc.hasAccuracy() || loc.getAccuracy() <= 25f)) {
                    float delta = lastTripLoc.distanceTo(loc);
                    if (delta > 0.5f && delta < 300f) tripMeters += delta;
                }
                if (!loc.hasAccuracy() || loc.getAccuracy() <= 25f) lastTripLoc = loc;
                if (gaugeRunning && !aaNavActive) pushGaugeFrame(false);
                else if (aaNavActive && registeredBitmaps && wantedNavSpeed && hasLastNavTurn) pushNavSpeedUpdate();
            }});
        }
        @Override public void onStatusChanged(String p, int s, Bundle e) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    HondaNavBridge(Context c) {
        context = c.getApplicationContext();
    }

    private Class<?> cls(String name) throws ClassNotFoundException { return Class.forName(PKG + name, true, context.getClassLoader()); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object enumValue(String type, String name) throws Exception { return Enum.valueOf((Class) cls(type), name); }

    private void fail(String step, Throwable e) {
        dead = true;
        Log.w(TAG, "NAV_BRIDGE_OFF step=" + step + " " + e.getClass().getSimpleName() + ": " + e.getMessage());
    }

    /** Registers Hackura as a Honda navigation app (once per session), cleanly handing off any prior standalone bridge on the same serial worker. */
    void start() {
        worker.post(new Runnable() { public void run() {
            if (dead || stopped) return;
            HondaNavBridge prev = activeBridge;
            if (prev != null && prev != HondaNavBridge.this) {
                boolean wasReg = prev.registered;
                prev.stopOnWorker(false);
                if (wasReg) { try { Thread.sleep(200L); } catch (InterruptedException ignored) { } }
            }
            activeBridge = HondaNavBridge.this;
            if (registered) return;
            if (wantedGaugeMode > 0) {
                syncGaugeOnWorker();
            } else {
                registerInternal(wantedNavSpeed);
            }
        }});
    }

    /** Called by CarLauncherView when the user changes Cluster MID style, top info, units, trip, Nav MID speed, clock, or theme. */
    static void configureClusterGauge(final Context ctx, int mode, int topMode, boolean kmh, boolean showTrip, boolean navSpeed, boolean full24h, int accent) {
        configureClusterGauge(ctx, mode, topMode, kmh, showTrip, navSpeed, full24h, accent, wantedNowPlayingStyle);
    }

    /** Full Cluster MID configuration including Now Playing MID display style (0=Media Only, 1=Media+Speed, 2=Media+Road Info). */
    static void configureClusterGauge(final Context ctx, int mode, int topMode, boolean kmh, boolean showTrip, boolean navSpeed, boolean full24h, int accent, int nowPlayingStyle) {
        wantedGaugeMode = (mode == NowPlayingMidLogic.MID_NOW_PLAYING
            || (mode >= SportCockpitMidRenderer.MID_SPORT_G_SPEED
                && mode <= SportCockpitMidRenderer.MID_IDS_PERF_BAR))
            ? mode : CockpitLogic.normalizeClusterMode(mode);
        wantedNowPlayingStyle = NowPlayingMidLogic.normalizeStyle(nowPlayingStyle);
        wantedTopMode = CockpitLogic.normalizeClusterTop(topMode);
        wantedGaugeKmh = kmh;
        wantedShowTrip = showTrip;
        wantedNavSpeed = navSpeed;
        wantedFull24h = full24h;
        wantedGaugeAccent = accent;
        HondaNavProviderService.liveNavSpeed = navSpeed;
        HondaNavProviderService.liveKmh = kmh;
        HondaNavProviderService.liveAccent = accent;
        HondaNavProviderService.liveNowPlayingStyle = wantedNowPlayingStyle;
        SHARED_WORKER.post(new Runnable() { @Override public void run() {
            HondaNavBridge b = activeBridge;
            if (b == null && wantedGaugeMode > 0 && ctx != null) {
                b = new HondaNavBridge(ctx);
                activeBridge = b;
            }
            if (b != null) {
                if (wantedGaugeMode > 0) b.dead = false;
                if (b.aaNavActive && b.registeredBitmaps) {
                    if (wantedNavSpeed) b.startGaugeGps();
                    else b.stopGaugeGps();
                    if (b.hasLastNavTurn) { b.pushNavFrame(true); b.scheduleMap(); }
                } else {
                    b.syncGaugeOnWorker();
                }
            } else {
                HondaNavProviderService.liveGaugeMode = 0;
            }
        }});
    }

    /** Event-driven refresh hook when AA or Car Browser media metadata/state changes. */
    static void notifyMediaChanged() {
        if (wantedGaugeMode != NowPlayingMidLogic.MID_NOW_PLAYING) return;
        SHARED_WORKER.post(new Runnable() { @Override public void run() {
            HondaNavBridge b = activeBridge;
            if (b != null && b.gaugeRunning && !b.aaNavActive && !b.dead
                    && wantedGaugeMode == NowPlayingMidLogic.MID_NOW_PLAYING) {
                b.pushGaugeFrame(false);
            }
        }});
    }

    private void startGaugeGps() {
        if (gaugeGpsRegistered) return;
        try {
            final LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) {
                new Handler(Looper.getMainLooper()).post(new Runnable() { @Override public void run() {
                    try {
                        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 400L, 0f, gaugeGpsListener, Looper.getMainLooper());
                    } catch (RuntimeException ignored) { }
                }});
                gaugeGpsRegistered = true;
            }
        } catch (RuntimeException ignored) { }
    }

    private void stopGaugeGps() {
        worker.removeCallbacks(gaugePeriodicTick);
        if (!gaugeGpsRegistered) return;
        gaugeGpsRegistered = false;
        try {
            final LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) {
                new Handler(Looper.getMainLooper()).post(new Runnable() { @Override public void run() {
                    try { lm.removeUpdates(gaugeGpsListener); } catch (RuntimeException ignored) { }
                }});
            }
        } catch (RuntimeException ignored) { }
    }

    private boolean waitForProviderBind(long sinceMs) {
        for (int w = 0; w < 25; w++) {
            if (HondaNavProviderService.lastBoundAt >= sinceMs || HondaNavProviderService.lastEnabledAt >= sinceMs) {
                try { Thread.sleep(120L); } catch (InterruptedException ignored) { }
                return true;
            }
            try { Thread.sleep(100L); } catch (InterruptedException ignored) { break; }
        }
        return false;
    }

    private boolean requestFocusWithRetry() throws Exception {
        final Class<?> listenerClass = cls("managers.NavigationAppManager$GuidingFocusListener");
        if (focusListener == null) focusListener = Proxy.newProxyInstance(listenerClass.getClassLoader(), new Class<?>[]{listenerClass},
            new InvocationHandler() { public Object invoke(Object p, Method m, Object[] a) {
                if ("onGuidingFocusLost".equals(m.getName())) {
                    focused = false;
                    gaugeRunning = false;
                    if (activeBridge == HondaNavBridge.this && !stopped) {
                        HondaNavProviderService.liveGaugeMode = 0;
                        HondaNavProviderService.navActive = false;
                    }
                    Log.i(TAG, "NAV_FOCUS_LOST active=" + (activeBridge == HondaNavBridge.this));
                }
                else if ("hashCode".equals(m.getName())) return System.identityHashCode(p);
                else if ("equals".equals(m.getName())) return p == a[0];
                else if ("toString".equals(m.getName())) return "HackuraGuidingFocus";
                return null;
            }});
        for (int attempt = 0; attempt < 3; attempt++) {
            int r = (Integer) appManager.getClass().getMethod("requestGuidingFocus", listenerClass).invoke(appManager, focusListener);
            if (r == 1) { focused = true; return true; }
            try { Thread.sleep(350L); } catch (InterruptedException ignored) { break; }
        }
        focused = false;
        return false;
    }

    /** Reconciles the live Cluster MID Gauge with user setting + active AA navigation state. Runs on worker. */
    private void syncGaugeOnWorker() {
        if (dead || stopped) return;
        int mode = wantedGaugeMode;
        if (mode <= 0 || aaNavActive) {
            boolean wasGauge = gaugeRunning;
            gaugeRunning = false;
            HondaNavProviderService.liveGaugeMode = 0;
            stopGaugeGps();
            if (wasGauge && !aaNavActive) {
                release("cluster gauge off");
                currentManeuver = currentRouteInfo = null;
                if (registered && registeredBitmaps && appManager != null) {
                    try { appManager.getClass().getMethod("unregisterNaviApp", String.class).invoke(appManager, APP_NAME); } catch (Throwable ignored) { }
                    registered = false;
                    registeredBitmaps = false;
                    registerInternal(false);
                }
            }
            return;
        }
        try {
            if (!registered || !registeredBitmaps) {
                if (registered && appManager != null) {
                    try { appManager.getClass().getMethod("unregisterNaviApp", String.class).invoke(appManager, APP_NAME); } catch (Throwable ignored) { }
                    registered = false;
                    registeredBitmaps = false;
                    try { Thread.sleep(200L); } catch (InterruptedException ignored) { }
                }
                long t0 = SystemClock.elapsedRealtime();
                if (!registerInternal(true)) return;
                waitForProviderBind(t0);
            }
            if (!focused) {
                if (!requestFocusWithRetry()) {
                    Log.w(TAG, "CLUSTER_GAUGE_NO_FOCUS");
                    return;
                }
                setGuidance("GUIDANCE_ON_ROUTE");
            }
            gaugeRunning = true;
            startGaugeGps();
            pushGaugeFrame(true);
            worker.removeCallbacks(gaugePeriodicTick);
            worker.postDelayed(gaugePeriodicTick, 1000L);
        } catch (Throwable e) {
            Log.w(TAG, "CLUSTER_GAUGE_ERR " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private void updateSprintState(int speedVal, boolean kmh, long now) {
        int target = kmh ? 100 : 60;
        if (!gaugeHasFix) { sprintState = 0; return; }
        if (speedVal <= 0) {
            sprintState = 1; // armed at standstill
            sprintStartMs = 0L;
            return;
        }
        if (sprintState == 1 && speedVal >= 2) {
            sprintState = 2; // launched!
            sprintStartMs = now;
            lastSprintMs = 0L;
        }
        if (sprintState == 2) {
            long elapsed = Math.max(100L, now - sprintStartMs);
            lastSprintMs = elapsed;
            if (speedVal >= target) {
                sprintState = 3; // completed 0-60 / 0-100!
                if (bestSprintMs == 0L || elapsed < bestSprintMs) bestSprintMs = elapsed;
            }
        }
    }

    /** Sends one live gauge frame to the OEM speedometer MID (rate-limited to 2.5 Hz, change-driven). */
    private void pushGaugeFrame(boolean force) {
        if (!gaugeRunning || !focused || dead || appManager == null || aaNavActive) return;
        int mode = wantedGaugeMode;
        int topMode = wantedTopMode;
        boolean kmh = wantedGaugeKmh;
        boolean showTrip = wantedShowTrip;
        int accent = wantedGaugeAccent;
        long now = SystemClock.elapsedRealtime();

        int val = CockpitLogic.speedDisplay(gaugeSpeedMps, kmh);
        int maxVal = CockpitLogic.speedDisplay(gaugeMaxSpeedMps, kmh);
        String top;
        int tripTenths = -1;
        String clockStr = "";
        if (mode == NowPlayingMidLogic.MID_NOW_PLAYING) {
            sprintState = 0;
            int npStyle = wantedNowPlayingStyle;
            NowPlayingMidLogic.TrackInfo track = NowPlayingMidRenderer.currentTrack();
            int speedLimit = (npStyle == NowPlayingMidLogic.STYLE_MEDIA_ROAD)
                ? NowPlayingMidRenderer.resolvedOemSpeedLimit(TelemetryBus.get(), now, kmh) : 0;
            boolean overLimit = (npStyle == NowPlayingMidLogic.STYLE_MEDIA_ROAD && speedLimit > 0)
                && NowPlayingMidRenderer.isOverOemSpeedLimit(TelemetryBus.get(), now, val, kmh);
            TelemetrySample ids = TelemetryBus.get().resolveReal(TelemetrySample.CH_IDS_MODE, now);
            int idsMode = (ids != null && ids.isUsable(now)) ? (int) Math.round(ids.value) : -1;

            // Cleanly alternate Song Title <-> Artist every 3.5s on Honda's static OEM top text line
            String fullMedia = NowPlayingMidLogic.fullMediaLine(track);
            if (!fullMedia.equals(lastMarqueeKey)) {
                lastMarqueeKey = fullMedia;
                mediaMarqueeTick = 0;
                lastMarqueeStepAt = now;
            } else if (NowPlayingMidLogic.hasAlternatingPages(track)
                    && now - lastMarqueeStepAt >= NowPlayingMidLogic.PAGE_DWELL_MS) {
                mediaMarqueeTick ^= 1;
                lastMarqueeStepAt = now;
            }
            top = NowPlayingMidLogic.formatStreetLine(track, npStyle, val, kmh, speedLimit, mediaMarqueeTick);

            String mediaSig = NowPlayingMidLogic.frameSignature(track, npStyle, val, kmh,
                speedLimit, overLimit, accent, idsMode, now, top);
            boolean changed = force || mode != lastGaugeMode || !mediaSig.equals(lastMediaSig);
            if (!changed) return;
            if (!force && now - lastGaugePushAt < 600L) return;
            lastMediaSig = mediaSig;
            showTrip = false; // keep OEM MID clean for Now Playing text
            HondaNavProviderService.liveNowPlayingStyle = npStyle;
        } else {
            if (mode == 3) updateSprintState(val, kmh, now);
            else sprintState = 0;

            clockStr = (wantedFull24h ? fmt24 : fmt12).format(new Date());
            long sprintElapsed = sprintState == 2 ? Math.max(0L, now - sprintStartMs) : lastSprintMs;
            top = CockpitLogic.clusterTopLine(topMode, mode, val, maxVal, kmh, gaugeHasFix, gaugeBearing,
                gaugeHasAlt, gaugeAltMeters, clockStr, Math.max(0L, now - gaugeDriveStartMs),
                sprintState == 2, sprintElapsed, bestSprintMs);
            double tripDisp = tripMeters / (kmh ? 1000.0 : 1609.344);
            tripTenths = showTrip ? (int) Math.round(tripDisp * 10.0) : -1;

            boolean sportMode = mode >= SportCockpitMidRenderer.MID_SPORT_G_SPEED
                && mode <= SportCockpitMidRenderer.MID_IDS_PERF_BAR;
            if (sportMode) {
                String sportSig = SportCockpitMidRenderer.sportFrameSignature(mode, TelemetryBus.get(), now,
                    val, kmh, accent, HondaNavProviderService.liveLcdNight) + "|" + top + "|" + tripTenths;
                boolean changed = force || mode != lastGaugeMode || !sportSig.equals(lastSportSig);
                if (!changed) return;
                if (!force && now - lastGaugePushAt < 180L) return;
                lastSportSig = sportSig;
            } else {
                boolean changed = force || val != lastGaugeSpeed || !top.equals(lastGaugeTop)
                    || (mode == 4 && !clockStr.equals(lastGaugeClock))
                    || mode != lastGaugeMode || sprintState != lastGaugeSprintState
                    || kmh != lastGaugeKmh || showTrip != lastGaugeTrip
                    || tripTenths != lastGaugeTripTenths || accent != lastGaugeAccent;
                if (!changed) return;
                long minInterval = (mode == 3 && sprintState == 2) ? 250L : 400L;
                if (!force && now - lastGaugePushAt < minInterval) return;
            }
        }

        lastGaugeSpeed = val;
        lastGaugeTop = top;
        lastGaugeClock = clockStr;
        lastGaugeMode = mode;
        lastGaugeSprintState = sprintState;
        lastGaugeKmh = kmh;
        lastGaugeTrip = showTrip;
        lastGaugeTripTenths = tripTenths;
        lastGaugeAccent = accent;
        lastGaugePushAt = now;

        HondaNavProviderService.liveSpeed = val;
        HondaNavProviderService.liveKmh = kmh;
        HondaNavProviderService.liveAccent = accent;
        HondaNavProviderService.liveClock = clockStr;
        HondaNavProviderService.liveSprintState = sprintState;
        HondaNavProviderService.liveGaugeMode = mode;

        try {
            Class<?> mc = cls("navigationinfo.Maneuver");
            Object m = mc.getConstructor().newInstance();
            maneuverId++;
            mc.getMethod("setId", long.class).invoke(m, maneuverId);
            gaugeSlot = (gaugeSlot % 30) + 1;
            Object mt = enumValue("navigationinfo.ManeuverType", "COSTIMIZED_MANEUVER_" + gaugeSlot);
            mc.getMethod("setManeuverType", mt.getClass()).invoke(m, mt);
            mc.getMethod("setStreet", String.class).invoke(m, top);
            currentManeuver = m;
            List<Object> list = new ArrayList<Object>();
            list.add(m);
            int res = (Integer) appManager.getClass().getMethod("setManeuvers", List.class).invoke(appManager, list);
            if (res < 0) {
                lastSportSig = ""; // invalidate dirty-check so the next 200ms sport tick retries the push
                Log.w(TAG, "CLUSTER_GAUGE_RECOVER setManeuvers=" + res);
                if (now - lastRecoverAt > 3000L) {
                    lastRecoverAt = now;
                    focused = false;
                    registered = false;
                    registeredBitmaps = false;
                    syncGaugeOnWorker();
                }
                return;
            }

            {
                // Send a fresh route even when clearing a previous trip. Honda's default
                // Distance contains numeric zero. An absent distance is a null parcelable.
                Class<?> rc = cls("navigationinfo.RouteInfoVolatile");
                Object ri = rc.getConstructor().newInstance();
                rc.getMethod("setManeuverId", long.class).invoke(ri, maneuverId);
                if (showTrip) {
                    Class<?> dc = cls("navigationinfo.Distance");
                    Object du = enumValue("navigationinfo.DistanceUnits", kmh ? "KILOMETERS" : "MILES");
                    Object dTrip = dc.getConstructor().newInstance();
                    dc.getMethod("setUnits", du.getClass()).invoke(dTrip, du);
                    dc.getMethod("setValue", double.class).invoke(dTrip, tripTenths / 10.0);
                    rc.getMethod("setDistanceToManeuver", dc).invoke(ri, dTrip);
                }
                rc.getMethod("setManeuverProgress", int.class).invoke(ri, -1);
                currentRouteInfo = ri;
                appManager.getClass().getMethod("setRouteInfoVolatile", rc).invoke(appManager, ri);
            }
        } catch (Throwable e) {
            lastSportSig = ""; // frame never reached the cluster: allow the next 200ms sport tick to retry
            Log.w(TAG, "CLUSTER_GAUGE_PUSH_ERR " + e.getClass().getSimpleName());
        }
    }

    private boolean registerInternal(boolean withBitmaps) {
        try {
            Object manager = cls("managers.NavigationManager").getMethod("getInstance", Context.class).invoke(null, context);
            appManager = manager.getClass().getMethod("getNavigationAppManager").invoke(manager);
            Class<?> attrClass = cls("navigationapps.NaviAppAttribute");
            Object attr = attrClass.getConstructor(String.class, String.class).newInstance(APP_NAME, HondaNavProviderService.class.getName());
            attrClass.getMethod("setManeuverAttribute", boolean.class).invoke(attr, true);
            attrClass.getMethod("setRouteInfoVolatile", boolean.class).invoke(attr, true);
            attrClass.getMethod("setHasManeuverTypeImage", boolean.class).invoke(attr, withBitmaps);
            attrClass.getMethod("setHasManeuverMapImageUpdate", boolean.class).invoke(attr, false);
            attrClass.getMethod("setCanCancelRoute", boolean.class).invoke(attr, false);
            int result = (Integer) appManager.getClass().getMethod("registerNaviApp", attrClass).invoke(appManager, attr);
            registered = result == 0 || result == -3; // stock accepts 0 and -3 (already registered)
            if (registered) registeredBitmaps = withBitmaps;
            Log.i(TAG, "NAV_REGISTER bitmaps=" + withBitmaps + " result=" + result + " registered=" + registered);
            if (!registered) dead = true;
            return registered;
        } catch (Throwable e) {
            fail("register", e);
            return false;
        }
    }

    /** Phone guidance became active: yield live Cluster Gauge cleanly and hand over to AA turn-by-turn. */
    void status(final int status) {
        worker.post(new Runnable() { public void run() {
            if (dead || stopped) return;
            try {
                boolean active = status == com.google.android.projection.protocol.NavigationStatus.STATUS_ACTIVE;
                worker.removeCallbacks(guidanceEnd);
                if (keepGuidance(aaNavActive, hasLastNavTurn)) {
                    if (active) { // same route again, or back after a short gap: keep the turn and the map on screen
                        Log.i(TAG, "NAV_GUIDANCE_KEPT");
                        pushNavFrame(true);
                        scheduleMap();
                    } else {
                        Log.i(TAG, "NAV_GUIDANCE_GAP status=" + status + " waitMs=" + GUIDANCE_GAP_MS);
                        worker.postDelayed(guidanceEnd, GUIDANCE_GAP_MS);
                    }
                    return;
                }
                if (active) {
                    aaNavActive = true;
                    gaugeRunning = false;
                    worker.removeCallbacks(gaugePeriodicTick);
                    HondaNavProviderService.liveGaugeMode = 0;
                    hasLastNavTurn = false;
                    hasLastNavDist = false;
                    lastNavRoad = "";
                    lastNavSpeedShown = Integer.MIN_VALUE;
                    HondaNavProviderService.liveAccent = wantedGaugeAccent;
                    HondaNavProviderService.liveKmh = wantedGaugeKmh;
                    HondaNavProviderService.liveNavSpeed = wantedNavSpeed;
                    HondaNavProviderService.liveSpeed = CockpitLogic.speedDisplay(gaugeSpeedMps, wantedGaugeKmh);
                    HondaNavProviderService.navEvent = STRAIGHT;
                    HondaNavProviderService.navSide = UNSPECIFIED;
                    HondaNavProviderService.navTurnNumber = 0;
                    HondaNavProviderService.navDistance = -1;
                    HondaNavProviderService.navActive = true;
                    currentRouteInfo = null;
                    // Keep existing bitmap-capable registration if active (Honda's CombiMeter caches
                    // hasManeuverTypeImage per app name, so re-registering false leaves 0x0c active);
                    // HondaNavProviderService serves theme-colored 120x120 vector turn arrows (+ live speed) on 0x0c.
                    if (!registered || !registeredBitmaps) { // every Nav View is a Hackura picture
                        if (registered && appManager != null) {
                            try { appManager.getClass().getMethod("unregisterNaviApp", String.class).invoke(appManager, APP_NAME); } catch (Throwable ignored) { }
                            registered = false;
                            registeredBitmaps = false;
                            try { Thread.sleep(200L); } catch (InterruptedException ignored) { }
                        }
                        long t0 = SystemClock.elapsedRealtime();
                        if (!registerInternal(true)) return;
                        waitForProviderBind(t0);
                    }
                    if (registeredBitmaps && wantedNavSpeed) startGaugeGps();
                    else stopGaugeGps();
                    if (!focused && requestFocusWithRetry()) {
                        setGuidance("GUIDANCE_ON_ROUTE");
                    }
                } else {
                    endGuidance("phone status " + status);
                }
            } catch (Throwable e) { fail("focus", e); }
        }});
    }

    /** The phone drops guidance for a moment while it recalculates or changes map app: wait before showing the gauge. */
    static final long GUIDANCE_GAP_MS = 10000L;
    static boolean keepGuidance(boolean wasActive, boolean hasTurn) { return wasActive && hasTurn; }

    private final Runnable guidanceEnd = new Runnable() { public void run() {
        if (dead || stopped || !aaNavActive) return;
        endGuidance("no route");
    }};

    /** No route: hand the cluster to the chosen MID Gauge, or give it back to the car. */
    private void endGuidance(String why) {
        boolean wasAa = aaNavActive;
        aaNavActive = false;
        hasLastNavTurn = false;
        hasLastNavDist = false;
        HondaNavProviderService.navActive = false;
        Log.i(TAG, "NAV_GUIDANCE_END why=" + why);
        if (wantedGaugeMode > 0) {
            currentRouteInfo = null;
            syncGaugeOnWorker();
        } else {
            stopGaugeGps();
            if (wasAa && focused) release(why);
        }
    }

    private void setGuidance(String name) throws Exception {
        Object g = enumValue("navigationinfo.GuidanceStatus", name);
        currentGuidance = g;
        int r = (Integer) appManager.getClass().getMethod("setGuidanceStatus", g.getClass()).invoke(appManager, g);
        Log.i(TAG, "NAV_GUIDANCE " + name + " result=" + r);
    }

    private void sendRouteInfo(int meters, int seconds, int displayE3, int unit) throws Exception {
        if (meters < 0 || maneuverId < 0) return;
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
    }

    private void pushNavSpeedUpdate() {
        int val = CockpitLogic.speedDisplay(gaugeSpeedMps, wantedGaugeKmh);
        long now = SystemClock.elapsedRealtime();
        if (val == lastNavSpeedShown || now - lastNavSpeedPushAt < 450L) return;
        pushNavFrame(true);
    }

    /** Sends the current AA turn (and preserves OEM left-hand turn distance when refreshing live speed). */
    private void pushNavFrame(boolean preserveDistance) {
        if (dead || stopped || !registered || !aaNavActive || !hasLastNavTurn) return;
        try {
            int val = CockpitLogic.speedDisplay(gaugeSpeedMps, wantedGaugeKmh);
            lastNavSpeedShown = val;
            lastNavSpeedPushAt = SystemClock.elapsedRealtime();

            // Publish turn geometry + theme + speed before setManeuvers so 0x0c renders the fresh frame.
            HondaNavProviderService.liveSpeed = val;
            HondaNavProviderService.liveKmh = wantedGaugeKmh;
            HondaNavProviderService.liveAccent = wantedGaugeAccent;
            HondaNavProviderService.liveNavSpeed = wantedNavSpeed;
            HondaNavProviderService.navEvent = lastNavEvent;
            HondaNavProviderService.navSide = lastNavSide;
            HondaNavProviderService.navTurnNumber = lastNavTurnNumber;
            int cue = cueDistance(lastNavSpeedPushAt);
            lastCueStep = NavCue.step(cue);
            HondaNavProviderService.navDistance = cue;
            HondaNavProviderService.navActive = true;

            Class<?> mc = cls("navigationinfo.Maneuver");
            Object m = mc.getConstructor().newInstance();
            maneuverId++;
            mc.getMethod("setId", long.class).invoke(m, maneuverId);
            String type;
            if (registeredBitmaps) {
                // Cycle COSTIMIZED_MANEUVER_1..30 so the RDX CombiMeter always invokes 0x0c fresh.
                gaugeSlot = (gaugeSlot % 30) + 1;
                type = "COSTIMIZED_MANEUVER_" + gaugeSlot;
            } else {
                type = maneuver(lastNavEvent, lastNavSide, lastNavTurnNumber);
            }
            Object t = enumValue("navigationinfo.ManeuverType", type);
            mc.getMethod("setManeuverType", t.getClass()).invoke(m, t);
            mc.getMethod("setStreet", String.class).invoke(m, lastNavRoad);
            currentManeuver = m;
            if (!focused && requestFocusWithRetry()) {
                setGuidance("GUIDANCE_ON_ROUTE");
            }
            if (!focused) { Log.i(TAG, "NAV_TURN " + type + " held (no guiding focus)"); return; }
            List<Object> list = new ArrayList<Object>();
            list.add(m);
            int r = (Integer) appManager.getClass().getMethod("setManeuvers", List.class).invoke(appManager, list);
            if (r < 0 && requestFocusWithRetry()) {
                setGuidance("GUIDANCE_ON_ROUTE");
                r = (Integer) appManager.getClass().getMethod("setManeuvers", List.class).invoke(appManager, list);
            }
            if (preserveDistance && hasLastNavDist && lastDistMeters >= 0) {
                sendRouteInfo(lastDistMeters, lastDistSeconds, lastDistDisplayE3, lastDistUnit);
            }
            if (!preserveDistance) {
                Log.i(TAG, "NAV_TURN " + type + " ev=" + lastNavEvent + " side=" + lastNavSide + " spd=" + val + " roadLen=" + lastNavRoad.length() + " result=" + r);
            }
        } catch (Throwable e) { fail("turn", e); }
    }

    void nextTurn(final String road, final int side, final int event, final int turnNumber) {
        worker.post(new Runnable() { public void run() {
            if (dead || stopped || !registered || !aaNavActive) return;
            lastNavRoad = road == null ? "" : road;
            lastNavEvent = event;
            lastNavSide = side;
            lastNavTurnNumber = turnNumber;
            hasLastNavTurn = true;
            hasLastNavDist = false;
            pushNavFrame(false);
            scheduleMap();
        }});
    }

    private int cueDistance(long now) {
        return hasLastNavDist && HondaNavProviderService.liveNavView == HondaNavProviderService.NAV_VIEW_ARROW ? NavCue.estimate(lastDistMeters, gaugeSpeedMps, now - lastDistAt) : -1;
    }

    private void scheduleCue() {
        if (cueScheduled || lastDistMeters > NavCue.RANGE_METERS + 200) return;
        cueScheduled = true;
        worker.postDelayed(cueTick, NavCue.TICK_MS);
    }

    void distance(final int meters, final int seconds, final int displayE3, final int unit) {
        worker.post(new Runnable() { public void run() {
            if (dead || stopped || !registered || !aaNavActive || meters < 0 || maneuverId < 0) return;
            try {
                lastDistMeters = meters;
                lastDistSeconds = seconds;
                lastDistDisplayE3 = displayE3;
                lastDistUnit = unit;
                hasLastNavDist = true;
                lastDistAt = SystemClock.elapsedRealtime();
                sendRouteInfo(meters, seconds, displayE3, unit);
                if (HondaNavProviderService.liveNavView == HondaNavProviderService.NAV_VIEW_ARROW) {
                    if (registeredBitmaps && lastCueStep == -1) pushNavFrame(true);
                    scheduleCue();
                }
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

    private void stopOnWorker(boolean clearActive) {
        if (stopped) return;
        stopped = true;
        boolean wasActive = (activeBridge == this);
        if (clearActive && wasActive) activeBridge = null;
        gaugeRunning = false;
        worker.removeCallbacks(guidanceEnd);
        if (wasActive) {
            HondaNavProviderService.liveGaugeMode = 0;
            HondaNavProviderService.navActive = false;
        }
        stopGaugeGps();
        release("session end");
        if (registered && appManager != null) {
            try {
                int r = (Integer) appManager.getClass().getMethod("unregisterNaviApp", String.class).invoke(appManager, APP_NAME);
                Log.i(TAG, "NAV_UNREGISTER result=" + r);
            } catch (Throwable e) { Log.w(TAG, "NAV_UNREGISTER_FAILED " + e.getClass().getSimpleName()); }
        }
        registered = false;
        registeredBitmaps = false;
        currentManeuver = currentRouteInfo = currentGuidance = null;
    }

    /** Session over: give guiding focus back and unregister cleanly on the shared serial worker. */
    void stop() {
        worker.post(new Runnable() { public void run() {
            stopOnWorker(true);
        }});
    }

    /** For the provider binder: writes a Parcelable (or null) the way AIDL does. */
    static void writeParcelable(android.os.Parcel reply, Object value) {
        if (value instanceof Parcelable) { reply.writeInt(1); ((Parcelable) value).writeToParcel(reply, 1); }
        else reply.writeInt(0);
    }
}
