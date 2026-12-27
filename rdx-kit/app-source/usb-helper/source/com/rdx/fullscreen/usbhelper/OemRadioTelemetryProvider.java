package com.rdx.fullscreen.usbhelper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * $0 OEM Radio & TrafficTuner Telemetry Provider.
 *
 * Uses live-verified UNPROTECTED broadcasts (caller=null pid=0 uid=0 requiredPermission=null):
 *  - com.honda.auto.traffictunermanager.datatypes.new_rds_group_received (RDSGroup: int[] mBlockData)
 *  - com.honda.auto.traffictunermanager.datatypes.get_current_hd_signal_quality
 *  - com.honda.auto.traffictunermanager.datatypes.get_current_rds_signal_quality
 *
 * Includes a pure Java 7 IEC 62106 FM RDS decoder for:
 *  - Group 0A / 0B -> 8-char Program Service (Station Name, PS)
 *  - Group 2A      -> 64-char RadioText (Artist / Song Title, RT)
 */
public final class OemRadioTelemetryProvider implements TelemetryProvider {
    private static final String TAG = "RDX.OEMRADIO";

    static final String ACT_RDS_GROUP = "com.honda.auto.traffictunermanager.datatypes.new_rds_group_received";
    static final String ACT_HD_SIG = "com.honda.auto.traffictunermanager.datatypes.get_current_hd_signal_quality";
    static final String ACT_RDS_SIG = "com.honda.auto.traffictunermanager.datatypes.get_current_rds_signal_quality";
    private static final long STALE_RADIO_MS = 15000L;

    private final Context context;
    private final TelemetryBus bus;
    private volatile boolean registered;
    private final RdsDecoder rds = new RdsDecoder();

    public OemRadioTelemetryProvider(Context context, TelemetryBus bus) {
        this.context = context.getApplicationContext();
        this.bus = bus;
    }

    @Override public int getSourceId() { return TelemetrySample.SRC_NATIVE_OEM; }
    @Override public String getName() { return "Acura OEM TrafficTuner/RDS"; }
    @Override public boolean isSimulated() { return false; }
    @Override public boolean isConnected() { return registered; }

    public String getStationName() { return rds.getStationName(); }
    public String getRadioText() { return rds.getRadioText(); }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String act = intent.getAction();
            long now = SystemClock.elapsedRealtime();
            try {
                intent.setExtrasClassLoader(ClassLoader.getSystemClassLoader());
                if (ACT_RDS_GROUP.equals(act)) {
                    int[] blocks = extractRdsBlocks(intent);
                    if (blocks != null && blocks.length >= 4) {
                        if (rds.feedGroup(blocks)) {
                            bus.publish(TelemetrySample.CH_RADIO_SIGNAL, TelemetrySample.SRC_NATIVE_OEM,
                                rds.getPiCode(), 1d, now, STALE_RADIO_MS, true, false);
                        }
                    }
                } else if (ACT_HD_SIG.equals(act) || ACT_RDS_SIG.equals(act)) {
                    int quality = extractIntExtra(intent);
                    if (quality >= 0) {
                        bus.publish(TelemetrySample.CH_RADIO_SIGNAL, TelemetrySample.SRC_NATIVE_OEM,
                            quality, ACT_HD_SIG.equals(act) ? 2d : 1d, now, STALE_RADIO_MS, true, false);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "RADIO_DECODE_ERR: " + t.getMessage());
            }
        }
    };

    private static int[] extractRdsBlocks(Intent intent) {
        if (intent.getExtras() == null) return null;
        for (String key : intent.getExtras().keySet()) {
            Object val = intent.getExtras().get(key);
            if (val instanceof int[]) return (int[]) val;
            if (val instanceof Parcelable) {
                try {
                    Method m = val.getClass().getMethod("getBlockData");
                    Object r = m.invoke(val);
                    if (r instanceof int[]) return (int[]) r;
                } catch (Throwable ignored) { }
                try {
                    Field f = val.getClass().getDeclaredField("mBlockData");
                    f.setAccessible(true);
                    Object r = f.get(val);
                    if (r instanceof int[]) return (int[]) r;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static int extractIntExtra(Intent intent) {
        if (intent.getExtras() == null) return -1;
        for (String key : intent.getExtras().keySet()) {
            Object val = intent.getExtras().get(key);
            if (val instanceof Number) return ((Number) val).intValue();
        }
        return -1;
    }

    @Override
    public synchronized void start() {
        if (registered) return;
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(ACT_RDS_GROUP);
            f.addAction(ACT_HD_SIG);
            f.addAction(ACT_RDS_SIG);
            context.registerReceiver(receiver, f);
            registered = true;
            Log.i(TAG, "OEM_RADIO_STARTED");
        } catch (Throwable t) {
            Log.w(TAG, "OEM_RADIO_START_FAIL: " + t.getMessage());
        }
    }

    @Override
    public synchronized void stop() {
        if (!registered) return;
        registered = false;
        try { context.unregisterReceiver(receiver); } catch (Throwable ignored) { }
    }

    /** Pure Java 7 IEC 62106 FM RDS Group 0A/0B (PS) & Group 2A (RT) decoder (host-tested). */
    public static final class RdsDecoder {
        private final char[] ps = new char[8];
        private final char[] rt = new char[64];
        private int piCode = 0;
        private int lastRtAb = -1;

        public RdsDecoder() { reset(); }

        public synchronized void reset() {
            Arrays.fill(ps, ' ');
            Arrays.fill(rt, ' ');
            piCode = 0;
            lastRtAb = -1;
        }

        private static char safeAscii(int b) {
            int c = b & 0x7F;
            return (c >= 32 && c <= 126) ? (char) c : ' ';
        }

        /** Feeds a 4-word (A, B, C, D) RDS group. Returns true if PS or RT was updated. */
        public synchronized boolean feedGroup(int[] blocks) {
            if (blocks == null || blocks.length < 4) return false;
            int a = blocks[0] & 0xFFFF;
            int b = blocks[1] & 0xFFFF;
            int c = blocks[2] & 0xFFFF;
            int d = blocks[3] & 0xFFFF;
            if (a != 0 && piCode != 0 && a != piCode) {
                reset(); // tuned to a different station -> clear stale PS/RT
            }
            if (a != 0) piCode = a;

            int groupType = (b >> 12) & 0x0F;
            boolean versionB = ((b >> 11) & 1) == 1;

            if (groupType == 0) {
                // Group 0A/0B: Program Service Name (2 chars per segment, 4 segments = 8 chars)
                int seg = (b & 0x03) * 2;
                ps[seg] = safeAscii(d >> 8);
                ps[seg + 1] = safeAscii(d & 0xFF);
                return true;
            }
            if (groupType == 2 && !versionB) {
                // Group 2A: RadioText (4 chars per segment, 16 segments = 64 chars)
                int ab = (b >> 4) & 1;
                if (lastRtAb != -1 && ab != lastRtAb) Arrays.fill(rt, ' ');
                lastRtAb = ab;
                int seg = (b & 0x0F) * 4;
                rt[seg] = safeAscii(c >> 8);
                rt[seg + 1] = safeAscii(c & 0xFF);
                rt[seg + 2] = safeAscii(d >> 8);
                rt[seg + 3] = safeAscii(d & 0xFF);
                return true;
            }
            return false;
        }

        public synchronized int getPiCode() { return piCode; }
        public synchronized String getStationName() { return new String(ps).trim(); }
        public synchronized String getRadioText() { return new String(rt).trim(); }
    }
}
