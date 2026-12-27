"""Regression tests for persistent per-owner vehicle APK signing, migration, conflict detection, and non-consecutive updates."""
import os
import re
import shutil
import stat
import subprocess
import tempfile
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
installer = root / 'rdx-kit/installer/Hackura-Installer.ps1'


def find_pwsh():
    cand = root / 'rdx-kit/prereqs/pwsh/pwsh'
    if cand.is_file() and os.access(cand, os.X_OK):
        return str(cand)
    p = shutil.which('pwsh')
    assert p, 'pwsh is required for signing persistence tests'
    return p


def find_jdk17():
    for cand in [root / 'rdx-kit/prereqs/jdk17', Path(os.environ.get('JAVA_HOME', ''))]:
        if cand and (cand / 'bin/keytool').is_file():
            return str(cand)
    kt = shutil.which('keytool')
    assert kt, 'JDK 17 keytool is required for signing persistence tests'
    return str(Path(kt).resolve().parent.parent)


def find_sdk():
    cand = root / 'rdx-kit/prereqs/android-sdk'
    return str(cand) if (cand / 'build-tools').is_dir() else ''


PWSH = find_pwsh()
JDK = find_jdk17()
SDK = find_sdk()


def make_keystore(key_dir: Path, password: str, cn: str):
    key_dir.mkdir(parents=True, exist_ok=True)
    ks = key_dir / 'owner-signing.p12'
    pf = key_dir / 'owner-signing.pass'
    pf.write_text(password, encoding='ascii')
    subprocess.run([
        f'{JDK}/bin/keytool', '-genkeypair', '-alias', 'hackura-owner',
        '-keyalg', 'RSA', '-keysize', '2048', '-validity', '365', '-storetype', 'PKCS12',
        '-keystore', str(ks), '-storepass', password, '-keypass', password,
        '-dname', f'CN={cn}, OU=Test, O=Hackura'
    ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def make_signed_apk(out_apk: Path, key_dir: Path, label: str):
    """Creates a minimal real v1/v2-signed APK fixture using jarsigner (and apksigner when SDK is present)."""
    unsigned = out_apk.with_suffix('.unsigned.apk')
    with zipfile.ZipFile(unsigned, 'w') as zf:
        zf.writestr('AndroidManifest.xml', f'dummy-{label}'.encode('utf-8'))
        zf.writestr('classes.dex', b'dex\n035\x00' + label.encode('utf-8'))
    ks = key_dir / 'owner-signing.p12'
    pw = (key_dir / 'owner-signing.pass').read_text(encoding='ascii').strip()
    apksigner = None
    if SDK:
        for p in sorted((Path(SDK) / 'build-tools').glob('*/lib/apksigner.jar')):
            apksigner = p
            break
    if apksigner:
        subprocess.run([
            f'{JDK}/bin/java', '-jar', str(apksigner), 'sign',
            '--ks', str(ks), '--ks-key-alias', 'hackura-owner', '--ks-pass', f'pass:{pw}',
            '--min-sdk-version', '21', '--v1-signing-enabled', 'true', '--v2-signing-enabled', 'true',
            '--v3-signing-enabled', 'false', '--out', str(out_apk), str(unsigned)
        ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    else:
        shutil.copyfile(unsigned, out_apk)
        subprocess.run([
            f'{JDK}/bin/jarsigner', '-keystore', str(ks), '-storetype', 'PKCS12',
            '-storepass', pw, '-keypass', pw, str(out_apk), 'hackura-owner'
        ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    unsigned.unlink(missing_ok=True)


def run_ps(body: str, extra_env=None):
    env = os.environ.copy()
    env['NO_COLOR'] = '1'
    if extra_env:
        env.update(extra_env)
    script = f"""
$ErrorActionPreference = 'Stop'
if ($PSStyle) {{ $PSStyle.OutputRendering = 'PlainText' }}
. '{installer}' -EngineOnly
{body}
"""
    return subprocess.run([PWSH, '-NoLogo', '-NoProfile', '-Command', script],
                          capture_output=True, text=True, env=env)


def norm_ps_err(r):
    raw = re.sub(r'\x1b\[[0-9;]*[A-Za-z]', '', r.stdout + '\n' + r.stderr)
    return re.sub(r'\s*\|\s*|\s+', ' ', raw)


with tempfile.TemporaryDirectory() as tmp:
    t = Path(tmp)

    # Prepare two distinct real RSA-2048 keystores (Key A = original mirror26 key, Key B = conflicting key)
    key_a_src = t / 'src-key-a'
    key_b_src = t / 'src-key-b'
    make_keystore(key_a_src, 'pass-alpha-123456', 'Hackura Owner A')
    make_keystore(key_b_src, 'pass-bravo-654321', 'Hackura Owner B')

    # Real signed APKs: mirror26 (Key A), mirror31 (Key A), mirror31-bad (Key B)
    apk_m26_a = t / 'car-mirror26-keyA.apk'
    apk_m31_a = t / 'staged-mirror31-keyA.apk'
    apk_m31_b = t / 'staged-mirror31-keyB.apk'
    make_signed_apk(apk_m26_a, key_a_src, 'mirror26')
    make_signed_apk(apk_m31_a, key_a_src, 'mirror31')
    make_signed_apk(apk_m31_b, key_b_src, 'mirror31-bad')

    # Mock adb script returning a single car with apk_m26_a installed (and verifying uninstall is NEVER invoked!)
    adb_log = t / 'adb-calls.log'
    mock_adb = t / 'mock-adb.sh'
    mock_adb.write_text(f"""#!/usr/bin/env bash
echo "$*" >> "{adb_log}"
if [[ "$*" == *"uninstall"* ]]; then
  echo "FORBIDDEN_UNINSTALL_CALLED" >&2
  exit 99
fi
if [[ "$1" == "devices" ]]; then
  echo "List of devices attached"
  echo "RDXTEST01\tdevice"
  exit 0
fi
if [[ "$3" == "pull" ]]; then
  cp "{apk_m26_a}" "$5"
  exit 0
fi
if [[ "$3" == "shell" ]]; then
  cmd="$4"
  if [[ "$cmd" == *"pm path com.honda.settings"* ]]; then
    echo "package:/system/priv-app/HondaSettings.apk"
    echo "RDX_RC:0"
    exit 0
  fi
  if [[ "$cmd" == *"pm path com.rdx.fullscreen.usbhelper"* ]]; then
    echo "package:/data/app/com.rdx.fullscreen.usbhelper-1/base.apk"
    echo "RDX_RC:0"
    exit 0
  fi
  echo "RDX_RC:0"
  exit 0
fi
exit 0
""", encoding='utf-8')
    mock_adb.chmod(0o755)

    # Extract real SHA-256 certs for Key A, Key B, and pulled car APK via Hackura-Installer.ps1 helpers
    r_certs = run_ps(f"""
$Rdx.Adb = '{mock_adb}'
$Rdx.Serial = 'RDXTEST01'
$shaA = Get-KeystoreCertSha256 '{key_a_src}' '{JDK}'
$shaB = Get-KeystoreCertSha256 '{key_b_src}' '{JDK}'
$apkA = Get-ApkCertSha256 '{apk_m31_a}' '{JDK}' '{SDK}'
$apkB = Get-ApkCertSha256 '{apk_m31_b}' '{JDK}' '{SDK}'
$carA = Get-InstalledApkCertSha256 '{JDK}' '{SDK}'
Write-Output "SHA_A=$shaA"
Write-Output "SHA_B=$shaB"
Write-Output "APK_A=$apkA"
Write-Output "APK_B=$apkB"
Write-Output "CAR_A=$carA"
""")
    assert r_certs.returncode == 0, f"Cert helper failed: {r_certs.stdout}\n{r_certs.stderr}"
    kv = dict(line.split('=', 1) for line in r_certs.stdout.splitlines() if '=' in line)
    sha_a, sha_b = kv['SHA_A'], kv['SHA_B']
    assert len(sha_a) == 64 and len(sha_b) == 64 and sha_a != sha_b, kv
    assert kv['APK_A'] == sha_a and kv['APK_B'] == sha_b and kv['CAR_A'] == sha_a, kv

    # Case 1: Fresh install (no car APK, no keys anywhere) -> selects persistent dir outside kit, IsNew=True
    p1 = t / 'case1-persistent'
    l1 = t / 'case1-kit/owner-key'
    r1 = run_ps(f"""
$res = Resolve-OwnerKeyForCar '{l1}' '{p1}' '' '{JDK}' '{SDK}' $false
Write-Output "DIR=$($res.KeyDir)|NEW=$($res.IsNew)|MIG=$($res.Migrated)"
""")
    assert r1.returncode == 0, r1.stdout + r1.stderr
    assert f'DIR={p1}|NEW=True|MIG=False' in r1.stdout, r1.stdout
    assert p1.is_dir() and (stat.S_IMODE(p1.stat().st_mode) & 0o077) == 0, 'Persistent key dir must be chmod 700'

    # Case 2 & 3: Consecutive (m30->m31) AND non-consecutive jump (m26->m31) from a brand-new ZIP folder
    p2 = t / 'case2-persistent'
    shutil.copytree(key_a_src, p2)
    l2_new_zip = t / 'new-release-mirror31/rdx-kit/owner-key'  # does not exist!
    r2 = run_ps(f"""
$res = Resolve-OwnerKeyForCar '{l2_new_zip}' '{p2}' '{sha_a}' '{JDK}' '{SDK}' $true
Write-Output "DIR=$($res.KeyDir)|SHA=$($res.CertSha256)|NEW=$($res.IsNew)|MIG=$($res.Migrated)"
""")
    assert r2.returncode == 0, r2.stdout + r2.stderr
    assert f'DIR={p2}|SHA={sha_a}|NEW=False|MIG=False' in r2.stdout, r2.stdout
    assert (stat.S_IMODE((p2 / 'owner-signing.p12').stat().st_mode) & 0o077) == 0, 'Keystore must be chmod 600'

    # Case 4: Automatic unambiguous legacy migration (only legacy mirror26 key exists, matches car APK)
    p4 = t / 'case4-persistent'
    l4 = t / 'case4-legacy/owner-key'
    shutil.copytree(key_a_src, l4)
    r4 = run_ps(f"""
$res = Resolve-OwnerKeyForCar '{l4}' '{p4}' '{sha_a}' '{JDK}' '{SDK}' $true
Write-Output "DIR=$($res.KeyDir)|SHA=$($res.CertSha256)|MIG=$($res.Migrated)"
""")
    assert r4.returncode == 0, r4.stdout + r4.stderr
    assert f'DIR={p4}|SHA={sha_a}|MIG=True' in r4.stdout, r4.stdout
    assert (p4 / 'owner-signing.p12').is_file() and (p4 / 'owner-signing.pass').is_file()
    assert (stat.S_IMODE((p4 / 'owner-signing.pass').stat().st_mode) & 0o077) == 0

    # Case 5: Mismatched legacy key refused (must NOT migrate wrong key into persistent dir!)
    p5 = t / 'case5-persistent'
    l5 = t / 'case5-legacy-wrong/owner-key'
    shutil.copytree(key_b_src, l5)
    r5 = run_ps(f"Resolve-OwnerKeyForCar '{l5}' '{p5}' '{sha_a}' '{JDK}' '{SDK}' $true")
    assert r5.returncode != 0, 'Mismatched legacy key must fail'
    assert 'Signature mismatch' in norm_ps_err(r5)
    assert not (p5 / 'owner-signing.p12').exists(), 'Wrong legacy key must never be migrated'

    # Case 6: Multi-keystore conflict detection (persistent=Key A, legacy=Key B, car=Key A) -> MUST STOP & report both!
    p6 = t / 'case6-persistent'
    l6 = t / 'case6-legacy-conflict/owner-key'
    shutil.copytree(key_a_src, p6)
    shutil.copytree(key_b_src, l6)
    r6 = run_ps(f"Resolve-OwnerKeyForCar '{l6}' '{p6}' '{sha_a}' '{JDK}' '{SDK}' $true")
    assert r6.returncode != 0, 'Multi-keystore conflict must fail cleanly'
    msg6 = norm_ps_err(r6)
    assert 'Keystore conflict detected' in msg6 and sha_a in msg6 and sha_b in msg6 and 'MATCHES INSTALLED CAR APK' in msg6, msg6

    # Case 7: Lost key when Hackura is already installed on car -> MUST STOP, NEVER generate a new key, NEVER uninstall!
    p7 = t / 'case7-empty-persistent'
    l7 = t / 'case7-empty-legacy'
    r7 = run_ps(f"Resolve-OwnerKeyForCar '{l7}' '{p7}' '{sha_a}' '{JDK}' '{SDK}' $true")
    assert r7.returncode != 0, 'Lost key on installed car must fail'
    msg7 = norm_ps_err(r7)
    assert 'no owner signing key was found' in msg7 and sha_a in msg7 and 'Option A' in msg7 and 'Option B' in msg7, msg7
    assert not (p7 / 'owner-signing.p12').exists(), 'Must NEVER silently generate a new key when Hackura is installed'

    # Case 8: Incompatible persistent key (persistent=Key B, car=Key A) -> fails cleanly, NEVER uninstalls!
    p8 = t / 'case8-wrong-persistent'
    shutil.copytree(key_b_src, p8)
    r8 = run_ps(f"Resolve-OwnerKeyForCar '{t}/none' '{p8}' '{sha_a}' '{JDK}' '{SDK}' $true")
    assert r8.returncode != 0, 'Incompatible persistent key must fail'
    msg8 = norm_ps_err(r8)
    assert 'Signature mismatch' in msg8 and sha_a in msg8 and sha_b in msg8, msg8

    # Case 9: Exact affected-user ZIP reproduction (car has mirror26 from old-zip/rdx-kit/owner-key,
    # user extracts brand-new mirror32 ZIP into a separate clean directory -> refuses silent keygen & uninstall;
    # then once user copies old owner-key into persistent dir, new ZIP folder upgrades cleanly!)
    p9 = t / 'case9-persistent'
    zip_old_key = t / 'Hackura-mirror26/rdx-kit/owner-key'
    zip_new_key = t / 'Hackura-mirror32/rdx-kit/owner-key'  # does not exist in new ZIP
    shutil.copytree(key_a_src, zip_old_key)
    r9_blocked = run_ps(f"Resolve-OwnerKeyForCar '{zip_new_key}' '{p9}' '{sha_a}' '{JDK}' '{SDK}' $true")
    assert r9_blocked.returncode != 0, 'Fresh ZIP folder without migrated key must stop cleanly'
    assert 'no owner signing key was found' in norm_ps_err(r9_blocked)
    assert not (p9 / 'owner-signing.p12').exists() and not (zip_new_key / 'owner-signing.p12').exists()
    shutil.copytree(zip_old_key, p9)
    r9_ok = run_ps(f"""
$res = Resolve-OwnerKeyForCar '{zip_new_key}' '{p9}' '{sha_a}' '{JDK}' '{SDK}' $true
Write-Output "DIR=$($res.KeyDir)|SHA=$($res.CertSha256)|NEW=$($res.IsNew)"
""")
    assert r9_ok.returncode == 0 and f'DIR={p9}|SHA={sha_a}|NEW=False' in r9_ok.stdout, r9_ok.stdout

    # Case 10: Two consecutive brand-new ZIP folders (v5.6.4/mirror32 -> future mirror35)
    # Install from zip-m32 stores key in persistent dir; brand-new zip-m35 upgrades seamlessly with zero local key!
    p10 = t / 'case10-persistent'
    r10_first = run_ps(f"$res = Resolve-OwnerKeyForCar '{t}/zip-m32/rdx-kit/owner-key' '{p10}' '' '{JDK}' '{SDK}' $false; Write-Output $res.KeyDir")
    assert r10_first.returncode == 0 and str(p10) in r10_first.stdout
    shutil.copy2(key_a_src / 'owner-signing.p12', p10 / 'owner-signing.p12')
    shutil.copy2(key_a_src / 'owner-signing.pass', p10 / 'owner-signing.pass')
    r10_second = run_ps(f"""
$res = Resolve-OwnerKeyForCar '{t}/zip-m35/rdx-kit/owner-key' '{p10}' '{sha_a}' '{JDK}' '{SDK}' $true
Write-Output "DIR=$($res.KeyDir)|SHA=$($res.CertSha256)|NEW=$($res.IsNew)|MIG=$($res.Migrated)"
""")
    assert r10_second.returncode == 0 and f'DIR={p10}|SHA={sha_a}|NEW=False|MIG=False' in r10_second.stdout, r10_second.stdout

    # Case 11: Git pull in-place upgrade (existing repo with rdx-kit/owner-key auto-migrates to persistent dir
    # and subsequent git pull upgrades keep using persistent dir with matching cert)
    p11 = t / 'case11-persistent'
    git_repo_key = t / 'git-clone/rdx-kit/owner-key'
    shutil.copytree(key_a_src, git_repo_key)
    r11_mig = run_ps(f"""
$res = Resolve-OwnerKeyForCar '{git_repo_key}' '{p11}' '{sha_a}' '{JDK}' '{SDK}' $true
Write-Output "MIG=$($res.Migrated)|SHA=$($res.CertSha256)"
""")
    assert r11_mig.returncode == 0 and f'MIG=True|SHA={sha_a}' in r11_mig.stdout, r11_mig.stdout
    r11_next = run_ps(f"""
$res = Resolve-OwnerKeyForCar '{git_repo_key}' '{p11}' '{sha_a}' '{JDK}' '{SDK}' $true
Write-Output "MIG=$($res.Migrated)|SHA=$($res.CertSha256)"
""")
    assert r11_next.returncode == 0 and f'MIG=False|SHA={sha_a}' in r11_next.stdout, r11_next.stdout

    # Verify Get-PersistentOwnerKeyDir honors HACKURA_OWNER_KEY_DIR override cleanly
    r_env = run_ps("Write-Output (Get-PersistentOwnerKeyDir)", extra_env={'HACKURA_OWNER_KEY_DIR': str(t / 'custom-override')})
    assert r_env.returncode == 0 and str(t / 'custom-override') in r_env.stdout, r_env.stdout

    # Verify mock adb NEVER saw an uninstall command
    if adb_log.exists():
        assert 'uninstall' not in adb_log.read_text(), 'Installer must NEVER invoke uninstall automatically!'

print('PASS: signing persistence (11 cases: fresh, consecutive, m26->m32 ZIP jump, two-ZIP flow, git pull migration, mismatch guard, multi-key conflict, lost-key guard, chmod 700/600)')
