"""Regression tests for Windows installer reliability, CMD bootstrapper, ADB PS5.1/7 stderr safety,
connection recovery (disconnected/unauthorized/offline/multi-phone/car-connected/skip/cancel),
Stage 1 idempotency, paths with spaces, compat gate (inc14/inc168), and OTA upgrade continuity.
"""
import hashlib
import json
import os
import re
import shutil
import stat
import subprocess
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CMD_FILE = ROOT / 'install-hackura-launcher.cmd'
PS1_FILE = ROOT / 'install-hackura-launcher.ps1'
VEHICLE_PS1 = ROOT / 'rdx-kit/installer/Hackura-Installer.ps1'
BUILDER_PS1 = ROOT / 'rdx-kit/builder/Hackura-Builder.ps1'
COMPAT_JSON = ROOT / 'rdx-kit/installer/compat-profiles.json'
VEHICLE_APK = ROOT / 'rdx-kit/universal/HackuraVehicle.apk'
VEHICLE_BUILD_JSON = ROOT / 'rdx-kit/universal/build.json'
PHONE_APK = ROOT / 'phone-app/HackuraLauncher.apk'
APP_UPDATER = ROOT / 'phone-app/src/com/ysk/hackuracast/AppUpdater.java'
OTA_JAVA = ROOT / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/VehicleOtaManager.java'


def find_pwsh():
    for cand in [
        ROOT / 'rdx-kit/prereqs/pwsh/pwsh',
        Path('/home/ysknexus/Projects/Hackura-Precision-Launcher/rdx-kit/prereqs/pwsh/pwsh'),
    ]:
        if cand.is_file() and os.access(cand, os.X_OK):
            return str(cand)
    p = shutil.which('pwsh')
    assert p, 'pwsh is required for Windows installer regression tests'
    return p


def find_jdk17():
    for cand in [
        ROOT / 'rdx-kit/prereqs/jdk17',
        Path('/home/ysknexus/Projects/Hackura-Precision-Launcher/rdx-kit/prereqs/jdk17'),
        Path(os.environ.get('JAVA_HOME', '')),
    ]:
        if cand and (cand / 'bin/javac').is_file():
            return str(cand)
    jc = shutil.which('javac')
    assert jc, 'JDK 17 javac is required for OTA continuity test'
    return str(Path(jc).resolve().parent.parent)


PWSH = find_pwsh()
JDK = find_jdk17()


def test_cmd_bootstrapper_contract():
    raw = CMD_FILE.read_bytes()
    non_ascii = [(i, b) for i, b in enumerate(raw) if b > 127]
    assert not non_ascii, f'Non-ASCII bytes in {CMD_FILE.name}: {non_ascii[:5]}'
    assert b'\r\n' in raw and b'\n' not in raw.replace(b'\r\n', b''), 'CMD file must use strict CRLF line endings'

    txt = raw.decode('ascii')
    assert '-ExecutionPolicy Bypass' in txt, 'Must use process-scoped -ExecutionPolicy Bypass'
    assert 'Set-ExecutionPolicy' not in txt, 'Must NEVER modify persistent execution policy'
    assert 'runas' not in txt.lower(), 'Must NEVER require Administrator elevation'
    assert '"%PS_SCRIPT%" auto' in txt, 'Must default to auto when launched with no arguments'
    assert '"%PS_SCRIPT%" %*' in txt, 'Must forward explicit CLI arguments (auto/vehicle/phone/vehicle-menu)'
    assert 'Group Policy' in txt, 'Must document Group Policy handling cleanly'
    assert 'echo %CMDCMDLINE%' not in txt, 'Must not pass unquoted %CMDCMDLINE% to echo (breaks on parens/&)'
    print('[1/9] CMD bootstrapper contract (ASCII, CRLF, process-scoped policy, no admin, spaces): PASS')


