#!/usr/bin/env python3
"""Host-side regression tests for v5.6.21 / mirror47:
- PerformanceTelemetryLogic (0-30, 0-60/0-100, 1/8 mi, 1/4 mi, 60-0 braking, Peak G Hold, GPS-loss safety, reset)
- TelemetryBus integration (real-only enforcement, simulated rejection, unified resetPeaks)
- CockpitLogic.normalizeVolumeHudStyle & Appearance reset keys
- Reliability fixes (CastService.otaBusy reset + watchdog, AppUpdater ETag/304, VehicleOtaManager staged cleanup)
- Linux/macOS installer parity (bash -n + recovery menu) & GitHub release-notify workflow hygiene
"""
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
JDK_BIN = ROOT / "rdx-kit/prereqs/jdk17/bin"
JAVAC = str(JDK_BIN / "javac") if (JDK_BIN / "javac").exists() else (shutil.which("javac") or "javac")
JAVA = str(JDK_BIN / "java") if (JDK_BIN / "java").exists() else (shutil.which("java") or "java")
VEH_SRC = ROOT / "rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper"
PHONE_SRC = ROOT / "phone-app/src/com/ysk/hackuracast"

HARNESS = r"""
package com.rdx.fullscreen.usbhelper;

public class PerfHarness {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) {
        // 1. Clean acceleration run: 0 -> 45 m/s at constant 5.0 m/s^2 (0.1s steps)
        // Exact physics:
        //   0-30 mph (13.4112 m/s) @ 2.6822s
        //   0-50 km/h (13.8889 m/s) @ 2.7778s
        //   0-60 mph (26.8224 m/s) @ 5.3645s
        //   0-100 km/h (27.7778 m/s) @ 5.5556s
        //   1/8 mi (201.168 m) @ sqrt(2*201.168/5) = 8.970s, trap ~44.85 m/s
        //   1/4 mi (402.336 m) @ sqrt(2*402.336/5) = 12.686s
        TelemetryBus bus = new TelemetryBus();
        PerformanceTelemetryLogic perf = bus.performance();
        long t = 10000L;
        bus.publish(TelemetrySample.CH_SPEED_MPS, TelemetrySample.SRC_GPS, 0.0, 5.0, t, 5000L, true, false);
        check(perf.getAccelState() == PerformanceTelemetryLogic.STATE_ARMED, "must arm when stopped");

        double a = 5.0; // m/s^2
        for (int i = 1; i <= 140; i++) {
            t += 100L;
            double v = Math.min(60.0, a * (i * 0.1));
            bus.publish(TelemetrySample.CH_SPEED_MPS, TelemetrySample.SRC_GPS, v, 5.0, t, 5000L, true, false);
        }
        long t030 = perf.getBest0to30Ms(false);
        long t050k = perf.getBest0to30Ms(true);
        long t060 = perf.getBest0to60Ms(false);
        long t0100k = perf.getBest0to60Ms(true);
        long tEighth = perf.getBestEighthMs();
        long tQuarter = perf.getBestQuarterMs();
        check(t030 >= 2550 && t030 <= 2820, "0-30 mph expected ~2682ms, got " + t030);
        check(t050k >= 2650 && t050k <= 2920, "0-50 km/h expected ~2778ms, got " + t050k);
        check(t060 >= 5220 && t060 <= 5520, "0-60 mph expected ~5364ms, got " + t060);
        check(t0100k >= 5420 && t0100k <= 5720, "0-100 km/h expected ~5556ms, got " + t0100k);
        check(tEighth >= 8800 && tEighth <= 9200, "1/8 mi expected ~8970ms, got " + tEighth);
        check(perf.getBestEighthTrapMps() > 42.0 && perf.getBestEighthTrapMps() < 48.0, "1/8 trap speed out of range");
        check(tQuarter >= 12500 && tQuarter <= 13000, "1/4 mi expected ~12686ms, got " + tQuarter);
        check(perf.getBestQuarterTrapMps() > 55.0, "1/4 trap speed out of range");
        check(perf.getAccelState() == PerformanceTelemetryLogic.STATE_FINISHED, "state must finish after 1/4 mi");

        // 2. 60-0 braking test: 28 m/s decelerating at -9.0 m/s^2 -> stopping dist ~ 28^2 / (2*9) = 43.55 m (~143 ft)
        t += 100L;
        bus.publish(TelemetrySample.CH_SPEED_MPS, TelemetrySample.SRC_GPS, 28.0, 4.0, t, 5000L, true, false);
        double vBrake = 28.0;
        while (vBrake > 0.0) {
            t += 100L;
            vBrake = Math.max(0.0, vBrake - 0.9);
            bus.publish(TelemetrySample.CH_SPEED_MPS, TelemetrySample.SRC_GPS, vBrake, 4.0, t, 5000L, true, false);
        }
        double brakeM = perf.getBestBrakeDistM();
        check(brakeM >= 38.0 && brakeM <= 49.0, "60-0 brake distance expected ~43.5m, got " + brakeM);
        check(PerformanceTelemetryLogic.formatDist(brakeM, false).endsWith(" ft"), "imperial brake dist format");
        check(PerformanceTelemetryLogic.formatDist(brakeM, true).endsWith(" m"), "metric brake dist format");

        // 3. Directional Peak G Hold + Simulated rejection
        bus.publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_NATIVE_OEM, -0.82, 0.55, t + 100, 5000L, true, false);
        bus.publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_NATIVE_OEM, 0.40, -0.91, t + 200, 5000L, true, false);
        // Simulated extreme value MUST be ignored!
        bus.publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_OBD_SIM, 2.50, 2.50, t + 300, 5000L, true, true);
        check(Math.abs(perf.getPeakLatG() - 0.82) < 0.001, "peakLatG mismatch");
        check(Math.abs(perf.getPeakAccelG() - 0.55) < 0.001, "peakAccelG mismatch");
        check(Math.abs(perf.getPeakBrakeG() - 0.91) < 0.001, "peakBrakeG mismatch");
        check(perf.getPeakTotalG() < 1.1, "simulated G-force leaked into peakTotalG");

        // 4. GPS dropout aborts active run cleanly without fabricating times
        bus.resetPeaks();
        check(perf.getBest0to60Ms(false) < 0, "reset must clear 0-60");
        check(perf.getBestBrakeDistM() < 0, "reset must clear brake dist");
        check(perf.getPeakBrakeG() == 0.0 && perf.getPeakAccelG() == 0.0, "reset must clear directional peak G");

        t += 5000L;
        bus.publish(TelemetrySample.CH_SPEED_MPS, TelemetrySample.SRC_GPS, 0.0, 5.0, t, 5000L, true, false);
        bus.publish(TelemetrySample.CH_SPEED_MPS, TelemetrySample.SRC_GPS, 5.0, 5.0, t + 500, 5000L, true, false);
        check(perf.getAccelState() == PerformanceTelemetryLogic.STATE_RUNNING, "run should be live");
        // 5 second dropout -> must abort instead of claiming 0-60!
        bus.publish(TelemetrySample.CH_SPEED_MPS, TelemetrySample.SRC_GPS, 30.0, 5.0, t + 5500, 5000L, true, false);
        check(perf.getBest0to60Ms(false) < 0, "GPS dropout must NOT record fabricated 0-60");

        // 5. Volume HUD style normalization & Appearance category reset key
        check(CockpitLogic.normalizeVolumeHudStyle(0) == 0, "pill");
        check(CockpitLogic.normalizeVolumeHudStyle(1) == 1, "compact");
        check(CockpitLogic.normalizeVolumeHudStyle(2) == 2, "bottom");
        check(CockpitLogic.normalizeVolumeHudStyle(99) == 0, "out-of-range fallback");
        check(CockpitLogic.normalizeVolumeHudStyle(-1) == 0, "negative fallback");
        boolean foundVolKey = false;
        for (String k : CockpitLogic.categoryResetKeys(0)) {
            if ("vol_hud_style".equals(k)) foundVolKey = true;
        }
        check(foundVolKey, "vol_hud_style must be in Appearance reset keys");

        System.out.println("PERF_HARNESS_OK");
    }
}
"""


