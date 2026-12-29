"""Host regression tests for Vehicle CoachTourLogic and Phone PhoneCoachLogic (skip category, skip all, replay, safety)."""
import subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
veh_src = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'
ph_src = root / 'phone-app/src/com/ysk/hackuracast'

veh_test = """
package com.rdx.fullscreen.usbhelper;
public class CheckCoachTour {
    static void expect(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    public static void main(String[] args) {
        // 1) Auto-show safety guards
        expect(!CoachTourLogic.shouldAutoShow(36, "", false, false, false), "must not auto-show before safety accepted");
        expect(!CoachTourLogic.shouldAutoShow(36, "", true, true, false), "must not auto-show while moving");
        expect(!CoachTourLogic.shouldAutoShow(36, "", true, false, true), "must not stack on top of What's New");
        expect(CoachTourLogic.shouldAutoShow(36, "", true, false, false), "should auto-show when parked & unseen");

        // 2) Full session & Skip Category behavior
        CoachTourLogic.Session s = CoachTourLogic.startSession(36, null, "", false);
        expect(s.isActive() && s.size() == 5, "expected 5 recent tips on mirror36, got " + s.size());
        expect("controls".equals(s.current().categoryId), "first category should be controls");
        expect(s.currentStepInCategory() == 1 && s.currentCategoryTotal() == 2, "controls should have 2 tips");
        expect(s.hasNextCategory(), "controls must have a next category");

        // Skip entire 'controls' category -> jumps straight to 'layout' (1/2)
        expect(s.skipCategory(), "skipCategory from controls should land on layout");
        expect("layout".equals(s.current().categoryId), "expected layout after skipping controls, got " + s.current().categoryId);
        expect("veh_adaptive_layout".equals(s.current().id), "expected first layout tip");
        String afterSkipControls = s.serializeSeen();
        expect(afterSkipControls.contains("veh_quick_switcher") && afterSkipControls.contains("veh_split_standby"),
            "skipCategory must mark all tips in skipped category as seen");
        expect(!afterSkipControls.contains("veh_adaptive_layout"), "must not mark next category as seen yet");

        // Next advances within 'layout' -> 2/2
        expect(s.next(), "next should advance to multi_driver");
        expect("veh_multi_driver".equals(s.current().id), "expected multi_driver");
        expect(s.currentStepInCategory() == 2 && s.currentCategoryTotal() == 2, "layout step 2/2");

        // Skip all marks remaining tips seen and closes cleanly
        s.skipAll();
        expect(!s.isActive(), "session must be inactive after skipAll");
        String allSeen = s.serializeSeen();
        expect(!CoachTourLogic.shouldAutoShow(36, allSeen, true, false, false), "must not auto-show once all seen");

        // 3) Per-category replay with includeSeen = true
        CoachTourLogic.Session replay = CoachTourLogic.startSession(36, CoachTourLogic.CAT_LAYOUT, allSeen, true);
        expect(replay.isActive() && replay.size() == 2, "layout replay should include 2 tips");
        expect(!replay.hasNextCategory(), "single-category replay has no next category");
        expect(!replay.skipCategory(), "skipCategory on single-category replay finishes session");

        // 4) Version gating: mirror25 must not advertise mirror36 features; mirror42 includes Now Playing MID
        CoachTourLogic.Session old = CoachTourLogic.startSession(25, null, "", false);
        expect(old.size() == 1 && "veh_split_standby".equals(old.current().id), "mirror25 must only show mirror25 tips");
        CoachTourLogic.Session latest = CoachTourLogic.startSession(42, CoachTourLogic.CAT_UPDATES, "", false);
        expect(latest.size() == 2 && "veh_now_playing_mid".equals(latest.current().id), "mirror42 updates category must start with Now Playing MID");
    }
}
"""