def test_ps51_compat_and_no_bare_adb():
    for path in [PS1_FILE, VEHICLE_PS1, BUILDER_PS1]:
        raw = path.read_bytes()
        bad = [(i, b) for i, b in enumerate(raw) if b > 127]
        assert not bad, f'Non-ASCII bytes in {path.name}: {bad[:5]}'

    ps1_txt = PS1_FILE.read_text(encoding='ascii')
    # Verify NO bare & $adb / & $javac / & $keytool / & $psExe invocations remain under ErrorActionPreference=Stop.
    bare_hits = re.findall(r'&\s+\$(?:adb|Adb|javac|jar|java|aapt|zipalign|keytool|psExe)\b', ps1_txt)
    assert not bare_hits, f'Found unsafe bare native invocations in install-hackura-launcher.ps1: {bare_hits}'
    # Verify no PowerShell 7-only operators (null coalescing ??, pipeline chain && / ||).
    for lineno, line in enumerate(ps1_txt.splitlines(), 1):
        code = line.split('#')[0]
        assert '??' not in code, f'PS7-only ?? operator at line {lineno}: {line}'
        assert '&&' not in code and '||' not in code, f'PS7-only chain operator at line {lineno}: {line}'

    # PowerShell AST validation across all three scripts.
    script = f"""
    foreach ($f in @('{PS1_FILE}', '{VEHICLE_PS1}', '{BUILDER_PS1}')) {{
      $t = $null; $e = $null
      [void][System.Management.Automation.Language.Parser]::ParseFile($f, [ref]$t, [ref]$e)
      if ($e.Count -gt 0) {{ throw "$f parse errors: $($e -join '; ')" }}
    }}
    Write-Host 'AST_OK'
    """
    r = subprocess.run([PWSH, '-NoLogo', '-NoProfile', '-Command', script], capture_output=True, text=True, check=True)
    assert 'AST_OK' in r.stdout
    print('[2/9] PS 5.1/7+ compatibility, AST, and zero unsafe bare native calls: PASS')


def make_mock_adb(path: Path, state_file: Path, log_file: Path):
    """Stateful mock adb that emits realistic ADB daemon stderr banners and transitions across recovery states."""
    code = f"""#!/usr/bin/env python3
import json, os, sys
from pathlib import Path

state_path = Path({str(state_file)!r})
log_path = Path({str(log_file)!r})
args = sys.argv[1:]

with log_path.open('a', encoding='utf-8') as lf:
    lf.write(json.dumps(args) + '\\n')

st = json.loads(state_path.read_text(encoding='utf-8'))

def save():
    state_path.write_text(json.dumps(st), encoding='utf-8')

if not args:
    sys.exit(0)

if args[0] == 'start-server':
    st['start_calls'] = st.get('start_calls', 0) + 1
    if st.get('fail_first_start') and st['start_calls'] == 1:
        sys.stderr.write('* daemon not running; starting now at tcp:5037\\n')
        sys.stderr.write('ADB server didn\\'t ACK\\nfailed to start daemon\\ncannot connect to daemon\\n')
        save()
        sys.exit(1)
    # Normal ADB startup writes informational lines to stderr! Must NEVER be fatal in PS 5.1.
    sys.stderr.write('* daemon not running; starting now at tcp:5037\\n')
    sys.stderr.write('* daemon started successfully\\n')
    save()
    sys.exit(0)

if args[0] == 'kill-server':
    st['kill_calls'] = st.get('kill_calls', 0) + 1
    save()
    sys.exit(0)

if args[0] == 'reconnect' and len(args) > 1 and args[1] == 'offline':
    st['reconnect_calls'] = st.get('reconnect_calls', 0) + 1
    if st.get('recover_offline_on_reconnect'):
        st['devices'] = st.get('after_reconnect_devices', st['devices'])
    save()
    sys.stderr.write('reconnecting offline devices\\n')
    sys.exit(0)

if args[0] == 'devices':
    # Optionally advance scripted scenarios on successive devices calls when triggered
    idx = st.get('scenario_idx', 0)
    scenarios = st.get('device_scenarios')
    if scenarios is not None:
        cur = scenarios[min(idx, len(scenarios) - 1)]
        if st.get('advance_on_devices'):
            st['scenario_idx'] = idx + 1
            save()
    else:
        cur = st.get('devices', [])
    if st.get('emit_stderr_on_devices'):
        sys.stderr.write('* daemon not running; starting now at tcp:5037\\n* daemon started successfully\\n')
    print('List of devices attached')
    for d in cur:
        print(f"{{d['serial']}}\\t{{d['state']}}")
    sys.exit(0)

if args[0] == '-s' and len(args) >= 3:
    serial = args[1]
    cmd = args[2:]
    if cmd[:4] == ['shell', 'pm', 'path', 'com.honda.settings']:
        if serial in st.get('car_serials', []):
            print('package:/system/app/HondaSettings/HondaSettings.apk')
        sys.exit(0)
    if cmd[:4] == ['shell', 'pm', 'path', 'com.ysk.hackuracast']:
        if serial in st.get('installed_phones', []):
            print('package:/data/app/com.ysk.hackuracast-1/base.apk')
        sys.exit(0)
    if cmd[:3] == ['shell', 'getprop', 'ro.product.model']:
        print(st.get('models', {{}}).get(serial, 'Pixel Test'))
        sys.exit(0)
    if cmd[:3] == ['shell', 'getprop', 'ro.build.version.release']:
        print(st.get('android_vers', {{}}).get(serial, '14'))
        sys.exit(0)
    if cmd[:2] == ['install', '-r']:
        apk_arg = cmd[2] if len(cmd) > 2 else ''
        st.setdefault('install_targets', []).append({{'serial': serial, 'apk': apk_arg, 'exists': os.path.isfile(apk_arg)}})
        if not os.path.isfile(apk_arg):
            sys.stderr.write(f'adb: failed to stat {{apk_arg}}: No such file or directory\\n')
            save()
            sys.exit(1)
        st.setdefault('installed_phones', []).append(serial)
        save()
        # Realistic stderr + stdout during normal successful streamed install
        sys.stderr.write('Performing Streamed Install\\n')
        print('Success')
        sys.exit(0)

sys.exit(0)
"""
    path.write_text(code, encoding='utf-8')
    path.chmod(path.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)


