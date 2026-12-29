#!/usr/bin/env python3
"""Host-side regression tests for Independent Cinematic Welcome Experience:
- Genuine ignition-cycle detection (cold boot, deep sleep, screen off->on >=15s, Honda OEM LCD off->on >=15s)
- Zero false replays on ordinary AA/Wi-Fi reconnections or app switches (even after 5-60+ minutes)
- Off mode & moving-vehicle suppression
- Zero-teardown in-place overlay upgrade on aa.overlay.VIDEO so AA connecting never interrupts welcome
- OEM priority safety window detection (reverse camera, multi-view camera, safety/disclaimer)
- Cached local startup without phone connected (WelcomeStore + CarLauncherView + PersistentBootService)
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

HARNESS = r"""
package com.rdx.fullscreen.usbhelper;

public class WelcomeIgnitionHarness {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) {
        // 1. Cold boot plays once (Precision or Sport), never when Off or moving
        check(CockpitLogic.welcomeDue(CockpitLogic.WELCOME_PRECISION, "boot-2", "boot-1", 5000L, 0L, 0L, false),
            "cold boot must play Precision");
        check(CockpitLogic.welcomeDue(CockpitLogic.WELCOME_SPORT, "boot-2", "", 0L, 0L, 0L, false),
            "first cold boot must play Sport");
        check(!CockpitLogic.welcomeDue(CockpitLogic.WELCOME_OFF, "boot-2", "boot-1", 0L, 0L, 0L, false),
            "WELCOME_OFF must never play");
        check(!CockpitLogic.welcomeDue(CockpitLogic.WELCOME_PRECISION, "boot-2", "boot-1", 0L, 0L, 0L, true),
            "moving vehicle must never play welcome");

        // 2. Ordinary AA / Wi-Fi reconnect or app switch on same boot (even 30 min later) MUST NOT replay!
        check(!CockpitLogic.welcomeDue(CockpitLogic.WELCOME_PRECISION, "boot-2", "boot-2", 12000L, 0L, 1800000L, false),
            "same boot + 30 min reconnect without ignition cycle must NOT replay");
        check(!CockpitLogic.welcomeDue(CockpitLogic.WELCOME_SPORT, "boot-2", "boot-2", 12000L, 12000L, 600000L, false),
            "startedAt == playedAt must NOT replay");
        check(!CockpitLogic.welcomeDue(CockpitLogic.WELCOME_SPORT, "boot-2", "boot-2", 50000L, 40000L, 600000L, false),
            "older startedAt must NOT replay");

        // 3. Genuine ignition wake (deep sleep / screen-off >=15s / OEM LCD off->on >=15s) replays once
        check(CockpitLogic.welcomeDue(CockpitLogic.WELCOME_PRECISION, "boot-2", "boot-2", 12000L, 450000L, 438000L, false),
            "genuine wake startedAt > playedAt must play");
        check(!CockpitLogic.welcomeDue(CockpitLogic.WELCOME_PRECISION, "boot-2", "boot-2", 451000L, 450000L, 1000L, false),
            "after playing for that wake, must NOT replay again");

        // 4. Genuine off-duration threshold
        check(!CockpitLogic.isGenuineIgnitionOff(0L), "0ms is not ignition off");
        check(!CockpitLogic.isGenuineIgnitionOff(14999L), "14.999s brief screen flicker is not ignition off");
        check(CockpitLogic.isGenuineIgnitionOff(15000L), "15s off is genuine ignition off");
        check(CockpitLogic.isGenuineIgnitionOff(120000L), "2 min off is genuine ignition off");

        // 5. In-place overlay upgrade guard (aa.overlay.VIDEO must not tear down live welcome)
        check(CockpitLogic.shouldUpgradeOverlayInPlace(true, false, false), "live overlay upgrades in-place");
        check(!CockpitLogic.shouldUpgradeOverlayInPlace(false, false, false), "null container creates fresh overlay");
        check(!CockpitLogic.shouldUpgradeOverlayInPlace(true, true, false), "testMode does not upgrade in-place");
        check(!CockpitLogic.shouldUpgradeOverlayInPlace(true, false, true), "destroyed overlay does not upgrade in-place");

        // 6. OEM safety-critical display priority (reverse camera, multi-view, warnings)
        check(CockpitLogic.isOemPriorityPackage("com.honda.rearcamera"), "Honda rear camera");
        check(CockpitLogic.isOemPriorityPackage("com.honda.multiviewcamera"), "Honda multiview camera");
        check(CockpitLogic.isOemPriorityPackage("com.honda.camera.service"), "Honda camera service");
        check(CockpitLogic.isOemPriorityPackage("com.honda.disclaimer"), "Honda disclaimer");
        check(CockpitLogic.isOemPriorityPackage("com.honda.safety"), "Honda safety");
        check(!CockpitLogic.isOemPriorityPackage("com.rdx.fullscreen.usbhelper"), "Hackura itself is not OEM priority");
        check(!CockpitLogic.isOemPriorityPackage("com.google.android.projection.gearhead"), "AA is not OEM priority");
        check(!CockpitLogic.isOemPriorityPackage(""), "empty pkg");
        check(!CockpitLogic.isOemPriorityPackage(null), "null pkg");

