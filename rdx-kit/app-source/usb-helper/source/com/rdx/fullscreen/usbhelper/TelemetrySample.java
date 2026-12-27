package com.rdx.fullscreen.usbhelper;

/**
 * Immutable telemetry sample for the extensible Hackura TelemetryBus.
 * Every reading carries its provenance (source), monotonic timestamp, measured Hz,
 * availability, validity, staleness window, and explicit simulated flag.
 * Pure Java 7 (host-testable, zero Android dependencies).
 */
public final class TelemetrySample {
    // Telemetry source identifiers (ordered by trust/authority where applicable)
    public static final int SRC_NONE = 0;
    public static final int SRC_NATIVE_OEM = 1;
    public static final int SRC_GPS = 2;
    public static final int SRC_PHONE_SENSOR = 3;
    public static final int SRC_OBD_BLE = 4;
    public static final int SRC_OBD_SIM = 5;
    public static final int SRC_MANUAL = 6;

    // Telemetry channel identifiers
    public static final int CH_G_FORCE = 1;          // value=lateralG, value2=longitudinalG
    public static final int CH_SPEED_MPS = 2;        // value=meters/sec, value2=accuracy_m
    public static final int CH_ALTITUDE_M = 3;       // value=meters
    public static final int CH_BEARING_DEG = 4;      // value=degrees 0..360
    public static final int CH_IDS_MODE = 5;         // value=IDS_UNKNOWN..IDS_SPORT_PLUS
    public static final int CH_SOLAR_ELEVATION = 6;  // value=degrees, value2=1.0 if reliable
    public static final int CH_AUDIO_STATE = 7;      // value=oem audio state int, value2=1.0 if interrupt
    public static final int CH_LCD_STATE = 8;        // value=0 DAY, 1 NIGHT, 2 OFF, 3 INTERRUPTED
    public static final int CH_SPEED_LIMIT = 9;      // value=posted speed limit, value2=1.0 if km/h else mph
    public static final int CH_RADIO_SIGNAL = 10;    // value=signal/PI, value2=2.0 HD else 1.0 RDS
    // Optional OBD / future engine telemetry channels
    public static final int CH_RPM = 20;
    public static final int CH_BOOST_PSI = 21;
    public static final int CH_COOLANT_C = 22;
    public static final int CH_IAT_C = 23;
    public static final int CH_TRANS_C = 24;
    public static final int CH_BATTERY_V = 25;

    // IDS Drive Modes (2019-2021 Acura RDX)
    public static final int IDS_UNKNOWN = 0;
    public static final int IDS_SNOW = 1;
    public static final int IDS_COMFORT = 2;
    public static final int IDS_SPORT = 3;
    public static final int IDS_SPORT_PLUS = 4;

    public final int channel;
    public final int source;
    public final double value;
    public final double value2;
    public final long timestampMs;
    public final float updateHz;
    public final long staleAfterMs;
    public final boolean available;
    public final boolean valid;
    public final boolean simulated;

    public TelemetrySample(
            int channel,
            int source,
            double value,
            double value2,
            long timestampMs,
            float updateHz,
            long staleAfterMs,
            boolean available,
            boolean valid,
            boolean simulated) {
        this.channel = channel;
        this.source = source;
        this.value = value;
        this.value2 = value2;
        this.timestampMs = timestampMs;
        this.updateHz = updateHz;
        this.staleAfterMs = staleAfterMs;
        this.available = available;
        this.valid = valid;
        this.simulated = simulated;
    }

    public static TelemetrySample unavailable(int channel) {
        return new TelemetrySample(channel, SRC_NONE, 0d, 0d, 0L, 0f, 0L, false, false, false);
    }

    public boolean isStale(long nowMs) {
        if (!available || !valid || timestampMs <= 0L) return true;
        if (staleAfterMs <= 0L) return false; // event-driven state (e.g., IDS mode, Audio state)
        long age = nowMs - timestampMs;
        return age < 0L || age > staleAfterMs;
    }

    public boolean isUsable(long nowMs) {
        return available && valid && !isStale(nowMs);
    }

    public String sourceLabel() {
        switch (source) {
            case SRC_NATIVE_OEM: return "OEM";
            case SRC_GPS: return "GPS";
            case SRC_PHONE_SENSOR: return "PHONE";
            case SRC_OBD_BLE: return "OBD";
            case SRC_OBD_SIM: return "SIM";
            case SRC_MANUAL: return "MANUAL";
            default: return "NONE";
        }
    }

    public String statusBadge(long nowMs) {
        if (!available) return "OFFLINE";
        if (!valid) return "INVALID";
        if (isStale(nowMs)) return "STALE";
        return simulated ? "SIM" : "LIVE";
    }

    public static String idsModeLabel(int mode) {
        switch (mode) {
            case IDS_SNOW: return "SNOW";
            case IDS_COMFORT: return "COMFORT";
            case IDS_SPORT: return "SPORT";
            case IDS_SPORT_PLUS: return "SPORT+";
            default: return "AUTO";
        }
    }

    public static String idsModeShort(int mode) {
        switch (mode) {
            case IDS_SNOW: return "SNOW";
            case IDS_COMFORT: return "COMF";
            case IDS_SPORT: return "SPRT";
            case IDS_SPORT_PLUS: return "SPRT+";
            default: return "IDS";
        }
    }
}
