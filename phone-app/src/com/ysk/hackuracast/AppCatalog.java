package com.ysk.hackuracast;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Categorized Car Web App catalog, user ordering, custom apps, and themes for Hackura Cast v3.
 * Synced over TCP port 5299 to CarLauncherView on the RDX head unit.
 */
public final class AppCatalog {
    public static final String ACTION_ANDROID_AUTO = "action://android-auto";
    private static final String PREFS = "hackura_cast_catalog";
    private static final String KEY_STATE = "catalog_json_v1";

    public static final String CAT_CORE = "Core";
    public static final String CAT_VIDEO = "Video & Streaming";
    public static final String CAT_MUSIC = "Music & Radio";
    public static final String CAT_WEB = "Web & Utility";
    public static final String CAT_CUSTOM = "Custom";

    public static final class AppEntry {
        public final String id;
        public final String category;
        public String name;
        public String subtitle;
        public String url;
        public String icon;
        public int color;
        public boolean desktop;
        public boolean enabled;
        public boolean custom;

        public AppEntry(String id, String category, String name, String subtitle, String url,
                String icon, int color, boolean desktop, boolean enabled, boolean custom) {
            this.id = id;
            this.category = category;
            this.name = name;
            this.subtitle = subtitle;
            this.url = url;
            this.icon = icon;
            this.color = color;
            this.desktop = desktop;
            this.enabled = enabled;
            this.custom = custom;
        }
    }

    public static final class ThemeOption {
        public final String id;
        public final String label;
        public final int accent;
        public final int bg;
        public ThemeOption(String id, String label, int accent, int bg) {
            this.id = id; this.label = label; this.accent = accent; this.bg = bg;
        }
    }

    public static final ThemeOption[] THEMES = new ThemeOption[] {
        new ThemeOption("acura_precision", "Racing Red", 0xFFFF0033, 0xFF0A0E17),
        new ThemeOption("midnight_blue", "Midnight Blue", 0xFF0EA5E9, 0xFF060B18),
        new ThemeOption("emerald_carbon", "Emerald Carbon", 0xFF10B981, 0xFF070D0A),
        new ThemeOption("amber_sport", "Amber GT", 0xFFF59E0B, 0xFF0E0A06),
        new ThemeOption("stealth_mono", "Stealth Mono", 0xFFE2E8F0, 0xFF000000)
    };

    public static final String[] ENTRANCE_LABELS = new String[] {
        "Instant", "Fade", "Glide", "Zoom", "Cascade", "Horizon"
    };

    /** Played on the car screen once, right after the car starts. */
    public static final String[] WELCOME_LABELS = new String[] { "Off", "Precision", "Sport" };

    public static final class State {
        public int welcomeAnim = 1;
        public String welcomeCar = ""; // empty = the default car of WelcomeCars
        public String themeId = "acura_precision";
        public boolean startInLauncher = true;
        public int entranceAnim = 2; // 0=Instant, 1=Fade, 2=Glide, 3=Zoom, 4=Cascade, 5=Horizon
        public final String[] driverNames = new String[] { "", "", "" };
        public final List<AppEntry> entries = new ArrayList<AppEntry>();
    }

