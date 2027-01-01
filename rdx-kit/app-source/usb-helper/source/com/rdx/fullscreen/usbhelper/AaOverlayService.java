package com.rdx.fullscreen.usbhelper;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Fullscreen AA overlay using TYPE_SYSTEM_ERROR.
 *
 * Creates a 1920x720 overlay covering the entire physical framebuffer.
 * Contains a TextureView whose Surface is reserved for MediaCodec video
 * output — never locked for Canvas drawing (F8 fix). Test-mode diagnostics
 * render to a sibling View on top.
 *
 * Touch input from the car's touchpad (0-1325 x 0-720) is scaled to the
 * AA video coordinate space. The AA protocol negotiates 1920x1080 nominal
 * with 360px height margin, producing 1920x720 active video area.
 *
 * Actions:
 *   aa.overlay.START  — show overlay with test pattern (60s auto-dismiss)
 *   aa.overlay.VIDEO  — show overlay without test pattern (for live video)
 *   aa.overlay.STOP   — remove overlay and stop service
 */
public final class AaOverlayService extends Service {
    private static final String TAG = "RDX.AAOVERLAY";
    static final String ACTION_LAUNCHER = "aa.overlay.LAUNCHER";
    static final String ACTION_IGNITION_WELCOME = "aa.overlay.IGNITION_WELCOME";

    private static final int OVERLAY_W = 1920;
    private static final int OVERLAY_H = 720;

    // Touchpad range measured on car 2026-10-27 (6 DOWN samples, x max=1324)
    // InputConfig.hondaReference() uses 1325x720
    private static final float TOUCHPAD_X_MAX = 1325f;
    private static final float TOUCHPAD_Y_MAX = 720f;

    // Active video area after margin removal.
    // Protocol sends 1920x1080 nominal (VideoConfig.fullscreenExperiment)
    // with 360px height margin → 1920x720 active content.
    private static final int VIDEO_W = 1920;
    private static final int VIDEO_H = 720;

    private static final long TEST_DISMISS_MS = 60000;

    private WindowManager wm;
    private FrameLayout container;
    private TextureView textureView;
    private View diagnosticView;
    /** T394 warm-up mask: a black view with the Hackura logo, shown over the video while a wireless session settles. */
    private View warmupMask;
    /** Phone Mirror + Native Precision Launcher overlay (TCP port 5299). */
    private MirrorReceiver mirrorReceiver;
    private FrameLayout launcherLayer;
    private WelcomeLayer welcome;
    private boolean welcomeTouch, welcomeBack;
    private volatile boolean oemPriorityActive;
    private final CockpitLogic.OemYieldState oemYield = new CockpitLogic.OemYieldState();
    private final Runnable clearOemPriority = new Runnable() {
        @Override public void run() { oemPriorityActive = false; }
    };
    private final Runnable clearTransientQuiet = new Runnable() {
        @Override public void run() {
            if (launcherView != null) launcherView.setTransientQuiet(false);
        }
    };
    private boolean welcomeActive() { return welcome != null && welcome.active(); }
    private CarLauncherView launcherView;
    private View launcherCursorView;
    private TextView launcherToast;
    private final Runnable hideLauncherToast = new Runnable() {
        public void run() { if (launcherToast != null) launcherToast.setVisibility(View.GONE); }
    };
    private FrameLayout mirrorLayer;
    /** The phone has a car app open, on screen or in the background. */
    private boolean carAppOpen;
    private TextureView mirrorTexture;
    private final QuickSwitcherLogic.SessionTracker switcherSessions = new QuickSwitcherLogic.SessionTracker();
    private final java.util.Map<String, Bitmap> switcherThumbs = new java.util.HashMap<String, Bitmap>();
    private QuickSwitcherOverlayView quickSwitcherOverlay;
    private final Runnable dismissQuickSwitcherTimeout = new Runnable() {
        @Override public void run() { dismissQuickSwitcher(); }
    };
    private Surface mirrorSurface;
    private TextView mirrorBadge;
    private View mirrorCursorView;
    private View mirrorSplitSeam;
    private float mirrorCursorX = OVERLAY_W / 2f;
    private float mirrorCursorY = OVERLAY_H / 2f;
    private boolean mirrorCursorVisible;
    private boolean mirrorCursorPressed;
    private final TrackpadPointer trackpad = new TrackpadPointer();
    private final ScrollStrip.Wheel mirrorScrollWheel = new ScrollStrip.Wheel();
    private int mirrorVideoW, mirrorVideoH;
    private int mirrorDstX, mirrorDstY, mirrorDstW = OVERLAY_W, mirrorDstH = OVERLAY_H;
    private boolean mirrorFill;
    /** Split screen: the video sits on one of Android Auto's two cards. Android Auto keeps running, whole, below it. */
    private int[] aaCards = CockpitLogic.AA_CARDS;
    private int splitX = 115, splitY = CockpitLogic.AA_CARD_MARGIN_Y, splitW = 1165, splitH = OVERLAY_H - CockpitLogic.AA_CARD_MARGIN_Y * 2, splitEncW = 1152;
    /** Which side the pad is on. It never changes during a press. */
    private boolean padOnAa, padPressed;
    /** Live split-screen view mode (apps always open full screen; side-panel button or Map enters split). */
    private boolean splitMode;
    /** Auto-switch AA from single-app fullscreen to its 2-card dashboard once per split-screen entry: 0 idle, 1 HOME sent, 2 done. */
    private boolean splitActive;
    private int splitAutoStep;
    private final Runnable checkCards = new Runnable() {
        public void run() { if (mirrorLayer != null && splitOn() && !padPressed && findCards()) applySplit(); }
    };
    private final HomeToggle.BackHold mirrorBackHold = new HomeToggle.BackHold();
    private final Runnable hideMirrorBadge = new Runnable() {
        public void run() {
            if (mirrorBadge != null) mirrorBadge.setVisibility(View.GONE);
        }
    };
    private final Runnable hideMirrorCursor = new Runnable() {
        public void run() {
            mirrorCursorVisible = false;
            if (launcherView != null) launcherView.onCursorHide();
            if (mirrorCursorView != null) mirrorCursorView.invalidate();
            if (launcherCursorView != null) launcherCursorView.invalidate();
        }
    };
    private Handler handler;
    private Surface videoSurface;
    private boolean testMode;
    private boolean standaloneLauncher;
    private volatile int videoEpoch = -1;
    private boolean surfaceReady;
    int videoEpoch() { return videoEpoch; }
    // Accessed only on the service/UI thread. Producer callbacks post changes here.
    private VideoGeometry videoGeometry;
    private VideoGeometry.Projection projection;
    private int decodedWidth, decodedHeight;
    private boolean destroyed;
    private boolean captureNextSession;
    private boolean bZoneNextSession;
    private FocusCapture focusCapture;

    private static volatile AaOverlayService instance;