def test_adb_startup_stderr_and_daemon_recovery():
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        state = tdir / 'state.json'
        log = tdir / 'calls.jsonl'
        mock_adb = tdir / 'mock-adb'
        state.write_text(json.dumps({
            'fail_first_start': True,
            'emit_stderr_on_devices': True,
            'devices': [{'serial': 'PHONE001', 'state': 'device'}],
            'models': {'PHONE001': 'Pixel 8'},
            'android_vers': {'PHONE001': '14'},
        }), encoding='utf-8')
        make_mock_adb(mock_adb, state, log)

        ps_code = f"""
        $ErrorActionPreference = 'Stop'
        . '{PS1_FILE}' -EngineOnly -AdbPath '{mock_adb}'
        $srv = Ensure-AdbServer -Adb '{mock_adb}'
        if (-not $srv.Ok -or $srv.Detail -ne 'recovered') {{ throw "Expected daemon recovery, got: $($srv | ConvertTo-Json -Compress)" }}
        $res = Install-Phone -AllowSkip
        if ($res -ne 'installed') {{ throw "Expected installed, got $res" }}
        $lp = Get-InstallLogPath
        if (-not (Test-Path -LiteralPath $lp)) {{ throw "Diagnostic log missing: $lp" }}
        $logTxt = Get-Content -LiteralPath $lp -Raw
        if ($logTxt -notmatch 'daemon not running') {{ throw "Diagnostic log did not preserve stderr!" }}
        Write-Host 'ADB_RECOVERY_OK'
        """
        r = subprocess.run([PWSH, '-NoLogo', '-NoProfile', '-Command', ps_code], capture_output=True, text=True, check=True)
        assert 'ADB_RECOVERY_OK' in r.stdout, r.stdout + r.stderr
        st = json.loads(state.read_text(encoding='utf-8'))
        assert st['start_calls'] >= 2 and st['kill_calls'] >= 1, f'Expected daemon kill+restart: {st}'
        assert st['install_targets'][0]['serial'] == 'PHONE001' and st['install_targets'][0]['exists']
    print('[3/9] ADB startup stderr safety & automatic daemon restart recovery (PS 5.1/7+): PASS')


