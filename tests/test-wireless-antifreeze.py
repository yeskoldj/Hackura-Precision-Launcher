"""Host regression tests for mirror53 Built-in Wireless AA Anti-Freeze Hardening:
- Verifies WAKE_LOCK declaration + WIFI_MODE_FULL_HIGH_PERF WifiLock acquire & clean release
  in WirelessProbeService and AaSessionService.
- Verifies SCAN_KEYS / SCAN_QUIET_VALUES include wifi_scan_always_enabled=0 and round-trip cleanly
  through encodeScanSettings / decodeScanSettings without losing unset/original values.
- Verifies default Wireless AA anti-freeze settings are ON out of the box:
  WIRELESS_QUIET_SCANS in OPTIONS, WIRELESS_CHANNEL_DEFAULT=1 (5 GHz ch 149), STUTTER_DEFAULT=1 (32 frames).
- Verifies IPTOS_LOWDELAY QoS + 256 KB send buffer + post-stall >=2.5s IDR keyframe recovery.
"""
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JDK = ROOT / 'rdx-kit/prereqs/jdk17/bin'
ANDROID_JAR = ROOT / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'
VEH_SRC = ROOT / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'
MANIFEST = ROOT / 'rdx-kit/app-source/usb-helper/AndroidManifest.xml'

JAVA_TEST = r"""
package com.rdx.fullscreen.usbhelper;

public class CheckWirelessAntifreeze {
    static void expect(boolean ok, String msg) {
        if (!ok) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) {
        // 1. Default Wireless AA anti-freeze settings must be ON out of the box
        expect(AppSettings.isOption(AppSettings.WIRELESS_QUIET_SCANS), "WIRELESS_QUIET_SCANS must default ON");
        expect(AppSettings.isOption(AppSettings.WARMUP_MASK), "WARMUP_MASK must default ON");
        expect(AppSettings.isOption(AppSettings.STUCK_PROTECT), "STUCK_PROTECT must default ON");
        expect(AppSettings.WIRELESS_CHANNEL_DEFAULT == 1, "5 GHz default index must be 1 (ch 149)");
        expect(AppSettings.WIRELESS_CHANNELS[AppSettings.WIRELESS_CHANNEL_DEFAULT] == 149, "default channel must be 149");
        expect(AppSettings.STUTTER_DEFAULT == 1, "STUTTER_DEFAULT must be 1 (Low / 32 frames)");
        expect(AppSettings.STUTTER_FRAMES[AppSettings.STUTTER_DEFAULT] == 32, "Low stutter buffer must be 32 frames");

        // 2. Quiet scan keys & target values must include wifi_scan_always_enabled=0 and round-trip cleanly
        expect(WirelessProbeService.SCAN_KEYS.length == 4, "expected 4 scan keys");
        expect(WirelessProbeService.SCAN_QUIET_VALUES.length == 4, "expected 4 scan quiet values");
        boolean foundAlways = false;
        for (int i = 0; i < WirelessProbeService.SCAN_KEYS.length; i++) {
            if ("wifi_scan_always_enabled".equals(WirelessProbeService.SCAN_KEYS[i])) {
                foundAlways = true;
                expect("0".equals(WirelessProbeService.SCAN_QUIET_VALUES[i]), "wifi_scan_always_enabled quiet value must be 0");
            }
        }
        expect(foundAlways, "wifi_scan_always_enabled must be in SCAN_KEYS");

        String[] orig = new String[] { null, "15000", "", "1" };
        String enc = WirelessProbeService.encodeScanSettings(WirelessProbeService.SCAN_KEYS, orig);
        String[][] dec = WirelessProbeService.decodeScanSettings(enc);
        expect(dec.length == 4, "decoded count must match 4, got " + dec.length);
        expect(dec[0][0].equals("wifi_scan_interval_p2p_connected_ms") && dec[0][1].isEmpty(), "null -> empty restore");
        expect(dec[1][0].equals("wifi_supplicant_scan_interval_ms") && dec[1][1].equals("15000"), "15000 preserved");
        expect(dec[3][0].equals("wifi_scan_always_enabled") && dec[3][1].equals("1"), "wifi_scan_always_enabled=1 preserved");

        System.out.println("[OK] Wireless AA anti-freeze defaults & 4-key scan restore logic passed.");
    }
}
"""

with tempfile.TemporaryDirectory() as work:
    f = Path(work) / 'CheckWirelessAntifreeze.java'
    f.write_text(JAVA_TEST, encoding='utf-8')
    # Compile only AppSettings + CheckWirelessAntifreeze? WirelessProbeService has dependencies; compile the usbhelper + shared Java sources cleanly.
    sources = [str(p) for p in (ROOT / 'rdx-kit/app-source/src').rglob('*.java')]
    sources += [str(p) for p in (ROOT / 'rdx-kit/app-source/usb-helper/source').rglob('*.java')]
    # Deduplicate by relative path (usb-helper overrides src)
    by_rel = {}
    for s in (ROOT / 'rdx-kit/app-source/src').rglob('*.java'):
        by_rel[str(s.relative_to(ROOT / 'rdx-kit/app-source/src'))] = str(s)
    for s in (ROOT / 'rdx-kit/app-source/usb-helper/source').rglob('*.java'):
        by_rel[str(s.relative_to(ROOT / 'rdx-kit/app-source/usb-helper/source'))] = str(s)
    cmd = [
        str(JDK / 'javac'), '--release', '7', '-encoding', 'UTF-8', '-nowarn', '-Xlint:-options',
        '-cp', str(ANDROID_JAR), '-d', work, str(f)
    ] + list(by_rel.values())
    subprocess.run(cmd, check=True)
    subprocess.run([str(JDK / 'java'), '-cp', f"{work}:{ANDROID_JAR}",
                    'com.rdx.fullscreen.usbhelper.CheckWirelessAntifreeze'], check=True)

manifest = MANIFEST.read_text(encoding='utf-8')
probe = (VEH_SRC / 'WirelessProbeService.java').read_text(encoding='utf-8')
sess = (VEH_SRC / 'AaSessionService.java').read_text(encoding='utf-8')

assert 'android.permission.WAKE_LOCK' in manifest, 'WAKE_LOCK missing from vehicle AndroidManifest.xml'
assert 'WIFI_MODE_FULL_HIGH_PERF' in probe and 'releaseWifiLock()' in probe, 'WirelessProbeService missing WifiLock HIGH_PERF lifecycle'
assert 'WIFI_MODE_FULL_HIGH_PERF' in sess and 'releaseTcpWifiLock()' in sess, 'AaSessionService missing TCP WifiLock HIGH_PERF lifecycle'
assert 'setTrafficClass(0x10)' in probe and 'setSendBufferSize(256 * 1024)' in probe, 'WirelessProbeService missing QoS/send buffer tuning'
assert 'setTrafficClass(0x10)' in sess and 'setSendBufferSize(256 * 1024)' in sess, 'AaSessionService missing QoS/send buffer tuning'
assert 'freezeMs >= 2500' in sess and 'pictureLost();' in sess, 'AaSessionService missing post-stall IDR keyframe recovery'
print('[OK] Wireless AA anti-freeze source & manifest invariants verified.')
