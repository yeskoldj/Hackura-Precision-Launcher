package com.rdx.fullscreen.usbhelper;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

public final class PermissionClickService extends AccessibilityService {
    private static final String TAG = "RDX.A11Y";
    private static final String SYSTEMUI_PKG = "com.android.systemui";
    private static final String USB_YIELD_KEY = "com.android.systemui.usb";
    private static final int MAX_RETRIES = 18;
    /** T140: detector scans after connecting: every DETECTOR_SCAN_MS for 3 minutes, stopping once dismissed. */
    static final int DETECTOR_SCANS = 90;
    static final long DETECTOR_SCAN_MS = 2000;
    private static final long RETRY_DELAY_MS = 180;
    private static final long CHECKBOX_SETTLE_MS = 200;

    /** True while a SystemUI USB permission/confirm dialog naming Hackura is actively on screen. */
    static volatile boolean usbDialogActive;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int retryCount;
    private int checkboxAttempts;
    private boolean usbYieldWatching;
    // Honda's detector re-shows its warning after every boot (persistent history bit). Its Dismiss
    // button only closes the dialog (no callback), so tapping it equals the user tapping it.
    // Active only while persistent mode (T30 switch) is on.
    static final String DETECTOR_PKG = "com.honda.maliciousdetector";
    static final String DETECTOR_MESSAGE = "Non authorized by Honda";
    static final String DISMISS = "Dismiss";
    private int detectorRetries;
    private final Runnable detectorRetry = new Runnable() { @Override public void run() { dismissDetectorWarning(); } };
    private boolean clicked;
    private boolean idsYieldWatching;
    private String yieldedOemPkg = "";
    private long yieldedOemStartMs = 0L;
    private String lastLoggedOemWin = "";
    private long lastLoggedOemWinMs = 0L;
    /** The dial sends one window event when it opens; turning it again while open sends none, so keep looking. */
    private static final int IDS_SCANS = 10;
    private int idsScansLeft;
    private int lastIdsMode;
    private boolean idsModeFound, idsNodesLogged;
    private final Runnable idsScanTask = new Runnable() { @Override public void run() {
        boolean open = observeIdsDialog();
        if (open && --idsScansLeft > 0) handler.postDelayed(this, 400L);
        else if (!idsModeFound) NativeOemTelemetryProvider.onIdsModeUnreadable(
            TelemetryBus.get(), android.os.SystemClock.elapsedRealtime());
    } };
    private final Runnable idsYieldWatch = new Runnable() {
        @Override public void run() {
            if (!idsYieldWatching) return;
            boolean yieldedPresent = false;
            boolean prioPresent = false;
            List<AccessibilityWindowInfo> windows = null;
            try {
                windows = getWindows();
                for (int i = 0; i < windows.size(); i++) {
                    AccessibilityNodeInfo root = windows.get(i).getRoot();
                    if (root == null) continue;
                    try {
                        CharSequence p = root.getPackageName();
                        CharSequence c = root.getClassName();
                        String ps = p == null ? "" : p.toString();
                        String cs = c == null ? "" : c.toString();
                        if (CockpitLogic.isOemPriorityPackage(ps)) {
                            prioPresent = true;
                        } else if (!yieldedOemPkg.isEmpty() && yieldedOemPkg.equals(ps)) {
                            if ("com.android.systemui".equals(ps)) {
                                // Ignore persistent StatusBar window; only treat SystemUI comfort popup as active
                                // when window class/content isn't StatusBar and within a bounded comfort timeout.
                                if (CockpitLogic.classifyOemWindow(ps, cs) == CockpitLogic.OEM_WIN_YIELD_INTERACTIVE) {
                                    yieldedPresent = true;
                                }
                            } else {
                                yieldedPresent = true;
                            }
                        } else if (CockpitLogic.classifyOemWindow(ps, cs) == CockpitLogic.OEM_WIN_YIELD_INTERACTIVE) {
                            yieldedPresent = true;
                        }
                    } finally {
                        root.recycle();
                    }
                }
            } catch (Exception ignored) {
                yieldedPresent = false;
            } finally {
                if (windows != null) for (AccessibilityWindowInfo w : windows) w.recycle();
            }
            if (!yieldedPresent && !prioPresent) {
                idsYieldWatching = false;
                yieldedOemPkg = "";
                AaOverlayService.onOemSettingsAbsent(false, false);
            } else {
                handler.postDelayed(this, 500L);
            }
        }
    };

