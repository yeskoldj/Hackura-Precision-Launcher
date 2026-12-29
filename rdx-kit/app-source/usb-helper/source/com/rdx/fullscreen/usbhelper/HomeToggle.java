package com.rdx.fullscreen.usbhelper;

/**
 * Decides what a Honda Home press does to the AA overlay. Pure logic, host-tested.
 * Visible + Home: minimize (Honda screens usable, AA session and audio keep running).
 * Minimized + Home: nothing (Home always means Honda Home; user preference 2026-11-04).
 * Minimized + side-panel button: restore AA.
 */
final class HomeToggle {
    static final int NONE = 0, MINIMIZE = 1, RESTORE = 2;
    static final long DOUBLE_MS = 1200;

    private boolean minimized;
    private long lastHomeMs = Long.MIN_VALUE;

    boolean minimized() { return minimized; }

    int onHome(long nowMs) {
        lastHomeMs = nowMs;
        if (minimized) return NONE;
        minimized = true;
        return MINIMIZE;
    }

    /** Side-panel button release: brings AA back only when it is minimized. */
    int onSidePanel() {
        if (!minimized) return NONE;
        minimized = false;
        lastHomeMs = Long.MIN_VALUE;
        return RESTORE;
    }

    /**
     * Side-panel (Guide) button state machine:
     * - Fires LONG once when held alone >= longMs (either via repeat, hold timer, or release) to open Quick Switcher
     *   in Hybrid mode (650ms) or AA Settings in Direct/Quick modes (1500ms).
     * - Once LONG fires during a hold, the subsequent ACTION_UP returns NONE (no double trigger).
     * - Every other non-canceled release is SHORT with zero added delay.
     * - During the Diagnostics three-button shortcut (any other key held down), isExclusiveGuideDown() is false
     *   and LONG never fires.
     */
    static final class SidePanel {
        static final int NONE = 0, SHORT = 1, LONG = 2;
        static final long LONG_MS = 1500;
        static final long HYBRID_LONG_MS = 650;
        static final int GUIDE = 172;
        private final java.util.HashSet<Integer> down = new java.util.HashSet<Integer>();
        private boolean guideDown, otherSeen, fired;

        /** True while GUIDE is pressed alone (safe to consume and arm hold timer). */
        boolean isExclusiveGuideDown() {
            return guideDown && !otherSeen && down.isEmpty();
        }

        /** Called by a Handler hold timer after longMs: fires LONG once while GUIDE is still held alone. */
        boolean fireHold() {
            if (!guideDown || otherSeen || fired || !down.isEmpty()) return false;
            fired = true;
            return true;
        }

        void reset() {
            down.clear();
            guideDown = false;
            otherSeen = false;
            fired = false;
        }

        int onKey(int code, int action, int repeat, boolean canceled, long heldMs) {
            return onKey(code, action, repeat, canceled, heldMs, LONG_MS);
        }

        int onKey(int code, int action, int repeat, boolean canceled, long heldMs, long longMs) {
            long threshold = longMs > 0 ? longMs : LONG_MS;
            if (code != GUIDE) {
                if (action == 0) { down.add(code); if (guideDown) otherSeen = true; }
                else if (action == 1) down.remove(code);
                return NONE;
            }
            if (action == 0) {
                if (repeat == 0) {
                    guideDown = true;
                    otherSeen = !down.isEmpty();
                    fired = false;
                    return NONE;
                }
                if (guideDown && !otherSeen && !fired && down.isEmpty() && !canceled && heldMs >= threshold) {
                    fired = true;
                    return LONG;
                }
                return NONE;
            }
            if (action != 1) return NONE;
            boolean alone = guideDown && !otherSeen && down.isEmpty();
            boolean wasFired = fired;
            guideDown = false;
            fired = false;
            if (wasFired || canceled) return NONE;
            return alone && heldMs >= threshold ? LONG : SHORT;
        }
    }

    /** Restore by another route (on-screen button). */
    void restored() { minimized = false; lastHomeMs = Long.MIN_VALUE; }

    /** Minimized by a long Back press (Honda consumes Home while our overlay has focus). */
    void minimizedByBack() { minimized = true; lastHomeMs = Long.MIN_VALUE; }

    void reset() { minimized = false; lastHomeMs = Long.MIN_VALUE; }

    /**
     * Back key while AA is visible: a short press is sent to the phone as Back on release;
     * holding it for LONG_MS minimizes instead (fires once, on the repeat or on release).
     */
    static final class BackHold {
        static final int CONSUME = 0, SHORT = 1, MINIMIZE = 2;
        static final long LONG_MS = 800;
        private boolean down, fired;

        int onKey(int action, int repeat, boolean canceled, long heldMs) {
            if (action == 0) {
                if (repeat == 0) { down = true; fired = false; return CONSUME; }
                if (down && !fired && !canceled && heldMs >= LONG_MS) { fired = true; return MINIMIZE; }
                return CONSUME;
            }
            if (action != 1) return CONSUME;
            boolean wasDown = down, wasFired = fired;
            down = false; fired = false;
            if (!wasDown || wasFired || canceled) return CONSUME;
            return heldMs >= LONG_MS ? MINIMIZE : SHORT;
        }

        void reset() { down = false; fired = false; }
    }
}
