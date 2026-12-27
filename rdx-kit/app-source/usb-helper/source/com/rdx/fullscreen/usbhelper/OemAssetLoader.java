package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;

import dalvik.system.DexClassLoader;

/**
 * Modular OEM Runtime Loader for zero-OEM universal Hackura APKs.
 *
 * Preserves 100% backward compatibility with per-owner bundled APKs while allowing a
 * universal APK (containing ZERO proprietary Honda/Google binaries or certs) to load
 * libautoreceiver_jni.so and platform credentials directly from the vehicle's own
 * preinstalled /system/app/AndroidAuto/ package (verified readable on 2021 RDX D.1.6.4).
 *
 * Never prints, logs, or exports credential contents.
 */
public final class OemAssetLoader {
    private static final String TAG = "RDX.OEMLOAD";
    public static final String HONDA_AA_PKG = "com.honda.androidauto.projection.sink";
    private static final String CERT_KEYS_CLASS = "com.honda.androidauto.projection.sink.common.PlatformCertKeysImpl";
    private static final String[] CERT_FIELDS = new String[] {
        "ROOT_CERTIFICATE", "CLIENT_CERTIFICATE", "PRIVATE_KEY"
    };
    private static final String LIB_BASE_NAME = "autoreceiver_jni";
    private static final String LIB_FILE_NAME = "libautoreceiver_jni.so";
    private static final String ASSET_CREDS_PATH = "private-test-material/platform.creds";
    private static final int MAX_CRED_FIELD_BYTES = 32768;

    private static volatile boolean nativeLoaded;
    private static volatile String nativeSource = "none";
    private static volatile String credsSource = "none";

    private OemAssetLoader() { }

    public static String nativeSource() { return nativeSource; }
    public static String credsSource() { return credsSource; }

    /**
     * Loads libautoreceiver_jni.so:
     *  1. Bundled APK library (existing per-owner builds).
     *  2. On-device OEM library copied into app private oem dir (universal zero-OEM builds).
     *  3. Direct System.load of the vehicle's /system/app/AndroidAuto/lib/arm/libautoreceiver_jni.so.
     */
    public static synchronized void ensureNativeLibraryLoaded(Context ctx) {
        if (nativeLoaded) return;
        try {
            System.loadLibrary(LIB_BASE_NAME);
            nativeLoaded = true;
            nativeSource = "bundled";
            Log.i(TAG, "OEM_NATIVE_LOADED source=bundled");
            return;
        } catch (UnsatisfiedLinkError bundledErr) {
            Log.i(TAG, "OEM_NATIVE_BUNDLED_ABSENT falling back to live car OEM package");
        }
        if (ctx == null) {
            throw new UnsatisfiedLinkError("libautoreceiver_jni.so not bundled and Context is null");
        }
        File systemSo = locateSystemNativeLib(ctx);
        if (systemSo == null || !systemSo.isFile() || !systemSo.canRead()) {
            throw new UnsatisfiedLinkError("libautoreceiver_jni.so not found in bundled libs or " + HONDA_AA_PKG);
        }
        // Prefer private app_oem copy (executable & owned by our UID), fallback to direct System.load.
        File oemDir = ctx.getDir("oem", Context.MODE_PRIVATE);
        File cachedSo = new File(oemDir, LIB_FILE_NAME);
        File stampFile = new File(oemDir, "lib.stamp");
        String wantStamp = systemSo.length() + ":" + systemSo.lastModified();
        try {
            if (!cachedSo.isFile() || cachedSo.length() != systemSo.length() || !wantStamp.equals(readSmallText(stampFile))) {
                copyFileAtomic(systemSo, cachedSo);
                cachedSo.setReadable(true, true);
                cachedSo.setExecutable(true, true);
                writeSmallText(stampFile, wantStamp);
            }
            System.load(cachedSo.getAbsolutePath());
            nativeLoaded = true;
            nativeSource = "oem-cache";
            Log.i(TAG, "OEM_NATIVE_LOADED source=oem-cache bytes=" + cachedSo.length());
            return;
        } catch (Throwable copyErr) {
            Log.w(TAG, "OEM_NATIVE_CACHE_FAILED trying direct load: " + copyErr.getClass().getSimpleName());
        }
        System.load(systemSo.getAbsolutePath());
        nativeLoaded = true;
        nativeSource = "oem-system";
        Log.i(TAG, "OEM_NATIVE_LOADED source=oem-system bytes=" + systemSo.length());
    }

