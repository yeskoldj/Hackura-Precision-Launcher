#!/usr/bin/env python3
"""Host-side regression tests for v5.6.24 / mirror49:
1. OEM IDS Individual Settings temporary yield & automatic restore (PersonalIDSActivity vs VehicleIDSDialog)
2. Dynamic Mode animation lag mitigation (debounced IDS Binder scan + transient launcher quiet)
3. Layouts & Profiles / Full Tour Wireless AA GPU freeze hardening:
   - Zero occluded GL_TEXTURE_EXTERNAL_OES overdraw while launcher/menu/tour covers AA (preserving SurfaceTexture)
   - Zero PathCache drawRoundRect/drawPath allocations in CoachTourOverlayView.onDraw
   - Zero per-frame Typeface.create inside AppPanelPreviewView & QuickSwitcherPreviewView onDraw
   - Deferred Show me (Tour) mount from What's New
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

public class OemIdsYieldHarness {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) {
        // 1. IDS window classification
        check(CockpitLogic.classifyIdsWindow("com.honda.ids", "com.honda.ids.VehicleIDSDialog") == CockpitLogic.IDS_WIN_DIALOG,
            "VehicleIDSDialog must classify as IDS_WIN_DIALOG");
        check(CockpitLogic.classifyIdsWindow("com.honda.ids", "com.honda.ids.PersonalIDSActivity") == CockpitLogic.IDS_WIN_INDIVIDUAL,
            "PersonalIDSActivity must classify as IDS_WIN_INDIVIDUAL");
        check(CockpitLogic.classifyIdsWindow("com.honda.ids", "android.widget.FrameLayout") == CockpitLogic.IDS_WIN_INDIVIDUAL,
            "non-dialog com.honda.ids window defaults to IDS_WIN_INDIVIDUAL");
        check(CockpitLogic.classifyIdsWindow("com.honda.settings", "com.honda.settings.MainActivity") == CockpitLogic.IDS_WIN_NONE,
            "non-IDS pkg must classify as IDS_WIN_NONE");

        // 2. Yield & auto-restore lifecycle
        CockpitLogic.OemYieldState st = new CockpitLogic.OemYieldState();
        check(!st.isYielded(), "starts unyielded");

        // Must NOT yield if user already manually minimized Hackura
        check(!st.beginYield("com.honda.ids", true, true, 1000L), "already minimized must not start yield");
        check(!st.isYielded(), "remains unyielded when already minimized");

        // Yield when visible
        check(st.beginYield("com.honda.ids", true, false, 2000L), "visible overlay must yield for PersonalIDSActivity");
        check(st.isYielded() && "com.honda.ids".equals(st.yieldedPkg()), "yielded state recorded");
        check(!st.beginYield("com.honda.ids", true, false, 2100L), "duplicate yield is no-op");

        // Stay yielded during SystemUI volume/toast, IDS dialogs, and reverse camera
        check(!st.shouldRestoreOnWindow("com.android.systemui", "android.widget.FrameLayout", false),
            "transient SystemUI must not prematurely restore");
        check(!st.shouldRestoreOnWindow("com.honda.ids", "com.honda.ids.VehicleIDSDialog", false),
            "IDS dialog must not prematurely restore");
        check(!st.shouldRestoreOnWindow("com.honda.rearcamera", "CameraActivity", false),
            "reverse camera priority must not restore overlay over camera");
        check(!st.shouldRestoreWhenAbsent(true, false), "must not restore while IDS still present");
        check(!st.shouldRestoreWhenAbsent(false, true), "must not restore while reverse camera active");
        check(st.isYielded(), "still yielded");

        // Auto-restore once PersonalIDSActivity closes
        check(st.shouldRestoreWhenAbsent(false, false), "must restore once IDS disappears and no OEM priority active");
        check(!st.isYielded(), "cleared after restore");

        // Window-transition restore path
        check(st.beginYield("com.honda.ids", true, false, 5000L), "re-yield ok");
        check(st.shouldRestoreOnWindow("com.honda.launcher", "Launcher", false), "restores when returning from IDS");
        check(!st.isYielded(), "cleared after window restore");

        // Physical Home press while inside PersonalIDSActivity cancels auto-restore so Honda Home stays up
        check(st.beginYield("com.honda.ids", true, false, 8000L), "yield before Home");
        check(st.onUserHome(), "onUserHome clears yield");
        check(!st.isYielded(), "yield cleared on Home");
        check(!st.shouldRestoreWhenAbsent(false, false), "must NOT auto-restore after explicit Home");

        System.out.println("OEM_IDS_YIELD_HARNESS_OK");
    }
}
"""


