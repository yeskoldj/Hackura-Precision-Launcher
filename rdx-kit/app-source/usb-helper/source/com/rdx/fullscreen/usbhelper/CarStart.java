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
 * When the car last started, for the welcome animation. The head unit does not tell apps about the ignition, so this
 * uses what they can see: the boot, the processor having slept, or the screen having been off for a while.
 * Main thread only.
 */
final class CarStart {
    private static final long TICK_MS = 5000L;
    private static boolean watching;
    private static long startedAt, sleptMs, screenOffAt = -1L;
    private static String reason = "boot";

    private CarStart() { }

    /** elapsedRealtime of the last start; 0 is the boot itself. */
    static long at() { checkSleep(); return startedAt; }
    static String reason() { return reason; }

    static void watch(Context c) {
        if (watching) return;
        watching = true;
        sleptMs = slept();
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        c.getApplicationContext().registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                long now = SystemClock.elapsedRealtime();
                if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) { screenOffAt = now; Log.i("RDX.START", "SCREEN_OFF"); return; }
                long off = screenOffAt < 0L ? 0L : now - screenOffAt;
                screenOffAt = -1L;
                Log.i("RDX.START", "SCREEN_ON offMs=" + off);
                if (off >= CockpitLogic.WELCOME_MIN_OFF_MS) started("screen", now);
            }
        }, f);
        final Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() { @Override public void run() { checkSleep(); h.postDelayed(this, TICK_MS); } }, TICK_MS);
    }

    /** elapsedRealtime counts while the processor sleeps and uptimeMillis does not. */
    private static long slept() { return SystemClock.elapsedRealtime() - SystemClock.uptimeMillis(); }

    private static void checkSleep() {
        if (!watching) return;
        long total = slept(), nap = total - sleptMs;
        sleptMs = total;
        if (nap >= CockpitLogic.WELCOME_MIN_OFF_MS) started("sleep", SystemClock.elapsedRealtime());
    }

    private static void started(String why, long at) {
        startedAt = at;
        reason = why;
        AaOverlayService.onCarStart();
        Log.i("RDX.START", "CAR_START by=" + why);
    }
}
