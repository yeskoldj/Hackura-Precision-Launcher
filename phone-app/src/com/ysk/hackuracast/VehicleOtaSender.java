package com.ysk.hackuracast;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Phone-side pre-flight verifier and wire-format helper for sending vehicle OTA updates over Wi-Fi.
 * Never handles, reads, or transfers private signing keys.
 */
final class VehicleOtaSender {
    static final String VEHICLE_PKG = "com.rdx.fullscreen.usbhelper";
    static final long MAX_APK_BYTES = 64L * 1024L * 1024L;
    static final int CHUNK_BYTES = 64 * 1024;

    static final class PrepResult {
        final boolean ok;
        final String error;
        final long sizeBytes;
        final int versionCode;
        final String versionName;
        final String sha256;

        PrepResult(boolean ok, String error, long sizeBytes, int versionCode, String versionName, String sha256) {
            this.ok = ok;
            this.error = error == null ? "" : error;
            this.sizeBytes = sizeBytes;
            this.versionCode = versionCode;
            this.versionName = versionName == null ? "" : versionName;
            this.sha256 = sha256 == null ? "" : sha256;
        }
    }

    private VehicleOtaSender() { }

    static PrepResult validateLocalApk(Context ctx, File apkFile) {
        if (apkFile == null || !apkFile.isFile() || apkFile.length() <= 0L) {
            return new PrepResult(false, "Selected file is empty or unreadable.", 0L, 0, "", "");
        }
        long len = apkFile.length();
        if (len > MAX_APK_BYTES) {
            return new PrepResult(false, "APK exceeds 64 MB limit.", len, 0, "", "");
        }
        if (!hasV1JarSignature(apkFile)) {
            return new PrepResult(false, "APK lacks Android 5.1 v1 JAR signature (cannot install on Acura head unit).", len, 0, "", "");
        }
        PackageInfo info = ctx.getPackageManager().getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
        if (info == null || !VEHICLE_PKG.equals(info.packageName)) {
            String found = info == null ? "invalid APK" : String.valueOf(info.packageName);
            return new PrepResult(false, "Wrong package (" + found + "). Select a Hackura vehicle APK.", len, 0, "", "");
        }
        try {
            String sha = sha256File(apkFile);
            int vCode = (int) info.getLongVersionCode();
            String vName = info.versionName == null ? ("v" + vCode) : info.versionName;
            return new PrepResult(true, "", len, vCode, vName, sha);
        } catch (IOException e) {
            return new PrepResult(false, "Could not hash APK: " + e.getMessage(), len, 0, "", "");
        }
    }

    /** Encodes TYPE_OTA_START payload: [4B totalBytes][4B versionCode][64B ASCII lowercase sha256]. */
    static byte[] encodeStartPayload(int totalBytes, int versionCode, String sha256Hex) throws IOException {
        if (sha256Hex == null || sha256Hex.length() != 64) {
            throw new IOException("Expected 64-char SHA-256 hex digest");
        }
        byte[] out = new byte[72];
        out[0] = (byte) ((totalBytes >>> 24) & 0xFF);
        out[1] = (byte) ((totalBytes >>> 16) & 0xFF);
        out[2] = (byte) ((totalBytes >>> 8) & 0xFF);
        out[3] = (byte) (totalBytes & 0xFF);
        out[4] = (byte) ((versionCode >>> 24) & 0xFF);
        out[5] = (byte) ((versionCode >>> 16) & 0xFF);
        out[6] = (byte) ((versionCode >>> 8) & 0xFF);
        out[7] = (byte) (versionCode & 0xFF);
        byte[] ascii = sha256Hex.toLowerCase(Locale.US).getBytes("US-ASCII");
        System.arraycopy(ascii, 0, out, 8, 64);
        return out;
    }

    static boolean hasV1JarSignature(File apkFile) {
        ZipFile zf = null;
        try {
            zf = new ZipFile(apkFile);
            boolean manifest = false, sf = false, sig = false;
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if ("META-INF/MANIFEST.MF".equals(n)) manifest = true;
                else if (n.startsWith("META-INF/") && n.indexOf('/', 9) < 0) {
                    String u = n.toUpperCase(Locale.US);
                    if (u.endsWith(".SF")) sf = true;
                    else if (u.endsWith(".RSA") || u.endsWith(".EC") || u.endsWith(".DSA")) sig = true;
                }
            }
            return manifest && sf && sig;
        } catch (Exception e) {
            return false;
        } finally {
            if (zf != null) try { zf.close(); } catch (IOException ignored) { }
        }
    }

    static String sha256File(File f) throws IOException {
        FileInputStream fis = new FileInputStream(f);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) > 0) md.update(buf, 0, n);
            byte[] d = md.digest();
            char[] hex = "0123456789abcdef".toCharArray();
            char[] out = new char[d.length * 2];
            for (int i = 0; i < d.length; i++) {
                int v = d[i] & 0xFF;
                out[i * 2] = hex[v >>> 4];
                out[i * 2 + 1] = hex[v & 0x0F];
            }
            return new String(out);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("SHA-256 unavailable");
        } finally {
            try { fis.close(); } catch (IOException ignored) { }
        }
    }
}
