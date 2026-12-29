#!/usr/bin/env python3
"""Host-side regression tests for optional FCM HTTP v1 release push (OIDC, phone-app ONLY):
- FcmReleasePolicy evaluation, version relevance, user opt-out, and dedup against AppUpdater polling
- OIDC workflow security hygiene (zero permanent keys, triple trigger including workflow_call)
- Strict phone-app isolation (zero FCM dependencies in vehicle rdx-kit)
- Zero credentials committed in git
"""
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
JDK_BIN = ROOT / "rdx-kit/prereqs/jdk17/bin"
JAVAC = str(JDK_BIN / "javac") if (JDK_BIN / "javac").exists() else (shutil.which("javac") or "javac")
JAVA = str(JDK_BIN / "java") if (JDK_BIN / "java").exists() else (shutil.which("java") or "java")
PHONE_SRC = ROOT / "phone-app/src/com/ysk/hackuracast"

HARNESS = r"""
package com.ysk.hackuracast;

public class FcmPolicyHarness {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) {
        // 1. User disabled push -> never notify
        FcmReleasePolicy.Decision d1 = FcmReleasePolicy.evaluate(
            false, "hackura_release", "v5.6.23-mirror49", "5.6.23", 49, "5.6.22", 48, "", "");
        check(!d1.shouldNotify && "disabled_by_user".equals(d1.reason), "disabled push must not notify");

        // 2. Ignored type -> never notify
        FcmReleasePolicy.Decision d2 = FcmReleasePolicy.evaluate(
            true, "marketing_spam", "v5.6.23-mirror49", "5.6.23", 49, "5.6.22", 48, "", "");
        check(!d2.shouldNotify && "ignored_type".equals(d2.reason), "unknown type must be ignored");

        // 3. Already up to date -> never notify
        FcmReleasePolicy.Decision d3 = FcmReleasePolicy.evaluate(
            true, "hackura_release", "v5.6.22-mirror48", "5.6.22", 48, "5.6.22", 48, "", "");
        check(!d3.shouldNotify && "already_up_to_date".equals(d3.reason), "already current must not notify");

        // 4. Both phone & vehicle behind -> notify with unified dedup key
        FcmReleasePolicy.Decision d4 = FcmReleasePolicy.evaluate(
            true, "hackura_release", "v5.6.23-mirror49", "5.6.23", 49, "5.6.22", 48, "", "");
        check(d4.shouldNotify && d4.hasPhoneUpdate && d4.hasVehicleUpdate, "both updates should notify");
        check("5.6.23/m49".equals(d4.dedupKey), "expected unified dedup key 5.6.23/m49, got " + d4.dedupKey);

        // 5. Duplicate tag -> suppressed
        FcmReleasePolicy.Decision d5 = FcmReleasePolicy.evaluate(
            true, "hackura_release", "v5.6.23-mirror49", "5.6.23", 49, "5.6.22", 48, "", "v5.6.23-mirror49");
        check(!d5.shouldNotify && "duplicate_tag".equals(d5.reason), "duplicate tag must be suppressed");

        // 6. Already notified by 2-hour AppUpdater polling (same notified_key) -> suppressed (ZERO duplicates!)
        FcmReleasePolicy.Decision d6 = FcmReleasePolicy.evaluate(
            true, "hackura_release", "v5.6.23-mirror49", "5.6.23", 49, "5.6.22", 48, "5.6.23/m49", "");
        check(!d6.shouldNotify && "duplicate_key".equals(d6.reason), "polling-already-notified key must suppress FCM duplicate");

        // 7. Phone-only update (car not yet connected: installedVeh=0) -> notifies cleanly
        FcmReleasePolicy.Decision d7 = FcmReleasePolicy.evaluate(
            true, "hackura_release", "v5.6.23-mirror48", "5.6.23", 48, "5.6.22", 0, "", "");
        check(d7.shouldNotify && d7.hasPhoneUpdate && !d7.hasVehicleUpdate && "5.6.23/m0".equals(d7.dedupKey),
            "phone-only update should notify with /m0");

        // 8. Vehicle-only update (phone already current, car behind) -> notifies cleanly
        FcmReleasePolicy.Decision d8 = FcmReleasePolicy.evaluate(
            true, "hackura_release", "v5.6.22-mirror49", "5.6.22", 49, "5.6.22", 48, "", "");
        check(d8.shouldNotify && !d8.hasPhoneUpdate && d8.hasVehicleUpdate && "-/m49".equals(d8.dedupKey),
            "vehicle-only update should notify with -/m49");

        System.out.println("FCM_POLICY_HARNESS_OK");
    }
}
"""


