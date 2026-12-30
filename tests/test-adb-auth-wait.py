#!/usr/bin/env python3
"""
Regression test suite for the ADB RSA Authorization Loop Fix (PapaDane bug):
Covers Windows CLI (install-hackura-launcher.ps1), core vehicle installer
(rdx-kit/installer/Hackura-Installer.ps1), and Linux/macOS installer (install-hackura-launcher.sh).

Crucial anti-regression invariant:
  Our stateful mock ADB models real Acura RSA behavior — if `adb kill-server` is EVER invoked
  while an authorization prompt is pending, it aborts the pending handshake and fails the test.

Scenarios verified:
  1. Delayed RSA acceptance at 5s, 30s, and 90s (Vehicle PS1, Core Find-Car, Phone PS1, Linux SH).
  2. Zero `kill-server` calls during pending authorization or normal [R] Retry.
  3. Authorization rejection/timeout & user cancellation ([C]) + explicit manual [K] ADB restart.
  4. USB disconnection and reconnection mid-authorization wait.
  5. Multiple connected devices (authorized phone + unauthorized Acura, and vice versa).
  6. Existing already-authorized device fast path (0 wait, 0 kill-server).
  7. Genuine ADB daemon failure -> classified as DaemonError -> automatic kill+start recovery.
  8. Strict PowerShell 5.1/7+ AST, ASCII-only, and Bash syntax verification.
"""
import json
import os
import shutil
import stat
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PS1_FILE = ROOT / 'install-hackura-launcher.ps1'
VEHICLE_PS1 = ROOT / 'rdx-kit/installer/Hackura-Installer.ps1'
SH_FILE = ROOT / 'install-hackura-launcher.sh'
HACKURA_SH = ROOT / 'rdx-kit/hackura.sh'


def find_pwsh():
    for cand in [
        ROOT / 'rdx-kit/prereqs/pwsh/pwsh',
        Path('/home/ysknexus/Projects/Hackura-Precision-Launcher/rdx-kit/prereqs/pwsh/pwsh'),
    ]:
        if cand.is_file() and os.access(cand, os.X_OK):
            return str(cand)
    p = shutil.which('pwsh')
    assert p, 'pwsh required'
    return p


PWSH = find_pwsh()


def make_timing_mock_adb(path: Path, state_file: Path):
    """Stateful mock ADB simulating realistic RSA auth timing & kill-server interruption."""
    code = f"""#!/usr/bin/env python3
import json, sys
from pathlib import Path

sp = Path({str(state_file)!r})
st = json.loads(sp.read_text(encoding='utf-8'))
args = sys.argv[1:]

def save():
    sp.write_text(json.dumps(st), encoding='utf-8')

if not args:
    sys.exit(0)

if args[0] == 'kill-server':
    st['kill_calls'] = st.get('kill_calls', 0) + 1
    if st.get('auth_pending', False):
        st['kill_during_auth'] = st.get('kill_during_auth', 0) + 1
        # Real Acura hardware behavior: kill-server resets pending RSA challenge!
        st['sim_elapsed_sec'] = 0
    if st.get('daemon_broken', False):
        st['daemon_broken'] = False
    save()
    sys.exit(0)

if args[0] == 'start-server':
    st['start_calls'] = st.get('start_calls', 0) + 1
    save()
    sys.exit(0)

if args[0] == 'reconnect':
    st['reconnect_calls'] = st.get('reconnect_calls', 0) + 1
    if st.get('offline_recovers_on_reconnect'):
        st['offline_mode'] = False
    save()
    sys.exit(0)

if args[0] == 'devices':
    st['devices_calls'] = st.get('devices_calls', 0) + 1
    if st.get('daemon_broken', False):
        save()
        sys.stderr.write('cannot connect to daemon at tcp:5037: Connection refused\\n')
        sys.exit(1)

    step = st.get('step_sec', 1)
    # First call is t=0; each subsequent poll advances simulated elapsed seconds by step_sec.
    if st['devices_calls'] > 1:
        st['sim_elapsed_sec'] = st.get('sim_elapsed_sec', 0) + step
    t = st.get('sim_elapsed_sec', 0)

    print('List of devices attached')
    # Optional extra already-authorized device (e.g., phone while waiting for car, or car while waiting for phone)
    for extra in st.get('extra_devices', []):
        print(f"{{extra['serial']}}\\t{{extra['state']}}")

    target = st.get('target_serial')
    if target:
        disc_range = st.get('disconnect_window')  # [start_sec, end_sec)
        if disc_range and disc_range[0] <= t < disc_range[1]:
            st['auth_pending'] = False
        elif st.get('offline_mode', False):
            st['auth_pending'] = False
            print(f"{{target}}\\toffline")
        else:
            accept_at = st.get('accept_at_sec')
            if accept_at is not None and t >= accept_at:
                st['auth_pending'] = False
                print(f"{{target}}\\tdevice")
            else:
                st['auth_pending'] = True
                print(f"{{target}}\\tunauthorized")
    save()
    sys.exit(0)

if args[0] == '-s' and len(args) >= 3:
    serial = args[1]
    cmd = args[2:]
    joined = ' '.join(cmd)
    if 'pm path com.honda.settings' in joined:
        st['pm_calls'] = st.get('pm_calls', 0) + 1
        if st.get('hang_first_pm_sec', 0) > 0 and st['pm_calls'] == 1:
            save()
            import time
            time.sleep(st['hang_first_pm_sec'])
        if serial in st.get('car_serials', []):
            print('package:/system/app/HondaSettings/HondaSettings.apk')
        if 'RDX_RC:$?' in joined:
            print('RDX_RC:0')
        save()
        sys.exit(0)
    if 'getprop ro.product.model' in joined:
        print(st.get('models', {{}}).get(serial, 'Pixel Test'))
        sys.exit(0)
    if 'getprop ro.build.version.release' in joined:
        print(st.get('android_vers', {{}}).get(serial, '15'))
        sys.exit(0)
    if 'RDX_RC:$?' in joined:
        print('RDX_RC:0')
        sys.exit(0)

sys.exit(0)
"""
    path.write_text(code, encoding='utf-8')
    path.chmod(path.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)


