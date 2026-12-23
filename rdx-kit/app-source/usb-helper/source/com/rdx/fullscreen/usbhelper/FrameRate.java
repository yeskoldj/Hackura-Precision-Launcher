package com.rdx.fullscreen.usbhelper;

/** Counts rendered video frames and reports the rate per window. Pure logic, host-tested. */
final class FrameRate {
    static final long WINDOW_MS = 10000;
    private long windowStart = -1;
    private int frames;
    private long total;

    /** Records one frame; returns the rate (frames/s, one decimal) when a window closes, else -1. */
    double frame(long nowMs) {
        total++;
        if (windowStart < 0) { windowStart = nowMs; frames = 0; }
        frames++;
        long elapsed = nowMs - windowStart;
        if (elapsed < WINDOW_MS) return -1;
        double fps = Math.round(frames * 10000.0 / elapsed) / 10.0;
        windowStart = nowMs; frames = 0;
        return fps;
    }

    long total() { return total; }
}
