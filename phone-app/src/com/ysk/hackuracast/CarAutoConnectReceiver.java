package com.ysk.hackuracast;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * Fallback Bluetooth ACL listener for Android 10-11 (or when CompanionDeviceManager is not linked).
 * Matches the user's configured car Bluetooth address or "HandsFreeLink" / "Acura" / "Honda".
 */
public final class CarAutoConnectReceiver extends BroadcastReceiver {
    private static final String TAG = "HackuraAutoBT";
    private static final String PREFS = "hackura_cast_prefs";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean("auto_connect", true)) return;

        BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (dev == null) return;
        String savedAddr = prefs.getString("car_bt_addr", "");
        String devAddr = "";
        String devName = "";
        try { devAddr = dev.getAddress() != null ? dev.getAddress() : ""; } catch (SecurityException ignored) { }
        try { devName = dev.getName() != null ? dev.getName() : ""; } catch (SecurityException ignored) { }

        boolean match = false;
        if (!savedAddr.isEmpty() && savedAddr.equalsIgnoreCase(devAddr)) {
            match = true;
        } else {
            String lower = devName.toLowerCase();
            if (lower.contains("handsfreelink") || lower.contains("acura") || lower.contains("honda")) {
                match = true;
            }
        }
        if (!match) return;

        String action = intent.getAction();
        if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
            Log.i(TAG, "Car Bluetooth connected (" + devName + "), starting Standby");
            try {
                CastService.startFromCar(context);
            } catch (Exception e) {
                Log.w(TAG, "Background start blocked (link Car Bluetooth via CompanionDevice in app): " + e.getMessage());
            }
        } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
            Log.i(TAG, "Car Bluetooth disconnected, the car may be off");
            try {
                CastService.carGone(context);
            } catch (Exception ignored) { }
        }
    }
}