def test_full_connection_recovery_matrix():
    """Tests: none -> car-still-connected -> unauthorized -> offline (auto reconnect) -> installed."""
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        state = tdir / 'state.json'
        log = tdir / 'calls.jsonl'
        mock_adb = tdir / 'mock-adb'
        state.write_text(json.dumps({
            'advance_on_devices': True,
            'car_serials': ['CARRDX01'],
            'models': {'PHONEREC1': 'Samsung S24'},
            'android_vers': {'PHONEREC1': '14'},
            'device_scenarios': [
                [],  # 1. disconnected / charge-only cable
                [{'serial': 'CARRDX01', 'state': 'device'}],  # 2. car still plugged in
                [{'serial': 'PHONEREC1', 'state': 'unauthorized'}],  # 3. unauthorized phone
                [{'serial': 'PHONEREC1', 'state': 'offline'}],  # 4. offline phone triggers auto reconnect
                [{'serial': 'PHONEREC1', 'state': 'device'}],  # 5. recovered after reconnect offline!
            ],
        }), encoding='utf-8')
        make_mock_adb(mock_adb, state, log)

        # Provide 3 retries ("R\nR\nR\n") for states 1, 2, 3; state 4 auto-recovers into state 5!
        ps_code = f"""
        $ErrorActionPreference = 'Stop'
        . '{PS1_FILE}' -EngineOnly -AdbPath '{mock_adb}'
        $res = Install-Phone -AllowSkip
        if ($res -ne 'installed') {{ throw "Expected installed after recovery sequence, got $res" }}
        Write-Host 'RECOVERY_MATRIX_OK'
        """
        r = subprocess.run(
            [PWSH, '-NoLogo', '-NoProfile', '-Command', ps_code],
            input='R\nR\nR\n',
            capture_output=True, text=True, check=True
        )
        assert 'RECOVERY_MATRIX_OK' in r.stdout, r.stdout + r.stderr
        assert '[WAITING] Android phone not detected.' in r.stdout
        assert 'Acura head unit is still connected' in r.stdout
        assert 'USB debugging is not authorized yet' in r.stdout
        assert 'Detected an offline ADB device' in r.stdout
        assert '[OK] Hackura Launcher v5.6.21' in r.stdout
        st = json.loads(state.read_text(encoding='utf-8'))
        assert st.get('reconnect_calls', 0) >= 1, 'Expected automatic adb reconnect offline'
        assert all(t['serial'] != 'CARRDX01' for t in st.get('install_targets', [])), 'Must NEVER install phone app onto car!'
        assert st['install_targets'][0]['serial'] == 'PHONEREC1'
    print('[4/9] Connection recovery (none/car-connected/unauthorized/offline auto-reconnect): PASS')


def test_multiple_phones_selection():
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        state = tdir / 'state.json'
        log = tdir / 'calls.jsonl'
        mock_adb = tdir / 'mock-adb'
        state.write_text(json.dumps({
            'car_serials': ['CARRDX01'],
            'devices': [
                {'serial': 'CARRDX01', 'state': 'device'},
                {'serial': 'PHONE_A', 'state': 'device'},
                {'serial': 'PHONE_B', 'state': 'device'},
            ],
            'models': {'PHONE_A': 'Pixel 7', 'PHONE_B': 'Galaxy S24 Ultra'},
            'android_vers': {'PHONE_A': '13', 'PHONE_B': '14'},
        }), encoding='utf-8')
        make_mock_adb(mock_adb, state, log)

        ps_code = f"""
        $ErrorActionPreference = 'Stop'
        . '{PS1_FILE}' -EngineOnly -AdbPath '{mock_adb}'
        $res = Install-Phone -AllowSkip
        if ($res -ne 'installed') {{ throw "Expected installed, got $res" }}
        """
        r = subprocess.run([PWSH, '-NoLogo', '-NoProfile', '-Command', ps_code], input='2\n', capture_output=True, text=True, check=True)
        assert 'Multiple Android phones detected' in r.stdout
        assert 'Galaxy S24 Ultra' in r.stdout
        st = json.loads(state.read_text(encoding='utf-8'))
        assert st['install_targets'][0]['serial'] == 'PHONE_B', f'Wrong phone chosen: {st["install_targets"]}'
    print('[5/9] Multiple connected phones picker (ignores Honda head unit): PASS')


