package com.rdx.fullscreen.usbhelper;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Strictly EXPERIMENTAL simulated OBD-II provider (isSimulated = true).
 * Exercises the exact TelemetryProvider contract for future real Bluetooth OBD-II (vLinker / STN),
 * NEVER starts by default, and EVERY sample is tagged simulated=true so UI/MID MUST display "SIM".
 */
public final class ObdSimulatedProvider implements TelemetryProvider {
    private static final long TICK_MS = 200L; // 5 Hz simulated OBD cadence
    private static final long STALE_MS = 1500L;

    private final TelemetryBus bus;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private int tick;

    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            tick++;
            long now = SystemClock.elapsedRealtime();
            double phase = tick * 0.14d;
            double rpm = 1400d + 2400d * (0.5d + 0.5d * Math.sin(phase));
            double boostPsi = -4.0d + 22.5d * (0.5d + 0.5d * Math.sin(phase - 0.3d));
            double coolantC = 88d + 2.5d * Math.sin(phase * 0.15d);
            double iatC = 34d + 4.0d * Math.sin(phase * 0.2d);
            double transC = 76d + 3.0d * Math.sin(phase * 0.1d);
            double battV = 14.1d + 0.1d * Math.cos(phase * 0.25d);

            bus.publish(TelemetrySample.CH_RPM, TelemetrySample.SRC_OBD_SIM, rpm, 0d, now, STALE_MS, true, true);
            bus.publish(TelemetrySample.CH_BOOST_PSI, TelemetrySample.SRC_OBD_SIM, boostPsi, 0d, now, STALE_MS, true, true);
            bus.publish(TelemetrySample.CH_COOLANT_C, TelemetrySample.SRC_OBD_SIM, coolantC, 0d, now, STALE_MS, true, true);
            bus.publish(TelemetrySample.CH_IAT_C, TelemetrySample.SRC_OBD_SIM, iatC, 0d, now, STALE_MS, true, true);
            bus.publish(TelemetrySample.CH_TRANS_C, TelemetrySample.SRC_OBD_SIM, transC, 0d, now, STALE_MS, true, true);
            bus.publish(TelemetrySample.CH_BATTERY_V, TelemetrySample.SRC_OBD_SIM, battV, 0d, now, STALE_MS, true, true);

            main.postDelayed(this, TICK_MS);
        }
    };

    public ObdSimulatedProvider(TelemetryBus bus) {
        this.bus = bus;
    }

    @Override public int getSourceId() { return TelemetrySample.SRC_OBD_SIM; }
    @Override public String getName() { return "OBD-II Simulator (Experimental)"; }
    @Override public boolean isSimulated() { return true; }
    @Override public boolean isConnected() { return running; }

    @Override
    public synchronized void start() {
        if (running) return;
        running = true;
        tick = 0;
        main.post(loop);
    }

    @Override
    public synchronized void stop() {
        if (!running) return;
        running = false;
        main.removeCallbacks(loop);
        bus.disconnectSource(TelemetrySample.SRC_OBD_SIM);
    }
}