    private final Runnable usbYieldWatch = new Runnable() {
        @Override public void run() {
            if (!usbYieldWatching) return;
            boolean usbPresent = isAnyUsbDialogVisible();
            if (!usbPresent) {
                usbYieldWatching = false;
                usbDialogActive = false;
                checkboxAttempts = 0;
                clicked = false;
                AaOverlayService.onOemSettingsAbsent(false, false);
                Log.i(TAG, "USB_DIALOG_CLEARED_RESTORING_HACKURA");
            } else {
                handler.postDelayed(this, 500L);
            }
        }
    };

    private final Runnable retryRunnable = new Runnable() {
        @Override
        public void run() {
            attemptClick();
        }
    };

    private final Runnable startupUsbScan = new Runnable() {
        @Override
        public void run() {
            if (clicked || usbYieldWatching) return;
            if (isAnyUsbDialogVisible()) {
                Log.i(TAG, "STARTUP_USB_DIALOG_DETECTED — handling pre-existing dialog");
                retryCount = 0;
                checkboxAttempts = 0;
                attemptClick();
            }
        }
    };

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence className = event.getClassName();
        CharSequence pkgName = event.getPackageName();
        if (className == null) return;

        String cls = className.toString();
        String pkg = pkgName != null ? pkgName.toString() : "";

        // Hard security guard: NEVER automate or click Android PackageInstaller confirmation.
        if (VehicleOtaManager.PACKAGE_INSTALLER_PKG.equals(pkg)) return;

        // Privacy-safe diagnostic log for Honda/Acura/SystemUI window events (pkg + cls only, zero view text)
        // so vehicle-specific popups (e.g. TLX Advance lumbar/seat adjustment) are verifiable in diagnostic logs.
        if (pkg.startsWith("com.honda.") || pkg.startsWith("com.acura.")
                || (SYSTEMUI_PKG.equals(pkg) && !cls.toLowerCase(java.util.Locale.US).contains("statusbar"))) {
            String key = pkg + "/" + cls;
            long nowMs = android.os.SystemClock.elapsedRealtime();
            if (!key.equals(lastLoggedOemWin) || (nowMs - lastLoggedOemWinMs) >= 500L) {
                lastLoggedOemWin = key;
                lastLoggedOemWinMs = nowMs;
                Log.i(TAG, "OEM_WIN_EVENT pkg=" + pkg + " cls=" + cls);
            }
        }

        // OEM safety-critical display priority (reverse camera, multi-view camera, OEM warnings/disclaimers):
        // immediately yield Welcome AND Hackura overlay so safety displays are never obstructed, then auto-restore.
        if (CockpitLogic.isOemPriorityPackage(pkg)) {
            AaOverlayService.onOemPriorityWindow(pkg);
            AaOverlayService.onOemSettingsYield(pkg);
            yieldedOemPkg = pkg;
            yieldedOemStartMs = android.os.SystemClock.elapsedRealtime();
            idsYieldWatching = true;
            handler.removeCallbacks(idsYieldWatch);
            handler.postDelayed(idsYieldWatch, 600L);
            return;
        }
        if (!pkg.isEmpty() && !getPackageName().equals(pkg)) {
            AaOverlayService.onNonPriorityWindow();
        }

        if (DETECTOR_PKG.equals(pkg) && AppSettings.feature(this, AppSettings.AUTO_DISMISS)) {
            Log.i(TAG, "DETECTOR_WINDOW class=" + cls);
            handler.removeCallbacks(detectorRetry);
            detectorRetries = 0;
            dismissDetectorWarning();
            return;
        }

