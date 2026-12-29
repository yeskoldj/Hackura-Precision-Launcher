package com.ysk.hackuracast;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;

/**
 * Ensures FirebaseApp is initialized programmatically from assets/fcm-client.properties before
 * FirebaseInstanceIdReceiver processes any cold-start background push message.
 */
public final class FcmInitProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        FcmPushManager.ensureInitialized(getContext());
        return false;
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] sa, String so) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] sa) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] sa) { return 0; }
}
