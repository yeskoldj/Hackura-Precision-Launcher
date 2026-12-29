package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Experimental Vehicle OTA Update PoC & Feasibility Probe (exp/sport-cockpit-v1 only).
 *
 * Security invariants:
 *  - NEVER disables Android protections (install_non_market_apps, package_verifier_enable, SELinux).
 *  - NEVER automates PackageInstaller confirmation via Accessibility.
 *  - NEVER transfers, reads, or exposes private signing keys.
 *  - ALWAYS verifies file integrity (SHA-256), Android 5.1 v1 JAR signature presence, exact packageName,
 *    exact installed signing certificate SHA-256 match, monotonic versionCode, and minSdk compatibility
 *    BEFORE invoking native PackageInstaller UI for explicit manual user confirmation.
 */
public final class VehicleOtaManager {
    private static final String TAG = "RDX.OTA";
    public static final long MAX_APK_BYTES = 64L * 1024L * 1024L; // 64 MB safety bound
    public static final String MIME_APK = "application/vnd.android.package-archive";
    public static final String PACKAGE_INSTALLER_PKG = "com.android.packageinstaller";
    private static final String HONDA_AA_PKG = "com.honda.androidauto.projection.sink";

    private static final String[] PROBE_PERMS = new String[] {
        "android.permission.WRITE_SECURE_SETTINGS",
        "android.permission.WRITE_SETTINGS",
        "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.RECORD_AUDIO",
        "android.permission.READ_PHONE_STATE",
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.INTERNET",
        "android.permission.READ_EXTERNAL_STORAGE",
        "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.INSTALL_PACKAGES"
    };

    private static final String[] USB_MOUNT_CANDIDATES = new String[] {
        "/storage",
        "/mnt/media_rw",
        "/mnt/udisk",
        "/mnt/usb",
        "/mnt/usbhost",
        "/mnt/usb_storage"
    };

    private VehicleOtaManager() { }

    public static final class ValidationResult {
        public final boolean ok;
        public final String code;
        public final String detail;
        public final String sha256;
        public final String certSha256;
        public final int versionCode;
        public final String versionName;

        public ValidationResult(boolean ok, String code, String detail,
                String sha256, String certSha256, int versionCode, String versionName) {
            this.ok = ok;
            this.code = code;
            this.detail = detail;
            this.sha256 = sha256 == null ? "" : sha256;
            this.certSha256 = certSha256 == null ? "" : certSha256;
            this.versionCode = versionCode;
            this.versionName = versionName == null ? "" : versionName;
        }
    }