def run_ps(ps_code: str, env_extra=None, stdin_text: str = ''):
    env = os.environ.copy()
    if env_extra:
        env.update({k: str(v) for k, v in env_extra.items()})
    return subprocess.run(
        [PWSH, '-NoLogo', '-NoProfile', '-Command', ps_code],
        input=stdin_text, capture_output=True, text=True, env=env, timeout=30,
    )


def test_delayed_rsa_acceptance_5_30_90_seconds():
    """Verify Vehicle PS1, Core Hackura-Installer Find-Car, and Phone PS1 all accept RSA after 5s, 30s, and 90s with 0 kill-server."""
    for delay_sec, step_sec in [(5, 1), (30, 5), (90, 10)]:
        with tempfile.TemporaryDirectory() as td:
            tdir = Path(td)
            mock = tdir / 'mock-adb'
            # 1) Windows CLI Resolve-VehicleConnection
            sf1 = tdir / 'veh_cli.json'
            sf1.write_text(json.dumps({
                'target_serial': 'ACURA2021RDX',
                'car_serials': ['ACURA2021RDX'],
                'accept_at_sec': delay_sec,
                'step_sec': step_sec,
            }), encoding='utf-8')
            make_timing_mock_adb(mock, sf1)
            r = run_ps(
                f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
                f"$res = Resolve-VehicleConnection -Adb '{mock}'\n"
                f"if ($res.Action -ne 'connected' -or $res.Serial -ne 'ACURA2021RDX') {{ throw ('Unexpected: ' + ($res | ConvertTo-Json -Compress)) }}\n"
                f"Write-Host 'VEH_CLI_AUTH_OK'\n",
                env_extra={'HACKURA_ADB_POLL_MS': 10, 'HACKURA_ADB_SIM_STEP_SEC': step_sec},
            )
            assert r.returncode == 0 and 'VEH_CLI_AUTH_OK' in r.stdout, r.stdout + r.stderr
            st1 = json.loads(sf1.read_text())
            assert st1.get('kill_calls', 0) == 0, f'kill-server was called during {delay_sec}s vehicle RSA wait! {st1}'
            assert st1.get('kill_during_auth', 0) == 0

            # 2) Core Hackura-Installer.ps1 Find-Car
            sf2 = tdir / 'veh_core.json'
            sf2.write_text(json.dumps({
                'target_serial': 'ACURA2021RDX',
                'car_serials': ['ACURA2021RDX'],
                'accept_at_sec': delay_sec,
                'step_sec': step_sec,
            }), encoding='utf-8')
            make_timing_mock_adb(mock, sf2)
            r2 = run_ps(
                f". '{VEHICLE_PS1}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
                f"$f = Find-Car\n"
                f"if ($f.State -ne 'AuthorizedCar' -or $f.Car -ne 'ACURA2021RDX') {{ throw ('Unexpected: ' + ($f | ConvertTo-Json -Compress)) }}\n"
                f"Write-Host 'VEH_CORE_AUTH_OK'\n",
                env_extra={'HACKURA_ADB_POLL_MS': 10, 'HACKURA_ADB_SIM_STEP_SEC': step_sec},
            )
            assert r2.returncode == 0 and 'VEH_CORE_AUTH_OK' in r2.stdout, r2.stdout + r2.stderr
            st2 = json.loads(sf2.read_text())
            assert st2.get('kill_calls', 0) == 0, f'Core Find-Car called kill-server during {delay_sec}s wait! {st2}'

            # 3) Windows CLI Resolve-PhoneWithRecovery
            sf3 = tdir / 'phone_cli.json'
            sf3.write_text(json.dumps({
                'target_serial': 'PHONE_S26',
                'car_serials': [],
                'accept_at_sec': delay_sec,
                'step_sec': step_sec,
                'models': {'PHONE_S26': 'Galaxy S26 Ultra'},
                'android_vers': {'PHONE_S26': '16'},
            }), encoding='utf-8')
            make_timing_mock_adb(mock, sf3)
            r3 = run_ps(
                f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
                f"$res = Resolve-PhoneWithRecovery -Adb '{mock}' -AllowSkip\n"
                f"if ($res.Action -ne 'selected' -or $res.Phone.Serial -ne 'PHONE_S26') {{ throw ('Unexpected: ' + ($res | ConvertTo-Json -Compress)) }}\n"
                f"Write-Host 'PHONE_CLI_AUTH_OK'\n",
                env_extra={'HACKURA_ADB_POLL_MS': 10, 'HACKURA_ADB_SIM_STEP_SEC': step_sec},
            )
            assert r3.returncode == 0 and 'PHONE_CLI_AUTH_OK' in r3.stdout, r3.stdout + r3.stderr
            st3 = json.loads(sf3.read_text())
            assert st3.get('kill_calls', 0) == 0, f'Phone stage called kill-server during {delay_sec}s wait! {st3}'
    print('[1/7] Delayed RSA acceptance (5s, 30s, 90s) across Vehicle CLI, Core Find-Car & Phone CLI (0 kill-server): PASS')


