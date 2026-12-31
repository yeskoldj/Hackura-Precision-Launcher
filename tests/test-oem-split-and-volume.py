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

        // 8) Seen in the owner's car (2026-12-31): 5 -> 7 at 177 ms, back to 5 at 951 ms after the prompt drained
        vf.seed(5);
        vf.notePromptTransition(80000L);
        check(!vf.update(7, 80177L), "Prompt preset 5->7 must stay quiet");
        vf.notePromptTransition(81841L);
        check(!vf.update(5, 82792L), "Late restore 7->5 must stay quiet");
        check(vf.update(6, 90000L), "The knob still shows the popup afterwards");
        vf.seed(12);
        vf.notePromptTransition(100000L);
        check(!vf.update(11, 100100L), "One step preset in");
        vf.notePromptTransition(102000L);
        check(!vf.update(12, 103000L), "One step preset back, late");
        check(vf.update(13, 103900L), "Knob right after the restore shows");

        // 9) A repeated playback report is not sent to the car again
        check(CockpitLogic.samePlayback(1, 60, 1000L, 1, 61, true), "One second later is a repeat");
        check(!CockpitLogic.samePlayback(1, 60, 1000L, 2, 61, false), "Pause is sent");
        check(!CockpitLogic.samePlayback(1, 60, 1000L, 1, 90, true), "A seek is sent");
        check(!CockpitLogic.samePlayback(1, 60, 5000L, 1, 65, true), "Refreshed every five seconds");
        check(CockpitLogic.samePlayback(2, 60, 3000L, 2, 60, false), "Paused stays paused");

        // 10) A parked car with a still map is not a frozen screen while the phone answers
        check(!InputEvents.isStuckScreen(20000L, 11000L, 19500L, false, false), "Still map, phone alive: stay");
        check(InputEvents.isStuckScreen(20000L, 11000L, 15000L, false, false), "No video and no answer: stuck");
        check(!InputEvents.isStuckScreen(20000L, 11000L, 15000L, true, false), "Hidden is never stuck");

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
    cb = (ROOT / "phone-app" / "src" / "com" / "ysk" / "hackuracast" / "CarBrowserPresentation.java").read_text(encoding="utf-8")
    assert "PhoneUiPolicy.resolveCarMediaArtworkUrl(" in cb, "CarBrowserPresentation must use PhoneUiPolicy.resolveCarMediaArtworkUrl()"
    print("PASS: source invariants (zero red split seam, Coolwalk rounded card, prompt volume hook, fresh YouTube artwork)")


