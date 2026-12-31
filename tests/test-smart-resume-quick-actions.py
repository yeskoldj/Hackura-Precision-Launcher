"""Host regression tests for Smart Resume, Quick Actions, and Cockpit Layout Presets."""
import subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
sdk_jar = root / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'
veh_src = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'

java_test = """
package com.rdx.fullscreen.usbhelper;
import java.util.*;
public class CheckSmartQuickPresets {
    static void ok(boolean b, String msg) { if (!b) throw new AssertionError(msg); }
    public static void main(String[] args) {
        // 1) Cockpit Layout Presets (Minimal / Standard / Full / Custom)
        List<String> apps = Arrays.asList("yt", "ytm", "netflix", "spotify", "plex", "disney", "browser", "twitch");
        Set<String> hMin = CockpitLogic.hiddenForPreset(CockpitLogic.PRESET_MINIMAL, apps);
        ok(hMin.size() == 4 && hMin.contains("plex") && !hMin.contains("spotify"), "Minimal keeps top 4 apps");
        Set<String> hStd = CockpitLogic.hiddenForPreset(CockpitLogic.PRESET_STANDARD, apps);
        ok(hStd.size() == 2 && hStd.contains("browser") && !hStd.contains("disney"), "Standard keeps top 6 apps");
        Set<String> hFull = CockpitLogic.hiddenForPreset(CockpitLogic.PRESET_FULL, apps);
        ok(hFull.isEmpty(), "Full keeps all apps");

        ok(CockpitLogic.detectPreset(CockpitLogic.LAYOUT_ADAPTIVE, 3, hMin, apps) == CockpitLogic.PRESET_MINIMAL, "detect Minimal");
        ok(CockpitLogic.detectPreset(CockpitLogic.LAYOUT_ADAPTIVE, 0, hStd, apps) == CockpitLogic.PRESET_STANDARD, "detect Standard");
        ok(CockpitLogic.detectPreset(CockpitLogic.LAYOUT_FIXED, 0, hFull, apps) == CockpitLogic.PRESET_FULL, "detect Full");
        Set<String> hCustom = new LinkedHashSet<String>(Arrays.asList("yt"));
        ok(CockpitLogic.detectPreset(CockpitLogic.LAYOUT_ADAPTIVE, 0, hCustom, apps) == CockpitLogic.PRESET_CUSTOM, "detect Custom");
        ok(CockpitLogic.nextBuiltInPreset(CockpitLogic.PRESET_MINIMAL) == CockpitLogic.PRESET_STANDARD, "cycle Minimal->Standard");
        ok(CockpitLogic.nextBuiltInPreset(CockpitLogic.PRESET_STANDARD) == CockpitLogic.PRESET_FULL, "cycle Standard->Full");
        ok(CockpitLogic.nextBuiltInPreset(CockpitLogic.PRESET_FULL) == CockpitLogic.PRESET_MINIMAL, "cycle Full->Minimal");
        ok(CockpitLogic.nextBuiltInPreset(CockpitLogic.PRESET_CUSTOM) == CockpitLogic.PRESET_MINIMAL, "cycle Custom->Minimal");

        // 2) Smart Resume policy & serialization
        long now = 1_700_000_000_000L;
        SmartResumeLogic.Snapshot splitSnap = new SmartResumeLogic.Snapshot(
            SmartResumeLogic.MODE_SPLIT, "yt", "YouTube", "https://m.youtube.com", now - 60_000L);
        String json = SmartResumeLogic.serialize(splitSnap);
        SmartResumeLogic.Snapshot parsed = SmartResumeLogic.parse(json);
        ok(parsed != null && parsed.mode == SmartResumeLogic.MODE_SPLIT && "https://m.youtube.com".equals(parsed.appUrl), "roundtrip split");

        // Disabled -> NONE
        ok(SmartResumeLogic.resolve(false, parsed, now, true, true, false, "", true).action == SmartResumeLogic.MODE_NONE, "disabled must noop");
        // Stale (>12h) -> NONE
        ok(SmartResumeLogic.resolve(true, parsed, now + SmartResumeLogic.MAX_AGE_MS + 1000L, true, true, false, "", true).action == SmartResumeLogic.MODE_NONE, "stale must noop");
        // Split with phone + AA -> restore split
        SmartResumeLogic.Decision dSplit = SmartResumeLogic.resolve(true, parsed, now, true, true, false, "", true);
        ok(dSplit.action == SmartResumeLogic.MODE_SPLIT && "https://m.youtube.com".equals(dSplit.appUrl), "restore split");
        // Already in same split -> idempotent NONE (no reload!)
        ok(SmartResumeLogic.resolve(true, parsed, now, true, true, true, "https://m.youtube.com", false).action == SmartResumeLogic.MODE_NONE, "already split must not reload");
        // Split without AA but with phone -> fallback to full-screen app
        ok(SmartResumeLogic.resolve(true, parsed, now, true, false, false, "", true).action == SmartResumeLogic.MODE_APP, "split without AA -> app");
        // Split without phone -> fallback to AA if available, else Launcher
        ok(SmartResumeLogic.resolve(true, parsed, now, false, true, false, "", true).action == SmartResumeLogic.MODE_AA, "split no phone -> AA");
        ok(SmartResumeLogic.resolve(true, parsed, now, false, false, false, "", true).action == SmartResumeLogic.MODE_LAUNCHER, "split no phone no AA -> launcher");

        // App already active -> no reload
        SmartResumeLogic.Snapshot appSnap = new SmartResumeLogic.Snapshot(
            SmartResumeLogic.MODE_APP, "plex", "Plex", "https://app.plex.tv", now - 5_000L);
        ok(SmartResumeLogic.resolve(true, appSnap, now, true, true, false, "https://app.plex.tv", false).action == SmartResumeLogic.MODE_NONE, "same app must not reload");
        ok(SmartResumeLogic.resolve(true, appSnap, now, true, true, false, "", true).action == SmartResumeLogic.MODE_APP, "restore app");

        // 3) Quick Actions customization & brightness stepping
        ok(QuickActionsLogic.visibleActions("").size() == 8, "all 8 quick actions visible by default");
        String h1 = QuickActionsLogic.toggleHidden("", QuickActionsLogic.ACT_UPDATES);
        ok(QuickActionsLogic.visibleActions(h1).size() == 7, "hiding 1 leaves 7");
        // Never allow hiding the final remaining action
        String hid = "";
        for (QuickActionsLogic.ActionSpec a : QuickActionsLogic.ALL_ACTIONS) hid = QuickActionsLogic.toggleHidden(hid, a.id);
        ok(QuickActionsLogic.visibleActions(hid).size() == 1, "must always keep at least 1 action visible");
        ok(QuickActionsLogic.nextDimLevel(2) == 1 && QuickActionsLogic.nextDimLevel(1) == 0 && QuickActionsLogic.nextDimLevel(0) == 2, "brightness cycle 2->1->0->2");
        ok("100% Bright".equals(QuickActionsLogic.dimLabel(2)) && "80% Dim".equals(QuickActionsLogic.dimLabel(1)) && "60% Night".equals(QuickActionsLogic.dimLabel(0)), "dim labels");

        System.out.println("PASS: Smart Resume, Quick Actions & Cockpit Layout Presets (all invariants verified)");
    }
}
"""