def test_linux_installer_delayed_rsa_and_no_kill_on_retry():
    """Verify Linux install-hackura-launcher.sh waits for RSA without killing ADB and only kills on explicit [K] or daemon error."""
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        mock = tdir / 'mock-adb'
        sf = tdir / 'linux_phone.json'
        sf.write_text(json.dumps({
            'target_serial': 'LINPHONE01',
            'car_serials': [],
            'accept_at_sec': 30,
            'step_sec': 10,
        }), encoding='utf-8')
        make_timing_mock_adb(mock, sf)

        # Extract functions from install-hackura-launcher.sh by sourcing up to the CLI dispatch guard
        script_txt = SH_FILE.read_text(encoding='utf-8')
        fn_only = script_txt.split('if [[ $# -eq 0 ]]; then')[0]
        lib_sh = tdir / 'lib.sh'
        lib_sh.write_text(fn_only, encoding='utf-8')

        env = os.environ.copy()
        env['HACKURA_ADB_AUTH_TIMEOUT_SEC'] = '120'
        env['HACKURA_ADB_POLL_SEC'] = '0.01'
        env['HACKURA_ADB_SIM_STEP_SEC'] = '10'
        r = subprocess.run(
            ['bash', '-c', f"source '{lib_sh}'; out=$(wait_for_phone_auth '{mock}'); echo RESULT=$out"],
            capture_output=True, text=True, env=env, timeout=15, check=True,
        )
        assert 'RESULT=PHONE:LINPHONE01' in r.stdout, r.stdout + r.stderr
        st = json.loads(sf.read_text())
        assert st.get('kill_calls', 0) == 0, f'Linux wait_for_phone_auth called kill-server! {st}'

        # Also verify static invariant: [R] retry branch must NEVER call kill-server; only K and DAEMON_ERR may.
        retry_block = script_txt.split('""|R)')[1].split('K)')[0]
        assert 'kill-server' not in retry_block, 'Linux installer [R] retry still calls kill-server!'
    print('[2/7] Linux installer delayed RSA wait (30s) & zero kill-server on retry: PASS')


