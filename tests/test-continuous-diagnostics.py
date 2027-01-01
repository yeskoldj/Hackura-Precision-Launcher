#!/usr/bin/env python3
"""
Comprehensive host verification & stress tests for Hackura Continuous Diagnostic Recording:
1. Default OFF setting & 16 / 32 / 64 MB storage limit validation.
2. Strict privacy sanitizer (blocks notification/message bodies, credentials, PII, MACs, emails, serials).
3. Unexpected ignition shutdown crash recovery (.log.active partial-line trim + atomic finalize).
4. Rotating storage limit enforcement (deletes oldest finalized segments, preserves active, prunes stale incidents).
5. Remaining recording duration calculation & JSON status payload generation.
6. Compressed ZIP export (latest / all / session / incident pre+post context) with SHA-256 & defense-in-depth sanitization.
7. Source wiring invariants (FreezeRecorder T280, PersistentBootService, manual Save Diagnostic Logs preserved,
   authenticated Wi-Fi TCP 5299 framing parity, DiagExportProvider security, API 22 compliance).
"""
import os
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VEH_SRC = ROOT / "rdx-kit" / "app-source" / "usb-helper" / "source" / "com" / "rdx" / "fullscreen" / "usbhelper"
PHONE_SRC = ROOT / "phone-app" / "src" / "com" / "ysk" / "hackuracast"


def find_jdk():
    for c in (
        ROOT / "rdx-kit" / "prereqs" / "jdk17",
        Path.home() / "Projects" / "Hackura-Precision-Launcher" / "rdx-kit" / "prereqs" / "jdk17",
        Path(os.environ.get("JAVA_HOME", "")) if os.environ.get("JAVA_HOME") else None,
    ):
        if c and (c / "bin" / "javac").is_file():
            return c
    raise RuntimeError("JDK 17 not found")


