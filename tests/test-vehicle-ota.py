"""Host unit tests for VehicleOtaManager integrity/auth/v1-sig/version validation & PermissionClickService PackageInstaller guard."""
import subprocess, tempfile, zipfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
android_jar = root / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'
src_dir = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'

# Static security invariant check: PermissionClickService must explicitly ignore PackageInstaller.
pcs_src = (src_dir / 'PermissionClickService.java').read_text(encoding='utf-8')
assert 'PACKAGE_INSTALLER_PKG.equals(pkg)) return;' in pcs_src, \
    'PermissionClickService MUST hard-block com.android.packageinstaller automation!'
assert 'INSTALL_NON_MARKET_APPS' not in pcs_src, \
    'PermissionClickService must never touch INSTALL_NON_MARKET_APPS'

ota_src = (src_dir / 'VehicleOtaManager.java').read_text(encoding='utf-8')
assert 'Settings.Secure.putInt' not in ota_src and 'Settings.Global.putInt' not in ota_src, \
    'VehicleOtaManager must NEVER modify Android security settings!'

test_java = r"""
package com.rdx.fullscreen.usbhelper;

import java.io.File;

public class TestVehicleOta {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) throws Exception {
        File v1Apk = new File(args[0]);
        File v2OnlyApk = new File(args[1]);

        // 1. Android 5.1 JAR v1 signature detection on ZIP archives
        check(VehicleOtaManager.hasV1JarSignature(v1Apk), "v1-signed ZIP must pass hasV1JarSignature");
        check(!VehicleOtaManager.hasV1JarSignature(v2OnlyApk), "v2-only / unsigned ZIP must FAIL hasV1JarSignature");

        String realSha = VehicleOtaManager.sha256File(v1Apk);
        check(realSha.length() == 64, "SHA-256 hex length must be 64: " + realSha);

        String pkg = "com.rdx.fullscreen.usbhelper";
        String certA = "cda3512bd92952c14f85d6af6d01e93d5cbada74277a497c8e3f5d1836acf655";
        String certB = "8a5b3fffb95572787344112c4a829de890a65e1a4caad6b69381a0425b4f5fe6";

        // 2. Happy path: monotonic upgrade 32 -> 33 with matching SHA-256, v1 sig, matching cert, minSdk 21 <= API 22
        VehicleOtaManager.ValidationResult ok = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 1200000L, realSha, realSha.toUpperCase(), true,
            pkg, certA, 33, "0.9-T400-mirror33", 21, false);
        check(ok.ok && "OK".equals(ok.code), "Valid upgrade must pass: " + ok.code + " " + ok.detail);

        // 3. Integrity failure: corrupted SHA-256
        VehicleOtaManager.ValidationResult badSha = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 1200000L, realSha, "0000000000000000000000000000000000000000000000000000000000000000", true,
            pkg, certA, 33, "0.9-T400-mirror33", 21, false);
        check(!badSha.ok && "ERR_SHA256_MISMATCH".equals(badSha.code), "SHA mismatch must fail: " + badSha.code);

        // 4. Android 5.1 v1 signature missing
        VehicleOtaManager.ValidationResult noV1 = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 1200000L, realSha, realSha, false,
            pkg, certA, 33, "0.9-T400-mirror33", 21, false);
        check(!noV1.ok && "ERR_MISSING_V1_SIG".equals(noV1.code), "Missing v1 sig must fail: " + noV1.code);

        // 5. Wrong package name
        VehicleOtaManager.ValidationResult badPkg = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 1200000L, realSha, realSha, true,
            "com.evil.spoof", certA, 33, "1.0", 21, false);
        check(!badPkg.ok && "ERR_PACKAGE_MISMATCH".equals(badPkg.code), "Package mismatch must fail: " + badPkg.code);

        // 6. Wrong signing certificate (owner-key mismatch -> would fail in-place update!)
        VehicleOtaManager.ValidationResult badCert = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 1200000L, realSha, realSha, true,
            pkg, certB, 33, "0.9-T400-mirror33", 21, false);
        check(!badCert.ok && "ERR_SIGNER_MISMATCH".equals(badCert.code), "Cert mismatch must fail: " + badCert.code);

        // 7. Downgrade blocked & same version blocked unless explicitly allowed for controlled lab test
        VehicleOtaManager.ValidationResult downgrade = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 1200000L, realSha, realSha, true,
            pkg, certA, 31, "0.9-T400-mirror31", 21, true);
        check(!downgrade.ok && "ERR_DOWNGRADE".equals(downgrade.code), "Downgrade must fail even when allowSame=true");

        VehicleOtaManager.ValidationResult sameStrict = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 1200000L, realSha, realSha, true,
            pkg, certA, 32, "0.9-T400-mirror32", 21, false);
        check(!sameStrict.ok && "ERR_DOWNGRADE".equals(sameStrict.code), "Same version must fail in strict mode");

        VehicleOtaManager.ValidationResult sameLab = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 1200000L, realSha, realSha, true,
            pkg, certA, 32, "0.9-T400-mirror32", 21, true);
        check(sameLab.ok && "OK".equals(sameLab.code), "Same version passes when lab allowSame=true");

        // 8. minSdk > API 22 (Android 5.1) rejected
        VehicleOtaManager.ValidationResult badSdk = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 1200000L, realSha, realSha, true,
            pkg, certA, 33, "0.9-T400-mirror33", 23, false);
        check(!badSdk.ok && "ERR_MIN_SDK_INCOMPATIBLE".equals(badSdk.code), "minSdk 23 > API 22 must fail");

        // 9. Oversized / empty file rejected
        VehicleOtaManager.ValidationResult tooBig = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, VehicleOtaManager.MAX_APK_BYTES + 1L, realSha, realSha, true,
            pkg, certA, 33, "0.9-T400-mirror33", 21, false);
        check(!tooBig.ok && "ERR_FILE_TOO_LARGE".equals(tooBig.code), "Oversized APK must fail");

        VehicleOtaManager.ValidationResult empty = VehicleOtaManager.evaluateMetadata(
            pkg, certA, 32, 22, 0L, "", "", true,
            pkg, certA, 33, "0.9-T400-mirror33", 21, false);
        check(!empty.ok && "ERR_FILE_EMPTY".equals(empty.code), "Empty APK must fail");

        // 10. Modular OemAssetLoader pack/unpack round-trip & malformed rejection
        String[] sampleCreds = new String[] {
            "-----BEGIN CERTIFICATE-----\nROOT\n-----END CERTIFICATE-----\n",
            "-----BEGIN CERTIFICATE-----\nCLIENT\n-----END CERTIFICATE-----\n",
            "-----BEGIN PRIVATE KEY-----\nKEY\n-----END PRIVATE KEY-----\n"
        };
        byte[] packed = OemAssetLoader.packCreds(sampleCreds);
        String[] unpacked = OemAssetLoader.readPackedCreds(new java.io.ByteArrayInputStream(packed));
        check(unpacked.length == 3
            && sampleCreds[0].equals(unpacked[0])
            && sampleCreds[1].equals(unpacked[1])
            && sampleCreds[2].equals(unpacked[2]), "OemAssetLoader pack/unpack round-trip must be exact");
        boolean rejectedBad = false;
        try {
            OemAssetLoader.readPackedCreds(new java.io.ByteArrayInputStream(new byte[] { 0, 0, 0, 0 }));
        } catch (java.io.IOException expected) {
            rejectedBad = true;
        }
        check(rejectedBad, "OemAssetLoader must reject zero-length credential field");

        System.out.println("PASS: VehicleOtaManager + OemAssetLoader round-trip, v1 JAR sig, cert match, version/minSdk guards & PackageInstaller block");
    }
}
"""

