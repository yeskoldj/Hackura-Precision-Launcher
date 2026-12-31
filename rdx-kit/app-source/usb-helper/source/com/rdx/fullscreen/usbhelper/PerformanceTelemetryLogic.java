package com.rdx.fullscreen.usbhelper;

import java.util.Locale;

/**
 * Pure Java 7 $0 Native Performance Telemetry Engine fed strictly by real GPS speed
 * and real Acura OEM G-Forces (zero simulated or fabricated values).
 *
 * Tracks:
 *  - 0-30 mph / 0-50 km/h acceleration timer (last & best)
 *  - 0-60 mph / 0-100 km/h acceleration timer (last & best)
 *  - 1/8 mile (201.168 m) time + trap speed
 *  - 1/4 mile (402.336 m) time + trap speed
 *  - 60-0 mph / 100-0 km/h braking distance & time
 *  - Directional Peak G-Force Hold (Lateral, Accel, Brake, Total)
 */
public final class PerformanceTelemetryLogic {
    public static final int STATE_STOP_TO_ARM = 0;
    public static final int STATE_ARMED = 1;
    public static final int STATE_RUNNING = 2;
    public static final int STATE_FINISHED = 3;

    static final double STOP_SPEED_MPS = 0.45d;
    static final double LAUNCH_SPEED_MPS = 0.90d;
    static final double MAX_VALID_SPEED_MPS = 115.0d;
    static final long MAX_SAMPLE_GAP_MS = 3000L;

    static final double SPEED_30_MPH_MPS = 13.4112d;
    static final double SPEED_50_KMH_MPS = 13.888889d;
    static final double SPEED_60_MPH_MPS = 26.8224d;
    static final double SPEED_100_KMH_MPS = 27.777778d;
    static final double DIST_EIGHTH_MILE_M = 201.168d;
    static final double DIST_QUARTER_MILE_M = 402.336d;

    static final double BRAKE_ARM_SPEED_MPS = 26.0d;
    static final double BRAKE_DECEL_TRIGGER_MPS2 = -2.2d;

    private int accelState = STATE_STOP_TO_ARM;
    private boolean hasPrevSpeed;
    private double prevSpeedMps;
    private long prevSpeedMs;
    private long lastStopMs;
    private double armDistM;

    private long runStartMs;
    private double runDistM;
    private long run0to30Ms = -1L, run0to50KmhMs = -1L;
    private long run0to60Ms = -1L, run0to100KmhMs = -1L;
    private long runEighthMs = -1L, runQuarterMs = -1L;
    private double runEighthTrapMps = -1d, runQuarterTrapMps = -1d;

    // Best recorded runs (ms < 0 means not yet recorded)
    private long best0to30Ms = -1L, best0to50KmhMs = -1L;
    private long best0to60Ms = -1L, best0to100KmhMs = -1L;
    private long bestEighthMs = -1L, bestQuarterMs = -1L;
    private double bestEighthTrapMps = -1d, bestQuarterTrapMps = -1d;

    // Last completed/crossed values
    private long last0to30Ms = -1L, last0to50KmhMs = -1L;
    private long last0to60Ms = -1L, last0to100KmhMs = -1L;
    private long lastEighthMs = -1L, lastQuarterMs = -1L;
    private double lastEighthTrapMps = -1d, lastQuarterTrapMps = -1d;

    // 60-0 braking state
    private boolean brakeArmed;
    private boolean brakeActive;
    private long brakeStartMs;
    private double brakeDistM;
    private double lastBrakeDistM = -1d;
    private double bestBrakeDistM = -1d;
    private long lastBrakeTimeMs = -1L;

    // Directional real OEM Peak G-Force Hold
    private double peakLatG = 0d;
    private double peakAccelG = 0d;
    private double peakBrakeG = 0d;
    private double peakTotalG = 0d;