        // Passive IDS Drive Mode observer & Individual Settings yield + OEM comfort popups (lumbar/seat/HVAC/memory):
        // - VehicleIDSDialog: debounce scan by 450ms + quiet non-essential Hackura UI redraws.
        // - PersonalIDSActivity or OEM comfort popup: temporarily yield Hackura's overlay without terminating
        //   Android Auto, navigation, media playback, or Standby, and auto-restore as soon as the OEM popup closes.
        int idsKind = CockpitLogic.classifyIdsWindow(pkg, cls);
        if (idsKind == CockpitLogic.IDS_WIN_INDIVIDUAL) {
            Log.i(TAG, "OEM_IDS_INDIVIDUAL_OPEN pkg=" + pkg + " cls=" + cls);
            DiagRecorder.markIncident("IDS_TRANSITION", "OEM_IDS_INDIVIDUAL_OPEN pkg=" + pkg);
            AaOverlayService.onOemSettingsYield(pkg);
            yieldedOemPkg = pkg;
            yieldedOemStartMs = android.os.SystemClock.elapsedRealtime();
            idsYieldWatching = true;
            handler.removeCallbacks(idsYieldWatch);
            handler.postDelayed(idsYieldWatch, 700L);
            return;
        }
        if (idsKind == CockpitLogic.IDS_WIN_DIALOG) {
            AaOverlayService.onOemTransientOverlayActive(3200L);
            handler.removeCallbacks(idsScanTask);
            idsScansLeft = IDS_SCANS;
            idsModeFound = idsNodesLogged = false;
            handler.postDelayed(idsScanTask, 450L);
            return;
        }
        int oemKind = CockpitLogic.classifyOemWindow(pkg, cls);
        if (oemKind == CockpitLogic.OEM_WIN_YIELD_INTERACTIVE) {
            Log.i(TAG, "OEM_COMFORT_POPUP_OPEN pkg=" + pkg + " cls=" + cls);
            AaOverlayService.onOemSettingsYield(pkg);
            yieldedOemPkg = pkg;
            yieldedOemStartMs = android.os.SystemClock.elapsedRealtime();
            idsYieldWatching = true;
            handler.removeCallbacks(idsYieldWatch);
            handler.postDelayed(idsYieldWatch, 600L);
            return;
        }
        if (idsYieldWatching && !pkg.isEmpty() && !CockpitLogic.isTransientSystemPackage(pkg)
                && !CockpitLogic.isOemPriorityPackage(pkg)) {
            idsYieldWatching = false;
            yieldedOemPkg = "";
            handler.removeCallbacks(idsYieldWatch);
            AaOverlayService.onOemSettingsClosed(pkg, cls);
        }

        // Match UsbPermissionActivity, UsbConfirmActivity ("Open Hackura when this USB device is connected?"),
        // UsbResolverActivity, OR android.app.Dialog from SystemUI (AlertActivity.dispatchPopulateAccessibilityEvent).
        boolean isPermDialog = CockpitLogic.isSystemUiUsbDialogClass(pkg, cls);