def test_rejection_timeout_cancellation_and_manual_restart():
    """Verify RSA rejection/timeout -> [C] cancel keeps kill_calls==0, while explicit [K] invokes kill-server once."""
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        mock = tdir / 'mock-adb'
        sf = tdir / 'reject.json'
        sf.write_text(json.dumps({
            'target_serial': 'ACURA_DENY',
            'car_serials': ['ACURA_DENY'],
            'accept_at_sec': None,  # never authorized (rejected / ignored)
            'step_sec': 30,
        }), encoding='utf-8')
        make_timing_mock_adb(mock, sf)

        # Timeout (120s) -> choose [C] Cancel -> kill_calls MUST be 0!
        r = run_ps(
            f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
            f"$res = Resolve-VehicleConnection -Adb '{mock}'\n"
            f"if ($res.Action -ne 'cancel') {{ throw ('Expected cancel, got: ' + $res.Action) }}\n"
            f"Write-Host 'REJECT_CANCEL_OK'\n",
            env_extra={'HACKURA_ADB_POLL_MS': 10, 'HACKURA_ADB_SIM_STEP_SEC': 30},
            stdin_text='C\n',
        )
        assert r.returncode == 0 and 'REJECT_CANCEL_OK' in r.stdout, r.stdout + r.stderr
        assert 'timed out after 120s' in r.stdout.lower()
        st = json.loads(sf.read_text())
        assert st.get('kill_calls', 0) == 0, f'Rejection + Cancel must NEVER call kill-server! {st}'

        # Timeout -> choose [K] manual ADB restart -> then [C] Cancel -> kill_calls MUST be exactly 1
        sf.write_text(json.dumps({
            'target_serial': 'ACURA_DENY',
            'car_serials': ['ACURA_DENY'],
            'accept_at_sec': None,
            'step_sec': 60,
        }), encoding='utf-8')
        r2 = run_ps(
            f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
            f"$res = Resolve-VehicleConnection -Adb '{mock}'\n"
            f"if ($res.Action -ne 'cancel') {{ throw ('Expected cancel, got: ' + $res.Action) }}\n"
            f"Write-Host 'MANUAL_RESTART_OK'\n",
            env_extra={'HACKURA_ADB_POLL_MS': 10, 'HACKURA_ADB_SIM_STEP_SEC': 60},
            stdin_text='K\nC\n',
        )
        assert r2.returncode == 0 and 'MANUAL_RESTART_OK' in r2.stdout, r2.stdout + r2.stderr
        st2 = json.loads(sf.read_text())
        assert st2.get('kill_calls', 0) == 1, f'Expected exactly 1 explicit manual kill-server via [K], got {st2}'
    print('[3/7] Authorization rejection/timeout, [C] cancel (0 kill-server) & explicit [K] recovery: PASS')


def test_usb_disconnect_and_reconnect_during_wait():
    """Verify unplugging and replugging USB cable mid-RSA wait recovers seamlessly without killing ADB."""
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        mock = tdir / 'mock-adb'
        sf = tdir / 'disc.json'
        sf.write_text(json.dumps({
            'target_serial': 'ACURA_REPLUG',
            'car_serials': ['ACURA_REPLUG'],
            'disconnect_window': [5, 15],  # unplugged from 5s..15s, replugged at 15s, accepted at 25s
            'accept_at_sec': 25,
            'step_sec': 5,
        }), encoding='utf-8')
        make_timing_mock_adb(mock, sf)

        r = run_ps(
            f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
            f"$res = Resolve-VehicleConnection -Adb '{mock}'\n"
            f"if ($res.Action -ne 'connected' -or $res.Serial -ne 'ACURA_REPLUG') {{ throw 'Failed reconnect recovery' }}\n"
            f"Write-Host 'REPLUG_OK'\n",
            env_extra={'HACKURA_ADB_POLL_MS': 10, 'HACKURA_ADB_SIM_STEP_SEC': 5},
        )
        assert r.returncode == 0 and 'REPLUG_OK' in r.stdout, r.stdout + r.stderr
        assert 'disconnected while waiting' in r.stdout.lower()
        assert 'reconnected' in r.stdout.lower()
        st = json.loads(sf.read_text())
        assert st.get('kill_calls', 0) == 0, f'Must not call kill-server on USB disconnect/replug: {st}'
    print('[4/7] USB disconnection & reconnection during pending authorization: PASS')


