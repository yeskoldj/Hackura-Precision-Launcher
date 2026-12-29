package com.ysk.hackuracast;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import java.util.Map;

/**
 * Handles high-priority data-only FCM HTTP v1 release pushes sent by GitHub Actions (OIDC).
 * Deduplicates strictly against already-installed versions and AppUpdater's 2-hour polling fallback.
 */
public final class HackuraFcmService extends FirebaseMessagingService {
    private static final String TAG = "HackuraFcm";

    @Override
    public void onCreate() {
        super.onCreate();
        FcmPushManager.ensureInitialized(this);
    }

    @Override
    public void onNewToken(String token) {
        FcmPushManager.syncSubscription(this);
    }

    @Override
    public void onMessageReceived(RemoteMessage message) {
        if (message == null) return;
        Map<String, String> data = message.getData();
        if (data == null || data.isEmpty()) return;

        SharedPreferences sp = getSharedPreferences("hackura_update", Context.MODE_PRIVATE);
        boolean enabled = FcmPushManager.isPushEnabled(this);
        String type = data.get("type");
        String tag = data.get("tag");
        String pushPhoneVer = data.get("phone_version");
        int pushVehVer = FcmReleasePolicy.parseIntSafe(data.get("vehicle_version"));

        String installedPhone = AppUpdater.installed(this);
        int installedVeh = getSharedPreferences("hackura_cast_prefs", Context.MODE_PRIVATE).getInt("car_version", 0);
        String lastKey = sp.getString("notified_key", "");
        String lastTag = sp.getString(FcmReleasePolicy.PREF_LAST_TAG, "");

        FcmReleasePolicy.Decision d = FcmReleasePolicy.evaluate(
            enabled, type, tag, pushPhoneVer, pushVehVer,
            installedPhone, installedVeh, lastKey, lastTag);

        Log.i(TAG, "FCM push tag=" + tag + " decision=" + d.reason
            + " phone=" + pushPhoneVer + "(cur=" + installedPhone + ")"
            + " veh=" + pushVehVer + "(cur=" + installedVeh + ")");

        if (!d.shouldNotify) return;

        // Invalidate ETag cache so opening the app immediately shows the fresh GitHub Release
        AppUpdater.invalidateEtagCache(this);

        boolean posted = AppUpdater.postUpdateNotification(
            this, pushPhoneVer, pushVehVer, d.hasPhoneUpdate, d.hasVehicleUpdate);
        if (posted && tag != null && !tag.trim().isEmpty()) {
            sp.edit().putString(FcmReleasePolicy.PREF_LAST_TAG, tag.trim()).apply();
        }
    }
}
