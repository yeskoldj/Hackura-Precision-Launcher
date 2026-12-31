package com.ysk.hackuracast;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Updates this app from the project's GitHub releases, without a laptop.
 * Android itself refuses an APK that is not signed with the same key as the installed one.
 */
final class AppUpdater {
    private static final String TAG = "HackuraUpdate";
    private static final String API = "https://api.github.com/repos/yeskoldj/Hackura-Precision-Launcher/releases/latest";
    /** Same project at its next address: GitHub names the downloads after it once the repository moves. */
    private static final String NEXT_API = "https://api.github.com/repos/HackuraProject/hackura/releases/latest";
    private static final String[] FILES = {
        "https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/download/",
        "https://github.com/HackuraProject/hackura/releases/download/"
    };
    private static final Pattern APK = Pattern.compile("HackuraLauncher-v?(\\d+(?:\\.\\d+){0,3})\\.apk");
    /** Official zero-OEM universal vehicle APK published on GitHub Releases. */
    private static final Pattern VEHICLE_APK = Pattern.compile("HackuraVehicle-mirror(\\d{1,3})\\.apk");
    /** A release is named after both apps, for example v5.2-mirror22. */
    private static final Pattern VEHICLE = Pattern.compile("mirror(\\d{1,3})");
    private static final long BG_CHECK_MS = 2L * 3600L * 1000L; // 2-hour lightweight background check
    private static final long ACTIVE_CHECK_COOLDOWN_MS = 15L * 60L * 1000L; // 15-min cooldown on app/car connect
    private static final int MAX_BYTES = 60 * 1024 * 1024;

    static final class Release {
        final String version, url;
        Release(String version, String url) { this.version = version; this.url = url; }
    }

    static final class VehicleRelease {
        final int mirrorVersion;
        final String name, url;
        VehicleRelease(int mirrorVersion, String name, String url) {
            this.mirrorVersion = mirrorVersion;
            this.name = name;
            this.url = url;
        }
    }

    /** Text for the update row; the activity repaints it when it changes. */
    static volatile String status = "";
    static volatile String busyLabel = "";
    static volatile Release available;
    static volatile VehicleRelease vehicleAvailable;
    static volatile boolean busy;
    static volatile Runnable listener;
    private static volatile java.lang.ref.WeakReference<Activity> activeInstallActivity;
    private static final android.os.Handler MAIN_HANDLER = new android.os.Handler(android.os.Looper.getMainLooper());
    private static Runnable installWatchdog;

    private static synchronized void armInstallWatchdog(final Context c, long delayMs) {
        cancelInstallWatchdog();
        installWatchdog = new Runnable() {
            @Override public void run() {
                if (!busy) return;
                busy = false;
                busyLabel = "";
                say(c, "Android installer did not appear. Tap Update to try again.");
            }
        };
        MAIN_HANDLER.postDelayed(installWatchdog, delayMs);
    }

    private static synchronized void cancelInstallWatchdog() {
        if (installWatchdog != null) {
            MAIN_HANDLER.removeCallbacks(installWatchdog);
            installWatchdog = null;
        }
    }

    static void say(Context c, String text) {
        status = text;
        Runnable r = listener;
        if (r != null) new android.os.Handler(c.getMainLooper()).post(r);
    }

    static String installed(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    /** True when a is a higher version than b: 4.10 is newer than 4.9. */
    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        try {
            for (int i = 0; i < Math.max(x.length, y.length); i++) {
                int m = i < x.length ? Integer.parseInt(x[i]) : 0, n = i < y.length ? Integer.parseInt(y[i]) : 0;
                if (m != n) return m > n;
            }
        } catch (NumberFormatException e) { return false; }
        return false;
    }

    static void checkOncePerDay(Context c) {
        scheduleDailyCheck(c);
        SharedPreferences p = c.getSharedPreferences("hackura_update", Context.MODE_PRIVATE);
        if (Math.abs(System.currentTimeMillis() - p.getLong("checked", 0L)) > ACTIVE_CHECK_COOLDOWN_MS) check(c, false);
    }

