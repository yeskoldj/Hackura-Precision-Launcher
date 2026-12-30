"""Host regression tests for the Precision Launcher Phone App UX/UI Redesign:
- Contextual Update Hierarchy (Both -> Phone Step 1 Primary; Phone only -> Phone Primary;
  Vehicle only -> Wi-Fi OTA Primary; Up to date -> Compact calm status).
- Progressive Welcome Car selection (Neutral / RDX / TLX isolation so RDX owners never see TLX
  colors and vice versa, plus 100% pack-ID compatibility with all 10 shipped .hkw packs).
- 4-tab navigation & consistent ToggleRow invariants in MainActivity.
"""
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JDK = ROOT / 'rdx-kit/prereqs/jdk17/bin'
ANDROID_JAR = ROOT / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'
PHONE_SRC = ROOT / 'phone-app/src/com/ysk/hackuracast'

JAVA_TEST = r"""
package com.ysk.hackuracast;

import java.util.*;

public class CheckPhoneUiPolicy {
    static void expect(boolean ok, String msg) {
        if (!ok) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) throws Exception {
        // 1. Contextual Update Hierarchy
        // (a) Both updates available -> Phone MUST be primary (Step 1), Vehicle secondary
        PhoneUiPolicy.UpdatePlan both = PhoneUiPolicy.evaluateUpdates("5.6.24", "5.6.25", 49, 52, true);
        expect(both.mode == PhoneUiPolicy.UPDATE_BOTH, "expected UPDATE_BOTH");
        expect(both.phonePrimary && !both.vehiclePrimary, "Phone MUST take priority when both updates exist");
        expect(!both.compact && both.showVehicleOtaBtn, "expanded with guided Step 2");
        expect(both.primaryAction.contains("Step 1") && both.primaryAction.contains("5.6.25"), "Step 1 Phone CTA");

        // (b) Phone only -> Phone primary, no vehicle button
        PhoneUiPolicy.UpdatePlan phOnly = PhoneUiPolicy.evaluateUpdates("5.6.24", "5.6.25", 52, 52, false);
        expect(phOnly.mode == PhoneUiPolicy.UPDATE_PHONE_ONLY, "expected UPDATE_PHONE_ONLY");
        expect(phOnly.phonePrimary && !phOnly.vehiclePrimary && !phOnly.showVehicleOtaBtn && !phOnly.compact, "phone only");

        // (c) Vehicle only -> Wi-Fi OTA primary + power cycle guidance
        PhoneUiPolicy.UpdatePlan vehOnly = PhoneUiPolicy.evaluateUpdates("5.6.25", "", 49, 52, true);
        expect(vehOnly.mode == PhoneUiPolicy.UPDATE_VEHICLE_ONLY, "expected UPDATE_VEHICLE_ONLY");
        expect(!vehOnly.phonePrimary && vehOnly.vehiclePrimary && vehOnly.showVehicleOtaBtn && !vehOnly.compact, "vehicle only");
        expect(vehOnly.secondaryNote.toLowerCase(Locale.US).contains("power-cycle"), "power-cycle guidance present");

        // (d) Both up to date -> compact calm status
        PhoneUiPolicy.UpdatePlan current = PhoneUiPolicy.evaluateUpdates("5.6.25", "", 52, 52, false);
        expect(current.mode == PhoneUiPolicy.UPDATE_UP_TO_DATE, "expected UPDATE_UP_TO_DATE");
        expect(current.compact && !current.phonePrimary && !current.vehiclePrimary && !current.showVehicleOtaBtn, "compact up-to-date");

        // 2. Progressive Welcome Car selection (Model -> ONLY that model's 5 OEM paint swatches)
        expect(PhoneUiPolicy.MODEL_NEUTRAL.equals(PhoneUiPolicy.modelForCarId("")), "empty -> neutral");
        expect(PhoneUiPolicy.MODEL_RDX.equals(PhoneUiPolicy.modelForCarId("rdxs-red")), "rdxs-red -> rdx");
        expect(PhoneUiPolicy.MODEL_TLX.equals(PhoneUiPolicy.modelForCarId("tlxs-blue")), "tlxs-blue -> tlx");
        expect(PhoneUiPolicy.colorsForModel(PhoneUiPolicy.MODEL_NEUTRAL).isEmpty(), "neutral has no paint swatches");

        List<PhoneUiPolicy.PaintOption> rdxCore = PhoneUiPolicy.coreColorsForModel(PhoneUiPolicy.MODEL_RDX);
        List<PhoneUiPolicy.PaintOption> tlxCore = PhoneUiPolicy.coreColorsForModel(PhoneUiPolicy.MODEL_TLX);
        List<PhoneUiPolicy.PaintOption> rdxExt  = PhoneUiPolicy.extendedColorsForModel(PhoneUiPolicy.MODEL_RDX);
        List<PhoneUiPolicy.PaintOption> tlxExt  = PhoneUiPolicy.extendedColorsForModel(PhoneUiPolicy.MODEL_TLX);
        expect(rdxCore.size() == 6 && tlxCore.size() == 6, "6 core offline OEM colors per Acura model (incl. Tiger Eye)");
        expect(rdxExt.size() == 6 && tlxExt.size() == 6, "6 extended on-demand OEM colors per Acura model");
        List<PhoneUiPolicy.PaintOption> rdxColors = PhoneUiPolicy.colorsForModel(PhoneUiPolicy.MODEL_RDX);
        List<PhoneUiPolicy.PaintOption> tlxColors = PhoneUiPolicy.colorsForModel(PhoneUiPolicy.MODEL_TLX);
        expect(rdxColors.size() == 12 && tlxColors.size() == 12, "12 total OEM colors per Acura model");
        for (PhoneUiPolicy.PaintOption p : rdxColors) {
            expect(p.packId.startsWith("rdxs"), "RDX picker must NEVER include TLX packs: " + p.packId);
        }
        for (PhoneUiPolicy.PaintOption p : tlxColors) {
            expect(p.packId.startsWith("tlxs"), "TLX picker must NEVER include RDX packs: " + p.packId);
        }
        for (PhoneUiPolicy.PaintOption p : rdxCore) expect(!p.onDemand, "core paint must be offline: " + p.packId);
        for (PhoneUiPolicy.PaintOption p : rdxExt) expect(p.onDemand, "extended paint must be on-demand: " + p.packId);

        // Round-trip preservation of every shipped & extended OEM pack ID
        String[] allPacks = {"",
            "rdxs", "rdxs-red", "rdxs-blue", "rdxs-white", "rdxs-gray", "rdxs-tiger",
            "rdxs-steel", "rdxs-silver", "rdxs-gunmetal", "rdxs-fathom", "rdxs-bronze", "rdxs-diamond",
            "tlxs", "tlxs-red", "tlxs-blue", "tlxs-white", "tlxs-gray", "tlxs-tiger",
            "tlxs-steel", "tlxs-silver", "tlxs-gunmetal", "tlxs-fathom", "tlxs-bronze", "tlxs-diamond"};
        for (String id : allPacks) {
            String m = PhoneUiPolicy.modelForCarId(id);
            String c = PhoneUiPolicy.colorCodeForCarId(id);
            expect(id.equals(PhoneUiPolicy.carIdFor(m, c)), "pack round-trip failed for " + id);
        }

        // 3. HKW1 video offset & integrity parser against EVERY bundled 3D Blender .hkw clip (6 core colors x 2 cars x 2 styles = 24 clips)
        String welcomeDir = args[0];
        java.io.File[] hkws = new java.io.File(welcomeDir).listFiles((d, name) -> name.endsWith(".hkw"));
        expect(hkws != null && hkws.length == 24, "expected 24 bundled 3D .hkw clips (incl. Tiger Eye), got " + (hkws == null ? 0 : hkws.length));
        for (java.io.File hkw : hkws) {
            byte[] bytes = java.nio.file.Files.readAllBytes(hkw.toPath());
            expect(WelcomeCars.isValidHkwPack(bytes), "isValidHkwPack failed for " + hkw.getName());
            int off = WelcomeCars.videoOffset(bytes);
            expect(off > 32 && off + 12 < bytes.length, "invalid HKW1 offset for " + hkw.getName() + ": " + off);
        }
        expect(!WelcomeCars.isValidHkwPack(new byte[10]), "short buffer rejected");
        expect(!WelcomeCars.isValidHkwPack("BAD10000000000000000000000000000000".getBytes()), "bad magic rejected");

        System.out.println("[OK] PhoneUiPolicy (12 OEM colors/model) + all 24 bundled 3D HKW1 MP4 header checks passed.");
    }
}
"""