    /**
     * Loads the 3 AA platform credentials (root cert, client cert, private key):
     *  1. Bundled assets/private-test-material/platform.creds (existing per-owner builds).
     *  2. Private cached app_oem/platform.creds matching the installed Honda AA APK stamp.
     *  3. On-device reflection extraction from /system/app/AndroidAuto/AndroidAuto.apk via DexClassLoader.
     */
    public static String[] loadCredentials(Context ctx) throws IOException {
        if (ctx == null) throw new IOException("Context is null");
        // 1. Existing bundled asset path
        try {
            InputStream assetIn = ctx.getAssets().open(ASSET_CREDS_PATH);
            try {
                String[] creds = readPackedCreds(assetIn);
                credsSource = "bundled";
                Log.i(TAG, "OEM_CREDS_LOADED source=bundled count=" + creds.length);
                return creds;
            } finally {
                try { assetIn.close(); } catch (IOException ignored) { }
            }
        } catch (IOException ignored) {
            // Expected on modular zero-OEM APKs
        }

        // 2. Locate vehicle's preinstalled Honda AA sink APK
        File aaApk = locateSystemAaApk(ctx);
        if (aaApk == null || !aaApk.isFile() || !aaApk.canRead()) {
            throw new IOException("Neither bundled platform.creds nor readable " + HONDA_AA_PKG + " APK found");
        }
        File oemDir = ctx.getDir("oem", Context.MODE_PRIVATE);
        File cachedCreds = new File(oemDir, "platform.creds");
        File stampFile = new File(oemDir, "creds.stamp");
        String wantStamp = aaApk.length() + ":" + aaApk.lastModified();

        if (cachedCreds.isFile() && wantStamp.equals(readSmallText(stampFile))) {
            FileInputStream fis = new FileInputStream(cachedCreds);
            try {
                String[] creds = readPackedCreds(fis);
                credsSource = "oem-cache";
                Log.i(TAG, "OEM_CREDS_LOADED source=oem-cache count=" + creds.length);
                return creds;
            } catch (IOException stale) {
                Log.w(TAG, "OEM_CREDS_CACHE_CORRUPT re-extracting");
            } finally {
                try { fis.close(); } catch (IOException ignored) { }
            }
        }

        // 3. Extract directly from vehicle's AndroidAuto.apk via DexClassLoader (read-only)
        String[] extracted = extractCredsFromApk(ctx, aaApk);
        byte[] packed = packCreds(extracted);
        writeBytesAtomic(cachedCreds, packed);
        cachedCreds.setReadable(true, true);
        cachedCreds.setWritable(true, true);
        writeSmallText(stampFile, wantStamp);
        credsSource = "oem-extracted";
        Log.i(TAG, "OEM_CREDS_LOADED source=oem-extracted bytes=" + packed.length);
        return extracted;
    }

    /** Pure host-testable binary format reader: 3 length-prefixed UTF-8 strings (big-endian int32). */
    public static String[] readPackedCreds(InputStream rawIn) throws IOException {
        DataInputStream input = new DataInputStream(rawIn);
        String[] result = new String[3];
        for (int i = 0; i < result.length; i++) {
            int length = input.readInt();
            if (length < 1 || length > MAX_CRED_FIELD_BYTES) {
                throw new IOException("Invalid credential field length=" + length);
            }
            byte[] data = new byte[length];
            input.readFully(data);
            result[i] = new String(data, "UTF-8");
        }
        return result;
    }

    /** Pure host-testable binary format writer matching Hackura-Builder.ps1 platform.creds layout. */
    public static byte[] packCreds(String[] creds) throws IOException {
        if (creds == null || creds.length != 3) throw new IOException("Expected 3 credential fields");
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        for (int i = 0; i < 3; i++) {
            if (creds[i] == null || creds[i].isEmpty()) {
                throw new IOException("Empty credential field index=" + i);
            }
            byte[] utf8 = creds[i].getBytes("UTF-8");
            if (utf8.length > MAX_CRED_FIELD_BYTES) {
                throw new IOException("Oversized credential field index=" + i);
            }
            dos.writeInt(utf8.length);
            dos.write(utf8);
        }
        dos.flush();
        return baos.toByteArray();
    }