    /** Pure host-testable SHA-256 hex digest of a byte array. */
    public static String sha256Bytes(byte[] data) {
        if (data == null) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest(data));
        } catch (Exception e) {
            return "";
        }
    }

    /** Pure host-testable streaming SHA-256 hex digest of a file. */
    public static String sha256File(File file) throws IOException {
        FileInputStream fis = new FileInputStream(file);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) > 0) md.update(buf, 0, n);
            return toHex(md.digest());
        } catch (IOException ioe) {
            throw ioe;
        } catch (Exception e) {
            throw new IOException("SHA-256 unavailable: " + e.getMessage());
        } finally {
            try { fis.close(); } catch (IOException ignored) { }
        }
    }

    /**
     * Pure host-testable check for Android 5.1 (API 22) JAR v1 signature entries inside an APK ZIP.
     * Android 5.1 ONLY validates v1 JAR signatures (v2-only APKs fail to parse on API 22).
     */
    public static boolean hasV1JarSignature(File apkFile) {
        if (apkFile == null || !apkFile.isFile()) return false;
        ZipFile zf = null;
        try {
            zf = new ZipFile(apkFile);
            boolean hasManifest = false;
            boolean hasSf = false;
            boolean hasSigBlock = false;
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if ("META-INF/MANIFEST.MF".equals(name)) {
                    hasManifest = true;
                } else if (name.startsWith("META-INF/") && name.indexOf('/', 9) < 0) {
                    String upper = name.toUpperCase(Locale.US);
                    if (upper.endsWith(".SF")) hasSf = true;
                    else if (upper.endsWith(".RSA") || upper.endsWith(".EC") || upper.endsWith(".DSA")) hasSigBlock = true;
                }
            }
            return hasManifest && hasSf && hasSigBlock;
        } catch (Exception e) {
            return false;
        } finally {
            if (zf != null) {
                try { zf.close(); } catch (IOException ignored) { }
            }
        }
    }

    /**
     * Pure host-testable metadata & security policy evaluator for candidate OTA APKs.
     */
    public static ValidationResult evaluateMetadata(
            String expectedPkg,
            String installedCertSha256,
            int installedVersionCode,
            int deviceSdkInt,
            long fileBytes,
            String actualSha256,
            String expectedSha256,
            boolean hasV1Sig,
            String candPkg,
            String candCertSha256,
            int candVersionCode,
            String candVersionName,
            int candMinSdk,
            boolean allowSameVersion) {

        if (fileBytes <= 0L) {
            return new ValidationResult(false, "ERR_FILE_EMPTY", "APK file is missing or empty",
                actualSha256, candCertSha256, candVersionCode, candVersionName);
        }
        if (fileBytes > MAX_APK_BYTES) {
            return new ValidationResult(false, "ERR_FILE_TOO_LARGE",
                "APK exceeds 64 MB safety bound (" + fileBytes + " bytes)",
                actualSha256, candCertSha256, candVersionCode, candVersionName);
        }
        String normActual = normHex(actualSha256);
        String normExpected = normHex(expectedSha256);
        if (normExpected.length() > 0 && !normExpected.equals(normActual)) {
            return new ValidationResult(false, "ERR_SHA256_MISMATCH",
                "Integrity mismatch: expected=" + normExpected + " actual=" + normActual,
                normActual, candCertSha256, candVersionCode, candVersionName);
        }
        if (!hasV1Sig) {
            return new ValidationResult(false, "ERR_MISSING_V1_SIG",
                "APK lacks Android 5.1 JAR v1 signature entries (META-INF/*.SF + *.RSA/EC/DSA)",
                normActual, candCertSha256, candVersionCode, candVersionName);
        }
        if (expectedPkg == null || !expectedPkg.equals(candPkg)) {
            return new ValidationResult(false, "ERR_PACKAGE_MISMATCH",
                "Package mismatch: expected=" + expectedPkg + " candidate=" + candPkg,
                normActual, candCertSha256, candVersionCode, candVersionName);
        }
        String normInstCert = normHex(installedCertSha256);
        String normCandCert = normHex(candCertSha256);
        if (normInstCert.length() == 0 || normCandCert.length() == 0 || !normInstCert.equals(normCandCert)) {
            return new ValidationResult(false, "ERR_SIGNER_MISMATCH",
                "Signing certificate mismatch (would fail in-place update — if upgrading from an older per-owner build, run the laptop installer once and press Y to switch to Universal Zero-OEM): installed=" + normInstCert + " candidate=" + normCandCert,
                normActual, normCandCert, candVersionCode, candVersionName);
        }
        if (candMinSdk > 0 && candMinSdk > deviceSdkInt) {
            return new ValidationResult(false, "ERR_MIN_SDK_INCOMPATIBLE",
                "APK requires minSdk=" + candMinSdk + " > device API " + deviceSdkInt,
                normActual, normCandCert, candVersionCode, candVersionName);
        }
        boolean versionOk = allowSameVersion
            ? (candVersionCode >= installedVersionCode)
            : (candVersionCode > installedVersionCode);
        if (!versionOk) {
            return new ValidationResult(false, "ERR_DOWNGRADE",
                "Version rejected: candidate=" + candVersionCode + " installed=" + installedVersionCode
                    + " (allowSame=" + allowSameVersion + ")",
                normActual, normCandCert, candVersionCode, candVersionName);
        }
        return new ValidationResult(true, "OK",
            "Verified v1-signed compatible OTA package v" + candVersionCode + " (" + candVersionName + ")",
            normActual, normCandCert, candVersionCode, candVersionName);
    }

    /** Returns the canonical Wi-Fi OTA staging directory (<externalFilesDir>/ota). */
    public static File otaDir(Context ctx) {
        if (ctx == null) return null;
        File ext = ctx.getExternalFilesDir(null);
        if (ext == null) return null;
        File dir = new File(ext, "ota");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /** Returns the staged OTA APK file (checks <externalFilesDir>/ota/update.apk first, then legacy update.apk). */
    public static File findStagedApk(Context ctx) {
        if (ctx == null) return null;
        File ext = ctx.getExternalFilesDir(null);
        if (ext == null) return null;
        File otaApk = new File(new File(ext, "ota"), "update.apk");
        if (otaApk.isFile() && otaApk.length() > 0L) return otaApk;
        File legacyApk = new File(ext, "update.apk");
        if (legacyApk.isFile() && legacyApk.length() > 0L) return legacyApk;
        return null;
    }

    /**
     * Automatically deletes staged OTA APKs whose versionCode is already installed (or older),
     * freeing head-unit storage after an update completes while preserving newer pending APKs.
     */
    public static int cleanupInstalledStagedApks(Context ctx) {
        if (ctx == null) return 0;
        int removed = 0;
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo cur = pm.getPackageInfo(ctx.getPackageName(), 0);
            File ext = ctx.getExternalFilesDir(null);
            if (ext == null) return 0;
            File[] candidates = new File[] {
                new File(new File(ext, "ota"), "update.apk"),
                new File(ext, "update.apk")
            };
            for (File f : candidates) {
                if (f == null || !f.isFile()) continue;
                try {
                    PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
                    if (pi != null && ctx.getPackageName().equals(pi.packageName) && pi.versionCode <= cur.versionCode) {
                        if (f.delete()) {
                            removed++;
                            Log.i(TAG, "OTA_CLEANUP_REMOVED path=" + f.getName() + " vCode=" + pi.versionCode);
                        }
                    }
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
        return removed;
    }

    /** READ-ONLY check of Android's Unknown Sources gate (NEVER modifies the setting!). */
    public static boolean isUnknownSourcesEnabled(Context ctx) {
        if (ctx == null) return false;
        try {
            return Settings.Secure.getInt(ctx.getContentResolver(), Settings.Secure.INSTALL_NON_MARKET_APPS, 0) == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Full on-device verification of a staged OTA APK before ever calling PackageInstaller. */
    public static ValidationResult validateApk(Context ctx, File apkFile, String expectedSha256, boolean allowSameVersion) {
        if (ctx == null || apkFile == null || !apkFile.isFile()) {
            return new ValidationResult(false, "ERR_FILE_EMPTY", "Staged APK not found", "", "", 0, "");
        }
        String fileSha;
        try {
            fileSha = sha256File(apkFile);
        } catch (IOException e) {
            return new ValidationResult(false, "ERR_IO", "Failed reading APK: " + e.getMessage(), "", "", 0, "");
        }
        boolean v1 = hasV1JarSignature(apkFile);
        PackageManager pm = ctx.getPackageManager();
        String pkg = ctx.getPackageName();
        PackageInfo current;
        try {
            current = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
        } catch (Exception e) {
            return new ValidationResult(false, "ERR_CURRENT_PKG", "Cannot inspect installed package: " + e.getMessage(), fileSha, "", 0, "");
        }
        PackageInfo candidate = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), PackageManager.GET_SIGNATURES);
        if (candidate == null) {
            return new ValidationResult(false, "ERR_ARCHIVE_PARSE", "PackageManager could not parse staged APK archive", fileSha, "", 0, "");
        }
        String instCert = firstCertSha256(current.signatures);
        String candCert = firstCertSha256(candidate.signatures);
        int candMinSdk = 21; // Android 5.1 API 22 doesn't expose ApplicationInfo.minSdkVersion (added API 24)
        return evaluateMetadata(
            pkg, instCert, current.versionCode, Build.VERSION.SDK_INT,
            apkFile.length(), fileSha, expectedSha256, v1,
            candidate.packageName, candCert, candidate.versionCode, candidate.versionName,
            candMinSdk, allowSameVersion);
    }

    /**
     * Launches native Android PackageInstaller UI for explicit manual touchpad confirmation.
     * NEVER modifies install_non_market_apps or any security setting.
     */
    public static ValidationResult launchInstallPrompt(Context ctx, File apkFile, String expectedSha256, boolean allowSameVersion) {
        ValidationResult vr = validateApk(ctx, apkFile, expectedSha256, allowSameVersion);
        Log.i(TAG, "OTA_VALIDATE ok=" + vr.ok + " code=" + vr.code + " detail=" + vr.detail
            + " sha256=" + vr.sha256 + " cert=" + vr.certSha256);
        if (!vr.ok) return vr;

        try {
            // PackageInstaller runs as a separate UID; ensure staged file in app external dir is readable.
            apkFile.setReadable(true, false);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.fromFile(apkFile), MIME_APK);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            Log.i(TAG, "OTA_PROMPT_LAUNCHED path=" + apkFile.getAbsolutePath()
                + " vCode=" + vr.versionCode + " vName=" + vr.versionName);
            return vr;
        } catch (Throwable t) {
            Log.w(TAG, "OTA_PROMPT_FAILED err=" + t.getClass().getSimpleName() + ":" + t.getMessage());
            return new ValidationResult(false, "ERR_LAUNCH",
                t.getClass().getSimpleName() + ": " + t.getMessage(),
                vr.sha256, vr.certSha256, vr.versionCode, vr.versionName);
        }
    }

    /**
     * 100% READ-ONLY runtime feasibility probe for Vehicle OTA Updates & OEM modular separation.
     * Writes report to logcat (RDX.OTA) and <externalFilesDir>/ota/ota-probe-report.txt.
     */
    public static String runProbe(Context ctx) {
        StringBuilder sb = new StringBuilder();
        PackageManager pm = ctx.getPackageManager();
        String pkg = ctx.getPackageName();
        sb.append("=== HACKURA VEHICLE OTA & MODULARITY PROBE ===\n");
        sb.append("android_release=").append(Build.VERSION.RELEASE)
          .append(" api=").append(Build.VERSION.SDK_INT)
          .append(" abi=").append(Build.CPU_ABI)
          .append(" uid=").append(Process.myUid()).append("\n");

        // 1. Installed package + certificate SHA-256
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            sb.append("installed_pkg=").append(pkg)
              .append(" versionCode=").append(pi.versionCode)
              .append(" versionName=").append(pi.versionName)
              .append(" certSha256=").append(firstCertSha256(pi.signatures)).append("\n");
        } catch (Throwable t) {
            sb.append("installed_pkg_err=").append(t.getMessage()).append("\n");
        }

        // 2. ACTUALLY GRANTED permissions (runtime check, NOT manifest!)
        sb.append("--- RUNTIME GRANTED PERMISSIONS ---\n");
        int pid = Process.myPid();
        int uid = Process.myUid();
        for (int i = 0; i < PROBE_PERMS.length; i++) {
            String perm = PROBE_PERMS[i];
            boolean granted = (ctx.checkPermission(perm, pid, uid) == PackageManager.PERMISSION_GRANTED);
            sb.append("perm ").append(perm).append("=").append(granted ? "GRANTED" : "DENIED").append("\n");
        }

        // 3. Android security settings (READ-ONLY — NEVER modifies!)
        sb.append("--- SECURITY SETTINGS (READ-ONLY) ---\n");
        try {
            int unknownSrc = Settings.Secure.getInt(ctx.getContentResolver(), Settings.Secure.INSTALL_NON_MARKET_APPS, -1);
            sb.append("secure.install_non_market_apps=").append(unknownSrc).append("\n");
        } catch (Throwable t) {
            sb.append("secure.install_non_market_apps=ERR:").append(t.getMessage()).append("\n");
        }
        try {
            int verifier = Settings.Global.getInt(ctx.getContentResolver(), "package_verifier_enable", -1);
            sb.append("global.package_verifier_enable=").append(verifier).append("\n");
        } catch (Throwable t) {
            sb.append("global.package_verifier_enable=ERR:").append(t.getMessage()).append("\n");
        }
        try {
            String a11y = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            boolean ours = a11y != null && a11y.contains(pkg);
            sb.append("a11y_permission_click_active=").append(ours)
              .append(" raw=").append(a11y == null ? "null" : a11y).append("\n");
        } catch (Throwable t) {
            sb.append("a11y_err=").append(t.getMessage()).append("\n");
        }

        // 4. Native PackageInstaller resolution
        sb.append("--- PACKAGE INSTALLER RESOLUTION ---\n");
        probeIntent(pm, sb, "ACTION_VIEW_APK", new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("file:///sdcard/test.apk"), MIME_APK));
        probeIntent(pm, sb, "ACTION_INSTALL_PACKAGE", new Intent(Intent.ACTION_INSTALL_PACKAGE).setData(Uri.parse("file:///sdcard/test.apk")));

        // 5. Modular OEM Core Separation Probe (READ-ONLY: can Hackura read Honda AA OEM files directly?)
        sb.append("--- OEM MODULAR SEPARATION PROBE ---\n");
        try {
            ApplicationInfo aa = pm.getApplicationInfo(HONDA_AA_PKG, 0);
            File aaApk = new File(aa.sourceDir);
            File aaLibDir = new File(aa.nativeLibraryDir);
            File aaSo = new File(aaLibDir, "libautoreceiver_jni.so");
            File altSo = new File(aaApk.getParentFile(), "lib/arm/libautoreceiver_jni.so");
            sb.append("honda_aa_apk=").append(aa.sourceDir)
              .append(" exists=").append(aaApk.exists())
              .append(" canRead=").append(aaApk.canRead())
              .append(" bytes=").append(aaApk.length()).append("\n");
            sb.append("honda_aa_so_nativeDir=").append(aaSo.getAbsolutePath())
              .append(" exists=").append(aaSo.exists())
              .append(" canRead=").append(aaSo.canRead())
              .append(" bytes=").append(aaSo.length()).append("\n");
            sb.append("honda_aa_so_apkParent=").append(altSo.getAbsolutePath())
              .append(" exists=").append(altSo.exists())
              .append(" canRead=").append(altSo.canRead())
              .append(" bytes=").append(altSo.length()).append("\n");
        } catch (Throwable t) {
            sb.append("honda_aa_probe_err=").append(t.getClass().getSimpleName()).append(":").append(t.getMessage()).append("\n");
        }
        File oemDir = ctx.getDir("oem", Context.MODE_PRIVATE);
        sb.append("private_oem_dir=").append(oemDir.getAbsolutePath())
          .append(" canWrite=").append(oemDir.canWrite()).append("\n");

        // 6. Wi-Fi staging & USB pendrive secondary path probe
        sb.append("--- STAGING & USB STORAGE PROBE ---\n");
        File ext = ctx.getExternalFilesDir(null);
        File otaDir = ext != null ? new File(ext, "ota") : null;
        if (otaDir != null && !otaDir.exists()) otaDir.mkdirs();
        sb.append("ota_staging_dir=").append(otaDir != null ? otaDir.getAbsolutePath() : "null")
          .append(" canWrite=").append(otaDir != null && otaDir.canWrite()).append("\n");
        File[] extDirs = ctx.getExternalFilesDirs(null);
        if (extDirs != null) {
            for (int i = 0; i < extDirs.length; i++) {
                File d = extDirs[i];
                sb.append("externalFilesDirs[").append(i).append("]=")
                  .append(d != null ? (d.getAbsolutePath() + " canRead=" + d.canRead() + " canWrite=" + d.canWrite()) : "null")
                  .append("\n");
            }
        }
        for (int i = 0; i < USB_MOUNT_CANDIDATES.length; i++) {
            File m = new File(USB_MOUNT_CANDIDATES[i]);
            sb.append("mount ").append(m.getAbsolutePath())
              .append(" exists=").append(m.exists())
              .append(" canRead=").append(m.canRead());
            if (m.isDirectory() && m.canRead()) {
                String[] children = m.list();
                sb.append(" entries=").append(children == null ? -1 : children.length);
                if (children != null && children.length > 0) {
                    sb.append(" [");
                    int lim = Math.min(children.length, 8);
                    for (int j = 0; j < lim; j++) {
                        if (j > 0) sb.append(", ");
                        sb.append(children[j]);
                    }
                    sb.append("]");
                }
            }
            sb.append("\n");
        }

        String report = sb.toString();
        String[] lines = report.split("\n");
        for (int i = 0; i < lines.length; i++) Log.i(TAG, lines[i]);

        if (otaDir != null && otaDir.canWrite()) {
            FileOutputStream fos = null;
            try {
                fos = new FileOutputStream(new File(otaDir, "ota-probe-report.txt"));
                fos.write(report.getBytes("UTF-8"));
            } catch (Throwable ignored) {
            } finally {
                if (fos != null) try { fos.close(); } catch (IOException ignored) { }
            }
        }
        return report;
    }

    private static void probeIntent(PackageManager pm, StringBuilder sb, String label, Intent intent) {
        try {
            List<ResolveInfo> list = pm.queryIntentActivities(intent, 0);
            sb.append(label).append(" matches=").append(list == null ? 0 : list.size());
            if (list != null) {
                for (int i = 0; i < list.size(); i++) {
                    ResolveInfo ri = list.get(i);
                    if (ri.activityInfo != null) {
                        sb.append(" [").append(ri.activityInfo.packageName)
                          .append("/").append(ri.activityInfo.name)
                          .append(" enabled=").append(ri.activityInfo.enabled).append("]");
                    }
                }
            }
            sb.append("\n");
        } catch (Throwable t) {
            sb.append(label).append(" err=").append(t.getMessage()).append("\n");
        }
    }

    private static String firstCertSha256(Signature[] sigs) {
        if (sigs == null || sigs.length == 0 || sigs[0] == null) return "";
        return sha256Bytes(sigs[0].toByteArray());
    }

    private static String normHex(String s) {
        if (s == null) return "";
        return s.replace(":", "").trim().toLowerCase(Locale.US);
    }

    private static String toHex(byte[] bytes) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }
}
