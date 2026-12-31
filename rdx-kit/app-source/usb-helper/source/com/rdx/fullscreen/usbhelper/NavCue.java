package com.rdx.fullscreen.usbhelper;

/** Distance cue next to the turn arrow. Pure Java so the host tests can run it. */
final class NavCue {
    static final int BARS = 5;
    static final int RANGE_METERS = 500;
    static final long TICK_MS = 250L;
    /** Longest gap filled in between two distances from the phone. */
    static final long MAX_FILL_MS = 2000L;

    private NavCue() { }

    /** Lit part of bar i (0 = bottom), 0..1. The top lit bar shrinks instead of switching off. */
    static float lit(int meters, int i) {
        if (meters < 0) return 0f;
        return Math.max(0f, Math.min(1f, meters / 100f - i));
    }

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
    static int step(int meters) { return meters < 0 ? -1 : Math.min(RANGE_METERS, meters) / 5; }
}