with tempfile.TemporaryDirectory() as work:
    f = Path(work) / 'CheckPhoneUiPolicy.java'
    f.write_text(JAVA_TEST, encoding='utf-8')
    subprocess.run([
        str(JDK / 'javac'), '--release', '8', '-encoding', 'UTF-8', '-nowarn', '-Xlint:-options',
        '-cp', str(ANDROID_JAR), '-d', work,
        str(PHONE_SRC / 'WelcomeCars.java'),
        str(PHONE_SRC / 'PhoneUiPolicy.java'),
        str(f),
    ], check=True)
    subprocess.run([str(JDK / 'java'), '-cp', work, 'com.ysk.hackuracast.CheckPhoneUiPolicy',
                    str(ROOT / 'phone-app/assets/welcome')], check=True)

main_src = (PHONE_SRC / 'MainActivity.java').read_text(encoding='utf-8')
preview_src = (PHONE_SRC / 'WelcomeCarPreviewView.java').read_text(encoding='utf-8')
icons_src = (PHONE_SRC / 'PrecisionIcons.java').read_text(encoding='utf-8')
assert 'WelcomeCarPreviewView' in main_src and 'PhoneUiPolicy.evaluateUpdates' in main_src
assert 'TAB_DRIVE' in main_src and 'TAB_COCKPIT' in main_src and 'TAB_APPS' in main_src and 'TAB_SETTINGS' in main_src
assert 'PrecisionIcons.ICON_DRIVE' in main_src and 'PrecisionIcons.ICON_COCKPIT' in main_src
assert 'PrecisionIcons.ICON_APPS' in main_src and 'PrecisionIcons.ICON_SETTINGS' in main_src
assert '"\\u25A6"' not in main_src and '"\\u25B6"' not in main_src, 'Bottom nav must use custom vector icons, not raw Unicode box/play glyphs'
assert 'TextureView' in preview_src and 'MediaPlayer' in preview_src and 'MediaMetadataRetriever' in preview_src
assert 'WelcomeCars.extractVideoToCache' in preview_src and 'setViewportActive' in main_src
assert 'drawDriveGauge' in icons_src and 'drawCockpitCar' in icons_src and 'drawAppsGrid' in icons_src and 'drawSettingsGear' in icons_src
assert 'new PrecisionUi.ToggleRow(this,\n            "Instant release push alerts"' in main_src, \
    'Push alerts must use standard PrecisionUi.ToggleRow for visual consistency'
assert 'Send Local Vehicle APK' not in main_src
print('[OK] MainActivity 4-tab vector icons, real-3D preview & UI consistency invariants verified.')