    private int touchCount;
    private int ignoredHoverCount;
    private final InputEvents.SelectPress selectPress = new InputEvents.SelectPress();
    private final VolumeFeedback volumeFeedback = new VolumeFeedback();
    private View volumeHud;
    private int volumeMax = -1; // from AudioManager.getMasterMaxVolume() when available
    private int lastVolumeHudStyle = -1;
    private boolean volumeReceiverRegistered;
    private final Runnable hideVolumeHud = new Runnable() {
        public void run() {
            final View hud=volumeHud;
            if(hud==null)return;
            if(hud instanceof TextView){hud.setVisibility(View.GONE);return;} // plain T24 look: no fade
            hud.animate().alpha(0f).setDuration(250).withEndAction(new Runnable(){public void run(){hud.setVisibility(View.GONE);}}).start();
        }
    };
    /**
     * T80 tried to see Home without the accessibility service through ACTION_CLOSE_SYSTEM_DIALOGS reason=homekey. That
     * cannot fire while AA is showing: Honda's getHomeKeyActionForWindowType swallows Home for TYPE_SYSTEM_ERROR, with
     * no broadcast (car logs: reason=null only). Only the accessibility key filter sees it, so persistent mode
     * must keep that service on after a power-off. Kept for logging; every reason is logged.
     */
    private boolean homeReceiverRegistered;
    private final BroadcastReceiver homeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String reason = intent == null ? null : intent.getStringExtra("reason");
            boolean a11y = PermissionClickService.keysObserved;
            Log.i(TAG, "CLOSE_SYSTEM_DIALOGS reason=" + reason + " a11yKeys=" + a11y);
            if ("homekey".equals(reason) && !a11y) onObservedHome();
        }
    };
    /** T80: side panel read from our own window when the accessibility service is off. */
    private final HomeToggle.SidePanel windowSidePanel = new HomeToggle.SidePanel();
    private boolean windowSidePanelConsumedDown;
    private final Runnable windowSidePanelHoldFire = new Runnable() {
        @Override public void run() {
            if (windowSidePanel.fireHold()) {
                Log.i(TAG, "SIDE_PANEL_HOLD_TIMER_FIRED via window");
                onObservedSidePanelLong(AaOverlayService.this);
            }
        }
    };
    /** Called by AaSessionService when an audio prompt/notification/guidance focus transition occurs. */
    static void noteAudioPromptTransition() {
        final AaOverlayService s = instance;
        if (s != null) s.volumeFeedback.notePromptTransition(SystemClock.uptimeMillis());
    }

    private final BroadcastReceiver volumeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context,Intent intent) {
            if(intent==null || !VolumeFeedback.ACTION.equals(intent.getAction()) || destroyed || container==null)return;
            try {
                if(!intent.hasExtra(VolumeFeedback.EXTRA))return;
                int received=intent.getIntExtra(VolumeFeedback.EXTRA,-1);
                boolean shouldShow=volumeFeedback.update(received, SystemClock.uptimeMillis());
                Log.i(TAG,"VOLUME_FEEDBACK_RECEIVED level="+received+" show="+shouldShow);
                if(shouldShow)showVolumeFeedback();
            }catch(RuntimeException error){
                Log.w(TAG,"VOLUME_FEEDBACK_REJECTED type="+error.getClass().getSimpleName());
            }
        }
    };
    private final InputEvents.MediaButtons mediaButtons = new InputEvents.MediaButtons();
    // T22: Home minimizes; the window and its video surface stay alive while hidden.
    private final HomeToggle homeToggle = new HomeToggle();
    private final HomeToggle.BackHold backHold = new HomeToggle.BackHold();
    private WindowManager.LayoutParams overlayParams;
    private TextView restoreButton;
    /**
     * T394 warm-up mask: show the Hackura logo over the video while a wireless session settles, so the
     * first few seconds of Wi-Fi-association stutter are not seen. The session shows it at start and hides
     * it once video is flowing (or after a hard cap). No-op if there is no live overlay or in test mode.
     */
    static void showWarmupMask() {
        final AaOverlayService s = instance;
        if (s == null || s.handler == null) return;
        s.handler.post(new Runnable() { public void run() { s.addWarmupMask(); } });
    }
    static void hideWarmupMask() {
        final AaOverlayService s = instance;
        if (s == null || s.handler == null) return;
        s.handler.post(new Runnable() { public void run() { s.removeWarmupMask(); } });
    }
    private void addWarmupMask() {
        if (container == null || testMode || destroyed || warmupMask != null) return;
        FrameLayout mask = new FrameLayout(this);
        mask.setBackgroundColor(Color.BLACK);
        mask.setClickable(true); // swallow touches while the logo is up
        int id = getResources().getIdentifier("ic_hackura", "drawable", getPackageName());
        if (id != 0) {
            ImageView logo = new ImageView(this);
            try { logo.setImageDrawable(getResources().getDrawable(id)); } catch (RuntimeException ignored) { }
            logo.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int size = Math.round(OVERLAY_H * 0.5f); // ~half the overlay height, centred
            mask.addView(logo, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        }
        container.addView(mask, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mask.bringToFront();
        if (welcomeActive()) welcome.bringToFront();
        if (volumeHud != null) volumeHud.bringToFront();
        warmupMask = mask;
        syncTextureViewAlpha();
        Log.i(TAG, "WARMUP_MASK shown");
    }
    private void removeWarmupMask() {
        final View mask = warmupMask;
        if (mask == null) return;
        warmupMask = null;
        syncTextureViewAlpha();
        if (!welcomeActive()) {
            if (isLauncherVisible() && launcherView != null) {
                launcherView.playEntranceAnimation();
            }
            playWelcome();
        }
        try {
            mask.animate().alpha(0f).setDuration(300).withEndAction(new Runnable() {
                public void run() { if (container != null) container.removeView(mask); }
            }).start();
        } catch (RuntimeException e) { if (container != null) container.removeView(mask); }
        Log.i(TAG, "WARMUP_MASK hidden");
    }

    /** Tile / launcher icon: same as the side-panel button (restores only when minimized). */
    static void onRestoreRequest(final String how) {
        final AaOverlayService s = instance;
        if (s == null) { Log.i(TAG, "RESTORE_REQUEST via=" + how + " ignored: no AA session"); return; }
        s.handler.post(new Runnable() { public void run() {
            if (s.container == null || s.testMode) return;
            int decision = s.homeToggle.onSidePanel();
            Log.i(TAG, "RESTORE_REQUEST via=" + how + " decision=" + decision);
            if (decision == HomeToggle.RESTORE) s.restoreOverlay(how);
        }});
    }

    /**
     * A short side-panel (Guide) press, seen by PermissionClickService or our own window. By default it only logs
     * and the side panel stays Honda's (operator decision, T70). Test switches: T104 returns to a minimized AA
     * (the Hackura tile is refused while driving), T103 opens the phone assistant over a visible AA.
     * A long hold still opens Settings (openSettings).
     */
    /**
     * True while Hackura's overlay is visibly on screen (not minimized, not testMode) so
     * PermissionClickService consumes solitary KEYCODE_GUIDE presses instead of letting Honda
     * open Acura's stock 30% OEM side-panel split screen.
     */
    static boolean shouldConsumeSidePanelKey() {
        AaOverlayService s = instance;
        return s != null && s.container != null && !s.testMode && !s.destroyed
            && !s.homeToggle.minimized() && !s.oemYield.isYielded();
    }

    static long sidePanelLongMs() {
        AaOverlayService s = instance;
        if (s == null || s.container == null || s.testMode) return HomeToggle.SidePanel.LONG_MS;
        int mode = s.launcherView != null ? s.launcherView.sidePanelButtonMode() : QuickSwitcherLogic.MODE_HYBRID;
        return QuickSwitcherLogic.sidePanelLongMs(mode, true, s.homeToggle.minimized());
    }

    static void onObservedSidePanel() {
        final AaOverlayService s = instance;
        if (s == null || s.container == null || s.testMode) return;
        boolean minimized = s.homeToggle.minimized();
        if (minimized && AaSessionService.flags().sideReturn) { onRestoreRequest("side-panel"); return; }
        if (!minimized && AaSessionService.flags().sideAssistant) { Log.i(TAG, "SIDE_PANEL_ASSISTANT sent=" + AaSessionService.sendAssistantLongPress()); return; }
        if (!minimized) {
            s.handler.post(new Runnable() {
                @Override public void run() { s.handleSidePanelPress(false, s); }
            });
            return;
        }
        Log.i(TAG, "SIDE_PANEL_KEY ignored minimized=" + minimized);
    }

    static void onObservedSidePanelLong(final Context from) {
        final AaOverlayService s = instance;
        if (s == null || s.container == null || s.testMode) {
            openSettings(from);
            return;
        }
        s.handler.post(new Runnable() {
            @Override public void run() { s.handleSidePanelPress(true, from); }
        });
    }

    private void handleSidePanelPress(boolean isLong, Context from) {
        if (container == null || testMode || destroyed) return;
        int mode = launcherView != null ? launcherView.sidePanelButtonMode() : QuickSwitcherLogic.MODE_HYBRID;
        int act = QuickSwitcherLogic.resolveSidePanel(mode, isLong, isQuickSwitcherOpen(), homeToggle.minimized());
        Log.i(TAG, "SIDE_PANEL_ACT mode=" + mode + " long=" + isLong + " open=" + isQuickSwitcherOpen() + " act=" + act);
        if (act == QuickSwitcherLogic.ACT_OPEN_SETTINGS) {
            openSettings(from != null ? from : this);
        } else if (act == QuickSwitcherLogic.ACT_OPEN_SWITCHER) {
            openQuickSwitcher();
        } else if (act == QuickSwitcherLogic.ACT_ADVANCE_SWITCHER) {
            if (quickSwitcherOverlay != null) quickSwitcherOverlay.advanceSelection();
            armQuickSwitcherTimeout();
        } else if (act == QuickSwitcherLogic.ACT_DIRECT_CYCLE) {
            toggleLauncherFromSidePanel();
        }
    }

    /**
     * Side-panel long press: AA Settings opens only after AA is confirmed minimized (or no AA session runs).
     * If AA cannot be minimized, nothing opens; if the screen cannot open, AA is restored.
     */
    static void openSettings(final Context from) {
        if (!AppSettings.feature(from, AppSettings.BTN_SIDE_HOLD)) { Log.i(TAG, "SIDE_PANEL_LONG ignored: switched off in Buttons"); return; }
        final AaOverlayService s = instance;
        if (s == null) { startSettings(from); return; }
        s.handler.post(new Runnable() { public void run() {
            boolean minimizedHere = false;
            if (s.container != null && !s.testMode && !s.homeToggle.minimized()) {
                s.homeToggle.minimizedByBack();
                s.minimizeOverlay();
                if (!s.homeToggle.minimized()) { Log.w(TAG, "SETTINGS_NOT_OPENED: AA could not be minimized"); return; }
                minimizedHere = true;
            }
            s.settingsAsked = SystemClock.uptimeMillis();
            if (!startSettings(s) && minimizedHere) {
                s.homeToggle.onSidePanel();
                s.restoreOverlay("settings-failed");
            } else if (minimizedHere) {
                // T100: while the car moves Android drops the start silently, with no exception. Don't leave AA hidden.
                s.handler.postDelayed(s.settingsWatch, SETTINGS_WAIT_MS);
            }
        }});
    }

    private static boolean startSettings(Context from) {
        try {
            from.startActivity(new Intent(from, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Log.i(TAG, "SIDE_PANEL_LONG opened AA Settings");
            return true;
        } catch (RuntimeException e) { Log.w(TAG, "SETTINGS_OPEN_FAILED " + e.getClass().getSimpleName()); return false; }
    }

    private static final long SETTINGS_WAIT_MS = 8000; // T210: was 3000; Honda sometimes holds the start ~3+ s while parked
    private long settingsAsked;
    private final Runnable settingsWatch = new Runnable() { public void run() {
        if (SettingsActivity.resumedNow || SettingsActivity.lastResumeMs >= settingsAsked || container == null || !homeToggle.minimized()) return;
        Log.i(TAG, "SETTINGS_REFUSED restoring AA (car moving?)");
        homeToggle.onSidePanel();
        restoreOverlay("settings-refused");
    }};

    /** T110: map colours Auto -> Day -> Night from a console hold, with a popup over AA (an overlay: fine while driving). */
    private TextView nightPopup;
    private long nightKeyDown = -1;
    private int nightKeyCode = -1, nightKeyDevice = -1;
    private final Runnable hideNightPopup = new Runnable() { public void run() {
        if (nightPopup != null && container != null) { container.removeView(nightPopup); nightPopup = null; }
    }};
    private void cycleNight() {
        int next = AppSettings.nextNight(AppSettings.nightOverride(this));
        AppSettings.setNightOverride(this, next);
        AaSessionService.nightOverrideChanged();
        Log.i(TAG, "NIGHT_HOLD override=" + AppSettings.NIGHT_NAMES[next]);
        if (container == null) return;
        handler.removeCallbacks(hideNightPopup);
        hideNightPopup.run();
        TextView t = new TextView(this);
        CarLauncherView.ThemeSpec ts = activeTheme();
        t.setText(AppSettings.NIGHT_LABEL + ": " + AppSettings.NIGHT_NAMES[next]);
        t.setTextSize(32f);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        t.setTextColor(Color.WHITE);
        t.setPadding(44, 24, 44, 24);
        t.setBackground(themedPill(0xF20A0F18, 28f, ts.accent, 0xCC, 2));
        t.setFocusable(false); t.setClickable(false);
        container.addView(t, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        nightPopup = t;
        handler.postDelayed(hideNightPopup, 2000);
    }

    /** Honda's launcher holds the motion permission, so this also works while driving. */
    private void goHondaHome(String why) {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Log.i(TAG, "HONDA_HOME via=" + why);
        } catch (RuntimeException e) { Log.w(TAG, "HONDA_HOME_FAILED via=" + why + " " + e.getClass().getSimpleName()); }
    }

    /** T150: AA's video stopped while it was showing: show Honda Home instead of a frozen picture. */
    static void onStuckScreen() {
        final AaOverlayService s = instance;
        if (s == null) return;
        s.handler.post(new Runnable() { public void run() {
            if (s.container == null || s.testMode || s.mirrorLayer != null || s.isLauncherVisible()) return;
            int decision = s.homeToggle.onHome(SystemClock.uptimeMillis());
            Log.i(TAG, "STUCK_SCREEN decision=" + decision);
            if (decision != HomeToggle.MINIMIZE) return;
            s.minimizeOverlay();
            s.goHondaHome("stuck-screen");
        }});
    }

    /** T100: AA's exit-to-car icon: same as Home, AA keeps running behind Honda's screens. */
    static void onObservedExit() {
        final AaOverlayService s = instance;
        if (s == null) return;
        s.handler.post(new Runnable() { public void run() {
            if (s.container == null || s.testMode) return;
            int decision = s.homeToggle.onHome(SystemClock.uptimeMillis());
            Log.i(TAG, "EXIT_ICON decision=" + decision);
            if (decision != HomeToggle.MINIMIZE) return;
            s.minimizeOverlay();
            s.goHondaHome("exit-icon");
        }});
    }

    /** Called by PermissionClickService (same process) when it observes a Home key release. */
    static void onObservedHome() {
        final AaOverlayService s = instance;
        if (s == null) return;
        if (!AppSettings.feature(s, AppSettings.BTN_HOME)) { Log.i(TAG, "HOME_KEY ignored: switched off in Buttons"); return; }
        s.handler.post(new Runnable() { public void run() {
            if (s.container == null || s.testMode) return;
            s.handler.removeCallbacks(s.settingsWatch); // Home means Home: never bring AA back after it
            if (s.launcherView != null) s.launcherView.closeMenuImmediate();
            if (s.oemYield.onUserHome()) {
                // User pressed Home while inside native OEM IDS Individual Settings: stay minimized cleanly
                s.homeToggle.minimizedByBack();
                s.goHondaHome("home-from-oem-ids");
                return;
            }
            int decision = s.homeToggle.onHome(SystemClock.uptimeMillis());
            Log.i(TAG, "HOME_KEY decision=" + decision + " minimized=" + s.homeToggle.minimized());
            if (decision == HomeToggle.MINIMIZE) s.minimizeOverlay();
            // T110: our window, even minimized and invisible, makes Honda ignore Home in every menu
            // (WindowState.isHomeKeyEventReceivableWindowVisibleLw). So Home always opens Honda Home from here.
            if (s.homeToggle.minimized()) s.goHondaHome("home");

        }});
    }

    /**
     * Temporarily yields Hackura's overlay for native Acura OEM IDS Individual Settings
     * (com.honda.ids.PersonalIDSActivity) WITHOUT terminating Android Auto, media playback,
     * Standby, or Split Screen state.
     */
    static void onOemSettingsYield(final String pkg) {
        final AaOverlayService s = instance;
        if (s == null || s.handler == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() { s.yieldForOemSettings(pkg); }
        });
    }

    /** Automatically restores the exact previous Hackura session once OEM IDS Individual Settings closes. */
    static void onOemSettingsClosed(final String nextPkg, final String nextCls) {
        final AaOverlayService s = instance;
        if (s == null || s.handler == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.seatPopups == 0 && s.oemYield.shouldRestoreOnWindow(nextPkg, nextCls, false)) {
                    s.restoreFromOemSettings("window:" + nextPkg);
                }
            }
        });
    }

    /** Called by PermissionClickService's lightweight yield watcher once com.honda.ids is no longer present. */
    static void onOemSettingsAbsent(final boolean idsPresent, final boolean oemPriorityPresent) {
        final AaOverlayService s = instance;
        if (s == null || s.handler == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.seatPopups == 0 && s.oemYield.shouldRestoreWhenAbsent(idsPresent, oemPriorityPresent)) {
                    s.restoreFromOemSettings("ids-closed");
                }
            }
        });
    }

    /** Temporarily quiets non-essential launcher UI invalidations during OEM Dynamic Mode video animations. */
    static void onOemTransientOverlayActive(final long durationMs) {
        final AaOverlayService s = instance;
        if (s == null || s.handler == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.destroyed || s.launcherView == null) return;
                s.launcherView.setTransientQuiet(true);
                s.handler.removeCallbacks(s.clearTransientQuiet);
                s.handler.postDelayed(s.clearTransientQuiet, Math.max(1000L, Math.min(6000L, durationMs)));
            }
        });
    }

    /** Acura closes its seat popup by itself 5 s after the last move; this only covers a lost notice. */
    private static final long SEAT_POPUP_MAX_MS = 60000L;
    private int seatPopups;
    private final Runnable seatPopupLost = new Runnable() { @Override public void run() { onSeatPopup(seatPopups, false); } };
    private final BroadcastReceiver seatReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            int seat = CockpitLogic.seatPopup(intent.getStringExtra("PACKAGE_APP"));
            if (seat != 0) onSeatPopup(seat, "NOTIFICATION_ACTIVE".equals(intent.getStringExtra("LCD_STATUS")));
        }
    };

    /** Steps aside while the car shows its seat adjustment, and comes back once every seat popup has closed. */
    private void onSeatPopup(int seat, boolean open) {
        int before = seatPopups;
        seatPopups = open ? before | seat : before & ~seat;
        handler.removeCallbacks(seatPopupLost);
        if (seatPopups != 0) handler.postDelayed(seatPopupLost, SEAT_POPUP_MAX_MS);
        if (open) yieldForOemSettings("seat-popup");
        else if (before != 0 && seatPopups == 0 && !PermissionClickService.watchingOemWindow()
                && oemYield.shouldRestoreWhenAbsent(false, false)) restoreFromOemSettings("seat-closed");
    }

    private void yieldForOemSettings(String pkg) {
        if (destroyed || container == null || overlayParams == null || testMode) return;
        if (!oemYield.beginYield(pkg, true, homeToggle.minimized(), SystemClock.elapsedRealtime())) return;
        endWelcome("oem-ids-settings");
        dismissQuickSwitcher();
        handler.removeCallbacks(windowSidePanelHoldFire);
        windowSidePanel.reset();
        windowSidePanelConsumedDown = false;
        sendSelectTransition(selectPress.action(MotionEvent.ACTION_CANCEL), SystemClock.uptimeMillis());
        releaseAbsoluteTouch("oem-ids-yield");
        mirrorTouch.reset();
        mediaButtons.reset();
        nightKeyDown = -1;
        backHold.reset();
        overlayParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        overlayParams.alpha = 0f;
        try {
            wm.updateViewLayout(container, overlayParams);
            if (textureView != null && surfaceReady) textureView.setAlpha(0f);
            Log.i(TAG, "OVERLAY_YIELDED_OEM_IDS pkg=" + pkg);
        } catch (RuntimeException e) {
            Log.w(TAG, "OVERLAY_YIELD_OEM_IDS_FAILED " + e.getClass().getSimpleName());
            oemYield.reset();
            overlayParams.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            overlayParams.alpha = 1f;
        }
    }

    private void restoreFromOemSettings(String via) {
        if (destroyed || container == null || overlayParams == null || testMode || homeToggle.minimized()) return;
        overlayParams.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        overlayParams.alpha = 1f;
        try {
            wm.updateViewLayout(container, overlayParams);
            container.requestFocus();
            syncTextureViewAlpha();
            if (volumeHud != null) volumeHud.bringToFront();
            Log.i(TAG, "OVERLAY_RESTORED_OEM_IDS via=" + via);
        } catch (RuntimeException e) {
            Log.w(TAG, "OVERLAY_RESTORE_OEM_IDS_FAILED " + e.getClass().getSimpleName());
        }
    }

    /**
     * Eliminates occluded 1920x720 GL_TEXTURE_EXTERNAL_OES GPU overdraw on TI Jacinto 6 / PowerVR SGX544
     * while fullscreen Precision Launcher / Cockpit Menu / Tour covers Android Auto, keeping SurfaceTexture
     * and MediaCodec 100% attached and alive with zero AA disconnect.
     */
    private void syncTextureViewAlpha() {
        boolean launcherShown = !oemYield.isYielded() && !homeToggle.minimized() && isLauncherVisible();
        if (launcherView != null) {
            if (!launcherShown) launcherView.wakeScreen();
            launcherView.setClockPaused(!launcherShown);
        }
        if (textureView == null || testMode) return;
        if (!surfaceReady) {
            // Keep alpha=1f until initial SurfaceTexture is created and delivered to AaSessionService
            if (textureView.getAlpha() != 1f) textureView.setAlpha(1f);
            return;
        }
        boolean occludedByLauncher = launcherShown && !splitMode && mirrorLayer == null;
        float want = (oemYield.isYielded() || occludedByLauncher) ? 0f : 1f;
        if (textureView.getAlpha() != want) textureView.setAlpha(want);
    }
    private float lastTouchAaX = -1, lastTouchAaY = -1;
    private TouchListener touchListener;
    private SurfaceReadyListener surfaceReadyListener;

    public static AaOverlayService getInstance() { return instance; }

    public interface TouchListener {
        void onAaKey(int code, boolean down, long timestampMs);
        void onAaTouch(int action, float rawX, float rawY,
                       float aaX, float aaY, long timestampMs);
        void onAaTouchscreen(int action, int frameX, int frameY, long timestampMs);
    }

    /** T33 build switch: absolute touchpad (finger position = screen position, press = tap). */
    static boolean absoluteMode() { return AaSessionService.flags().absoluteTouch; }
    private static int touchFrameY(float activeY, int activeH) {
        return AbsoluteTouch.frameY(activeY, activeH, AbsoluteTouch.FRAME_H, false); // top-aligned rows (T60 car PASS)
    }

    /** T71: side-panel strip scroll, absolute touchpad only. Drags go to the phone as touchscreen events. */
    static boolean sideScrollMode() { return absoluteMode() && AaSessionService.flags().sideScroll; }
    private final ScrollStrip scrollStrip = new ScrollStrip(new ScrollStrip.Sink() {
        public void touch(int action, float x, float y) {
            if (touchListener == null) return;
            int activeW = videoGeometry != null ? videoGeometry.activeWidth : VIDEO_W;
            int activeH = videoGeometry != null ? videoGeometry.activeHeight : VIDEO_H;
            if (action != 2) Log.i(TAG, "SIDE_SCROLL action=" + action + " x=" + Math.round(x) + " y=" + Math.round(y));
            touchListener.onAaTouchscreen(action, AbsoluteTouch.frameX(x, activeW, AbsoluteTouch.FRAME_W),
                touchFrameY(y, activeH), SystemClock.uptimeMillis());
        }
    });

    /**
     * T160 (T71 behaviour): routes one pad position (raw) to the scroll strip when it is in the side-panel strip.
     * Returns true when the strip consumed it (no cursor move, no tap). leaving=true: finger lifted.
     */
    private boolean sideScroll(float rawX, float rawY, boolean leaving) {
        if (!sideScrollMode()) return false;
        if (leaving) { scrollStrip.leave(); return false; }
        if (absoluteTouch.isPressed() || !ScrollStrip.isStrip(rawX)) {
            if (scrollStrip.active()) scrollStrip.leave();
            return false;
        }
        int activeW = videoGeometry != null ? videoGeometry.activeWidth : VIDEO_W;
        int activeH = videoGeometry != null ? videoGeometry.activeHeight : VIDEO_H;
        scrollStrip.geometry(activeW, activeH);
        if (!scrollStrip.active()) {
            if (absoluteTouch.hasPosition()) scrollStrip.anchor(absoluteTouch.x(), absoluteTouch.y());
            Log.i(TAG, "SIDE_SCROLL enter column=" + Math.round(scrollStrip.ax()));
        }
        scrollStrip.point(rawY);
        return true;
    }

    /** AA is minimized behind Honda's screens. */
    static boolean phoneVideoNow() { AaOverlayService s = instance; MirrorReceiver m = s == null ? null : s.mirrorReceiver; return m != null && m.isStreaming(); }
    static boolean splitNow() { AaOverlayService s = instance; return s != null && s.splitMode && phoneVideoNow(); }
    static boolean minimizedNow() { AaOverlayService s = instance; return s != null && s.homeToggle.minimized(); }

    /** An AA overlay exists (session running, visible or minimized). */
    static boolean hasSession() { AaOverlayService s = instance; return s != null && s.container != null && !s.testMode; }
    /** True when only the standalone Precision Launcher is open (no live AA video session yet). */
    static boolean isStandaloneOnly() { AaOverlayService s = instance; return s != null && s.standaloneLauncher; }
    private final AbsoluteTouch absoluteTouch = new AbsoluteTouch();
    private final AbsoluteTouch mirrorTouch = new AbsoluteTouch();
    private long lastMirrorHoverMs = Long.MIN_VALUE;
    private View touchCursor;

    /** Active launcher theme spec (per driver / IDS drive mode), defaulting to Racing Red. */
    private CarLauncherView.ThemeSpec activeTheme() {
        return launcherView != null ? launcherView.activeTheme() : CarLauncherView.themeForId("acura_precision");
    }

    /** Pressed cursor: the accent of the active launcher theme, racing red when no launcher is loaded. */
    private int pressedCursorColor(int alpha) {
        return withAlpha(activeTheme().accent, alpha);
    }

    private static int withAlpha(int color, int alpha) {
        return ((alpha & 0xFF) << 24) | (color & 0x00FFFFFF);
    }

    private static int blendWithWhite(int color, float ratio) {
        int r = Math.min(255, Math.round(Color.red(color) + (255 - Color.red(color)) * ratio));
        int g = Math.min(255, Math.round(Color.green(color) + (255 - Color.green(color)) * ratio));
        int b = Math.min(255, Math.round(Color.blue(color) + (255 - Color.blue(color)) * ratio));
        return Color.rgb(r, g, b);
    }

    private static android.graphics.drawable.GradientDrawable themedPill(int fill, float radius, int accent, int strokeAlpha, int strokeW) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeW > 0) d.setStroke(strokeW, withAlpha(accent, strokeAlpha));
        return d;
    }
    private static final long CURSOR_HIDE_MS = 5000;
    private final Runnable hideCursor = new Runnable() { public void run() { if (touchCursor != null) touchCursor.setVisibility(View.INVISIBLE); } };

    public interface SurfaceReadyListener {
        void onSurfaceReady(Surface surface, int width, int height);
        void onSurfaceLost();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        handler = new Handler();
        instance = this;
        CarStart.watch(this);
        Log.i(TAG, "AaOverlayService created");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        Log.i(TAG, "onStartCommand action=" + action);

        if("aa.overlay.BZONE_ARM_ONCE".equals(action)){
            if(container!=null){Log.w(TAG,"BZONE_ARM_REJECTED activeOverlay");return START_NOT_STICKY;}
            bZoneNextSession=true;
            Log.i(TAG,"BZONE_ARMED_ONCE source=257 scans=36,37 releasePairs=true");
            return START_NOT_STICKY;
        }

        if("aa.overlay.CAPTURE_ARM_ONCE".equals(action)){
            if(container!=null){Log.w(TAG,"FOCUS_CAPTURE_ARM_REJECTED activeOverlay");return START_NOT_STICKY;}
            captureNextSession=true;
            Log.i(TAG,"FOCUS_CAPTURE_ARMED_ONCE max=12 noUpload=true");
            return START_NOT_STICKY;
        }

        if ("aa.overlay.STOP".equals(action)) {
            standaloneLauncher = false;
            videoEpoch = -1;
            removeOverlay();
            stopSelf();
            return START_NOT_STICKY;
        }

        if ("aa.overlay.START".equals(action)) {
            standaloneLauncher = false;
            videoEpoch = -1;
            testMode = true;
            removeOverlay();
            createOverlay();
            return START_NOT_STICKY;
        }

        if (ACTION_IGNITION_WELCOME.equals(action)) {
            if (oemPriorityActive) {
                Log.i(TAG, "IGNITION_WELCOME skipped: OEM priority display active");
                return START_NOT_STICKY;
            }
            if (container != null && !testMode && !destroyed) {
                if (!homeToggle.minimized()) playWelcome();
                return START_NOT_STICKY;
            }
            testMode = false;
            standaloneLauncher = true;
            videoEpoch = -1;
            removeOverlay();
            createOverlay();
            return START_NOT_STICKY;
        }

        if (ACTION_LAUNCHER.equals(action)) {
            if (container != null && !testMode) {
                if (homeToggle.minimized()) onRestoreRequest("launcher");
                else showLauncherLayer();
                return START_NOT_STICKY;
            }
            testMode = false;
            standaloneLauncher = true;
            videoEpoch = -1;
            removeOverlay();
            createOverlay();
            return START_NOT_STICKY;
        }

        if ("aa.overlay.VIDEO".equals(action)) {
            int reqEpoch = intent != null ? intent.getIntExtra("epoch", 0) : 0;
            if (CockpitLogic.shouldUpgradeOverlayInPlace(container != null, testMode, destroyed)) {
                // Upgrade live overlay in-place so Android Auto connecting NEVER tears down or interrupts WelcomeLayer
                standaloneLauncher = false;
                if (captureNextSession) {
                    captureNextSession = false;
                    try { focusCapture = new FocusCapture(this, handler); }
                    catch (RuntimeException error) { Log.w(TAG, "FOCUS_CAPTURE_UNAVAILABLE type=" + error.getClass().getSimpleName()); }
                }
                videoEpoch = reqEpoch;
                boolean playingWelcome = welcomeActive();
                if (!playingWelcome && launcherLayer != null && launcherView != null
                        && !launcherView.shouldStartInLauncher() && mirrorLayer == null && !launcherView.isMenuOpen()) {
                    launcherLayer.setVisibility(View.GONE);
                }
                syncTextureViewAlpha();
                if (playingWelcome) {
                    welcome.bringToFront();
                    if (volumeHud != null) volumeHud.bringToFront();
                } else {
                    playWelcome();
                }
                Log.i(TAG, "OVERLAY_UPGRADED_IN_PLACE epoch=" + reqEpoch + " welcomeActive=" + playingWelcome);
                return START_NOT_STICKY;
            }
            standaloneLauncher = false;
            testMode = false;
            videoEpoch = -1;
            removeOverlay();
            if(captureNextSession){
                captureNextSession=false;
                try{focusCapture=new FocusCapture(this,handler);}
                catch(RuntimeException error){Log.w(TAG,"FOCUS_CAPTURE_UNAVAILABLE type="+error.getClass().getSimpleName());}
            }
            createOverlay();
            videoEpoch = reqEpoch;
            return START_NOT_STICKY;
        }

        return START_NOT_STICKY;
    }

    private void createOverlay() {
        boolean steadyOn = AppSettings.feature(this, AppSettings.STEADY_CURSOR);
        absoluteTouch.steady(steadyOn);
        mirrorTouch.steady(steadyOn);
        Log.i(TAG, "Creating AA overlay " + OVERLAY_W + "x" + OVERLAY_H
            + " video=" + VIDEO_W + "x" + VIDEO_H + " testMode=" + testMode);

        final boolean bZoneEnabled = !testMode && bZoneNextSession;
        if(!testMode)bZoneNextSession=false;
        final InputEvents.BZoneSwipe bZoneSwipe = new InputEvents.BZoneSwipe();
        container = new FrameLayout(this) {
            private boolean bZoneDeviceLogged;
            @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
                if (!testMode && (welcomeActive() || isQuickSwitcherOpen() || mirrorLayer != null || isLauncherVisible())) return true;
                return super.onInterceptTouchEvent(ev);
            }
            @Override public boolean dispatchKeyEvent(final KeyEvent event) {
                if (event.getAction()==KeyEvent.ACTION_DOWN && endWelcome("key") && event.getKeyCode()==KeyEvent.KEYCODE_BACK) welcomeBack = true;
                if (welcomeBack && event.getKeyCode()==KeyEvent.KEYCODE_BACK) { // Back only ends the animation, the launcher stays
                    if (event.getAction()==KeyEvent.ACTION_UP) welcomeBack = false;
                    return true;
                }
                if (!testMode && event.getAction()==KeyEvent.ACTION_DOWN) Log.i(TAG,"INPUT_RAW_KEY code="+event.getKeyCode()+" scan="+event.getScanCode()+" flags="+event.getFlags()+" repeat="+event.getRepeatCount()+" source="+event.getSource()+" device="+event.getDeviceId());
                if (!testMode && !PermissionClickService.keysObserved) {
                    int kcSp = event.getKeyCode();
                    int actSp = event.getAction();
                    if (kcSp != HomeToggle.SidePanel.GUIDE) {
                        if (actSp == KeyEvent.ACTION_DOWN) handler.removeCallbacks(windowSidePanelHoldFire);
                        windowSidePanel.onKey(kcSp, actSp, event.getRepeatCount(), event.isCanceled(),
                            event.getEventTime() - event.getDownTime(), sidePanelLongMs());
                    } else {
                        long spLongMs = sidePanelLongMs();
                        int panel = windowSidePanel.onKey(kcSp, actSp, event.getRepeatCount(),
                            event.isCanceled(), event.getEventTime() - event.getDownTime(), spLongMs);
                        if (actSp == KeyEvent.ACTION_DOWN) {
                            if (event.getRepeatCount() == 0) {
                                handler.removeCallbacks(windowSidePanelHoldFire);
                                boolean exclusive = windowSidePanel.isExclusiveGuideDown();
                                windowSidePanelConsumedDown = exclusive && !homeToggle.minimized();
                                if (exclusive) handler.postDelayed(windowSidePanelHoldFire, spLongMs);
                                if (windowSidePanelConsumedDown) return true;
                            } else {
                                if (panel == HomeToggle.SidePanel.LONG) {
                                    handler.removeCallbacks(windowSidePanelHoldFire);
                                    Log.i(TAG, "SIDE_PANEL_LONG via window");
                                    onObservedSidePanelLong(AaOverlayService.this);
                                }
                                if (windowSidePanelConsumedDown) return true;
                            }
                        } else if (actSp == KeyEvent.ACTION_UP) {
                            handler.removeCallbacks(windowSidePanelHoldFire);
                            boolean consumeUp = windowSidePanelConsumedDown;
                            windowSidePanelConsumedDown = false;
                            if (panel == HomeToggle.SidePanel.SHORT) onObservedSidePanel();
                            else if (panel == HomeToggle.SidePanel.LONG) { Log.i(TAG, "SIDE_PANEL_LONG via window"); onObservedSidePanelLong(AaOverlayService.this); }
                            if (consumeUp) return true;
                        }
                    }
                }
                if (!testMode && isQuickSwitcherOpen()) {
                    int kc = event.getKeyCode();
                    if (kc == KeyEvent.KEYCODE_BACK) {
                        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dismissQuickSwitcher();
                        return true;
                    }
                    if (kc == KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER || kc == 66) {
                        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && quickSwitcherOverlay != null) {
                            quickSwitcherOverlay.confirmSelected();
                        }
                        return true;
                    }
                    if (kc == KeyEvent.KEYCODE_DPAD_RIGHT && event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (quickSwitcherOverlay != null) quickSwitcherOverlay.stepSelection(1);
                        armQuickSwitcherTimeout();
                        return true;
                    }
                    if (kc == KeyEvent.KEYCODE_DPAD_LEFT && event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (quickSwitcherOverlay != null) quickSwitcherOverlay.stepSelection(-1);
                        armQuickSwitcherTimeout();
                        return true;
                    }
                }
                if(!testMode && (event.getKeyCode()==87 || event.getKeyCode()==88 || event.getKeyCode()==138 || event.getKeyCode()==139))
                    Log.i(TAG,"INPUT_MEDIA_RAW code="+event.getKeyCode()+" scan="+event.getScanCode()+" action="+event.getAction()+" repeat="+event.getRepeatCount()+" source="+event.getSource()+" device="+event.getDeviceId()+" canceled="+event.isCanceled()+" heldMs="+(event.getEventTime()-event.getDownTime()));
                if(!testMode && touchListener!=null){
                    int media=mediaButtons.dispatch(
                            event.getKeyCode(),event.getScanCode(),event.getSource(),event.getDeviceId(),
                            event.getAction(),event.getRepeatCount(),event.isCanceled(),
                            event.getAction()==KeyEvent.ACTION_UP?event.getEventTime()-event.getDownTime():0,
                            new InputEvents.KeyConsumer(){
                        public void send(final int mappedCode,boolean down){
                            if(!AppSettings.feature(AaOverlayService.this,AppSettings.BTN_SKIP)){if(down)Log.i(TAG,"INPUT_MEDIA_KEY ignored: skip switched off in Buttons");return;}
                            Log.i(TAG,"INPUT_MEDIA_KEY raw="+event.getKeyCode()+" mapped="+mappedCode+" down="+down);
                            if(down){touchListener.onAaKey(mappedCode,true,event.getEventTime());return;}
                            // Stock sends the release 100 ms after the press.
                            handler.postDelayed(new Runnable(){public void run(){
                                if(touchListener!=null)touchListener.onAaKey(mappedCode,false,android.os.SystemClock.uptimeMillis());
                            }},100);
                        }
                    });
                    if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0){nightKeyDown=event.getDownTime();nightKeyCode=event.getKeyCode();nightKeyDevice=event.getDeviceId();}
                    if(media==0 && event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled() && event.getDownTime()==nightKeyDown
                            && event.getKeyCode()==nightKeyCode && event.getDeviceId()==nightKeyDevice
                            && InputEvents.isNightHold(event.getKeyCode(),event.getScanCode(),event.getEventTime()-event.getDownTime())){
                        nightKeyDown=-1;
                        if(AppSettings.feature(AaOverlayService.this,AppSettings.BTN_NIGHT_HOLD))cycleNight();
                    }
                    if(media==0 && event.getAction()==KeyEvent.ACTION_UP)Log.i(TAG,"INPUT_MEDIA_NOT_SENT raw="+event.getKeyCode()+" heldMs="+(event.getEventTime()-event.getDownTime()));
                    if(media>=0)return true;
                }
                if(!testMode && (event.getKeyCode()==38 || event.getKeyCode()==39)){
                    if(!bZoneDeviceLogged){
                        bZoneDeviceLogged=true;
                        android.view.InputDevice inputDevice=event.getDevice();
                        Log.i(TAG,"INPUT_BZONE_DEVICE "+(inputDevice==null?"unavailable":
                            "name="+inputDevice.getName()+" descriptor="+inputDevice.getDescriptor()+" vendor="+inputDevice.getVendorId()+" product="+inputDevice.getProductId()));
                    }
                    Log.i(TAG,"INPUT_BZONE_RAW code="+event.getKeyCode()+" scan="+event.getScanCode()+" action="+event.getAction()+" repeat="+event.getRepeatCount()+" source="+event.getSource()+" device="+event.getDeviceId()+" enabled="+bZoneEnabled);
                    if(bZoneEnabled && touchListener!=null && bZoneSwipe.dispatch(
                            event.getKeyCode(),event.getScanCode(),event.getSource(),event.getDeviceId(),
                            event.getAction(),event.getRepeatCount(),new InputEvents.KeyConsumer(){
                        public void send(int mappedCode,boolean down){
                            Log.i(TAG,"INPUT_BZONE_KEY raw="+event.getKeyCode()+" mapped="+mappedCode+" down="+down);
                            if(focusCapture!=null)focusCapture.key(event.getKeyCode(),mappedCode,down);
                            touchListener.onAaKey(mappedCode,down,event.getEventTime());
                        }
                    }))return true;
                }
                if (!testMode && mirrorLayer != null && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    int back = mirrorBackHold.onKey(event.getAction(), event.getRepeatCount(), event.isCanceled(),
                        event.getEventTime() - event.getDownTime());
                    if (back == HomeToggle.BackHold.SHORT) {
                        Log.i(TAG, "MIRROR_BACK_SHORT");
                        if (mirrorReceiver != null) mirrorReceiver.sendBack();
                    } else if (back == HomeToggle.BackHold.MINIMIZE) {
                        Log.i(TAG, "MIRROR_EXIT_TO_LAUNCHER_BY_BACK_HOLD");
                        if (mirrorReceiver != null) mirrorReceiver.sendReturnStandby();
                        hideMirrorLayer();
                        showLauncherLayer();
                    }
                    return true;
                }
                if (!testMode && event.getKeyCode() == KeyEvent.KEYCODE_HOME
                        && event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()
                        && !PermissionClickService.keysObserved) {
                    Log.i(TAG, "HOME_KEY_WINDOW_FALLBACK (a11y offline)");
                    onObservedHome();
                    return true;
                }
                if (!testMode && isLauncherVisible() && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    int back = mirrorBackHold.onKey(event.getAction(), event.getRepeatCount(), event.isCanceled(),
                        event.getEventTime() - event.getDownTime());
                    if (back == HomeToggle.BackHold.SHORT) {
                        if (launcherView != null && launcherView.wakeScreen()) return true;
                        if (launcherView != null && launcherView.isMenuOpen()) launcherView.closeMenu();
                        else if (standaloneLauncher) {
                            homeToggle.minimizedByBack();
                            minimizeOverlay();
                            goHondaHome("launcher-back-short");
                        } else hideLauncherLayer();
                    } else if (back == HomeToggle.BackHold.MINIMIZE) {
                        if (launcherView != null) launcherView.closeMenuImmediate();
                        homeToggle.minimizedByBack();
                        minimizeOverlay();
                        goHondaHome("launcher-back-hold");
                    }
                    return true;
                }
                if (!testMode && touchListener != null && event.getKeyCode()==KeyEvent.KEYCODE_BACK) {
                    // Honda consumes Home while this window has focus, so a long Back is the way out.
                    int back=backHold.onKey(event.getAction(),event.getRepeatCount(),event.isCanceled(),event.getEventTime()-event.getDownTime());
                    if(back==HomeToggle.BackHold.SHORT){
                        Log.i(TAG,"INPUT_KEY code=4 mapped=4 shortBackPair");
                        touchListener.onAaKey(4,true,event.getEventTime());
                        touchListener.onAaKey(4,false,event.getEventTime());
                    }else if(back==HomeToggle.BackHold.MINIMIZE && !AppSettings.feature(AaOverlayService.this,AppSettings.BTN_BACK_HOLD)){
                        Log.i(TAG,"BACK_LONG_PRESS sent as Back: hold switched off in Buttons");
                        touchListener.onAaKey(4,true,event.getEventTime());
                        touchListener.onAaKey(4,false,event.getEventTime());
                    }else if(back==HomeToggle.BackHold.MINIMIZE){
                        Log.i(TAG,"BACK_LONG_PRESS minimize");
                        homeToggle.minimizedByBack();
                        minimizeOverlay();
                    }
                    return true;
                }
                if (!testMode && touchListener != null) {
                    boolean consumed=InputEvents.dispatchKey(event.getKeyCode(),event.getAction(),new InputEvents.KeyConsumer(){
                        public void send(int mappedCode,boolean down){
                            Log.i(TAG,"INPUT_KEY code="+event.getKeyCode()+" mapped="+mappedCode+" action="+event.getAction());
                            if(focusCapture!=null)focusCapture.key(event.getKeyCode(),mappedCode,down);
                            touchListener.onAaKey(mappedCode,down,event.getEventTime());
                        }
                    });
                    if(consumed)return true;
                }
                return super.dispatchKeyEvent(event);
            }
            @Override public boolean dispatchHoverEvent(MotionEvent event) {
                if (!testMode && isQuickSwitcherOpen()) {
                    return handleQuickSwitcherHover(event);
                }
                if (!testMode && mirrorLayer != null) {
                    return handleMirrorHover(event);
                }
                if (!testMode && isLauncherVisible()) {
                    return handleLauncherHover(event);
                }
                if (!testMode && aaHover(event)) return true;
                return super.dispatchHoverEvent(event);
            }
        };
        if(!testMode){
            Log.i(TAG,"INPUT_HOVER_DEDUP_V1 hoverForwarded=true directionalKeysUnchanged=true");
            Log.i(TAG,"INPUT_BZONE_RELEASE_V1 enabled="+bZoneEnabled+" primaryKeysUnchanged=true");
        }
        container.setFocusable(!testMode);
        container.setFocusableInTouchMode(!testMode);
        container.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        container.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View view,boolean focused) { Log.i(TAG,"INPUT_FOCUS="+focused); }
        });
        container.setBackgroundColor(Color.BLACK);
        container.setClipChildren(true);

        // TextureView — reserved for MediaCodec, never locked for Canvas
        textureView = new TextureView(this);
        textureView.setOpaque(false);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
                Log.i(TAG, "TextureView surface available: " + width + "x" + height);
                applyVideoTransform();
                videoSurface = new Surface(st);
                surfaceReady = true;
                if (surfaceReadyListener != null) {
                    surfaceReadyListener.onSurfaceReady(videoSurface, width, height);
                }
                syncTextureViewAlpha();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
                Log.i(TAG, "TextureView surface resized: " + width + "x" + height);
                applyVideoTransform();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                Log.i(TAG, "TextureView surface destroyed — keeping SurfaceTexture for decoder drain");
                surfaceReady = false;
                if (surfaceReadyListener != null) {
                    surfaceReadyListener.onSurfaceLost();
                }
                videoSurface = null;
                return false;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) { if(focusCapture!=null)focusCapture.firstTextureUpdate(textureView); }
        });

        container.addView(textureView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT));

        // Diagnostic overlay view — drawn ON TOP of TextureView, doesn't touch its Surface
        if (testMode) {
            diagnosticView = new View(this) {
                @Override
                protected void onDraw(Canvas canvas) {
                    drawTestPatternToCanvas(canvas);
                    if (lastTouchAaX >= 0) {
                        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                        dot.setColor(Color.CYAN);
                        canvas.drawCircle(lastTouchAaX, lastTouchAaY, 15, dot);
                        Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
                        label.setColor(Color.CYAN);
                        label.setTextSize(16);
                        canvas.drawText("(" + (int) lastTouchAaX + "," + (int) lastTouchAaY + ")",
                            lastTouchAaX + 20, lastTouchAaY - 5, label);
                    }
                }
            };
            container.addView(diagnosticView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        }

        container.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int act = event.getActionMasked();
                if (!testMode && welcomeActive()) {
                    if (act == MotionEvent.ACTION_DOWN) {
                        welcomeTouch = true;
                        endWelcome("touch");
                    }
                    return true;
                }
                if (welcomeTouch) {
                    if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) welcomeTouch = false;
                    return true;
                }
                if (!testMode && isQuickSwitcherOpen()) return handleQuickSwitcherTouch(event);
                if (mirrorLayer != null) return handleMirrorTouch(event);
                if (isLauncherVisible()) return handleLauncherTouch(event);
                if(testMode)return handleTouch(event);
                return aaPress(event);
            }
        });

        int windowFlags = (testMode ? WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE : WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            windowFlags,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = 0;
        params.y = 0;

        try {
            wm.addView(container, params);
            if (!testMode) Log.i(TAG,"INPUT_FOCUS_REQUEST="+container.requestFocus());
            overlayParams = params;

            Log.i(TAG, "Overlay added: TYPE_SYSTEM_ERROR " + OVERLAY_W + "x" + OVERLAY_H);
        } catch (Exception e) {
            Log.e(TAG, "Failed to add overlay: " + e);
            return;
        }

        if (!testMode) {
            try {
                registerReceiver(homeReceiver, new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS));
                homeReceiverRegistered = true;
                registerReceiver(seatReceiver, new IntentFilter(NativeOemTelemetryProvider.ACT_LCD_STATUS));
            } catch (RuntimeException e) { Log.w(TAG, "HOME_RECEIVER_UNAVAILABLE " + e.getClass().getSimpleName()); }
            startMirrorReceiver();
            try {
                initLauncherLayer();
            } catch (Throwable t) {
                Log.e(TAG, "LAUNCHER_INIT_FAILED (AA & OTA stay alive)", t);
            }
        }

        if(!testMode && AaSessionService.flags().volumeDisplay)startVolumeFeedback();
        else if(!testMode)Log.i(TAG,"VOLUME_FEEDBACK_DISABLED by settings");

        if (testMode) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    Log.i(TAG, "Test mode auto-dismiss after " + TEST_DISMISS_MS + "ms");
                    removeOverlay();
                    stopSelf();
                }
            }, TEST_DISMISS_MS);
        }
    }

    private final InputEvents.HoverContact hoverContact = new InputEvents.HoverContact();

    /** Finger resting on the pad, for Android Auto. False when there is nothing to send it to. */
    private boolean aaHover(MotionEvent event) {
        if (touchListener == null || InputEvents.hoverAction(event.getActionMasked()) < 0) return false;
        int action = hoverContact.action(event.getActionMasked());
        if (action < 0) {
            Log.i(TAG,"INPUT_HOVER_DUPLICATE_ENTER_DROPPED");
            return true;
        }
        return aaHoverAs(event, action);
    }

    private boolean aaHoverAs(MotionEvent event, int action) {
        MotionEvent mapped = MotionEvent.obtain(event);
        try { mapped.setAction(action); return handleTouch(mapped); }
        finally { mapped.recycle(); }
    }

    private boolean trackpadMode() { return launcherView != null && launcherView.trackpadMode(); }
    private int padResponse() { return launcherView != null ? launcherView.padResponse() : 1; }

    /** TrackpadPointer already provides click-roll protection; disable AbsoluteTouch steady rewind/double-deadzone while in Trackpad mode. */
    private void syncAaSteadyMode() {
        boolean wantSteady = !trackpadMode() && AppSettings.feature(this, AppSettings.STEADY_CURSOR);
        if (absoluteTouch.isSteady() != wantSteady) absoluteTouch.steady(wantSteady);
    }

    /** Syncs Android Auto's absolute cursor & ring from the shared TrackpadPointer (no extra raw move). */
    private void applyTrackpadToAa(long nowMs) {
        syncAaSteadyMode();
        int activeW = videoGeometry != null ? videoGeometry.activeWidth : VIDEO_W;
        int activeH = videoGeometry != null ? videoGeometry.activeHeight : VIDEO_H;
        float ax = Math.max(0f, Math.min(activeW - 1, trackpad.x() * activeW / OVERLAY_W));
        float ay = Math.max(0f, Math.min(activeH - 1, trackpad.y() * activeH / OVERLAY_H));
        absoluteTouch.hover(ax, ay, nowMs);
        moveTouchCursor(trackpad.x(), trackpad.y());
    }

    /** The pad pressed down, for Android Auto. */
    private boolean aaPress(MotionEvent event) {
        int action=event.getActionMasked();
        Log.i(TAG,"INPUT_PAD_PRESS action="+action+" pointers="+event.getPointerCount()+" buttons="+event.getButtonState());
        if(absoluteMode()){
            // T71: a press in the side-panel strip never taps (the strip only scrolls).
            float[] p=toActive(event.getX(),event.getY());
            if(sideScroll(event.getX(),event.getY(),false)){
                if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL)scrollStrip.leave(); // never leave a drag held
                return true;
            }
            long now = SystemClock.uptimeMillis();
            syncAaSteadyMode();
            if (trackpadMode()) {
                trackpad.bounds(OVERLAY_W, OVERLAY_H);
                if (action == MotionEvent.ACTION_DOWN) trackpad.pressDown(event.getX(), event.getY());
                else if (action == MotionEvent.ACTION_MOVE) trackpad.move(event.getX(), event.getY(), padResponse());
                else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) trackpad.pressUp();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) applyTrackpadToAa(now);
            } else if(action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_MOVE){
                absoluteTouch.hover(p[0],p[1],now);
                // T140: the ring stays where the tap will land while pressed, until it becomes a drag.
                if(!absoluteTouch.isSteady() || !absoluteTouch.isPressed() || absoluteTouch.isDragging())
                    moveTouchCursor(event.getX()*OVERLAY_W/TOUCHPAD_X_MAX,event.getY()*OVERLAY_H/TOUCHPAD_Y_MAX);
            }
            int touch = (action == MotionEvent.ACTION_MOVE && trackpadMode() && !trackpad.isDragging())
                ? -1 : absoluteTouch.press(action, now);
            if(touch>=0 && touchListener!=null){
                int activeW=videoGeometry!=null?videoGeometry.activeWidth:VIDEO_W;
                int activeH=videoGeometry!=null?videoGeometry.activeHeight:VIDEO_H;
                touchListener.onAaTouchscreen(touch,
                    AbsoluteTouch.frameX(absoluteTouch.x(),activeW,AbsoluteTouch.FRAME_W),
                    touchFrameY(absoluteTouch.y(),activeH),event.getEventTime());
            }
            return true;
        }
        sendSelectTransition(selectPress.action(action),event.getEventTime());
        return true;
    }

    private void sendSelectTransition(int transition,long eventTime) {
        if(transition<0)return;
        Log.i(TAG,"INPUT_PAD_SELECT down="+(transition==1));
        if(touchListener!=null)touchListener.onAaKey(23,transition==1,eventTime);
    }

    private boolean handleTouch(MotionEvent event) {
        float rawX = event.getX();
        float rawY = event.getY();

        float aaX = rawX * (VIDEO_W / TOUCHPAD_X_MAX);
        float aaY = rawY * (VIDEO_H / TOUCHPAD_Y_MAX);
        if (projection != null) {
            aaX = projection.viewToActiveX(rawX * projection.viewWidth / TOUCHPAD_X_MAX);
            aaY = projection.viewToActiveY(rawY * projection.viewHeight / TOUCHPAD_Y_MAX);
        }

        if (aaX < 0) aaX = 0;
        int activeW = videoGeometry != null ? videoGeometry.activeWidth : VIDEO_W;
        int activeH = videoGeometry != null ? videoGeometry.activeHeight : VIDEO_H;
        if (aaX >= activeW) aaX = activeW - 1;
        if (aaY < 0) aaY = 0;
        if (aaY >= activeH) aaY = activeH - 1;

        int act = event.getActionMasked();
        String actName;
        if (act == MotionEvent.ACTION_DOWN) {
            actName = "DOWN";
            touchCount++;
        } else if (act == MotionEvent.ACTION_MOVE) {
            actName = "MOVE";
        } else if (act == MotionEvent.ACTION_UP) {
            actName = "UP";
        } else {
            actName = "action=" + act;
        }

        Log.i(TAG, "TOUCH #" + touchCount + " " + actName
            + " raw=(" + (int) rawX + "," + (int) rawY + ")"
            + " aa=(" + (int) aaX + "," + (int) aaY + ")"
            + " coordinateMode=" + (projection == null ? "legacy-diagnostic" : "active-geometry")
            + " nativePad=raw");

        if (absoluteMode() && !testMode) {
            boolean lifted = act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL;
            boolean wasStrip = scrollStrip.active();
            boolean strip = lifted ? (sideScroll(rawX, rawY, true) || wasStrip) : sideScroll(rawX, rawY, false);
            if (!strip) {
                syncAaSteadyMode();
                if (trackpadMode()) {
                    trackpad.bounds(OVERLAY_W, OVERLAY_H);
                    if (lifted) {
                        trackpad.lift();
                    } else {
                        if (act == MotionEvent.ACTION_DOWN) trackpad.lift();
                        trackpad.move(rawX, rawY, padResponse());
                        applyTrackpadToAa(SystemClock.uptimeMillis());
                    }
                } else {
                    absoluteTouch.hover(aaX, aaY, SystemClock.uptimeMillis());
                    float cx = rawX * OVERLAY_W / TOUCHPAD_X_MAX;
                    float cy = rawY * OVERLAY_H / TOUCHPAD_Y_MAX;
                    trackpad.setPosition(cx, cy);
                    moveTouchCursor(cx, cy);
                }
            }
        }
        if (touchListener != null) {
            touchListener.onAaTouch(act, rawX, rawY, aaX, aaY, event.getEventTime());
        }

        if (testMode && diagnosticView != null) {
            lastTouchAaX = aaX;
            lastTouchAaY = aaY;
            diagnosticView.invalidate();
        }

        return true;
    }

    private void drawTestPatternToCanvas(Canvas canvas) {
        int w = canvas.getWidth();
        int h = canvas.getHeight();

        canvas.drawColor(Color.argb(200, 0, 0, 0));

        Paint gridPaint = new Paint();
        gridPaint.setColor(Color.argb(60, 0, 255, 0));
        gridPaint.setStrokeWidth(1);
        for (int x = 0; x <= w; x += 100) canvas.drawLine(x, 0, x, h, gridPaint);
        for (int y = 0; y <= h; y += 100) canvas.drawLine(0, y, w, y, gridPaint);

        Paint majorPaint = new Paint();
        majorPaint.setColor(Color.argb(120, 0, 255, 0));
        majorPaint.setStrokeWidth(2);
        for (int x = 0; x <= w; x += 320) canvas.drawLine(x, 0, x, h, majorPaint);
        for (int y = 0; y <= h; y += 180) canvas.drawLine(0, y, w, y, majorPaint);

        // Touchpad right boundary
        Paint touchBound = new Paint();
        touchBound.setColor(Color.YELLOW);
        touchBound.setStrokeWidth(3);
        canvas.drawLine(1325, 0, 1325, h, touchBound);

        // Status bar line
        Paint statusPaint = new Paint();
        statusPaint.setColor(Color.RED);
        statusPaint.setStrokeWidth(2);
        canvas.drawLine(0, 32, w, 32, statusPaint);

        // 1280x720 reference box
        Paint videoBound = new Paint();
        videoBound.setColor(Color.CYAN);
        videoBound.setStrokeWidth(2);
        videoBound.setStyle(Paint.Style.STROKE);
        canvas.drawRect(0, 0, 1280, 720, videoBound);

        // Corners
        Paint corner = new Paint();
        corner.setColor(Color.WHITE);
        int cs = 20;
        canvas.drawRect(0, 0, cs, cs, corner);
        canvas.drawRect(w - cs, 0, w, cs, corner);
        canvas.drawRect(0, h - cs, cs, h, corner);
        canvas.drawRect(w - cs, h - cs, w, h, corner);

        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextSize(28);
        text.setTextAlign(Paint.Align.CENTER);

        Paint smallText = new Paint(Paint.ANTI_ALIAS_FLAG);
        smallText.setColor(Color.WHITE);
        smallText.setTextSize(18);
        smallText.setTextAlign(Paint.Align.CENTER);

        float cx = w / 2f;
        canvas.drawText("AA OVERLAY — SURFACE TEST", cx, h / 2f - 60, text);
        canvas.drawText("Overlay: " + w + "x" + h + "  Active video: " + VIDEO_W + "x" + VIDEO_H, cx, h / 2f - 20, smallText);
        canvas.drawText("Protocol: 1920x1080 nominal, 360px margin = 1920x720 active", cx, h / 2f + 5, smallText);
        canvas.drawText("Yellow = touchpad edge (x=1325)  |  Red = status bar (y=32)", cx, h / 2f + 30, smallText);
        canvas.drawText("Cyan rect = 1280x720 reference  |  White corners = overlay edges", cx, h / 2f + 55, smallText);
        canvas.drawText("Touch: raw * " + String.format("%.3f", VIDEO_W / TOUCHPAD_X_MAX)
            + " in X (touchpad to full width)", cx, h / 2f + 80, smallText);
        canvas.drawText("TextureView surface reserved for MediaCodec (not Canvas-locked)", cx, h / 2f + 105, smallText);
        canvas.drawText("Auto-dismiss in 60s  |  Tap to see scaled coordinate", cx, h / 2f + 135, smallText);
    }

    public Surface getVideoSurface() {
        return surfaceReady ? videoSurface : null;
    }

    public void setVideoGeometry(final int codecW, final int codecH, final int activeW, final int activeH) {
        handler.post(new Runnable() {
            public void run() {
                if (destroyed) return;
                try {
                    VideoGeometry next = new VideoGeometry(codecW, codecH, activeW, activeH);
                    if (videoGeometry != null && (videoGeometry.codecWidth != codecW
                            || videoGeometry.codecHeight != codecH || videoGeometry.activeWidth != activeW
                            || videoGeometry.activeHeight != activeH)) decodedWidth = decodedHeight = 0;
                    videoGeometry = next;
                    applyVideoTransform();
                } catch (IllegalArgumentException e) {
                    videoGeometry = null;
                    decodedWidth = decodedHeight = 0;
                    rejectVideoTransform(e);
                }
            }
        });
    }

    public void setDecodedVisibleSize(final int width, final int height) {
        handler.post(new Runnable() {
            public void run() {
                if (destroyed) return;
                decodedWidth = width; decodedHeight = height;
                applyVideoTransform();
            }
        });
    }

    private void rejectVideoTransform(IllegalArgumentException reason) {
        projection = null;
        if (textureView != null) textureView.setTransform(new Matrix());
        Log.e(TAG, "VIDEO_GEOMETRY_REJECTED: " + reason.getMessage());
    }

    private void applyVideoTransform() {
        if (testMode || textureView == null || videoGeometry == null
                || textureView.getWidth() <= 0 || textureView.getHeight() <= 0) return;
        try {
            int width = decodedWidth == 0 ? videoGeometry.codecWidth : decodedWidth;
            int height = decodedHeight == 0 ? videoGeometry.codecHeight : decodedHeight;
            projection = videoGeometry.project(width, height, textureView.getWidth(), textureView.getHeight());
            Matrix matrix = new Matrix();
            matrix.setValues(projection.matrixValues());
            textureView.setTransform(matrix);
            textureView.invalidate();
            Log.i(TAG, "VIDEO_GEOMETRY_V1 mode=" + projection.mode
                + " visible=" + width + "x" + height
                + " active=" + videoGeometry.activeWidth + "x" + videoGeometry.activeHeight
                + " view=" + projection.viewWidth + "x" + projection.viewHeight
                + " sourceOffset=" + projection.sourceLeft + "," + projection.sourceTop
                + " transform=" + projection.scaleX + "," + projection.scaleY
                + "," + projection.translateX + "," + projection.translateY
                + " decodedFormatConfirmed=" + (decodedWidth != 0));
        } catch (IllegalArgumentException e) { rejectVideoTransform(e); }
    }

    public boolean isSurfaceReady() {
        return surfaceReady;
    }

    public void setTouchListener(TouchListener listener) {
        this.touchListener = listener;
    }

    public void setSurfaceReadyListener(SurfaceReadyListener listener) {
        this.surfaceReadyListener = listener;
    }

    /**
     * Completely removes every overlay window from WindowManager before launching Android's
     * PackageInstaller so FLAG_WINDOW_IS_OBSCURED (tapjacking guard) never blocks the Install button.
     */
    static void releaseOverlayForInstall(final Context ctx) {
        try {
            ctx.startService(new Intent(ctx, SportCockpitService.class).setAction(SportCockpitService.ACT_HIDE_UI));
        } catch (Throwable ignored) { }
        final AaOverlayService s = instance;
        if (s == null) return;
        s.handler.post(new Runnable() { public void run() {
            s.removeWarmupMask();
            s.removeRestoreButton();
            s.removeOverlay();
            s.stopSelf();
            Log.i(TAG, "OVERLAY_RELEASED_FOR_OTA_INSTALL");
        }});
    }

    /** Hide AA without ending it: transparent, not touchable, not focusable; small AA button shown. */
    private void minimizeOverlay() {
        endWelcome("minimized");
        if (container == null || overlayParams == null) return;
        handler.removeCallbacks(windowSidePanelHoldFire);
        windowSidePanel.reset();
        windowSidePanelConsumedDown = false;
        dismissQuickSwitcher();
        sendSelectTransition(selectPress.action(MotionEvent.ACTION_CANCEL), SystemClock.uptimeMillis());
        releaseAbsoluteTouch("minimize");
        mirrorTouch.reset();
        mediaButtons.reset();
        nightKeyDown = -1;
        backHold.reset();
        overlayParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        overlayParams.alpha = 0f;
        try { wm.updateViewLayout(container, overlayParams); }
        catch (RuntimeException e) { Log.w(TAG, "OVERLAY_MINIMIZE_FAILED " + e.getClass().getSimpleName()); homeToggle.reset(); overlayParams.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE); overlayParams.alpha = 1f; return; }
        if (mirrorLayer != null) {
            splitMode = false;
            if (mirrorReceiver != null) mirrorReceiver.sendReturnStandby();
            hideMirrorLayer();
        }
        AaSessionService.overlayMinimized();
        // T110: no blue AA button: the touchpad only gives a general press there, so it could not be tapped (car, Nov 7).
        Log.i(TAG, "OVERLAY_MINIMIZED session continues; tap Hackura to return");
    }

    private void restoreOverlay(String how) {
        if (container == null || overlayParams == null) { removeRestoreButton(); homeToggle.reset(); return; }
        int oldFlags = overlayParams.flags;
        overlayParams.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        overlayParams.alpha = 1f;
        try { wm.updateViewLayout(container, overlayParams); }
        catch (RuntimeException e) {
            // Stay minimized with the button available.
            overlayParams.flags = oldFlags; overlayParams.alpha = 0f;
            homeToggle.minimizedByBack();
            Log.w(TAG, "OVERLAY_RESTORE_FAILED " + e.getClass().getSimpleName()); return;
        }
        removeRestoreButton();
        homeToggle.restored();
        oemYield.reset();
        syncTextureViewAlpha();
        AaSessionService.overlayRestored();
        Log.i(TAG, "OVERLAY_RESTORED via=" + how + " INPUT_FOCUS_REQUEST=" + container.requestFocus());
    }

    private void showRestoreButton() {
        if (restoreButton != null) return;
        TextView button = new TextView(this);
        button.setText("AA");
        button.setTextSize(22);
        button.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        button.setTextColor(Color.WHITE);
        button.setGravity(Gravity.CENTER);
        button.setBackground(themedPill(0xF00A0F18, 22f, activeTheme().accent, 0xCC, 2));
        button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { restoreOverlay("button"); }
        });
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(120, 64,
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.LEFT;
        p.x = 16;
        p.y = 16;
        try { wm.addView(button, p); restoreButton = button; }
        catch (RuntimeException e) { Log.w(TAG, "RESTORE_BUTTON_UNAVAILABLE " + e.getClass().getSimpleName()); }
    }

    private void removeRestoreButton() {
        if (restoreButton == null) return;
        try { wm.removeView(restoreButton); restoreButton = null; }
        catch (RuntimeException e) { Log.w(TAG, "RESTORE_BUTTON_REMOVE_FAILED " + e.getClass().getSimpleName()); }
    }

    private void startVolumeFeedback() {
        try { // hidden API on API 22; fall back to the highest level seen (at least 40)
            Object am=getSystemService(AUDIO_SERVICE);
            volumeMax=(Integer)am.getClass().getMethod("getMasterMaxVolume").invoke(am);
            int curVol=(Integer)am.getClass().getMethod("getMasterVolume").invoke(am);
            volumeFeedback.seed(curVol);
        } catch (Exception ignored) { volumeMax=-1; }
        final float scale=AaSessionService.flags().volumeScale();
        Log.i(TAG,"VOLUME_HUD_STYLE panel scale="+scale+" max="+volumeMax);
        final float density=getResources().getDisplayMetrics().density*scale;
        volumeHud=new View(this){
            private final Paint panel=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint border=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint sheen=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint track=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint trackEdge=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint tick=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint glow=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint cap=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint iconFill=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint iconStroke=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint text=new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            private final android.graphics.RectF pillRect=new android.graphics.RectF();
            private final android.graphics.RectF trackRect=new android.graphics.RectF();
            private final android.graphics.RectF fillRect=new android.graphics.RectF();
            private final android.graphics.RectF glowRect=new android.graphics.RectF();
            private final android.graphics.RectF waveInner=new android.graphics.RectF();
            private final android.graphics.RectF waveOuter=new android.graphics.RectF();
            private final android.graphics.Path speakerPath=new android.graphics.Path();
            private int lastAccent=0, lastGlow=0;
            private float lastFillLeft=-1f, lastFillRight=-1f;
            {
                panel.setStyle(Paint.Style.FILL);
                panel.setColor(0xF2090D16);
                border.setStyle(Paint.Style.STROKE);
                border.setStrokeWidth(2f*scale);
                sheen.setStyle(Paint.Style.STROKE);
                sheen.setStrokeWidth(1.25f*scale);
                sheen.setColor(0x24FFFFFF);
                track.setStyle(Paint.Style.FILL);
                track.setColor(0x26FFFFFF);
                trackEdge.setStyle(Paint.Style.STROKE);
                trackEdge.setStrokeWidth(1f*scale);
                trackEdge.setColor(0x1EFFFFFF);
                tick.setStyle(Paint.Style.STROKE);
                tick.setStrokeWidth(1.25f*scale);
                tick.setColor(0x2EFFFFFF);
                glow.setStyle(Paint.Style.FILL);
                fill.setStyle(Paint.Style.FILL);
                cap.setStyle(Paint.Style.FILL);
                cap.setColor(0xF2FFFFFF);
                iconFill.setStyle(Paint.Style.FILL);
                iconStroke.setStyle(Paint.Style.STROKE);
                iconStroke.setStrokeWidth(2.2f*scale);
                iconStroke.setStrokeCap(Paint.Cap.ROUND);
                iconStroke.setStrokeJoin(Paint.Join.ROUND);
                text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
                text.setTextSize(26f*density);
                text.setTextAlign(Paint.Align.RIGHT);
            }
            @Override protected void onDraw(Canvas c){
                float w=getWidth(), h=getHeight();
                if(w<=0 || h<=0) return;
                CarLauncherView.ThemeSpec ts=activeTheme();
                int accent=ts.accent;
                int primary=ts.glowPrimary;
                int bright=blendWithWhite(accent, 0.40f);
                float pad=border.getStrokeWidth()*0.5f+1f;
                float r=(h-pad*2f)/2f;
                float mid=h*0.5f;

                // Razor-sharp obsidian glass pill + live theme accent border + top specular hairline
                pillRect.set(pad, pad, w-pad, h-pad);
                c.drawRoundRect(pillRect, r, r, panel);
                border.setColor(withAlpha(accent, 0xCC));
                c.drawRoundRect(pillRect, r, r, border);
                c.drawLine(r*0.95f, pad+1.5f*scale, w-r*0.95f, pad+1.5f*scale, sheen);

                int level=Math.max(0, volumeFeedback.level());
                int max=volumeMax>0 ? volumeMax : Math.max(40, level);
                float frac=Math.min(1f, level/(float)max);

                // Crisp Canvas vector speaker icon + theme-tinted sound waves (or muted slash)
                float sx=h*0.44f;
                float spkH=h*0.16f;
                speakerPath.reset();
                speakerPath.moveTo(sx, mid-spkH*0.58f);
                speakerPath.lineTo(sx+h*0.09f, mid-spkH*0.58f);
                speakerPath.lineTo(sx+h*0.19f, mid-spkH*1.25f);
                speakerPath.lineTo(sx+h*0.19f, mid+spkH*1.25f);
                speakerPath.lineTo(sx+h*0.09f, mid+spkH*0.58f);
                speakerPath.lineTo(sx, mid+spkH*0.58f);
                speakerPath.close();
                iconFill.setColor(level>0 ? Color.WHITE : 0xFF94A3B8);
                c.drawPath(speakerPath, iconFill);
                float wx=sx+h*0.20f;
                if(level==0){
                    iconStroke.setColor(0xFF94A3B8);
                    float d=h*0.095f;
                    c.drawLine(wx+h*0.05f, mid-d, wx+h*0.05f+d*1.9f, mid+d, iconStroke);
                    c.drawLine(wx+h*0.05f+d*1.9f, mid-d, wx+h*0.05f, mid+d, iconStroke);
                } else {
                    iconStroke.setColor(bright);
                    float r1=h*0.11f;
                    waveInner.set(wx-r1*0.25f, mid-r1, wx+r1*1.75f, mid+r1);
                    c.drawArc(waveInner, -46f, 92f, false, iconStroke);
                    if(frac>0.42f){
                        iconStroke.setColor(withAlpha(accent, 0xE6));
                        float r2=h*0.195f;
                        waveOuter.set(wx-r2*0.22f, mid-r2, wx+r2*1.78f, mid+r2);
                        c.drawArc(waveOuter, -48f, 96f, false, iconStroke);
                    }
                }

                // Precision volume bar with recessed track, subtle ticks, theme gradient & glow
                float left=h*1.06f;
                float right=w-h*1.12f;
                float bar=h*0.17f;
                float br=bar*0.5f;
                trackRect.set(left, mid-br, right, mid+br);
                c.drawRoundRect(trackRect, br, br, track);
                c.drawRoundRect(trackRect, br, br, trackEdge);
                float span=right-left;
                for(int q=1; q<=3; q++){
                    float tx=left+span*(q*0.25f);
                    c.drawLine(tx, mid-br-3f*scale, tx, mid-br-0.5f*scale, tick);
                    c.drawLine(tx, mid+br+0.5f*scale, tx, mid+br+3f*scale, tick);
                }
                if(frac>0f){
                    float fillRight=Math.max(left+bar, left+span*frac);
                    glowRect.set(left-2f*scale, mid-br-4f*scale, fillRight+2f*scale, mid+br+4f*scale);
                    glow.setColor(withAlpha(accent, 0x36));
                    c.drawRoundRect(glowRect, br+4f*scale, br+4f*scale, glow);

                    if(accent!=lastAccent || primary!=lastGlow || Math.abs(left-lastFillLeft)>0.5f || Math.abs(fillRight-lastFillRight)>0.5f){
                        fill.setShader(new android.graphics.LinearGradient(
                            left, mid, fillRight, mid,
                            new int[]{ primary, accent, bright },
                            new float[]{ 0f, 0.72f, 1f },
                            android.graphics.Shader.TileMode.CLAMP));
                        lastAccent=accent; lastGlow=primary; lastFillLeft=left; lastFillRight=fillRight;
                    }
                    fillRect.set(left, mid-br, fillRight, mid+br);
                    c.drawRoundRect(fillRect, br, br, fill);
                    c.drawCircle(fillRight-br, mid, br*0.55f, cap);
                }

                // Bold tabular level readout (scales proportionally across Pill, Compact Slim & Bottom Bar)
                text.setTextSize(Math.max(18f, h * 0.37f));
                text.setColor(level>0 ? Color.WHITE : 0xFF94A3B8);
                Paint.FontMetrics fm=text.getFontMetrics();
                float baseline=mid-(fm.ascent+fm.descent)*0.5f;
                c.drawText(String.valueOf(level), w-h*0.38f, baseline, text);
            }
        };
        volumeHud.setFocusable(false);
        volumeHud.setFocusableInTouchMode(false);
        volumeHud.setClickable(false);
        volumeHud.setLongClickable(false);
        volumeHud.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        volumeHud.setVisibility(View.GONE);
        lastVolumeHudStyle = -1;
        FrameLayout.LayoutParams layout=volumeHudLayoutParams(launcherView != null ? launcherView.volumeHudStyle() : CockpitLogic.VOL_HUD_PILL, scale);
        container.addView(volumeHud,layout);
        lastVolumeHudStyle = launcherView != null ? launcherView.volumeHudStyle() : CockpitLogic.VOL_HUD_PILL;
        try {
            registerReceiver(volumeReceiver,new IntentFilter(VolumeFeedback.ACTION));
            volumeReceiverRegistered=true;
            Log.i(TAG,"VOLUME_FEEDBACK_REGISTERED source=ANDROID_MASTER_VOLUME");
        }catch(RuntimeException error){
            Log.w(TAG,"VOLUME_FEEDBACK_UNAVAILABLE type="+error.getClass().getSimpleName());
        }
    }

    private FrameLayout.LayoutParams volumeHudLayoutParams(int style, float scale) {
        int s = CockpitLogic.normalizeVolumeHudStyle(style);
        if (s == CockpitLogic.VOL_HUD_COMPACT) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.round(380 * scale), Math.round(50 * scale), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = 14;
            return lp;
        }
        if (s == CockpitLogic.VOL_HUD_BOTTOM) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.round(480 * scale), Math.round(62 * scale), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = 20;
            return lp;
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            Math.round(480 * scale), Math.round(70 * scale), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = 18;
        return lp;
    }

    private void showVolumeFeedback() {
        if(destroyed || volumeHud==null || volumeFeedback.level()<0)return;
        if(volumeHud instanceof TextView){ // plain T24 look, unchanged
            ((TextView)volumeHud).setText("Volume "+volumeFeedback.level());
            volumeHud.setVisibility(View.VISIBLE);
        }else{
            int style = launcherView != null ? launcherView.volumeHudStyle() : CockpitLogic.VOL_HUD_PILL;
            if (style != lastVolumeHudStyle) {
                lastVolumeHudStyle = style;
                volumeHud.setLayoutParams(volumeHudLayoutParams(style, AaSessionService.flags().volumeScale()));
            }
            volumeHud.animate().cancel();
            if(volumeHud.getVisibility()!=View.VISIBLE){volumeHud.setAlpha(0f);volumeHud.setVisibility(View.VISIBLE);}
            volumeHud.animate().alpha(1f).setDuration(150).start();
            volumeHud.invalidate();
        }
        volumeHud.bringToFront();
        handler.removeCallbacks(hideVolumeHud);
        handler.postDelayed(hideVolumeHud,VolumeFeedback.DISPLAY_MS);
        Log.i(TAG,"VOLUME_FEEDBACK_SHOWN level="+volumeFeedback.level());
    }

    /** Pad coordinates to visible-picture coordinates, same mapping as handleTouch. */
    private float[] toActive(float rawX, float rawY) {
        float aaX = rawX * (VIDEO_W / TOUCHPAD_X_MAX), aaY = rawY * (VIDEO_H / TOUCHPAD_Y_MAX);
        if (projection != null) {
            aaX = projection.viewToActiveX(rawX * projection.viewWidth / TOUCHPAD_X_MAX);
            aaY = projection.viewToActiveY(rawY * projection.viewHeight / TOUCHPAD_Y_MAX);
        }
        int activeW = videoGeometry != null ? videoGeometry.activeWidth : VIDEO_W;
        int activeH = videoGeometry != null ? videoGeometry.activeHeight : VIDEO_H;
        return new float[]{Math.max(0, Math.min(activeW - 1, aaX)), Math.max(0, Math.min(activeH - 1, aaY))};
    }

    /** Sends UP for a touch still held (minimize, teardown) so the phone never keeps a stuck finger. */
    private void releaseAbsoluteTouch(String why) {
        scrollStrip.leave(); // never leave a strip drag held on the phone
        if (!absoluteTouch.release() || touchListener == null) return; // release whenever a touch is held
        int activeW = videoGeometry != null ? videoGeometry.activeWidth : VIDEO_W;
        int activeH = videoGeometry != null ? videoGeometry.activeHeight : VIDEO_H;
        touchListener.onAaTouchscreen(1,
            AbsoluteTouch.frameX(absoluteTouch.x(), activeW, AbsoluteTouch.FRAME_W),
            touchFrameY(absoluteTouch.y(), activeH), SystemClock.uptimeMillis());
        Log.i(TAG, "ABSOLUTE_TOUCH_RELEASED why=" + why);
    }

    /** Small ring showing where a press will tap (absolute mode). Non-focusable, non-touchable. */
    private void moveTouchCursor(float screenX, float screenY) {
        if (container == null) return;
        if (touchCursor == null) {
            touchCursor = new View(this) {
                // White ring with a dark outline and centre dot: visible on light map and dark UI alike.
                private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                {
                    outline.setStyle(Paint.Style.STROKE); outline.setStrokeWidth(10); outline.setColor(0xCC000000);
                    ring.setStyle(Paint.Style.STROKE); ring.setStrokeWidth(5); ring.setColor(0xFFFFFFFF);
                    dot.setColor(0xFFFFFFFF);
                }
                @Override protected void onDraw(Canvas c) {
                    float cx = getWidth()/2f, cy = getHeight()/2f, r = getWidth()/2f-7;
                    dot.setColor(activeTheme().accent);
                    c.drawCircle(cx, cy, r, outline); c.drawCircle(cx, cy, r, ring);
                    c.drawCircle(cx, cy, 5.5f, outline); c.drawCircle(cx, cy, 4f, dot);
                }
            };
            touchCursor.setFocusable(false);
            touchCursor.setClickable(false);
            container.addView(touchCursor, new FrameLayout.LayoutParams(48, 48));
        }
        touchCursor.setX(screenX - 24);
        touchCursor.setY(screenY - 24);
        touchCursor.bringToFront();
        // T110: shown while the finger moves, hidden after CURSOR_HIDE_MS still (operator request).
        touchCursor.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideCursor);
        handler.postDelayed(hideCursor, CURSOR_HIDE_MS);
    }

    private static final int MAX_NP_ART_BYTES = 512 * 1024;
    private static final int MAX_NP_ART_PX = 180;
    private static volatile String lastMediaSong = "";
    private static volatile String lastMediaArtist = "";
    private static volatile String lastMediaAlbum = "";
    private static volatile String lastMediaSource = "";
    private static volatile Bitmap lastMediaArt = null;
    private static volatile int lastMediaState = com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;
    private volatile boolean carMediaShowing = false;
    private volatile String carMediaSong = "", carMediaArtist = "", carMediaAlbum = "";
    private volatile Bitmap carMediaArt = null;
    private volatile int carMediaState = com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;

    static void updateMediaState(final int state, final String source) {
        lastMediaState = state;
        if (source != null) lastMediaSource = source;
        final AaOverlayService inst = instance;
        if (inst == null || inst.destroyed) return;
        inst.handler.post(new Runnable() {
            @Override public void run() {
                if (inst.carMediaShowing) {
                    if (state == com.google.android.projection.protocol.MediaPlaybackStatus.PLAYING
                            && inst.carMediaState != com.google.android.projection.protocol.MediaPlaybackStatus.PLAYING) {
                        inst.carMediaShowing = false;
                        inst.carMediaArt = null;
                        AaMediaSourceService.clearCarMedia();
                        NowPlayingMidRenderer.clearCarMedia();
                    } else {
                        return;
                    }
                }
                if (inst.launcherView != null) {
                    inst.launcherView.setNowPlaying(lastMediaSong, lastMediaArtist, lastMediaAlbum, lastMediaArt, lastMediaState);
                }
            }
        });
    }

    static void updateMediaMetadata(final String song, final String album, final String artist, final byte[] art) {
        Bitmap decoded = null;
        if (art != null && art.length > 0 && art.length <= MAX_NP_ART_BYTES) {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(art, 0, art.length, o);
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / sample > MAX_NP_ART_PX) sample *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                o.inPreferredConfig = Bitmap.Config.RGB_565;
                decoded = BitmapFactory.decodeByteArray(art, 0, art.length, o);
            } catch (RuntimeException | OutOfMemoryError ignored) {
                decoded = null;
            }
        }
        final Bitmap bmp = decoded;
        final String s = song == null ? "" : song.trim();
        final String ar = artist == null ? "" : artist.trim();
        final String al = album == null ? "" : album.trim();
        lastMediaSong = s;
        lastMediaArtist = ar;
        lastMediaAlbum = al;
        lastMediaArt = bmp;
        final AaOverlayService inst = instance;
        if (inst == null || inst.destroyed) return;
        inst.handler.post(new Runnable() {
            @Override public void run() {
                if (inst.carMediaShowing) return;
                if (inst.launcherView != null) {
                    inst.launcherView.setNowPlaying(lastMediaSong, lastMediaArtist, lastMediaAlbum, lastMediaArt, lastMediaState);
                }
            }
        });
    }

    static void clearMedia() {
        lastMediaSong = "";
        lastMediaArtist = "";
        lastMediaAlbum = "";
        lastMediaSource = "";
        lastMediaArt = null;
        lastMediaState = com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;
        NowPlayingMidRenderer.clearAa();
        final AaOverlayService inst = instance;
        if (inst == null || inst.destroyed) return;
        inst.handler.post(new Runnable() {
            @Override public void run() {
                if (inst.carMediaShowing) return;
                if (inst.launcherView != null) {
                    inst.launcherView.setNowPlaying("", "", "", null, lastMediaState);
                }
            }
        });
    }

    /** A phone video or car app is what the driver sees now (not Android Auto, not the launcher). */
    private boolean videoOnScreen() {
        return !testMode && mirrorLayer != null && mirrorReceiver != null && mirrorReceiver.isStreaming();
    }

    /** Media keys go to the video on screen; false = nothing on screen, send them to Android Auto. */
    static boolean sendVideoKey(int keyCode) {
        AaOverlayService s = instance;
        if (s == null || !s.videoOnScreen()) return false;
        s.mirrorReceiver.sendMediaKey(keyCode);
        Log.i(TAG, "VIDEO_KEY code=" + keyCode);
        return true;
    }

    /** Sends media key to Car Browser even when its audio is playing in Standby/background. */
    static boolean sendCarMediaKey(int keyCode) {
        AaOverlayService s = instance;
        if (s == null || !s.carMediaShowing || s.mirrorReceiver == null || !s.mirrorReceiver.isPhoneConnected()) return false;
        s.mirrorReceiver.sendMediaKey(keyCode);
        Log.i(TAG, "CAR_MEDIA_KEY code=" + keyCode);
        return true;
    }

    static boolean sendVideoVoice() {
        AaOverlayService s = instance;
        if (s == null || !s.videoOnScreen()) return false;
        s.mirrorReceiver.sendVoice();
        Log.i(TAG, "VIDEO_VOICE sent");
        return true;
    }

    /** Genuine vehicle ignition cycle detected by CarStart (works with or without phone/AA connected). */
    static void onCarStart(final Context c) {
        final AaOverlayService s = instance;
        if (s != null && s.handler != null && !s.destroyed) {
            s.handler.postDelayed(new Runnable() { public void run() { s.playWelcome(); } }, 1200L);
            return;
        }
        if (c != null && CarLauncherView.hasWelcomeEnabledCached(c)) {
            try {
                c.getApplicationContext().startService(
                    new Intent(c.getApplicationContext(), AaOverlayService.class).setAction(ACTION_IGNITION_WELCOME));
            } catch (RuntimeException e) {
                Log.w(TAG, "IGNITION_WELCOME_START_FAIL " + e.getClass().getSimpleName());
            }
        }
    }

    /** Immediately clears WelcomeLayer when screen or OEM LCD turns off. */
    static void onScreenOff(final String why) {
        final AaOverlayService s = instance;
        if (s != null && s.handler != null) {
            s.handler.post(new Runnable() { public void run() { s.endWelcome(why); } });
        }
    }

    /** Reverse camera / OEM priority safety window: immediately yields display and suppresses welcome. */
    static void onOemPriorityWindow(final String pkg) {
        final AaOverlayService s = instance;
        if (s == null || s.handler == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                s.oemPriorityActive = true;
                s.handler.removeCallbacks(s.clearOemPriority);
                s.handler.postDelayed(s.clearOemPriority, 12000L);
                if (s.endWelcome("oem-priority:" + pkg)) {
                    Log.i(TAG, "WELCOME_YIELDED_OEM pkg=" + pkg);
                }
            }
        });
    }

    static void onNonPriorityWindow() {
        final AaOverlayService s = instance;
        if (s == null || s.handler == null || !s.oemPriorityActive) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                s.handler.removeCallbacks(s.clearOemPriority);
                s.oemPriorityActive = false;
            }
        });
    }

    private boolean carMoving() {
        try {
            Location last = ((LocationManager) getSystemService(LOCATION_SERVICE)).getLastKnownLocation(LocationManager.GPS_PROVIDER);
            return last != null && last.hasSpeed() && SystemClock.elapsedRealtimeNanos() - last.getElapsedRealtimeNanos() < 10000000000L
                && CockpitLogic.carMoving(last.getSpeed());
        } catch (RuntimeException e) { return false; }
    }

    /**
     * Independent once-per-ignition cinematic welcome animation mounted directly on container
     * (above both Android Auto TextureView and Precision Launcher) so it works regardless of
     * startup target or phone connection mode and never interrupts background AA initialization.
     */
    private void playWelcome() {
        if (destroyed || container == null || testMode || launcherView == null || welcomeActive()) return;
        if (homeToggle.minimized() || oemPriorityActive) {
            launcherView.welcomeNote(oemPriorityActive ? "yielded to OEM safety/camera" : "skipped, minimized");
            return;
        }
        try {
            welcome = launcherView.welcomeIfDue(carMoving(), new Runnable() {
                @Override public void run() { onWelcomeCompleted(); }
            });
            if (welcome != null) {
                container.addView(welcome, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                welcome.bringToFront();
                if (volumeHud != null) volumeHud.bringToFront();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "WELCOME skipped", e);
            endWelcome("error");
        }
    }

    /** Smoothly transitions to the configured startup screen (Precision Launcher or Android Auto) after welcome ends. */
    private void onWelcomeCompleted() {
        if (destroyed || container == null || launcherLayer == null || launcherView == null) return;
        welcome = null;
        if (mirrorLayer != null || homeToggle.minimized()) return;
        boolean wantLauncher = standaloneLauncher || launcherView.shouldStartInLauncher();
        if (wantLauncher) {
            if (launcherLayer.getVisibility() != View.VISIBLE) {
                launcherLayer.setAlpha(1f);
                launcherLayer.setVisibility(View.VISIBLE);
                launcherLayer.bringToFront();
                launcherView.playEntranceAnimation();
            }
            if (volumeHud != null) volumeHud.bringToFront();
        } else {
            // Startup = Android Auto: reveal live fullscreen Android Auto initialized underneath
            launcherLayer.setVisibility(View.GONE);
        }
        syncTextureViewAlpha();
        // Now that the cinematic welcome has finished, allow Smart Resume to restore any active session cleanly
        if (mirrorReceiver != null && mirrorReceiver.isPhoneConnected()) {
            handler.postDelayed(new Runnable() {
                @Override public void run() { maybeApplySmartResume(); }
            }, 350L);
        }
    }

    private boolean endWelcome(String why) {
        WelcomeLayer w = welcome;
        welcome = null;
        if (w == null || !w.active()) return false;
        w.finish(why);
        return true;
    }

    private boolean isLauncherVisible() {
        return launcherLayer != null && launcherLayer.getVisibility() == View.VISIBLE && mirrorLayer == null && warmupMask == null;
    }

    private void initLauncherLayer() {
        teardownLauncherLayer();
        if (container == null || testMode || destroyed) return;
        FrameLayout layer = new FrameLayout(this);
        CarLauncherView lv = new CarLauncherView(this, new CarLauncherView.Listener() {
            @Override public boolean receivePhoto(int driver) {
                if(mirrorReceiver==null) return false;
                if(driver<0) { mirrorReceiver.cancelWallpaper(); return false; }
                return mirrorReceiver.allowWallpaper(driver);
            }
            @Override public String onRetryCast() {
                if (mirrorReceiver == null || !mirrorReceiver.listening()) {
                    startMirrorReceiver();
                    return "Restart requested. Keep Standby enabled on the phone.";
                }
                if (mirrorReceiver.isStreaming()) return "Cast is streaming. Close the stream before retrying.";
                if (!mirrorReceiver.isPhoneConnected()) return "Listening. Start Standby on the phone to connect.";
                mirrorReceiver.retryStandby();
                return "Waiting for phone Standby to reconnect.";
            }
            @Override public void onCastGain(float gain) {
                if(mirrorReceiver!=null) mirrorReceiver.setCastGain(gain);
            }
            @Override public void onSplitChanged() { applySplit(); }
            @Override public void onSelectAndroidAuto() {
                if (standaloneLauncher) {
                    if (tryStartUsbAaFromLauncher()) return;
                    showLauncherToast("Connect your phone (USB or Wireless AA) to open Android Auto");
                    return;
                }
                switcherSessions.recordScreen("aa");
                saveSmartResume(SmartResumeLogic.MODE_AA, "", "", "");
                hideLauncherLayer();
            }
            @Override public void onSelectApp(CarLauncherView.AppItem app) {
                if (mirrorReceiver != null && mirrorReceiver.isPhoneConnected()) {
                    splitMode = false; // always open a streaming app full screen on its own
                    switcherSessions.recordAppOpened(new QuickSwitcherLogic.WarmApp(
                        app.id, app.name, app.subtitle, app.url, app.icon, app.color));
                    saveSmartResume(SmartResumeLogic.MODE_APP, app.id, app.name, app.url);
                    showLauncherToast("Opening " + app.name + "...");
                    mirrorReceiver.sendOpenApp(app.url);
                } else {
                    showLauncherToast("Waiting for Hackura Launcher on phone (enable Auto-Connect)");
                }
            }
            @Override public void onOpenSettings() {
                openSettings(AaOverlayService.this);
            }
            @Override public void onMediaKey(int keyCode) {
                if (!sendCarMediaKey(keyCode)) AaSessionService.sendMediaKey(keyCode);
            }
            @Override public void onOpenQuickSwitcher() {
                openQuickSwitcher();
            }
            @Override public boolean isVehicleMoving() {
                return carMoving();
            }
        });
        if (carMediaShowing) {
            lv.setNowPlaying(carMediaSong, carMediaArtist, carMediaAlbum, carMediaArt, carMediaState);
        } else {
            lv.setNowPlaying(lastMediaSong, lastMediaArtist, lastMediaAlbum, lastMediaArt, lastMediaState);
        }
        layer.addView(lv, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View cursor = new View(this) {
            private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                fillPaint.setStyle(Paint.Style.FILL);
                ringPaint.setStyle(Paint.Style.STROKE);
                ringPaint.setStrokeWidth(4f);
            }
            @Override protected void onDraw(Canvas canvas) {
                if (!mirrorCursorVisible) return;
                float r = mirrorCursorPressed ? 17f : 14f;
                fillPaint.setColor(mirrorCursorPressed ? pressedCursorColor(0xF0) : 0xF0FFFFFF);
                ringPaint.setColor(0xF00F172A);
                canvas.drawCircle(mirrorCursorX, mirrorCursorY, r, fillPaint);
                canvas.drawCircle(mirrorCursorX, mirrorCursorY, r, ringPaint);
            }
        };
        layer.addView(cursor, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView toast = new TextView(this);
        toast.setTextColor(Color.WHITE);
        toast.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        toast.setTextSize(20f);
        toast.setPadding(30, 14, 30, 14);
        toast.setBackground(themedPill(0xF20A0F18, 24f, activeTheme().accent, 0xCC, 2));
        toast.setVisibility(View.GONE);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        tlp.setMargins(0, 0, 0, 74);
        layer.addView(toast, tlp);

        layer.setVisibility((standaloneLauncher || lv.shouldStartInLauncher()) ? View.VISIBLE : View.GONE);
        int insertAt = Math.min(1, container.getChildCount());
        container.addView(layer, insertAt, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        launcherLayer = layer;
        launcherView = lv;
        launcherCursorView = cursor;
        launcherToast = toast;


        final CarLauncherView animTarget = lv;
        if (layer.getVisibility() == View.VISIBLE) {
            layer.bringToFront();
        }
        syncTextureViewAlpha();
        layer.post(new Runnable() {
            @Override public void run() {
                if (destroyed || launcherView != animTarget) return;
                if (warmupMask == null && isLauncherVisible()) {
                    animTarget.playEntranceAnimation();
                }
                // Play independent ignition welcome regardless of whether Startup is Launcher or Android Auto
                playWelcome();
            }
        });
        Log.i(TAG, "LAUNCHER_READY visible=" + (layer.getVisibility() == View.VISIBLE));
    }


    private boolean tryStartUsbAaFromLauncher() {
        try {
            android.hardware.usb.UsbManager usb = (android.hardware.usb.UsbManager) getSystemService(USB_SERVICE);
            if (usb == null) return false;
            boolean found = false;
            for (android.hardware.usb.UsbDevice d : usb.getDeviceList().values()) {
                if (com.rdx.fullscreen.projection.UsbBulkTransport.isAllowedPhone(d)
                        || UsbHelperService.isNonAoapPhone(d)
                        || UsbHelperService.isKnownDongle(d)) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
            if (UsbHelperService.setupMode(this)) {
                showLauncherToast("Device detected \u2014 open Cockpit Menu \u2192 About \u2192 Hackura Settings \u2192 Devices \u2192 Set as Main");
                return true;
            }
            startService(new Intent(this, UsbHelperService.class).setAction(UsbHelperService.ACTION_LAUNCH));
            showLauncherToast("Starting Android Auto...");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void showLauncherToast(String msg) {
        if (launcherToast == null) return;
        launcherToast.setBackground(themedPill(0xF20A0F18, 24f, activeTheme().accent, 0xCC, 2));
        launcherToast.setText(msg);
        launcherToast.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideLauncherToast);
        handler.postDelayed(hideLauncherToast, 3200);
    }

    private void showLauncherLayer() {
        switcherSessions.recordScreen("launcher");
        if (launcherLayer != null) {
            launcherLayer.animate().cancel();
            boolean wasHidden = launcherLayer.getVisibility() != View.VISIBLE;
            launcherLayer.setAlpha(1f);
            launcherLayer.setVisibility(View.VISIBLE);
            launcherLayer.bringToFront();
            if (wasHidden && launcherView != null) launcherView.playEntranceAnimation();
            if (volumeHud != null) volumeHud.bringToFront();
            mirrorBackHold.reset();
        }
        syncTextureViewAlpha();
    }

    private void hideLauncherLayer() {
        if (launcherView != null) { launcherView.closeMenuImmediate(); launcherView.onCursorHide(); }
        if (launcherLayer != null) {
            launcherLayer.animate().cancel();
            launcherLayer.setAlpha(1f);
            launcherLayer.setVisibility(View.GONE);
        }
        syncTextureViewAlpha();
    }

    private void toggleLauncherFromSidePanel() {
        if (container == null || testMode || destroyed) return;
        if (standaloneLauncher) {
            if (mirrorLayer != null) {
                captureActiveAppThumbnail();
                splitMode = false;
                if (mirrorReceiver != null) mirrorReceiver.sendReturnStandby();
                hideMirrorLayer();
                showLauncherLayer();
            } else if (carAppOpen && mirrorReceiver != null && mirrorReceiver.isPhoneConnected()) {
                carAppOpen = false;
                showLauncherToast("Back to your video...");
                mirrorReceiver.sendResumeApp();
            } else if (mirrorReceiver != null && mirrorReceiver.isPhoneConnected() && !switcherSessions.warmAppsSnapshot().isEmpty()) {
                openQuickSwitcher();
            } else {
                showLauncherToast("Connect Android Auto or open an app to switch screens");
            }
            return;
        }
        int now = mirrorLayer != null ? (splitMode ? CockpitLogic.SCREEN_SPLIT : CockpitLogic.SCREEN_VIDEO)
            : isLauncherVisible() ? CockpitLogic.SCREEN_LAUNCHER : CockpitLogic.SCREEN_AUTO;
        int next = CockpitLogic.nextScreen(now, carAppOpen && mirrorReceiver != null && mirrorReceiver.isPhoneConnected());
        Log.i(TAG, "SIDE_PANEL " + now + " -> " + next);
        if (now == CockpitLogic.SCREEN_VIDEO && next == CockpitLogic.SCREEN_SPLIT) {
            splitMode = true;
            switcherSessions.recordScreen("split");
            applySplit();
            return;
        }
        if (now == CockpitLogic.SCREEN_VIDEO || now == CockpitLogic.SCREEN_SPLIT) {
            captureActiveAppThumbnail();
            splitMode = false;
            if (mirrorReceiver != null) mirrorReceiver.sendReturnStandby();
            hideMirrorLayer();
        }
        if (next == CockpitLogic.SCREEN_VIDEO) {
            splitMode = false;
            carAppOpen = false; // true again when the picture arrives; if it never does, the next press goes to Launcher
            if (isLauncherVisible()) showLauncherToast("Back to your video...");
            mirrorReceiver.sendResumeApp();
        } else if (next == CockpitLogic.SCREEN_LAUNCHER) showLauncherLayer();
        else {
            switcherSessions.recordScreen("aa");
            hideLauncherLayer();
        }
    }

    private boolean isQuickSwitcherOpen() {
        return quickSwitcherOverlay != null && quickSwitcherOverlay.getParent() != null;
    }

    private void armQuickSwitcherTimeout() {
        handler.removeCallbacks(dismissQuickSwitcherTimeout);
        long ms = launcherView != null ? launcherView.quickSwitcherTimeoutMs() : 8000L;
        if (ms > 0L) handler.postDelayed(dismissQuickSwitcherTimeout, ms);
    }

    private void captureActiveAppThumbnail() {
        if (carMoving() || mirrorTexture == null || !mirrorTexture.isAvailable()) return;
        if (launcherView != null && !launcherView.quickSwitcherThumbsEnabled()) return;
        String activeUrl = switcherSessions.activeAppUrl();
        if (activeUrl == null || activeUrl.isEmpty()) return;
        try {
            Bitmap snap = mirrorTexture.getBitmap(240, 108);
            if (snap != null) {
                String k = QuickSwitcherLogic.appKey(activeUrl);
                Bitmap prev = switcherThumbs.put(k, snap);
                if (prev != null && !prev.isRecycled()) prev.recycle();
            }
        } catch (RuntimeException ignored) { }
    }

    private void clearSwitcherThumbs() {
        for (Bitmap b : switcherThumbs.values()) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        switcherThumbs.clear();
    }

    private void openQuickSwitcher() {
        if (container == null || testMode || destroyed) return;
        if (isQuickSwitcherOpen()) {
            quickSwitcherOverlay.advanceSelection();
            armQuickSwitcherTimeout();
            return;
        }
        captureActiveAppThumbnail();
        boolean phoneOk = mirrorReceiver != null && mirrorReceiver.isPhoneConnected();
        int now = mirrorLayer != null ? (splitMode ? CockpitLogic.SCREEN_SPLIT : CockpitLogic.SCREEN_VIDEO)
            : isLauncherVisible() ? CockpitLogic.SCREEN_LAUNCHER : CockpitLogic.SCREEN_AUTO;
        int orderMode = launcherView != null ? launcherView.quickSwitcherOrderMode() : QuickSwitcherLogic.ORDER_RECENT;
        boolean thumbsOn = launcherView == null || launcherView.quickSwitcherThumbsEnabled();
        float ts = launcherView != null ? launcherView.textScale() : 1.0f;
        CarLauncherView.ThemeSpec activeTheme = launcherView != null ? launcherView.currentTheme() : CarLauncherView.themeForId("acura_precision");

        java.util.List<QuickSwitcherLogic.SwitchItem> items = QuickSwitcherLogic.buildItems(
            !standaloneLauncher, phoneOk, now, splitMode, switcherSessions.activeAppUrl(),
            switcherSessions.warmAppsSnapshot(), switcherSessions.recentKeysSnapshot(), orderMode);
        if (items.isEmpty()) return;
        int initSel = QuickSwitcherLogic.initialSelection(items);

        quickSwitcherOverlay = new QuickSwitcherOverlayView(
            this, activeTheme, items, initSel, thumbsOn, carMoving(), switcherThumbs, ts,
            new QuickSwitcherOverlayView.Listener() {
                @Override public void onConfirm(QuickSwitcherLogic.SwitchItem item) {
                    dismissQuickSwitcher();
                    switchToQuickItem(item);
                }
                @Override public void onDismiss() {
                    dismissQuickSwitcher();
                }
                @Override public void onUserInteraction() {
                    armQuickSwitcherTimeout();
                }
            });
        container.addView(quickSwitcherOverlay, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        quickSwitcherOverlay.bringToFront();
        if (volumeHud != null) volumeHud.bringToFront();
        armQuickSwitcherTimeout();
        Log.i(TAG, "QUICK_SWITCHER_OPEN items=" + items.size() + " initSel=" + initSel);
    }

    private void dismissQuickSwitcher() {
        handler.removeCallbacks(dismissQuickSwitcherTimeout);
        if (quickSwitcherOverlay != null) {
            if (container != null) {
                try { container.removeView(quickSwitcherOverlay); } catch (Exception ignored) { }
            }
            quickSwitcherOverlay = null;
        }
    }

    private void switchToQuickItem(QuickSwitcherLogic.SwitchItem item) {
        if (item == null || container == null || testMode || destroyed) return;
        Log.i(TAG, "QUICK_SWITCHER_SELECT kind=" + item.kind + " key=" + item.key);
        if (item.kind == QuickSwitcherLogic.KIND_AA) {
            if (standaloneLauncher) {
                showLauncherToast("Connect your phone (USB or Wireless AA) to open Android Auto");
                return;
            }
            if (mirrorLayer != null) {
                captureActiveAppThumbnail();
                splitMode = false;
                if (mirrorReceiver != null) mirrorReceiver.sendReturnStandby();
                hideMirrorLayer();
            }
            switcherSessions.recordScreen("aa");
            hideLauncherLayer();
            return;
        }
        if (item.kind == QuickSwitcherLogic.KIND_LAUNCHER) {
            if (mirrorLayer != null) {
                captureActiveAppThumbnail();
                splitMode = false;
                if (mirrorReceiver != null) mirrorReceiver.sendReturnStandby();
                hideMirrorLayer();
            }
            showLauncherLayer();
            return;
        }
        if (item.kind == QuickSwitcherLogic.KIND_SPLIT) {
            if (standaloneLauncher || mirrorReceiver == null || !mirrorReceiver.isPhoneConnected()) return;
            switcherSessions.recordScreen("split");
            if (mirrorLayer != null) {
                if (!splitMode) { splitMode = true; applySplit(); }
                return;
            }
            splitMode = true;
            hideLauncherLayer();
            if (carAppOpen) {
                mirrorReceiver.sendResumeApp();
            } else {
                String url = switcherSessions.activeAppUrl();
                if (url == null || url.isEmpty()) {
                    java.util.List<QuickSwitcherLogic.WarmApp> warm = switcherSessions.warmAppsSnapshot();
                    if (!warm.isEmpty()) url = warm.get(0).url;
                }
                if (url != null && !url.isEmpty()) mirrorReceiver.sendOpenApp(url);
                else mirrorReceiver.sendResumeApp();
            }
            return;
        }
        // Active or Warm Standby Car Browser app (reuses warmPool in RAM with zero reload!)
        if (mirrorReceiver == null || !mirrorReceiver.isPhoneConnected()) {
            showLauncherToast("Connect Hackura Launcher on your phone to resume apps");
            return;
        }
        String curActive = switcherSessions.activeAppUrl();
        if (mirrorLayer != null && curActive != null && QuickSwitcherLogic.appKey(curActive).equals(item.key)) {
            if (splitMode) {
                splitMode = false;
                applySplit();
            }
            switcherSessions.recordScreen(item.key);
            return;
        }
        captureActiveAppThumbnail();
        splitMode = false;
        switcherSessions.recordScreen(item.key);
        saveSmartResume(SmartResumeLogic.MODE_APP, item.key, item.title, item.url);
        if (isLauncherVisible()) showLauncherToast("Resuming " + item.title + "...");
        mirrorReceiver.sendOpenApp(item.url);
    }

    private void saveSmartResume(int mode, String appId, String appName, String appUrl) {
        if (launcherView == null) return;
        SmartResumeLogic.Snapshot snap = new SmartResumeLogic.Snapshot(
            mode, appId, appName, appUrl, System.currentTimeMillis());
        launcherView.saveSmartResumeSnapshot(SmartResumeLogic.serialize(snap));
    }

    private void maybeApplySmartResume() {
        try {
            if (launcherView == null || mirrorReceiver == null) return;
            if (welcomeActive() || launcherView.isMenuOpen() || isQuickSwitcherOpen()) return;
            SmartResumeLogic.Snapshot snap = SmartResumeLogic.parse(launcherView.loadSmartResumeSnapshot());
            SmartResumeLogic.Decision d = SmartResumeLogic.resolve(
                launcherView.smartResumeEnabled(), snap, System.currentTimeMillis(),
                !standaloneLauncher, splitMode,
                switcherSessions.activeAppUrl(), isLauncherVisible());
            if (d.action == SmartResumeLogic.MODE_NONE) return;
            if (d.action == SmartResumeLogic.MODE_AA && !standaloneLauncher) {
                hideLauncherLayer();
            } else if (d.action == SmartResumeLogic.MODE_LAUNCHER) {
                showLauncherLayer();
            }
        } catch (Throwable t) {
            Log.w(TAG, "SMART_RESUME_FAILED " + t.getClass().getSimpleName());
        }
    }

    private boolean handleQuickSwitcherHover(MotionEvent event) {
        if (quickSwitcherOverlay == null) return true;
        int a = event.getActionMasked();
        if (a == MotionEvent.ACTION_HOVER_EXIT) {
            mirrorScrollWheel.reset();
            if (trackpadMode()) trackpad.lift();
            return true;
        }
        if (ScrollStrip.isStrip(event.getX())) {
            if (a == MotionEvent.ACTION_HOVER_ENTER) mirrorScrollWheel.reset();
            int dy = mirrorScrollWheel.move(event.getY());
            if (dy != 0) quickSwitcherOverlay.scrollStripBy(dy);
            return true;
        }
        mirrorScrollWheel.reset();
        if (a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE) {
            if (trackpadMode()) {
                trackpad.bounds(OVERLAY_W, OVERLAY_H);
                if (a == MotionEvent.ACTION_HOVER_ENTER) trackpad.lift();
                trackpad.move(event.getX(), event.getY(), padResponse());
                mirrorCursorX = trackpad.x();
                mirrorCursorY = trackpad.y();
            } else {
                float nx = Math.max(0f, Math.min(1f, event.getX() / TOUCHPAD_X_MAX));
                float ny = Math.max(0f, Math.min(1f, event.getY() / TOUCHPAD_Y_MAX));
                float px = launcherView != null ? launcherView.pad(nx) : nx;
                float py = launcherView != null ? launcherView.pad(ny) : ny;
                mirrorCursorX = px * OVERLAY_W;
                mirrorCursorY = py * OVERLAY_H;
                trackpad.setPosition(mirrorCursorX, mirrorCursorY);
            }
            quickSwitcherOverlay.updatePointer(mirrorCursorX, mirrorCursorY, true, false);
            armQuickSwitcherTimeout();
        }
        return true;
    }

    private boolean handleQuickSwitcherTouch(MotionEvent event) {
        if (quickSwitcherOverlay == null) return true;
        int a = event.getActionMasked();
        if (ScrollStrip.isStrip(event.getX())) {
            if (a == MotionEvent.ACTION_DOWN) {
                mirrorScrollWheel.reset();
                mirrorScrollWheel.move(event.getY());
            } else if (a == MotionEvent.ACTION_MOVE) {
                int dy = mirrorScrollWheel.move(event.getY());
                if (dy != 0) quickSwitcherOverlay.scrollStripBy(dy);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                mirrorScrollWheel.reset();
            }
            return true;
        }
        if (trackpadMode()) {
            trackpad.bounds(OVERLAY_W, OVERLAY_H);
            if (a == MotionEvent.ACTION_DOWN) trackpad.pressDown(event.getX(), event.getY());
            else if (a == MotionEvent.ACTION_MOVE) trackpad.move(event.getX(), event.getY(), padResponse());
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) trackpad.pressUp();
            mirrorCursorX = trackpad.x();
            mirrorCursorY = trackpad.y();
        } else {
            float nx = Math.max(0f, Math.min(1f, event.getX() / TOUCHPAD_X_MAX));
            float ny = Math.max(0f, Math.min(1f, event.getY() / TOUCHPAD_Y_MAX));
            float px = launcherView != null ? launcherView.pad(nx) : nx;
            float py = launcherView != null ? launcherView.pad(ny) : ny;
            mirrorCursorX = px * OVERLAY_W;
            mirrorCursorY = py * OVERLAY_H;
            trackpad.setPosition(mirrorCursorX, mirrorCursorY);
        }
        boolean down = (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE);
        quickSwitcherOverlay.updatePointer(mirrorCursorX, mirrorCursorY, true, down);
        armQuickSwitcherTimeout();
        if (a == MotionEvent.ACTION_UP) {
            int hit = quickSwitcherOverlay.cardIndexAt(mirrorCursorX, mirrorCursorY);
            if (hit >= 0) {
                quickSwitcherOverlay.setSelectedIndex(hit);
                quickSwitcherOverlay.confirmSelected();
            } else if (!quickSwitcherOverlay.isPointInsideSheet(mirrorCursorX, mirrorCursorY)) {
                dismissQuickSwitcher();
            } else {
                MotionEvent synth = MotionEvent.obtain(event.getDownTime(), event.getEventTime(), MotionEvent.ACTION_DOWN, mirrorCursorX, mirrorCursorY, 0);
                MotionEvent synthUp = MotionEvent.obtain(event.getDownTime(), event.getEventTime(), MotionEvent.ACTION_UP, mirrorCursorX, mirrorCursorY, 0);
                try {
                    quickSwitcherOverlay.dispatchTouchEvent(synth);
                    quickSwitcherOverlay.dispatchTouchEvent(synthUp);
                } finally {
                    synth.recycle();
                    synthUp.recycle();
                }
            }
        }
        return true;
    }

    private void teardownLauncherLayer() {
        dismissQuickSwitcher();
        clearSwitcherThumbs();
        switcherSessions.clearAll();
        endWelcome("teardown");
        handler.removeCallbacks(hideLauncherToast);
        launcherToast = null;
        launcherCursorView = null;
        if (launcherView != null) {
            launcherView.teardown();
            launcherView = null;
        }
        if (launcherLayer != null && container != null) {
            try { container.removeView(launcherLayer); } catch (Exception ignored) { }
        }
        launcherLayer = null;
    }

    private boolean handleLauncherHover(MotionEvent event) {
        endWelcome("touchpad");
        if (launcherView == null) return true;
        int a = event.getActionMasked();
        if (a == MotionEvent.ACTION_HOVER_EXIT) {
            mirrorScrollWheel.reset();
            if (trackpadMode()) trackpad.lift();
            return true;
        }
        if (ScrollStrip.isStrip(event.getX())) {
            if (a == MotionEvent.ACTION_HOVER_ENTER) mirrorScrollWheel.reset();
            int dy = mirrorScrollWheel.move(event.getY());
            if (dy != 0 && launcherView != null) launcherView.onSideStripScroll(dy);
            return true;
        }
        mirrorScrollWheel.reset();
        if (a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE) {
            if (trackpadMode()) {
                trackpad.bounds(OVERLAY_W, OVERLAY_H);
                if (a == MotionEvent.ACTION_HOVER_ENTER) trackpad.lift();
                trackpad.move(event.getX(), event.getY(), padResponse());
                mirrorCursorX = trackpad.x();
                mirrorCursorY = trackpad.y();
            } else {
                float nx = Math.max(0f, Math.min(1f, event.getX() / TOUCHPAD_X_MAX));
                float ny = Math.max(0f, Math.min(1f, event.getY() / TOUCHPAD_Y_MAX));
                mirrorCursorX = launcherView.pad(nx) * OVERLAY_W;
                mirrorCursorY = launcherView.pad(ny) * OVERLAY_H;
                trackpad.setPosition(mirrorCursorX, mirrorCursorY);
            }
            mirrorCursorVisible = true;
            if (launcherView != null) launcherView.onCursorMove(mirrorCursorX, mirrorCursorY);
            if (launcherCursorView != null) launcherCursorView.invalidate();
            handler.removeCallbacks(hideMirrorCursor);
            handler.postDelayed(hideMirrorCursor, launcherView.cursorDelay());
        }
        return true;
    }

    private boolean handleLauncherTouch(MotionEvent event) {
        int a = event.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN && launcherView != null && launcherView.wakeScreen()) { welcomeTouch=true; return true; }
        if (endWelcome("touch")) welcomeTouch = true;
        else if (a == MotionEvent.ACTION_DOWN) welcomeTouch = false;
        if (welcomeTouch || launcherView == null) return true; // this press only ends the animation, it must not open the app underneath
        if (ScrollStrip.isStrip(event.getX())) {
            if (a == MotionEvent.ACTION_DOWN) {
                mirrorScrollWheel.reset();
                mirrorScrollWheel.move(event.getY());
            } else if (a == MotionEvent.ACTION_MOVE) {
                int dy = mirrorScrollWheel.move(event.getY());
                if (dy != 0 && launcherView != null) launcherView.onSideStripScroll(dy);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                mirrorScrollWheel.reset();
            }
            return true;
        }
        if (trackpadMode()) {
            trackpad.bounds(OVERLAY_W, OVERLAY_H);
            if (a == MotionEvent.ACTION_DOWN) trackpad.pressDown(event.getX(), event.getY());
            else if (a == MotionEvent.ACTION_MOVE) trackpad.move(event.getX(), event.getY(), padResponse());
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) trackpad.pressUp();
            mirrorCursorX = trackpad.x();
            mirrorCursorY = trackpad.y();
        } else {
            float nx = Math.max(0f, Math.min(1f, event.getX() / TOUCHPAD_X_MAX));
            float ny = Math.max(0f, Math.min(1f, event.getY() / TOUCHPAD_Y_MAX));
            mirrorCursorX = launcherView.pad(nx) * OVERLAY_W;
            mirrorCursorY = launcherView.pad(ny) * OVERLAY_H;
            trackpad.setPosition(mirrorCursorX, mirrorCursorY);
        }
        mirrorCursorVisible = true;
        if (a == MotionEvent.ACTION_DOWN) {
            mirrorCursorPressed = true;
            Log.i(TAG, "LAUNCHER_TOUCH_DOWN raw=(" + (int) event.getX() + "," + (int) event.getY()
                + ") scaled=(" + (int) mirrorCursorX + "," + (int) mirrorCursorY + ")");
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            mirrorCursorPressed = false;
            if (a == MotionEvent.ACTION_UP) {
                Log.i(TAG, "LAUNCHER_TOUCH_UP scaled=(" + (int) mirrorCursorX + "," + (int) mirrorCursorY + ")");
            }
        }
        if (launcherCursorView != null) launcherCursorView.invalidate();
        handler.removeCallbacks(hideMirrorCursor);
        handler.postDelayed(hideMirrorCursor, launcherView.cursorDelay());
        if (launcherView != null) {
            MotionEvent synth = MotionEvent.obtain(event.getDownTime(), event.getEventTime(), a, mirrorCursorX, mirrorCursorY, 0);
            try {
                launcherView.dispatchTouchEvent(synth);
            } catch (Throwable t) {
                Log.e(TAG, "LAUNCHER_TOUCH_DISPATCH_ERROR (recovered without process crash)", t);
                try { launcherView.closeMenuImmediate(); } catch (Throwable ignored) { }
            } finally {
                synth.recycle();
            }
        }
        return true;
    }

    private void startMirrorReceiver() {
        stopMirrorReceiver();
        mirrorReceiver = new MirrorReceiver(new MirrorReceiver.Host() {
            @Override public void onPhoneConnectionChanged(final boolean connected) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (!connected) {
                            carAppOpen = false;
                            splitMode = false;
                            switcherSessions.onPhoneDisconnected();
                            clearSwitcherThumbs();
                            if (isQuickSwitcherOpen()) dismissQuickSwitcher();
                            if (carMediaShowing) {
                                carMediaShowing = false;
                                carMediaSong = ""; carMediaArtist = ""; carMediaAlbum = "";
                                carMediaArt = null;
                                carMediaState = com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;
                                AaMediaSourceService.clearCarMedia();
                                NowPlayingMidRenderer.clearCarMedia();
                                if (launcherView != null) {
                                    launcherView.setNowPlaying(lastMediaSong, lastMediaArtist, lastMediaAlbum, lastMediaArt, lastMediaState);
                                }
                            }
                        }
                        if (launcherView != null) launcherView.setPhoneConnected(connected);
                        if (connected) {
                            handler.postDelayed(new Runnable() {
                                @Override public void run() { maybeApplySmartResume(); }
                            }, 750L);
                        }
                    }
                });
            }
            @Override public boolean saveWallpaper(final int driver,byte[] data) {
                if(!WallpaperStore.save(AaOverlayService.this,driver,data)) return false;
                handler.post(new Runnable(){public void run(){
                    if(launcherView!=null) launcherView.photoSaved(driver);
                }});
                return true;
            }
            @Override public boolean saveWelcome(int style, byte[] data) { return WelcomeStore.save(AaOverlayService.this, style, data); }
            @Override public int appVersion() {
                try {
                    return CockpitLogic.mirrorVersion(getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
                } catch (Exception e) { return 0; }
            }
            @Override public void onLauncherConfigSync(final String json) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (launcherView == null) return;
                        launcherView.applySyncedJson(json);
                        int missing = launcherView.missingWelcome();
                        if (missing != 0 && mirrorReceiver != null) mirrorReceiver.askWelcome(missing);
                    }
                });
            }
            @Override public void onMirrorStart(final int width, final int height, final boolean fill,
                    final MirrorReceiver.SurfaceCallback callback) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        carAppOpen = mirrorReceiver != null && mirrorReceiver.isStandby(); // Screen Mirror has nothing to come back to
                        showMirrorLayer(width, height, fill, callback);
                    }
                });
            }
            @Override public void onMirrorStop(final boolean keepLauncherOpen) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        splitMode = false;
                        hideMirrorLayer();
                        if (keepLauncherOpen) showLauncherLayer();
                    }
                });
            }
            @Override public void onSplitToggle() {
                handler.post(new Runnable() {
                    @Override public void run() {
                        toggleSplit();
                        if (splitMode) {
                            String url = switcherSessions.activeAppUrl();
                            saveSmartResume(SmartResumeLogic.MODE_SPLIT, "", "", url);
                        }
                    }
                });
            }
            @Override public void onMediaMeta(final String json) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        try {
                            org.json.JSONObject obj = new org.json.JSONObject(json);
                            int st = obj.optInt("state", 0);
                            String title = obj.optString("title", "").trim();
                            String artist = obj.optString("artist", "").trim();
                            String album = obj.optString("album", "").trim();
                            String source = obj.optString("source", "Hackura").trim();
                            int duration = obj.optInt("duration", 0);
                            int position = obj.optInt("position", 0);
                            String artB64 = obj.optString("art", "").trim();
                            if (st == 0 || title.isEmpty()) {
                                if (carMediaShowing) {
                                    carMediaShowing = false;
                                    carMediaSong = ""; carMediaArtist = ""; carMediaAlbum = "";
                                    carMediaArt = null;
                                    carMediaState = com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;
                                    AaMediaSourceService.clearCarMedia();
                                    NowPlayingMidRenderer.clearCarMedia();
                                    if (launcherView != null) {
                                        launcherView.setNowPlaying(lastMediaSong, lastMediaArtist, lastMediaAlbum, lastMediaArt, lastMediaState);
                                    }
                                }
                                return;
                            }
                            Bitmap decodedArt = null;
                            if (!artB64.isEmpty() && artB64.length() <= 32768) {
                                try {
                                    byte[] rawArt = android.util.Base64.decode(artB64, android.util.Base64.DEFAULT);
                                    if (rawArt != null && rawArt.length > 0 && rawArt.length <= 24576) {
                                        BitmapFactory.Options o = new BitmapFactory.Options();
                                        o.inPreferredConfig = Bitmap.Config.RGB_565;
                                        decodedArt = BitmapFactory.decodeByteArray(rawArt, 0, rawArt.length, o);
                                    }
                                } catch (RuntimeException | OutOfMemoryError ignored) { decodedArt = null; }
                            } else if (title.equals(carMediaSong)) {
                                decodedArt = carMediaArt;
                            }
                            int mapped = st == 1
                                ? com.google.android.projection.protocol.MediaPlaybackStatus.PLAYING
                                : com.google.android.projection.protocol.MediaPlaybackStatus.PAUSED;
                            carMediaShowing = true;
                            carMediaSong = title;
                            carMediaArtist = artist.isEmpty() ? source : artist;
                            carMediaAlbum = album;
                            carMediaArt = decodedArt;
                            carMediaState = mapped;
                            AaMediaSourceService.carMedia(AaOverlayService.this, title, album, carMediaArtist, source, mapped, duration, position);
                            NowPlayingMidRenderer.updateCarMedia(title, album, carMediaArtist, source, mapped, duration, position, decodedArt);
                            if (launcherView != null) {
                                launcherView.setNowPlaying(carMediaSong, carMediaArtist, carMediaAlbum, carMediaArt, mapped);
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "CAR_MEDIA_PARSE_ERR " + e.getClass().getSimpleName());
                        }
                    }
                });
            }
            @Override public void onMirrorFormat(final int width, final int height) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        mirrorVideoW = width;
                        mirrorVideoH = height;
                        applyMirrorLayout();
                    }
                });
            }
            @Override public java.io.File otaStagingDir() {
                return VehicleOtaManager.otaDir(AaOverlayService.this);
            }
            @Override public String onOtaStaged(final java.io.File apkFile, String expectedSha256) {
                final VehicleOtaManager.ValidationResult vr = VehicleOtaManager.validateApk(
                    AaOverlayService.this, apkFile, expectedSha256, false);
                if (!vr.ok) {
                    apkFile.delete();
                    Log.w(TAG, "OTA_WIFI_REJECTED code=" + vr.code + " detail=" + vr.detail);
                    return "ERR:" + vr.detail;
                }
                Log.i(TAG, "OTA_WIFI_STAGED vCode=" + vr.versionCode + " vName=" + vr.versionName);
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (launcherView != null) launcherView.onOtaStaged(vr);
                        showLauncherToast("Update ready: " + vr.versionName + " (Cockpit Menu > System > Updates)");
                    }
                });
                return "OK:Verified " + vr.versionName + " on vehicle. Open Cockpit Menu > System > Updates > Install Update while parked.";
            }
            @Override public void onDiagCommand(final String json, final Object session) { // replies go only to the phone that asked
                final MirrorReceiver mr = mirrorReceiver;
                if (mr == null) return;
                new Thread(new Runnable() {
                    @Override public void run() {
                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                        try {
                            org.json.JSONObject req = new org.json.JSONObject(json == null ? "{}" : json);
                            String op = req.optString("op", "status").trim();
                            if (op.startsWith("community_")) {
                                try {
                                    String response;
                                    if ("community_log".equals(op)) {
                                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST);
                                        response = CommunityVehicle.log(AaOverlayService.this,req,session);
                                        mr.sendDiagMeta(response, session);
                                        return;
                                    }
                                    synchronized (CommunityVehicle.class) {
                                        if (mr != mirrorReceiver || !mr.currentSession(session)) return;
                                        response = CommunityVehicle.handle(AaOverlayService.this,req,session);
                                    }
                                    mr.sendDiagMeta(response, session);
                                }
                                catch (Exception rejected) { mr.sendDiagMeta("{\"op\":\"community_unknown\"}", session); }
                                return;
                            }
                            if ("status".equals(op)) {
                                mr.sendDiagMeta(DiagRecorder.statusJson(AaOverlayService.this), session);
                                return;
                            }
                            if ("clear".equals(op)) {
                                int deleted = DiagRecorder.clearStoredLogs(AaOverlayService.this);
                                String st = DiagRecorder.statusJson(AaOverlayService.this);
                                mr.sendDiagMeta("{\"op\":\"cleared\",\"deleted\":" + deleted + ",\"status\":" + st + "}", session);
                                return;
                            }
                            if ("download".equals(op)) {
                                String scope = req.optString("scope", "latest");
                                String target = req.optString("target", "");
                                synchronized (diagExportLock) {
                                if (!mr.isCurrent(session)) return; // that phone left while another export ran
                                java.io.File[] left = getCacheDir().listFiles();
                                if (left != null) for (java.io.File f : left)
                                    if (f.getName().startsWith("hackura-diag-") && f.getName().endsWith(".zip")) f.delete();
                                java.io.File outZip = java.io.File.createTempFile("hackura-diag-", ".zip", getCacheDir());
                                DiagRecorderLogic.ExportResult er = DiagRecorder.buildExport(
                                    AaOverlayService.this, scope, target, outZip);
                                if (!er.ok) {
                                    outZip.delete();
                                    mr.sendDiagMeta("{\"op\":\"download_err\",\"error\":" + DiagRecorderLogic.jsonStr(er.error) + "}", session);
                                    return;
                                }
                                String fileName = "hackura-diag-" + scope.replaceAll("[^a-zA-Z0-9_-]", "") + "-"
                                    + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".zip";
                                mr.sendDiagMeta("{\"op\":\"download_start\",\"fileName\":" + DiagRecorderLogic.jsonStr(fileName)
                                    + ",\"totalBytes\":" + er.zipBytes
                                    + ",\"fileCount\":" + er.fileCount
                                    + ",\"sha256\":" + DiagRecorderLogic.jsonStr(er.sha256) + "}", session);
                                java.io.BufferedInputStream in = null;
                                try {
                                    in = new java.io.BufferedInputStream(new java.io.FileInputStream(outZip), 32768);
                                    byte[] buf = new byte[32768];
                                    int n;
                                    while ((n = in.read(buf)) > 0) {
                                        if (!mr.sendDiagChunk(buf, 0, n, session)) return;
                                    }
                                    mr.sendDiagMeta("{\"op\":\"download_done\",\"fileName\":" + DiagRecorderLogic.jsonStr(fileName)
                                        + ",\"totalBytes\":" + er.zipBytes
                                        + ",\"sha256\":" + DiagRecorderLogic.jsonStr(er.sha256) + "}", session);
                                } finally {
                                    if (in != null) try { in.close(); } catch (java.io.IOException ignored) { }
                                    outZip.delete();
                                }
                                }
                            }
                        } catch (Throwable t) {
                            mr.sendDiagMeta("{\"op\":\"download_err\",\"error\":" + DiagRecorderLogic.jsonStr(t.getClass().getSimpleName()) + "}", session);
                        }
                    }
                }, "rdx-diag-wifi").start();
            }
        });
        DiagRecorder.startIfEnabled(this, "overlay");
        if(launcherView!=null) mirrorReceiver.setCastGain(launcherView.castGain());
        mirrorReceiver.start();
    }

    /** One diagnostic export at a time: two would share the connection and mix their pieces. */
    private final Object diagExportLock = new Object();

    private void stopMirrorReceiver() {
        MirrorReceiver mr = mirrorReceiver;
        mirrorReceiver = null;
        if (mr != null) mr.stop();
        if (carMediaShowing) {
            carMediaShowing = false;
            carMediaSong = ""; carMediaArtist = ""; carMediaAlbum = "";
            carMediaArt = null;
            carMediaState = com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;
            AaMediaSourceService.clearCarMedia();
            NowPlayingMidRenderer.clearCarMedia();
        }
        hideMirrorLayer();
    }

    private void showMirrorLayer(int width, int height, boolean fill, final MirrorReceiver.SurfaceCallback callback) {
        if (destroyed || container == null || testMode) {
            callback.onSurfaceReady(null);
            return;
        }
        hideMirrorLayer();
        mirrorVideoW = width;
        mirrorVideoH = height;
        mirrorFill = fill;

        FrameLayout layer = new FrameLayout(this);
        layer.setBackgroundColor(Color.BLACK);
        layer.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                if (splitOn()) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), CockpitLogic.AA_CARD_CORNER_RADIUS);
                } else {
                    outline.setRect(0, 0, view.getWidth(), view.getHeight());
                }
            }
        });
        layer.setClipToOutline(false);

        TextureView tv = new TextureView(this);
        tv.setOpaque(true);
        final boolean[] delivered = new boolean[] { false };
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                mirrorSurface = new Surface(st);
                applyMirrorLayout();
                if (!delivered[0]) { delivered[0] = true; callback.onSurfaceReady(mirrorSurface); }
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { applyMirrorLayout(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                if (mirrorSurface != null) { mirrorSurface.release(); mirrorSurface = null; }
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });

        layer.addView(tv, computeMirrorLayoutParams(width, height, fill));

        // Pure OEM look: no colored/red divider line between Android Auto and the streaming card;
        // Android Auto's native black card gutter provides the clean separation.
        View splitSeam = new View(this);
        splitSeam.setFocusable(false);
        splitSeam.setClickable(false);
        splitSeam.setBackgroundColor(Color.TRANSPARENT);
        splitSeam.setVisibility(View.GONE);
        layer.addView(splitSeam, new FrameLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.LEFT));

        View cursorView = new View(this) {
            private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                fillPaint.setStyle(Paint.Style.FILL);
                ringPaint.setStyle(Paint.Style.STROKE);
                ringPaint.setStrokeWidth(4f);
            }
            @Override protected void onDraw(Canvas canvas) {
                if (!mirrorCursorVisible) return;
                float r = mirrorCursorPressed ? 16f : 13f;
                fillPaint.setColor(mirrorCursorPressed ? pressedCursorColor(0xE6) : 0xE6FFFFFF);
                ringPaint.setColor(0xE60F172A);
                canvas.drawCircle(mirrorCursorX, mirrorCursorY, r, fillPaint);
                canvas.drawCircle(mirrorCursorX, mirrorCursorY, r, ringPaint);
            }
        };
        layer.addView(cursorView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Insert directly above AA textureView and launcherLayer so volumeHud stays on top.
        hideLauncherLayer();
        container.addView(layer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        layer.bringToFront();
        if (volumeHud != null) volumeHud.bringToFront();
        endWelcome("phone video");
        mirrorLayer = layer;
        mirrorTexture = tv;
        mirrorCursorView = cursorView;
        mirrorSplitSeam = splitSeam;
        mirrorBadge = null;
        mirrorBackHold.reset();
        mirrorScrollWheel.reset();
        mirrorCursorVisible = false;
        mirrorCursorPressed = false;
        handler.removeCallbacks(hideMirrorBadge);
        applySplit();
        if (homeToggle.minimized()) restoreOverlay("mirror");
        Log.i(TAG, "MIRROR_LAYER_SHOWN " + width + "x" + height + " fill=" + fill);
    }

    /** Adapts to how long this head unit really takes; one slow reading no longer slows the map for the whole drive. */
    static final NavMapCrop.Pace navMapPace = new NavMapCrop.Pace();
    private Bitmap navMapShot;
    private int[] navMapLast;
    private int navMapReads, navMapPushes;

    /** Cuts the area around the car from the Android Auto map for the cluster. Nothing is stored or sent anywhere. */
    static void captureNavMap(final Handler replyOn, final Runnable ready) {
        final AaOverlayService s = instance;
        if (s == null || s.handler == null) return;
        s.handler.post(new Runnable() { public void run() {
            if (s.destroyed || s.testMode || s.textureView == null || !s.surfaceReady || !s.textureView.isAvailable()) return;
            try {
                long before = SystemClock.elapsedRealtime();
                if (s.navMapShot == null) s.navMapShot = Bitmap.createBitmap(NavMapCrop.SHOT_W, NavMapCrop.SHOT_H, Bitmap.Config.ARGB_8888);
                s.textureView.getBitmap(s.navMapShot);
                navMapPace.took(SystemClock.elapsedRealtime() - before);
                if (++s.navMapReads % 60 == 0) Log.i("RDX.MID", "NAV_MAP_PACE readMs=" + navMapPace.averageMs()
                    + " everyMs=" + navMapPace.waitMs() + " reads=" + s.navMapReads + " pushes=" + s.navMapPushes);
                int[] gap = new int[NavMapCrop.GAP_W * NavMapCrop.SHOT_H];
                s.navMapShot.getPixels(gap, 0, NavMapCrop.GAP_W, NavMapCrop.GAP_X, 0, NavMapCrop.GAP_W, NavMapCrop.SHOT_H);
                int canvas = s.navMapShot.getPixel(NavMapCrop.SHOT_W - 1, NavMapCrop.SHOT_H / 2);
                int[] area = NavMapCrop.area(NavMapCrop.left(gap, canvas), HondaNavProviderService.liveNavMapShift, HondaNavProviderService.liveNavMapZoom);
                int side = area[2];
                int[] px = new int[side * side];
                s.navMapShot.getPixels(px, 0, side, area[0], area[1], side, side);
                if (NavMapCrop.blank(px)) return;
                boolean fresh = HondaNavProviderService.liveNavMap == null || NavMapCrop.changed(s.navMapLast, px);
                HondaNavProviderService.liveNavMapAt = SystemClock.elapsedRealtime();
                if (!fresh) return; // same picture (stopped car): the cluster keeps the one it has
                s.navMapLast = px;
                s.navMapPushes++;
                HondaNavProviderService.liveNavMap = Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888);
                replyOn.post(ready);
            } catch (RuntimeException | OutOfMemoryError e) {
                navMapPace.took(200L);
                Log.w("RDX.MID", "NAV_MAP_FAILED " + e.getClass().getSimpleName());
            }
        }});
    }

    private boolean splitOn() { return splitMode; }

    private void toggleSplit() {
        if (mirrorLayer == null) return;
        splitMode = !splitMode;
        applySplit();
    }

    /** Looks for Android Auto's cards in its own picture. True if they are not where we had them. */
    private boolean findCards() {
        if (textureView == null || !textureView.isAvailable()) return false;
        int[] argb = null;
        try {
            Bitmap shot = textureView.getBitmap(OVERLAY_W, 72);
            if (shot == null) return false;
            argb = new int[OVERLAY_W * 72];
            shot.getPixels(argb, 0, OVERLAY_W, 0, 0, OVERLAY_W, 72);
            shot.recycle();
        } catch (RuntimeException | OutOfMemoryError e) { Log.w(TAG, "SPLIT_CARDS_UNREADABLE " + e.getClass().getSimpleName()); }
        if (argb == null) return false;
        int[] found = CockpitLogic.aaCards(argb, OVERLAY_W, 72);
        if (found == null && CockpitLogic.isCieloEdgeToEdge(argb, OVERLAY_W, 72)) {
            found = CockpitLogic.AA_CIELO_CARDS;
            Log.i(TAG, "SPLIT_CARDS cielo edge-to-edge " + java.util.Arrays.toString(found));
        } else {
            Log.i(TAG, "SPLIT_CARDS " + (found == null ? "not found" : java.util.Arrays.toString(found)));
        }
        if (found == null) {
            maybeAutoDashboard(CockpitLogic.aaSingleCardLeft(argb, OVERLAY_W, 72));
            return false;
        }
        splitAutoStep = 2;
        boolean moved = false;
        for (int i = 0; i < 4; i++) moved |= Math.abs(found[i] - aaCards[i]) > 4;
        if (moved) aaCards = found;
        return moved;
    }

    /**
     * When split screen starts over a single full-width Android Auto app, ask Android Auto once to switch
     * to its 2-card dashboard: first via KEYCODE_HOME (layout-independent), then fallback to tapping the
     * bottom-left dashboard button in absolute mode if AA stayed in single-app view.
     */
    private void maybeAutoDashboard(int railEdge) {
        if (railEdge <= 0 || touchListener == null || splitAutoStep >= 2) return;
        final TouchListener tl = touchListener;
        if (splitAutoStep == 0) {
            splitAutoStep = 1;
            long now = SystemClock.uptimeMillis();
            Log.i(TAG, "SPLIT_AUTO_DASHBOARD step=home rail=" + railEdge);
            tl.onAaKey(KeyEvent.KEYCODE_HOME, true, now);
            handler.postDelayed(new Runnable() {
                public void run() { tl.onAaKey(KeyEvent.KEYCODE_HOME, false, SystemClock.uptimeMillis()); }
            }, 60);
            handler.removeCallbacks(checkCards);
            handler.postDelayed(checkCards, 600);
        } else if (splitAutoStep == 1) {
            splitAutoStep = 2;
            if (!absoluteMode()) return;
            int activeW = videoGeometry != null ? videoGeometry.activeWidth : VIDEO_W;
            int activeH = videoGeometry != null ? videoGeometry.activeHeight : VIDEO_H;
            final int fx = AbsoluteTouch.frameX(railEdge / 2f, activeW, AbsoluteTouch.FRAME_W);
            final int fy = touchFrameY(activeH * 0.90f, activeH);
            long now = SystemClock.uptimeMillis();
            Log.i(TAG, "SPLIT_AUTO_DASHBOARD step=tap rail=" + railEdge + " fx=" + fx + " fy=" + fy);
            tl.onAaTouchscreen(MotionEvent.ACTION_DOWN, fx, fy, now);
            handler.postDelayed(new Runnable() {
                public void run() { tl.onAaTouchscreen(MotionEvent.ACTION_UP, fx, fy, SystemClock.uptimeMillis()); }
            }, 60);
            handler.removeCallbacks(checkCards);
            handler.postDelayed(checkCards, 600);
        }
    }

    /** Places the video for the current choice. Android Auto is not moved, resized or reconnected. */
    private void applySplit() {
        boolean on = mirrorLayer != null && splitOn();
        boolean wasActive = splitActive;
        boolean entered = on && !wasActive;
        splitActive = on;
        syncTextureViewAlpha();
        if (!on || entered) splitAutoStep = 0;
        releaseAbsoluteTouch("split");
        mirrorTouch.reset();
        if (mirrorCursorPressed && mirrorReceiver != null) {
            int[] at = mirrorNormCoords();
            mirrorReceiver.sendTouch(MirrorReceiver.CTRL_TOUCH_UP, at[0], at[1]);
        }
        mirrorCursorPressed = false;
        padOnAa = false;
        if (touchCursor != null) touchCursor.setVisibility(View.INVISIBLE);
        scrollStrip.anyPane(on);
        handler.removeCallbacks(checkCards);
        if (mirrorLayer == null) {
            if (wasActive && mirrorReceiver != null) mirrorReceiver.sendSplit(false, 0);
            return;
        }
        if (on) {
            int[] rect = CockpitLogic.splitCardBounds(aaCards, launcherView != null && launcherView.splitSmall());
            splitX = rect[0];
            splitY = rect[1];
            splitW = rect[2];
            splitH = rect[3];
            splitEncW = rect[4];
            handler.postDelayed(checkCards, 300);
        } else {
            splitX = 0;
            splitY = 0;
            splitW = OVERLAY_W;
            splitH = OVERLAY_H;
            splitEncW = 0;
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            on ? splitW : ViewGroup.LayoutParams.MATCH_PARENT,
            on ? splitH : ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.TOP | Gravity.LEFT);
        lp.leftMargin = on ? splitX : 0;
        lp.topMargin = on ? splitY : 0;
        mirrorLayer.setLayoutParams(lp);
        mirrorLayer.setClipToOutline(on);
        mirrorLayer.invalidateOutline();
        if (mirrorSplitSeam != null) {
            mirrorSplitSeam.setVisibility(View.GONE);
        }
        applyMirrorLayout();
        mirrorCursorVisible = false;
        if (mirrorCursorView != null) mirrorCursorView.invalidate();
        if (mirrorReceiver != null) mirrorReceiver.sendSplit(on, on ? splitEncW : 0);
        Log.i(TAG, "SPLIT on=" + on + " x=" + splitX + " y=" + splitY + " w=" + splitW + " h=" + splitH + " encW=" + splitEncW);
    }

    /** Split screen: true when the pointer is over Android Auto. A press and the scroll strip stay on the active side. */
    private boolean onAaSide(MotionEvent event) {
        if (!splitOn()) return false;
        int a = event.getActionMasked();
        boolean down = a == MotionEvent.ACTION_DOWN;
        if (!padPressed && !ScrollStrip.isStrip(event.getX())
                && (down || a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE)) {
            float x = trackpadMode() ? trackpad.x() : event.getX() * OVERLAY_W / TOUCHPAD_X_MAX;
            boolean aa = x < splitX || x >= splitX + splitW;
            // Pressing rolls the finger a little: near the edge the press stays where the pointer was.
            boolean near = Math.min(Math.abs(x - splitX), Math.abs(x - splitX - splitW)) < 40f;
            if (aa != padOnAa && !(down && near)) {
                padOnAa = aa;
                if (aa) {
                    mirrorScrollWheel.reset();
                    mirrorCursorVisible = false;
                    if (mirrorCursorView != null) mirrorCursorView.invalidate();
                    if (!trackpadMode() && a == MotionEvent.ACTION_HOVER_MOVE && hoverContact.action(MotionEvent.ACTION_HOVER_ENTER) >= 0) aaHoverAs(event, MotionEvent.ACTION_DOWN);
                } else {
                    if (!trackpadMode()) {
                        hoverContact.action(MotionEvent.ACTION_HOVER_EXIT);
                        aaHoverAs(event, MotionEvent.ACTION_UP);
                    }
                    releaseAbsoluteTouch("split side");
                    absoluteTouch.reset(); // coming back, a quick tap must not land where the pointer was before
                    if (touchCursor != null) touchCursor.setVisibility(View.INVISIBLE);
                }
            }
        }
        return padOnAa;
    }

    private FrameLayout.LayoutParams computeMirrorLayoutParams(int w, int h, boolean fill) {
        if (splitOn() && w > 0 && h > 0) {
            // Fit inside the exact Coolwalk card height (splitH=692) & width (splitW) without stretching or bleeding.
            float scale = splitH / (float) h;
            if (!mirrorFill) scale = Math.min(scale, splitW / (float) w);
            mirrorDstW = Math.max(1, Math.round(w * scale));
            mirrorDstH = Math.max(1, Math.round(h * scale));
            mirrorDstX = Math.max(0, (splitW - mirrorDstW) / 2);
            mirrorDstY = Math.max(0, (splitH - mirrorDstH) / 2);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(mirrorDstW, mirrorDstH, Gravity.TOP | Gravity.LEFT);
            lp.leftMargin = mirrorDstX;
            lp.topMargin = mirrorDstY;
            return lp;
        }
        if (fill || w <= 0 || h <= 0) {
            mirrorDstX = 0; mirrorDstY = 0; mirrorDstW = OVERLAY_W; mirrorDstH = OVERLAY_H;
            return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        }
        float scale = Math.min((float) OVERLAY_W / w, (float) OVERLAY_H / h);
        int dstW = Math.max(1, Math.round(w * scale));
        int dstH = Math.max(1, Math.round(h * scale));
        mirrorDstX = (OVERLAY_W - dstW) / 2;
        mirrorDstY = (OVERLAY_H - dstH) / 2;
        mirrorDstW = dstW;
        mirrorDstH = dstH;
        return new FrameLayout.LayoutParams(dstW, dstH, Gravity.CENTER);
    }

    private boolean isMirrorScrollStrip(float rawX) {
        return ScrollStrip.isStrip(rawX); // always use the dedicated physical side touchpad (rawX >= 1500), never steal the main pad
    }

    private void updateMirrorCursorFromOverlay(float overlayX, float overlayY) {
        if (splitOn()) {
            float x = overlayX - splitX;
            float y = overlayY - splitY;
            mirrorCursorX = Math.max(mirrorDstX, Math.min(mirrorDstX + Math.min(mirrorDstW, splitW) - 1, x));
            mirrorCursorY = Math.max(mirrorDstY, Math.min(mirrorDstY + Math.min(mirrorDstH, splitH) - 1, y));
        } else {
            mirrorCursorX = Math.max(mirrorDstX, Math.min(mirrorDstX + mirrorDstW - 1, overlayX));
            mirrorCursorY = Math.max(mirrorDstY, Math.min(mirrorDstY + mirrorDstH - 1, overlayY));
        }
        mirrorCursorVisible = true;
        if (mirrorCursorView != null) mirrorCursorView.invalidate();
        handler.removeCallbacks(hideMirrorCursor);
        handler.postDelayed(hideMirrorCursor, launcherView != null ? launcherView.cursorDelay() : 3500);
    }

    private void updateMirrorCursorFromPad(float rawX, float rawY) {
        float nx = Math.max(0f, Math.min(1f, rawX / TOUCHPAD_X_MAX));
        float ny = Math.max(0f, Math.min(1f, rawY / TOUCHPAD_Y_MAX));
        float ox = nx * OVERLAY_W;
        float oy = ny * OVERLAY_H;
        trackpad.setPosition(ox, oy);
        if (splitOn()) {
            updateMirrorCursorFromOverlay(ox, oy);
        } else {
            mirrorCursorX = mirrorDstX + nx * mirrorDstW;
            mirrorCursorY = mirrorDstY + ny * mirrorDstH;
            mirrorCursorVisible = true;
            if (mirrorCursorView != null) mirrorCursorView.invalidate();
            handler.removeCallbacks(hideMirrorCursor);
            handler.postDelayed(hideMirrorCursor, launcherView != null ? launcherView.cursorDelay() : 3500);
        }
    }

    private int[] mirrorNormCoords() {
        float nx = mirrorDstW > 0 ? (mirrorCursorX - mirrorDstX) / (float) mirrorDstW : 0.5f;
        float ny = mirrorDstH > 0 ? (mirrorCursorY - mirrorDstY) / (float) mirrorDstH : 0.5f;
        int ix = Math.max(0, Math.min(10000, Math.round(nx * 10000f)));
        int iy = Math.max(0, Math.min(10000, Math.round(ny * 10000f)));
        return new int[] { ix, iy };
    }

    private boolean handleMirrorHover(MotionEvent event) {
        int a = event.getActionMasked();
        float rawX = event.getX();
        float rawY = event.getY();
        if (a == MotionEvent.ACTION_HOVER_EXIT) {
            mirrorScrollWheel.reset();
            if (scrollStrip.active()) scrollStrip.leave();
            if (trackpadMode()) trackpad.lift();
            if (padOnAa) aaHover(event);
            return true;
        }
        if (isMirrorScrollStrip(rawX)) {
            if (splitOn() && padOnAa) { aaHover(event); return true; }
            if (a == MotionEvent.ACTION_HOVER_ENTER) mirrorScrollWheel.reset();
            int dy = mirrorScrollWheel.move(rawY);
            if (dy != 0 && mirrorReceiver != null) mirrorReceiver.sendScroll(dy);
            return true;
        }
        mirrorScrollWheel.reset();
        if (scrollStrip.active()) scrollStrip.leave();
        if (trackpadMode()) {
            if (a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE) {
                trackpad.bounds(OVERLAY_W, OVERLAY_H);
                if (a == MotionEvent.ACTION_HOVER_ENTER) trackpad.lift();
                trackpad.move(rawX, rawY, padResponse());
            }
            if (onAaSide(event)) {
                applyTrackpadToAa(SystemClock.uptimeMillis());
                return true;
            }
            updateMirrorCursorFromOverlay(trackpad.x(), trackpad.y());
            return true;
        }
        if (onAaSide(event)) { aaHover(event); return true; }
        if (a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE) {
            float ox = Math.max(0f, Math.min(1f, rawX / TOUCHPAD_X_MAX)) * OVERLAY_W;
            float oy = Math.max(0f, Math.min(1f, rawY / TOUCHPAD_Y_MAX)) * OVERLAY_H;
            lastMirrorHoverMs = event.getEventTime();
            mirrorTouch.hover(ox, oy, lastMirrorHoverMs);
            trackpad.setPosition(mirrorTouch.x(), mirrorTouch.y());
            updateMirrorCursorFromOverlay(mirrorTouch.x(), mirrorTouch.y());
        }
        return true;
    }

    private boolean handleMirrorTouch(MotionEvent event) {
        int a = event.getActionMasked();
        boolean lifted = a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL;
        float rawX = event.getX();
        float rawY = event.getY();
        if (isMirrorScrollStrip(rawX)) {
            if (splitOn() && padOnAa) return aaPress(event);
            if (a == MotionEvent.ACTION_DOWN) {
                mirrorScrollWheel.reset();
                mirrorScrollWheel.move(rawY);
            } else if (a == MotionEvent.ACTION_MOVE) {
                int dy = mirrorScrollWheel.move(rawY);
                if (dy != 0 && mirrorReceiver != null) mirrorReceiver.sendScroll(dy);
            } else if (lifted) {
                mirrorScrollWheel.reset();
            }
            return true;
        }
        if (scrollStrip.active()) scrollStrip.leave();
        boolean aa = onAaSide(event);
        if (a == MotionEvent.ACTION_DOWN) padPressed = true;
        else if (lifted) padPressed = false;
        if (aa) {
            if (lifted) handler.postDelayed(checkCards, 1200); // the tap may have changed Android Auto's layout
            return aaPress(event);
        }
        if (trackpadMode()) {
            trackpad.bounds(OVERLAY_W, OVERLAY_H);
            if (a == MotionEvent.ACTION_DOWN) trackpad.pressDown(rawX, rawY);
            else if (a == MotionEvent.ACTION_MOVE) trackpad.move(rawX, rawY, padResponse());
            else if (lifted) trackpad.pressUp();
            updateMirrorCursorFromOverlay(trackpad.x(), trackpad.y());
            int[] norm = mirrorNormCoords();
            if (a == MotionEvent.ACTION_DOWN) {
                mirrorCursorPressed = true;
                if (mirrorCursorView != null) mirrorCursorView.invalidate();
                if (mirrorReceiver != null) mirrorReceiver.sendTouch(MirrorReceiver.CTRL_TOUCH_DOWN, norm[0], norm[1]);
            } else if (a == MotionEvent.ACTION_MOVE) {
                if (trackpad.isDragging() && mirrorReceiver != null) {
                    mirrorReceiver.sendTouch(MirrorReceiver.CTRL_TOUCH_MOVE, norm[0], norm[1]);
                }
            } else if (lifted) {
                mirrorCursorPressed = false;
                if (mirrorCursorView != null) mirrorCursorView.invalidate();
                if (mirrorReceiver != null) mirrorReceiver.sendTouch(MirrorReceiver.CTRL_TOUCH_UP, norm[0], norm[1]);
            }
            return true;
        }
        // Direct mode: use Steady Cursor (150ms aim freeze + 50px drag threshold) so mechanical
        // Acura touchpad presses register crisp 1-tap YouTube clicks instead of accidental drags.
        // If the user taps cold without hovering (>400ms since last hover), snap immediately to the tap point.
        float ox = Math.max(0f, Math.min(1f, rawX / TOUCHPAD_X_MAX)) * OVERLAY_W;
        float oy = Math.max(0f, Math.min(1f, rawY / TOUCHPAD_Y_MAX)) * OVERLAY_H;
        long evTime = event.getEventTime();
        if (a == MotionEvent.ACTION_DOWN && (!mirrorTouch.hasPosition() || evTime - lastMirrorHoverMs > 400L)) {
            mirrorTouch.reset();
            mirrorTouch.hover(ox, oy, evTime);
        } else if (!mirrorTouch.hasPosition() || a == MotionEvent.ACTION_MOVE) {
            mirrorTouch.hover(ox, oy, evTime);
        }
        int mapped = mirrorTouch.press(a, evTime);
        if (mirrorTouch.hasPosition()) {
            trackpad.setPosition(mirrorTouch.x(), mirrorTouch.y());
            updateMirrorCursorFromOverlay(mirrorTouch.x(), mirrorTouch.y());
        }
        int[] norm = mirrorNormCoords();
        if (mapped == MotionEvent.ACTION_DOWN) {
            mirrorCursorPressed = true;
            if (mirrorCursorView != null) mirrorCursorView.invalidate();
            if (mirrorReceiver != null) mirrorReceiver.sendTouch(MirrorReceiver.CTRL_TOUCH_DOWN, norm[0], norm[1]);
        } else if (mapped == MotionEvent.ACTION_MOVE) {
            if (mirrorReceiver != null) mirrorReceiver.sendTouch(MirrorReceiver.CTRL_TOUCH_MOVE, norm[0], norm[1]);
        } else if (mapped == MotionEvent.ACTION_UP) {
            mirrorCursorPressed = false;
            if (mirrorCursorView != null) mirrorCursorView.invalidate();
            if (mirrorReceiver != null) mirrorReceiver.sendTouch(MirrorReceiver.CTRL_TOUCH_UP, norm[0], norm[1]);
        } else if (lifted && mirrorCursorPressed) {
            mirrorCursorPressed = false;
            if (mirrorCursorView != null) mirrorCursorView.invalidate();
        }
        return true;
    }

    private void applyMirrorLayout() {
        if (mirrorTexture == null || mirrorVideoW <= 0 || mirrorVideoH <= 0) return;
        mirrorTexture.setLayoutParams(computeMirrorLayoutParams(mirrorVideoW, mirrorVideoH, mirrorFill));
    }

    private void hideMirrorLayer() {
        padPressed = false;
        mirrorTouch.reset();
        handler.removeCallbacks(hideMirrorBadge);
        handler.removeCallbacks(hideMirrorCursor);
        mirrorBadge = null;
        mirrorCursorView = null;
        mirrorSplitSeam = null;
        mirrorCursorVisible = false;
        mirrorCursorPressed = false;
        mirrorScrollWheel.reset();
        mirrorBackHold.reset();
        if (mirrorLayer != null && container != null) {
            try { container.removeView(mirrorLayer); } catch (Exception ignored) { }
        }
        mirrorLayer = null;
        mirrorTexture = null;
        applySplit();
        if (mirrorSurface != null) {
            try { mirrorSurface.release(); } catch (Exception ignored) { }
            mirrorSurface = null;
        }
    }

    private void removeOverlay() {
        handler.removeCallbacks(windowSidePanelHoldFire);
        windowSidePanel.reset();
        windowSidePanelConsumedDown = false;
        stopMirrorReceiver();
        teardownLauncherLayer();
        releaseAbsoluteTouch("teardown");
        absoluteTouch.reset();
        mirrorTouch.reset();
        touchCursor = null;
        if (homeReceiverRegistered) {
            try { unregisterReceiver(homeReceiver); } catch (IllegalArgumentException ignored) { }
            try { unregisterReceiver(seatReceiver); } catch (IllegalArgumentException ignored) { }
            handler.removeCallbacks(seatPopupLost);
            seatPopups = 0;
            homeReceiverRegistered = false;
        }
        if(volumeReceiverRegistered){
            try{unregisterReceiver(volumeReceiver);}catch(IllegalArgumentException ignored){}
            volumeReceiverRegistered=false;
        }
        volumeFeedback.reset();
        if(volumeHud!=null)volumeHud.animate().cancel();
        volumeHud=null;
        removeRestoreButton();
        restoreButton = null; // overlay teardown: drop the reference even if removal failed
        homeToggle.reset();
        oemYield.reset();
        backHold.reset();
        overlayParams = null;
        mediaButtons.reset();
        nightKeyDown = -1;
        if(focusCapture!=null){focusCapture.close();focusCapture=null;}
        sendSelectTransition(selectPress.action(MotionEvent.ACTION_CANCEL),android.os.SystemClock.uptimeMillis());
        handler.removeCallbacksAndMessages(null);
        surfaceReady = false;
        projection = null;
        videoGeometry = null;
        decodedWidth = decodedHeight = 0;
        if (container != null) {
            try {
                wm.removeView(container);
            } catch (Exception ignored) { }
            container = null;
            textureView = null;
            diagnosticView = null;
            Log.i(TAG, "Overlay removed");
        }
        if (videoSurface != null) {
            videoSurface.release();
            videoSurface = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        removeOverlay();
        instance = null;
        Log.i(TAG, "AaOverlayService destroyed");
        super.onDestroy();
    }
}
