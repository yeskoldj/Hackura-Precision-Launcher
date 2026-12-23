package com.rdx.fullscreen.usbhelper;

/**
 * T33 absolute touchpad: maps a position in the visible picture to the phone's video frame and
 * turns physical pad presses into touches. Pure logic, host-tested.
 * The picture is shown centred in the codec frame (frameW x frameH), but Android Auto measures touch
 * coordinates from the top of its UI area (open-headunit TouchCoordinateMapper: centring put "every
 * tap half the margin low"). v2 therefore defaults to top-aligned rows; centred (+180) stays testable.
 */
final class AbsoluteTouch {
    static final int FRAME_W = 1920, FRAME_H = 1080;

    static int frameX(float activeX, int activeW, int frameW) {
        int x = Math.round(activeX + (frameW - activeW) / 2f);
        return Math.max(0, Math.min(frameW - 1, x));
    }

    static int frameY(float activeY, int activeH, int frameH) { return frameY(activeY, activeH, frameH, true); }

    /** centered=false: UI row = touch row (T60 default); centered=true: + half the margin (T33 v1). */
    static int frameY(float activeY, int activeH, int frameH, boolean centered) {
        int y = Math.round(activeY + (centered ? (frameH - activeH) / 2f : 0f));
        return Math.max(0, Math.min(frameH - 1, y));
    }

    private boolean pressed;
    private float lastX = -1, lastY = -1;

    /** Hover (finger resting): remember where a press would land. */
    void hover(float activeX, float activeY) { lastX = activeX; lastY = activeY; }

    boolean isPressed() { return pressed; }

    boolean hasPosition() { return lastX >= 0 && lastY >= 0; }
    float x() { return lastX; }
    float y() { return lastY; }

    /**
     * Physical press transition (MotionEvent action). Returns the touch action to send to the
     * phone (0 down, 1 up, 2 move) or -1 to send nothing. Unknown position: nothing.
     */
    int press(int action) {
        if (action == 0) {
            if (pressed || !hasPosition()) return -1;
            pressed = true;
            return 0;
        }
        if (action == 2) return pressed ? 2 : -1;
        if (action == 1 || action == 3) {
            if (!pressed) return -1;
            pressed = false;
            return 1; // cancel also lifts the finger so the phone never sees a stuck touch
        }
        return -1;
    }

    /** True if a touch was down (caller must send UP at the last position before forgetting it). */
    boolean release() {
        boolean was = pressed;
        if (was && steady) { lastX = sentX; lastY = sentY; } // minimize/teardown: the UP goes where the phone last saw the touch
        pressed = false; dragging = false;
        return was;
    }

    void reset() { pressed = false; dragging = false; lastX = lastY = -1; fingerX = fingerY = -1; hn = 0; hi = 0; }

    // --- T140 steady cursor (operator, Nov 8): pushing the pad rolls the finger (car log: cursor moved a median
    // 7, up to 107 raw units between aiming and the press). The tap lands where the cursor was FREEZE_MS before the
    // press; small tremor is smoothed away; while pressed, the touch stays put until the finger really drags.
    static final long FREEZE_MS = 150;
    static final float ALPHA = 0.5f, DEADZONE = 2f, DRAG_START = 50f;
    private static final int HISTORY = 32;
    private boolean steady, dragging;
    private final long[] ht = new long[HISTORY];
    private final float[] hx = new float[HISTORY], hy = new float[HISTORY];
    private int hn, hi;
    private float fingerX = -1, fingerY = -1, pressFingerX, pressFingerY, anchorX, anchorY, sentX, sentY;

    void steady(boolean on) { steady = on; }
    boolean isDragging() { return dragging; }
    boolean isSteady() { return steady; }

    /** Hover with time (ms). Steady off: exactly like hover(x, y). */
    void hover(float x, float y, long nowMs) {
        if (!steady) { hover(x, y); return; }
        fingerX = x; fingerY = y;
        if (pressed) {
            if (!dragging && Math.hypot(x - pressFingerX, y - pressFingerY) > DRAG_START) dragging = true;
            if (dragging) { lastX = Math.max(0, anchorX + (x - pressFingerX)); lastY = Math.max(0, anchorY + (y - pressFingerY)); }
            return;
        }
        if (lastX < 0 || lastY < 0) { lastX = x; lastY = y; }
        else if (Math.abs(x - lastX) > DEADZONE || Math.abs(y - lastY) > DEADZONE) {
            lastX += (x - lastX) * ALPHA; lastY += (y - lastY) * ALPHA;
        }
        ht[hi] = nowMs; hx[hi] = lastX; hy[hi] = lastY; hi = (hi + 1) % HISTORY; if (hn < HISTORY) hn++;
    }

    /** Press with time (ms). Steady off: exactly like press(action). */
    int press(int action, long nowMs) {
        if (!steady) return press(action);
        if (action == 0) {
            if (pressed || !hasPosition()) return -1;
            float[] a = positionAt(nowMs - FREEZE_MS);
            anchorX = a[0]; anchorY = a[1];
            lastX = anchorX; lastY = anchorY;
            sentX = lastX; sentY = lastY;
            pressFingerX = fingerX >= 0 ? fingerX : lastX; pressFingerY = fingerY >= 0 ? fingerY : lastY;
            dragging = false;
            pressed = true;
            return 0;
        }
        if (action == 2) {
            if (!pressed || !dragging) return -1; // no MOVE until it is a real drag: a press stays a tap
            sentX = lastX; sentY = lastY;
            return 2;
        }
        if (action == 1 || action == 3) {
            if (!pressed) return -1;
            // The release goes where the last touch was sent, never to a position the phone has not seen moving.
            lastX = sentX; lastY = sentY;
            pressed = false; dragging = false;
            return 1;
        }
        return -1;
    }

    /** Newest remembered position at or before t; the oldest one if all are newer; the current one if none. */
    private float[] positionAt(long t) {
        float[] best = null, oldest = null;
        long bestT = Long.MIN_VALUE, oldestT = Long.MAX_VALUE;
        for (int k = 0; k < hn; k++) {
            if (ht[k] <= t && ht[k] > bestT) { bestT = ht[k]; best = new float[]{hx[k], hy[k]}; }
            if (ht[k] < oldestT) { oldestT = ht[k]; oldest = new float[]{hx[k], hy[k]}; }
        }
        if (best != null) return best;
        if (oldest != null) return oldest;
        return new float[]{lastX, lastY};
    }
}