    public static State load(Context ctx) {
        State st = new State();
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_STATE, null);
        if (raw != null && parseInto(raw, st)) {
            mergeMissingBuiltins(st);
            return st;
        }
        st.entries.addAll(defaultEntries());
        return st;
    }

    public static void save(Context ctx, State st) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("theme", st.themeId);
            obj.put("startInLauncher", st.startInLauncher);
            obj.put("welcomeAnim", st.welcomeAnim);
            obj.put("welcomeCar", st.welcomeCar);
            obj.put("entranceAnim", Math.max(0, Math.min(ENTRANCE_LABELS.length - 1, st.entranceAnim)));
            JSONArray names = new JSONArray();
            for (int i = 0; i < 3; i++) {
                String n = st.driverNames[i] == null ? "" : st.driverNames[i].trim();
                if (n.length() > 18) n = n.substring(0, 18);
                names.put(n);
            }
            obj.put("driverNames", names);
            JSONArray arr = new JSONArray();
            for (AppEntry e : st.entries) {
                JSONObject it = new JSONObject();
                it.put("id", e.id);
                it.put("category", e.category);
                it.put("name", e.name);
                it.put("subtitle", e.subtitle);
                it.put("url", e.url);
                it.put("icon", e.icon);
                it.put("color", e.color);
                it.put("desktop", e.desktop);
                it.put("enabled", e.enabled);
                it.put("custom", e.custom);
                arr.put(it);
            }
            obj.put("entries", arr);
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_STATE, obj.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Stable per-phone UUID so the vehicle automatically recognizes each driver's profile. */
    public static String phoneDriverId(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("hackura_cast_prefs", Context.MODE_PRIVATE);
        String id = sp.getString("phone_driver_id", "");
        if (id == null || id.trim().isEmpty()) {
            id = java.util.UUID.randomUUID().toString();
            sp.edit().putString("phone_driver_id", id).apply();
        }
        return id;
    }

    /** Produces the compact JSON payload sent to the RDX CarLauncherView (enabled apps in exact order). */
    public static String toRdxSyncJson(Context ctx) {
        State st = load(ctx);
        try {
            JSONObject obj = new JSONObject();
            obj.put("driverId", phoneDriverId(ctx));
            obj.put("theme", st.themeId);
            obj.put("startInLauncher", st.startInLauncher);
            obj.put("vehicleLatest", AppUpdater.latestVehicle(ctx));
            obj.put("welcomeAnim", st.welcomeAnim);
            WelcomeCars.Car car = WelcomeCars.find(ctx, st.welcomeCar);
            obj.put("welcomeCar", car == null ? "" : car.id);
            obj.put("welcomeRev", car == null ? 0 : car.revision);
            obj.put("entranceAnim", Math.max(0, Math.min(ENTRANCE_LABELS.length - 1, st.entranceAnim)));
            JSONArray names = new JSONArray();
            for (int i = 0; i < 3; i++) {
                String n = st.driverNames[i] == null ? "" : st.driverNames[i].trim();
                if (n.length() > 18) n = n.substring(0, 18);
                names.put(n);
            }
            obj.put("driverNames", names);
            JSONArray arr = new JSONArray();
            for (AppEntry e : st.entries) {
                if (!e.enabled) continue;
                JSONObject it = new JSONObject();
                it.put("id", e.id);
                it.put("name", e.name);
                it.put("subtitle", e.subtitle);
                it.put("url", e.url);
                it.put("icon", e.icon);
                it.put("color", e.color);
                it.put("desktop", e.desktop);
                arr.put(it);
            }
            obj.put("apps", arr);
            return obj.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    public static boolean needsDesktopUa(Context ctx, String url) {
        if (url == null) return false;
        String lower = url.toLowerCase();
        State st = load(ctx);
        for (AppEntry e : st.entries) {
            if (e.url != null && !e.url.isEmpty() && !ACTION_ANDROID_AUTO.equals(e.url)) {
                String host = hostOf(e.url);
                if (!host.isEmpty() && lower.contains(host)) return e.desktop;
            }
        }
        return lower.contains("open.spotify.com")
            || lower.contains("music.youtube.com")
            || lower.contains("netflix.com")
            || lower.contains("app.plex.tv")
            || lower.contains("crunchyroll.com")
            || lower.contains("pluto.tv")
            || lower.contains("tubitv.com")
            || lower.contains("disneyplus.com")
            || lower.contains("primevideo.com");
    }

    private static String hostOf(String url) {
        try {
            String h = android.net.Uri.parse(url).getHost();
            if (h == null) return "";
            if (h.startsWith("www.")) h = h.substring(4);
            return h.toLowerCase();
        } catch (Exception e) {
            return "";
        }
    }

    public static ThemeOption themeById(String id) {
        for (ThemeOption t : THEMES) {
            if (t.id.equals(id)) return t;
        }
        return THEMES[0];
    }

    private static boolean parseInto(String raw, State st) {
        try {
            JSONObject obj = new JSONObject(raw);
            st.themeId = obj.optString("theme", "acura_precision");
            st.startInLauncher = obj.optBoolean("startInLauncher", true);
            st.welcomeAnim = Math.max(0, Math.min(WELCOME_LABELS.length - 1, obj.optInt("welcomeAnim", 1)));
            st.welcomeCar = obj.optString("welcomeCar", "");
            st.entranceAnim = Math.max(0, Math.min(ENTRANCE_LABELS.length - 1, obj.optInt("entranceAnim", 2)));
            JSONArray names = obj.optJSONArray("driverNames");
            for (int i = 0; i < 3; i++) {
                String n = (names != null && i < names.length()) ? names.optString(i, "") : "";
                st.driverNames[i] = n == null ? "" : n.trim();
            }
            // Before 4.2 there were three drivers: keep the first name that was filled in.
            for (int i = 1; i < 3; i++) {
                if (st.driverNames[0].isEmpty()) st.driverNames[0] = st.driverNames[i];
                st.driverNames[i] = "";
            }
            JSONArray arr = obj.optJSONArray("entries");
            if (arr == null || arr.length() == 0) return false;
            st.entries.clear();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                st.entries.add(new AppEntry(
                    it.optString("id", "app_" + i),
                    it.optString("category", CAT_CUSTOM),
                    it.optString("name", "App"),
                    it.optString("subtitle", ""),
                    it.optString("url", ""),
                    it.optString("icon", "A"),
                    it.optInt("color", 0xFF2563EB),
                    it.optBoolean("desktop", false),
                    it.optBoolean("enabled", true),
                    it.optBoolean("custom", false)));
            }
            return !st.entries.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private static void mergeMissingBuiltins(State st) {
        List<AppEntry> defs = defaultEntries();
        for (AppEntry d : defs) {
            boolean found = false;
            for (AppEntry e : st.entries) {
                if (d.id.equals(e.id)) { found = true; break; }
            }
            if (!found) st.entries.add(d);
        }
    }

    private static List<AppEntry> defaultEntries() {
        List<AppEntry> list = new ArrayList<AppEntry>();
        // Core
        list.add(new AppEntry("android_auto", CAT_CORE, "Android Auto", "Maps, Calls & Audio", ACTION_ANDROID_AUTO, "AA", 0xFF0EA5E9, false, true, false));
        // Video & Streaming
        list.add(new AppEntry("youtube", CAT_VIDEO, "YouTube", "Videos & Live", "https://m.youtube.com", "\u25B6", 0xFFDC2626, false, true, false));
        list.add(new AppEntry("plex", CAT_VIDEO, "Plex", "Movies & Shows", "https://app.plex.tv", "P", 0xFFEAB308, true, true, false));
        list.add(new AppEntry("netflix", CAT_VIDEO, "Netflix", "Streaming", "https://www.netflix.com", "N", 0xFFB91C1C, true, true, false));
        list.add(new AppEntry("crunchyroll", CAT_VIDEO, "Crunchyroll", "Anime", "https://www.crunchyroll.com", "CR", 0xFFF97316, true, true, false));
        list.add(new AppEntry("pluto", CAT_VIDEO, "Pluto TV", "Free Live TV", "https://pluto.tv", "TV", 0xFF7C3AED, true, false, false));
        list.add(new AppEntry("tubi", CAT_VIDEO, "Tubi", "Free Movies", "https://tubitv.com", "Tb", 0xFFEC4899, true, false, false));
        list.add(new AppEntry("prime", CAT_VIDEO, "Prime Video", "Web (DRM)", "https://www.primevideo.com", "PV", 0xFF0284C7, true, false, false));
        list.add(new AppEntry("disney", CAT_VIDEO, "Disney+", "Web (DRM)", "https://www.disneyplus.com", "D+", 0xFF1D4ED8, true, false, false));
        // Music & Radio
        list.add(new AppEntry("yt_music", CAT_MUSIC, "YT Music", "Music & Clips", "https://music.youtube.com", "\u266B", 0xFFEA580C, true, true, false));
        list.add(new AppEntry("spotify", CAT_MUSIC, "Spotify", "Web Player", "https://open.spotify.com", "\u25CF", 0xFF16A34A, true, true, false));
        list.add(new AppEntry("soundcloud", CAT_MUSIC, "SoundCloud", "Sets & Audio", "https://soundcloud.com", "SC", 0xFFF97316, false, false, false));
        list.add(new AppEntry("radio_garden", CAT_MUSIC, "Radio Garden", "Live World Radio", "https://radio.garden", "RG", 0xFF10B981, false, false, false));
        // Web & Utility
        list.add(new AppEntry("browser", CAT_WEB, "Browser", "Google & Web", "https://www.google.com", "W", 0xFF2563EB, false, true, false));
        list.add(new AppEntry("windy", CAT_WEB, "Windy Radar", "Live Weather Map", "https://www.windy.com", "Wx", 0xFF06B6D4, false, false, false));
        return list;
    }
}
