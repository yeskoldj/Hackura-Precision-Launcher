#!/usr/bin/env python3
"""
Host regression tests for:
1) OEM Coolwalk split-screen geometry (exact 1920x720 bounds, 14px vertical margin, 24px rounded corners,
   16px-floored encoder width never spilling into AA's 13px black gutter, and zero red divider seam).
2) Notification/prompt Volume HUD suppression (Honda DSP Media <-> Notification/Guidance preset swaps
   never flash the volume HUD, while real physical knob/wheel turns display instantly).
"""
import os
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "rdx-kit" / "app-source" / "usb-helper" / "source" / "com" / "rdx" / "fullscreen" / "usbhelper"


def find_jdk():
    for c in (
        ROOT / "rdx-kit" / "prereqs" / "jdk17",
        Path.home() / "Projects" / "Hackura-Precision-Launcher" / "rdx-kit" / "prereqs" / "jdk17",
        Path(os.environ.get("JAVA_HOME", "")) if os.environ.get("JAVA_HOME") else None,
    ):
        if c and (c / "bin" / "javac").is_file():
            return c
    raise RuntimeError("JDK 17 not found")


HARNESS = r"""
package com.rdx.fullscreen.usbhelper;

public final class OemSplitAndVolumeHarness {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    static void testOemSplitBounds() {
        int[] def = CockpitLogic.AA_CARDS;
        check(def[0] == 115 && def[1] == 1280 && def[2] == 1293 && def[3] == 1906,
            "AA_CARDS must match measured 1920x720 Coolwalk bounds");
        check(CockpitLogic.AA_CARD_MARGIN_Y == 14 && CockpitLogic.AA_CARD_CORNER_RADIUS == 24,
            "Coolwalk margin/radius mismatch");

        int[] big = CockpitLogic.splitCardBounds(def, false);
        check(big[0] == 115 && big[1] == 14 && big[2] == 1165 && big[3] == 692,
            "Primary card rect must match exact 115..1280 x 14..706");
        check(big[4] == 1152 && big[4] <= big[2] && big[4] % 16 == 0,
            "Primary encW must floor to 16px inside card width without spilling into gutter");

        int[] small = CockpitLogic.splitCardBounds(def, true);
        check(small[0] == 1293 && small[1] == 14 && small[2] == 613 && small[3] == 692,
            "Secondary card rect must match exact 1293..1906 x 14..706");
        check(small[4] == 608 && small[4] <= small[2] && small[4] % 16 == 0,
            "Secondary encW must floor to 16px inside card width");

        // Ensure 1024px card avoids legacy 0x81 collision
        int[] special = CockpitLogic.splitCardBounds(new int[]{100, 1124, 1700, 1704}, false);
        check(special[4] == 1008 && CockpitLogic.splitByte(true, special[4]) != 0x81,
            "1024px card must avoid legacy 0x81 splitByte");
        System.out.println("PASS: testOemSplitBounds");
    }

    static void testNotificationVolumeSuppression() {
        VolumeFeedback vf = new VolumeFeedback();
        vf.seed(16);
        check(vf.level() == 16, "Seed must set baseline silently");

        // 1) Notification chime during AA (Media 16 -> Guidance 11 -> Media 16): ZERO HUD popups!
        vf.notePromptTransition(10000L);
        check(!vf.update(11, 10080L), "Prompt start jump 16->11 must NOT show volume HUD");
        check(vf.level() == 11, "Level must still track internally");
        vf.notePromptTransition(11500L);
        check(!vf.update(16, 11560L), "Prompt end restore 11->16 must NOT show volume HUD");
        check(vf.level() == 16, "Level restored to 16");

        // 2) Notification chime when Guidance preset differs by only 1 (12 -> 11 -> 12): ZERO HUD popups!
        vf.seed(12);
        vf.notePromptTransition(20000L);
        check(!vf.update(11, 20050L), "1-step prompt swap 12->11 must NOT show volume HUD");
        vf.notePromptTransition(21200L);
        check(!vf.update(12, 21240L), "1-step prompt restore 11->12 must NOT show volume HUD");

        // 3) Isolated BT/OEM notification teleport without AA focus callback (18 -> 10 -> 18): ZERO HUD popups!
        vf.seed(18);
        check(!vf.update(10, 30000L), "Isolated 8-step preset teleport 18->10 must NOT show volume HUD");
        check(!vf.update(18, 31500L), "Isolated 8-step preset restore 10->18 must NOT show volume HUD");

        // 4) Real physical knob turn (+1 / -1): MUST show immediately!
        check(vf.update(19, 40000L), "Real knob turn 18->19 must show volume HUD immediately");
        check(vf.update(20, 40120L), "Continuous knob turn 19->20 must show volume HUD");
        check(vf.update(23, 40300L), "Fast spin during active knob session must still show volume HUD");

        // 5) Real knob turn during a long 4s navigation prompt (after 750ms edge): MUST show!
        vf.notePromptTransition(50000L);
        check(!vf.update(11, 50040L), "Initial prompt switch 23->11 suppressed");
        check(vf.update(12, 51200L), "Driver turning knob 11->12 mid-prompt MUST show HUD");
        check(vf.update(13, 51350L), "Driver turning knob 12->13 mid-prompt MUST show HUD");

        // 6) Driver actively spinning knob right across a prompt edge (consecutive monotonic steps): MUST show!
        vf.notePromptTransition(60000L);
        vf.update(14, 60100L); // first step during edge absorbed
        check(vf.update(15, 60220L), "Consecutive monotonic step 14->15 confirms active knob turn and shows HUD");

        // 7) First unseeded broadcast after reset never flashes HUD
        vf.reset();
        check(!vf.update(15, 70000L) && vf.level() == 15, "Unseeded first broadcast must initialize quietly");
        check(vf.update(16, 72000L), "Subsequent real step 15->16 must show HUD");
        System.out.println("PASS: testNotificationVolumeSuppression");
    }

    public static void main(String[] args) {
        testOemSplitBounds();
        testNotificationVolumeSuppression();
        System.out.println("ALL_OEM_SPLIT_AND_VOLUME_TESTS_PASS");
    }
}
"""


