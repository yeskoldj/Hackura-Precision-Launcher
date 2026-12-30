package com.rdx.fullscreen.usbhelper;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;

import java.lang.reflect.Method;

/**
 * Experimental Sport Cockpit v1 coordinator service (exp/sport-cockpit-v1 only).
 * Starts NativeOemTelemetryProvider ($0 real OEM broadcasts), optionally runs ObdSimulatedProvider
 * (strictly experimental & off by default), coordinates NightModeWatcher fallback, and shows/hides
 * the central-screen SportCockpitView overlay + live 7.9 FPS MID designs (modes 5..7, 100% real data).
 */
public final class SportCockpitService extends Service {
    private static final String TAG = "RDX.SPORT";
    /** Feature gate: set false in public release builds to hide unvalidated experimental UI controls. */
    public static final boolean EXPERIMENTAL_FEATURES = true;

    public static final String ACT_START = "sport.START";
    public static final String ACT_STOP = "sport.STOP";
    public static final String ACT_SHOW_UI = "sport.SHOW_UI";
    public static final String ACT_HIDE_UI = "sport.HIDE_UI";
    public static final String ACT_SET_MID = "sport.SET_MID";
    public static final String ACT_SIM_OBD_ON = "sport.SIM_OBD_ON";
    public static final String ACT_SIM_OBD_OFF = "sport.SIM_OBD_OFF";
    public static final String ACT_RESET_PEAKS = "sport.RESET_PEAKS";
    public static final String ACT_AUDIO_MID_ON = "sport.AUDIO_MID_ART_ON";
    public static final String ACT_AUDIO_MID_OFF = "sport.AUDIO_MID_ART_OFF";
    public static final String ACT_PROBE_TOUCHBRIDGE = "sport.PROBE_TOUCHBRIDGE";
    public static final String ACT_PROBE_ICONITEM = "sport.PROBE_ICONITEM";
    public static final String ACT_PROBE_OTA = "sport.PROBE_OTA";
    public static final String ACT_STAGE_OTA_PROMPT = "sport.STAGE_OTA_PROMPT";
    public static final String EXTRA_MID_MODE = "mode";
    public static final String EXTRA_OTA_PATH = "path";
    public static final String EXTRA_OTA_SHA256 = "sha256";
    public static final String EXTRA_OTA_ALLOW_SAME = "allow_same_version";

