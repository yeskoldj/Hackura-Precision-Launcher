package com.rdx.fullscreen.usbhelper;

/**
 * T71 side-panel strip scroll (absolute touchpad only). The touchpad's side-panel strip reports one
 * fixed column (raw x = 1723, car logs) with the finger's height in y. Sliding a finger along it turns
 * into a touchscreen drag at the anchor (where the ring was last placed on the main area), so the list
 * or map under the ring scrolls. Pure logic, host-tested.
 *  - Nothing is sent until the finger has moved THRESHOLD in the strip (resting or crossing it does nothing).
 *  - Every drag starts with DOWN immediately followed by a MOVE beyond the tap slop, so it is never a tap.
 *  - When the drag reaches the screen edge it lets go and grabs again at the anchor, so a long slide keeps scrolling.
 * T160: this exact T71 behaviour (car PASS in AA's large 2/3 pane, T70 RESULT.md), limited to the large pane:
 * an anchor in the narrow 1/3 pane on the right (where T71 did not work) is replaced by the large pane's centre column.
 */
final class ScrollStrip {
    /** Raw pad x at or beyond this is the side-panel strip (main area is 0..1325). */
    static final float STRIP_MIN_X = 1500f;
    static final float THRESHOLD = 24f, GAIN = 1.5f, EDGE = 40f;
    /** First move after DOWN: well past Android Auto's tap slop. */
    static final float GRAB_STEP = 36f;
    /** T160: AA's large pane ends at about 62% of the active width (car photos, 2026-10-31); the 1/3 pane is to its right. */
    static final float LARGE_PANE_END = 0.62f, LARGE_PANE_CENTRE = 0.34f;

    interface Sink { void touch(int action, float x, float y); }

    private final Sink sink;
    private boolean inStrip, dragging;
    private float startRawY, anchorX = -1, anchorY = -1, dragY, activeW = 1920, activeH = 720;

    ScrollStrip(Sink sink) { this.sink = sink; }

    static boolean isStrip(float rawX) { return rawX >= STRIP_MIN_X; }

    void geometry(float w, float h) { if (w > 0 && h > 0) { activeW = w; activeH = h; } }

    /** Main-area position (active coordinates) that a strip drag scrolls. Ignored while dragging. */
    void anchor(float x, float y) { if (!dragging) { anchorX = x; anchorY = y; } }

    boolean active() { return inStrip; }

    /** Split screen: the video covers one card, so the drag starts under the ring wherever it is. */
    void anyPane(boolean on) { anyPane = on; }
    private boolean anyPane;

    /** T160: the anchor column, always inside the large pane. */
    float ax() { return anchorInPane() ? anchorX : activeW * LARGE_PANE_CENTRE; }
    private boolean anchorInPane() { return anchorX >= 0 && (anyPane || anchorX < activeW * LARGE_PANE_END); }
    private float ay() { return anchorInPane() && anchorY >= 0 ? clamp(anchorY) : activeH / 2f; }
    private float clamp(float y) { return Math.max(EDGE, Math.min(activeH - EDGE, y)); }

    /** Finger in the strip at raw height rawY. */
    void point(float rawY) {
        if (!inStrip) { inStrip = true; dragging = false; startRawY = rawY; return; }
        float dy = rawY - startRawY;
        if (!dragging) {
            if (Math.abs(dy) < THRESHOLD) return;
            grab(Math.signum(dy), rawY);
            return;
        }
        float target = ay() + dy * GAIN;
        if ((dy < 0 && target <= EDGE) || (dy > 0 && target >= activeH - EDGE)) {
            // Reached the edge: let go there, grab again at the anchor and keep going.
            sink.touch(2, ax(), clamp(target));
            sink.touch(1, ax(), clamp(target));
            grab(Math.signum(dy), rawY);
            return;
        }
        dragY = clamp(target);
        sink.touch(2, ax(), dragY);
    }

    private void grab(float direction, float rawY) {
        dragging = true;
        float y = ay();
        // Leave room for the first step inside the screen.
        if (direction > 0 && y + GRAB_STEP > activeH - EDGE) y = activeH - EDGE - GRAB_STEP;
        if (direction < 0 && y - GRAB_STEP < EDGE) y = EDGE + GRAB_STEP;
        anchorY = y;
        sink.touch(0, ax(), y);
        dragY = y + direction * GRAB_STEP;
        sink.touch(2, ax(), dragY);
        startRawY = rawY - direction * GRAB_STEP / GAIN;
    }

    /** Finger left the strip, lifted, or the session ended: release any drag. */
    void leave() {
        if (dragging) sink.touch(1, ax(), dragY);
        dragging = false;
        inStrip = false;
    }
}