        if (isPermDialog) {
            long t = android.os.SystemClock.elapsedRealtime();
            Log.i(TAG, "Potential USB permission/confirm dialog: class=" + cls + " pkg=" + pkg + " at " + t + "ms");
            handler.removeCallbacks(retryRunnable);
            retryCount = 0;
            checkboxAttempts = 0;
            clicked = false;
            attemptClick();
        }
    }

    private void attemptClick() {
        if (clicked) return;
        retryCount++;

        // Try active window first (fastest path)
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            try {
                if (isUsbPermissionWindow(root) && tryClickInRoot(root)) return;
            } finally {
                root.recycle();
            }
        }

        // Active window didn't match — scan SystemUI windows only (F2 fix).
        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
            Log.d(TAG, "Scanning " + windows.size() + " windows (attempt " + retryCount + "/" + MAX_RETRIES + ")");
            for (AccessibilityWindowInfo window : windows) {
                AccessibilityNodeInfo wRoot = window.getRoot();
                if (wRoot != null) {
                    try {
                        if (isUsbPermissionWindow(wRoot) && tryClickInRoot(wRoot)) return;
                    } finally {
                        wRoot.recycle();
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "getWindows() failed: " + e.getMessage());
        } finally {
            if (windows != null) {
                for (AccessibilityWindowInfo w : windows) {
                    w.recycle();
                }
            }
        }

        if (retryCount < MAX_RETRIES) {
            Log.d(TAG, "Not found (attempt " + retryCount + "), retry in " + RETRY_DELAY_MS + "ms");
            handler.postDelayed(retryRunnable, RETRY_DELAY_MS);
        } else {
            Log.e(TAG, "FAILED after " + MAX_RETRIES + " attempts");
            AccessibilityNodeInfo debugRoot = getRootInActiveWindow();
            if (debugRoot != null) {
                try {
                    Log.e(TAG, "Final active window tree:");
                    dumpTree(debugRoot, 0);
                } finally {
                    debugRoot.recycle();
                }
            }
        }
    }

    /** Passive read-only scan of com.honda.ids.VehicleIDSDialog to publish active IDS Drive Mode. */
    private boolean observeIdsDialog() {
        boolean open = false;
        List<AccessibilityWindowInfo> windows = null;
        try {
            // The dial is an overlay, so the active window is often Hackura itself: look for the dial by package.
            windows = getWindows();
            for (int i = 0; i < windows.size(); i++) {
                AccessibilityNodeInfo root = windows.get(i).getRoot();
                if (root == null) continue;
                try {
                    if (!"com.honda.ids".contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) continue;
                    open = true;
                    java.util.List<String> lit = new java.util.ArrayList<String>();
                    java.util.Map<String, String> labels = new java.util.HashMap<String, String>();
                    collectIdsRows(root, 0, lit, labels);
                    int found = NativeOemTelemetryProvider.idsModeFromHighlight(lit, labels);
                    if (found == TelemetrySample.IDS_UNKNOWN && lit.isEmpty()) found = findSelectedIdsMode(root, 0);
                    if (found != TelemetrySample.IDS_UNKNOWN) {
                        idsModeFound = true;
                        if (found != lastIdsMode) {
                            idsScansLeft = IDS_SCANS;
                            Log.i("RDX.IDS", "IDS_MODE_OBSERVED mode=" + TelemetrySample.idsModeLabel(found));
                        }
                        lastIdsMode = found;
                        NativeOemTelemetryProvider.onIdsModeObserved(
                            TelemetryBus.get(), found, android.os.SystemClock.elapsedRealtime());
                    } else if (!idsNodesLogged) {
                        idsNodesLogged = true;
                        StringBuilder sb = new StringBuilder();
                        describeIdsNodes(root, 0, sb);
                        Log.i("RDX.IDS", "IDS_NODES" + sb);
                    }
                } finally {
                    root.recycle();
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (windows != null) for (AccessibilityWindowInfo w : windows) w.recycle();
        }
        return open;
    }

    /** Diagnostic only: state and size of the drive mode labels, never any other text on screen. */
    private void describeIdsNodes(AccessibilityNodeInfo node, int depth, StringBuilder sb) {
        if (node == null || depth > 10 || sb.length() > 600) return;
        CharSequence txt = node.getText() != null ? node.getText() : node.getContentDescription();
        int mode = txt == null ? TelemetrySample.IDS_UNKNOWN : NativeOemTelemetryProvider.parseIdsModeLabel(txt.toString());
        if (mode != TelemetrySample.IDS_UNKNOWN || node.isSelected() || node.isChecked()) {
            android.graphics.Rect r = new android.graphics.Rect();
            node.getBoundsInScreen(r);
            sb.append(" [").append(TelemetrySample.idsModeLabel(mode)).append(' ').append(node.getClassName())
                .append(" sel=").append(node.isSelected()).append(" chk=").append(node.isChecked())
                .append(" en=").append(node.isEnabled()).append(' ').append(r.width()).append('x').append(r.height()).append(']');
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { describeIdsNodes(child, depth + 1, sb); } finally { child.recycle(); }
        }
    }

    private void collectIdsRows(AccessibilityNodeInfo node, int depth, List<String> lit, java.util.Map<String, String> labels) {
        if (node == null || depth > 10) return;
        String id = node.getViewIdResourceName();
        String row = NativeOemTelemetryProvider.idsRowOf(id, "_mode_selected_background");
        if (row != null && node.isVisibleToUser()) lit.add(row);
        row = NativeOemTelemetryProvider.idsRowOf(id, "_mode_text_view");
        if (row != null && node.getText() != null) labels.put(row, node.getText().toString());
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { collectIdsRows(child, depth + 1, lit, labels); } finally { child.recycle(); }
        }
    }

    private int findSelectedIdsMode(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 10) return TelemetrySample.IDS_UNKNOWN;
        if (node.isSelected() || node.isChecked() || node.isFocused()) {
            CharSequence txt = node.getText();
            if (txt == null) txt = node.getContentDescription();
            if (txt != null) {
                int m = NativeOemTelemetryProvider.parseIdsModeLabel(txt.toString());
                if (m != TelemetrySample.IDS_UNKNOWN) return m;
            }
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                int m = findSelectedIdsMode(child, depth + 1);
                if (m != TelemetrySample.IDS_UNKNOWN) return m;
            } finally {
                child.recycle();
            }
        }
        return TelemetrySample.IDS_UNKNOWN;
    }

    private boolean isAnyUsbDialogVisible() {
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) {
            try {
                if (isUsbPermissionWindow(active) && namesOurApp(active)) return true;
            } finally {
                active.recycle();
            }
        }
        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
            for (int i = 0; i < windows.size(); i++) {
                AccessibilityNodeInfo wRoot = windows.get(i).getRoot();
                if (wRoot == null) continue;
                try {
                    if (isUsbPermissionWindow(wRoot) && namesOurApp(wRoot)) return true;
                } finally {
                    wRoot.recycle();
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (windows != null) for (AccessibilityWindowInfo w : windows) w.recycle();
        }
        return false;
    }

    private void armUsbDialogYield() {
        usbDialogActive = true;
        AaOverlayService.onOemSettingsYield(USB_YIELD_KEY);
        if (!usbYieldWatching) {
            usbYieldWatching = true;
            handler.removeCallbacks(usbYieldWatch);
            handler.postDelayed(usbYieldWatch, 500L);
        }
    }

    private boolean isUsbPermissionWindow(AccessibilityNodeInfo root) {
        // Verify this is a USB permission/confirm dialog, not some other SystemUI dialog.
        // Look for "USB" text anywhere in the tree as content validation.
        CharSequence pkg = root.getPackageName();
        if (pkg == null || !SYSTEMUI_PKG.equals(pkg.toString())) return false;
        List<AccessibilityNodeInfo> usbNodes = root.findAccessibilityNodeInfosByText("USB");
        if (usbNodes == null || usbNodes.isEmpty()) return false;
        for (AccessibilityNodeInfo n : usbNodes) n.recycle();
        return true;
    }

    private boolean tryClickInRoot(AccessibilityNodeInfo root) {
        // Only handle USB dialogs that explicitly name our app (never Honda's dialogs or ADB debugging prompts).
        if (!namesOurApp(root)) {
            Log.i(TAG, "USB_PERM_SKIPPED: dialog does not name Hackura");
            return false;
        }
        // Immediately yield Hackura's overlay so Welcome/Launcher never steals touchpad focus or obscures
        // the native SystemUI dialog (auto-restores cleanly once the dialog closes).
        armUsbDialogYield();

        // Respect explicit user authorization: only auto-accept when a main phone/device has been configured
        // (never blanket-accept unknown devices in setup mode), while still yielding for manual confirmation.
        boolean autoAllowed = PersistentMode.isEnabled(this) && !UsbHelperService.setupMode(this);
        boolean rememberPhone = AppSettings.feature(this, AppSettings.REMEMBER_PHONE);
        int cbState = inspectCheckbox(root, 0); // -1 = none, 0 = unchecked, 1 = checked
        int action = CockpitLogic.nextUsbDialogAction(
            true, true, autoAllowed, rememberPhone, cbState >= 0, cbState == 1, checkboxAttempts);

        if (action == CockpitLogic.USB_ACT_YIELD_MANUAL) {
            Log.i(TAG, "USB_DIALOG_YIELDED_MANUAL autoAllowed=" + autoAllowed
                + " cbState=" + cbState + " cbAttempts=" + checkboxAttempts);
            handler.removeCallbacks(retryRunnable);
            return true; // stop auto-retry so user can check + tap OK peacefully without focus fighting
        }

        if (action == CockpitLogic.USB_ACT_TICK_CHECKBOX) {
            checkboxAttempts++;
            boolean ticked = tickUseByDefault(root, 0);
            Log.i(TAG, "USB_DIALOG_PHASE1_TICK attempt=" + checkboxAttempts + " clicked=" + ticked
                + " (waiting " + CHECKBOX_SETTLE_MS + "ms to verify isChecked before OK)");
            handler.removeCallbacks(retryRunnable);
            handler.postDelayed(retryRunnable, CHECKBOX_SETTLE_MS);
            return true; // phase 1 done; phase 2 will verify isChecked()==true before pressing OK
        }

        if (clickButton(root, "OK") || clickButton(root, "Allow")) {
            long t = android.os.SystemClock.elapsedRealtime();
            Log.i(TAG, "SUCCESS — clicked USB confirm/permission OK on attempt " + retryCount
                + " cbChecked=" + (cbState == 1) + " at " + t + "ms");
            clicked = true;
            handler.removeCallbacks(retryRunnable);
            return true;
        }
        return false;
    }

    /** Returns -1 if no CheckBox present, 0 if unchecked, 1 if checked. */
    private int inspectCheckbox(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 12) return -1;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                if ("android.widget.CheckBox".equals(String.valueOf(child.getClassName()))) {
                    return child.isChecked() ? 1 : 0;
                }
                int sub = inspectCheckbox(child, depth + 1);
                if (sub >= 0) return sub;
            } finally {
                child.recycle();
            }
        }
        return -1;
    }

    /** The dialog text contains our app label (SystemUI writes the requesting app's label into the message). */
    private boolean namesOurApp(AccessibilityNodeInfo root) {
        String label = String.valueOf(getApplicationInfo().loadLabel(getPackageManager()));
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(label);
        boolean found = nodes != null && !nodes.isEmpty();
        if (nodes != null) for (AccessibilityNodeInfo n : nodes) n.recycle();
        return found;
    }

    /** Ticks the dialog's CheckBox (or its clickable parent container) if it is not ticked yet. */
    private boolean tickUseByDefault(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 12) return false;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                if ("android.widget.CheckBox".equals(String.valueOf(child.getClassName()))) {
                    if (child.isChecked()) { Log.i(TAG, "REMEMBER_PHONE checkbox already ticked"); return true; }
                    boolean ticked = child.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    if (!ticked) {
                        AccessibilityNodeInfo parent = child.getParent();
                        if (parent != null) {
                            try {
                                if (parent.isClickable()) ticked = parent.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                            } finally {
                                parent.recycle();
                            }
                        }
                    }
                    Log.i(TAG, "REMEMBER_PHONE ticked 'use by default' result=" + ticked + " text=" + child.getText());
                    return ticked;
                }
                if (tickUseByDefault(child, depth + 1)) return true;
            } finally {
                child.recycle();
            }
        }
        if (depth == 0) Log.i(TAG, "REMEMBER_PHONE no checkbox in this dialog");
        return false;
    }

    private boolean clickButton(AccessibilityNodeInfo root, String text) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(text);
        if (nodes == null || nodes.isEmpty()) return false;
        boolean success = false;
        try {
            for (AccessibilityNodeInfo node : nodes) {
                if (success) continue; // still iterate to recycle all
                if (node.isClickable()) {
                    Log.i(TAG, "Found clickable: '" + node.getText() + "' class=" + node.getClassName());
                    success = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    Log.i(TAG, "performAction(CLICK) returned " + success);
                    continue;
                }
                AccessibilityNodeInfo parent = node.getParent();
                if (parent != null) {
                    try {
                        if (parent.isClickable()) {
                            Log.i(TAG, "Found clickable parent: class=" + parent.getClassName());
                            success = parent.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                            Log.i(TAG, "performAction(CLICK) on parent returned " + success);
                        }
                    } finally {
                        parent.recycle();
                    }
                }
            }
        } finally {
            for (AccessibilityNodeInfo node : nodes) node.recycle();
        }
        return success;
    }

    /** True only for the exact button label; "Remove all" can never match. */
    static boolean isDismissLabel(CharSequence text) {
        return text != null && DISMISS.equalsIgnoreCase(text.toString().trim());
    }

    private void dismissDetectorWarning() {
        if (!AppSettings.feature(this, AppSettings.AUTO_DISMISS)) { Log.i(TAG, "DETECTOR_SKIPPED auto-dismiss off"); return; }
        detectorRetries++;
        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
            for (AccessibilityWindowInfo window : windows) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    CharSequence pkg = root.getPackageName();
                    if (pkg == null || !DETECTOR_PKG.equals(pkg.toString())) continue;
                    List<AccessibilityNodeInfo> message = root.findAccessibilityNodeInfosByText(DETECTOR_MESSAGE);
                    boolean isWarning = message != null && !message.isEmpty();
                    if (message != null) for (AccessibilityNodeInfo n : message) n.recycle();
                    if (!isWarning) continue;
                    if (clickExactDismiss(root)) { Log.i(TAG, "DETECTOR_WARNING_DISMISSED attempt=" + detectorRetries); return; }
                } finally {
                    root.recycle();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Detector scan failed: " + e.getClass().getSimpleName());
        } finally {
            if (windows != null) for (AccessibilityWindowInfo w : windows) w.recycle();
        }
        // T140: the warning appears about 10 s after boot, often after we connect; keep looking for 3 minutes.
        if (detectorRetries < DETECTOR_SCANS) handler.postDelayed(detectorRetry, DETECTOR_SCAN_MS);
        else Log.w(TAG, "DETECTOR_WARNING_NOT_SEEN after " + DETECTOR_SCANS + " scans");
    }

    private boolean clickExactDismiss(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(DISMISS);
        if (nodes == null) return false;
        boolean done = false;
        try {
            for (AccessibilityNodeInfo node : nodes) {
                if (done || !isDismissLabel(node.getText())) continue;
                if (node.isClickable()) { done = node.performAction(AccessibilityNodeInfo.ACTION_CLICK); continue; }
                AccessibilityNodeInfo parent = node.getParent();
                if (parent != null) {
                    try { if (parent.isClickable()) done = parent.performAction(AccessibilityNodeInfo.ACTION_CLICK); }
                    finally { parent.recycle(); }
                }
            }
        } finally {
            for (AccessibilityNodeInfo node : nodes) node.recycle();
        }
        return done;
    }

    private void dumpTree(AccessibilityNodeInfo node, int depth) {
        if (node == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) sb.append("  ");
        sb.append(node.getClassName());
        sb.append(" pkg=").append(node.getPackageName());
        sb.append(" text='").append(node.getText()).append("'");
        sb.append(" click=").append(node.isClickable());
        sb.append(" desc='").append(node.getContentDescription()).append("'");
        Log.i(TAG, sb.toString());
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    dumpTree(child, depth + 1);
                } finally {
                    child.recycle();
                }
            }
        }
    }

    /** True while this service receives key events; the overlay reads Home/side panel itself otherwise (T80). */
    static volatile boolean keysObserved;

    private int keyLogs;
    private final HomeToggle.SidePanel sidePanel = new HomeToggle.SidePanel();
    private boolean sidePanelConsumedDown;
    private final Runnable sidePanelHoldFire = new Runnable() {
        @Override public void run() {
            if (sidePanel.fireHold()) {
                Log.i(TAG, "SIDE_PANEL_HOLD_TIMER_FIRED");
                AaOverlayService.onObservedSidePanelLong(PermissionClickService.this);
            }
        }
    };

    /**
     * Observes Home (never consumed) and manages the physical Side-Panel (KEYCODE_GUIDE = 172) button:
     * - When Hackura's overlay is visibly active and GUIDE is pressed alone, consume GUIDE so Honda never
     *   opens Acura's unwanted OEM 30% side-panel sidebar over Hackura, and arm a hold timer so Quick Switcher
     *   pops open immediately while holding (~650ms in Hybrid mode).
     * - When Hackura is minimized/not running OR another key is held (e.g. Diagnostics 3-button combo),
     *   return false so Honda receives every button untouched.
     */
    @Override
    protected boolean onKeyEvent(android.view.KeyEvent event) {
        if (keyLogs < 400) { keyLogs++; Log.i(TAG, "A11Y_KEY code=" + event.getKeyCode() + " scan=" + event.getScanCode() + " action=" + event.getAction() + " repeat=" + event.getRepeatCount() + " source=" + event.getSource()); }
        int code = event.getKeyCode();
        int action = event.getAction();
        if (code == android.view.KeyEvent.KEYCODE_HOME && action == android.view.KeyEvent.ACTION_UP && !event.isCanceled()) {
            idsYieldWatching = false;
            handler.removeCallbacks(idsYieldWatch);
            usbYieldWatching = false;
            usbDialogActive = false;
            handler.removeCallbacks(usbYieldWatch);
            AaOverlayService.onObservedHome();
        }

        if (code != HomeToggle.SidePanel.GUIDE) {
            if (action == android.view.KeyEvent.ACTION_DOWN) handler.removeCallbacks(sidePanelHoldFire);
            sidePanel.onKey(code, action, event.getRepeatCount(), event.isCanceled(),
                event.getEventTime() - event.getDownTime(), AaOverlayService.sidePanelLongMs());
            return false; // never consume non-GUIDE keys
        }

        long longMs = AaOverlayService.sidePanelLongMs();
        int panel = sidePanel.onKey(code, action, event.getRepeatCount(), event.isCanceled(),
            event.getEventTime() - event.getDownTime(), longMs);

        if (action == android.view.KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                handler.removeCallbacks(sidePanelHoldFire);
                boolean exclusive = sidePanel.isExclusiveGuideDown();
                boolean shouldConsume = exclusive && AaOverlayService.shouldConsumeSidePanelKey();
                sidePanelConsumedDown = shouldConsume;
                if (exclusive) handler.postDelayed(sidePanelHoldFire, longMs);
                return shouldConsume;
            }
            if (panel == HomeToggle.SidePanel.LONG) {
                handler.removeCallbacks(sidePanelHoldFire);
                AaOverlayService.onObservedSidePanelLong(this);
            }
            return sidePanelConsumedDown;
        }

        if (action == android.view.KeyEvent.ACTION_UP) {
            handler.removeCallbacks(sidePanelHoldFire);
            boolean consumeUp = sidePanelConsumedDown;
            sidePanelConsumedDown = false;
            if (panel == HomeToggle.SidePanel.SHORT) AaOverlayService.onObservedSidePanel();
            else if (panel == HomeToggle.SidePanel.LONG) AaOverlayService.onObservedSidePanelLong(this);
            return consumeUp;
        }

        return sidePanelConsumedDown;
    }

    @Override
    public void onInterrupt() {
        Log.w(TAG, "AccessibilityService interrupted");
    }

    @Override
    public void onDestroy() {
        keysObserved = false;
        handler.removeCallbacks(sidePanelHoldFire);
        sidePanel.reset();
        sidePanelConsumedDown = false;
        handler.removeCallbacks(retryRunnable);
        handler.removeCallbacks(detectorRetry);
        idsYieldWatching = false;
        handler.removeCallbacks(idsScanTask);
        handler.removeCallbacks(idsYieldWatch);
        usbYieldWatching = false;
        usbDialogActive = false;
        handler.removeCallbacks(usbYieldWatch);
        handler.removeCallbacks(startupUsbScan);
        super.onDestroy();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        CarStart.watch(this);
        AccessibilityServiceInfo info = new AccessibilityServiceInfo();
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
        info.flags = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                | AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        setServiceInfo(info);
        keysObserved = true;
        // Persistent mode: after boot or OTA replace, a USB confirm/permission dialog or Honda detector warning
        // may ALREADY be visible before AccessibilityManagerService finished binding us. Scan immediately.
        detectorRetries = 0;
        if (AppSettings.feature(this, AppSettings.AUTO_DISMISS)) handler.postDelayed(detectorRetry, 1000);
        handler.removeCallbacks(startupUsbScan);
        handler.postDelayed(startupUsbScan, 250L);
        handler.postDelayed(startupUsbScan, 1200L);
        Log.i(TAG, "PermissionClickService connected — watching for USB confirm/permission dialogs");
    }
}