    /** Schedules an idempotent 2-hour JobScheduler check so updates are detected quickly with near-zero battery use. */
    static void scheduleDailyCheck(Context context) {
        try {
            Context c = context.getApplicationContext();
            android.app.job.JobScheduler js = (android.app.job.JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            SharedPreferences p = c.getSharedPreferences("hackura_update", Context.MODE_PRIVATE);
            boolean intervalChanged = p.getLong("job_interval_ms", 0L) != BG_CHECK_MS;
            if (!intervalChanged && js.getPendingJob(UpdateCheckJobService.JOB_ID) != null) return;
            android.content.ComponentName cn = new android.content.ComponentName(c, UpdateCheckJobService.class);
            android.app.job.JobInfo info = new android.app.job.JobInfo.Builder(UpdateCheckJobService.JOB_ID, cn)
                .setPeriodic(BG_CHECK_MS)
                .setRequiredNetworkType(android.app.job.JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build();
            if (js.schedule(info) == android.app.job.JobScheduler.RESULT_SUCCESS) {
                p.edit().putLong("job_interval_ms", BG_CHECK_MS).apply();
            }
        } catch (Throwable ignored) { }
    }

    static void check(final Context context, final boolean asked) {
        checkAsync(context, asked, null);
    }

    static void checkAsync(final Context context, final boolean asked, final Runnable onDone) {
        if (busy) {
            if (onDone != null) onDone.run();
            return;
        }
        busy = true;
        final Context c = context.getApplicationContext();
        if (asked) say(c, "Checking GitHub\u2026");
        new Thread(new Runnable() { @Override public void run() {
            try {
                SharedPreferences sp = c.getSharedPreferences("hackura_update", Context.MODE_PRIVATE);
                String json = readReleasesJsonCached(sp);
                Release found = parse(json);
                VehicleRelease vFound = parseVehicle(json);
                SharedPreferences.Editor saved = sp.edit().putLong("checked", System.currentTimeMillis());
                int vehicle = Math.max(vehicle(new JSONObject(json).optString("tag_name")), vFound != null ? vFound.mirrorVersion : 0);
                if (vehicle > 0) saved.putInt("vehicle", vehicle);
                if (vFound != null) {
                    saved.putInt("vehicle_apk_ver", vFound.mirrorVersion)
                        .putString("vehicle_apk_name", vFound.name)
                        .putString("vehicle_apk_url", vFound.url);
                }
                saved.apply();
                available = found != null && newer(found.version, installed(c)) ? found : null;
                vehicleAvailable = vFound;
                int carVer = c.getSharedPreferences("hackura_cast_prefs", Context.MODE_PRIVATE).getInt("car_version", 0);
                busy = false;
                say(c, formatCheckStatus(available, vFound, carVer, asked));
                notifyIfUpdateAvailable(c, available, vFound, carVer);
            } catch (Exception e) {
                Log.w(TAG, "CHECK_ERR " + e);
                busy = false;
                String msg = (e.getMessage() != null && e.getMessage().contains("403"))
                    ? "GitHub rate limit reached on this network. Try again in a few minutes."
                    : "Could not reach GitHub. Check your internet connection.";
                say(c, asked ? msg : "");
            } finally {
                if (onDone != null) onDone.run();
            }
        } }, "Hackura-update-check").start();
    }

    /**
     * Reads GitHub releases/latest with If-None-Match (ETag) caching.
     * GitHub explicitly exempts 304 Not Modified replies from the 60 req/hr CGNAT rate limit.
     */
    private static String readReleasesJsonCached(SharedPreferences sp) throws IOException {
        // A moved repository answers at the old address with a redirect; the new one covers a redirect that is gone.
        String body = readReleasesJson(sp, API);
        if (body == null) body = readReleasesJson(sp, NEXT_API);
        if (body == null) throw new IOException("HTTP 404");
        return body;
    }

    /** Null when nothing is published at that address. */
    private static String readReleasesJson(SharedPreferences sp, String api) throws IOException {
        String cachedEtag = sp.getString("releases_etag", "");
        String cachedJson = sp.getString("releases_json", "");
        HttpURLConnection http = (HttpURLConnection) new URL(api).openConnection();
        http.setConnectTimeout(15000);
        http.setReadTimeout(20000);
        http.setRequestProperty("User-Agent", "HackuraLauncher");
        http.setRequestProperty("Accept", "application/vnd.github+json");
        if (!cachedEtag.isEmpty() && !cachedJson.isEmpty()) {
            http.setRequestProperty("If-None-Match", cachedEtag);
        }
        try {
            int code = http.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED && !cachedJson.isEmpty()) {
                return cachedJson;
            }
            if (code == 404) return null;
            if (code != 200) {
                if (code == 403 && !cachedJson.isEmpty()) return cachedJson;
                throw new IOException("HTTP " + code);
            }
            InputStream in = http.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(in, out, 1024 * 1024);
            String body = new String(out.toByteArray(), "UTF-8");
            String etag = http.getHeaderField("ETag");
            SharedPreferences.Editor ed = sp.edit().putString("releases_json", body);
            if (etag != null && !etag.trim().isEmpty()) ed.putString("releases_etag", etag.trim());
            ed.apply();
            return body;
        } finally {
            http.disconnect();
        }
    }

    static void invalidateEtagCache(Context c) {
        if (c == null) return;
        c.getApplicationContext().getSharedPreferences("hackura_update", Context.MODE_PRIVATE)
            .edit().remove("releases_etag").remove("checked").apply();
    }

    /** Posts a single non-spam Android notification when a newer phone or vehicle update is found. */
    private static void notifyIfUpdateAvailable(Context c, Release phoneUpd, VehicleRelease vehRel, int carVer) {
        boolean hasPhone = phoneUpd != null;
        boolean hasVeh = vehRel != null && carVer > 0 && vehRel.mirrorVersion > carVer;
        postUpdateNotification(c, hasPhone ? phoneUpd.version : "", hasVeh ? vehRel.mirrorVersion : 0, hasPhone, hasVeh);
    }

    /**
     * Shared notification publisher used by BOTH 2-hour OTA polling and instant FCM push so
     * channel hackura_updates_v2, notification ID 4043, and notified_key deduplication stay unified.
     */
    static boolean postUpdateNotification(Context c, String phoneVer, int vehVer, boolean hasPhone, boolean hasVeh) {
        if (c == null || (!hasPhone && !hasVeh)) return false;
        String key = FcmReleasePolicy.dedupKey(phoneVer, vehVer, hasPhone, hasVeh);
        SharedPreferences p = c.getApplicationContext().getSharedPreferences("hackura_update", Context.MODE_PRIVATE);
        if (key.equals(p.getString("notified_key", ""))) return false;
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            String chId = "hackura_updates_v2";
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                    chId, "Hackura Updates", android.app.NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Alerts when a new Hackura Launcher or Acura vehicle update is published.");
                nm.createNotificationChannel(ch);
            }
            String title;
            String text;
            if (hasPhone && hasVeh) {
                title = "Hackura Update Ready: v" + phoneVer + " & mirror" + vehVer;
                text = "Tap to update your phone app and send vehicle mirror" + vehVer + " over Wi-Fi.";
            } else if (hasPhone) {
                title = "Hackura Phone Update Ready: v" + phoneVer;
                text = "Phone app update available. Tap to review What's New and install.";
            } else {
                title = "Acura Vehicle Update Ready: mirror" + vehVer;
                text = "Connect Hands-Free Standby and tap Download & Update Vehicle (no laptop needed).";
            }
            Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(c, 4043, open, flags);
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new android.app.Notification.Builder(c, chId)
                : new android.app.Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new android.app.Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pi);
            nm.notify(4043, b.build());
            p.edit().putString("notified_key", key).apply();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Formats the update-check status line, comparing the vehicle release against the car's installed mirror version. */
    static String formatCheckStatus(Release phoneUpdate, VehicleRelease vehicleRelease, int installedVehicleVersion, boolean asked) {
        if (phoneUpdate != null) return "Version " + phoneUpdate.version + " is available.";
        if (!asked) return "";
        if (vehicleRelease != null) {
            if (installedVehicleVersion >= vehicleRelease.mirrorVersion) {
                return "Phone app and vehicle are up to date.";
            }
            if (installedVehicleVersion > 0) {
                return "Phone app is up to date. Vehicle update mirror" + vehicleRelease.mirrorVersion + " is available.";
            }
            return "Phone app is up to date. Connect to vehicle to check for vehicle updates.";
        }
        return "You have the latest version.";
    }

