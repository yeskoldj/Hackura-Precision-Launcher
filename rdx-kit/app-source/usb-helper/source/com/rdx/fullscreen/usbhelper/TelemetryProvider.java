package com.rdx.fullscreen.usbhelper;

/**
 * Contract for any modular telemetry data source (Native OEM, GPS, Phone Sensors,
 * optional Bluetooth OBD-II, or experimental Simulated OBD).
 */
public interface TelemetryProvider {
    int getSourceId();
    String getName();
    boolean isSimulated();
    void start();
    void stop();
    boolean isConnected();
}
