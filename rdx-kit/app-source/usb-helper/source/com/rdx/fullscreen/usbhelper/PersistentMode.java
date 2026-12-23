package com.rdx.fullscreen.usbhelper;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;

/**
 * Persistent mode (on by default since T120). The head unit fully resets on power-off and comes back
 * with accessibility disabled, which switches off the USB-permission auto-clicker. When enabled
 * and WRITE_SECURE_SETTINGS has been granted once over ADB (development permission on this firmware; WRITE_SETTINGS
 * must also be in the manifest, SettingsProvider checks it first),
 * the boot path re-adds only our own service to the enabled list; other entries are never removed.
 */
final class PersistentMode {
    static final String PREFS = "persistent_mode";
    static final String KEY = "enabled";
    static final String SETTING = "enabled_accessibility_services";
    private static final String TAG = "RDX.PERSIST";

    static String component(Context c) { return c.getPackageName() + "/" + PermissionClickService.class.getName(); }

    static boolean isEnabled(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true); } // T120: on by default (operator)

    static boolean setEnabled(Context c, boolean on) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).commit();
    }

    /** Colon-separated list contains exactly this component. */
    static boolean contains(String list, String me) {
        if (list == null || list.isEmpty()) return false;
        for (String part : list.split(":")) if (part.equals(me)) return true;
        return false;
    }

    /** List with our component appended (unchanged if present). */
    static String withComponent(String list, String me) {
        if (contains(list, me)) return list;
        return list == null || list.isEmpty() ? me : list + ":" + me;
    }

    /** List with only our component removed. */
    static String withoutComponent(String list, String me) {
        if (list == null || list.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String part : list.split(":")) {
            if (part.isEmpty() || part.equals(me)) continue;
            if (out.length() > 0) out.append(':');
            out.append(part);
        }
        return out.toString();
    }

    static boolean canWrite(Context c) {
        return c.checkCallingOrSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    /** Our service is listed and accessibility is switched on. */
    static boolean accessibilityOn(Context c) {
        ContentResolver cr = c.getContentResolver();
        return contains(Settings.Secure.getString(cr, SETTING), component(c)) && "1".equals(Settings.Secure.getString(cr, "accessibility_enabled"));
    }

    /** Ensures our accessibility service is enabled. Returns true when it is (already or now). */
    static boolean ensureAccessibility(Context c) { return ensureAccessibilityResult(c).startsWith("ON"); }

    /** Same, with a short human-readable result ("ON ...", "NO GRANT", "REFUSED ...") for logs and Settings. */
    static String ensureAccessibilityResult(Context c) {
        String me = component(c);
        ContentResolver cr = c.getContentResolver();
        String current = Settings.Secure.getString(cr, SETTING);
        if (accessibilityOn(c)) { Log.i(TAG, "PERSIST_A11Y_ALREADY_ON"); return "ON (already)"; }
        if (!canWrite(c)) { Log.w(TAG, "PERSIST_NO_PERMISSION grant WRITE_SECURE_SETTINGS once over ADB"); return "NO GRANT (needs the one-time laptop grant)"; }
        boolean listed = false, enabled = false;
        try {
            listed = Settings.Secure.putString(cr, SETTING, withComponent(current, me));
            enabled = Settings.Secure.putString(cr, "accessibility_enabled", "1");
        } catch (SecurityException e) {
            // T60: refused even while the grant was held; keep the platform message to find out why.
            Log.w(TAG, "PERSIST_WRITE_REFUSED step=" + (listed ? "enabled" : "list") + " " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return "REFUSED by the system at the " + (listed ? "switch" : "list") + " step: " + e.getMessage();
        }
        boolean on = accessibilityOn(c);
        Log.i(TAG, "PERSIST_A11Y_RESTORED listed=" + listed + " enabled=" + enabled + " nowOn=" + on + " previous=" + (current == null ? "null" : current.isEmpty() ? "empty" : "other-services"));
        return on ? "ON (just turned on)" : "WRITE ACCEPTED BUT STILL OFF (listed=" + listed + " enabled=" + enabled + ")";
    }

    /** Removes only our service; switches accessibility off if nothing else remains. */
    static void removeAccessibility(Context c) {
        if (!canWrite(c)) return;
        ContentResolver cr = c.getContentResolver();
        String rest = withoutComponent(Settings.Secure.getString(cr, SETTING), component(c));
        try {
            boolean listed = Settings.Secure.putString(cr, SETTING, rest);
            boolean switched = !rest.isEmpty() || Settings.Secure.putString(cr, "accessibility_enabled", "0");
            Log.i(TAG, (listed && switched ? "PERSIST_A11Y_REMOVED" : "PERSIST_A11Y_REMOVE_FAILED") + " listed=" + listed + " switched=" + switched);
        } catch (SecurityException e) {
            Log.w(TAG, "PERSIST_WRITE_REFUSED remove " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