    public synchronized void reset() {
        accelState = (hasPrevSpeed && prevSpeedMps <= STOP_SPEED_MPS) ? STATE_ARMED : STATE_STOP_TO_ARM;
        lastStopMs = (hasPrevSpeed && prevSpeedMps <= STOP_SPEED_MPS) ? prevSpeedMs : 0L;
        armDistM = 0d;
        runStartMs = 0L;
        runDistM = 0d;
        run0to30Ms = run0to50KmhMs = run0to60Ms = run0to100KmhMs = -1L;
        runEighthMs = runQuarterMs = -1L;
        runEighthTrapMps = runQuarterTrapMps = -1d;
        best0to30Ms = best0to50KmhMs = best0to60Ms = best0to100KmhMs = -1L;
        bestEighthMs = bestQuarterMs = -1L;
        bestEighthTrapMps = bestQuarterTrapMps = -1d;
        last0to30Ms = last0to50KmhMs = last0to60Ms = last0to100KmhMs = -1L;
        lastEighthMs = lastQuarterMs = -1L;
        lastEighthTrapMps = lastQuarterTrapMps = -1d;
        brakeArmed = false;
        brakeActive = false;
        brakeStartMs = 0L;
        brakeDistM = 0d;
        lastBrakeDistM = -1d;
        bestBrakeDistM = -1d;
        lastBrakeTimeMs = -1L;
        resetGPeaks();
    }

    synchronized void resetGPeaks() {
        peakLatG = 0d;
        peakAccelG = 0d;
        peakBrakeG = 0d;
        peakTotalG = 0d;
    }

    public synchronized void onGForceSample(double latG, double lonG, long nowMs) {
        if (Double.isNaN(latG) || Double.isInfinite(latG) || Double.isNaN(lonG) || Double.isInfinite(lonG)) return;
        double absLat = Math.abs(latG);
        double accel = lonG > 0d ? lonG : 0d;
        double brake = lonG < 0d ? -lonG : 0d;
        double total = Math.sqrt(latG * latG + lonG * lonG);
        if (absLat > peakLatG) peakLatG = absLat;
        if (accel > peakAccelG) peakAccelG = accel;
        if (brake > peakBrakeG) peakBrakeG = brake;
        if (total > peakTotalG) peakTotalG = total;
    }

    public synchronized void onSpeedSample(double speedMps, double accuracyM, long nowMs) {
        if (Double.isNaN(speedMps) || Double.isInfinite(speedMps) || speedMps < 0d || speedMps > MAX_VALID_SPEED_MPS) {
            return;
        }
        // Reject grossly degraded GPS accuracy when accuracy is reported (> 0)
        if (accuracyM > 35.0d) return;

        if (!hasPrevSpeed || nowMs <= prevSpeedMs || (nowMs - prevSpeedMs) > MAX_SAMPLE_GAP_MS) {
            // Fresh stream or GPS dropout: abort any in-progress run honestly
            if (accelState == STATE_RUNNING) accelState = STATE_STOP_TO_ARM;
            brakeArmed = false;
            brakeActive = false;
            prevSpeedMps = speedMps;
            prevSpeedMs = nowMs;
            hasPrevSpeed = true;
            if (speedMps <= STOP_SPEED_MPS) {
                accelState = STATE_ARMED;
                lastStopMs = nowMs;
                armDistM = 0d;
            }
            return;
        }

        double dtSec = (nowMs - prevSpeedMs) / 1000.0d;
        double segDist = 0.5d * (prevSpeedMps + speedMps) * dtSec;

        updateAccel(speedMps, nowMs, dtSec, segDist);
        updateBraking(speedMps, nowMs, dtSec, segDist);

        prevSpeedMps = speedMps;
        prevSpeedMs = nowMs;
    }

    private void updateAccel(double speedMps, long nowMs, double dtSec, double segDist) {
        if (accelState == STATE_STOP_TO_ARM || accelState == STATE_FINISHED) {
            if (speedMps <= STOP_SPEED_MPS) {
                accelState = STATE_ARMED;
                lastStopMs = nowMs;
                armDistM = 0d;
            }
            return;
        }

        if (accelState == STATE_ARMED) {
            if (speedMps <= STOP_SPEED_MPS) {
                lastStopMs = nowMs;
                armDistM = 0d;
                return;
            }
            armDistM += segDist;
            if (speedMps >= LAUNCH_SPEED_MPS) {
                accelState = STATE_RUNNING;
                // Anchor launch at the last stationary sample if within 1.5s for true 0-to-X timing
                runStartMs = (lastStopMs > 0L && (nowMs - lastStopMs) <= 1500L) ? lastStopMs : prevSpeedMs;
                runDistM = armDistM;
                armDistM = 0d;
                run0to30Ms = run0to50KmhMs = run0to60Ms = run0to100KmhMs = -1L;
                runEighthMs = runQuarterMs = -1L;
                runEighthTrapMps = runQuarterTrapMps = -1d;
                checkCrossings(speedMps, nowMs, 0d, runDistM);
            }
            return;
        }

        // STATE_RUNNING
        double prevDist = runDistM;
        runDistM += segDist;
        checkCrossings(speedMps, nowMs, prevDist, runDistM);

        if (runQuarterMs >= 0L) {
            accelState = STATE_FINISHED;
        } else if (speedMps <= STOP_SPEED_MPS) {
            accelState = STATE_ARMED;
        }
    }

