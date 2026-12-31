package com.rdx.fullscreen.usbhelper;

/** Size of the turn arrow as the turn gets close. Pure Java so the host tests can run it. */
final class NavCue {
    /** Beyond this the arrow keeps its size. */
    static final int RANGE_METERS = 120;
    static final long TICK_MS = 250L;
    /** Longest gap filled in between two distances from the phone. */
    static final long MAX_FILL_MS = 2000L;

    private NavCue() { }

    /** The arrow grows from 1 to 1.25 between 120 m and 60 m. */
    static float scale(int meters) {
        if (meters < 0) return 1f;
        return 1f + 0.25f * Math.max(0f, Math.min(1f, (120f - meters) / 60f));
    }

    /** Distance now: the last one from the phone minus what the car moved since then. Never below 0. */
    static int estimate(int meters, float speedMps, long elapsedMs) {
        if (meters < 0) return -1;
        float speed = speedMps > 0f && speedMps < 90f ? speedMps : 0f;
        long ms = Math.max(0L, Math.min(MAX_FILL_MS, elapsedMs));
        return Math.max(0, Math.round(meters - speed * ms / 1000f));
    }

    /** Changes only when the picture changes, so a stopped or distant car asks for no repaint. */
    static int step(int meters) { return meters < 0 ? -1 : Math.max(60, Math.min(RANGE_METERS, meters)) / 5; }
}
