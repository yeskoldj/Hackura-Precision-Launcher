package com.rdx.fullscreen.usbhelper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/**
 * Genuine vehicle ignition-cycle watcher for the independent cinematic welcome animation.
 * Combines verified Android + Honda/Acura OEM signals (zero root, zero hardware):
 *  1. Cold boot (/proc/sys/kernel/random/boot_id change)
 *  2. Deep sleep / ACC-off nap (elapsedRealtime - uptimeMillis delta >= 15s)
 *  3. Screen OFF -> ON gap >= 15s (ACTION_SCREEN_OFF / ACTION_SCREEN_ON)
 *  4. Honda/Acura OEM LCD OFF -> ON gap >= 15s (com.honda.auto.LCD_STATUS_CHANGED)
 *
 * Simultaneous wake signals within 10s coalesce into a single ignition cycle so the welcome
 * animation plays strictly once per genuine ignition start and never replays on AA/Wi-Fi reconnects.
 * Main thread only.
 */
final class CarStart {
    private static final String TAG = "RDX.START";
    private static final long TICK_MS = 5000L;

    private static Context appContext;
    private static boolean watching;
    private static long startedAt;
    private static long sleptMs;
    private static long screenOffAt = -1L;
    private static long oemLcdOffAt = -1L;
    private static String reason = "boot";

    private CarStart() { }

    /** elapsedRealtime of the last genuine ignition start; 0 is the initial cold boot. */
    static long at() { checkSleep(); return startedAt; }
    static String reason() { return reason; }

    static void watch(Context c) {
        if (c != null) appContext = c.getApplicationContext();
        if (watching || appContext == null) return;
        watching = true;
        sleptMs = slept();

        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(NativeOemTelemetryProvider.ACT_LCD_STATUS);
        try {
            appContext.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (intent == null) return;
                    String act = intent.getAction();
                    long now = SystemClock.elapsedRealtime();
                    if (Intent.ACTION_SCREEN_OFF.equals(act)) {
                        screenOffAt = now;
                        AaOverlayService.onScreenOff("screen-off");
                        Log.i(TAG, "SCREEN_OFF");
                        return;
                    }
                    if (Intent.ACTION_SCREEN_ON.equals(act)) {
                        long off = screenOffAt < 0L ? 0L : now - screenOffAt;
                        screenOffAt = -1L;
                        Log.i(TAG, "SCREEN_ON offMs=" + off);
                        if (CockpitLogic.isGenuineIgnitionOff(off)) started("screen", now);
                        return;
                    }
                    if (NativeOemTelemetryProvider.ACT_LCD_STATUS.equals(act)) {
                        int st = intent.getIntExtra("LCD_STATUS", 3);
                        // OEM LCD_STATUS == 0 indicates display powered off / ACC off
                        if (st == 0) {
                            if (oemLcdOffAt < 0L) oemLcdOffAt = now;
                            AaOverlayService.onScreenOff("oem-lcd-off");
                            Log.i(TAG, "OEM_LCD_OFF");
                        } else if (oemLcdOffAt >= 0L) {
                            long off = now - oemLcdOffAt;
                            oemLcdOffAt = -1L;
                            Log.i(TAG, "OEM_LCD_ON st=" + st + " offMs=" + off);
                            if (CockpitLogic.isGenuineIgnitionOff(off)) started("oem-lcd", now);
                        }
                    }
                }
            }, f);
        } catch (RuntimeException e) {
            Log.w(TAG, "WATCH_REGISTER_FAIL " + e.getClass().getSimpleName());
        }

        final Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override public void run() {
                checkSleep();
                h.postDelayed(this, TICK_MS);
            }
        }, TICK_MS);
    }

    /** elapsedRealtime counts while the processor sleeps and uptimeMillis does not. */
    private static long slept() { return SystemClock.elapsedRealtime() - SystemClock.uptimeMillis(); }

    private static void checkSleep() {
        if (!watching) return;
        long total = slept(), nap = total - sleptMs;
        sleptMs = total;
        if (CockpitLogic.isGenuineIgnitionOff(nap)) started("sleep", SystemClock.elapsedRealtime());
    }

    private static void started(String why, long at) {
        // Coalesce simultaneous wake signals (e.g. sleep + SCREEN_ON + OEM_LCD_ON) into one ignition cycle
        if (startedAt > 0L && at >= startedAt && (at - startedAt) < CockpitLogic.WELCOME_COALESCE_MS) {
            Log.i(TAG, "CAR_START_COALESCED by=" + why + " dtMs=" + (at - startedAt));
            return;
        }
        startedAt = at;
        reason = why;
        AaOverlayService.onCarStart(appContext);
        Log.i(TAG, "CAR_START by=" + why + " at=" + at);
    }
}