    private void checkCrossings(double speedMps, long nowMs, double prevDist, double curDist) {
        if (run0to30Ms < 0L && speedMps >= SPEED_30_MPH_MPS) {
            run0to30Ms = interpCrossingMs(prevSpeedMps, speedMps, SPEED_30_MPH_MPS, prevSpeedMs, nowMs) - runStartMs;
            if (run0to30Ms > 0L) {
                last0to30Ms = run0to30Ms;
                if (best0to30Ms < 0L || run0to30Ms < best0to30Ms) best0to30Ms = run0to30Ms;
            }
        }
        if (run0to50KmhMs < 0L && speedMps >= SPEED_50_KMH_MPS) {
            run0to50KmhMs = interpCrossingMs(prevSpeedMps, speedMps, SPEED_50_KMH_MPS, prevSpeedMs, nowMs) - runStartMs;
            if (run0to50KmhMs > 0L) {
                last0to50KmhMs = run0to50KmhMs;
                if (best0to50KmhMs < 0L || run0to50KmhMs < best0to50KmhMs) best0to50KmhMs = run0to50KmhMs;
            }
        }
        if (run0to60Ms < 0L && speedMps >= SPEED_60_MPH_MPS) {
            run0to60Ms = interpCrossingMs(prevSpeedMps, speedMps, SPEED_60_MPH_MPS, prevSpeedMs, nowMs) - runStartMs;
            if (run0to60Ms > 0L) {
                last0to60Ms = run0to60Ms;
                if (best0to60Ms < 0L || run0to60Ms < best0to60Ms) best0to60Ms = run0to60Ms;
            }
        }
        if (run0to100KmhMs < 0L && speedMps >= SPEED_100_KMH_MPS) {
            run0to100KmhMs = interpCrossingMs(prevSpeedMps, speedMps, SPEED_100_KMH_MPS, prevSpeedMs, nowMs) - runStartMs;
            if (run0to100KmhMs > 0L) {
                last0to100KmhMs = run0to100KmhMs;
                if (best0to100KmhMs < 0L || run0to100KmhMs < best0to100KmhMs) best0to100KmhMs = run0to100KmhMs;
            }
        }
        if (runEighthMs < 0L && curDist >= DIST_EIGHTH_MILE_M) {
            double frac = fracBetween(prevDist, curDist, DIST_EIGHTH_MILE_M);
            runEighthMs = Math.round(prevSpeedMs + frac * (nowMs - prevSpeedMs)) - runStartMs;
            runEighthTrapMps = prevSpeedMps + frac * (speedMps - prevSpeedMps);
            if (runEighthMs > 0L) {
                lastEighthMs = runEighthMs;
                lastEighthTrapMps = runEighthTrapMps;
                if (bestEighthMs < 0L || runEighthMs < bestEighthMs) {
                    bestEighthMs = runEighthMs;
                    bestEighthTrapMps = runEighthTrapMps;
                }
            }
        }
        if (runQuarterMs < 0L && curDist >= DIST_QUARTER_MILE_M) {
            double frac = fracBetween(prevDist, curDist, DIST_QUARTER_MILE_M);
            runQuarterMs = Math.round(prevSpeedMs + frac * (nowMs - prevSpeedMs)) - runStartMs;
            runQuarterTrapMps = prevSpeedMps + frac * (speedMps - prevSpeedMps);
            if (runQuarterMs > 0L) {
                lastQuarterMs = runQuarterMs;
                lastQuarterTrapMps = runQuarterTrapMps;
                if (bestQuarterMs < 0L || runQuarterMs < bestQuarterMs) {
                    bestQuarterMs = runQuarterMs;
                    bestQuarterTrapMps = runQuarterTrapMps;
                }
            }
        }
    }

