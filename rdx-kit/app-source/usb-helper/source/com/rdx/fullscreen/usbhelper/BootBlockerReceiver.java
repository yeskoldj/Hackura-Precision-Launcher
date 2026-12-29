package com.rdx.fullscreen.usbhelper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * BOOT_COMPLETED: starts BootBlockerService (unchanged) only when the Developer switch "Black screen at boot" is on
 * (T160: off by default; it only hid the first 8 s of Honda's warning while taps passed through to it), and, when persistent mode is on, the
 * persistent boot path. Explicit ADB broadcasts switch persistent mode on or off:
 *   am broadcast -n com.rdx.fullscreen.usbhelper/.BootBlockerReceiver -a com.rdx.fullscreen.usbhelper.PERSISTENT_ON
 *   am broadcast -n com.rdx.fullscreen.usbhelper/.BootBlockerReceiver -a com.rdx.fullscreen.usbhelper.PERSISTENT_OFF
 * Turning it on only matters once WRITE_SECURE_SETTINGS was granted over ADB; off removes only our service.
 */
public class BootBlockerReceiver extends BroadcastReceiver {
    static final String ACTION_ON = "com.rdx.fullscreen.usbhelper.PERSISTENT_ON";
    static final String ACTION_OFF = "com.rdx.fullscreen.usbhelper.PERSISTENT_OFF";
    /** T320 (CODEX-T320): Collect UNDO asks for the car's Wi-Fi state back (saved scan settings, paused networks, channels) before revoking. */
    static final String ACTION_RESTORE_WIFI = "com.rdx.fullscreen.usbhelper.RESTORE_WIFI";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_ON.equals(action)) {
            boolean saved = PersistentMode.setEnabled(context, true);
            Log.i("RDX.PERSIST", "PERSISTENT_ON saved=" + saved + " canWrite=" + PersistentMode.canWrite(context));
            return;
        }
        if (ACTION_OFF.equals(action)) {
            PersistentMode.setEnabled(context, false);
            context.stopService(new Intent(context, PersistentBootService.class));
            PersistentMode.removeAccessibility(context);
            Log.i("RDX.PERSIST", "PERSISTENT_OFF");
            return;
        }
        if (ACTION_RESTORE_WIFI.equals(action)) {
            Log.i("RDX.PERSIST", "RESTORE_WIFI requested");
            WirelessProbeService.restoreAfterBoot(context);
            return;
        }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            boolean restored = AppSettings.restoreWirelessAfterOta(context);
            int cleaned = VehicleOtaManager.cleanupInstalledStagedApks(context);
            boolean persistent = PersistentMode.isEnabled(context);
            Log.i("RDX.PERSIST", "PACKAGE_REPLACED restoredWireless=" + restored + " cleanedOta=" + cleaned + " persistent=" + persistent);
            if (persistent) PersistentBootService.startOnce(context, "package-replaced");
            return;
        }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            return;
        }
        boolean persistent = PersistentMode.isEnabled(context);
        Log.i("RDX.PERSIST", "BOOT_RECEIVED persistent=" + persistent + " canWrite=" + PersistentMode.canWrite(context));
        AppSettings.restoreWirelessAfterOta(context);
        VehicleOtaManager.cleanupInstalledStagedApks(context);
        WirelessProbeService.restoreAfterBoot(context); // T180: never leave saved Wi-Fi paused after a power-off
        WirelessProbeService.startDaily(context);        // T220: everyday wireless Android Auto starts with the car
        boolean blackout = false; // T300 (CODEX-T300): retired with its Developer toggle; a stored ON is ignored
        Log.i("RDX.PERSIST", "BOOT_BLACKOUT " + (blackout ? "on" : "off (default)"));
        if (blackout) context.startService(new Intent(context, BootBlockerService.class));
        if (persistent) PersistentBootService.startOnce(context, "boot-broadcast");
    }
}