HARNESS = r"""
package com.rdx.fullscreen.usbhelper;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

public final class DiagRecorderHostHarness {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    static byte[] readAll(java.io.InputStream is) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    static void writeStr(File f, String s) throws Exception {
        FileOutputStream fos = new FileOutputStream(f);
        try { fos.write(s.getBytes(StandardCharsets.UTF_8)); } finally { fos.close(); }
    }

    static void testLimitsAndDuration() {
        check(DiagRecorderLogic.validStorageMb(16) == 16, "16 valid");
        check(DiagRecorderLogic.validStorageMb(32) == 32, "32 valid");
        check(DiagRecorderLogic.validStorageMb(64) == 64, "64 valid");
        check(DiagRecorderLogic.validStorageMb(99) == 32, "invalid falls back to 32");
        check(DiagRecorderLogic.nextStorageMb(16) == 32, "16->32");
        check(DiagRecorderLogic.nextStorageMb(32) == 64, "32->64");
        check(DiagRecorderLogic.nextStorageMb(64) == 16, "64->16");

        long mins = DiagRecorderLogic.estimateRemainingMinutes(0L, 32L * 1024L * 1024L, 0.0);
        check(mins > 600L, "Expected >10h default estimate for 32 MB, got " + mins);
        check("Rotating".equals(DiagRecorderLogic.formatDurationMinutes(0L)), "0 mins -> Rotating");
        check("~45m".equals(DiagRecorderLogic.formatDurationMinutes(45L)), "45m format");
        check("~2h 15m".equals(DiagRecorderLogic.formatDurationMinutes(135L)), "2h 15m format");
        System.out.println("PASS: testLimitsAndDuration");
    }

    static void testPrivacySanitizer() {
        // Blocked lines must return null completely
        check(DiagRecorderLogic.sanitizeLine("NotificationManager: android.text=Hey meet me at 5") == null, "Block NotificationManager");
        check(DiagRecorderLogic.sanitizeLine("SmsMessage messageBody=Your OTP is 123456") == null, "Block SMS body");
        check(DiagRecorderLogic.sanitizeLine("Set-Cookie: session=abc123") == null, "Block Cookie");
        check(DiagRecorderLogic.sanitizeLine("Authorization: Bearer secret_jwt_token_value") == null, "Block Authorization");
        check(DiagRecorderLogic.sanitizeLine("NotificationRecord android.bigText=Private chat") == null, "Block bigText");

        // Redacted PII/credentials inside legitimate diagnostic lines (both KV and standalone patterns)
        String clean = DiagRecorderLogic.sanitizeLine(
            "RDX.USB: attach phoneSerial=R5CX1234567 mac=AA:BB:CC:DD:EE:FF peer 11:22:33:44:55:66 ssid=MyHomeWifi email=user@example.com phone=555-867-5309 token=xyz987 imei=1234567890123456 id 9876543210987654");
        check(clean != null, "Legit diagnostic line kept");
        check(!clean.contains("R5CX1234567") && clean.contains("phoneSerial=<REDACTED>"), "phoneSerial redacted: " + clean);
        check(!clean.contains("AA:BB:CC:DD:EE:FF") && clean.contains("mac=<REDACTED>"), "KV MAC redacted: " + clean);
        check(!clean.contains("11:22:33:44:55:66") && clean.contains("<MAC>"), "Standalone MAC redacted: " + clean);
        check(!clean.contains("MyHomeWifi") && clean.contains("ssid=<REDACTED>"), "SSID redacted: " + clean);
        check(!clean.contains("user@example.com") && clean.contains("<EMAIL>"), "Email redacted: " + clean);
        check(!clean.contains("555-867-5309") && clean.contains("<PHONE>"), "Phone redacted: " + clean);
        check(!clean.contains("xyz987") && clean.contains("token=<REDACTED>"), "Token redacted: " + clean);
        check(!clean.contains("1234567890123456") && clean.contains("imei=<REDACTED>"), "IMEI redacted: " + clean);
        check(!clean.contains("9876543210987654") && clean.contains("<ID>"), "Standalone numeric ID redacted: " + clean);

        // Normal technical telemetry preserved verbatim
        String ok = DiagRecorderLogic.sanitizeLine("12:00:01.123 [SYS_HB] cpu=38% memAvail=240/1024MB wifiDrops+=0 tcpRetrans+=2");
        check(ok != null && ok.contains("cpu=38%") && ok.contains("tcpRetrans+=2"), "Telemetry preserved");
        System.out.println("PASS: testPrivacySanitizer");
    }

    static void testCpuTop() throws Exception {
        String stat = "42 (Binder 1 (x)) S 1 1 1 0 -1 0 0 0 0 0 300 50 0 0 20 0 1 0";
        check(CpuTop.ticks(stat) == 350L, "utime plus stime");
        check("Binder_1_(x)".equals(CpuTop.name(stat)), "Name with spaces and parentheses");
        check(CpuTop.ticks(null) == -1L && CpuTop.ticks("42 (x) S 1") == -1L, "Bad stat is ignored");
        check(CpuTop.total("cpu  10 0 5 80 5 0 0 0 7 0") == 100L, "Guest time is not counted twice");
        File proc = Files.createTempDirectory("hackura-cpu-").toFile();
        Files.write(new File(proc, "stat").toPath(), "cpu  0 0 0 1000 0 0 0 0\n".getBytes("UTF-8"));
        String[] pids = {"7", "8"};
        for (String id : pids) {
            new File(proc, id).mkdir();
            Files.write(new File(proc, id + "/stat").toPath(), (id + " (short) S 1 1 1 0 -1 0 0 0 0 0 0 0 0 0").getBytes("UTF-8"));
        }
        Files.write(new File(proc, "8/cmdline").toPath(), "com.example.navigation\u0000".getBytes("UTF-8"));
        CpuTop top = new CpuTop(proc.getPath(), proc.getPath() + "/stat");
        check(top.sample(5).isEmpty(), "First reading has nothing to compare with");
        Files.write(new File(proc, "stat").toPath(), "cpu  500 0 0 1500 0 0 0 0\n".getBytes("UTF-8"));
        Files.write(new File(proc, "7/stat").toPath(), "7 (short) S 1 1 1 0 -1 0 0 0 0 0 50 50 0 0".getBytes("UTF-8"));
        Files.write(new File(proc, "8/stat").toPath(), "8 (short) S 1 1 1 0 -1 0 0 0 0 0 400 0 0 0".getBytes("UTF-8"));
        String out = top.sample(5);
        check(out.equals("com.example.navigation=40.0% short=10.0% procs=2"), "Largest first with full name: " + out);
        check(out.equals(DiagRecorderLogic.sanitizeLine(out)), "The privacy filter keeps it whole");
        File task = new File(proc, "task");
        new File(task, "9").mkdirs();
        Files.write(new File(task, "9/cmdline").toPath(), "com.example.navigation".getBytes("UTF-8"));
        Files.write(new File(task, "9/stat").toPath(), "9 (RDX-GAL-read) S 1 1 1 0 -1 0 0 0 0 0 0 0 0 0".getBytes("UTF-8"));
        CpuTop threads = new CpuTop(task.getPath(), proc.getPath() + "/stat");
        threads.sample(5);
        Files.write(new File(proc, "stat").toPath(), "cpu  1000 0 0 2000 0 0 0 0\n".getBytes("UTF-8"));
        Files.write(new File(task, "9/stat").toPath(), "9 (RDX-GAL-read) S 1 1 1 0 -1 0 0 0 0 0 100 0 0 0".getBytes("UTF-8"));
        check(threads.sample(5).startsWith("RDX-GAL-read=10.0%"), "Threads keep their own name, not the app's");
        System.out.println("PASS: testCpuTop");
    }

    static void testCrashRecoveryRotationAndExport() throws Exception {
        File dir = Files.createTempDirectory("hackura-diag-test-").toFile();
        try {
            // 1) Simulate unexpected power-cut leaving an unfinalized .log.active with partial trailing line
            File crashed = new File(dir, "sess-20261230-100000-s001.log.active");
            writeStr(crashed, "10:00:01 [SESSION_START] boot\n10:00:05 [SYS_HB] cpu=22%\n10:00:09 [PARTIAL_CORRUPT_NO_NL");
            int rec = DiagRecorderLogic.recoverCrashSegments(dir);
            check(rec == 1, "Expected 1 recovered crash segment, got " + rec);
            File recovered = new File(dir, "sess-20261230-100000-s001.log");
            check(recovered.isFile() && !crashed.exists(), "Crash segment must finalize cleanly");
            String recTxt = new String(Files.readAllBytes(recovered.toPath()), StandardCharsets.UTF_8);
            check(recTxt.contains("cpu=22%") && !recTxt.contains("PARTIAL_CORRUPT_NO_NL")
                && recTxt.contains("[RECOVERED_AFTER_UNEXPECTED_SHUTDOWN]"),
                "Recovered file must preserve valid lines, trim partial line, and append marker");

            // 2) Create 6 rotating segments (~20 KB each) + 1 active segment + incidents index
            byte[] block = new byte[20000];
            for (int i = 0; i < block.length; i++) block[i] = (byte) ((i % 80 == 79) ? '\n' : 'A');
            for (int i = 2; i <= 6; i++) {
                File s = new File(dir, String.format("sess-20261230-100%d00-s001.log", i));
                FileOutputStream fos = new FileOutputStream(s);
                try {
                    fos.write(("10:0" + i + ":00 [SYS_HB] seg=" + i + " token=SHOULD_REDACT_ON_EXPORT\n").getBytes(StandardCharsets.UTF_8));
                    fos.write(block);
                } finally { fos.close(); }
            }
            File active = new File(dir, "sess-20261230-100700-s001.log.active");
            writeStr(active, "10:07:00 [SYS_HB] active=true\n");

            File incFile = new File(dir, DiagRecorderLogic.INCIDENTS_FILE);
            writeStr(incFile,
                "{\"id\":\"inc-old\",\"ts\":\"2026-12-30T10:00:05\",\"monoMs\":5000,\"type\":\"WIFI_STALL\",\"summary\":\"old\",\"segment\":\"sess-20261230-100000-s001.log\"}\n"
                + "{\"id\":\"inc-new\",\"ts\":\"2026-12-30T10:05:10\",\"monoMs\":310000,\"type\":\"VIDEO_FREEZE\",\"summary\":\"T280 freeze 3200ms\",\"segment\":\"sess-20261230-100500-s001.log\"}\n");

            // 3) Enforce cap = 65 KB -> oldest finalized segments deleted, active & newest preserved, stale incident pruned!
            int deleted = DiagRecorderLogic.enforceStorageCap(dir, 65000L, active.getName());
            check(deleted >= 3, "Expected >=3 oldest segments deleted under 65 KB cap, got " + deleted);
            check(DiagRecorderLogic.computeTotalUsageBytes(dir) <= 65000L, "Total usage must fit under cap");
            check(active.isFile(), "Active segment must NEVER be deleted during rotation");
            check(!recovered.exists(), "Oldest segment must be deleted first");
            List<String> keptInc = DiagRecorderLogic.readRecentIncidents(dir, 50);
            check(keptInc.size() == 1 && keptInc.get(0).contains("inc-new"),
                "Stale incident referencing rotated-out segment must be pruned: " + keptInc);

            // 4) Status JSON includes sessions & incidents
            String stJson = DiagRecorderLogic.buildStatusJson(dir, true, 32, true, 50000.0, 0L, "0.9-T400-mirror53");
            check(stJson.contains("\"enabled\":true") && stJson.contains("\"recording\":true")
                && stJson.contains("inc-new") && stJson.contains("sess-20261230-100500-s001.log"),
                "Status JSON missing fields: " + stJson);

            // 5) Export ZIP for incident scope (includes adjacent pre+target+post segments & re-sanitizes!)
            File outZip = new File(dir, "export-inc.zip");
            DiagRecorderLogic.ExportResult er = DiagRecorderLogic.buildExportZip(dir, "incident", "inc-new", "Test Header", outZip);
            check(er.ok && er.fileCount >= 3 && er.zipBytes > 0 && er.sha256.length() == 64,
                "Incident export failed: " + er.error);
            check(er.sha256.equals(DiagRecorderLogic.sha256File(outZip)), "ZIP SHA-256 mismatch");
            System.out.println("EXPORT_ZIP_PATH=" + outZip.getAbsolutePath());

            // Verify inside Java that no secret survived export
            java.util.zip.ZipFile zf = new java.util.zip.ZipFile(outZip);
            try {
                check(zf.getEntry("manifest.txt") != null, "manifest.txt missing");
                check(zf.getEntry("incidents.jsonl") != null, "incidents.jsonl missing");
                java.util.zip.ZipEntry targetEntry = zf.getEntry("logs/sess-20261230-100500-s001.log");
                check(targetEntry != null, "target incident segment missing");
                java.io.InputStream is = zf.getInputStream(targetEntry);
                byte[] bytes = readAll(is);
                is.close();
                String txt = new String(bytes, StandardCharsets.UTF_8);
                check(!txt.contains("SHOULD_REDACT_ON_EXPORT") && txt.contains("token=<REDACTED>"),
                    "Export-time defense-in-depth sanitization failed!");
            } finally {
                zf.close();
            }

            // 6) Chunked Wi-Fi transfer loopback simulation (24 KB chunks + SHA-256 verify + tamper reject)
            byte[] rawZip = Files.readAllBytes(outZip.toPath());
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            java.io.ByteArrayOutputStream rx = new java.io.ByteArrayOutputStream();
            for (int off = 0; off < rawZip.length; off += 24576) {
                int len = Math.min(24576, rawZip.length - off);
                rx.write(rawZip, off, len);
                md.update(rawZip, off, len);
            }
            byte[] d = md.digest();
            StringBuilder hex = new StringBuilder(64);
            for (int i = 0; i < d.length; i++) hex.append(String.format("%02x", d[i] & 0xFF));
            check(rx.size() == rawZip.length && er.sha256.equals(hex.toString()),
                "24KB chunked Wi-Fi reassembly SHA-256 mismatch");
            // Corrupt 1 byte -> SHA-256 must reject
            byte[] tampered = rx.toByteArray();
            tampered[tampered.length / 2] ^= 0x5A;
            byte[] td = java.security.MessageDigest.getInstance("SHA-256").digest(tampered);
            StringBuilder thex = new StringBuilder(64);
            for (int i = 0; i < td.length; i++) thex.append(String.format("%02x", td[i] & 0xFF));
            check(!er.sha256.equals(thex.toString()), "Tampered ZIP must fail SHA-256 check");

            // 7) Clear all stored logs keeps active segment safe
            int cleared = DiagRecorderLogic.clearAll(dir, active.getName());
            check(cleared >= 2 && active.isFile(), "clearAll must remove old files while preserving active segment");
            System.out.println("PASS: testCrashRecoveryRotationAndExport");
        } finally {
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
    }

    static void testPerformanceBenchmark() throws Exception {
        long t0 = System.nanoTime();
        int kept = 0;
        for (int i = 0; i < 2000; i++) {
            String line = (i % 20 == 0)
                ? "NotificationManager: android.text=Private msg " + i
                : "12:00:01." + (i % 1000) + " [SYS_HB] cpu=31% memAvail=248/1024MB wifiDrops+=0 tcpRetrans+=" + (i % 3) + " mac=AA:BB:CC:DD:EE:FF";
            String s = DiagRecorderLogic.sanitizeLine(line);
            if (s != null) kept++;
        }
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        check(kept == 1900, "Expected 1900 sanitized lines kept, got " + kept);
        check(elapsedMs < 1000L, "Sanitizer too slow for 2000 lines: " + elapsedMs + "ms");
        System.out.println("PASS: testPerformanceBenchmark (2000 lines sanitized in " + elapsedMs + "ms)");
    }

    /** Only listed lines leave the car, and nothing that tells what the person was doing. */
    static void testShare() throws Exception {
        String t = "01-01 15:15:00.123 I/";
        String[] stay = {
            t + "RDX.LAUNCHER( 2868): LAUNCHER_PARSE_ERR Value Alex of type java.lang.String", t + "RDX.NAV( 2868): NAV_TURN 3 Main St",
            t + "RDX.AAOVERLAY( 2868): LAUNCHER_TOUCH_DOWN raw=(10,20)", t + "RDX.AAOVERLAY( 2868): VIDEO_KEY code=66", t + "RDX.AAOVERLAY( 2868): INPUT_RAW_KEY code=30",
            t + "RDX.AAOVERLAY( 2868): QUICK_SWITCHER_SELECT kind=app key=com.google.android.youtube", t + "RDX.SESSION( 2868): GAL: hello Alex",
            t + "RDX.USB( 2868): T340_DEVICE i=0 serial=ABC", t + "RDX.SESSION( 2868): SOMETHING_NEW secret", t + "RDX.OEMNAV( 2868): OEM_ROAD street=Main St",
            "15:15:00.123 [NEW_KIND] anything", "a line nobody listed", "NotificationManager: android.text=Hey"};
        for (String s : stay) check(DiagShare.clean(s) == null, "must stay in the car: " + s);
        String[][] go = {
            {"15:15:00.123 [SYS_HB] cpu=98% hackura=31% memAvail=2600/4018MB", "cpu=98% hackura=31%", "zzz"},
            {"15:15:00.123 [CPU_TOP] com.google.android.youtube=40.1% com.honda.auto.radio=3.0% com.android.chrome=2.0% /system/bin/mediaserver=9.0%", "com.honda.auto.radio=3.0% <app>=2.0% mediaserver=9.0%", "youtube|chrome"},
            {"[PRE] 15:15:00.123 [INCIDENT_START] id=inc-1 type=CRASH java.lang.IllegalStateException: Hotel California", "java.lang.IllegalStateException", "Hotel"},
            {t + "RDX.MIRROR( 2868): MIRROR_CONNECTED /192.168.43.12:40112", "MIRROR_CONNECTED", "192"},
            {t + "RDX.MIRROR( 2868): MIRROR_CONNECTED /fe80::1c2b:3aff:fe11:2233%wlan0", "MIRROR_CONNECTED", "fe80|2233"},
            {t + "RDX.SESSION( 2868): T280_FREEZE_START quietMs=900 cfgChan=36 band=5", "quietMs=900", "zzz"},
            {t + "RDX.OTA( 2868): OTA_PROMPT_LAUNCHED path=/data/data/com.x/files/a.apk title=My Song", "OTA_PROMPT_LAUNCHED", "data|Song"},
            {"01-01 15:15:00.123 E/AndroidRuntime( 2868): Caused by: java.io.IOException: http://site.com/u?q=me", "java.io.IOException", "site|q="},
            {"01-01 15:15:00.123 E/AndroidRuntime( 2868): \tat com.rdx.fullscreen.usbhelper.Foo.bar(Foo.java:12)", "com.rdx.fullscreen.usbhelper.Foo.bar(Foo.java:12)", "zzz"},
            {"01-01 15:15:00.123 E/AndroidRuntime( 2868): Process: com.spotify.music, PID: 99", "PID: 99", "spotify"},
            {"01-01 15:15:00.123 W/AudioTrack( 2868): obtainBuffer timed out 'Alex phone'", "obtainBuffer", "Alex"}};
        for (String[] g : go) {
            String c = DiagShare.clean(g[0]);
            check(c != null && c.contains(g[1]), "useful part kept: " + c);
            check(!java.util.regex.Pattern.compile(g[2]).matcher(c).find(), "private part gone: " + c);
        }
        File dir = Files.createTempDirectory("hackura-share-").toFile();
        String one = "sess-20270101-151500-s001-share-0A9F3C.log", two = "sess-20270101-151500-s002-share-0A9F3C.log";
        writeStr(new File(dir, one), stay[0] + "\n" + go[0][0] + "\n");
        writeStr(new File(dir, two), go[0][0] + "\n");
        writeStr(new File(dir, "sess-20260101-000000-s001.log"), go[0][0] + "\n"); // recorded before accepting
        writeStr(new File(dir, two.replace("s002", "s003") + ".active"), go[0][0] + "\n");
        check(DiagShare.next(dir, "FFFFFF").isEmpty() && DiagShare.pack(dir, one, "FFFFFF", "#", 0) == null, "another phone gets nothing");
        check(DiagShare.pack(dir, "sess-20260101-000000-s001.log", "0A9F3C", "#", 0) == null, "old recordings are never sent");
        check(DiagShare.next(dir, "0A9F3C").equals(one), "oldest first");
        String text = new String(readAll(new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(DiagShare.pack(dir, one, "0A9F3C", "# mirror64", 0)))), "UTF-8");
        check(text.equals("# mirror64\n" + go[0][0] + "\n"), "filtered file: " + text);
        DiagShare.delivered(dir, one, "0A9F3C");
        check(DiagShare.next(dir, "0A9F3C").equals(two), "sent once");
        DiagShare.delivered(dir, two, "0A9F3C");
        check(DiagShare.next(dir, "0A9F3C").isEmpty(), "the one still recording waits");
        System.out.println("PASS: testShare");
    }

    public static void main(String[] args) throws Exception {
        testShare();
        testLimitsAndDuration();
        testPrivacySanitizer();
        testCpuTop();
        testCrashRecoveryRotationAndExport();
        testPerformanceBenchmark();
        System.out.println("ALL_CONTINUOUS_DIAG_TESTS_PASS");
    }
}
"""


