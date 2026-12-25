package com.rdx.fullscreen.usbhelper;

/**
 * T71 side-panel strip scroll. The touchpad's dedicated right-hand side strip reports raw x >= 1500
 * (raw x = 1723 on RDX) with the finger's height in y.
 *  - Android Auto mode: turns side-strip slides into smoothed touchscreen drags at the cursor anchor,
 *    with EMA filtering (kills lift-roll velocity spikes) and clean mid-screen re-grabs at edges.
 *  - Car Browser / WebView mode (ScrollStrip.Wheel): turns side-strip slides into smoothed,
 *    fraction-accumulated mouse-wheel deltas with entry deadzone and spike clamping.
 * Pure Java 7 logic, host-tested.
 */
final class ScrollStrip {
    /** Raw pad x at or beyond this is the dedicated physical side-panel strip (main area is 0..1325). */
    static final float STRIP_MIN_X = 1500f;
    static final float THRESHOLD = 18f, GAIN = 1.25f, EDGE = 40f;
    static final float SMOOTH_ALPHA = 0.45f, MIN_STEP_PX = 1.5f;
    /** First move after DOWN: well past Android Auto's tap slop. */
    static final float GRAB_STEP = 36f;
    /** T160: AA's large pane ends at about 62% of the active width (car photos, 2026-10-31); the 1/3 pane is to its right. */
    static final float LARGE_PANE_END = 0.62f, LARGE_PANE_CENTRE = 0.34f;

    interface Sink { void touch(int action, float x, float y); }

    private final Sink sink;
    private boolean inStrip, dragging;
    private float smoothY, startRawY, anchorX = -1, anchorY = -1, grabOriginY = -1, dragY, activeW = 1920, activeH = 720;

    ScrollStrip(Sink sink) { this.sink = sink; }

    static boolean isStrip(float rawX) { return rawX >= STRIP_MIN_X; }

    void geometry(float w, float h) { if (w > 0 && h > 0) { activeW = w; activeH = h; } }

    /** Main-area position (active coordinates) that a strip drag scrolls. Ignored while dragging. */
    void anchor(float x, float y) { if (!dragging) { anchorX = x; anchorY = y; } }

    boolean active() { return inStrip; }

    /** Split screen: the video covers one card, so the drag starts under the ring wherever it is. */
    void anyPane(boolean on) { anyPane = on; }
    private boolean anyPane;

    /** T160: the anchor column, always inside the large pane unless split-screen anyPane is set. */
    float ax() { return anchorInPane() ? anchorX : activeW * LARGE_PANE_CENTRE; }
    private boolean anchorInPane() { return anchorX >= 0 && (anyPane || anchorX < activeW * LARGE_PANE_END); }
    private float ay() { return anchorInPane() && anchorY >= 0 ? clamp(anchorY) : activeH / 2f; }
    private float clamp(float y) { return Math.max(EDGE, Math.min(activeH - EDGE, y)); }

    /** Finger in the strip at raw height rawY. */
    void point(float rawY) {
        if (!inStrip) {
            inStrip = true;
            dragging = false;
            smoothY = rawY;
            startRawY = rawY;
            return;
        }
        smoothY += (rawY - smoothY) * SMOOTH_ALPHA;
        float dy = smoothY - startRawY;
        if (!dragging) {
            if (Math.abs(dy) < THRESHOLD) return;
            grab(Math.signum(dy), smoothY, false);
            return;
        }
        float target = grabOriginY + dy * GAIN;
        if ((dy < 0 && target <= EDGE) || (dy > 0 && target >= activeH - EDGE)) {
            // Reached the screen edge: release cleanly, then re-grab from the opposite mid-zone for a full stroke.
            float endY = clamp(target);
            if (Math.abs(endY - dragY) >= MIN_STEP_PX) {
                dragY = endY;
                sink.touch(2, ax(), dragY);
            }
            sink.touch(1, ax(), dragY);
            grab(Math.signum(dy), smoothY, true);
            return;
        }
        float next = clamp(target);
        if (Math.abs(next - dragY) < MIN_STEP_PX) return;
        dragY = next;
        sink.touch(2, ax(), dragY);
    }

    private void grab(float direction, float curSmoothY, boolean regrab) {
        dragging = true;
        float y = regrab ? (direction > 0 ? activeH * 0.30f : activeH * 0.70f) : ay();
        // Leave room for the first step inside the screen.
        if (direction > 0 && y + GRAB_STEP > activeH - EDGE) y = activeH - EDGE - GRAB_STEP;
        if (direction < 0 && y - GRAB_STEP < EDGE) y = EDGE + GRAB_STEP;
        grabOriginY = y;
        sink.touch(0, ax(), y);
        dragY = y + direction * GRAB_STEP;
        sink.touch(2, ax(), dragY);
        startRawY = curSmoothY - direction * GRAB_STEP / GAIN;
    }

    /** Finger left the strip, lifted, or the session ended: release cleanly at the last smoothed point. */
    void leave() {
        if (dragging) sink.touch(1, ax(), dragY);
        dragging = false;
        inStrip = false;
    }

    /**
     * Precision scroll wheel for Car Browser / WebView (CTRL_SCROLL).
     * Filters initial landing jitter, smooths rawY with EMA, accumulates fractional deltas so slow
     * rolls stay smooth, and clamps single-frame spikes from lift roll.
     */
    static final class Wheel {
        static final float ENTRY_DEADZONE = 14f;
        static final float GAIN = 1.4f;
        static final float EMIT_MIN = 6f;
        static final int MAX_STEP = 120;

        private boolean active, engaged;
        private float entryY, smoothY, lastEmittedY, accum;

        int move(float rawY) {
            if (!active) {
                active = true;
                engaged = false;
                entryY = rawY;
                smoothY = rawY;
                lastEmittedY = rawY;
                accum = 0f;
                return 0;
            }
            if (Math.abs(rawY - smoothY) > 350f) return 0; // drop hardware glitch spikes
            smoothY += (rawY - smoothY) * SMOOTH_ALPHA;
            if (!engaged) {
                if (Math.abs(smoothY - entryY) < ENTRY_DEADZONE) return 0;
                engaged = true;
                lastEmittedY = smoothY;
                return 0;
            }
            float delta = (smoothY - lastEmittedY) * GAIN;
            lastEmittedY = smoothY;
            accum += delta;
            if (Math.abs(accum) < EMIT_MIN) return 0;
            int out = Math.round(accum);
            accum -= out;
            if (out > MAX_STEP) out = MAX_STEP;
            if (out < -MAX_STEP) out = -MAX_STEP;
            return out;
        }

        void reset() {
            active = false;
            engaged = false;
            accum = 0f;
        }
    }
}
