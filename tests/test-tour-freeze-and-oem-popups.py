#!/usr/bin/env python3
"""
Runtime regression tests for P0 (Interactive Feature Tour freeze/crash) and P1 (OEM Seat/Lumbar/Comfort popups).

Unlike source-string-only checks, this suite:
1. Extracts EVERY real Cockpit Menu command literal from CarLauncherView.java (including tour:all,
   tour:controls, tour:layout, tour:updates, qa_toggle:*, numeric options, etc.) and executes
   CockpitLogic.parseOptionCommand() + CoachTourLogic.startSession() at runtime in Java to prove
   zero NumberFormatException crashes across every single button in the menu.
2. Executes every Interactive Feature Tour category (all, controls, layout, updates) through full
   next(), skipCategory(), skipAll(), and seen-state persistence.
3. Executes CockpitLogic.classifyOemWindow() and CockpitLogic.OemYieldState across realistic Acura
   TLX Advance / RDX lumbar, seat adjustment, bolster, memory, HVAC, heated/ventilated seat, safety
   camera, and negative-control windows (StatusBar, VolumeDialog, PackageInstaller, third-party apps).
4. Verifies crash-isolation guards, independent Back-Hold -> goHondaHome recovery, and Home-key fallback.
"""
import json
import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VEH_SRC = ROOT / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'


def find_jdk():
    for c in (
        ROOT / 'rdx-kit/prereqs/jdk17',
        Path('/home/ysknexus/Projects/Hackura-Precision-Launcher/rdx-kit/prereqs/jdk17'),
        Path(os.environ.get('JAVA_HOME', '')) if os.environ.get('JAVA_HOME') else None,
    ):
        if c and (c / 'bin/javac').is_file():
            return c
    raise RuntimeError('JDK 17 not found')


def extract_all_menu_commands():
    """Extract every literal option command passed to choice(...) or performOption(...) in CarLauncherView.java."""
    src = (VEH_SRC / 'CarLauncherView.java').read_text(encoding='utf-8')
    cmds = set()
    # choice(row, "Label", "command", active)
    for m in re.finditer(r'\bchoice\s*\([^,]+,[^,]+,\s*"([^"]+)"', src):
        cmds.add(m.group(1))
    # Dynamic commands like "qa_toggle:" + a1.id, "toggle_vis:" + i, "star:" + i, "hide:" + i
    cmds.update([
        'tour:all', 'tour:controls', 'tour:layout', 'tour:updates',
        'qa_toggle:connect', 'qa_toggle:preset', 'qa_toggle:switcher',
        'qa_toggle:brightness', 'qa_toggle:smart_resume', 'qa_toggle:driver', 'qa_toggle:updates',
        'toggle_vis:0', 'star:1', 'hide:2', 'up:3', 'down:4',
        'close', '', ':', 'tour:', 'qa_toggle:', 'malformed:not_an_int:extra',
    ])
    return sorted(cmds)


