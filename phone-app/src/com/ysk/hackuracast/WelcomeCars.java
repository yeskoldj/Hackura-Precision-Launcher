package com.ysk.hackuracast;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Welcome animations for Acura RDX & TLX Type S:
 * - 6 core OEM colors travel bundled offline inside the phone APK (~32 MB).
 * - 6 extended OEM colors download on demand (~2.5 MB per selected paint) from the official
 *   GitHub release tag "welcome-packs-v1", verified as valid signed HKW1 packs and cached
 *   permanently in filesDir/welcome-packs/ so the phone APK stays lean while supporting 12+ colors.
 */
final class WelcomeCars {
    /** First vehicle version that accepts animations from the phone. */
    static final int MIN_VEHICLE = 21;

    /** Empty ID selects the premium vehicle-neutral Hackura Precision animation on first-time installs. */
    static final String NEUTRAL_ID = "";

    /** Public zero-cost GitHub release base URL for on-demand signed HKW1 extended OEM color packs. */
    static final String CLOUD_PACK_BASE_URL =
        "https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/download/welcome-packs-v1/";

    private static final int MAX_HKW_BYTES = 2 * 1024 * 1024 + 65536;

    static final class Car {
        final String id, name;
        final int revision;
        Car(String id, String name, int revision) { this.id = id; this.name = name; this.revision = revision; }
    }

    interface DownloadCallback {
        void onProgress(int step, int totalSteps, String message);
        void onComplete(boolean ok, String errorMessage);
    }