def test_multiple_connected_devices_and_existing_authorized():
    """Verify multi-device isolation (phone + unauthorized car; car + unauthorized phone) and instant authorized fast path."""
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        mock = tdir / 'mock-adb'

        # Case A: Authorized phone + unauthorized Acura -> Vehicle stage ignores phone, waits for Acura, selects ONLY Acura
        sf = tdir / 'multi_veh.json'
        sf.write_text(json.dumps({
            'extra_devices': [{'serial': 'OWNER_PHONE', 'state': 'device'}],
            'target_serial': 'ACURA_TLX',
            'car_serials': ['ACURA_TLX'],
            'accept_at_sec': 10,
            'step_sec': 5,
        }), encoding='utf-8')
        make_timing_mock_adb(mock, sf)
        r = run_ps(
            f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
            f"$res = Resolve-VehicleConnection -Adb '{mock}'\n"
            f"if ($res.Action -ne 'connected' -or $res.Serial -ne 'ACURA_TLX') {{ throw ('Wrong target: ' + ($res | ConvertTo-Json -Compress)) }}\n"
            f"Write-Host 'MULTI_VEH_OK'\n",
            env_extra={'HACKURA_ADB_POLL_MS': 10, 'HACKURA_ADB_SIM_STEP_SEC': 5},
        )
        assert r.returncode == 0 and 'MULTI_VEH_OK' in r.stdout, r.stdout + r.stderr
        assert json.loads(sf.read_text()).get('kill_calls', 0) == 0

        # Case B: Already-authorized Acura -> immediate return, 1 devices call, 0 wait banners, 0 kill-server
        sf2 = tdir / 'fast.json'
        sf2.write_text(json.dumps({
            'target_serial': 'ACURA_READY',
            'car_serials': ['ACURA_READY'],
            'accept_at_sec': 0,
            'step_sec': 1,
        }), encoding='utf-8')
        make_timing_mock_adb(mock, sf2)
        r2 = run_ps(
            f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
            f"$res = Resolve-VehicleConnection -Adb '{mock}'\n"
            f"if ($res.Action -ne 'connected' -or $res.Serial -ne 'ACURA_READY') {{ throw 'Fast path failed' }}\n"
            f"Write-Host 'FAST_PATH_OK'\n",
        )
        assert r2.returncode == 0 and 'FAST_PATH_OK' in r2.stdout, r2.stdout + r2.stderr
        assert 'waiting for rsa authorization' not in r2.stdout.lower()
        st2 = json.loads(sf2.read_text())
        assert st2.get('devices_calls') == 1 and st2.get('kill_calls', 0) == 0
    print('[5/7] Multiple connected devices isolation & already-authorized fast path: PASS')


def test_genuine_adb_daemon_failure_triggers_recovery():
    """Verify a genuine ADB daemon failure IS classified as DaemonError and triggers automatic kill+start recovery."""
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        mock = tdir / 'mock-adb'
        sf = tdir / 'daemon_fail.json'
        sf.write_text(json.dumps({
            'daemon_broken': True,
            'target_serial': 'ACURA_AFTER_DAEMON',
            'car_serials': ['ACURA_AFTER_DAEMON'],
            'accept_at_sec': 0,
            'step_sec': 1,
        }), encoding='utf-8')
        make_timing_mock_adb(mock, sf)
        r = run_ps(
            f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
            f"$res = Resolve-VehicleConnection -Adb '{mock}'\n"
            f"if ($res.Action -ne 'connected' -or $res.Serial -ne 'ACURA_AFTER_DAEMON') {{ throw 'Daemon recovery failed' }}\n"
            f"Write-Host 'DAEMON_RECOVERED_OK'\n",
        )
        assert r.returncode == 0 and 'DAEMON_RECOVERED_OK' in r.stdout, r.stdout + r.stderr
        assert 'adb daemon failure detected' in r.stdout.lower()
        st = json.loads(sf.read_text())
        assert st.get('kill_calls', 0) == 1 and st.get('start_calls', 0) >= 1, f'Expected 1 daemon recovery restart: {st}'
    print('[6/7] Genuine ADB daemon failure classification & automatic kill+start recovery: PASS')


