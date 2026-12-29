package com.ysk.hackuracast;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import java.io.InputStream;
import java.util.Properties;

/**
 * Optional, zero-credential-in-git Firebase Cloud Messaging manager (phone-app ONLY).
 * Reads Android-restricted client identifiers from build-staged assets/fcm-client.properties
 * (excluded from git); when absent or when Google Play Services is unavailable, degrades cleanly
 * to the existing 2-hour UpdateCheckJobService OTA polling fallback with zero errors.
 */
final class FcmPushManager {
    private static final String TAG = "HackuraFcm";
    private static final String PREFS = "hackura_update";
    private static final String ASSET_CONFIG = "fcm-client.properties";

    private static volatile boolean initialized;
    private static volatile boolean configured;

    private FcmPushManager() { }

    static boolean isPushEnabled(Context ctx) {
        if (ctx == null) return true;
        return ctx.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(FcmReleasePolicy.PREF_PUSH_ENABLED, true);
    }

    static boolean isConfigured(Context ctx) {
        ensureInitialized(ctx);
        return configured;
    }

    static synchronized boolean ensureInitialized(Context ctx) {
        if (initialized) return configured;
        if (ctx == null) return false;
        Context appCtx = ctx.getApplicationContext();
        try {
            if (!FirebaseApp.getApps(appCtx).isEmpty()) {
                initialized = true;
                configured = true;
                return true;
            }
            Properties props = loadClientProperties(appCtx);
            if (props == null) {
                initialized = true;
                configured = false;
                Log.i(TAG, "FCM client config not bundled (polling fallback active).");
                return false;
            }
            String projectId = props.getProperty("project_id", "").trim();
            String senderId = props.getProperty("project_number", "").trim();
            String appId = props.getProperty("app_id", "").trim();
            String apiKey = props.getProperty("api_key", "").trim();
            if (projectId.isEmpty() || senderId.isEmpty() || appId.isEmpty() || apiKey.isEmpty()) {
                initialized = true;
                configured = false;
                return false;
            }
            FirebaseOptions opts = new FirebaseOptions.Builder()
                .setProjectId(projectId)
                .setGcmSenderId(senderId)
                .setApplicationId(appId)
                .setApiKey(apiKey)
                .build();
            FirebaseApp.initializeApp(appCtx, opts);
            initialized = true;
            configured = true;
            Log.i(TAG, "Firebase initialized for instant release push (" + projectId + ")");
            return true;
        } catch (Throwable t) {
            initialized = true;
            configured = false;
            Log.w(TAG, "FCM unavailable (using 2h polling fallback): " + t.getClass().getSimpleName() + ": " + t.getMessage());
            return false;
        }
    }

    private static Properties loadClientProperties(Context appCtx) {
        InputStream in = null;
        try {
            in = appCtx.getAssets().open(ASSET_CONFIG);
            Properties p = new Properties();
            p.load(in);
            return p;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
        }
    }

    static void initAndSync(Context ctx) {
        if (!ensureInitialized(ctx)) return;
        syncSubscription(ctx);
    }

    static void setPushEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sp.edit().putBoolean(FcmReleasePolicy.PREF_PUSH_ENABLED, enabled).apply();
        syncSubscription(ctx);
    }

    static void syncSubscription(Context ctx) {
        if (!ensureInitialized(ctx)) return;
        final boolean enabled = isPushEnabled(ctx);
        try {
            FirebaseMessaging fm = FirebaseMessaging.getInstance();
            fm.setAutoInitEnabled(enabled);
            if (enabled) {
                fm.subscribeToTopic(FcmReleasePolicy.TOPIC_RELEASES)
                    .addOnCompleteListener(task -> {
                        if (task.isSuccessful()) {
                            Log.i(TAG, "Subscribed to FCM topic: " + FcmReleasePolicy.TOPIC_RELEASES);
                        } else {
                            Log.w(TAG, "Topic subscribe failed (polling fallback active): " + task.getException());
                        }
                    });
            } else {
                fm.unsubscribeFromTopic(FcmReleasePolicy.TOPIC_RELEASES)
                    .addOnCompleteListener(task -> Log.i(TAG, "Unsubscribed from FCM topic: " + FcmReleasePolicy.TOPIC_RELEASES));
            }
        } catch (Throwable t) {
            Log.w(TAG, "FCM sync skipped: " + t.getClass().getSimpleName());
        }
    }
}
