"""Host regression tests for Hackura legacy base stability fixes."""
import os, subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk_home = root / 'rdx-kit/prereqs/jdk17'
jdk = jdk_home / 'bin'
sdk = root / 'rdx-kit/prereqs/android-sdk'
android_jar = sdk / 'platforms/android-33/android.jar'
d8 = sorted(sdk.rglob('d8'))[-1]

usb_helper_root = root / 'rdx-kit/app-source/usb-helper/source'
app_src_root = root / 'rdx-kit/app-source/src'
usb_helper_files = sorted(usb_helper_root.rglob('*.java'))
usb_rel = {p.relative_to(usb_helper_root) for p in usb_helper_files}
app_src_files = [
    p for p in sorted(app_src_root.rglob('*.java'))
    if p.relative_to(app_src_root) not in usb_rel
    and p.name not in ('ReceiverActivity.java', 'ProjectionSession.java')
]
veh_srcs = usb_helper_files + app_src_files

# 1. Source invariant checks for non-mockable Android framework / Binder / MediaCodec bugs
def must_contain(rel_path: str, needle: str, desc: str):
    txt = (root / rel_path).read_text(encoding='utf-8')
    if needle not in txt:
        raise AssertionError(f'Missing expected fix ({desc}) in {rel_path}: {needle!r}')

must_contain(
    'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/AaSessionService.java',
    'AppSettings.feature(this, AppSettings.WIRELESS_AA) || AppSettings.feature(this, AppSettings.WIRELESS_TEST)',
    'Wireless AA sessionEnded must fire in everyday WIRELESS_AA mode',
)
must_contain(
    'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/AaOverlayService.java',
    'AaSessionService.overlayMinimized();',
    'minimizeOverlay must notify AaSessionService.overlayMinimized()',
)
must_contain(
    'rdx-kit/app-source/src/com/google/android/projection/protocol/AudioSource.java',
    'if (finished || paused || readFailed || filled < BUFFER) continue;',
    'AudioSource must not send partial/errored PCM buffers',
)
must_contain(
    'rdx-kit/app-source/src/com/rdx/fullscreen/projection/VideoDecoder.java',
    'private volatile boolean configFed;',
    'VideoDecoder configFed must be volatile',
)
must_contain(
    'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/UsbHelperService.java',
    'REQUEST_TIMEOUT_MS',
    'UsbHelperService REQUESTING phase must time out',
)
must_contain(
    'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/PermissionClickService.java',
    'if (!namesOurApp(root))',
    'PermissionClickService must verify dialog names Hackura before clicking OK/Allow',
)
must_contain(
    'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/MirrorReceiver.java',
    'activeAudioTrack',
    'MirrorReceiver must update live AudioTrack gain',
)

# 2. Full Java 7 vehicle compile + PersistentMode behavioral test + D8 --min-api 21 + Phone App Java 8 compile
test_java = r'''package com.rdx.fullscreen.usbhelper;

public final class TestBaseStability {
    static void check(boolean ok, String m) {
        if (!ok) throw new AssertionError("FAIL: " + m);
    }

    public static void main(String[] args) {
        String full = "com.rdx.fullscreen.usbhelper/com.rdx.fullscreen.usbhelper.PermissionClickService";
        String shortForm = "com.rdx.fullscreen.usbhelper/.PermissionClickService";
        check(PersistentMode.contains(full, full), "full matches full");
        check(PersistentMode.contains(shortForm, full), "short form matches full");
        check(PersistentMode.contains("com.other/.Svc:" + shortForm, full), "short form in list matches full");
        check(PersistentMode.contains(full, shortForm), "full matches short");
        check(!PersistentMode.contains("com.other/.PermissionClickService", full), "other pkg must not match");
        check("com.other/.Svc".equals(PersistentMode.withoutComponent("com.other/.Svc:" + shortForm, full)),
            "withoutComponent removes short form");
        check("com.other/.Svc".equals(PersistentMode.withoutComponent(full + ":com.other/.Svc", full)),
            "withoutComponent removes full form");
        check(PersistentMode.withComponent(shortForm, full).equals(shortForm),
            "withComponent avoids duplicating short form");
        System.out.println("PASS: Base stability fixes (PersistentMode + invariants + Java 7 + D8 + Phone App)");
    }
}
'''

env = os.environ.copy()
env['JAVA_HOME'] = str(jdk_home)
env['PATH'] = f"{jdk}:{env.get('PATH', '')}"

with tempfile.TemporaryDirectory() as td:
    cls_dir = Path(td) / 'classes'
    dex_dir = Path(td) / 'dex'
    phone_dir = Path(td) / 'phone'
    cls_dir.mkdir()
    dex_dir.mkdir()
    phone_dir.mkdir()

    subprocess.run([
        str(jdk / 'javac'), '-encoding', 'UTF-8', '-source', '7', '-target', '7',
        '-nowarn', '-Xlint:-options', '-cp', str(android_jar),
        '-d', str(cls_dir), *[str(s) for s in veh_srcs],
    ], check=True, env=env)

    tf = Path(td) / 'TestBaseStability.java'
    tf.write_text(test_java, encoding='utf-8')
    subprocess.run([
        str(jdk / 'javac'), '-encoding', 'UTF-8', '-source', '7', '-target', '7',
        '-nowarn', '-Xlint:-options', '-cp', f'{cls_dir}:{android_jar}',
        '-d', str(cls_dir), str(tf),
    ], check=True, env=env)
    subprocess.run([
        str(jdk / 'java'), '-cp', f'{cls_dir}:{android_jar}',
        'com.rdx.fullscreen.usbhelper.TestBaseStability',
    ], check=True, env=env)

    class_files = [c for c in sorted(cls_dir.rglob('*.class')) if 'TestBaseStability' not in c.name]
    subprocess.run([
        str(d8), '--min-api', '21', '--lib', str(android_jar),
        '--output', str(dex_dir), *[str(c) for c in class_files],
    ], check=True, env=env)
    dex_size = (dex_dir / 'classes.dex').stat().st_size
    if dex_size < 100000:
        raise AssertionError(f'Unexpectedly small classes.dex: {dex_size}')

    fcm_lib_dir = root / 'phone-app/prereqs/fcm-libs'
    if not fcm_lib_dir.is_dir() or not list(fcm_lib_dir.glob('*.jar')):
        subprocess.run(['bash', str(root / 'phone-app/fetch-fcm-libs.sh')], check=True, env=env)
    phone_cp = os.pathsep.join([str(android_jar)] + [str(j) for j in sorted(fcm_lib_dir.glob('*.jar'))])
    phone_srcs = sorted((root / 'phone-app/src').rglob('*.java'))
    subprocess.run([
        str(jdk / 'javac'), '-encoding', 'UTF-8', '-source', '8', '-target', '8',
        '-nowarn', '-Xlint:-options', '-cp', phone_cp,
        '-d', str(phone_dir), *[str(s) for s in phone_srcs],
    ], check=True, env=env)
    print(f'PASS: Vehicle ({len(veh_srcs)} files -> {dex_size} B classes.dex) & Phone App ({len(phone_srcs)} files)')