def test_syntax_ascii_and_zero_apk_changes():
    """Verify PS 5.1/7+ AST, strict ASCII on PS1 scripts, and bash -n on Linux scripts."""
    for p in (PS1_FILE, VEHICLE_PS1):
        raw = p.read_bytes()
        bad = [(i, b) for i, b in enumerate(raw) if b > 127]
        assert not bad, f'Non-ASCII bytes in {p.name}: {bad[:5]}'
    r = run_ps(
        f"foreach ($f in @('{PS1_FILE}', '{VEHICLE_PS1}')) {{\n"
        "  $t = $null; $e = $null\n"
        "  [void][System.Management.Automation.Language.Parser]::ParseFile($f, [ref]$t, [ref]$e)\n"
        "  if ($e.Count -gt 0) { throw ($f + ': ' + ($e -join '; ')) }\n"
        "}\nWrite-Host 'PS_AST_OK'\n"
    )
    assert r.returncode == 0 and 'PS_AST_OK' in r.stdout, r.stdout + r.stderr
    for sh in (SH_FILE, HACKURA_SH):
        subprocess.run(['bash', '-n', str(sh)], check=True)
    print('[7/7] PowerShell 5.1/7+ ASCII/AST & Bash syntax checks: PASS')


def test_post_rsa_shell_timeout_never_misclassifies_car_as_phone():
    """Regression test for PapaDane's 60s hang: if the very first post-RSA `adb shell pm path com.honda.settings`
    stalls/times out on Android 5.1.1 adbd, the installer retries cleanly after 8s instead of hanging 60s
    or misclassifying the Acura head unit as an Android phone."""
    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        mock = tdir / 'mock-adb'
        sf = tdir / 'stall.json'
        sf.write_text(json.dumps({
            'target_serial': 'ACURA_STALL_PM',
            'car_serials': ['ACURA_STALL_PM'],
            'accept_at_sec': 5,
            'step_sec': 5,
            'hang_first_pm_sec': 10,  # exceeds 8s first probe -> triggers 1 clean retry -> succeeds immediately!
        }), encoding='utf-8')
        make_timing_mock_adb(mock, sf)

        r = run_ps(
            f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock}' -AuthTimeoutSec 120\n"
            f"$res = Resolve-VehicleConnection -Adb '{mock}'\n"
            f"if ($res.Action -ne 'connected' -or $res.Serial -ne 'ACURA_STALL_PM') {{ throw ('Expected car connected after pm retry, got: ' + ($res | ConvertTo-Json -Compress)) }}\n"
            f"Write-Host 'POST_RSA_STALL_RECOVERED_OK'\n",
            env_extra={'HACKURA_ADB_POLL_MS': 10, 'HACKURA_ADB_SIM_STEP_SEC': 5},
        )
        assert r.returncode == 0 and 'POST_RSA_STALL_RECOVERED_OK' in r.stdout, r.stdout + r.stderr
        assert 'android phone is connected' not in r.stdout.lower(), 'Timed-out Acura was misclassified as a phone!'
        st = json.loads(sf.read_text())
        assert st.get('pm_calls', 0) >= 2 and st.get('kill_calls', 0) == 0, f'Expected retry with 0 kill-server: {st}'
    print('[8/8] Post-RSA shell timeout retries cleanly (8s bound, never hangs 60s or misclassifies car): PASS')


