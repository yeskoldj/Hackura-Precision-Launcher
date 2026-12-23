package com.ysk.hackuracast;

import android.companion.CompanionDeviceService;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * Android 12+ (API 31+) official CompanionDeviceService.
 * Android wakes this service automatically ONLY when the paired car Bluetooth device connects,
 * starting CastService in zero-CPU Standby mode so the RDX Launcher works hands-free.
 */
public final class CarCompanionService extends CompanionDeviceService {
    private static final String TAG = "HackuraCompanion";
    private static final String PREFS = "hackura_cast_prefs";

    @Override
    public void onDeviceAppeared(String address) {
        super.onDeviceAppeared(address);
        Log.i(TAG, "Car Bluetooth appeared: " + address);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean("auto_connect", true)) return;
        try { CastService.startFromCar(this); }
        catch (RuntimeException e) { Log.w(TAG, "Auto-start standby failed: " + e.getMessage()); }
    }

    @Override
    public void onDeviceDisappeared(String address) {
        super.onDeviceDisappeared(address);
        Log.i(TAG, "Car Bluetooth disappeared: " + address);
        try { CastService.carGone(this); } catch (RuntimeException ignored) { }
    }
}