with tempfile.TemporaryDirectory() as tmp:
    tdir = Path(tmp)
    pkg = tdir / 'com/rdx/fullscreen/usbhelper'
    pkg.mkdir(parents=True)
    (pkg / 'CheckSmartQuickPresets.java').write_text(java_test)
    cmd = [
        str(jdk / 'javac'), '-encoding', 'UTF-8', '-d', str(tdir / 'out'),
        str(veh_src / 'CockpitLogic.java'),
        str(veh_src / 'SmartResumeLogic.java'),
        str(veh_src / 'QuickActionsLogic.java'),
        str(pkg / 'CheckSmartQuickPresets.java'),
    ]
    subprocess.run(cmd, check=True)
    subprocess.run([str(jdk / 'java'), '-cp', str(tdir / 'out'), 'com.rdx.fullscreen.usbhelper.CheckSmartQuickPresets'], check=True)

# Verify UI wiring & SharedPreferences type-safety invariants
lv = (veh_src / 'CarLauncherView.java').read_text()
assert 'LAYOUT PRESET' in lv and '"SMART RESUME"' in lv and '"QUICK ACTIONS BUTTONS"' in lv and 'openQuickActions()' in lv
assert '.putStringSet(key("hidden"),' in lv, 'applyLayoutPreset MUST store hidden as StringSet, never String!'
assert '.putString(key("hidden"),' not in lv, 'Forbidden putString(key("hidden")) causes fatal ClassCastException!'
assert 'catch (ClassCastException corrupted)' in lv and 'REPAIRED_PREF_SET' in lv, 'ids() must self-heal mirror38 corrupted hidden pref!'
aa = (veh_src / 'AaOverlayService.java').read_text()
assert 'maybeApplySmartResume()' in aa and 'onOpenQuickSwitcher()' in aa
assert 'LAUNCHER_INIT_FAILED' in aa, 'createOverlay must isolate launcher init from AA & MirrorReceiver OTA!'
assert 'mirrorTouch.press(' in aa and 'tryStartUsbAaFromLauncher()' in aa, 'Car Browser steady-cursor click stabilization & standalone AA USB launch required!'
cb = (root / 'phone-app/src/com/ysk/hackuracast/CarBrowserPresentation.java').read_text()
assert 'TOUCH_CLICK_SLOP_PX' in cb and 'touchMovedPastSlop' in cb, 'Phone WebView click-slop guard required for crisp YouTube Play taps!'
hs = (veh_src / 'HackuraSettingsView.java').read_text()
assert 'deviceSetupNote' in hs, 'Set as Main must surface visible feedback when USB device is not live!'
assert 'setting("cluster_mid", 1)' in lv, 'OEM Digital Speed MID should be enabled by default!'
qa = (veh_src / 'QuickActionsOverlayView.java').read_text()
assert 'Quick Actions' in qa and 'Customize' in qa
print('PASS: Quick Actions, Smart Resume, Layout Presets, YouTube touch stabilization & setup invariants verified')
