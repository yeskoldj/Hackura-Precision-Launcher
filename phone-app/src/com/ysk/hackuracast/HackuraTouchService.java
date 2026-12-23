package com.ysk.hackuracast;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Optional AccessibilityService used ONLY for Mode 2 (Screen Mirror) so the RDX touchpad
 * can tap, drag, scroll, and press Back on any native phone app without root.
 * Mode 1 (Car Browser VirtualDisplay) injects touches directly and does not need this service.
 */
public final class HackuraTouchService extends AccessibilityService {
    private static final String TAG = "HackuraTouch";
    private static volatile HackuraTouchService instance;

    private float downX = -1f;
    private float downY = -1f;
    private long downTimeMs = 0L;

    public static boolean isEnabled() {
        return instance != null;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Log.i(TAG, "HackuraTouchService connected");
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    public static void handleTouch(int ctrlType, int normX, int normY) {
        HackuraTouchService s = instance;
        if (s == null) return;
        s.onTouch(ctrlType, normX, normY);
    }

    public static void handleScroll(int dy) {
        HackuraTouchService s = instance;
        if (s == null) return;
        s.onScroll(dy);
    }

    public static void handleBack() {
        HackuraTouchService s = instance;
        if (s == null) return;
        s.performGlobalAction(GLOBAL_ACTION_BACK);
    }

    private int[] displaySize() {
        DisplayMetrics dm = new DisplayMetrics();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm != null && wm.getDefaultDisplay() != null) {
            wm.getDefaultDisplay().getRealMetrics(dm);
        }
        int w = dm.widthPixels > 0 ? dm.widthPixels : 1080;
        int h = dm.heightPixels > 0 ? dm.heightPixels : 2200;
        return new int[] { w, h };
    }

    private void onTouch(int ctrlType, int normX, int normY) {
        int[] sz = displaySize();
        float px = (normX / 10000f) * sz[0];
        float py = (normY / 10000f) * sz[1];
        if (ctrlType == CastService.CTRL_TOUCH_DOWN) {
            downX = px;
            downY = py;
            downTimeMs = android.os.SystemClock.uptimeMillis();
        } else if (ctrlType == CastService.CTRL_TOUCH_UP) {
            if (downX < 0f) { downX = px; downY = py; }
            float dx = px - downX;
            float dy = py - downY;
            Path path = new Path();
            path.moveTo(downX, downY);
            long dur;
            if (dx * dx + dy * dy > 400f) {
                path.lineTo(px, py);
                dur = Math.max(80L, Math.min(400L, android.os.SystemClock.uptimeMillis() - downTimeMs));
            } else {
                dur = 50L;
            }
            dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, dur))
                .build(), null, null);
            downX = -1f;
            downY = -1f;
        }
    }

    private void onScroll(int dy) {
        int[] sz = displaySize();
        float cx = sz[0] * 0.5f;
        float cy = sz[1] * 0.5f;
        float shift = Math.max(-sz[1] * 0.35f, Math.min(sz[1] * 0.35f, -dy * 1.4f));
        if (Math.abs(shift) < 12f) return;
        Path path = new Path();
        path.moveTo(cx, cy);
        path.lineTo(cx, Math.max(10f, Math.min(sz[1] - 10f, cy + shift)));
        dispatchGesture(new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path, 0, 120L))
            .build(), null, null);
    }
}