def check_wiring_and_api22():
    app_settings = (VEH_SRC / "AppSettings.java").read_text(encoding="utf-8")
    assert 'CONTINUOUS_DIAG_REC = "f_continuous_diag_rec"' in app_settings
    # Must be in FEATURES (default OFF), NOT OPTIONS (default ON)
    opts_block = app_settings.split("OPTIONS =")[1].split("FEATURES =")[0]
    feats_block = app_settings.split("FEATURES =")[1].split("SCHEMA")[0]
    assert "CONTINUOUS_DIAG_REC" not in opts_block, "CONTINUOUS_DIAG_REC must default OFF (not in OPTIONS)!"
    assert "CONTINUOUS_DIAG_REC" in feats_block, "CONTINUOUS_DIAG_REC must be in FEATURES[]!"

    boot = (VEH_SRC / "PersistentBootService.java").read_text(encoding="utf-8")
    assert "DiagRecorder.startIfEnabled(" in boot, "PersistentBootService must auto-start DiagRecorder if enabled"

    sess = (VEH_SRC / "AaSessionService.java").read_text(encoding="utf-8")
    assert 'DiagRecorder.markIncident("VIDEO_FREEZE"' in sess, "FreezeRecorder T280 must mark VIDEO_FREEZE incidents"
    assert 'DiagRecorder.markIncident("WIFI_STALL"' in sess, "Confirmed T392 stall must mark WIFI_STALL incident"
    assert 'DiagRecorder.noteEvent("AUDIO_FOCUS"' in sess, "Audio focus transitions must be recorded"

    settings_view = (VEH_SRC / "HackuraSettingsView.java").read_text(encoding="utf-8")
    assert '"Save Diagnostic Logs"' in settings_view, "Manual Save Diagnostic Logs must be preserved!"
    assert '"Continuous Recording"' in settings_view, "Continuous Recording toggle missing in Developer settings"
    assert '"Recording Limit"' in settings_view, "Recording Limit selector missing in Developer settings"

    mr = (VEH_SRC / "MirrorReceiver.java").read_text(encoding="utf-8")
    cs = (PHONE_SRC / "CastService.java").read_text(encoding="utf-8")
    for tok in ("TYPE_DIAG_CMD = 16", "CTRL_DIAG_META = 0x23", "CTRL_DIAG_CHUNK = 0x24"):
        assert tok in mr and tok in cs, f"Protocol token '{tok}' mismatch between MirrorReceiver and CastService"

    manifest = (ROOT / "phone-app" / "AndroidManifest.xml").read_text(encoding="utf-8")
    assert 'android:name=".DiagExportProvider"' in manifest and 'android:grantUriPermissions="true"' in manifest

    main_act = (PHONE_SRC / "MainActivity.java").read_text(encoding="utf-8")
    for label in ("VEHICLE DIAGNOSTICS (WI-FI)", "Download ZIP", "Share Last ZIP", "Clear Car Logs"):
        assert label in main_act, f"Missing Vehicle Diagnostics UI element '{label}' in MainActivity"

    # API 22 static guard on new/touched vehicle files (note: getDrawable(id, theme) is API 21)
    api23_pats = [
        r"\bgetColor\s*\([^,]+,[^)]+\)",
        r"\bNotificationChannel\b", r"\bstartForegroundService\s*\(",
        r"\bRECEIVER_NOT_EXPORTED\b", r"\bjava\.time\.", r"\.stream\(\)",
        r"\bputIfAbsent\s*\(", r"\bgetOrDefault\s*\(",
    ]
    for fn in ("DiagRecorderLogic.java", "DiagRecorder.java", "AppSettings.java", "HackuraSettingsView.java", "MirrorReceiver.java", "AaOverlayService.java", "AaSessionService.java"):
        src = (VEH_SRC / fn).read_text(encoding="utf-8")
        for pat in api23_pats:
            assert not re.search(pat, src), f"API 23+ call '{pat}' detected in {fn}"
    print("PASS: wiring, default-OFF, manual-save preservation, protocol parity & API 22 check")


