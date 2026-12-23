package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.util.Log;

/**
 * Forwards the head unit's own "gps" location provider to the phone, as stock AA does
 * (LocationSensors: requestLocationUpdates("gps", 0, 0)). Read-only; if the provider or the
 * permission is unavailable it logs once and does nothing.
 */
final class GpsForwarder {
    interface Sink { boolean report(Location location); }

    private static final String TAG = "RDX.GPS";
    private final LocationManager manager;
    private final Sink sink;
    private volatile boolean started;
    private int fixes, failures;

    private final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location location) {
            if (!started || location == null) return;
            boolean ok = sink.report(location);
            if (ok) fixes++; else failures++;
            if (fixes == 1 || fixes % 60 == 0 || !ok)
                Log.i(TAG, "GPS_FIX fixes=" + fixes + " failures=" + failures + " acc=" + location.getAccuracy() + " delivered=" + ok);
        }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) { Log.i(TAG, "GPS_STATUS " + status); }
        @Override public void onProviderEnabled(String provider) { Log.i(TAG, "GPS_PROVIDER_ENABLED"); }
        @Override public void onProviderDisabled(String provider) { Log.i(TAG, "GPS_PROVIDER_DISABLED"); }
    };

    GpsForwarder(Context context, Sink sink) {
        this.manager = (LocationManager) context.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
        this.sink = sink;
    }

    /** Must be called on the main thread. */
    void start() {
        if (started || manager == null) return;
        try {
            if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) Log.w(TAG, "GPS_PROVIDER_DISABLED at start; subscribing anyway");
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, listener, Looper.getMainLooper());
            started = true;
            Log.i(TAG, "GPS_FORWARDING provider=gps");
        } catch (RuntimeException e) {
            Log.w(TAG, "GPS_UNAVAILABLE " + e.getClass().getSimpleName());
        }
    }

    void stop() {
        if (!started) return;
        started = false;
        try { manager.removeUpdates(listener); } catch (RuntimeException ignored) { }
        Log.i(TAG, "GPS_STOPPED fixes=" + fixes + " failures=" + failures);
    }
}
