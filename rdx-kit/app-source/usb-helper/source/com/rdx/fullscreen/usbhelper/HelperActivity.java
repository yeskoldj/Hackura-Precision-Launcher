package com.rdx.fullscreen.usbhelper;

import android.app.Activity;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Bundle;
import android.util.Log;

import com.rdx.fullscreen.projection.UsbBulkTransport;

/**
 * "Hackura" Home / app-list entry (Honda's list opens this component). One tap, no screen of its own:
 *  - AA session or Precision Launcher running: bring a minimized overlay back;
 *  - no session but a phone is plugged in: ask the USB helper to start AA (normal permission/AOAP path);
 *  - no phone: open Precision Launcher directly (Cockpit Menu -> System -> Hackura Settings stays 1 tap away).
 * Replaces the old USB-permission screen that used to live here.
 */
public final class HelperActivity extends Activity {
    private static final String TAG = "RDX.HACKURA";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppSettings.restoreWirelessAfterOta(this);
        String did;
        if (AaOverlayService.hasSession()) {
            AaOverlayService.onRestoreRequest("hackura");
            if (AaOverlayService.isStandaloneOnly() && phonePlugged() && !UsbHelperService.setupMode(this)) {
                try {
                    startService(new Intent(this, UsbHelperService.class).setAction(UsbHelperService.ACTION_LAUNCH));
                    did = "restore+launch";
                } catch (RuntimeException e) {
                    did = "restore";
                }
            } else {
                did = "restore";
            }
        } else if (phonePlugged()) {
            try {
                // The helper shows "Starting…" or the reason it cannot start (T60: a silent refusal looked like a hang).
                startService(new Intent(this, UsbHelperService.class).setAction(UsbHelperService.ACTION_LAUNCH));
                did = "launch";
            } catch (RuntimeException e) {
                did = "launch-failed " + e.getClass().getSimpleName();
            }
        } else {
            try {
                startService(new Intent(this, AaOverlayService.class).setAction(AaOverlayService.ACTION_LAUNCHER));
                did = "launcher";
            } catch (RuntimeException e) {
                try {
                    startActivity(new Intent(this, SettingsActivity.class).putExtra(SettingsActivity.EXTRA_NO_PHONE, true));
                    did = "settings-fallback";
                } catch (RuntimeException e2) {
                    did = "launcher-failed " + e.getClass().getSimpleName();
                }
            }
        }
        Log.i(TAG, "HACKURA_TAP action=" + did);
        finish();
    }

    /** A phone in AOAP or normal mode is on the USB port (identity is checked later by the helper's policy). */
    private boolean phonePlugged() {
        try {
            UsbManager usb = (UsbManager) getSystemService(USB_SERVICE);
            for (UsbDevice d : usb.getDeviceList().values())
                if (UsbBulkTransport.isAllowedPhone(d) || UsbHelperService.isNonAoapPhone(d)
                    || UsbHelperService.isKnownDongle(d)) return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "HACKURA_USB_LIST_FAILED " + e.getClass().getSimpleName());
        }
        return false;
    }
}
