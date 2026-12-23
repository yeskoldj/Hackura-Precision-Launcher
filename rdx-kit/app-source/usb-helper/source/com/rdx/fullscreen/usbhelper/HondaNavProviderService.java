package com.rdx.fullscreen.usbhelper;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;

/**
 * T74: the navigation-info provider Honda's navigation framework binds after registerNaviApp
 * (stock: GalNavigationFocusManagerService.onBind returns an AbstractNavigationInfoProvider binder).
 * Implemented as a plain Binder speaking the same AIDL interface, so no Honda class is compiled in:
 * isProviderEnabled = true; the current maneuver, route info and guidance status are served from
 * HondaNavBridge; every other call (search, favourites, maps, route changes) answers "nothing / 0".
 * Only the system uid or Honda's navigation framework may call it.
 */
public final class HondaNavProviderService extends Service {
    private static final String TAG = "RDX.NAV";
    static final String DESCRIPTOR = "com.honda.auto.navigation.providers.INavigationInfoProviderService";
    /** Transaction codes from the framework's AIDL stub (smali). */
    static final int TX_GET_ROUTE_INFO_VOLATILE = 0x7, TX_GET_MANEUVERS = 0x9, TX_IS_PROVIDER_ENABLED = 0x24, TX_GET_GUIDANCE_STATUS = 0x26;
    private static final String FRAMEWORK_PKG = "com.honda.navigationframework";

    private final Binder binder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            if (!trustedCaller(Binder.getCallingUid())) { Log.w(TAG, "NAV_PROVIDER_REFUSED uid=" + Binder.getCallingUid()); return false; }
            data.enforceInterface(DESCRIPTOR);
            if (reply == null) return true; // one-way: nothing to answer
            reply.writeNoException();
            switch (code) {
                case TX_IS_PROVIDER_ENABLED: reply.writeInt(1); break;
                case TX_GET_MANEUVERS: {
                    Object m = HondaNavBridge.currentManeuver;
                    if (m == null) reply.writeInt(0);
                    else { reply.writeInt(1); HondaNavBridge.writeParcelable(reply, m); } // typed list of one
                    break;
                }
                case TX_GET_ROUTE_INFO_VOLATILE: HondaNavBridge.writeParcelable(reply, HondaNavBridge.currentRouteInfo); break;
                case TX_GET_GUIDANCE_STATUS: HondaNavBridge.writeParcelable(reply, HondaNavBridge.currentGuidance); break;
                default: reply.writeInt(0); // int result 0, false, null parcelable or empty list
            }
            Log.i(TAG, "NAV_PROVIDER_CALL code=" + code);
            return true;
        }
    };

    private boolean trustedCaller(int uid) {
        if (uid == Process.SYSTEM_UID || uid == Process.myUid()) return true;
        String[] pkgs = getPackageManager().getPackagesForUid(uid);
        if (pkgs != null) for (String p : pkgs) if (FRAMEWORK_PKG.equals(p)) return true;
        return false;
    }

    @Override
    public IBinder onBind(Intent intent) {
        Log.i(TAG, "NAV_PROVIDER_BOUND");
        return binder;
    }
}
