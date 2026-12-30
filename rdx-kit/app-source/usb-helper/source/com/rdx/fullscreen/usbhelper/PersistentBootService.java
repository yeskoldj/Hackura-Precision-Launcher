package com.rdx.fullscreen.usbhelper;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;

/**
 * Persistent mode boot path: re-enables our accessibility service now, again at 20 s and 60 s
 * (in case the head unit resets settings late; checks up to 5 min), then starts the USB helper so a plugged-in
 * phone is picked up. Stops itself afterwards. Does nothing unless persistent mode is enabled.
 */
public final class PersistentBootService extends Service {
    private static final String TAG = "RDX.PERSIST";
    private static final long[] CHECKS_MS = {0, 20000, 60000, 120000, 300000};
    private Handler handler;
    private boolean helperStarted;
    private boolean welcomeTriggered;

    /** Coalesces rapid boot triggers while still allowing re-checks after ACC sleep/wake if the process survives. */
    private static boolean requested;
    private static long lastStartMs;
    private static final long REARM_COOLDOWN_MS = 60000L;

    static void startOnce(android.content.Context c, String via) {
        DiagRecorder.startIfEnabled(c, "boot-" + via);
        WirelessProbeService.startDaily(c); // T220: everyday wireless rides every boot path (idempotent)
        if (!PersistentMode.isEnabled(c)) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (requested && (now - lastStartMs) < REARM_COOLDOWN_MS) return;
        requested = true;
        lastStartMs = now;
        Log.i(TAG, "PERSIST_BOOT_PATH via=" + via);
        try { c.startService(new Intent(c, PersistentBootService.class)); }
        catch (RuntimeException e) { requested = false; Log.w(TAG, "PERSIST_BOOT_PATH_FAILED " + e.getClass().getSimpleName()); }
    }

    @Override public void onCreate() { super.onCreate(); handler = new Handler(); }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!PersistentMode.isEnabled(this)) { Log.i(TAG, "PERSIST_OFF nothing to do"); stopSelf(); return START_NOT_STICKY; }
        handler.removeCallbacksAndMessages(null);
        for (int i = 0; i < CHECKS_MS.length; i++) {
            final boolean last = i == CHECKS_MS.length - 1;
            handler.postDelayed(new Runnable() { public void run() { check(last); } }, CHECKS_MS[i]);
        }
        return START_NOT_STICKY;
    }

    private void check(boolean last) {
        if (!PersistentMode.isEnabled(this)) { Log.i(TAG, "PERSIST_OFF during boot checks; stopping"); stopSelf(); return; }
        String result = PersistentMode.ensureAccessibilityResult(this);
        boolean on = result.startsWith("ON");
        Log.i(TAG, "PERSIST_CHECK " + result);
        if (on && !helperStarted) {
            helperStarted = true;
            CarStart.watch(this);
            startHelperWhenA11yReady(0);
            if (!welcomeTriggered && CarLauncherView.hasWelcomeEnabledCached(this)
                    && AaOverlayService.getInstance() == null) {
                welcomeTriggered = true;
                // Brief 4.5s grace period so Honda boot finishes cleanly; defers if a USB permission dialog is active
                scheduleWelcomeWhenClear(4500L, 0);
            }
        }
        if (last) { requested = false; Log.i(TAG, "PERSIST_BOOT_DONE a11y=" + on); stopSelf(); }
    }

    /** Waits up to 1.2s for AccessibilityManagerService to bind PermissionClickService before UsbHelperService polls. */
    private void startHelperWhenA11yReady(final int waitedSteps) {
        if (PermissionClickService.keysObserved || waitedSteps >= 6) {
            startService(new Intent(this, UsbHelperService.class));
            Log.i(TAG, "PERSIST_HELPER_STARTED a11yBound=" + PermissionClickService.keysObserved + " waitedSteps=" + waitedSteps);
            return;
        }
        handler.postDelayed(new Runnable() {
            @Override public void run() { startHelperWhenA11yReady(waitedSteps + 1); }
        }, 200L);
    }

    /** Never launches the fullscreen Welcome overlay while SystemUI's USB confirm/permission dialog is active. */
    private void scheduleWelcomeWhenClear(long delayMs, final int deferCount) {
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (PermissionClickService.usbDialogActive && deferCount < 15) {
                    Log.i(TAG, "PERSIST_WELCOME_DEFERRED_FOR_USB_DIALOG step=" + deferCount);
                    scheduleWelcomeWhenClear(1000L, deferCount + 1);
                    return;
                }
                if (AaOverlayService.getInstance() == null && CarLauncherView.hasWelcomeEnabledCached(PersistentBootService.this)) {
                    try {
                        startService(new Intent(PersistentBootService.this, AaOverlayService.class)
                            .setAction(AaOverlayService.ACTION_IGNITION_WELCOME));
                        Log.i(TAG, "PERSIST_IGNITION_WELCOME_LAUNCHED");
                    } catch (RuntimeException e) {
                        Log.w(TAG, "PERSIST_IGNITION_WELCOME_FAIL " + e.getClass().getSimpleName());
                    }
                }
            }
        }, delayMs);
    }

    @Override public void onDestroy() { requested = false; if (handler != null) handler.removeCallbacksAndMessages(null); super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