def test_stage1_idempotency_retry_skip_cancel():
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        state = tdir / 'state.json'
        log = tdir / 'calls.jsonl'
        mock_adb = tdir / 'mock-adb'
        state.write_text(json.dumps({'devices': []}), encoding='utf-8')
        make_mock_adb(mock_adb, state, log)

        # Stage 1 succeeds once; Stage 2 retries once (R) then skips (S) -> Stage 1 MUST execute exactly once!
        ps_code = f"""
        $ErrorActionPreference = 'Stop'
        . '{PS1_FILE}' -EngineOnly -AdbPath '{mock_adb}'
        $script:Stage1Count = 0
        function Install-Vehicle {{
            $script:Stage1Count++
            Write-Status -Tag 'OK' -Message 'Vehicle installation completed.'
            return $true
        }}
        $rc = Invoke-FullAuto
        if ($rc -ne 0) {{ throw "Expected exit code 0 on Stage 2 skip, got $rc" }}
        if ($script:Stage1Count -ne 1) {{ throw "Stage 1 ran $($script:Stage1Count) times (must be 1)!" }}
        Write-Host 'STAGE1_ONCE_SKIP_OK'
        """
        # Inputs: Enter (start stage 1), Enter (start stage 2), R (retry phone), S (skip phone)
        r = subprocess.run([PWSH, '-NoLogo', '-NoProfile', '-Command', ps_code], input='\n\nR\nS\n', capture_output=True, text=True, check=True)
        assert 'STAGE1_ONCE_SKIP_OK' in r.stdout, r.stdout + r.stderr
        assert '[OK] Vehicle installation completed.' in r.stdout
        assert 'Phone installation was skipped' in r.stdout

        # Also test Cancel [C] in phone-only mode
        ps_cancel = f"""
        $ErrorActionPreference = 'Stop'
        . '{PS1_FILE}' -EngineOnly -AdbPath '{mock_adb}'
        $res = Install-Phone -AllowSkip
        if ($res -ne 'cancelled') {{ throw "Expected cancelled, got $res" }}
        Write-Host 'CANCEL_OK'
        """
        r2 = subprocess.run([PWSH, '-NoLogo', '-NoProfile', '-Command', ps_cancel], input='C\n', capture_output=True, text=True, check=True)
        assert 'CANCEL_OK' in r2.stdout
    print('[6/9] Stage 1 idempotency (never reinstalls vehicle) & Retry/Skip/Cancel: PASS')


def test_paths_with_spaces_phone_only():
    with tempfile.TemporaryDirectory() as td:
        spaced = Path(td) / 'Hackura Precision (Test Folder) v5.6.21'
        (spaced / 'phone-app').mkdir(parents=True)
        (spaced / 'rdx-kit/installer/logs').mkdir(parents=True)
        shutil.copy2(PS1_FILE, spaced / 'install-hackura-launcher.ps1')
        shutil.copy2(PHONE_APK, spaced / 'phone-app/HackuraLauncher.apk')

        state = spaced / 'mock state.json'
        log = spaced / 'mock calls.jsonl'
        mock_adb = spaced / 'mock adb tool'
        state.write_text(json.dumps({
            'devices': [{'serial': 'SPACED01', 'state': 'device'}],
            'models': {'SPACED01': 'OnePlus 12'},
            'android_vers': {'SPACED01': '14'},
        }), encoding='utf-8')
        make_mock_adb(mock_adb, state, log)

        r = subprocess.run(
            [PWSH, '-NoLogo', '-NoProfile', '-File', str(spaced / 'install-hackura-launcher.ps1'), 'phone', '-AdbPath', str(mock_adb)],
            capture_output=True, text=True, check=True
        )
        assert '[OK] Hackura Launcher v5.6.21' in r.stdout, r.stdout + r.stderr
        st = json.loads(state.read_text(encoding='utf-8'))
        assert st['install_targets'][0]['exists'], 'APK path with spaces was mangled!'
        assert 'Hackura Precision (Test Folder) v5.6.21' in st['install_targets'][0]['apk']
    print('[7/9] Phone-only CLI flow in directory containing spaces & parentheses: PASS')


