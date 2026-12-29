package com.ysk.hackuracast;

/**
 * Pure Java decision & deduplication policy for optional Firebase Cloud Messaging release pushes.
 * Shares the exact same version comparison and deduplication key format as AppUpdater's 2-hour
 * polling fallback so users NEVER receive duplicate notifications for the same release.
 */
final class FcmReleasePolicy {
    static final String TOPIC_RELEASES = "hackura_releases";
    static final String TYPE_RELEASE = "hackura_release";
    static final String PREF_PUSH_ENABLED = "fcm_push_enabled";
    static final String PREF_LAST_TAG = "fcm_last_notified_tag";

    static final class Decision {
        final boolean shouldNotify;
        final boolean hasPhoneUpdate;
        final boolean hasVehicleUpdate;
        final String dedupKey;
        final String reason;

        Decision(boolean shouldNotify, boolean hasPhoneUpdate, boolean hasVehicleUpdate,
                 String dedupKey, String reason) {
            this.shouldNotify = shouldNotify;
            this.hasPhoneUpdate = hasPhoneUpdate;
            this.hasVehicleUpdate = hasVehicleUpdate;
            this.dedupKey = dedupKey;
            this.reason = reason;
        }
    }

    private FcmReleasePolicy() { }

    static int parseIntSafe(String raw) {
        if (raw == null) return 0;
        String t = raw.trim();
        if (t.isEmpty()) return 0;
        try { return Integer.parseInt(t); } catch (NumberFormatException e) { return 0; }
    }

    static String dedupKey(String phoneVer, int vehVer, boolean hasPhone, boolean hasVeh) {
        return (hasPhone && phoneVer != null && !phoneVer.isEmpty() ? phoneVer : "-")
            + "/m" + (hasVeh && vehVer > 0 ? vehVer : 0);
    }

    static Decision evaluate(
            boolean pushEnabled,
            String type,
            String tag,
            String pushPhoneVer,
            int pushVehVer,
            String installedPhoneVer,
            int installedVehVer,
            String lastNotifiedKey,
            String lastNotifiedTag) {
        if (!pushEnabled) {
            return new Decision(false, false, false, "", "disabled_by_user");
        }
        if (!TYPE_RELEASE.equals(type)) {
            return new Decision(false, false, false, "", "ignored_type");
        }
        String cleanTag = tag == null ? "" : tag.trim();
        String cleanPhone = pushPhoneVer == null ? "" : pushPhoneVer.trim();
        if (cleanTag.isEmpty() && cleanPhone.isEmpty() && pushVehVer <= 0) {
            return new Decision(false, false, false, "", "empty_payload");
        }
        if (!cleanTag.isEmpty() && cleanTag.equals(lastNotifiedTag)) {
            return new Decision(false, false, false, "", "duplicate_tag");
        }

        boolean hasPhone = !cleanPhone.isEmpty()
            && installedPhoneVer != null && !installedPhoneVer.isEmpty() && !"?".equals(installedPhoneVer)
            && AppUpdater.newer(cleanPhone, installedPhoneVer);
        boolean hasVeh = pushVehVer > 0 && installedVehVer > 0 && pushVehVer > installedVehVer;

        if (!hasPhone && !hasVeh) {
            return new Decision(false, false, false, "", "already_up_to_date");
        }

        String key = dedupKey(cleanPhone, pushVehVer, hasPhone, hasVeh);
        if (key.equals(lastNotifiedKey)) {
            return new Decision(false, hasPhone, hasVeh, key, "duplicate_key");
        }
        return new Decision(true, hasPhone, hasVeh, key, "notify");
    }
}