def check_source_invariants():
    overlay = (SRC / "AaOverlayService.java").read_text(encoding="utf-8")
    # Ensure red/accent splitSeam is completely gone
    assert "mirrorSplitSeam.setBackgroundColor" not in overlay, "Red accent splitSeam color still present!"
    assert "splitSeam.setBackgroundColor(withAlpha(activeTheme().accent" not in overlay, "Red accent splitSeam still painted!"
    assert "setClipToOutline(on)" in overlay, "Rounded Coolwalk card outline clipping missing!"
    assert "CockpitLogic.splitCardBounds(" in overlay, "AaOverlayService must use CockpitLogic.splitCardBounds()"
    assert "noteAudioPromptTransition()" in overlay, "Missing noteAudioPromptTransition() hook in AaOverlayService"
    sess = (SRC / "AaSessionService.java").read_text(encoding="utf-8")
    assert "AaOverlayService.noteAudioPromptTransition()" in sess, "Missing noteAudioPromptTransition() call in AaSessionService"
    print("PASS: source invariants (zero red split seam, Coolwalk rounded card, prompt volume hook)")


def main():
    check_source_invariants()
    jdk = find_jdk()
    with tempfile.TemporaryDirectory(prefix="hackura-split-vol-test-") as td:
        tdp = Path(td)
        h = tdp / "OemSplitAndVolumeHarness.java"
        h.write_text(HARNESS, encoding="utf-8")
        cls = tdp / "classes"
        cls.mkdir()
        subprocess.run(
            [str(jdk / "bin" / "javac"), "-encoding", "UTF-8", "--release", "8", "-d", str(cls),
             str(SRC / "CockpitLogic.java"), str(SRC / "VolumeFeedback.java"), str(h)],
            check=True,
        )
        res = subprocess.run(
            [str(jdk / "bin" / "java"), "-cp", str(cls), "com.rdx.fullscreen.usbhelper.OemSplitAndVolumeHarness"],
            check=True, capture_output=True, text=True,
        )
        print(res.stdout.strip())
        assert "ALL_OEM_SPLIT_AND_VOLUME_TESTS_PASS" in res.stdout


if __name__ == "__main__":
    main()