    private NativeOemTelemetryProvider oemProvider;
    private OemNavInfoTelemetryProvider oemNavProvider;
    private OemRadioTelemetryProvider oemRadioProvider;
    private ObdSimulatedProvider simProvider;
    private NightModeWatcher nightWatcher;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean audioMidArtOn = false;
    private String lastAudioCardSig = "";
    private final Runnable audioMidLoop = new Runnable() {
        @Override public void run() {
            if (!audioMidArtOn) return;
            long now = SystemClock.elapsedRealtime();
            TelemetrySample rawG = TelemetryBus.get().resolveReal(TelemetrySample.CH_G_FORCE, now);
            TelemetrySample ids = TelemetryBus.get().resolveReal(TelemetrySample.CH_IDS_MODE, now);
            String st = oemRadioProvider != null ? oemRadioProvider.getStationName() : "";
            String sig = HondaNavProviderService.liveSpeed + "|" + (int) Math.round(ids.value)
                + "|" + Math.round(rawG.value * 20d) + "|" + Math.round(rawG.value2 * 20d) + "|" + st;
            if (!sig.equals(lastAudioCardSig)) {
                lastAudioCardSig = sig;
                Bitmap card = SportCockpitMidRenderer.renderAudioMidCard(TelemetryBus.get(), now,
                    HondaNavProviderService.liveSpeed, HondaNavProviderService.liveKmh,
                    HondaNavProviderService.liveAccent, lcdNight);
                AaMediaSourceService.setSportAudioArt(card, "Sport Cockpit", st.isEmpty() ? "Hackura Live" : ("FM " + st));
            }
            main.postDelayed(this, 1500L);
        }
    };
    private WindowManager wm;
    private SportCockpitView view;
    private volatile boolean lcdNight = true;
    private boolean simEnabled = false;
    private int currentMidMode = SportCockpitMidRenderer.MID_SPORT_G_SPEED;

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        oemProvider = new NativeOemTelemetryProvider(this, TelemetryBus.get());
        oemNavProvider = new OemNavInfoTelemetryProvider(this, TelemetryBus.get());
        oemRadioProvider = new OemRadioTelemetryProvider(this, TelemetryBus.get());
        simProvider = new ObdSimulatedProvider(TelemetryBus.get());
        nightWatcher = new NightModeWatcher(new NightModeWatcher.Listener() {
            @Override
            public boolean onNightMode(boolean night) {
                lcdNight = night;
                HondaNavProviderService.liveLcdNight = night;
                TelemetryBus.get().publish(TelemetrySample.CH_LCD_STATE, TelemetrySample.SRC_NATIVE_OEM,
                    night ? NightModeWatcher.NIGHT : NightModeWatcher.DAY, 0d,
                    SystemClock.elapsedRealtime(), 0L, true, false);
                return true;
            }
        });
        oemProvider.start();
        oemNavProvider.start();
        oemRadioProvider.start();
        nightWatcher.start();
        Log.i(TAG, "SPORT_COCKPIT_SERVICE_CREATED");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : ACT_START;
        if (ACT_SHOW_UI.equals(act)) {
            showOverlay();
        } else if (ACT_HIDE_UI.equals(act)) {
            hideOverlay();
        } else if (ACT_SET_MID.equals(act)) {
            int m = intent.getIntExtra(EXTRA_MID_MODE, SportCockpitMidRenderer.MID_SPORT_G_SPEED);
            applyMidMode(m);
        } else if (ACT_SIM_OBD_ON.equals(act)) {
            setSimObd(true);
        } else if (ACT_SIM_OBD_OFF.equals(act)) {
            setSimObd(false);
        } else if (ACT_RESET_PEAKS.equals(act)) {
            TelemetryBus.get().resetPeaks();
        } else if (ACT_AUDIO_MID_ON.equals(act)) {
            audioMidArtOn = true;
            main.removeCallbacks(audioMidLoop);
            main.post(audioMidLoop);
        } else if (ACT_AUDIO_MID_OFF.equals(act)) {
            audioMidArtOn = false;
            main.removeCallbacks(audioMidLoop);
            AaMediaSourceService.clearSportAudioArt();
        } else if (ACT_PROBE_TOUCHBRIDGE.equals(act)) {
            probeReadOnlyBinder("touchbridge", "com.honda.touchbridge.ITouchbridge", new int[] { 8, 9, 10, 13 });
        } else if (ACT_PROBE_ICONITEM.equals(act)) {
            probeReadOnlyBinder("ICONITEM_SERVICE", "com.honda.applicationsicon.api.IApplicationsIconService", new int[] { 5, 6 });
        } else if (ACT_PROBE_OTA.equals(act)) {
            new Thread(new Runnable() {
                @Override public void run() { VehicleOtaManager.runProbe(SportCockpitService.this); }
            }, "RDX-OTA-Probe").start();
        } else if (ACT_STAGE_OTA_PROMPT.equals(act)) {
            final String path = intent != null ? intent.getStringExtra(EXTRA_OTA_PATH) : null;
            final String sha = intent != null ? intent.getStringExtra(EXTRA_OTA_SHA256) : null;
            final boolean allowSame = intent != null && intent.getBooleanExtra(EXTRA_OTA_ALLOW_SAME, false);
            new Thread(new Runnable() {
                @Override public void run() {
                    java.io.File target;
                    if (path != null && path.trim().length() > 0) {
                        target = new java.io.File(path.trim());
                    } else {
                        java.io.File ext = getExternalFilesDir(null);
                        target = ext != null ? new java.io.File(new java.io.File(ext, "ota"), "update.apk") : null;
                    }
                    VehicleOtaManager.launchInstallPrompt(SportCockpitService.this, target, sha, allowSame);
                }
            }, "RDX-OTA-Prompt").start();
        } else if (ACT_STOP.equals(act)) {
            audioMidArtOn = false;
            main.removeCallbacks(audioMidLoop);
            AaMediaSourceService.clearSportAudioArt();
            hideOverlay();
            setSimObd(false);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    /** 100% READ-ONLY parked diagnostic probe for verified getter transactions only. */
    private void probeReadOnlyBinder(String serviceName, String descriptor, int[] txCodes) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getSvc = sm.getMethod("getService", String.class);
            IBinder b = (IBinder) getSvc.invoke(null, serviceName);
            if (b == null) {
                Log.i(TAG, "PROBE_" + serviceName + " status=NULL_BINDER");
                return;
            }
            for (int i = 0; i < txCodes.length; i++) {
                int code = txCodes[i];
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(descriptor);
                    boolean ok = b.transact(code, data, reply, 0);
                    reply.readException();
                    Log.i(TAG, "PROBE_" + serviceName + " tx=" + code + " ok=" + ok + " avail=" + reply.dataAvail());
                } catch (Throwable t) {
                    Log.i(TAG, "PROBE_" + serviceName + " tx=" + code + " err=" + t.getClass().getSimpleName() + ":" + t.getMessage());
                } finally {
                    data.recycle();
                    reply.recycle();
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "PROBE_" + serviceName + " fail=" + t.getMessage());
        }
    }

    private void applyMidMode(int m) {
        currentMidMode = m;
        HondaNavProviderService.liveAllowSimulated = simEnabled;
        HondaNavBridge.configureClusterGauge(this, m, 0, HondaNavProviderService.liveKmh,
            false, HondaNavProviderService.liveNavSpeed, false, HondaNavProviderService.liveAccent);
        syncViewConfig();
    }

    private void setSimObd(boolean enabled) {
        simEnabled = enabled;
        HondaNavProviderService.liveAllowSimulated = enabled;
        if (enabled) simProvider.start();
        else simProvider.stop();
        syncViewConfig();
    }

    private void showOverlay() {
        if (view != null || wm == null) return;
        view = new SportCockpitView(this, TelemetryBus.get(), new SportCockpitView.Listener() {
            @Override public void onSelectMidMode(int midMode) { applyMidMode(midMode); }
            @Override public void onToggleSimObd(boolean enabled) { setSimObd(enabled); }
            @Override public void onClose() { hideOverlay(); }
        });
        syncViewConfig();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.OPAQUE);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = 0;
        lp.y = 0;
        try {
            wm.addView(view, lp);
        } catch (Throwable t) {
            Log.w(TAG, "SHOW_UI_ERR: " + t.getMessage());
            view = null;
        }
    }

    private void hideOverlay() {
        if (view != null && wm != null) {
            try { wm.removeViewImmediate(view); } catch (Throwable ignored) { }
            view = null;
        }
    }

    private void syncViewConfig() {
        if (view != null) {
            view.setConfig(HondaNavProviderService.liveKmh, HondaNavProviderService.liveAccent,
                lcdNight, currentMidMode, simEnabled);
        }
    }

    @Override
    public void onDestroy() {
        audioMidArtOn = false;
        main.removeCallbacks(audioMidLoop);
        AaMediaSourceService.clearSportAudioArt();
        hideOverlay();
        if (simProvider != null) simProvider.stop();
        if (nightWatcher != null) nightWatcher.stop();
        if (oemRadioProvider != null) oemRadioProvider.stop();
        if (oemNavProvider != null) oemNavProvider.stop();
        if (oemProvider != null) oemProvider.stop();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