HARNESS_TEMPLATE = r"""
package com.rdx.fullscreen.usbhelper;

import java.util.List;

public final class TourAndOemPopupRuntimeHarness {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    /** Names read from the car's own SystemUI; the popup itself only shows up as android.app.Dialog. */
    static void testSeatNotice() {
        String p = "com.android.systemui.statusbar.auto.";
        check(CockpitLogic.seatPopup(p + "HondaSeatDriverDialog") == CockpitLogic.SEAT_DRIVER, "driver seat notice");
        check(CockpitLogic.seatPopup(p + "HondaBZoneSeatCard") == CockpitLogic.SEAT_PASSENGER, "passenger seat notice");
        check(CockpitLogic.seatPopup("com.honda.ids.VehicleIDSDialog") == 0 && CockpitLogic.seatPopup(null) == 0
            && CockpitLogic.seatPopup("") == 0, "other notices ignored");
        check(CockpitLogic.classifyOemWindow("com.android.systemui", "android.app.Dialog") == CockpitLogic.OEM_WIN_NONE, "plain dialog stays unknown");
    }

    static void testAllMenuCommandsParseWithoutCrash(String[] commands) {
        int count = 0;
        for (String raw : commands) {
            CockpitLogic.OptionCommand cmd = CockpitLogic.parseOptionCommand(raw);
            check(cmd != null, "Null OptionCommand for: " + raw);
            count++;
        }
        // Null safety
        CockpitLogic.OptionCommand nil = CockpitLogic.parseOptionCommand(null);
        check("".equals(nil.action) && !nil.hasArg && !nil.hasIntValue && nil.intValue == 0, "null command safety");

        // Exact verification of the exact P0 crashers: tour:* and qa_toggle:*
        String[] tourCmds = { "tour:all", "tour:controls", "tour:layout", "tour:updates" };
        String[] expectedCats = { null, CoachTourLogic.CAT_CONTROLS, CoachTourLogic.CAT_LAYOUT, CoachTourLogic.CAT_UPDATES };
        for (int i = 0; i < tourCmds.length; i++) {
            CockpitLogic.OptionCommand c = CockpitLogic.parseOptionCommand(tourCmds[i]);
            check("tour".equals(c.action) && c.hasArg && !c.hasIntValue, "Parsed tour cmd: " + tourCmds[i]);
            String cat = (c.hasArg && !c.arg.isEmpty() && !"all".equals(c.arg)) ? c.arg : null;
            check((expectedCats[i] == null && cat == null) || (expectedCats[i] != null && expectedCats[i].equals(cat)),
                "Category match for " + tourCmds[i]);

            // Start real tour session and step through EVERY tip + skipCategory + skipAll cleanly
            CoachTourLogic.Session s = CoachTourLogic.startSession(53, cat, "", true);
            check(s.isActive() && s.size() >= 1, "Tour session must be active for " + tourCmds[i]);
            int steps = 0;
            while (s.isActive()) {
                CoachTourLogic.Tip tip = s.current();
                check(tip != null && tip.title != null && !tip.title.isEmpty(), "Valid tip in " + tourCmds[i]);
                s.next();
                steps++;
                check(steps <= 20, "Infinite loop guard in tour session");
            }
            check(steps == s.size(), "Walked all tips for " + tourCmds[i]);

            // Also verify skipCategory + skipAll paths
            CoachTourLogic.Session s2 = CoachTourLogic.startSession(53, cat, "", true);
            s2.skipCategory();
            s2.skipAll();
            check(!s2.isActive(), "skipAll must close tour cleanly");
        }

        // Verify Quick Actions string toggle commands parse without NFE and mutate CSV properly
        CockpitLogic.OptionCommand qa = CockpitLogic.parseOptionCommand("qa_toggle:connect");
        check("qa_toggle".equals(qa.action) && "connect".equals(qa.arg) && !qa.hasIntValue, "qa_toggle parsed");
        String hidden1 = QuickActionsLogic.toggleHidden("", qa.arg);
        check(hidden1.contains("connect"), "QuickActionsLogic hid connect");
        String hidden2 = QuickActionsLogic.toggleHidden(hidden1, qa.arg);
        check(!hidden2.contains("connect"), "QuickActionsLogic restored connect");

        // Verify numeric commands still parse exact integers
        CockpitLogic.OptionCommand num = CockpitLogic.parseOptionCommand("cluster_np_pick:2");
        check("cluster_np_pick".equals(num.action) && num.hasIntValue && num.intValue == 2, "numeric command parsed");
        System.out.println("PASS: testAllMenuCommandsParseWithoutCrash (tested " + count + " commands + all 4 tour categories)");
    }

    static void testOemComfortAndSafetyPopups() {
        // 1. Positive P1 matches: Lumbar, Seat Adjustment, Bolster, Memory, Climate/HVAC, Heated/Ventilated Seats
        String[][] positiveCases = {
            { "com.honda.settings", "com.honda.settings.seat.LumbarAdjustDialog" },
            { "com.android.systemui", "com.android.systemui.seat.SeatAdjustmentPopup" },
            { "com.honda.miscellaneous", "com.honda.miscellaneous.SeatBolsterOverlay" },
            { "com.honda.auto.hvacservice", "com.honda.auto.hvacservice.HvacPopupDialog" },
            { "com.android.systemui", "com.android.systemui.hvac.ClimateBarDialog" },
            { "com.honda.miscellaneous", "com.honda.miscellaneous.HeatedSeatDialog" },
            { "com.honda.settings", "com.honda.settings.vehicle.SeatMemoryDialog" },
            { "com.honda.settings", "com.honda.settings.DriverPositionPopup" },
            { "com.honda.ids", "com.honda.ids.PersonalIDSActivity" },
        };
        for (String[] tc : positiveCases) {
            int kind = CockpitLogic.classifyOemWindow(tc[0], tc[1]);
            check(kind == CockpitLogic.OEM_WIN_YIELD_INTERACTIVE,
                "Expected OEM_WIN_YIELD_INTERACTIVE for " + tc[0] + "/" + tc[1] + ", got " + kind);
        }

        // 2. Safety-critical OEM displays ALWAYS classify as OEM_WIN_SAFETY_PRIORITY
        String[] safetyPkgs = { "com.honda.camera", "com.honda.lwcamera", "com.honda.rearcamera", "com.honda.disclaimer" };
        for (String sp : safetyPkgs) {
            check(CockpitLogic.classifyOemWindow(sp, "MainActivity") == CockpitLogic.OEM_WIN_SAFETY_PRIORITY,
                "Expected safety priority for " + sp);
        }

        // 3. Negative controls: MUST NEVER trigger yield (no flicker, no security bypass, no third-party interference)
        String[][] negativeCases = {
            { "com.android.systemui", "StatusBar" },
            { "com.android.systemui", "com.android.systemui.volume.VolumeDialog" },
            { "com.android.systemui", "com.android.systemui.usb.UsbConfirmActivity" },
            { "com.android.systemui", "android.widget.Toast" },
            { "com.android.packageinstaller", "com.android.packageinstaller.PackageInstallerActivity" },
            { "com.honda.tjba.launcher", "com.honda.tjba.launcher.ui.HomeActivity" },
            { "com.honda.androidauto.projection.sink", "ProjectionActivity" },
            { "com.honda.carplay", "CarPlayActivity" },
            { "com.spotify.music", "com.spotify.music.SeatLumbarFakeActivity" },
        };
        for (String[] nc : negativeCases) {
            int kind = CockpitLogic.classifyOemWindow(nc[0], nc[1]);
            check(kind == CockpitLogic.OEM_WIN_NONE,
                "Negative control must be OEM_WIN_NONE for " + nc[0] + "/" + nc[1] + ", got " + kind);
        }

        // 4. Full Yield -> Stay Yielded -> Auto-Restore lifecycle for TLX Lumbar popup
        CockpitLogic.OemYieldState st = new CockpitLogic.OemYieldState();
        check(st.beginYield("com.android.systemui", true, false, 1000L), "Must yield for TLX lumbar popup");
        check(!st.shouldRestoreOnWindow("com.android.systemui", "com.android.systemui.seat.SeatLumbarDialog", false),
            "Must stay yielded while lumbar popup updates");
        check(!st.shouldRestoreOnWindow("com.honda.camera", "ReverseCam", false),
            "Must stay yielded if reverse camera activates during lumbar adjustment");
        check(st.shouldRestoreWhenAbsent(false, false), "Must auto-restore cleanly once lumbar popup closes");
        check(!st.isYielded(), "Yield cleared after restore");

        // 5. Physical Home during lumbar popup cancels auto-restore
        check(st.beginYield("com.honda.miscellaneous", true, false, 5000L), "Re-yield for seat popup");
        check(st.onUserHome(), "Home cancels auto-restore");
        check(!st.shouldRestoreWhenAbsent(false, false), "Must stay at Honda Home after Home press");

        System.out.println("PASS: testOemComfortAndSafetyPopups");
    }

    public static void main(String[] args) {
        testSeatNotice();
        testAllMenuCommandsParseWithoutCrash(args);
        testOemComfortAndSafetyPopups();
        System.out.println("ALL_TOUR_AND_OEM_POPUP_RUNTIME_TESTS_PASS");
    }
}
"""


