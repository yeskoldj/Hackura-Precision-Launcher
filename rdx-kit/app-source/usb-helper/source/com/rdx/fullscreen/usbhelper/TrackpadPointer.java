package com.rdx.fullscreen.usbhelper;

/**
 * Optional relative ("Trackpad") pointer mode for the RDX touchpad.
 * Unlike Direct (absolute) mode, lifting the finger leaves the cursor where it was placed,
 * and sliding anywhere on the main pad moves the cursor by relative delta with click-roll
 * protection. Pure Java 7 logic, host-tested.
 */
final class TrackpadPointer {
    /** RDX pad is ~60x40 mm with 1325x720 raw units (~22.1 vs 18.0 units/mm): 1.22x Y gives isotropic feel. */
    static final float Y_SCALE = 1.22f;
    static final float DEADZONE = 1.5f;
    static final float MAX_STEP_RAW = 400f;
    /** Raw movement required while physically pressed before a click becomes a drag (filters press roll). */
    static final float DRAG_START = 40f;

    private float maxW = 1920f, maxH = 720f;
    private float curX = 960f, curY = 360f;
    private float lastRawX = -1f, lastRawY = -1f;
    private float pressRawX = -1f, pressRawY = -1f;
    private boolean tracking, pressed, dragging;

    void bounds(float w, float h) {
        if (w <= 0f || h <= 0f) return;
        maxW = w;
        maxH = h;
        curX = clamp(curX, 0f, maxW - 1f);
        curY = clamp(curY, 0f, maxH - 1f);
    }

    void setPosition(float x, float y) {
        curX = clamp(x, 0f, maxW - 1f);
        curY = clamp(y, 0f, maxH - 1f);
    }

    float x() { return curX; }
    float y() { return curY; }
    boolean isPressed() { return pressed; }
    boolean isDragging() { return dragging; }

    static float gainFor(int response) {
        if (response == 0) return 1.15f; // Precise
        if (response == 2) return 2.35f; // Fast
        return 1.65f; // Normal
    }

    /** Relative finger movement (raw pad coordinates). First sample after lift anchors without moving cursor. */
    void move(float rawX, float rawY, int response) {
        if (!tracking) {
            lastRawX = rawX;
            lastRawY = rawY;
            tracking = true;
            return;
        }
        float dx = rawX - lastRawX;
        float dy = rawY - lastRawY;
        lastRawX = rawX;
        lastRawY = rawY;
        float dist = (float) Math.hypot(dx, dy);
        if (dist < DEADZONE || dist > MAX_STEP_RAW) return;
        if (pressed) {
            if (!dragging) {
                if (Math.hypot(rawX - pressRawX, rawY - pressRawY) <= DRAG_START) return;
                dragging = true;
            }
        }
        float gain = gainFor(response);
        float accel = 1f + Math.min(0.85f, Math.max(0f, dist - 10f) * 0.025f);
        curX = clamp(curX + dx * gain * accel, 0f, maxW - 1f);
        curY = clamp(curY + dy * Y_SCALE * gain * accel, 0f, maxH - 1f);
    }

    /** Physical pad press down: keeps cursor frozen at its current spot until dragged past DRAG_START. */
    void pressDown(float rawX, float rawY) {
        pressed = true;
        dragging = false;
        pressRawX = rawX;
        pressRawY = rawY;
        lastRawX = rawX;
        lastRawY = rawY;
        tracking = true;
    }

    /** Physical pad press released (finger may still be resting/hovering on pad). */
    void pressUp() {
        pressed = false;
        dragging = false;
    }

    /** Finger lifted from pad: forgets raw anchor while keeping (curX, curY) where the user left it. */
    void lift() {
        tracking = false;
        pressed = false;
        dragging = false;
        lastRawX = -1f;
        lastRawY = -1f;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