phone_test_java = r"""
package com.ysk.hackuracast;

import java.io.File;

public class TestPhoneOtaSender {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) throws Exception {
        File v1Apk = new File(args[0]);
        File v2Apk = new File(args[1]);
        check(VehicleOtaSender.hasV1JarSignature(v1Apk), "Phone sender detects v1 sig");
        check(!VehicleOtaSender.hasV1JarSignature(v2Apk), "Phone sender rejects v2-only APK");
        String sha = VehicleOtaSender.sha256File(v1Apk);
        check(sha.length() == 64, "Phone SHA-256 length 64");
        byte[] hdr = VehicleOtaSender.encodeStartPayload(1234567, 33, sha);
        check(hdr.length == 72, "TYPE_OTA_START header must be 72 bytes");
        int decLen = ((hdr[0] & 0xFF) << 24) | ((hdr[1] & 0xFF) << 16) | ((hdr[2] & 0xFF) << 8) | (hdr[3] & 0xFF);
        int decVer = ((hdr[4] & 0xFF) << 24) | ((hdr[5] & 0xFF) << 16) | ((hdr[6] & 0xFF) << 8) | (hdr[7] & 0xFF);
        String decSha = new String(hdr, 8, 64, "US-ASCII");
        check(decLen == 1234567 && decVer == 33 && sha.equals(decSha), "TYPE_OTA_START wire encoding matches MirrorReceiver");
        System.out.println("PASS: Phone VehicleOtaSender v1 sig, SHA-256 & 72B TYPE_OTA_START wire encoding");
    }
}
"""