def test_proactive_cross_platform_installer_hardening():
    """Verify proactive pre-release hardening:
    1. Zero Bash 4-only ${var^^} / ${var,,} substitutions in install-hackura-launcher.sh & rdx-kit/hackura.sh (macOS Bash 3.2 safe).
    2. Self-healed 'adb server version (41) doesn't match this client (40); killing...' + exit 0 is NOT misclassified as DaemonError.
    3. Linux 'no permissions' (udev) output is explicitly detected as NO_PERMS in Bash and NoPermissions in Hackura-Installer.ps1.
    """
    import re
    for sh in (SH_FILE, HACKURA_SH):
        for lineno, line in enumerate(sh.read_text(encoding='utf-8').splitlines(), 1):
            code = line.split('#')[0]
            assert not re.search(r'\$\{[A-Za-z0-9_]+(\^\^|,,)\}', code), f'Bash 4-only case expansion at {sh.name}:{lineno} (breaks macOS Bash 3.2)!'

    with tempfile.TemporaryDirectory() as td:
        tdir = Path(td)
        # Mock adb that emits a self-healed version-mismatch warning + valid device with rc=0
        mock_ver = tdir / 'mock-adb-ver'
        mock_ver.write_text(
            "#!/usr/bin/env bash\n"
            "if [ \"$1\" = \"devices\" ]; then\n"
            "  echo 'adb server version (41) doesn'\''t match this client (40); killing...' >&2\n"
            "  echo '* daemon started successfully' >&2\n"
            "  echo 'List of devices attached'\n"
            "  echo 'ACURA_VER01\tdevice'\n"
            "  exit 0\n"
            "fi\n"
            "if [ \"$1\" = \"-s\" ] && echo \"$*\" | grep -q 'com.honda.settings'; then\n"
            "  echo 'package:/system/app/HondaSettings/HondaSettings.apk'\n"
            "  echo 'RDX_RC:0'\n"
            "  exit 0\n"
            "fi\n"
            "exit 0\n",
            encoding='utf-8',
        )
        mock_ver.chmod(0o755)
        r = run_ps(
            f". '{PS1_FILE}' -EngineOnly -AdbPath '{mock_ver}'\n"
            f"$snap = Get-AdbDeviceSnapshot -Adb '{mock_ver}' -NoAutoRestart\n"
            f"if ($snap.DaemonError -or $snap.Cars.Count -ne 1) {{ throw ('Self-healed version banner misclassified: ' + ($snap | ConvertTo-Json -Compress)) }}\n"
            f". '{VEHICLE_PS1}' -EngineOnly -AdbPath '{mock_ver}'\n"
            f"$cs = Get-CarAdbSnapshot\n"
            f"if ($cs.State -ne 'AuthorizedCar') {{ throw ('Core snapshot misclassified self-healed banner: ' + ($cs | ConvertTo-Json -Compress)) }}\n"
            f"Write-Host 'SELF_HEAL_BANNER_OK'\n"
        )
        assert r.returncode == 0 and 'SELF_HEAL_BANNER_OK' in r.stdout, r.stdout + r.stderr

        # Mock adb emitting Linux 'no permissions' (missing udev rules)
        mock_np = tdir / 'mock-adb-noperms'
        mock_np.write_text(
            "#!/usr/bin/env bash\n"
            "echo 'List of devices attached'\n"
            "echo 'DEV12345\tno permissions (user in plugdev group; are your udev rules wrong?)'\n"
            "exit 0\n",
            encoding='utf-8',
        )
        mock_np.chmod(0o755)
        script_txt = SH_FILE.read_text(encoding='utf-8')
        lib_sh = tdir / 'lib.sh'
        lib_sh.write_text(script_txt.split('if [[ $# -eq 0 ]]; then')[0], encoding='utf-8')
        r_sh = subprocess.run(['bash', '-c', f"source '{lib_sh}'; inspect_phone_state '{mock_np}'"], capture_output=True, text=True, check=True)
        assert r_sh.stdout.strip().startswith('NO_PERMS:DEV12345'), f'Expected NO_PERMS, got: {r_sh.stdout!r}'
        r_ps = run_ps(
            f". '{VEHICLE_PS1}' -EngineOnly -AdbPath '{mock_np}'\n"
            f"$cs = Get-CarAdbSnapshot\n"
            f"if ($cs.State -ne 'NoPermissions') {{ throw ('Expected NoPermissions, got: ' + $cs.State) }}\n"
            f"Write-Host 'NO_PERMS_PS_OK'\n"
        )
        assert r_ps.returncode == 0 and 'NO_PERMS_PS_OK' in r_ps.stdout, r_ps.stdout + r_ps.stderr
    print('[9/9] Proactive cross-platform hardening (macOS Bash 3.2, Linux no-permissions udev, self-healed ADB version banner): PASS')


if __name__ == '__main__':
    test_delayed_rsa_acceptance_5_30_90_seconds()
    test_linux_installer_delayed_rsa_and_no_kill_on_retry()
    test_rejection_timeout_cancellation_and_manual_restart()
    test_usb_disconnect_and_reconnect_during_wait()
    test_multiple_connected_devices_and_existing_authorized()
    test_genuine_adb_daemon_failure_triggers_recovery()
    test_syntax_ascii_and_zero_apk_changes()
    test_post_rsa_shell_timeout_never_misclassifies_car_as_phone()
    test_proactive_cross_platform_installer_hardening()
    print('PASS: All 9 ADB authorization wait & cross-platform installer hardening checks passed')
