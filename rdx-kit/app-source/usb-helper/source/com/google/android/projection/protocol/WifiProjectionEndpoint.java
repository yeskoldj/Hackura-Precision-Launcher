package com.google.android.projection.protocol;

/**
 * JNI facade for the native Wi-Fi projection service: announces that this car can run Android Auto
 * over Wi-Fi (with the car's BSSID) and answers the phone's credential request. The stock head unit
 * app never registers it; names/descriptors match the stock smali.
 */
public final class WifiProjectionEndpoint {
    @SuppressWarnings("unused") // set by native code
    private long mNativeWifiProjectionEndpoint;
    private final String mCarWifiBssid;
    private final CarWifi mCarWifi;
    private boolean created;

    private native int nativeInit(int serviceId, long receiver, String bssid) throws IllegalStateException;
    private native void nativeShutdown();

    public WifiProjectionEndpoint(String carWifiBssid, CarWifi carWifi) {
        if (carWifiBssid == null) throw new NullPointerException("Null car wifi BSSID");
        mCarWifiBssid = carWifiBssid; mCarWifi = carWifi;
    }

    public void initialize(int serviceId, long receiverHandle) {
        if (nativeInit(serviceId, receiverHandle, mCarWifiBssid) != 0) throw new IllegalStateException("WifiProjectionEndpoint nativeInit rejected");
        created = true;
    }

    public long handle() { return mNativeWifiProjectionEndpoint; }

    public void destroy() { if (created) { created = false; nativeShutdown(); } }

    // Called by native code (exact stock name and descriptor).
    public CarWifi.CarWifiCredentials onWifiCredentialsRequest() { return mCarWifi.getCarWifiCredentials(); }
}