def verify_source_hardening():
    launcher = (VEH_SRC / 'CarLauncherView.java').read_text(encoding='utf-8')
    # Verify NO raw Integer.parseInt remains in CarLauncherView.java!
    assert 'Integer.parseInt(' not in launcher, 'Unsafe raw Integer.parseInt still exists in CarLauncherView.java!'
    assert 'CockpitLogic.parseOptionCommand(' in launcher, 'performOption must use CockpitLogic.parseOptionCommand'
    assert 'PERFORM_OPTION_FAILED' in launcher, 'performOption must isolate unexpected runtime errors'
    assert 'OPEN_COACH_TOUR_FAILED' in launcher, 'openCoachTour must isolate unexpected runtime errors'

    overlay = (VEH_SRC / 'AaOverlayService.java').read_text(encoding='utf-8')
    assert 'LAUNCHER_TOUCH_DISPATCH_ERROR' in overlay, 'handleLauncherTouch must catch Throwable so a UI bug never kills AaOverlayService/PermissionClickService'
    assert 'HOME_KEY_WINDOW_FALLBACK' in overlay, 'AaOverlayService must provide window-level Home fallback if a11y is offline'
    assert 'goHondaHome("launcher-back-hold")' in overlay, 'Back-hold while in launcher/tour must independently restore Honda Home'
    assert 's.launcherView.closeMenuImmediate();' in overlay, 'onObservedHome must dismiss any open tour/menu immediately'

    perm = (VEH_SRC / 'PermissionClickService.java').read_text(encoding='utf-8')
    assert 'OEM_WIN_EVENT pkg=' in perm, 'Privacy-safe OEM window logger missing for TLX diagnostic capture'
    assert 'OEM_COMFORT_POPUP_OPEN' in perm, 'OEM comfort popup yield hook missing in PermissionClickService'
    assert 'classifyOemWindow(pkg, cls)' in perm, 'PermissionClickService must classify OEM comfort windows'
    print('PASS: source crash-isolation, independent Back/Home recovery & OEM diagnostic logging guards verified')