ph_test = """
package com.ysk.hackuracast;
public class CheckPhoneCoach {
    static void expect(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    public static void main(String[] args) {
        expect(!PhoneCoachLogic.shouldAutoShow("", false, false), "must not auto-show before safety");
        expect(!PhoneCoachLogic.shouldAutoShow("", true, true), "must not collide with What's New");
        expect(PhoneCoachLogic.shouldAutoShow("", true, false), "should auto-show on clean first launch");

        PhoneCoachLogic.Session s = PhoneCoachLogic.startSession(null, "", false);
        expect(s.isActive() && s.size() == 4, "expected 4 phone tips");
        expect("connectivity".equals(s.current().categoryId), "first phone category must be connectivity");
        expect(s.currentStepInCategory() == 1 && s.currentCategoryTotal() == 2, "connectivity has 2 tips");
        expect(s.hasNextCategory(), "connectivity has next category");

        // Skip connectivity -> jumps directly to updates
        expect(s.skipCategory(), "skipCategory from connectivity should jump to updates");
        expect("updates".equals(s.current().categoryId), "expected updates after skipping connectivity");
        String seen1 = s.serializeSeen();
        expect(seen1.contains("ph_standby_auto") && seen1.contains("ph_conn_doctor"), "both connectivity tips marked seen");
        expect(!seen1.contains("ph_smart_updates"), "updates not marked seen yet");

        // Next -> personalization (last category)
        expect(s.next(), "next should jump to personalization");
        expect("personalization".equals(s.current().categoryId), "expected personalization");
        expect(!s.hasNextCategory(), "last category has no next category");

        // Skip all finishes cleanly and suppresses future auto-show
        s.skipAll();
        expect(!s.isActive(), "inactive after skipAll");
        String allSeen = s.serializeSeen();
        expect(!PhoneCoachLogic.shouldAutoShow(allSeen, true, false), "no auto-show after skipAll");

        // Per-category replay
        PhoneCoachLogic.Session rep = PhoneCoachLogic.startSession(PhoneCoachLogic.CAT_CONNECTIVITY, allSeen, true);
        expect(rep.isActive() && rep.size() == 2, "connectivity replay has 2 tips");
        expect(!rep.hasNextCategory(), "single-category replay has no next category");
    }
}
"""

with tempfile.TemporaryDirectory() as tmp:
    tdir = Path(tmp)
    # Compile & run Vehicle CoachTourLogic test
    vpkg = tdir / 'veh/com/rdx/fullscreen/usbhelper'
    vpkg.mkdir(parents=True)
    (vpkg / 'CheckCoachTour.java').write_text(veh_test)
    subprocess.run([
        str(jdk / 'javac'), '-encoding', 'UTF-8', '-d', str(tdir / 'vout'),
        str(veh_src / 'CarNews.java'),
        str(veh_src / 'CoachTourLogic.java'),
        str(vpkg / 'CheckCoachTour.java'),
    ], check=True)
    subprocess.run([str(jdk / 'java'), '-cp', str(tdir / 'vout'), 'com.rdx.fullscreen.usbhelper.CheckCoachTour'], check=True)

    # Compile & run Phone PhoneCoachLogic test
    ppkg = tdir / 'ph/com/ysk/hackuracast'
    ppkg.mkdir(parents=True)
    (ppkg / 'CheckPhoneCoach.java').write_text(ph_test)
    subprocess.run([
        str(jdk / 'javac'), '-encoding', 'UTF-8', '-d', str(tdir / 'pout'),
        str(ph_src / 'PhoneCoachLogic.java'),
        str(ppkg / 'CheckPhoneCoach.java'),
    ], check=True)
    subprocess.run([str(jdk / 'java'), '-cp', str(tdir / 'pout'), 'com.ysk.hackuracast.CheckPhoneCoach'], check=True)

# Verify overlay controls & UI hook wiring on both sides
veh_ov = (veh_src / 'CoachTourOverlayView.java').read_text()
assert 'Skip category' in veh_ov and 'Skip all' in veh_ov and 'EVEN_ODD' in veh_ov
ph_ov = (ph_src / 'PhoneCoachOverlay.java').read_text()
assert 'Skip category' in ph_ov and 'Skip all' in ph_ov and 'EVEN_ODD' in ph_ov
car_lv = (veh_src / 'CarLauncherView.java').read_text()
assert 'INTERACTIVE FEATURE TOUR' in car_lv and 'Show me (Tour)' in car_lv and 'tour:controls' in car_lv
main_act = (ph_src / 'MainActivity.java').read_text()
assert 'showTourCategoryPicker' in main_act and 'Show me (Tour)' in main_act and 'Interactive Feature Tour' in main_act

print('onboarding tour checks ok (vehicle + phone: skip category, skip all, replay, safety)')