    static List<Car> list(Context c) {
        List<Car> cars = new ArrayList<Car>();
        try {
            JSONArray all = new JSONArray(new String(readAsset(c, "welcome/cars.json"), "UTF-8"));
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i);
                cars.add(new Car(o.getString("id"), o.getString("name"), o.getInt("rev")));
            }
        } catch (Exception ignored) { }
        return cars;
    }

    /**
     * Finds a car by ID across both bundled packs and downloaded on-demand extended OEM packs.
     * Returns null when id is empty (vehicle-neutral) or when an extended pack is not yet downloaded.
     */
    static Car find(Context c, String id) {
        if (id == null || id.trim().isEmpty()) return null;
        String wanted = id.trim();
        for (Car car : list(c)) if (car.id.equals(wanted)) return car;
        PhoneUiPolicy.PaintOption po = PhoneUiPolicy.findPaint(wanted);
        if (po != null && po.onDemand && isDownloaded(c, wanted)) {
            String model = PhoneUiPolicy.modelDisplayName(PhoneUiPolicy.modelForCarId(wanted));
            return new Car(wanted, model + " \u00B7 " + po.fullName + " (3D)", 1);
        }
        return null;
    }

    static boolean isBundled(Context c, String id) {
        if (id == null || id.trim().isEmpty()) return true;
        String wanted = id.trim();
        for (Car car : list(c)) if (car.id.equals(wanted)) return true;
        return false;
    }

    static boolean isDownloaded(Context c, String id) {
        if (c == null || id == null || id.trim().isEmpty()) return false;
        File f1 = downloadedPackFile(c, id, 1);
        File f2 = downloadedPackFile(c, id, 2);
        return f1 != null && f2 != null && f1.isFile() && f2.isFile()
            && f1.length() > 32768 && f2.length() > 32768;
    }

    static boolean isAvailableLocally(Context c, String id) {
        return isBundled(c, id) || isDownloaded(c, id);
    }

    static File downloadedPackFile(Context c, String id, int style) {
        if (c == null || id == null) return null;
        String safeId = sanitizeId(id);
        if (safeId.isEmpty()) return null;
        int safeStyle = (style == 2) ? 2 : 1;
        File dir = new File(c.getFilesDir(), "welcome-packs");
        return new File(dir, safeId + "-" + safeStyle + ".hkw");
    }

    /** Returns signed HKW1 bytes from permanent on-demand storage first, then bundled APK assets. */
    static byte[] pack(Context c, String id, int style) throws IOException {
        File dl = downloadedPackFile(c, id, style);
        if (dl != null && dl.isFile() && dl.length() > 32768) {
            return readFile(dl);
        }
        return readAsset(c, "welcome/" + sanitizeId(id) + "-" + ((style == 2) ? 2 : 1) + ".hkw");
    }

    /**
     * Returns the exact byte offset where the raw H.264 MP4 begins inside a signed HKW1 welcome pack,
     * or -1 if the header is invalid. Layout: "HKW1" (4) + sigLen (2) + sig + idLen (2) + id + meta (15).
     */
    static int videoOffset(byte[] hkw) {
        if (hkw == null || hkw.length < 32) return -1;
        if (hkw[0] != 'H' || hkw[1] != 'K' || hkw[2] != 'W' || hkw[3] != '1') return -1;
        int sigLen = ((hkw[4] & 0xFF) << 8) | (hkw[5] & 0xFF);
        int bodyPos = 6 + sigLen;
        if (bodyPos + 2 > hkw.length) return -1;
        int idLen = ((hkw[bodyPos] & 0xFF) << 8) | (hkw[bodyPos + 1] & 0xFF);
        int mp4Pos = bodyPos + 2 + idLen + 15; // rev(4) + style(1) + 5*short(10)
        if (mp4Pos < 0 || mp4Pos + 12 >= hkw.length) return -1;
        return mp4Pos;
    }

    /** Validates that bytes are a well-formed HKW1 pack containing a real MP4 'ftyp' header. */
    static boolean isValidHkwPack(byte[] hkw) {
        int off = videoOffset(hkw);
        if (off < 0 || off + 8 > hkw.length) return false;
        String box = new String(hkw, off + 4, 4, StandardCharsets.US_ASCII);
        return "ftyp".equals(box);
    }

    /**
     * Downloads both signed HKW1 styles (Precision 3s + Sport 5s, ~2.5 MB total) for an extended OEM
     * color pack from GitHub Releases into permanent app storage, validating every file before saving.
     */
    static void downloadPackAsync(final Context ctx, final String carId, final String displayName,
                                  final DownloadCallback cb) {
        final Context appCtx = ctx.getApplicationContext();
        final String safeId = sanitizeId(carId);
        new Thread(() -> {
            if (safeId.isEmpty()) {
                cb.onComplete(false, "Invalid color pack ID");
                return;
            }
            File dir = new File(appCtx.getFilesDir(), "welcome-packs");
            if (!dir.exists()) dir.mkdirs();
            try {
                for (int style = 1; style <= 2; style++) {
                    String label = (style == 1) ? "Precision 3s" : "Sport 5s";
                    cb.onProgress(style, 2, "Downloading " + displayName + " (" + label + " \u00B7 " + style + "/2)\u2026");
                    String url = CLOUD_PACK_BASE_URL + safeId + "-" + style + ".hkw";
                    byte[] payload = httpGetBytes(url);
                    if (!isValidHkwPack(payload)) {
                        cb.onComplete(false, "Downloaded file failed HKW1 integrity check");
                        return;
                    }
                    File target = downloadedPackFile(appCtx, safeId, style);
                    File tmp = new File(dir, safeId + "-" + style + ".tmp");
                    FileOutputStream fos = new FileOutputStream(tmp);
                    try {
                        fos.write(payload);
                        fos.flush();
                    } finally {
                        fos.close();
                    }
                    if (!tmp.renameTo(target)) {
                        if (target.exists()) target.delete();
                        tmp.renameTo(target);
                    }
                }
                cb.onComplete(true, null);
            } catch (IOException e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Network error";
                if (msg.contains("404")) {
                    msg = displayName + " 3D pack is coming soon \u2014 request it in the community to prioritize it!";
                }
                cb.onComplete(false, msg);
            }
        }, "Hackura-welcome-dl").start();
    }

    /**
     * Extracts the raw 1920x720 3D Blender MP4 from either a bundled or downloaded HKW1 pack into
     * cacheDir for live phone studio preview. Reuses cached MP4 when size matches.
     */
    static File extractVideoToCache(Context c, String id, int style) throws IOException {
        if (c == null || id == null || id.trim().isEmpty()) return null;
        int safeStyle = (style == 2) ? 2 : 1;
        String safeId = sanitizeId(id);
        if (safeId.isEmpty()) return null;
        byte[] data = pack(c, safeId, safeStyle);
        int offset = videoOffset(data);
        if (offset < 0) return null;
        int expectedLen = data.length - offset;
        File dir = new File(c.getCacheDir(), "welcome-previews");
        if (!dir.exists()) dir.mkdirs();
        File out = new File(dir, safeId + "-" + safeStyle + ".mp4");
        if (out.isFile() && out.length() == expectedLen) return out;
        File tmp = new File(dir, safeId + "-" + safeStyle + ".tmp");
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            fos.write(data, offset, expectedLen);
            fos.flush();
        } finally {
            fos.close();
        }
        if (!tmp.renameTo(out)) {
            if (out.exists()) out.delete();
            tmp.renameTo(out);
        }
        return out;
    }

    private static byte[] httpGetBytes(String urlStr) throws IOException {
        String current = urlStr;
        for (int hops = 0; hops < 5; hops++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", "HackuraLauncher-Android");
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect");
                current = loc;
                continue;
            }
            if (code != 200) {
                conn.disconnect();
                throw new IOException("HTTP " + code);
            }
            InputStream in = conn.getInputStream();
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[32768];
                int total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > MAX_HKW_BYTES) throw new IOException("Pack exceeds 2 MB limit");
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            } finally {
                in.close();
                conn.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    private static String sanitizeId(String id) {
        return id == null ? "" : id.trim().replaceAll("[^a-zA-Z0-9_-]", "");
    }

    private static byte[] readFile(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toByteArray();
        } finally { in.close(); }
    }

    private static byte[] readAsset(Context c, String asset) throws IOException {
        InputStream in = c.getAssets().open(asset);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toByteArray();
        } finally { in.close(); }
    }
}