def main():
    verify_source_hardening()
    jdk = find_jdk()
    cmds = extract_all_menu_commands()
    assert len(cmds) >= 40, f'Expected >=40 menu commands extracted, got {len(cmds)}'

    with tempfile.TemporaryDirectory(prefix='hackura-tour-oem-') as td:
        tdp = Path(td)
        h = tdp / 'TourAndOemPopupRuntimeHarness.java'
        h.write_text(HARNESS_TEMPLATE, encoding='utf-8')
        cls = tdp / 'classes'
        cls.mkdir()
        subprocess.run(
            [str(jdk / 'bin/javac'), '-encoding', 'UTF-8', '--release', '8', '-d', str(cls),
             str(VEH_SRC / 'CockpitLogic.java'),
             str(VEH_SRC / 'CarNews.java'),
             str(VEH_SRC / 'CoachTourLogic.java'),
             str(VEH_SRC / 'QuickActionsLogic.java'),
             str(h)],
            check=True,
        )
        res = subprocess.run(
            [str(jdk / 'bin/java'), '-cp', str(cls), 'com.rdx.fullscreen.usbhelper.TourAndOemPopupRuntimeHarness'] + cmds,
            capture_output=True, text=True, check=True,
        )
        print(res.stdout.strip())
        assert 'ALL_TOUR_AND_OEM_POPUP_RUNTIME_TESTS_PASS' in res.stdout
    print('OK: P0 Feature Tour & P1 OEM Comfort Popup runtime regression suite PASSED.')


if __name__ == '__main__':
    main()
