package com.rdx.fullscreen.usbhelper;

/**
 * Actual head-unit master volume as reported by Android; never estimates or changes volume.
 *
 * Suppresses non-user volume HUD popups caused by Honda's DSP automatically switching between
 * the Media volume preset and the Notification/Guidance prompt volume preset (which emits
 * MASTER_VOLUME_CHANGED_ACTION on prompt start and again on prompt end without driver input).
 */
public final class VolumeFeedback {
    // Honda's own amplifier broadcast needs a system permission; Android's master-volume broadcast
    // mirrors the knob (seen 14..18 while turning it, 2026-11-04) and has no receiver permission.
    public static final String ACTION = "android.media.MASTER_VOLUME_CHANGED_ACTION";
    public static final String EXTRA = "android.media.EXTRA_MASTER_VOLUME_VALUE";
    public static final long DISPLAY_MS = 3000L;

    /** Window around an audio-focus prompt transition (chime/guidance start or end) to absorb preset swaps. */
    static final long PROMPT_SUPPRESS_MS = 750L;
    /** The car can take about a second to put the old preset back (951 ms measured). Within this longer window only
     *  preset-like changes are absorbed: a jump of two or more, or a return to the level before the prompt. */
    static final long PRESET_SETTLE_MS = 2000L;
    /** Consecutive step window confirming active physical knob/wheel rotation even during a prompt edge. */
    static final long KNOB_FOLLOWUP_MS = 450L;
    /** Cooldown after a real user volume adjustment during which larger fast-spin deltas are trusted. */
    static final long ACTIVE_KNOB_GRACE_MS = 1500L;

    private int level = -1;
    private volatile long lastPromptTransitionMs = -10000L;
    private long lastChangeMs = -10000L;
    private long lastManualShownMs = -10000L;
    private int lastDeltaDir = 0;
    private int levelBeforePrompt = -1;

    /** Seeds the current baseline volume quietly at startup so connecting does not flash the HUD. */
    public void seed(int current) {
        if (current >= 0 && current <= 127) {
            level = current;
        }
    }

    /** Records an audio-prompt / notification / guidance focus transition (start or end). */
    public void notePromptTransition(long nowMs) {
        lastPromptTransitionMs = nowMs;
    }

    /** Backwards-compatible single-arg update using a synthetic advancing timestamp. */
    public boolean update(int received) {
        return update(received, Math.max(lastChangeMs + 2000L, 10000L));
    }

    /**
     * Updates stored volume and returns true ONLY when the volume HUD should be displayed to the driver.
     * Always tracks the latest level internally so subsequent real knob turns report the exact current value.
     */
    public boolean update(int received, long nowMs) {
        if (received < 0 || received > 127) return false;
        if (level < 0) {
            // Initial baseline capture — record silently without flashing the HUD on connect/notification.
            level = received;
            lastChangeMs = nowMs;
            return false;
        }
        if (received == level) return false;

        int delta = received - level;
        int absDelta = Math.abs(delta);
        int dir = delta > 0 ? 1 : -1;
        boolean consecutiveKnobStep = (nowMs - lastChangeMs) <= KNOB_FOLLOWUP_MS
            && dir == lastDeltaDir && absDelta <= 2;
        boolean inActiveKnobSession = (nowMs - lastManualShownMs) <= ACTIVE_KNOB_GRACE_MS;

        int previous = level;
        level = received;
        lastChangeMs = nowMs;
        lastDeltaDir = dir;

        // 1) Absorb automatic Honda DSP Media <-> Notification/Guidance preset jumps during focus transitions
        //    unless the driver is clearly turning the physical knob step-by-step.
        boolean nearPromptEdge = (nowMs - lastPromptTransitionMs) >= 0L
            && (nowMs - lastPromptTransitionMs) <= PROMPT_SUPPRESS_MS;
        boolean settling = (nowMs - lastPromptTransitionMs) >= 0L
            && (nowMs - lastPromptTransitionMs) <= PRESET_SETTLE_MS;
        boolean presetLike = absDelta >= 2 || received == levelBeforePrompt;
        if (!consecutiveKnobStep && (nearPromptEdge || (settling && presetLike && !inActiveKnobSession))) {
            levelBeforePrompt = received == levelBeforePrompt ? -1 : previous;
            return false;
        }

        // 2) Absorb isolated single-broadcast preset teleports (|delta| >= 3) when no knob movement is active
        //    (covers Bluetooth / OEM Honda chimes even when Android Auto guidance channel is not active).
        if (absDelta >= 3 && !inActiveKnobSession && !consecutiveKnobStep) {
            return false;
        }

        lastManualShownMs = nowMs;
        levelBeforePrompt = -1;
        return true;
    }

    public int level() { return level; }

    public void reset() {
        level = -1;
        lastPromptTransitionMs = -10000L;
        lastChangeMs = -10000L;
        lastManualShownMs = -10000L;
        lastDeltaDir = 0;
        levelBeforePrompt = -1;
    }
}