        System.out.println("WELCOME_IGNITION_HARNESS_OK");
    }
}
"""


def main() -> int:
    with tempfile.TemporaryDirectory() as td:
        tmp = pathlib.Path(td)
        h = tmp / "WelcomeIgnitionHarness.java"
        h.write_text(HARNESS, encoding="utf-8")
        srcs = [str(VEH_SRC / "CockpitLogic.java"), str(h)]
        cp = subprocess.run([JAVAC, "-d", str(tmp)] + srcs, capture_output=True, text=True)
        if cp.returncode != 0:
            print("javac failed:\n", cp.stderr)
            return 1
        run = subprocess.run([JAVA, "-cp", str(tmp), "com.rdx.fullscreen.usbhelper.WelcomeIgnitionHarness"], capture_output=True, text=True)
        if run.returncode != 0 or "WELCOME_IGNITION_HARNESS_OK" not in run.stdout:
            print("Harness failed:\n", run.stdout, run.stderr)
            return 1
        print("[OK] Java independent welcome & ignition cycle logic passed.")

    overlay = (VEH_SRC / "AaOverlayService.java").read_text(encoding="utf-8")
    assert "ACTION_IGNITION_WELCOME" in overlay, "Missing ACTION_IGNITION_WELCOME"
    assert "shouldUpgradeOverlayInPlace" in overlay and "OVERLAY_UPGRADED_IN_PLACE" in overlay, "Missing zero-teardown aa.overlay.VIDEO upgrade"
    assert "container.addView(welcome" in overlay, "WelcomeLayer must mount directly on container (decoupled from launcherLayer)"
    assert "onWelcomeCompleted()" in overlay, "Missing smooth post-welcome transition to configured startup screen"
    assert "onOemPriorityWindow" in overlay and "onScreenOff" in overlay, "Missing OEM priority / screen-off safety hooks"
    assert "launcherLayer.addView(welcome" not in overlay, "WelcomeLayer must NOT be coupled inside launcherLayer"

    car_start = (VEH_SRC / "CarStart.java").read_text(encoding="utf-8")
    assert "ACT_LCD_STATUS" in car_start and "WELCOME_COALESCE_MS" in car_start, "CarStart missing OEM LCD ignition watcher or coalescing"
    assert "AaOverlayService.onCarStart(appContext)" in car_start, "CarStart must notify AaOverlayService with appContext for zero-phone wake"

    perm = (VEH_SRC / "PermissionClickService.java").read_text(encoding="utf-8")
    assert "isOemPriorityPackage" in perm and "onOemPriorityWindow" in perm, "PermissionClickService missing OEM camera/safety priority yield"

    boot_svc = (VEH_SRC / "PersistentBootService.java").read_text(encoding="utf-8")
    assert "ACTION_IGNITION_WELCOME" in boot_svc and "hasWelcomeEnabledCached" in boot_svc, "PersistentBootService missing cold-boot independent welcome"

    launcher = (VEH_SRC / "CarLauncherView.java").read_text(encoding="utf-8")
    assert "welcome_cached_mode" in launcher and "hasWelcomeEnabledCached" in launcher, "CarLauncherView missing local cached welcome config"
    assert '"welcome_mode"' in launcher, "Cockpit Menu missing in-car Welcome selector"

    welcome_layer = (VEH_SRC / "WelcomeLayer.java").read_text(encoding="utf-8")
    assert "void onDone(String why)" in welcome_layer and "setFocusable(false)" in welcome_layer, "WelcomeLayer missing onDone callback or focus-safe flag"
    assert "NeutralPrecisionStage" in welcome_layer and "mode=neutral" in welcome_layer, "WelcomeLayer missing vehicle-neutral first-time Precision intro"

    welcome_cars = (ROOT / "phone-app/src/com/ysk/hackuracast/WelcomeCars.java").read_text(encoding="utf-8")
    assert "NEUTRAL_ID" in welcome_cars and "if (id == null || id.trim().isEmpty()) return null;" in welcome_cars, "WelcomeCars must default to vehicle-neutral when no car is selected"

    main_act = (ROOT / "phone-app/src/com/ysk/hackuracast/MainActivity.java").read_text(encoding="utf-8")
    ui_pol = (ROOT / "phone-app/src/com/ysk/hackuracast/PhoneUiPolicy.java").read_text(encoding="utf-8")
    assert "PhoneUiPolicy.MODEL_NEUTRAL" in main_act and "Vehicle-Neutral" in ui_pol, \
        "Phone progressive welcome picker missing Vehicle-Neutral option"

    print("[OK] Independent Cinematic Welcome & vehicle-neutral first-time invariants verified.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