def test_compat_profiles_and_ota_continuity():
    # 1. Compat profiles: 14 and 168 both explicit, zero wildcards
    prof_data = json.loads(COMPAT_JSON.read_text(encoding='utf-8'))
    incs = [p['require']['ro.build.version.incremental'] for p in prof_data['profiles']]
    assert '14' in incs and '168' in incs, f'Expected profiles 14 and 168, got {incs}'
    for p in prof_data['profiles']:
        for k, v in p['require'].items():
            assert '*' not in v and '?' not in v, f'Wildcard forbidden in compat-profiles.json: {k}={v}'

    # 2. Verify Vehicle APK (used for inc168) + Phone APK share production signing cert & single OTA channel
    build_meta = json.loads(VEHICLE_BUILD_JSON.read_text(encoding='utf-8'))
    veh_sha = hashlib.sha256(VEHICLE_APK.read_bytes()).hexdigest().upper()
    assert veh_sha == build_meta['sha256'].upper(), 'Vehicle APK SHA-256 mismatch vs build.json'
    assert build_meta['versionCode'] == 47
    assert build_meta['universalZeroOem'] is True
    with zipfile.ZipFile(VEHICLE_APK) as zf:
        names = zf.namelist()
        assert not any(n.endswith('.so') or 'platform.creds' in n for n in names), 'OEM binary leaked into universal APK!'
        assert 'META-INF/MANIFEST.MF' in names and any(n.endswith('.SF') for n in names) and any(n.endswith('.RSA') for n in names)

    updater_txt = APP_UPDATER.read_text(encoding='utf-8')
    assert 'https://api.github.com/repos/yeskoldj/Hackura-Precision-Launcher/releases/latest' in updater_txt
    assert 'canadian' not in updater_txt.lower() and 'inc168' not in updater_txt.lower(), 'Must not fork Canadian OTA channel'

    # 3. Verify VehicleOtaManager accepts mirror35 (inc168) -> mirror36 (next prod release) with same cert
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        harness = tdir / 'OtaUpgradeTest.java'
        cert = build_meta['certSha256']
        harness.write_text(f"""package com.rdx.fullscreen.usbhelper;
public class OtaUpgradeTest {{
  public static void main(String[] args) {{
    String pkg = "com.rdx.fullscreen.usbhelper";
    String cert = "{cert}";
    // Experimental inc168 runs mirror35 (v35, production cert) -> upgrades to next official mirror36 (v36, same cert)
    VehicleOtaManager.ValidationResult ok = VehicleOtaManager.evaluateMetadata(
        pkg, cert, 35, 22, 1340000L, "aaaa", "aaaa", true, pkg, cert, 36, "0.9-T400-mirror36", 21, false);
    if (!ok.ok || !"OK".equals(ok.code)) throw new AssertionError("Expected OK upgrade, got: " + ok.code + " " + ok.detail);

    // Wrong signing cert must be rejected
    VehicleOtaManager.ValidationResult badCert = VehicleOtaManager.evaluateMetadata(
        pkg, cert, 35, 22, 1340000L, "aaaa", "aaaa", true, pkg, "0000", 36, "0.9-T400-mirror36", 21, false);
    if (badCert.ok || !"ERR_SIGNER_MISMATCH".equals(badCert.code)) throw new AssertionError("Expected ERR_SIGNER_MISMATCH");

    // Downgrade must be rejected
    VehicleOtaManager.ValidationResult down = VehicleOtaManager.evaluateMetadata(
        pkg, cert, 35, 22, 1340000L, "aaaa", "aaaa", true, pkg, cert, 34, "0.9-T400-mirror34", 21, false);
    if (down.ok || !"ERR_DOWNGRADE".equals(down.code)) throw new AssertionError("Expected ERR_DOWNGRADE");

    System.out.println("OTA_CONTINUITY_OK");
  }}
}}
""", encoding='utf-8')
        android_jar = None
        for cand in [
            ROOT / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar',
            Path('/home/ysknexus/Projects/Hackura-Precision-Launcher/rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'),
        ]:
            if cand.is_file():
                android_jar = str(cand)
                break
        if android_jar:
            subprocess.run([f'{JDK}/bin/javac', '-encoding', 'UTF-8', '-classpath', android_jar, '-d', str(tdir), str(OTA_JAVA), str(harness)], check=True)
            r = subprocess.run([f'{JDK}/bin/java', '-cp', f'{tdir}:{android_jar}', 'com.rdx.fullscreen.usbhelper.OtaUpgradeTest'], capture_output=True, text=True, check=True)
            assert 'OTA_CONTINUITY_OK' in r.stdout
        else:
            print('  (android.jar not present on host; skipping VehicleOtaManager javac step, covered by test-vehicle-ota.py)')
    print('[8/9] Compat profiles (14 + 168) & OTA upgrade continuity (mirror35 -> mirror36): PASS')