    /** The vehicle version in a release tag, or 0. */
    static int vehicle(String tag) {
        Matcher m = VEHICLE.matcher(tag);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /** Newest published vehicle version this phone knows about. */
    static int latestVehicle(Context c) {
        return Math.max(WhatsNew.LATEST_VEHICLE, c.getSharedPreferences("hackura_update", Context.MODE_PRIVATE).getInt("vehicle", 0));
    }

    /** Only the project's own release downloads, at either address. GitHub ignores case in owner and repository. */
    static boolean official(String url) {
        for (String base : FILES) if (url != null && url.regionMatches(true, 0, base, 0, base.length())) return true;
        return false;
    }

    static Release parse(String json) throws org.json.JSONException {
        JSONArray files = new JSONObject(json).getJSONArray("assets");
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.getJSONObject(i);
            Matcher m = APK.matcher(f.optString("name"));
            String url = f.optString("browser_download_url");
            if (m.matches() && official(url)) return new Release(m.group(1), url);
        }
        return null;
    }

    static VehicleRelease parseVehicle(String json) throws org.json.JSONException {
        JSONArray files = new JSONObject(json).getJSONArray("assets");
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.getJSONObject(i);
            String name = f.optString("name");
            Matcher m = VEHICLE_APK.matcher(name);
            String url = f.optString("browser_download_url");
            if (m.matches() && official(url)) {
                return new VehicleRelease(Integer.parseInt(m.group(1)), name, url);
            }
        }
        return null;
    }

    static VehicleRelease cachedVehicle(Context c) {
        VehicleRelease live = vehicleAvailable;
        if (live != null) return live;
        SharedPreferences p = c.getSharedPreferences("hackura_update", Context.MODE_PRIVATE);
        int ver = p.getInt("vehicle_apk_ver", 0);
        String name = p.getString("vehicle_apk_name", "");
        String url = p.getString("vehicle_apk_url", "");
        if (ver > 0 && official(url)) return new VehicleRelease(ver, name, url);
        return null;
    }

    /** Downloads the official universal zero-OEM vehicle APK from GitHub Releases and sends it over Wi-Fi. */
    static void downloadAndSendVehicle(final Context context, final VehicleRelease rel) {
        if (rel == null || !official(rel.url) || CastService.otaBusy) return;
        final Context c = context.getApplicationContext();
        CastService.otaBusy = true;
        CastService.otaStatus = "Downloading vehicle mirror" + rel.mirrorVersion + " from GitHub\u2026";
        Runnable r0 = listener;
        if (r0 != null) new android.os.Handler(c.getMainLooper()).post(r0);
        new Thread(new Runnable() { @Override public void run() {
            File apk = new File(c.getCacheDir(), "github-vehicle-ota.apk");
            try {
                read(rel.url, MAX_BYTES, apk);
                VehicleOtaSender.PrepResult prep = VehicleOtaSender.validateLocalApk(c, apk);
                if (!prep.ok) throw new IOException(prep.error);
                CastService.otaBusy = false; // CastService.sendVehicleOta acquires otaBusy
                Intent svc = new Intent(c, CastService.class)
                    .setAction(CastService.ACTION_SEND_VEHICLE_OTA)
                    .putExtra(CastService.EXTRA_OTA_PATH, apk.getAbsolutePath());
                c.startService(svc);
            } catch (Exception e) {
                Log.w(TAG, "VEHICLE_DL_ERR " + e);
                CastService.otaBusy = false;
                CastService.otaStatus = "Could not download vehicle update: " + e.getMessage();
                Runnable r = listener;
                if (r != null) new android.os.Handler(c.getMainLooper()).post(r);
            }
        } }, "Hackura-vehicle-dl").start();
    }

    /** Downloads the new version and hands it to Android, which shows its own confirmation. */
    static void install(final Activity activity) {
        final Release r = available;
        if (r == null || busy) return;
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            say(activity, "Allow Hackura Launcher to install updates, then come back and tap Update.");
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName())));
            return;
        }
        activeInstallActivity = new java.lang.ref.WeakReference<Activity>(activity);
        busy = true;
        busyLabel = "Downloading\u2026";
        final Context c = activity.getApplicationContext();
        say(c, "Downloading v" + r.version + "\u2026 Please wait.");
        new Thread(new Runnable() { @Override public void run() {
            File apk = new File(c.getCacheDir(), "update.apk");
            boolean committed = false;
            try {
                readWithProgress(r.url, MAX_BYTES, apk, new ProgressCallback() {
                    private int lastPct = -1;
                    @Override public void onProgress(int pct) {
                        if (pct >= 0 && pct != lastPct && (pct - lastPct >= 5 || pct == 100)) {
                            lastPct = pct;
                            busyLabel = "Downloading\u2026 " + pct + "%";
                            say(c, "Downloading v" + r.version + "\u2026 " + pct + "%");
                        }
                    }
                });
                busyLabel = "Preparing installer\u2026";
                say(c, "Verifying v" + r.version + "\u2026 Please wait.");
                PackageInfo next = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
                PackageInfo now = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
                if (next == null || !c.getPackageName().equals(next.packageName) || next.getLongVersionCode() <= now.getLongVersionCode())
                    throw new IOException("not a newer Hackura Launcher");
                busyLabel = "Preparing installer \u2014 wait 3\u20135s\u2026";
                say(c, "Preparing Android installer for v" + r.version + "\u2026 Please wait 3\u20135 seconds for the update prompt (do not tap again).");
                commit(c, apk);
                committed = true;
                armInstallWatchdog(c, 25000L);
            } catch (SecurityException e) {
                Log.w(TAG, "INSTALL_SECURITY_ERR " + e);
                say(c, "Blocked by phone security (on Samsung, turn OFF Settings \u2192 Security & privacy \u2192 Auto Blocker temporarily, allow Install unknown apps, and retry).");
            } catch (Exception e) {
                Log.w(TAG, "INSTALL_ERR " + e);
                String detail = e.getMessage() != null && !e.getMessage().trim().isEmpty()
                    ? e.getMessage().trim() : e.getClass().getSimpleName();
                if (detail.length() > 70) detail = detail.substring(0, 70);
                say(c, "Update failed (" + detail + "). Check internet / Samsung Auto Blocker, or install the APK from GitHub Releases.");
            } finally {
                apk.delete();
                if (!committed) {
                    busy = false;
                    busyLabel = "";
                }
            }
        } }, "Hackura-update").start();
    }

    private static boolean isSelfInstaller(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.content.pm.InstallSourceInfo info = c.getPackageManager().getInstallSourceInfo(c.getPackageName());
                if (info != null && c.getPackageName().equals(info.getInstallingPackageName())) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static void commit(Context c, File apk) throws IOException {
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(c.getPackageName());
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(isSelfInstaller(c)
                ? PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                : PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        int id = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(id);
        try {
            InputStream in = new FileInputStream(apk);
            OutputStream out = session.openWrite("base.apk", 0, apk.length());
            try { copy(in, out, MAX_BYTES); session.fsync(out); } finally { in.close(); out.close(); }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(c, id, new Intent(c, Result.class), flags).getIntentSender());
        } catch (IOException | RuntimeException e) { session.abandon(); throw e; }
        finally { session.close(); }
    }

    private interface ProgressCallback {
        void onProgress(int pct);
    }

    private static byte[] read(String address, int limit, File to) throws IOException {
        return readWithProgress(address, limit, to, null);
    }

    private static byte[] readWithProgress(String address, int limit, File to, ProgressCallback cb) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(address).openConnection();
        http.setConnectTimeout(15000);
        http.setReadTimeout(45000);
        http.setRequestProperty("User-Agent", "HackuraLauncher");
        http.setRequestProperty("Accept", to == null ? "application/vnd.github+json" : "application/octet-stream");
        try {
            if (http.getResponseCode() != 200) throw new IOException("HTTP " + http.getResponseCode());
            long expected = http.getContentLengthLong();
            InputStream in = http.getInputStream();
            if (to == null) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                copy(in, out, limit, expected, cb);
                return out.toByteArray();
            }
            FileOutputStream out = new FileOutputStream(to);
            try { copy(in, out, limit, expected, cb); } finally { out.close(); }
            return null;
        } finally { http.disconnect(); }
    }

    private static void copy(InputStream in, OutputStream out, int limit) throws IOException {
        copy(in, out, limit, -1L, null);
    }

    private static void copy(InputStream in, OutputStream out, int limit, long expected, ProgressCallback cb) throws IOException {
        byte[] b = new byte[65536];
        int n, total = 0;
        while ((n = in.read(b)) > 0) {
            if ((total += n) > limit) throw new IOException("too big");
            out.write(b, 0, n);
            if (cb != null && expected > 0L) {
                cb.onProgress((int) Math.min(100L, (total * 100L) / expected));
            }
        }
    }

    /** Android's answer. Not exported: only this app's own install sessions reach it. */
    public static final class Result extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent intent) {
            int code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                busyLabel = "Confirm on Android prompt\u2026";
                armInstallWatchdog(c, 20000L);
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    java.lang.ref.WeakReference<Activity> ref = activeInstallActivity;
                    Activity act = ref != null ? ref.get() : null;
                    try {
                        if (act != null && !act.isFinishing() && !act.isDestroyed()) {
                            act.startActivity(confirm);
                        } else {
                            c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        }
                    } catch (RuntimeException e) {
                        Log.w(TAG, "CONFIRM_LAUNCH_ERR " + e);
                        try { c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (RuntimeException ignored) { }
                    }
                }
                say(c, "Confirm the update on the Android prompt. The app will close briefly while updating.");
            } else if (code == PackageInstaller.STATUS_SUCCESS) {
                cancelInstallWatchdog();
                busy = false;
                busyLabel = "";
                available = null;
                say(c, "Updated.");
            } else {
                cancelInstallWatchdog();
                busy = false;
                busyLabel = "";
                String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Log.w(TAG, "INSTALL_STATUS " + code + " " + msg);
                if (code == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    say(c, "Update cancelled. On Samsung phones, check Settings \u2192 Security & privacy \u2192 Auto Blocker (OFF) and allow Install unknown apps, then tap Update again.");
                } else {
                    say(c, "Android refused the update (" + code + "). Your current version still works.");
                }
            }
        }
    }
}
