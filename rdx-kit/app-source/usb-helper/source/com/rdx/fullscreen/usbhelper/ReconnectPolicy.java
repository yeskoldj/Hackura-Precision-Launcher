package com.rdx.fullscreen.usbhelper;

/**
 * The single gate for starting AA sessions and deciding what happens when one ends. Pure logic,
 * host-tested. One live session at a time (identified by generation); no start while disabled,
 * active or cooling down; a session that could not release its workers/native objects, or an
 * explicit operator STOP, disables reconnect; at most MAX_RESTARTS restarts per WINDOW_MS.
 */
final class ReconnectPolicy {
    static final int IGNORE = 0, REARM = 1, DISABLE = 2;
    static final int MAX_RESTARTS = 3;
    static final long WINDOW_MS = 10 * 60 * 1000L;
    static final long COOLDOWN_MS = 3000;
    /** A started session that never reports in within this time is treated as lost (fail closed). */
    static final long START_GRACE_MS = 15000;

    /** Process-wide, so a recreated helper never reuses a generation that has an old end record. */
    private static int issued;
    private int generation;
    private boolean active;
    private long startedAt;
    private int restarts;
    private long windowStart = -1;
    private long cooldownUntil = -1;
    private boolean disabled;
    private String lastReason = "none";

    /** Returns the new generation, or -1 when a start is not allowed now (see lastReason). */
    int sessionStarted(long nowMs) {
        if (disabled) { lastReason = "reconnect disabled"; return -1; }
        if (active) { lastReason = "session " + generation + " already active"; return -1; }
        if (nowMs < cooldownUntil) { lastReason = "cooldown " + (cooldownUntil - nowMs) + "ms"; return -1; }
        generation = ++issued;
        active = true;
        startedAt = nowMs;
        return generation;
    }

    int generation() { return generation; }
    boolean active() { return active; }
    boolean disabled() { return disabled; }
    long cooldownUntil() { return cooldownUntil; }
    String lastReason() { return lastReason; }

    /** True when an active session has neither gone live nor ended within the grace period. */
    boolean startOverdue(long nowMs) { return active && nowMs - startedAt > START_GRACE_MS; }

    int sessionEnded(int reportedGeneration, boolean clean, boolean operatorStop, long nowMs) {
        if (disabled) { lastReason = "already disabled"; return IGNORE; }
        if (!active || reportedGeneration != generation) { lastReason = "stale generation " + reportedGeneration + " current " + generation; return IGNORE; }
        active = false;
        if (operatorStop) { disabled = true; lastReason = "operator stop"; return DISABLE; }
        if (!clean) { disabled = true; lastReason = "workers or native resources not confirmed released"; return DISABLE; }
        if (windowStart < 0 || nowMs - windowStart > WINDOW_MS) { windowStart = nowMs; restarts = 0; }
        restarts++;
        if (restarts > MAX_RESTARTS) { disabled = true; lastReason = "restart budget exhausted"; return DISABLE; }
        cooldownUntil = nowMs + COOLDOWN_MS;
        lastReason = "rearm " + restarts + "/" + MAX_RESTARTS;
        return REARM;
    }
}