    private static String[] extractCredsFromApk(Context ctx, File aaApk) throws IOException {
        File dexOut = new File(ctx.getCacheDir(), "oem-dex");
        if (!dexOut.exists()) dexOut.mkdirs();
        try {
            DexClassLoader loader = new DexClassLoader(
                aaApk.getAbsolutePath(),
                dexOut.getAbsolutePath(),
                null,
                ctx.getClassLoader());
            Class<?> cls = loader.loadClass(CERT_KEYS_CLASS);
            String[] out = new String[3];
            for (int i = 0; i < CERT_FIELDS.length; i++) {
                Field f = cls.getDeclaredField(CERT_FIELDS[i]);
                f.setAccessible(true);
                Object val = f.get(null);
                if (!(val instanceof String) || ((String) val).trim().isEmpty()) {
                    throw new IOException("OEM credential field empty: " + CERT_FIELDS[i]);
                }
                out[i] = (String) val;
            }
            return out;
        } catch (IOException ioe) {
            throw ioe;
        } catch (Throwable t) {
            throw new IOException("Failed extracting OEM credentials: " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    static File locateSystemAaApk(Context ctx) {
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(HONDA_AA_PKG, 0);
            if (ai != null && ai.sourceDir != null) {
                File f = new File(ai.sourceDir);
                if (f.isFile() && f.canRead()) return f;
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        } catch (RuntimeException ignored) { }
        File fallback = new File("/system/app/AndroidAuto/AndroidAuto.apk");
        return fallback.isFile() && fallback.canRead() ? fallback : null;
    }

    static File locateSystemNativeLib(Context ctx) {
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(HONDA_AA_PKG, 0);
            if (ai != null) {
                if (ai.nativeLibraryDir != null) {
                    File f1 = new File(ai.nativeLibraryDir, LIB_FILE_NAME);
                    if (f1.isFile() && f1.canRead()) return f1;
                }
                if (ai.sourceDir != null) {
                    File parent = new File(ai.sourceDir).getParentFile();
                    if (parent != null) {
                        File f2 = new File(parent, "lib/arm/" + LIB_FILE_NAME);
                        if (f2.isFile() && f2.canRead()) return f2;
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        } catch (RuntimeException ignored) { }
        File fallback = new File("/system/app/AndroidAuto/lib/arm/" + LIB_FILE_NAME);
        return fallback.isFile() && fallback.canRead() ? fallback : null;
    }

    private static void copyFileAtomic(File src, File dst) throws IOException {
        File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
        FileInputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.getFD().sync();
        } catch (IOException e) {
            tmp.delete();
            throw e;
        } finally {
            try { in.close(); } catch (IOException ignored) { }
            try { out.close(); } catch (IOException ignored) { }
        }
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) {
            tmp.delete();
            throw new IOException("Failed promoting OEM file: " + dst.getName());
        }
    }

    private static void writeBytesAtomic(File dst, byte[] data) throws IOException {
        File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(data);
            out.getFD().sync();
        } catch (IOException e) {
            tmp.delete();
            throw e;
        } finally {
            try { out.close(); } catch (IOException ignored) { }
        }
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) {
            tmp.delete();
            throw new IOException("Failed writing OEM cache: " + dst.getName());
        }
    }

    private static String readSmallText(File f) {
        if (!f.isFile() || f.length() > 1024) return "";
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] buf = new byte[(int) f.length()];
            int got = 0;
            while (got < buf.length) {
                int r = in.read(buf, got, buf.length - got);
                if (r <= 0) break;
                got += r;
            }
            return new String(buf, 0, got, "UTF-8").trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) { }
        }
    }

    private static void writeSmallText(File f, String text) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f);
            out.write(text.getBytes("UTF-8"));
        } catch (Exception ignored) {
        } finally {
            if (out != null) try { out.close(); } catch (IOException ignored) { }
        }
    }
}
