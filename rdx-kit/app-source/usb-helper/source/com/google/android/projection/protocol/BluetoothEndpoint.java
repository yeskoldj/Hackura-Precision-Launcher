package com.google.android.projection.protocol;

/**
 * JNI facade for the native Bluetooth service (stock service id 8). Announces the car's Bluetooth
 * address and pairing methods in service discovery, which is how a phone learns which car it is
 * plugged into (wireless Android Auto needs this). Names/descriptors match the stock smali.
 */
public final class BluetoothEndpoint {
    /** Protos.BluetoothPairingMethod numbers. */
    public static final int PAIRING_NUMERIC_COMPARISON = 2, PAIRING_PIN = 4;

    public interface Listener { void onPairingRequest(String phoneAddress, int pairingMethod); }

    @SuppressWarnings("unused") // set by native code
    private long mNativeBluetoothEndpoint;
    private final Listener listener;
    private boolean created;

    private native int nativeInit(int serviceId, long receiver) throws IllegalStateException;
    private native void nativeOnReadyForPairing(boolean alreadyPaired);
    private native void nativeRequestDelayedPairing();
    private native void nativeSendAuthData(String authData);
    private native void nativeSetDeviceInfo(String carAddress, int[] pairingMethods);
    private native void nativeShutdown();

    public BluetoothEndpoint(Listener listener) { this.listener = listener; }

    public void initialize(int serviceId, long receiverHandle, String carAddress, int[] pairingMethods) {
        if (nativeInit(serviceId, receiverHandle) != 0) throw new IllegalStateException("BluetoothEndpoint nativeInit rejected");
        created = true;
        nativeSetDeviceInfo(carAddress, pairingMethods);
    }

    public long handle() { return mNativeBluetoothEndpoint; }

    public void readyForPairing(boolean alreadyPaired) { if (created) nativeOnReadyForPairing(alreadyPaired); }

    public void destroy() { if (created) { created = false; nativeShutdown(); } }

    // Called by native code.
    public void onPairingRequest(String phoneAddress, int pairingMethod) {
        try { listener.onPairingRequest(phoneAddress, pairingMethod); } catch (RuntimeException ignored) {}
    }
}