with tempfile.TemporaryDirectory() as work:
    w = Path(work)
    v1_apk = w / 'valid-v1.apk'
    with zipfile.ZipFile(v1_apk, 'w') as zf:
        zf.writestr('AndroidManifest.xml', b'stub')
        zf.writestr('META-INF/MANIFEST.MF', b'Manifest-Version: 1.0\n')
        zf.writestr('META-INF/CERT.SF', b'Signature-Version: 1.0\n')
        zf.writestr('META-INF/CERT.RSA', b'fake-pkcs7-block')

    v2_apk = w / 'no-v1.apk'
    with zipfile.ZipFile(v2_apk, 'w') as zf:
        zf.writestr('AndroidManifest.xml', b'stub')
        zf.writestr('classes.dex', b'dex')

    tf = w / 'TestVehicleOta.java'
    tf.write_text(test_java)
    subprocess.run([
        jdk / 'javac', '-encoding', 'UTF-8', '-source', '7', '-target', '7',
        '-nowarn', '-Xlint:-options', '-cp', str(android_jar), '-d', work,
        str(src_dir / 'VehicleOtaManager.java'),
        str(src_dir / 'OemAssetLoader.java'),
        str(tf),
    ], check=True)
    subprocess.run([
        jdk / 'java', '-cp', f'{work}:{android_jar}',
        'com.rdx.fullscreen.usbhelper.TestVehicleOta',
        str(v1_apk), str(v2_apk),
    ], check=True)

    ptf = w / 'TestPhoneOtaSender.java'
    ptf.write_text(phone_test_java)
    phone_src = root / 'phone-app/src/com/ysk/hackuracast'
    subprocess.run([
        jdk / 'javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8',
        '-nowarn', '-Xlint:-options', '-cp', str(android_jar), '-d', work,
        str(phone_src / 'VehicleOtaSender.java'),
        str(ptf),
    ], check=True)
    subprocess.run([
        jdk / 'java', '-cp', f'{work}:{android_jar}',
        'com.ysk.hackuracast.TestPhoneOtaSender',
        str(v1_apk), str(v2_apk),
    ], check=True)

    # Guard against Activity requestCode collisions (e.g. WallpaperPicker.REQUEST == 107).
    import re as _re
    main_src = (phone_src / 'MainActivity.java').read_text(encoding='utf-8')
    wp_src = (phone_src / 'WallpaperPicker.java').read_text(encoding='utf-8')
    m_ota = _re.search(r'REQ_PICK_VEHICLE_OTA\s*=\s*(\d+)', main_src)
    m_wp = _re.search(r'static final int REQUEST\s*=\s*(\d+)', wp_src)
    assert m_ota and m_wp and m_ota.group(1) != m_wp.group(1), (
        f'Request code collision: REQ_PICK_VEHICLE_OTA={m_ota.group(1) if m_ota else None} vs WallpaperPicker.REQUEST={m_wp.group(1) if m_wp else None}'
    )
    all_reqs = _re.findall(r'REQ_[A-Z0-9_]+\s*=\s*(\d+)', main_src)
    assert len(all_reqs) == len(set(all_reqs)), f'Duplicate REQ_* codes in MainActivity: {all_reqs}'

    # Audit Universal Zero-OEM APK (if present) for ZERO proprietary OEM files and valid metadata
    u_apk = root / 'rdx-kit/universal/HackuraVehicle.apk'
    u_meta = root / 'rdx-kit/universal/build.json'
    if u_apk.is_file() and u_meta.is_file():
        import json as _json, hashlib as _hashlib
        meta = _json.loads(u_meta.read_text(encoding='utf-8'))
        actual_sha = _hashlib.sha256(u_apk.read_bytes()).hexdigest().upper()
        assert actual_sha == meta['sha256'].upper(), 'Universal APK SHA-256 mismatch with build.json'
        with zipfile.ZipFile(u_apk, 'r') as uz:
            names = uz.namelist()
            bad = [n for n in names if n.lower().endswith('.so') or 'platform.creds' in n.lower() or 'autoreceiver' in n.lower()]
            assert not bad, f'Proprietary OEM files found in universal APK: {bad}'
            assert any(n == 'META-INF/MANIFEST.MF' for n in names), 'Universal APK missing v1 MANIFEST.MF'
            assert any(n.startswith('META-INF/') and n.upper().endswith(('.RSA', '.EC', '.DSA')) for n in names), 'Universal APK missing v1 signature'
        print(f'PASS: Universal Zero-OEM APK verified ({u_apk.stat().st_size} B, 0 OEM files, v1 signed)')

# Verify Wireless AA auto-pause on OTA Install + auto-restore on MY_PACKAGE_REPLACED / HelperActivity
veh_src = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'
app_settings_txt = (veh_src / 'AppSettings.java').read_text()
clv_txt = (veh_src / 'CarLauncherView.java').read_text()
boot_txt = (veh_src / 'BootBlockerReceiver.java').read_text()
helper_txt = (veh_src / 'HelperActivity.java').read_text()
manifest_txt = (root / 'rdx-kit/app-source/usb-helper/AndroidManifest.xml').read_text()
assert 'pauseWirelessForOta(' in app_settings_txt and 'restoreWirelessAfterOta(' in app_settings_txt
assert 'pauseWirelessForOta(context, true)' in clv_txt and 'ota_pause_wireless' in clv_txt
assert 'ACTION_MY_PACKAGE_REPLACED' in boot_txt and 'restoreWirelessAfterOta' in boot_txt
assert 'restoreWirelessAfterOta' in helper_txt
assert 'android.intent.action.MY_PACKAGE_REPLACED' in manifest_txt
print('PASS: Automatic Wireless AA pause on OTA install & auto-restore invariants verified')
