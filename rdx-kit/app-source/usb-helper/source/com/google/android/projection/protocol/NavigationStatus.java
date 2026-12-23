package com.google.android.projection.protocol;

/**
 * JNI facade for the native navigation-status service (stock service id 9): the phone's turn-by-turn
 * (next turn, distance, guidance active). Stock config: ENUM cluster type, 500 ms minimum interval,
 * no image. Names/descriptors match the stock smali: nativeInit(IJIIIII)I, nativeStart()V,
 * nativeStop()V, navigationStatusCallback(I)V, navigationNextTurnCallback(Ljava/lang/String;II[BII)V,
 * navigationNextTurnDistanceCallback(IIII)V.
 */
public final class NavigationStatus {
    /** Protos.NavigationStatus wire values. */
    public static final int STATUS_UNAVAILABLE = 0, STATUS_ACTIVE = 1, STATUS_INACTIVE = 2;
    /** Protos.NavigationStatusService.InstrumentClusterType.ENUM. */
    public static final int CLUSTER_ENUM = 2;

    public interface Listener {
        void onStatus(int status);
        void onNextTurn(String road, int turnSide, int event, byte[] image, int turnAngle, int turnNumber);
        /** displayDistanceE3 is the shown distance times 1000, in displayUnit. */
        void onNextTurnDistance(int distanceMeters, int timeSeconds, int displayDistanceE3, int displayUnit);
    }

    @SuppressWarnings("unused") // set by native code
    private long mNativeNavigationStatus;
    private final Listener listener;
    private boolean created;

    private native int nativeInit(int serviceId, long receiver, int minIntervalMs, int clusterType, int height, int width, int colourDepthBits);
    private native void nativeStart();
    private native void nativeStop();

    public NavigationStatus(Listener listener) { this.listener = listener; }

    /** Same order as stock create(): init, then start. */
    public void initialize(int serviceId, long receiverHandle) {
        if (nativeInit(serviceId, receiverHandle, 500, CLUSTER_ENUM, 0, 0, 0) != 0) throw new IllegalStateException("NavigationStatus nativeInit rejected");
        created = true;
        nativeStart();
    }

    public long handle() { return mNativeNavigationStatus; }

    /** Stock destroy() is nativeStop(). */
    public void destroy() { if (created) { created = false; nativeStop(); } }

    // Called by native code (exact stock names and descriptors).
    public void navigationStatusCallback(int status) {
        try { listener.onStatus(status); } catch (RuntimeException ignored) {}
    }

    public void navigationNextTurnCallback(String road, int turnSide, int event, byte[] image, int turnAngle, int turnNumber) {
        try { listener.onNextTurn(road, turnSide, event, image, turnAngle, turnNumber); } catch (RuntimeException ignored) {}
    }

    public void navigationNextTurnDistanceCallback(int distanceMeters, int timeSeconds, int displayDistanceE3, int displayUnit) {
        try { listener.onNextTurnDistance(distanceMeters, timeSeconds, displayDistanceE3, displayUnit); } catch (RuntimeException ignored) {}
    }
}
