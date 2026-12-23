package com.google.android.projection.protocol;

/** Car Wi-Fi credentials handed to the phone on request (class and field names match the stock ABI). */
public abstract class CarWifi {
    /** Protos.WifiSecurityMode numbers. */
    public static final int OPEN = 1, WPA2_PERSONAL = 5;

    public abstract CarWifiCredentials getCarWifiCredentials();

    public static class CarWifiCredentials {
        public final String wifiSsid;
        public final String wifiPassword;
        public final int wifiSecurityMode;
        public CarWifiCredentials(String wifiSsid, String wifiPassword, int wifiSecurityMode) {
            this.wifiSsid = wifiSsid; this.wifiPassword = wifiPassword; this.wifiSecurityMode = wifiSecurityMode;
        }
    }
}