    private void updateBraking(double speedMps, long nowMs, double dtSec, double segDist) {
        if (!brakeActive) {
            if (speedMps >= BRAKE_ARM_SPEED_MPS) {
                brakeArmed = true;
            }
            if (brakeArmed) {
                double accelMps2 = (speedMps - prevSpeedMps) / Math.max(0.05d, dtSec);
                if (accelMps2 <= BRAKE_DECEL_TRIGGER_MPS2 && prevSpeedMps >= BRAKE_ARM_SPEED_MPS - 0.5d) {
                    brakeActive = true;
                    brakeStartMs = prevSpeedMs;
                    brakeDistM = segDist;
                } else if (speedMps < BRAKE_ARM_SPEED_MPS - 4.0d) {
                    brakeArmed = false;
                }
            }
            return;
        }

        // Currently recording a braking run
        if (speedMps > prevSpeedMps + 1.5d) {
            // Driver released brake and accelerated before stopping
            brakeActive = false;
            brakeArmed = speedMps >= BRAKE_ARM_SPEED_MPS;
            return;
        }
        brakeDistM += segDist;
        if (speedMps <= STOP_SPEED_MPS) {
            long dur = nowMs - brakeStartMs;
            if (dur > 200L && brakeDistM > 5.0d && brakeDistM < 500.0d) {
                lastBrakeDistM = brakeDistM;
                lastBrakeTimeMs = dur;
                if (bestBrakeDistM < 0d || brakeDistM < bestBrakeDistM) {
                    bestBrakeDistM = brakeDistM;
                }
            }
            brakeActive = false;
            brakeArmed = false;
        }
    }

    private static long interpCrossingMs(double v0, double v1, double target, long t0, long t1) {
        double frac = fracBetween(v0, v1, target);
        return Math.round(t0 + frac * (t1 - t0));
    }

    private static double fracBetween(double a, double b, double target) {
        double span = b - a;
        if (span <= 1e-6d) return 1.0d;
        double f = (target - a) / span;
        return Math.max(0d, Math.min(1d, f));
    }

    public synchronized int getAccelState() { return accelState; }
    public synchronized boolean isBrakingActive() { return brakeActive; }

    public synchronized long getBest0to30Ms(boolean kmh) { return kmh ? best0to50KmhMs : best0to30Ms; }
    public synchronized long getBest0to60Ms(boolean kmh) { return kmh ? best0to100KmhMs : best0to60Ms; }
    public synchronized long getLast0to60Ms(boolean kmh) { return kmh ? last0to100KmhMs : last0to60Ms; }
    public synchronized long getBestEighthMs() { return bestEighthMs; }
    public synchronized double getBestEighthTrapMps() { return bestEighthTrapMps; }
    public synchronized long getBestQuarterMs() { return bestQuarterMs; }
    public synchronized double getBestQuarterTrapMps() { return bestQuarterTrapMps; }
    public synchronized double getBestBrakeDistM() { return bestBrakeDistM; }
    public synchronized double getLastBrakeDistM() { return lastBrakeDistM; }
    public synchronized long getLastBrakeTimeMs() { return lastBrakeTimeMs; }

    public synchronized double getPeakLatG() { return peakLatG; }
    public synchronized double getPeakAccelG() { return peakAccelG; }
    public synchronized double getPeakBrakeG() { return peakBrakeG; }
    public synchronized double getPeakTotalG() { return peakTotalG; }

    public synchronized String stateLabel() {
        if (brakeActive) return "BRAKING";
        switch (accelState) {
            case STATE_ARMED: return "ARMED";
            case STATE_RUNNING: return "RUN LIVE";
            case STATE_FINISHED: return "COMPLETE";
            default: return "STOP TO ARM";
        }
    }

    public static String formatTimeSec(long ms) {
        if (ms <= 0L) return "--.-s";
        return String.format(Locale.US, "%.2fs", ms / 1000.0d);
    }

    public static String formatDist(double meters, boolean kmh) {
        if (meters <= 0d) return kmh ? "-- m" : "-- ft";
        return kmh
            ? String.format(Locale.US, "%.1f m", meters)
            : String.format(Locale.US, "%.0f ft", meters * 3.28084d);
    }

    public static String formatTrap(double mps, boolean kmh) {
        if (mps <= 0d) return "";
        double val = mps * (kmh ? 3.6d : 2.2369363d);
        return String.format(Locale.US, "@ %.0f%s", val, kmh ? "k" : "mph");
    }
}