PHONE_ART_HARNESS = r"""
package com.ysk.hackuracast;

public final class CarMediaArtHarness {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) {
        // 1) Extract 11-char videoId from standard YouTube, mobile YouTube, Shorts, youtu.be (NOT YT Music)
        check("dQw4w9WgXcQ".equals(PhoneUiPolicy.extractYoutubeVideoId("https://m.youtube.com/watch?v=dQw4w9WgXcQ&list=RD1")), "watch?v");
        check("abcDEF_12-3".equals(PhoneUiPolicy.extractYoutubeVideoId("https://www.youtube.com/shorts/abcDEF_12-3?feature=share")), "shorts");
        check("9bZkp7q19f0".equals(PhoneUiPolicy.extractYoutubeVideoId("https://youtu.be/9bZkp7q19f0?t=12")), "youtu.be");
        check("".equals(PhoneUiPolicy.extractYoutubeVideoId("https://music.youtube.com/watch?v=dQw4w9WgXcQ")), "YT Music must not force ytimg");

        // 2) Exact Eminem -> Song 2 YouTube SPA bug: og:image AND lagging msArt still point to Video 1 (Eminem),
        //    while location.href moved to Video 2! Must IMMEDIATELY resolve Video 2's fresh thumbnail!
        String eminemOg = "https://i.ytimg.com/vi/EMINEM12345/maxresdefault.jpg";
        String eminemMs = "https://i.ytimg.com/vi/EMINEM12345/hqdefault.jpg";
        String v2Url = "https://m.youtube.com/watch?v=NEWSONG6789";
        String resolvedV2 = PhoneUiPolicy.resolveCarMediaArtworkUrl(
            v2Url, eminemMs, "", eminemOg, "New Track", "Lose Yourself - Eminem", eminemMs);
        check("https://i.ytimg.com/vi/NEWSONG6789/hqdefault.jpg".equals(resolvedV2),
            "YouTube SPA Video 2 MUST NOT stick to Eminem art! Got: " + resolvedV2);

        // 3) When YouTube msArt ALREADY matches Video 2's ID, prefer it directly
        String freshMs = "https://i.ytimg.com/vi/NEWSONG6789/sddefault.jpg";
        check(freshMs.equals(PhoneUiPolicy.resolveCarMediaArtworkUrl(
            v2Url, freshMs, "", eminemOg, "New Track", "Lose Yourself - Eminem", eminemMs)),
            "Matching videoId msArt should be preserved");

        // 4) YT Music: never fall back to static og:image; suppress lagging identical msArt on track change
        check("".equals(PhoneUiPolicy.resolveCarMediaArtworkUrl(
            "https://music.youtube.com/watch?v=NEWSONG6789", "", "", eminemOg, "Song B", "Song A", eminemOg)),
            "YT Music must never use static og:image");
        check("".equals(PhoneUiPolicy.resolveCarMediaArtworkUrl(
            "https://music.youtube.com/watch?v=NEWSONG6789", "https://lh3.googleusercontent.com/old", "", "",
            "Song B", "Song A", "https://lh3.googleusercontent.com/old")),
            "YT Music must suppress lagging identical msArt on title change");
        check("https://lh3.googleusercontent.com/new".equals(PhoneUiPolicy.resolveCarMediaArtworkUrl(
            "https://music.youtube.com/watch?v=NEWSONG6789", "https://lh3.googleusercontent.com/new", "", "",
            "Song B", "Song A", "https://lh3.googleusercontent.com/old")),
            "YT Music fresh cover must be accepted");

        // 5) Generic SPA (e.g. Spotify/Plex): reject identical static og:image when song title changes
        check("".equals(PhoneUiPolicy.resolveCarMediaArtworkUrl(
            "https://open.spotify.com/track/2", "", "", "https://i.scdn.co/static-og",
            "Track 2", "Track 1", "https://i.scdn.co/static-og")),
            "Generic SPA must not reuse identical og:image across track change");

        System.out.println("PASS: CarMediaArtHarness (YouTube SPA, YT Music & generic SPA artwork freshness)");
    }
}
"""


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
             str(SRC / "CockpitLogic.java"), str(SRC / "VolumeFeedback.java"), str(SRC / "InputEvents.java"), str(h)],
            check=True,
        )
        res = subprocess.run(
            [str(jdk / "bin" / "java"), "-cp", str(cls), "com.rdx.fullscreen.usbhelper.OemSplitAndVolumeHarness"],
            check=True, capture_output=True, text=True,
        )
        print(res.stdout.strip())
        assert "ALL_OEM_SPLIT_AND_VOLUME_TESTS_PASS" in res.stdout

        # Also test phone-side Car Browser YouTube/SPA artwork resolver
        wc_stub = tdp / "WelcomeCars.java"
        wc_stub.write_text('package com.ysk.hackuracast;\nfinal class WelcomeCars { static final String NEUTRAL_ID = "neutral"; }\n', encoding="utf-8")
        h2 = tdp / "CarMediaArtHarness.java"
        h2.write_text(PHONE_ART_HARNESS, encoding="utf-8")
        cls2 = tdp / "classes2"
        cls2.mkdir()
        subprocess.run(
            [str(jdk / "bin" / "javac"), "-encoding", "UTF-8", "--release", "8", "-d", str(cls2),
             str(wc_stub), str(ROOT / "phone-app" / "src" / "com" / "ysk" / "hackuracast" / "PhoneUiPolicy.java"), str(h2)],
            check=True,
        )
        res2 = subprocess.run(
            [str(jdk / "bin" / "java"), "-cp", str(cls2), "com.ysk.hackuracast.CarMediaArtHarness"],
            check=True, capture_output=True, text=True,
        )
        print(res2.stdout.strip())
        assert "PASS: CarMediaArtHarness" in res2.stdout


if __name__ == "__main__":
    main()