def test_interactive_vehicle_steps_never_buffer_prompts():
    """Regression test: StageUniversal, Build, and Install MUST run interactively (never RedirectStandardOutput)
    so Hackura-Installer.ps1 Continue? [y/N] prompts are immediately visible to the user and never deadlock.
    """
    ps1_txt = PS1_FILE.read_text(encoding='ascii')
    for action in ('StageUniversal', 'Build', 'Install'):
        assert f"Invoke-VehicleStepCaptured -Action '{action}'" not in ps1_txt, \
            f'Interactive action {action} MUST NOT use buffered Invoke-VehicleStepCaptured!'
        assert f"Invoke-VehicleStepInteractive -Action '{action}'" in ps1_txt, \
            f'Interactive action {action} MUST use live Invoke-VehicleStepInteractive!'

    # Live execution test with a dummy child script that prints a prompt and reads stdin via Read-Host
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        fake_veh = tdir / 'FakeVehicleInstaller.ps1'
        fake_veh.write_text(
            "param([string]$Action, [string]$AdbPath, [switch]$AllowUntested)\n"
            "$ans = Read-Host 'Continue? [y/N]'\n"
            "Write-Host ('LIVE_PROMPT_ANSWER=' + $ans)\n"
            "if ($ans -ne 'y') { exit 2 }\n"
            "exit 0\n",
            encoding='ascii',
        )
        ps_code = f"""
        $ErrorActionPreference = 'Stop'
        . '{PS1_FILE}' -EngineOnly
        $VehicleInstaller = '{fake_veh}'
        $res = Invoke-VehicleStepInteractive -Action 'Install'
        if ($res.ExitCode -ne 0) {{ throw "Expected ExitCode 0, got $($res.ExitCode)" }}
        Write-Host 'INTERACTIVE_STEP_OK'
        """
        r = subprocess.run(
            [PWSH, '-NoLogo', '-NoProfile', '-Command', ps_code],
            input='y\n',
            capture_output=True, text=True, timeout=15, check=True,
        )
        assert 'Continue? [y/N]' in r.stdout, f'Prompt was not visible on live stdout: {r.stdout!r}'
        assert 'LIVE_PROMPT_ANSWER=y' in r.stdout, r.stdout
        assert 'INTERACTIVE_STEP_OK' in r.stdout, r.stdout
    print('[9/9] Interactive vehicle steps (StageUniversal/Build/Install) stream prompts live without deadlock: PASS')


if __name__ == '__main__':
    test_cmd_bootstrapper_contract()
    test_ps51_compat_and_no_bare_adb()
    test_adb_startup_stderr_and_daemon_recovery()
    test_full_connection_recovery_matrix()
    test_multiple_phones_selection()
    test_stage1_idempotency_retry_skip_cancel()
    test_paths_with_spaces_phone_only()
    test_compat_profiles_and_ota_continuity()
    test_interactive_vehicle_steps_never_buffer_prompts()
    print('PASS: All 9 Windows installer reliability, interactive prompt, recovery & OTA continuity checks passed')