def main() -> int:
    with tempfile.TemporaryDirectory() as td:
        tmp = pathlib.Path(td)
        h = tmp / "OemIdsYieldHarness.java"
        h.write_text(HARNESS, encoding="utf-8")
        srcs = [str(VEH_SRC / "CockpitLogic.java"), str(h)]
        cp = subprocess.run([JAVAC, "-d", str(tmp)] + srcs, capture_output=True, text=True)
        if cp.returncode != 0:
            print("javac failed:\n", cp.stderr)
            return 1
        run = subprocess.run([JAVA, "-cp", str(tmp), "com.rdx.fullscreen.usbhelper.OemIdsYieldHarness"], capture_output=True, text=True)
        if run.returncode != 0 or "OEM_IDS_YIELD_HARNESS_OK" not in run.stdout:
            print("Harness failed:\n", run.stdout, run.stderr)
            return 1
        print("[OK] OEM IDS classification & yield/restore state machine passed.")

    perm = (VEH_SRC / "PermissionClickService.java").read_text(encoding="utf-8")
    assert "classifyIdsWindow" in perm and "IDS_WIN_INDIVIDUAL" in perm and "IDS_WIN_DIALOG" in perm, "PermissionClickService missing IDS classification"
    assert "onOemSettingsYield" in perm and "idsYieldWatch" in perm and "onOemSettingsAbsent" in perm, "PermissionClickService missing IDS yield/restore watcher"
    assert "onOemTransientOverlayActive" in perm and "postDelayed(idsScanTask, 450L)" in perm, "Dynamic Mode debounce/quiet missing"

    overlay = (VEH_SRC / "AaOverlayService.java").read_text(encoding="utf-8")
    assert "OVERLAY_YIELDED_OEM_IDS" in overlay and "OVERLAY_RESTORED_OEM_IDS" in overlay, "AaOverlayService missing OEM IDS yield/restore"
    assert "!s.oemYield.isYielded()" in overlay, "Side-Panel must not be consumed while yielded to OEM IDS"
    assert "syncTextureViewAlpha()" in overlay and "if (!surfaceReady)" in overlay, "Hidden TextureView overdraw guard missing or unsafe"
    # Regression guard for Startup=AA Wireless AA black-screen bug:
    # OVERLAY_UPGRADED_IN_PLACE, addWarmupMask, removeWarmupMask, and initLauncherLayer
    # MUST call syncTextureViewAlpha() so textureView never stays stuck at alpha=0f when launcherLayer hides.
    upgrade_idx = overlay.index("OVERLAY_UPGRADED_IN_PLACE")
    upgrade_block = overlay[overlay.rindex("shouldUpgradeOverlayInPlace", 0, upgrade_idx):upgrade_idx]
    assert "launcherLayer.setVisibility(View.GONE)" in upgrade_block and "syncTextureViewAlpha();" in upgrade_block, \
        "OVERLAY_UPGRADED_IN_PLACE must call syncTextureViewAlpha() after hiding launcherLayer"
    add_mask_block = overlay[overlay.index("private void addWarmupMask()"):overlay.index("private void removeWarmupMask()")]
    rem_mask_block = overlay[overlay.index("private void removeWarmupMask()"):overlay.index("WARMUP_MASK hidden")]
    assert "syncTextureViewAlpha();" in add_mask_block and "syncTextureViewAlpha();" in rem_mask_block, \
        "addWarmupMask/removeWarmupMask must call syncTextureViewAlpha()"
    init_block = overlay[overlay.index("private void initLauncherLayer()"):overlay.index("LAUNCHER_READY visible=")]
    assert "syncTextureViewAlpha();" in init_block, "initLauncherLayer must call syncTextureViewAlpha()"

    tour = (VEH_SRC / "CoachTourOverlayView.java").read_text(encoding="utf-8")
    assert "drawRoundRect(" not in tour and "drawPath(" not in tour and "setFillType(" not in tour, "CoachTourOverlayView must avoid SGX544 PathCache masks"
    assert "LAYER_TYPE_NONE" in tour and "setMinHeight(58)" in tour, "CoachTourOverlayView GPU/touchpad hardening missing"

    launcher = (VEH_SRC / "CarLauncherView.java").read_text(encoding="utf-8")
    assert "void setTransientQuiet(" in launcher and "if (transientQuiet) return;" in launcher, "Transient quiet mode missing in CarLauncherView"
    # Verify zero Typeface.create inside AppPanelPreviewView & QuickSwitcherPreviewView onDraw
    preview_block = launcher[launcher.index("class AppPanelPreviewView"):launcher.index("class AppPanelPreviewView") + 7000]
    assert preview_block.count("Typeface.create(") == 2, f"Expected only 2 static PREVIEW_BOLD Typeface.create calls, found {preview_block.count('Typeface.create(')}"

    # Head-unit lightweighting & Sport View readability regression guards
    assert "public void setClockPaused(boolean paused)" in launcher and "if (clockPaused) return;" in launcher, \
        "CarLauncherView must support pausing clockTick while hidden behind fullscreen AA"
    assert "launcherView.setClockPaused(!launcherShown);" in overlay, \
        "AaOverlayService must pause launcher clockTick whenever launcher is not visibly active"

    sport_view = (VEH_SRC / "SportCockpitView.java").read_text(encoding="utf-8")
    on_draw_part = sport_view[sport_view.index("protected void onDraw("):]
    assert "new RectF(" not in on_draw_part and "Typeface.create(" not in on_draw_part, \
        "SportCockpitView.onDraw must have zero RectF/Typeface allocations"
    assert "protected void onVisibilityChanged(" in sport_view and "syncTicker();" in sport_view, \
        "SportCockpitView must stop its animation ticker when hidden (sportOverlay GONE)"
    health_row = sport_view[sport_view.index("private void drawHealthRow("):]
    assert "setTextSize(24f)" in health_row and "setTextSize(23f)" in health_row, \
        "SportCockpitView right-column telemetry rows must use automotive-readable >=23f typography"

    mid_rnd = (VEH_SRC / "SportCockpitMidRenderer.java").read_text(encoding="utf-8")
    mid_draw_part = mid_rnd[mid_rnd.index("private static void drawSplitGSpeed("):]
    assert "new Paint(" not in mid_draw_part and "new RectF(" not in mid_draw_part and "Typeface.create(" not in mid_draw_part, \
        "SportCockpitMidRenderer draw methods must reuse Paint/RectF/Typeface (zero per-frame GC)"
    assert "public static String sportFrameSignature(" in mid_rnd, "SportCockpitMidRenderer missing sportFrameSignature dirty-check"

    nav_bridge = (VEH_SRC / "HondaNavBridge.java").read_text(encoding="utf-8")
    assert "pushGaugeFrame(false);" in nav_bridge and "sportMode ? 200L" in nav_bridge and "sportFrameSignature(" in nav_bridge, \
        "HondaNavBridge must use 200ms cadence and sportFrameSignature dirty-check for Sport MID"

    sport_svc = (VEH_SRC / "SportCockpitService.java").read_text(encoding="utf-8")
    watcher = (VEH_SRC / "NightModeWatcher.java").read_text(encoding="utf-8")
    assert "nightWatcher.start();" in sport_svc and "listeners.remove(this)" in watcher
    assert "if (!listeners.isEmpty()) return true;" in watcher and "dispatch(reported)" in watcher


    print("[OK] OEM IDS yield/restore, Dynamic Mode lag mitigation, Sport View readability & head-unit lightweighting safeguards verified.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
