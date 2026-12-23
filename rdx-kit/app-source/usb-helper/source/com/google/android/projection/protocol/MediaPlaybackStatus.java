package com.google.android.projection.protocol;

/**
 * JNI facade for the native media-playback-status service (stock service id 10). The phone sends
 * now-playing state and track metadata here. Field, native and callback names match the stock ABI
 * (smali: nativeInit(IJ)I, mediaPlaybackStatusCallback(ILjava/lang/String;IZZZ)V,
 * mediaPlaybackMetadataCallback(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;[BLjava/lang/String;II)V).
 */
public final class MediaPlaybackStatus {
    /** Stock wire values: 1 stopped, 2 playing, 3 paused. */
    public static final int STOPPED = 1, PLAYING = 2, PAUSED = 3;

    public interface Listener {
        void onMediaStatus(int state, String source, int playbackSeconds, boolean shuffle, boolean repeat, boolean repeatOne);
        void onMediaMetadata(String song, String album, String artist, byte[] albumArt, String playlist, int durationSeconds, int rating);
    }

    @SuppressWarnings("unused") // set by native code
    private long mNativeMediaPlaybackStatus;
    private final Listener listener;
    private boolean created;

    private native int nativeInit(int serviceId, long receiver) throws IllegalStateException;
    private native int nativeReportAction(int action);
    private native void nativeShutdown();

    public MediaPlaybackStatus(Listener listener) { this.listener = listener; }

    public void initialize(int serviceId, long receiverHandle) {
        if (nativeInit(serviceId, receiverHandle) != 0) throw new IllegalStateException("MediaPlaybackStatus nativeInit rejected");
        created = true;
    }

    public long handle() { return mNativeMediaPlaybackStatus; }

    public void destroy() { if (created) { created = false; nativeShutdown(); } }

    // Called by native code (exact stock names and descriptors).
    public void mediaPlaybackStatusCallback(int state, String source, int playbackSeconds, boolean shuffle, boolean repeat, boolean repeatOne) {
        try { listener.onMediaStatus(state, source, playbackSeconds, shuffle, repeat, repeatOne); } catch (RuntimeException ignored) {}
    }

    public void mediaPlaybackMetadataCallback(String song, String album, String artist, byte[] albumArt, String playlist, int durationSeconds, int rating) {
        try { listener.onMediaMetadata(song, album, artist, albumArt, playlist, durationSeconds, rating); } catch (RuntimeException ignored) {}
    }
}