def main() -> int:
    # 1. Host JVM policy & dedup verification
    updater_txt = (PHONE_SRC / "AppUpdater.java").read_text(encoding="utf-8")
    newer_fn = re.search(r"    static boolean newer\(.*?\n    }\n", updater_txt, re.S).group(0)
    with tempfile.TemporaryDirectory() as td:
        tmp = pathlib.Path(td)
        stub = tmp / "AppUpdater.java"
        stub.write_text("package com.ysk.hackuracast;\nfinal class AppUpdater {\n" + newer_fn + "}\n", encoding="utf-8")
        harness = tmp / "FcmPolicyHarness.java"
        harness.write_text(HARNESS, encoding="utf-8")
        srcs = [str(PHONE_SRC / "FcmReleasePolicy.java"), str(stub), str(harness)]
        cp = subprocess.run([JAVAC, "-d", str(tmp)] + srcs, capture_output=True, text=True)
        if cp.returncode != 0:
            print("javac failed:\n", cp.stderr)
            return 1
        run = subprocess.run([JAVA, "-cp", str(tmp), "com.ysk.hackuracast.FcmPolicyHarness"], capture_output=True, text=True)
        if run.returncode != 0 or "FCM_POLICY_HARNESS_OK" not in run.stdout:
            print("Harness failed:\n", run.stdout, run.stderr)
            return 1
        print("[OK] FcmReleasePolicy dedup & user preference logic passed.")

    # 2. GitHub Actions OIDC workflow security checks
    wf = (ROOT / ".github/workflows/release-notify.yml").read_text(encoding="utf-8")
    assert "google-github-actions/auth@v2" in wf and "workload_identity_provider:" in wf, "OIDC WIF missing"
    assert "id-token: write" in wf and "create_credentials_file: false" in wf, "OIDC id-token or memory-only guard missing"
    assert "release:" in wf and "workflow_call:" in wf and "workflow_dispatch:" in wf, "Must support release + workflow_call + workflow_dispatch"
    assert "BEGIN PRIVATE KEY" not in wf and "SERVICE_ACCOUNT_JSON" not in wf, "Permanent SA key detected in workflow!"
    print("[OK] GitHub Actions OIDC workflow hygiene verified.")

    # 3. Strict phone-app-only isolation + zero credentials in git
    veh_dir = ROOT / "rdx-kit/app-source/usb-helper/source"
    for p in veh_dir.rglob("*.java"):
        txt = p.read_text(encoding="utf-8", errors="ignore")
        assert "com.google.firebase" not in txt, f"Firebase leaked into vehicle APK source: {p}"

    gi = (ROOT / ".gitignore").read_text(encoding="utf-8")
    assert "phone-app/fcm-client.properties" in gi and "google-services.json" in gi, "FCM client config must be gitignored"
    tracked = subprocess.check_output(["git", "-C", str(ROOT), "ls-files"], text=True)
    for forbidden in ("fcm-client.properties", "google-services.json"):
        assert forbidden not in tracked, f"Credential file tracked in git: {forbidden}"

    # 4. Phone app user toggle & shared dedup channel check
    main_txt = (PHONE_SRC / "MainActivity.java").read_text(encoding="utf-8")
    assert "Instant release push alerts" in main_txt and "FcmPushManager.setPushEnabled" in main_txt, "User toggle missing in MainActivity"
    assert "FcmPushManager.initAndSync" in main_txt, "FcmPushManager startup sync missing"
    assert "FcmReleasePolicy.dedupKey" in updater_txt, "AppUpdater must share dedupKey with FCM"

    print("[OK] Phone-app-only FCM isolation, user toggle, and zero-secret git hygiene verified.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