def run_java_harness():
    jdk = find_jdk()
    with tempfile.TemporaryDirectory(prefix="hackura-diag-harness-") as td:
        tdp = Path(td)
        h = tdp / "DiagRecorderHostHarness.java"
        h.write_text(HARNESS, encoding="utf-8")
        cls = tdp / "classes"
        cls.mkdir()
        subprocess.run(
            [str(jdk / "bin" / "javac"), "-encoding", "UTF-8", "--release", "8", "-d", str(cls),
             str(VEH_SRC / "DiagRecorderLogic.java"), str(VEH_SRC / "DiagShare.java"), str(VEH_SRC / "CpuTop.java"), str(h)],
            check=True,
        )
        res = subprocess.run(
            [str(jdk / "bin" / "java"), "-cp", str(cls), "com.rdx.fullscreen.usbhelper.DiagRecorderHostHarness"],
            capture_output=True, text=True,
        )
        if res.stdout:
            print(res.stdout.strip())
        if res.returncode != 0:
            if res.stderr:
                print(res.stderr.strip())
            raise RuntimeError(f"Java harness failed with exit code {res.returncode}")
        assert "ALL_CONTINUOUS_DIAG_TESTS_PASS" in res.stdout


def main():
    check_wiring_and_api22()
    run_java_harness()
    print("OK: Continuous Diagnostic Recording full host verification suite PASSED.")


if __name__ == "__main__":
    main()
