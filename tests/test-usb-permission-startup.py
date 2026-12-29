"""Host regression tests for the startup USB permission/confirm dialog fix (Jeff & Jono report):
- Matches com.android.systemui.usb.UsbConfirmActivity ("Open Hackura when this USB device is connected?"),
  UsbPermissionActivity, UsbResolverActivity, and SystemUI Dialog (never PackageInstaller / other pkgs).
- Enforces two-phase checkbox verification (tick CheckBox -> wait & verify isChecked()==true -> click OK)
  so Android 5.1.1 reliably persists usb_device_manager.xml defaults.
- Yields Hackura overlay & defers Welcome Animation when USB dialog is visible; resumes automatically on close.
- Never blanket-accepts when setupMode is active (no configured main device).
- Restarts PersistentBootService after ACTION_MY_PACKAGE_REPLACED (OTA updates).
- Prevents UsbHelperService from spawning a duplicate requestPermission while UsbConfirmActivity is active.
"""
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JDK = ROOT / 'rdx-kit/prereqs/jdk17/bin'
ANDROID_JAR = ROOT / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'
SRC = ROOT / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'

JAVA_TEST = r"""
package com.rdx.fullscreen.usbhelper;

public class CheckUsbPermissionStartup {
    static void expect(boolean ok, String msg) {
        if (!ok) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) {
        // 1. Class matcher catches UsbConfirmActivity, UsbPermissionActivity, UsbResolverActivity & SystemUI Dialog
        expect(CockpitLogic.isSystemUiUsbDialogClass("com.android.systemui", "com.android.systemui.usb.UsbConfirmActivity"),
            "must match UsbConfirmActivity");
        expect(CockpitLogic.isSystemUiUsbDialogClass("com.android.systemui", "com.android.systemui.usb.UsbPermissionActivity"),
            "must match UsbPermissionActivity");
        expect(CockpitLogic.isSystemUiUsbDialogClass("com.android.systemui", "com.android.systemui.usb.UsbResolverActivity"),
            "must match UsbResolverActivity");
        expect(CockpitLogic.isSystemUiUsbDialogClass("com.android.systemui", "android.app.Dialog"),
            "must match SystemUI AlertActivity Dialog");
        // Never matches PackageInstaller or Honda dialogs
        expect(!CockpitLogic.isSystemUiUsbDialogClass("com.android.packageinstaller", "android.app.Dialog"),
            "must NEVER match PackageInstaller");
        expect(!CockpitLogic.isSystemUiUsbDialogClass("com.honda.maliciousdetector", "android.app.Dialog"),
            "must NEVER match non-SystemUI dialogs");

        // 2. Two-phase checkbox commit policy
        // Not naming Hackura or no USB text -> IGNORE
        expect(CockpitLogic.nextUsbDialogAction(false, true, true, true, true, false, 0) == CockpitLogic.USB_ACT_IGNORE,
            "dialog not naming Hackura ignored");
        expect(CockpitLogic.nextUsbDialogAction(true, false, true, true, true, false, 0) == CockpitLogic.USB_ACT_IGNORE,
            "dialog without USB text ignored");

        // Setup mode / auto-accept disabled -> YIELD for manual confirmation (never blanket-click)
        expect(CockpitLogic.nextUsbDialogAction(true, true, false, true, true, false, 0) == CockpitLogic.USB_ACT_YIELD_MANUAL,
            "must yield for manual confirm when autoAccept not allowed");

        // Phase 1: Remember Phone ON + unchecked checkbox -> TICK first, DO NOT click OK yet!
        expect(CockpitLogic.nextUsbDialogAction(true, true, true, true, true, false, 0) == CockpitLogic.USB_ACT_TICK_CHECKBOX,
            "phase 1 must tick checkbox before OK");
        expect(CockpitLogic.nextUsbDialogAction(true, true, true, true, true, false, 2) == CockpitLogic.USB_ACT_TICK_CHECKBOX,
            "phase 1 retries up to USB_MAX_CHECKBOX_TRIES");

        // If checkbox still refuses to check after max retries -> yield cleanly for manual confirmation
        expect(CockpitLogic.nextUsbDialogAction(true, true, true, true, true, false, CockpitLogic.USB_MAX_CHECKBOX_TRIES)
            == CockpitLogic.USB_ACT_YIELD_MANUAL, "exhausted checkbox retries must yield manually");

        // Phase 2: Checkbox confirmed checked -> NOW click OK!
        expect(CockpitLogic.nextUsbDialogAction(true, true, true, true, true, true, 1) == CockpitLogic.USB_ACT_CLICK_OK,
            "phase 2 clicks OK once checkbox is verified checked");

        // No checkbox or Remember Phone OFF -> click OK directly
        expect(CockpitLogic.nextUsbDialogAction(true, true, true, false, true, false, 0) == CockpitLogic.USB_ACT_CLICK_OK,
            "rememberPhone=false clicks OK directly");
        expect(CockpitLogic.nextUsbDialogAction(true, true, true, true, false, false, 0) == CockpitLogic.USB_ACT_CLICK_OK,
            "dialog without checkbox clicks OK directly");

        // 3. OemYieldState cleanly yields to com.android.systemui.usb, ignores transient SystemUI events, and restores on close
        CockpitLogic.OemYieldState yield = new CockpitLogic.OemYieldState();
        expect(yield.beginYield("com.android.systemui.usb", true, false, 1000L), "yield starts for USB dialog");
        expect(!yield.shouldRestoreOnWindow("com.android.systemui", "com.android.systemui.usb.UsbConfirmActivity", false),
            "must stay yielded while SystemUI USB dialog is open");
        expect(yield.shouldRestoreWhenAbsent(false, false), "must auto-restore once USB dialog clears");
        expect(!yield.isYielded(), "yield cleared after restore");

        System.out.println("[OK] USB permission startup state machine & yield/restore policy passed.");
    }
}
"""