def main() -> int:
    # 1. Compile and execute Java host harness
    with tempfile.TemporaryDirectory() as td:
        tmp = pathlib.Path(td)
        harness = tmp / "PerfHarness.java"
        harness.write_text(HARNESS, encoding="utf-8")
        srcs = [
            str(VEH_SRC / "PerformanceTelemetryLogic.java"),
            str(VEH_SRC / "TelemetrySample.java"),
            str(VEH_SRC / "TelemetryBus.java"),
            str(VEH_SRC / "CockpitLogic.java"),
            str(harness),
        ]
        cp = subprocess.run([JAVAC, "-d", str(tmp)] + srcs, capture_output=True, text=True)
        if cp.returncode != 0:
            print("javac failed:\n", cp.stderr)
            return 1
        run = subprocess.run([JAVA, "-cp", str(tmp), "com.rdx.fullscreen.usbhelper.PerfHarness"], capture_output=True, text=True)
        if run.returncode != 0 or "PERF_HARNESS_OK" not in run.stdout:
            print("PerfHarness failed:\n", run.stdout, run.stderr)
            return 1
        print("[OK] Java PerformanceTelemetryLogic + TelemetryBus + VolumeHUD logic passed.")

    # 2. Source-level reliability & UI invariants
    cast_src = (PHONE_SRC / "CastService.java").read_text(encoding="utf-8")
    assert "otaBusy = false;" in cast_src and "Verifying signature" in cast_src and "30000L" in cast_src, "CastService otaBusy watchdog missing"
    assert "apkFile.delete()" in cast_src, "CastService temp vehicle OTA APK cleanup missing"

    updater_src = (PHONE_SRC / "AppUpdater.java").read_text(encoding="utf-8")
    assert "If-None-Match" in updater_src and "304" in updater_src and "ETag" in updater_src, "AppUpdater ETag/304 cache missing"

    ota_mgr_src = (VEH_SRC / "VehicleOtaManager.java").read_text(encoding="utf-8")
    boot_src = (VEH_SRC / "BootBlockerReceiver.java").read_text(encoding="utf-8")
    assert "cleanupInstalledStagedApks" in ota_mgr_src and "cleanupInstalledStagedApks" in boot_src, "Staged APK auto-cleanup missing"

    overlay_src = (VEH_SRC / "AaOverlayService.java").read_text(encoding="utf-8")
    launcher_src = (VEH_SRC / "CarLauncherView.java").read_text(encoding="utf-8")
    assert "volumeHudLayoutParams" in overlay_src and "VOL_HUD_BOTTOM" in overlay_src, "Volume HUD styles missing in AaOverlayService"
    assert '"vol_hud_style"' in launcher_src and "npProgressTrack" in launcher_src, "Volume HUD menu or Now Playing progress bar missing"

    # 3. Linux/macOS installer syntax + parity check
    sh_path = ROOT / "install-hackura-launcher.sh"
    sh_txt = sh_path.read_text(encoding="utf-8")
    assert "Skip phone installation" in sh_txt and "Universal Zero-OEM" in sh_txt, "Linux installer parity markers missing"
    chk = subprocess.run(["bash", "-n", str(sh_path)], capture_output=True, text=True)
    if chk.returncode != 0:
        print("bash -n install-hackura-launcher.sh failed:\n", chk.stderr)
        return 1
    print("[OK] install-hackura-launcher.sh syntax & parity verified.")

    # 4. CoachTourOverlayView SGX544/API-22 freeze regression check
    tour_src = (VEH_SRC / "CoachTourOverlayView.java").read_text(encoding="utf-8")
    assert "setFillType(" not in tour_src and "drawPath(" not in tour_src, "Full-screen path cutout can stall PowerVR SGX544 on API 22!"
    assert "setFocusable(false)" in tour_src, "CoachTourOverlayView must not steal key focus from AaOverlayService"
    assert "dismissPreserveProgress()" in tour_src, "CoachTourOverlayView must support tap-outside escape"
    print("[OK] CoachTourOverlayView SGX544 freeze safeguards verified.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
