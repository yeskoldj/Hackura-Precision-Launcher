package com.ysk.hackuracast;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.webkit.CookieManager;

import java.util.List;

/**
 * Tracks and detects signed-in WebView sessions shared between PhoneLoginActivity
 * and CarBrowserPresentation (same app process & CookieManager).
 */
public final class SessionAuth {
    private static final String PREFS = "hackura_car_auth";

    private SessionAuth() { }

    public static String appKey(String url) {
        String key = CarBrowserPresentation.sessionDomainKey(url);
        return (key == null || key.isEmpty()) ? "generic" : key;
    }

    /** Inspects live WebView cookies to detect real authenticated sessions (even if signed in from the car). */
    public static boolean hasAuthCookie(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        try {
            CookieManager cm = CookieManager.getInstance();
            if (cm == null) return false;
            String key = appKey(url);
            if ("youtube".equals(key) || "yt_music".equals(key)) {
                return containsAny(cm.getCookie("https://m.youtube.com"),
                        "SAPISID=", "__Secure-3PSID=", "__Secure-1PSID=", "HSID=", "SSID=")
                    || containsAny(cm.getCookie("https://www.youtube.com"),
                        "SAPISID=", "__Secure-3PSID=", "__Secure-1PSID=", "HSID=", "SSID=")
                    || containsAny(cm.getCookie("https://music.youtube.com"),
                        "SAPISID=", "__Secure-3PSID=", "__Secure-1PSID=", "HSID=", "SSID=");
            }
            if ("browser".equals(key)) {
                return containsAny(cm.getCookie("https://www.google.com"),
                    "SAPISID=", "__Secure-3PSID=", "__Secure-1PSID=", "HSID=");
            }
            if ("spotify".equals(key)) {
                return containsAny(cm.getCookie("https://open.spotify.com"), "sp_dc=", "sp_key=");
            }
            if ("netflix".equals(key)) {
                return containsAny(cm.getCookie("https://www.netflix.com"), "NetflixId=", "SecureNetflixId=");
            }
            if ("crunchyroll".equals(key)) {
                return containsAny(cm.getCookie("https://www.crunchyroll.com"), "etp_rt=", "c_userid=");
            }
            if ("plex".equals(key)) {
                return containsAny(cm.getCookie("https://app.plex.tv"), "plex_tv_auth=", "_plex_tv_session=")
                    || containsAny(cm.getCookie("https://plex.tv"), "plex_tv_auth=", "_plex_tv_session=");
            }
            if ("prime".equals(key)) {
                return containsAny(cm.getCookie("https://www.primevideo.com"), "at-main=", "sess-at-main=", "x-main=");
            }
            if ("disney".equals(key)) {
                return containsAny(cm.getCookie("https://www.disneyplus.com"), "BAM_AUTH=", "access_token=", "refresh_token=");
            }
            if ("twitch".equals(key)) {
                return containsAny(cm.getCookie("https://www.twitch.tv"), "auth-token=", "twilight-user=");
            }
            if ("soundcloud".equals(key)) {
                return containsAny(cm.getCookie("https://soundcloud.com"), "oauth_token=");
            }
            String raw = cm.getCookie(url);
            return containsAny(raw, "sessionid=", "auth_token=", "access_token=", "remember_user_token=");
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isSignedIn(Context ctx, String url) {
        if (ctx == null || url == null || url.trim().isEmpty() || AppCatalog.ACTION_ANDROID_AUTO.equals(url)) {
            return false;
        }
        String key = appKey(url);
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean cookieOk = hasAuthCookie(url);
        if (cookieOk) {
            if (!sp.getBoolean("signed_" + key, false)) {
                sp.edit()
                    .putBoolean("signed_" + key, true)
                    .putLong("signed_ts_" + key, System.currentTimeMillis())
                    .apply();
            }
            return true;
        }
        return sp.getBoolean("signed_" + key, false);
    }

    public static void markSignedIn(Context ctx, String url, boolean signedIn) {
        if (ctx == null || url == null) return;
        String key = appKey(url);
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (signedIn) {
            ed.putBoolean("signed_" + key, true).putLong("signed_ts_" + key, System.currentTimeMillis());
        } else {
            ed.remove("signed_" + key).remove("signed_ts_" + key);
        }
        ed.apply();
    }

    /** Clears saved sign-in flag and expires cookies for this app's host(s). */
    public static void clearAppSession(Context ctx, String url) {
        if (ctx == null || url == null) return;
        String key = appKey(url);
        markSignedIn(ctx, url, false);
        try {
            ctx.getSharedPreferences("hackura_car_sessions", Context.MODE_PRIVATE).edit()
                .remove("url_" + key)
                .remove("ts_" + key)
                .apply();
        } catch (Exception ignored) { }

        try {
            CookieManager cm = CookieManager.getInstance();
            if (cm == null) return;
            String[] hosts = hostsForKey(key, url);
            for (String h : hosts) {
                expireCookiesForOrigin(cm, "https://" + h);
            }
            cm.flush();
        } catch (Throwable ignored) { }
    }

    public static int countSignedIn(Context ctx, List<AppCatalog.AppEntry> entries) {
        if (ctx == null || entries == null) return 0;
        int n = 0;
        for (AppCatalog.AppEntry e : entries) {
            if (e != null && !AppCatalog.ACTION_ANDROID_AUTO.equals(e.url) && isSignedIn(ctx, e.url)) {
                n++;
            }
        }
        return n;
    }

    private static String[] hostsForKey(String key, String url) {
        if ("youtube".equals(key) || "yt_music".equals(key)) {
            return new String[] { "m.youtube.com", "www.youtube.com", "music.youtube.com", "youtube.com", "accounts.google.com" };
        }
        if ("plex".equals(key)) {
            return new String[] { "app.plex.tv", "plex.tv", "clients.plex.tv" };
        }
        if ("spotify".equals(key)) {
            return new String[] { "open.spotify.com", "accounts.spotify.com", "spotify.com" };
        }
        if ("netflix".equals(key)) {
            return new String[] { "www.netflix.com", "netflix.com" };
        }
        if ("crunchyroll".equals(key)) {
            return new String[] { "www.crunchyroll.com", "sso.crunchyroll.com", "crunchyroll.com" };
        }
        try {
            String host = Uri.parse(url).getHost();
            if (host != null && !host.isEmpty()) return new String[] { host };
        } catch (Exception ignored) { }
        return new String[0];
    }

    private static void expireCookiesForOrigin(CookieManager cm, String origin) {
        String existing = cm.getCookie(origin);
        if (existing == null || existing.trim().isEmpty()) return;
        String host = Uri.parse(origin).getHost();
        String[] pairs = existing.split(";");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String name = pair.substring(0, eq).trim();
            if (name.isEmpty()) continue;
            cm.setCookie(origin, name + "=; Max-Age=0; Path=/");
            if (host != null && host.contains(".")) {
                cm.setCookie(origin, name + "=; Max-Age=0; Domain=." + host + "; Path=/");
                int firstDot = host.indexOf('.');
                String root = host.substring(firstDot);
                if (root.indexOf('.', 1) > 0) {
                    cm.setCookie(origin, name + "=; Max-Age=0; Domain=" + root + "; Path=/");
                }
            }
        }
    }

    private static boolean containsAny(String cookieHeader, String... tokens) {
        if (cookieHeader == null || cookieHeader.isEmpty()) return false;
        for (String tok : tokens) {
            if (cookieHeader.contains(tok)) return true;
        }
        return false;
    }
}