with tempfile.TemporaryDirectory() as work:
    f = Path(work) / 'CheckUsbPermissionStartup.java'
    f.write_text(JAVA_TEST, encoding='utf-8')
    subprocess.run([
        str(JDK / 'javac'), '-encoding', 'UTF-8', '-source', '7', '-target', '7', '-nowarn', '-Xlint:-options',
        '-bootclasspath', str(ANDROID_JAR), '-d', work,
        str(SRC / 'CockpitLogic.java'), str(f),
    ], check=True)
    subprocess.run([str(JDK / 'java'), '-cp', work, 'com.rdx.fullscreen.usbhelper.CheckUsbPermissionStartup'], check=True)

# Verify source invariants across PermissionClickService, BootBlockerReceiver, PersistentBootService, UsbHelperService
p_src = (SRC / 'PermissionClickService.java').read_text(encoding='utf-8')
assert 'CockpitLogic.isSystemUiUsbDialogClass(pkg, cls)' in p_src
assert 'startupUsbScan' in p_src and 'postDelayed(startupUsbScan, 250L)' in p_src
assert 'armUsbDialogYield()' in p_src and 'usbYieldWatch' in p_src
assert 'USB_DIALOG_PHASE1_TICK' in p_src and 'inspectCheckbox' in p_src
assert '!UsbHelperService.setupMode(this)' in p_src

b_src = (SRC / 'BootBlockerReceiver.java').read_text(encoding='utf-8')
assert 'PersistentBootService.startOnce(context, "package-replaced")' in b_src

pb_src = (SRC / 'PersistentBootService.java').read_text(encoding='utf-8')
assert 'startHelperWhenA11yReady' in pb_src and 'PermissionClickService.usbDialogActive' in pb_src

uh_src = (SRC / 'UsbHelperService.java').read_text(encoding='utf-8')
assert 'if (PermissionClickService.usbDialogActive)' in uh_src

print('[OK] USB permission startup source invariants verified (UsbConfirmActivity, startup scan, 2-phase checkbox, yield/restore, OTA re-bind).')
