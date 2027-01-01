package com.rdx.fullscreen.usbhelper;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Luxury 1920x720 Automotive Cockpit Launcher (BMW iDrive / Mercedes MBUX / Acura Precision inspired)
 * rendered natively inside Hackura's overlay at 60fps with zero video bandwidth while browsing.
 *
 * Features:
 * - Procedural high-craft ambient wallpaper per theme (cached in a single Bitmap for instant GPU blits).
 * - Asymmetric luxury cockpit split: Left Hero Clock + Live Car IP/Status + Native Cockpit Menu,
 *   Right Frosted-Glass App Stage with live touchpad hover focus illumination.
 * - Built-in In-Car Cockpit Menu: switch ambient themes/wallpapers, toggle boot mode, and inspect
 *   live RDX network IPs right from the car without touching the phone.
 * - 30+ custom Canvas vector icons for popular streaming, music, and web apps.
 */
public final class CarLauncherView extends FrameLayout {
    private static final String TAG = "RDX.LAUNCHER";
    private static final String PREFS = "hackura_launcher_prefs";
    private static final String KEY_CONFIG_JSON = "launcher_config_json";
    private static final String KEY_LOCAL_THEME = "local_theme_override";
    private static final String KEY_LOCAL_BOOT_LAUNCHER = "local_boot_launcher";
    private static final String KEY_SAFETY_ACCEPTED = "safety_disclaimer_v1_accepted";

    public static final String ACTION_ANDROID_AUTO = "action://android-auto";

    public interface Listener {
        void onSelectAndroidAuto();
        void onSelectApp(AppItem app);
        void onOpenSettings();
        boolean receivePhoto(int driver);
        String onRetryCast();
        void onCastGain(float gain);
        void onSplitChanged();
        void onMediaKey(int keyCode);
        void onOpenQuickSwitcher();
        boolean isVehicleMoving();
    }

    public static final class AppItem {
        public final String id;
        public final String name;
        public final String subtitle;
        public final String url;
        public final String icon;
        public final int color;
        public final boolean desktop;

        public AppItem(String id, String name, String subtitle, String url, String icon, int color, boolean desktop) {
            this.id = id;
            this.name = name;
            this.subtitle = subtitle;
            this.url = url;
            this.icon = icon;
            this.color = color;
            this.desktop = desktop;
        }
    }

    public static final class ThemeSpec {
        public final String id;
        public final String label;
        public final int bgBase;
        public final int bgMid;
        public final int glowPrimary;
        public final int glowSecondary;
        public final int cardGlass;
        public final int accent;
        public final int border;
        public final int subtitle;

        ThemeSpec(String id, String label, int bgBase, int bgMid, int glowPrimary, int glowSecondary,
                  int cardGlass, int accent, int border, int subtitle) {
            this.id = id;
            this.label = label;
            this.bgBase = bgBase;
            this.bgMid = bgMid;
            this.glowPrimary = glowPrimary;
            this.glowSecondary = glowSecondary;
            this.cardGlass = cardGlass;
            this.accent = accent;
            this.border = border;
            this.subtitle = subtitle;
        }
    }

    public static final String[] THEME_ORDER = new String[] {
        "acura_precision", "midnight_blue", "emerald_carbon", "amber_sport", "stealth_mono"
    };

    private final Listener listener;
    private final Handler clockHandler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("h:mm", Locale.US);
    private final SimpleDateFormat amPmFmt = new SimpleDateFormat("a", Locale.US);
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE  \u00B7  MMM d", Locale.US);

    private CockpitWallpaperView wallpaperView;
    private LinearLayout splitRow;
    private LinearLayout leftPanel;
    private LinearLayout clockZone;
    private LinearLayout rightStage;
    private View leftDivider;
    private TextView brandTitle;
    private TextView phonePill;
    private View greetingDot;
    private TextView greetingView;
    private View sportAccentBar;
    private TextView clockView;
    private TextView amPmView;
    private TextView dateView;
    private LinearLayout stackedClockRow;
    private TextView stackedHourView;
    private TextView stackedMinView;
    private TextView stackedAmPmView;
    private TextView stackedDayView;
    private TextView stackedDateView;
    private LinearLayout gtClockRow;
    private TextView gtHourPod;
    private TextView gtColonView;
    private TextView gtMinPod;
    private TextView gtAmPmView;
    private View horizonBar;
    private LinearLayout nowPlayingCard;
    private RoundedArtView npArtView;
    private TextView npKickerView;
    private TextView npTitleView;
    private TextView npArtistView;
    private final ArtBackdrop npBackdrop = new ArtBackdrop();
    private MediaControlView npPrevBtn;
    private MediaControlView npPlayPauseBtn;
    private MediaControlView npNextBtn;
    private FrameLayout npProgressTrack;
    private View npProgressFill;
    private LinearLayout analogRow;
    private TextView analogDayView;
    private TextView analogDateView;
    private TextView analogMiniTimeView;
    private LinearLayout quickDriveCard;
    private TextView qdDotView;
    private TextView qdStatusView;
    private TextView qdDriverPill;
    private TextView qdAaBtn;
    private LinearLayout tripTimerCard;
    private TextView tripKickerView;
    private TextView tripTimeView;
    private TextView tripDotView;
    private TextView tripStatusView;
    private TextView tripResetBtn;
    private LinearLayout statusCard;
    private TextView statusDotView;
    private TextView statusMainView;
    private TextView ipInfoView;
    private LinearLayout speedCard;
    private TextView speedKickerView;
    private TextView speedValueView;
    private TextView speedUnitBtn;
    private TextView speedMetaView;
    private boolean speedGpsActive = false;
    private boolean speedHasFix = false;
    private float speedMps = 0f;
    private float speedBearing = Float.NaN;
    private TextView menuBtn;
    private TextView quickThemeBtn;
    private TextView quickActionsBtn;
    private TextView sportShortcutBtn;
    private TextView updateReadyPill;

    private TextView stageHeaderLabel;
    private LinearLayout pageNavRow;
    private TextView pagePrevBtn;
    private LinearLayout pageDotsRow;
    private TextView pageNextBtn;
    private HorizontalScrollView cardsScroll;
    private LinearLayout cardsContainer;
    private static final int STAGE_PAGE_STEP = CockpitLogic.STAGE_WIDTH + CockpitLogic.STAGE_GAP;
    private int currentStagePage = 0;
    private int totalStagePages = 1;
    private int lastMenuSection = -1;
    private boolean scrollToAppPanelsOnOpen = false;

    private String npSong = "";
    private String npArtist = "";
    private String npAlbum = "";
    private Bitmap npArt = null;
    private int npState = com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;
    private boolean menuClosing = false;

    private FrameLayout menuOverlay;
    private LinearLayout menuSheet;
    private android.widget.ScrollView menuPanelScroll;
    private LinearLayout menuThemeRow;
    private FrameLayout settingsOverlay;
    private HackuraSettingsView settingsView;
    private FrameLayout sportOverlay;
    private SportCockpitView sportView;
    private FrameLayout safetyOverlay;
    private LinearLayout safetyCard;

    private final List<GlassCardView> renderedCards = new ArrayList<GlassCardView>();
    private GlassCardView hoveredCard = null;
    private final int[] tmpLoc = new int[2];

    /** pickedTheme is the driver's own color; theme is what is on screen (Match Drive Mode can replace it). */
    private ThemeSpec pickedTheme = themeForId("acura_precision");
    private ThemeSpec theme = pickedTheme;
    private final Runnable driveModeChanged = new Runnable() { @Override public void run() {
        clockHandler.post(new Runnable() { @Override public void run() {
            if (disposed || setting("ids_theme_sync", 1) != 2 || shownTheme().id.equals(theme.id)) return;
            applyThemeAndApps();
            updateNowPlayingAndStatus();
            if (isMenuOpen()) refreshMenuContent();
        } });
    } };
    private boolean startInLauncher = true;
    private int syncedEntranceAnim = 2; // 0=Instant, 1=Fade, 2=Glide, 3=Zoom, 4=Cascade, 5=Horizon
    private final String[] driverNames = new String[] { "", "", "" };
    private boolean phoneConnected = false;
    private long tripStartMs = android.os.SystemClock.elapsedRealtime();
    private final List<AppItem> apps = new ArrayList<AppItem>();

    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            if (clockPaused) return;
            updateClockAndNetwork();
            long delay = (widgetMode() == 1 && !hasActiveMediaTrack()) ? 1000L : 10000L;
            clockHandler.postDelayed(this, delay);
        }
    };
    private boolean clockPaused = false;

    /** Pauses periodic clock/network UI wakes while the launcher is occluded by fullscreen Android Auto or minimized. */
    public void setClockPaused(boolean paused) {
        if (clockPaused == paused) return;
        clockPaused = paused;
        clockHandler.removeCallbacks(clockTick);
        if (!paused) {
            clockHandler.post(clockTick);
        }
    }

    public CarLauncherView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        loadSavedConfig();
        theme = shownTheme();
        TelemetryBus.driveModeChanged = driveModeChanged;
        buildUi();
        applyThemeAndApps();
    }

    public boolean shouldStartInLauncher() {
        return startInLauncher;
    }

    /** Scrolls the active fullscreen Cockpit Menu or Hackura Settings pane via the Acura right-side scroll strip. */
    public void onSideStripScroll(int dy) {
        if (dy == 0) return;
        if (newsOverlay != null && newsPanelScroll != null) {
            newsPanelScroll.smoothScrollBy(0, dy);
        } else if (settingsOverlay != null && settingsOverlay.getVisibility() == View.VISIBLE && settingsView != null) {
            settingsView.scrollByDelta(dy);
        } else if (menuOverlay != null && menuOverlay.getVisibility() == View.VISIBLE && menuPanelScroll != null) {
            menuPanelScroll.smoothScrollBy(0, dy);
        }
    }

    // Black out this launcher only. Never change the OEM panel, camera or audio state.
    private View sleepShade;
    boolean wakeScreen() {
        if (sleepShade == null) return false;
        removeView(sleepShade);
        sleepShade = null;
        if (isShown()) setClockPaused(false);
        return true;
    }
    private void sleepScreen() {
        closeQuickActions();
        if (sleepShade != null || isMenuOpen()) return;
        sleepShade = new View(getContext());
        sleepShade.setBackgroundColor(Color.BLACK);
        sleepShade.setContentDescription("Wake screen");
        sleepShade.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { wakeScreen(); }
        });
        addView(sleepShade, new FrameLayout.LayoutParams(-1,-1));
        setClockPaused(true);
    }
    public boolean isMenuOpen() {
        return (sportOverlay != null && sportOverlay.getVisibility() == View.VISIBLE)
            || (settingsOverlay != null && settingsOverlay.getVisibility() == View.VISIBLE)
            || (menuOverlay != null && menuOverlay.getVisibility() == View.VISIBLE && !menuClosing)
            || newsOverlay != null || coachOverlay != null || quickActionsOverlay != null
            || (safetyOverlay != null && safetyOverlay.getVisibility() == View.VISIBLE);
    }

    private int syncedWelcome = CockpitLogic.WELCOME_PRECISION;
    /** Empty: the RDX that ships with the app. Otherwise a pack the phone sends once. */
    private String syncedWelcomeCar = "";
    private int syncedWelcomeRev;

    /** Effective welcome style (local in-car choice if set, else synced/cached phone preference). */
    int welcomeMode() {
        if (prefs.contains(key("welcome_mode"))) {
            return CockpitLogic.normalizeWelcome(setting("welcome_mode", syncedWelcome));
        }
        return CockpitLogic.normalizeWelcome(syncedWelcome);
    }

    /** Lightweight cached check usable before any View is inflated (e.g. cold boot / ignition wake with no phone). */
    static boolean hasWelcomeEnabledCached(Context c) {
        if (c == null) return false;
        try {
            SharedPreferences sp = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            int d = sp.getInt("driver", 0);
            String localKey = CockpitLogic.key(d, "welcome_mode");
            if (sp.contains(localKey)) {
                return CockpitLogic.normalizeWelcome(sp.getInt(localKey, CockpitLogic.WELCOME_PRECISION)) != CockpitLogic.WELCOME_OFF;
            }
            return CockpitLogic.normalizeWelcome(sp.getInt("welcome_cached_mode", CockpitLogic.WELCOME_PRECISION)) != CockpitLogic.WELCOME_OFF;
        } catch (Exception e) {
            return true;
        }
    }

    /** Style whose animation has to be asked from the phone, or 0. */
    int missingWelcome() {
        int mode = welcomeMode();
        return mode == CockpitLogic.WELCOME_OFF || syncedWelcomeCar.isEmpty()
            || WelcomeStore.has(getContext(), mode, syncedWelcomeCar, syncedWelcomeRev) ? 0 : mode;
    }

    /** The welcome animation if this is a genuine new ignition cycle, or null. Counts as played on first frame. */
    WelcomeLayer welcomeIfDue(boolean moving, final Runnable onDoneCallback) {
        int mode = welcomeMode();
        String id = "";
        try {
            java.io.BufferedReader in = new java.io.BufferedReader(new java.io.FileReader("/proc/sys/kernel/random/boot_id"));
            try { id = in.readLine(); } finally { in.close(); }
        } catch (java.io.IOException ignored) { }
        final String boot = id == null ? "" : id;
        String playedBoot = prefs.getString("welcome_boot", "");
        long now = android.os.SystemClock.elapsedRealtime(), playedAt = boot.equals(playedBoot) ? prefs.getLong("welcome_at", 0L) : 0L;
        long pause = Math.max(now - playedAt, System.currentTimeMillis() - prefs.getLong("welcome_wall", 0L));
        boolean due = CockpitLogic.welcomeDue(mode, boot, playedBoot, playedAt, CarStart.at(), pause, moving);
        Log.i(TAG, "WELCOME due=" + due + " mode=" + mode + " car=" + (syncedWelcomeCar.isEmpty() ? "rdx-builtin" : syncedWelcomeCar)
            + " moving=" + moving + " by=" + CarStart.reason());
        if (!due) {
            welcomeNote(mode == CockpitLogic.WELCOME_OFF ? "off" : moving ? "skipped, car moving" : "already played this ignition cycle");
            return null;
        }
        welcomeNote("starting (" + CarStart.reason() + ")");
        // First-time installs (no vehicle model/color selected yet) play the vehicle-neutral Hackura Precision intro.
        // Once a vehicle & color is selected and cached in WelcomeStore, play that personalized 3D pack automatically.
        WelcomePack pack = null;
        if (!syncedWelcomeCar.isEmpty()) {
            WelcomePack cached = WelcomeStore.load(getContext(), mode);
            if (cached != null && cached.id.equals(syncedWelcomeCar)) {
                pack = cached;
            }
        }
        return new WelcomeLayer(getContext(), mode, pack, ownerName(), theme.accent) {
            @Override void onFirstFrame() {
                prefs.edit().putString("welcome_boot", boot).putLong("welcome_at", android.os.SystemClock.elapsedRealtime())
                    .putLong("welcome_wall", System.currentTimeMillis()).apply();
                welcomeNote("played (" + CarStart.reason() + ")");
            }
            @Override void onFailed(String why) { welcomeNote("failed, " + why); }
            @Override void onDone(String why) {
                if (onDoneCallback != null) post(onDoneCallback);
            }
        };
    }

    /** Last result, shown in About: the car keeps no log the driver can read. */
    void welcomeNote(String result) {
        prefs.edit().putString("welcome_note", new java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US).format(new java.util.Date()) + ": " + result).apply();
    }

    public int entranceMode() {
        return CockpitLogic.normalizeEntrance(setting("entrance", syncedEntranceAnim));
    }

    public int clockStyle() {
        if (prefs.contains(key("clock_style"))) {
            return CockpitLogic.normalizeClockStyle(setting("clock_style", 0));
        }
        return setting("analog", 0) == 1 ? 1 : 0;
    }

    /** 0 = Fixed (classic 4x2), 1 = Adaptive (dynamic 1..6 per page). */
    int layoutMode() {
        return CockpitLogic.normalizeLayoutMode(setting("layout_mode", CockpitLogic.LAYOUT_FIXED));
    }

    public boolean smartResumeEnabled() {
        return setting("smart_resume", 1) == 1;
    }

    public void saveSmartResumeSnapshot(String json) {
        prefs.edit().putString(key("smart_resume_snap"), json == null ? "" : json).apply();
    }

    public String loadSmartResumeSnapshot() {
        return prefs.getString(key("smart_resume_snap"), "");
    }

    private List<String> orderedAppIds() {
        List<AppItem> all = arranged(true);
        List<String> out = new ArrayList<String>(all.size());
        for (int i = 0; i < all.size(); i++) out.add(all.get(i).id);
        return out;
    }

    int activeLayoutPreset() {
        return CockpitLogic.detectPreset(layoutMode(), widgetMode(), ids("hidden"), orderedAppIds());
    }

    private void applyLayoutPreset(int preset) {
        CockpitLogic.PresetSpec spec = CockpitLogic.presetSpec(preset);
        java.util.Set<String> hidden = CockpitLogic.hiddenForPreset(spec.id, orderedAppIds());
        prefs.edit()
            .putInt(key("layout_mode"), spec.layoutMode)
            .putInt(key("widget"), spec.widgetMode)
            .putStringSet(key("hidden"), new java.util.HashSet<String>(hidden))
            .putInt(key("layout_preset"), spec.id)
            .apply();
        currentStagePage = 0;
        applyThemeAndApps();
    }

    int sidePanelButtonMode() {
        return QuickSwitcherLogic.normalizeMode(setting("side_btn_mode", QuickSwitcherLogic.MODE_HYBRID));
    }

    long quickSwitcherTimeoutMs() {
        return QuickSwitcherLogic.timeoutMs(setting("switcher_timeout", QuickSwitcherLogic.TIMEOUT_8S));
    }

    boolean quickSwitcherThumbsEnabled() {
        return setting("switcher_thumbs", 1) == 1;
    }

    int quickSwitcherOrderMode() {
        return QuickSwitcherLogic.normalizeOrder(setting("switcher_order", QuickSwitcherLogic.ORDER_RECENT));
    }

    ThemeSpec currentTheme() {
        return theme;
    }

    /** 0 = clock and music panel on the left, 1 = on the right (saved per driver). */
    public int panelSide() {
        return setting("side", 0) == 1 ? 1 : 0;
    }

    /** The video takes Android Auto's small card instead of the large one when in split screen. */
    boolean splitSmall() { return setting("split_small", 0) == 1; }

    /** With a song on, the clock moves to the top and the music card gets the remaining height. */
    private void setMusicExpanded(boolean expanded) {
        if (clockZone == null || nowPlayingCard == null) return;
        LinearLayout.LayoutParams clk = (LinearLayout.LayoutParams) clockZone.getLayoutParams();
        if ((clk.weight == 0f) == expanded) return;
        clk.weight = expanded ? 0f : 1f;
        clk.height = expanded ? ViewGroup.LayoutParams.WRAP_CONTENT : 0;
        clockZone.setLayoutParams(clk);
        LinearLayout.LayoutParams card = (LinearLayout.LayoutParams) nowPlayingCard.getLayoutParams();
        card.weight = expanded ? 1f : 0f;
        card.height = expanded ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
        nowPlayingCard.setLayoutParams(card);
    }

    private void applyPanelSide() {
        int want = panelSide() == 1 ? 2 : 0;
        if (splitRow == null || splitRow.indexOfChild(leftPanel) == want) return;
        View first = want == 2 ? rightStage : leftPanel;
        View last = want == 2 ? leftPanel : rightStage;
        splitRow.removeAllViews();
        splitRow.addView(first);
        splitRow.addView(leftDivider);
        splitRow.addView(last);
    }

    public int widgetMode() {
        return CockpitLogic.normalizeWidgetMode(setting("widget", 0));
    }

    private boolean hasActiveMediaTrack() {
        return !npSong.isEmpty()
            && npState != com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;
    }

    public boolean smoothTransitions() {
        return entranceMode() != 0;
    }

    /** Name of the connected phone's owner; "" until a phone sends one. */
    public String ownerName() {
        return CockpitLogic.ownerName(driverNames);
    }

    /** Plays the selected luxury entrance animation whenever Precision Launcher becomes visible. */
    public void playEntranceAnimation() {
        int mode = entranceMode();
        animate().cancel();
        if (leftPanel != null) leftPanel.animate().cancel();
        if (rightStage != null) rightStage.animate().cancel();
        if (horizonBar != null) { horizonBar.animate().cancel(); horizonBar.setScaleX(1f); }
        for (int i = 0; i < renderedCards.size(); i++) {
            GlassCardView c = renderedCards.get(i);
            c.animate().cancel();
            c.setAlpha(1f);
            c.setTranslationY(0f);
            c.setScaleX(1f);
            c.setScaleY(1f);
        }
        setAlpha(1f);
        setScaleX(1f);
        setScaleY(1f);
        if (leftPanel != null) { leftPanel.setAlpha(1f); leftPanel.setTranslationX(0f); }
        if (rightStage != null) { rightStage.setAlpha(1f); rightStage.setTranslationY(0f); }

        if (mode == 0) return; // Instant
        if (mode == 1) { // Fade
            setAlpha(0f);
            animate().alpha(1f).setDuration(210L).setInterpolator(new DecelerateInterpolator()).start();
        } else if (mode == 3) { // Cinema Zoom
            setAlpha(0f);
            setScaleX(0.955f);
            setScaleY(0.955f);
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(250L)
                .setInterpolator(new DecelerateInterpolator()).start();
        } else if (mode == 4) { // Cascade (staggered card waterfall)
            if (leftPanel != null) {
                leftPanel.setAlpha(0f);
                leftPanel.setTranslationX(panelSide() == 1 ? 22f : -22f);
                leftPanel.animate().alpha(1f).translationX(0f).setDuration(220L)
                    .setInterpolator(new DecelerateInterpolator()).start();
            }
            int limit = Math.min(renderedCards.size(), 8);
            for (int i = 0; i < limit; i++) {
                GlassCardView c = renderedCards.get(i);
                c.setAlpha(0f);
                c.setTranslationY(24f);
                c.animate().alpha(1f).translationY(0f).setStartDelay(30L + i * 26L).setDuration(220L)
                    .setInterpolator(new DecelerateInterpolator()).start();
            }
        } else if (mode == 5) { // Horizon (ambient LED horizon sweep + soft settle)
            if (horizonBar != null) {
                horizonBar.setPivotX(0f);
                horizonBar.setScaleX(0f);
                horizonBar.animate().scaleX(1f).setDuration(360L)
                    .setInterpolator(new DecelerateInterpolator()).start();
            }
            if (leftPanel != null) {
                leftPanel.setAlpha(0f);
                leftPanel.animate().alpha(1f).setDuration(260L)
                    .setInterpolator(new DecelerateInterpolator()).start();
            }
            if (rightStage != null) {
                rightStage.setAlpha(0f);
                rightStage.setTranslationX(panelSide() == 1 ? -26f : 26f);
                rightStage.animate().alpha(1f).translationX(0f).setStartDelay(55L).setDuration(280L)
                    .setInterpolator(new DecelerateInterpolator()).start();
            }
        } else { // 2: Precision Glide (staggered MBUX/iDrive left + right glide)
            if (leftPanel != null) {
                leftPanel.setAlpha(0f);
                leftPanel.setTranslationX(panelSide() == 1 ? 28f : -28f);
                leftPanel.animate().alpha(1f).translationX(0f).setDuration(250L)
                    .setInterpolator(new DecelerateInterpolator()).start();
            }
            if (rightStage != null) {
                rightStage.setAlpha(0f);
                rightStage.setTranslationY(22f);
                rightStage.animate().alpha(1f).translationY(0f).setStartDelay(35L).setDuration(270L)
                    .setInterpolator(new DecelerateInterpolator()).start();
            }
        }
    }

    public void closeMenuImmediate() {
        menuClosing = false;
        closeQuickActions();
        closeCoachTour();
        closeWhatsNew();
        if (sportOverlay != null) {
            sportOverlay.setVisibility(View.GONE);
        }
        if (settingsOverlay != null) {
            settingsOverlay.setVisibility(View.GONE);
        }
        if (menuOverlay != null) {
            menuOverlay.animate().cancel();
            menuOverlay.setAlpha(1f);
            menuOverlay.setVisibility(View.GONE);
        }
        if (menuSheet != null) {
            menuSheet.animate().cancel();
            menuSheet.setAlpha(1f);
            menuSheet.setTranslationY(0f);
            menuSheet.setScaleX(1f);
            menuSheet.setScaleY(1f);
        }
    }

    public void closeMenu() {
        if (sportOverlay != null && sportOverlay.getVisibility() == View.VISIBLE) {
            sportOverlay.setVisibility(View.GONE);
            return;
        }
        if (settingsOverlay != null && settingsOverlay.getVisibility() == View.VISIBLE) {
            if (settingsView != null && settingsView.handleBack()) return;
            settingsOverlay.setVisibility(View.GONE);
            return;
        }
        if (quickActionsOverlay != null) { closeQuickActions(); return; }
        if (coachOverlay != null) { coachOverlay.skipAllAndClose(); return; }
        if (newsOverlay != null) { closeWhatsNew(); return; }
        if (safetyOverlay != null && safetyOverlay.getVisibility() == View.VISIBLE) {
            // Only dismiss safety notice via Back if already acknowledged once (when opened from About)
            if (prefs.getBoolean(KEY_SAFETY_ACCEPTED, false)) {
                safetyOverlay.setVisibility(View.GONE);
            }
            return;
        }
        if (menuOverlay == null || menuOverlay.getVisibility() != View.VISIBLE || menuClosing) return;
        if (!smoothTransitions()) {
            closeMenuImmediate();
            return;
        }
        menuClosing = true;
        menuOverlay.animate().cancel();
        if (menuSheet != null) {
            menuSheet.animate().cancel();
            menuSheet.animate().alpha(0f).translationY(20f).scaleX(0.97f).scaleY(0.97f)
                .setDuration(150L).setInterpolator(new DecelerateInterpolator()).start();
        }
        menuOverlay.animate().alpha(0f).setDuration(160L)
            .setInterpolator(new DecelerateInterpolator())
            .withEndAction(new Runnable() {
                @Override public void run() {
                    if (menuClosing) closeMenuImmediate();
                }
            }).start();
    }

    public void openAppPanelsMenu() {
        section = 1;
        scrollToAppPanelsOnOpen = true;
        openMenu();
    }

    public void openMenu() {
        if (menuOverlay == null) return;
        menuClosing = false;
        confirmResetSection = -1;
        refreshMenuContent();
        menuOverlay.animate().cancel();
        if (menuSheet != null) menuSheet.animate().cancel();
        menuOverlay.setVisibility(View.VISIBLE);
        menuOverlay.bringToFront();
        if (smoothTransitions()) {
            menuOverlay.setAlpha(0f);
            menuOverlay.animate().alpha(1f).setDuration(200L)
                .setInterpolator(new DecelerateInterpolator()).start();
            if (menuSheet != null) {
                menuSheet.setAlpha(0f);
                menuSheet.setTranslationY(28f);
                menuSheet.setScaleX(0.965f);
                menuSheet.setScaleY(0.965f);
                menuSheet.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                    .setDuration(230L).setInterpolator(new DecelerateInterpolator()).start();
            }
        } else {
            menuOverlay.setAlpha(1f);
            if (menuSheet != null) {
                menuSheet.setAlpha(1f);
                menuSheet.setTranslationY(0f);
                menuSheet.setScaleX(1f);
                menuSheet.setScaleY(1f);
            }
        }
    }

    public void setNowPlaying(String song, String artist, String album, Bitmap art, int state) {
        this.npSong = song == null ? "" : song.trim();
        this.npArtist = artist == null ? "" : artist.trim();
        this.npAlbum = album == null ? "" : album.trim();
        this.npArt = art;
        this.npState = state;
        updateNowPlayingAndStatus();
    }

    public void cycleTheme() {
        int idx = 0;
        for (int i = 0; i < THEME_ORDER.length; i++) {
            if (THEME_ORDER[i].equals(pickedTheme.id)) { idx = i; break; }
        }
        String nextId = THEME_ORDER[(idx + 1) % THEME_ORDER.length];
        selectThemeLocally(nextId);
    }

    public void scrollAppsByPage(int dir) {
        goToStagePage(currentStagePage + dir);
    }

    private void goToStagePage(int page) {
        if (cardsScroll == null) return;
        currentStagePage = CockpitLogic.clampPage(page, totalStagePages);
        int targetX = currentStagePage * STAGE_PAGE_STEP;
        if (smoothTransitions()) {
            ObjectAnimator anim = ObjectAnimator.ofInt(cardsScroll, "scrollX", targetX);
            anim.setDuration(280L);
            anim.setInterpolator(new DecelerateInterpolator());
            anim.start();
        } else {
            cardsScroll.scrollTo(targetX, 0);
        }
        rebuildPageIndicators();
    }

    /** Called continuously from AaOverlayService on touchpad hover for BMW iDrive-style live focus illumination. */
    public void onCursorMove(float x, float y) {
        if (isMenuOpen()) {
            setHoveredCard(null);
            return;
        }
        GlassCardView found = null;
        for (int i = 0; i < renderedCards.size(); i++) {
            GlassCardView c = renderedCards.get(i);
            c.getLocationInWindow(tmpLoc);
            int l = tmpLoc[0];
            int t = tmpLoc[1];
            if (x >= l && x <= l + c.getWidth() && y >= t && y <= t + c.getHeight()) {
                found = c;
                break;
            }
        }
        setHoveredCard(found);
    }

    public void onCursorHide() {
        setHoveredCard(null);
    }

    private void setHoveredCard(GlassCardView next) {
        if (hoveredCard == next) return;
        boolean smooth = smoothTransitions();
        if (hoveredCard != null) hoveredCard.setFocusedHover(false, smooth);
        hoveredCard = next;
        if (hoveredCard != null) hoveredCard.setFocusedHover(true, smooth);
    }

    public void setPhoneConnected(boolean connected) {
        this.phoneConnected = connected;
        if(connected) connectionNote="";
        if(isMenuOpen() && section==5) refreshMenuContent();
        updateStatusCard();
    }

    public void applySyncedJson(String json) {
        if (json == null || json.trim().isEmpty()) return;
        try {
            SharedPreferences sp = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONObject incoming = new JSONObject(json);
            String incomingId = incoming.optString("driverId", "").trim();
            if (!incomingId.isEmpty()) {
                String[] bound = new String[] {
                    sp.getString("driver_bind_0", ""),
                    sp.getString("driver_bind_1", ""),
                    sp.getString("driver_bind_2", "")
                };
                int resolved = CockpitLogic.resolveDriverSlot(bound, incomingId, driver);
                SharedPreferences.Editor bEd = sp.edit().putInt("driver", resolved);
                for (int bi = 0; bi < 3; bi++) {
                    if (bound[bi] != null && !bound[bi].isEmpty()) bEd.putString("driver_bind_" + bi, bound[bi]);
                }
                bEd.apply();
                if (resolved != driver) {
                    driver = resolved;
                    currentStagePage = 0;
                    Log.i(TAG, "DRIVER_AUTO_SWITCH slot=" + driver);
                }
            }
            if (parseConfigJson(json)) {
                String cfgKey = key(KEY_CONFIG_JSON);
                JSONObject previous = new JSONObject(sp.getString(cfgKey, "{}"));
                SharedPreferences.Editor edit = sp.edit().putString(cfgKey, json);
                String activeName = CockpitLogic.ownerName(driverNames);
                if (!activeName.isEmpty()) edit.putString("driver_label_" + driver, activeName);
                if (!previous.optString("theme", "acura_precision").equals(incoming.optString("theme", "acura_precision")))
                    edit.remove(key(KEY_LOCAL_THEME));
                if (previous.optBoolean("startInLauncher", true) != startInLauncher)
                    edit.remove(key(KEY_LOCAL_BOOT_LAUNCHER));
                if (previous.optInt("entranceAnim", 2) != incoming.optInt("entranceAnim", 2))
                    edit.remove(key("entrance"));
                edit.apply();
                loadSavedConfig();
                applyThemeAndApps();
                if (isMenuOpen()) refreshMenuContent();
                Log.i(TAG, "LAUNCHER_SYNCED driver=" + driver + " theme=" + theme.id + " apps=" + apps.size());
            }
        } catch (Exception ignored) { }
    }

    private void switchDriverProfile(int nextSlot) {
        int clamped = Math.max(0, Math.min(2, nextSlot));
        if (clamped == driver) return;
        driver = clamped;
        currentStagePage = 0;
        prefs.edit().putInt("driver", driver).apply();
        loadSavedConfig();
        applyThemeAndApps();
        if (listener != null) {
            listener.onCastGain(castGain());
            listener.onSplitChanged();
        }
        if (isMenuOpen()) refreshMenuContent();
        Log.i(TAG, "DRIVER_MANUAL_SWITCH slot=" + driver);
    }

    private String driverSlotLabel(int slot) {
        String saved = prefs.getString("driver_label_" + slot, "");
        if (saved != null && !saved.trim().isEmpty()) return (slot + 1) + " \u00B7 " + saved.trim();
        if (slot == driver && !ownerName().isEmpty()) return (slot + 1) + " \u00B7 " + ownerName();
        return "Driver " + (slot + 1);
    }

    public void teardown() {
        disposed=true;
        stopSpeedGps();
        if (TelemetryBus.driveModeChanged == driveModeChanged) TelemetryBus.driveModeChanged = null;
        clockHandler.removeCallbacksAndMessages(null);
        if (wallpaperView != null) wallpaperView.release();
    }

    private final LocationListener speedGpsListener = new LocationListener() {
        @Override public void onLocationChanged(Location loc) {
            if (disposed || loc == null) return;
            speedHasFix = true;
            speedMps = loc.hasSpeed() ? loc.getSpeed() : 0f;
            if (loc.hasBearing() && speedMps >= 1.0f) speedBearing = loc.getBearing();
            if (widgetMode() == 4 && !hasActiveMediaTrack()) updateNowPlayingAndStatus();
        }
        @Override public void onStatusChanged(String p, int s, Bundle e) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    private void syncSpeedGps() {
        if (!disposed && widgetMode() == 4) {
            if (speedGpsActive) return;
            try {
                LocationManager lm = (LocationManager) getContext().getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) {
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, speedGpsListener, Looper.getMainLooper());
                    speedGpsActive = true;
                }
            } catch (RuntimeException ignored) { }
        } else {
            stopSpeedGps();
        }
    }

    private void stopSpeedGps() {
        if (!speedGpsActive) return;
        speedGpsActive = false;
        try {
            LocationManager lm = (LocationManager) getContext().getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) lm.removeUpdates(speedGpsListener);
        } catch (RuntimeException ignored) { }
    }

    private void selectThemeLocally(String themeId) {
        pickedTheme = themeForId(themeId);
        try {
            getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(key(KEY_LOCAL_THEME), pickedTheme.id).apply();
        } catch (Exception ignored) { }
        applyThemeAndApps();
        if (isMenuOpen()) refreshMenuContent();
        Log.i(TAG, "LAUNCHER_LOCAL_THEME=" + pickedTheme.id);
    }

    private void toggleBootInLauncherLocally() {
        startInLauncher = !startInLauncher;
        try {
            getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(key(KEY_LOCAL_BOOT_LAUNCHER), startInLauncher).apply();
        } catch (Exception ignored) { }
        refreshMenuContent();
        Log.i(TAG, "LAUNCHER_LOCAL_BOOT=" + startInLauncher);
    }

    private void loadSavedConfig() {
        SharedPreferences sp = null;
        String saved = null;
        try {
            sp = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            saved = sp.getString(key(KEY_CONFIG_JSON), null);
        } catch (Exception ignored) { }
        if (saved == null || !parseConfigJson(saved)) {
            loadDefaultApps();
            for (int i = 0; i < 3; i++) driverNames[i] = "";
        }
        if (sp != null) {
            if (syncedWelcomeCar.isEmpty()) {
                syncedWelcome = CockpitLogic.normalizeWelcome(sp.getInt("welcome_cached_mode", syncedWelcome));
                syncedWelcomeCar = sp.getString("welcome_cached_car", "");
                syncedWelcomeRev = sp.getInt("welcome_cached_rev", 0);
            }
            String localTheme = sp.getString(key(KEY_LOCAL_THEME), null);
            if (localTheme != null && !localTheme.isEmpty()) pickedTheme = themeForId(localTheme);
            if (sp.contains(key(KEY_LOCAL_BOOT_LAUNCHER))) {
                startInLauncher = sp.getBoolean(key(KEY_LOCAL_BOOT_LAUNCHER), startInLauncher);
            }
        }
    }

    private void loadDefaultApps() {
        pickedTheme = themeForId("acura_precision");
        startInLauncher = true;
        apps.clear();
        apps.add(new AppItem("android_auto", "Android Auto", "Maps, Calls & Audio", ACTION_ANDROID_AUTO, "AA", 0xFF0EA5E9, false));
        apps.add(new AppItem("youtube", "YouTube", "Videos & Live", "https://m.youtube.com", "\u25B6", 0xFFDC2626, false));
        apps.add(new AppItem("plex", "Plex", "Movies & Shows", "https://app.plex.tv", "P", 0xFFEAB308, true));
        apps.add(new AppItem("yt_music", "YT Music", "Music & Clips", "https://music.youtube.com", "\u266B", 0xFFEA580C, true));
        apps.add(new AppItem("spotify", "Spotify", "Web Player", "https://open.spotify.com", "\u25CF", 0xFF16A34A, true));
        apps.add(new AppItem("netflix", "Netflix", "Streaming", "https://www.netflix.com", "N", 0xFFB91C1C, true));
        apps.add(new AppItem("crunchyroll", "Crunchyroll", "Anime", "https://www.crunchyroll.com", "CR", 0xFFF97316, true));
        apps.add(new AppItem("browser", "Browser", "Google & Web", "https://www.google.com", "W", 0xFF2563EB, false));
    }

    private boolean parseConfigJson(String raw) {
        try {
            JSONObject obj = new JSONObject(raw);
            pickedTheme = themeForId(obj.optString("theme", "acura_precision"));
            startInLauncher = obj.optBoolean("startInLauncher", true);
            syncedEntranceAnim = CockpitLogic.normalizeEntrance(obj.optInt("entranceAnim", 2));
            syncedWelcome = CockpitLogic.normalizeWelcome(obj.optInt("welcomeAnim", CockpitLogic.WELCOME_PRECISION));
            syncedWelcomeCar = obj.optString("welcomeCar", "");
            syncedWelcomeRev = obj.optInt("welcomeRev", 0);
            prefs.edit()
                .putInt("welcome_cached_mode", syncedWelcome)
                .putString("welcome_cached_car", syncedWelcomeCar)
                .putInt("welcome_cached_rev", syncedWelcomeRev)
                .apply();
            int latest = obj.optInt("vehicleLatest", 0); // from the phone, which sees the published releases
            if (latest > 0) prefs.edit().putInt("vehicle_latest", latest).apply();
            JSONArray names = obj.optJSONArray("driverNames");
            for (int i = 0; i < 3; i++) {
                String dn = (names != null && i < names.length()) ? names.optString(i, "") : "";
                driverNames[i] = dn == null ? "" : dn.trim();
            }
            JSONArray arr = obj.optJSONArray("apps");
            if (arr == null || arr.length() == 0) return false;
            List<AppItem> parsed = new ArrayList<AppItem>();
            boolean hasAa = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                String id = it.optString("id", "app_" + i);
                String name = it.optString("name", "App");
                String sub = it.optString("subtitle", "");
                String url = it.optString("url", "");
                String icon = it.optString("icon", name.length() > 0 ? name.substring(0, 1) : "A");
                int color = it.optInt("color", 0xFF2563EB);
                boolean desktop = it.optBoolean("desktop", false);
                if (ACTION_ANDROID_AUTO.equals(url)) hasAa = true;
                if (!url.isEmpty()) parsed.add(new AppItem(id, name, sub, url, icon, color, desktop));
            }
            if (parsed.isEmpty()) return false;
            if (!hasAa) {
                parsed.add(0, new AppItem("android_auto", "Android Auto", "Maps, Calls & Audio", ACTION_ANDROID_AUTO, "AA", 0xFF0EA5E9, false));
            }
            apps.clear();
            apps.addAll(parsed);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "LAUNCHER_PARSE_ERR " + e.getMessage());
            return false;
        }
    }

    private void buildUi() {
        // Layer 0: Procedural MBUX / BMW iDrive Ambient Wallpaper
        wallpaperView = new CockpitWallpaperView(getContext());
        addView(wallpaperView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer 1: Asymmetric Cockpit Split Row (Left Hero Panel + Right App Stage)
        splitRow = new LinearLayout(getContext());
        splitRow.setOrientation(LinearLayout.HORIZONTAL);
        addView(splitRow, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- LEFT HERO COCKPIT PANEL (468px) ---
        leftPanel = new LinearLayout(getContext());
        leftPanel.setOrientation(LinearLayout.VERTICAL);
        leftPanel.setPadding(38, 32, 34, 28);
        splitRow.addView(leftPanel, new LinearLayout.LayoutParams(468, ViewGroup.LayoutParams.MATCH_PARENT));

        // Brand + Active Theme Pill
        LinearLayout brandRow = new LinearLayout(getContext());
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);

        brandTitle = new TextView(getContext());
        brandTitle.setText("HACKURA");
        brandTitle.setTextColor(Color.WHITE);
        brandTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        brandTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f);
        brandTitle.setLetterSpacing(0.18f);
        brandTitle.setSingleLine(true);
        brandTitle.setEllipsize(TextUtils.TruncateAt.END);
        brandRow.addView(brandTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        phonePill = new TextView(getContext());
        phonePill.setTypeface(null, Typeface.BOLD);
        phonePill.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        phonePill.setTextColor(0xFFC7CED9);
        phonePill.setSingleLine(true);
        phonePill.setEllipsize(TextUtils.TruncateAt.END);
        brandRow.addView(phonePill);
        leftPanel.addView(brandRow);

        // Centered Hero Clock Zone (always balanced vertically in both Digital & Analog modes)
        clockZone = new LinearLayout(getContext());
        clockZone.setOrientation(LinearLayout.VERTICAL);
        clockZone.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        clockZone.setPadding(0, 12, 0, 10);

        // Dynamic Greeting by Time of Day & Active Driver Profile
        LinearLayout greetRow = new LinearLayout(getContext());
        greetRow.setOrientation(LinearLayout.HORIZONTAL);
        greetRow.setGravity(Gravity.CENTER_VERTICAL);
        greetingDot = new View(getContext());
        LinearLayout.LayoutParams gdLp = new LinearLayout.LayoutParams(8, 8);
        gdLp.setMargins(2, 0, 10, 0);
        greetRow.addView(greetingDot, gdLp);
        greetingView = new TextView(getContext());
        greetingView.setTypeface(null, Typeface.BOLD);
        greetingView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        greetingView.setLetterSpacing(0.14f);
        greetingView.setSingleLine(true);
        greetingView.setEllipsize(TextUtils.TruncateAt.END);
        greetRow.addView(greetingView);
        LinearLayout.LayoutParams grLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        grLp.setMargins(0, 0, 0, 12);
        clockZone.addView(greetRow, grLp);

        // Giant Statement Digital Clock (Minimal BMW iDrive + Sport modes)
        timeRow = new LinearLayout(getContext());
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.BOTTOM | Gravity.START);

        sportAccentBar = new View(getContext());
        sportAccentBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams sabLp = new LinearLayout.LayoutParams(5, 76);
        sabLp.setMargins(0, 0, 14, 10);
        timeRow.addView(sportAccentBar, sabLp);

        clockView = new TextView(getContext());
        clockView.setTextColor(Color.WHITE);
        clockView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 90f);
        clockView.setIncludeFontPadding(false);
        clockView.setLetterSpacing(-0.02f);
        timeRow.addView(clockView);

        amPmView = new TextView(getContext());
        amPmView.setTextColor(0xCCFFFFFF);
        amPmView.setTypeface(null, Typeface.BOLD);
        amPmView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f);
        amPmView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        apLp.setMargins(10, 0, 0, 13);
        timeRow.addView(amPmView, apLp);
        clockZone.addView(timeRow);

        // Editorial Stacked Digital Clock (MBUX / Porsche Taycan stacked hours over accent minutes)
        stackedClockRow = new LinearLayout(getContext());
        stackedClockRow.setOrientation(LinearLayout.HORIZONTAL);
        stackedClockRow.setGravity(Gravity.CENTER_VERTICAL);
        stackedClockRow.setVisibility(View.GONE);

        LinearLayout stackedNums = new LinearLayout(getContext());
        stackedNums.setOrientation(LinearLayout.VERTICAL);

        stackedHourView = new TextView(getContext());
        stackedHourView.setTextColor(Color.WHITE);
        stackedHourView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        stackedHourView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 78f);
        stackedHourView.setIncludeFontPadding(false);
        stackedHourView.setLetterSpacing(-0.03f);
        stackedNums.addView(stackedHourView);

        stackedMinView = new TextView(getContext());
        stackedMinView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        stackedMinView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 78f);
        stackedMinView.setIncludeFontPadding(false);
        stackedMinView.setLetterSpacing(-0.03f);
        LinearLayout.LayoutParams smLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        smLp.setMargins(0, -14, 0, 0);
        stackedNums.addView(stackedMinView, smLp);

        LinearLayout.LayoutParams snLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        snLp.setMargins(0, 0, 26, 0);
        stackedClockRow.addView(stackedNums, snLp);

        LinearLayout stackedSide = new LinearLayout(getContext());
        stackedSide.setOrientation(LinearLayout.VERTICAL);
        stackedSide.setGravity(Gravity.CENTER_VERTICAL);

        stackedAmPmView = new TextView(getContext());
        stackedAmPmView.setTextColor(Color.WHITE);
        stackedAmPmView.setTypeface(null, Typeface.BOLD);
        stackedAmPmView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f);
        stackedAmPmView.setLetterSpacing(0.10f);
        stackedSide.addView(stackedAmPmView);

        stackedDayView = new TextView(getContext());
        stackedDayView.setTextColor(0xFFE2E8F0);
        stackedDayView.setTypeface(null, Typeface.BOLD);
        stackedDayView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f);
        stackedDayView.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams sdLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sdLp.setMargins(0, 12, 0, 2);
        stackedSide.addView(stackedDayView, sdLp);

        stackedDateView = new TextView(getContext());
        stackedDateView.setTextColor(0xFF94A3B8);
        stackedDateView.setTypeface(null, Typeface.BOLD);
        stackedDateView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        stackedDateView.setLetterSpacing(0.12f);
        stackedSide.addView(stackedDateView);

        stackedClockRow.addView(stackedSide, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        clockZone.addView(stackedClockRow);

        // Motorsport GT Digital Split-Pod Telemetry Clock (GT)
        gtClockRow = new LinearLayout(getContext());
        gtClockRow.setOrientation(LinearLayout.HORIZONTAL);
        gtClockRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        gtClockRow.setVisibility(View.GONE);

        gtHourPod = new TextView(getContext());
        gtHourPod.setTextColor(Color.WHITE);
        gtHourPod.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        gtHourPod.setTextSize(TypedValue.COMPLEX_UNIT_PX, 70f);
        gtHourPod.setGravity(Gravity.CENTER);
        gtHourPod.setIncludeFontPadding(false);
        gtClockRow.addView(gtHourPod, new LinearLayout.LayoutParams(124, 108));

        gtColonView = new TextView(getContext());
        gtColonView.setText(":");
        gtColonView.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        gtColonView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 56f);
        gtColonView.setGravity(Gravity.CENTER);
        gtColonView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams gcLp = new LinearLayout.LayoutParams(30, 108);
        gcLp.setMargins(2, 0, 2, 4);
        gtClockRow.addView(gtColonView, gcLp);

        gtMinPod = new TextView(getContext());
        gtMinPod.setTextColor(Color.WHITE);
        gtMinPod.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        gtMinPod.setTextSize(TypedValue.COMPLEX_UNIT_PX, 70f);
        gtMinPod.setGravity(Gravity.CENTER);
        gtMinPod.setIncludeFontPadding(false);
        gtClockRow.addView(gtMinPod, new LinearLayout.LayoutParams(124, 108));

        gtAmPmView = new TextView(getContext());
        gtAmPmView.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        gtAmPmView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f);
        gtAmPmView.setLetterSpacing(0.08f);
        gtAmPmView.setPadding(12, 6, 12, 6);
        LinearLayout.LayoutParams gaLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gaLp.setMargins(14, 0, 0, 0);
        gtClockRow.addView(gtAmPmView, gaLp);

        clockZone.addView(gtClockRow);

        // Side-by-side Luxury Analog Chronometer + Stacked Date/Mini-Time (Porsche / MBUX layout)
        analogRow = new LinearLayout(getContext());
        analogRow.setOrientation(LinearLayout.HORIZONTAL);
        analogRow.setGravity(Gravity.CENTER_VERTICAL);
        dial = new CockpitDial(getContext());
        LinearLayout.LayoutParams dialLp = new LinearLayout.LayoutParams(168, 168);
        dialLp.setMargins(0, 0, 22, 0);
        analogRow.addView(dial, dialLp);

        LinearLayout analogSide = new LinearLayout(getContext());
        analogSide.setOrientation(LinearLayout.VERTICAL);
        analogSide.setGravity(Gravity.CENTER_VERTICAL);

        analogMiniTimeView = new TextView(getContext());
        analogMiniTimeView.setTextColor(Color.WHITE);
        analogMiniTimeView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        analogMiniTimeView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 36f);
        analogMiniTimeView.setIncludeFontPadding(false);
        analogSide.addView(analogMiniTimeView);

        analogDayView = new TextView(getContext());
        analogDayView.setTextColor(0xFFE2E8F0);
        analogDayView.setTypeface(null, Typeface.BOLD);
        analogDayView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f);
        analogDayView.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams adLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        adLp.setMargins(0, 10, 0, 2);
        analogSide.addView(analogDayView, adLp);

        analogDateView = new TextView(getContext());
        analogDateView.setTextColor(0xFF94A3B8);
        analogDateView.setTypeface(null, Typeface.BOLD);
        analogDateView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        analogDateView.setLetterSpacing(0.12f);
        analogSide.addView(analogDateView);

        analogRow.addView(analogSide, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        clockZone.addView(analogRow);

        dateView = new TextView(getContext());
        dateView.setTextColor(0xFFB4C0D3);
        dateView.setTypeface(null, Typeface.BOLD);
        dateView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f);
        dateView.setLetterSpacing(0.14f);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.setMargins(2, 10, 0, 0);
        clockZone.addView(dateView, dLp);

        leftPanel.addView(clockZone, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Ambient Glowing Horizon Hairline
        horizonBar = new View(getContext());
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 3);
        hLp.setMargins(0, 4, 0, 16);
        leftPanel.addView(horizonBar, hLp);

        // Large "Now Playing" Glass Card: takes all the height the clock leaves free (fed by live Android Auto TRACK_INFO)
        nowPlayingCard = new LinearLayout(getContext());
        nowPlayingCard.setOrientation(LinearLayout.VERTICAL);
        nowPlayingCard.setPadding(20, 18, 20, 18);
        nowPlayingCard.setVisibility(View.GONE);

        LinearLayout npTop = new LinearLayout(getContext());
        npTop.setOrientation(LinearLayout.HORIZONTAL);
        npTop.setGravity(Gravity.CENTER_VERTICAL);
        npTop.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (listener != null) listener.onSelectAndroidAuto();
            }
        });

        npArtView = new RoundedArtView(getContext());
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(152, 152);
        artLp.setMargins(0, 0, 18, 0);
        npTop.addView(npArtView, artLp);

        LinearLayout npMeta = new LinearLayout(getContext());
        npMeta.setOrientation(LinearLayout.VERTICAL);

        npKickerView = new TextView(getContext());
        npKickerView.setText("NOW PLAYING");
        npKickerView.setTypeface(null, Typeface.BOLD);
        npKickerView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        npKickerView.setLetterSpacing(0.14f);
        npMeta.addView(npKickerView);

        npTitleView = new TextView(getContext());
        npTitleView.setTextColor(Color.WHITE);
        npTitleView.setTypeface(null, Typeface.BOLD);
        npTitleView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 27f);
        npTitleView.setMaxLines(2);
        npTitleView.setEllipsize(TextUtils.TruncateAt.END);
        npMeta.addView(npTitleView);

        npArtistView = new TextView(getContext());
        npArtistView.setTextColor(0xFFCBD5E1);
        npArtistView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f);
        npArtistView.setMaxLines(2);
        npArtistView.setEllipsize(TextUtils.TruncateAt.END);
        npMeta.addView(npArtistView);

        npTop.addView(npMeta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nowPlayingCard.addView(npTop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Sleek theme-accented live playback progress bar (hidden automatically for live streams with unknown duration)
        npProgressTrack = new FrameLayout(getContext());
        npProgressTrack.setVisibility(View.GONE);
        npProgressFill = new View(getContext());
        npProgressTrack.addView(npProgressFill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 5);
        prLp.setMargins(0, 12, 0, 0);
        nowPlayingCard.addView(npProgressTrack, prLp);

        // Crisp Canvas vector controls (100% visible on Android 5.1 with zero missing Unicode glyphs!)
        npPrevBtn = makeMediaBtn(MediaControlView.KIND_PREV, 88);
        npPlayPauseBtn = makeMediaBtn(MediaControlView.KIND_PAUSE, 85);
        npNextBtn = makeMediaBtn(MediaControlView.KIND_NEXT, 87);
        LinearLayout npControls = new LinearLayout(getContext());
        npControls.setOrientation(LinearLayout.HORIZONTAL);
        npControls.addView(npPrevBtn, new LinearLayout.LayoutParams(0, 72, 1f));
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(0, 72, 1.3f);
        ppLp.setMargins(10, 0, 10, 0);
        npControls.addView(npPlayPauseBtn, ppLp);
        npControls.addView(npNextBtn, new LinearLayout.LayoutParams(0, 72, 1f));
        LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctLp.setMargins(0, 14, 0, 0);
        nowPlayingCard.addView(npControls, ctLp);

        LinearLayout.LayoutParams npCardLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        npCardLp.setMargins(0, 0, 0, 16);
        leftPanel.addView(nowPlayingCard, npCardLp);

        // Idle Widget 0: Quick Drive Card (Phone status + active Driver badge + 1-tap Android Auto pill)
        quickDriveCard = new LinearLayout(getContext());
        quickDriveCard.setOrientation(LinearLayout.VERTICAL);
        quickDriveCard.setPadding(18, 14, 18, 14);
        quickDriveCard.setVisibility(View.GONE);

        LinearLayout qdTop = new LinearLayout(getContext());
        qdTop.setOrientation(LinearLayout.HORIZONTAL);
        qdTop.setGravity(Gravity.CENTER_VERTICAL);
        qdDotView = new TextView(getContext());
        qdDotView.setText("\u25CF");
        qdDotView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f);
        LinearLayout.LayoutParams qdDotLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qdDotLp.setMargins(0, 0, 9, 0);
        qdTop.addView(qdDotView, qdDotLp);

        qdStatusView = new TextView(getContext());
        qdStatusView.setTextColor(Color.WHITE);
        qdStatusView.setTypeface(null, Typeface.BOLD);
        qdStatusView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f);
        qdStatusView.setSingleLine(true);
        qdStatusView.setEllipsize(TextUtils.TruncateAt.END);
        qdTop.addView(qdStatusView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        qdDriverPill = new TextView(getContext());
        qdDriverPill.setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f);
        qdDriverPill.setTypeface(null, Typeface.BOLD);
        qdDriverPill.setLetterSpacing(0.08f);
        qdDriverPill.setPadding(10, 4, 10, 4);
        qdTop.addView(qdDriverPill);
        quickDriveCard.addView(qdTop);

        qdAaBtn = new TextView(getContext());
        qdAaBtn.setText("Open Android Auto   \u203A");
        qdAaBtn.setTextColor(Color.WHITE);
        qdAaBtn.setTypeface(null, Typeface.BOLD);
        qdAaBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f);
        qdAaBtn.setGravity(Gravity.CENTER);
        qdAaBtn.setPadding(14, 11, 14, 11);
        qdAaBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (listener != null) listener.onSelectAndroidAuto();
            }
        });
        LinearLayout.LayoutParams qdBtnLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qdBtnLp.setMargins(0, 11, 0, 0);
        quickDriveCard.addView(qdAaBtn, qdBtnLp);

        LinearLayout.LayoutParams qdCardLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qdCardLp.setMargins(0, 0, 0, 16);
        leftPanel.addView(quickDriveCard, qdCardLp);

        // Idle Widget 1: Live Drive Time Trip Timer Card
        tripTimerCard = new LinearLayout(getContext());
        tripTimerCard.setOrientation(LinearLayout.VERTICAL);
        tripTimerCard.setPadding(18, 14, 18, 14);
        tripTimerCard.setVisibility(View.GONE);

        LinearLayout ttTop = new LinearLayout(getContext());
        ttTop.setOrientation(LinearLayout.HORIZONTAL);
        ttTop.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout ttLeft = new LinearLayout(getContext());
        ttLeft.setOrientation(LinearLayout.VERTICAL);
        tripKickerView = new TextView(getContext());
        tripKickerView.setText("DRIVE TIME");
        tripKickerView.setTypeface(null, Typeface.BOLD);
        tripKickerView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f);
        tripKickerView.setLetterSpacing(0.16f);
        ttLeft.addView(tripKickerView);

        tripTimeView = new TextView(getContext());
        tripTimeView.setTextColor(Color.WHITE);
        tripTimeView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tripTimeView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30f);
        tripTimeView.setIncludeFontPadding(false);
        ttLeft.addView(tripTimeView);
        ttTop.addView(ttLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tripResetBtn = new TextView(getContext());
        tripResetBtn.setText("Reset");
        tripResetBtn.setTextColor(0xFFE2E8F0);
        tripResetBtn.setTypeface(null, Typeface.BOLD);
        tripResetBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f);
        tripResetBtn.setPadding(14, 8, 14, 8);
        tripResetBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                tripStartMs = android.os.SystemClock.elapsedRealtime();
                updateNowPlayingAndStatus();
            }
        });
        ttTop.addView(tripResetBtn);
        tripTimerCard.addView(ttTop);

        LinearLayout ttFoot = new LinearLayout(getContext());
        ttFoot.setOrientation(LinearLayout.HORIZONTAL);
        ttFoot.setGravity(Gravity.CENTER_VERTICAL);
        tripDotView = new TextView(getContext());
        tripDotView.setText("\u25CF");
        tripDotView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 10f);
        LinearLayout.LayoutParams ttdLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ttdLp.setMargins(0, 0, 7, 0);
        ttFoot.addView(tripDotView, ttdLp);
        tripStatusView = new TextView(getContext());
        tripStatusView.setTextColor(0xFF94A3B8);
        tripStatusView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f);
        tripStatusView.setSingleLine(true);
        tripStatusView.setEllipsize(TextUtils.TruncateAt.END);
        ttFoot.addView(tripStatusView);
        LinearLayout.LayoutParams ttfLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ttfLp.setMargins(0, 6, 0, 0);
        tripTimerCard.addView(ttFoot, ttfLp);

        LinearLayout.LayoutParams ttCardLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ttCardLp.setMargins(0, 0, 0, 16);
        leftPanel.addView(tripTimerCard, ttCardLp);

        // Idle Widget 2: Classic Phone Status Glass Card
        statusCard = new LinearLayout(getContext());
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(20, 18, 20, 18);

        LinearLayout stTop = new LinearLayout(getContext());
        stTop.setOrientation(LinearLayout.HORIZONTAL);
        stTop.setGravity(Gravity.CENTER_VERTICAL);

        statusDotView = new TextView(getContext());
        statusDotView.setText("\u25CF");
        statusDotView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dotLp.setMargins(0, 0, 10, 0);
        stTop.addView(statusDotView, dotLp);

        statusMainView = new TextView(getContext());
        statusMainView.setTextColor(Color.WHITE);
        statusMainView.setTypeface(null, Typeface.BOLD);
        statusMainView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f);
        statusMainView.setSingleLine(true);
        statusMainView.setEllipsize(TextUtils.TruncateAt.END);
        stTop.addView(statusMainView);
        statusCard.addView(stTop);

        ipInfoView = new TextView(getContext());
        ipInfoView.setTextColor(0xFF94A3B8);
        ipInfoView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        ipInfoView.setTypeface(Typeface.MONOSPACE);
        ipInfoView.setSingleLine(true);
        ipInfoView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ipLp.setMargins(24, 6, 0, 0);
        statusCard.addView(ipInfoView, ipLp);

        LinearLayout.LayoutParams stCardLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stCardLp.setMargins(0, 0, 0, 16);
        leftPanel.addView(statusCard, stCardLp);

        // Idle Widget 4: Digital Speedometer Card (GPS MPH / KM/H + Compass Heading)
        speedCard = new LinearLayout(getContext());
        speedCard.setOrientation(LinearLayout.VERTICAL);
        speedCard.setPadding(20, 14, 20, 14);
        speedCard.setVisibility(View.GONE);

        LinearLayout spHdr = new LinearLayout(getContext());
        spHdr.setOrientation(LinearLayout.HORIZONTAL);
        spHdr.setGravity(Gravity.CENTER_VERTICAL);

        speedKickerView = new TextView(getContext());
        speedKickerView.setText("DIGITAL SPEED");
        speedKickerView.setTypeface(null, Typeface.BOLD);
        speedKickerView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f);
        speedKickerView.setLetterSpacing(0.16f);
        spHdr.addView(speedKickerView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        speedUnitBtn = new TextView(getContext());
        speedUnitBtn.setText("MPH");
        speedUnitBtn.setTextColor(Color.WHITE);
        speedUnitBtn.setTypeface(null, Typeface.BOLD);
        speedUnitBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f);
        speedUnitBtn.setPadding(14, 6, 14, 6);
        speedUnitBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                int next = setting("speed_kmh", 0) == 1 ? 0 : 1;
                prefs.edit().putInt(key("speed_kmh"), next).apply();
                syncClusterGauge();
                updateNowPlayingAndStatus();
            }
        });
        spHdr.addView(speedUnitBtn);
        speedCard.addView(spHdr);

        LinearLayout spBody = new LinearLayout(getContext());
        spBody.setOrientation(LinearLayout.HORIZONTAL);
        spBody.setGravity(Gravity.BOTTOM | Gravity.START);

        speedValueView = new TextView(getContext());
        speedValueView.setText("0");
        speedValueView.setTextColor(Color.WHITE);
        speedValueView.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        speedValueView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 68f);
        speedValueView.setIncludeFontPadding(false);
        spBody.addView(speedValueView);

        speedMetaView = new TextView(getContext());
        speedMetaView.setText("GPS  \u00B7  WAITING");
        speedMetaView.setTextColor(0xFF94A3B8);
        speedMetaView.setTypeface(null, Typeface.BOLD);
        speedMetaView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        speedMetaView.setSingleLine(true);
        speedMetaView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams spmLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        spmLp.setMargins(16, 0, 0, 10);
        spBody.addView(speedMetaView, spmLp);
        speedCard.addView(spBody);

        LinearLayout.LayoutParams spCardLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spCardLp.setMargins(0, 0, 0, 16);
        leftPanel.addView(speedCard, spCardLp);

        // Bottom Native In-Car Quick Dock (Cockpit Menu + Quick Theme Cycle)
        LinearLayout dockRow = new LinearLayout(getContext());
        dockRow.setOrientation(LinearLayout.HORIZONTAL);

        menuBtn = new TextView(getContext());
        menuBtn.setText(DockIcon.label(true, "Cockpit Menu"));
        menuBtn.setTextColor(Color.WHITE);
        menuBtn.setTypeface(null, Typeface.BOLD);
        menuBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f);
        menuBtn.setSingleLine(true);
        menuBtn.setEllipsize(TextUtils.TruncateAt.END);
        menuBtn.setGravity(Gravity.CENTER);
        menuBtn.setPadding(14, 16, 14, 16);
        menuBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { openMenu(); }
        });
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f);
        mLp.setMargins(0, 0, 12, 0);
        dockRow.addView(menuBtn, mLp);

        quickThemeBtn = new TextView(getContext());
        quickThemeBtn.setText(DockIcon.label(false, "Theme"));
        quickThemeBtn.setTextColor(0xFFE2E8F0);
        quickThemeBtn.setTypeface(null, Typeface.BOLD);
        quickThemeBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f);
        quickThemeBtn.setSingleLine(true);
        quickThemeBtn.setEllipsize(TextUtils.TruncateAt.END);
        quickThemeBtn.setGravity(Gravity.CENTER);
        quickThemeBtn.setPadding(12, 16, 12, 16);
        quickThemeBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { cycleTheme(); }
        });
        dockRow.addView(quickThemeBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        leftPanel.addView(dockRow);

        // Subtle Vertical Glass Hairline Divider between Left Hero & Right App Stage
        leftDivider = new View(getContext());
        splitRow.addView(leftDivider, new LinearLayout.LayoutParams(2, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- RIGHT APP STAGE (1450px) ---
        rightStage = new LinearLayout(getContext());
        rightStage.setOrientation(LinearLayout.VERTICAL);
        rightStage.setPadding(36, 34, 42, 30);
        splitRow.addView(rightStage, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout stageHdr = new LinearLayout(getContext());
        stageHdr.setOrientation(LinearLayout.HORIZONTAL);
        stageHdr.setGravity(Gravity.CENTER_VERTICAL);

        stageHeaderLabel = new TextView(getContext());
        stageHeaderLabel.setText("PRECISION COCKPIT");
        stageHeaderLabel.setTextColor(0x99FFFFFF);
        stageHeaderLabel.setTypeface(null, Typeface.BOLD);
        stageHeaderLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        stageHeaderLabel.setLetterSpacing(0.22f);
        stageHdr.addView(stageHeaderLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        quickActionsBtn = new TextView(getContext());
        quickActionsBtn.setText(MenuCatIcon.label(6, "Quick Actions", Color.WHITE));
        quickActionsBtn.setTextColor(Color.WHITE);
        quickActionsBtn.setTypeface(null, Typeface.BOLD);
        quickActionsBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f);
        quickActionsBtn.setSingleLine(true);
        quickActionsBtn.setEllipsize(TextUtils.TruncateAt.END);
        quickActionsBtn.setGravity(Gravity.CENTER);
        quickActionsBtn.setPadding(16, 8, 16, 8);
        quickActionsBtn.setFocusable(true);
        quickActionsBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { openQuickActions(); }
        });
        LinearLayout.LayoutParams qaBtnLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qaBtnLp.setMargins(0, 0, 12, 0);
        stageHdr.addView(quickActionsBtn, qaBtnLp);

        sportShortcutBtn = new TextView(getContext());
        sportShortcutBtn.setText(MenuCatIcon.label(2, "Sport View", Color.WHITE));
        sportShortcutBtn.setTextColor(Color.WHITE);
        sportShortcutBtn.setTypeface(null, Typeface.BOLD);
        sportShortcutBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f);
        sportShortcutBtn.setSingleLine(true);
        sportShortcutBtn.setEllipsize(TextUtils.TruncateAt.END);
        sportShortcutBtn.setGravity(Gravity.CENTER);
        sportShortcutBtn.setPadding(18, 8, 18, 8);
        sportShortcutBtn.setFocusable(true);
        sportShortcutBtn.setVisibility(SportCockpitService.EXPERIMENTAL_FEATURES ? View.VISIBLE : View.GONE);
        sportShortcutBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { openSportCockpitOverlay(); }
        });
        LinearLayout.LayoutParams spBtnLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spBtnLp.setMargins(0, 0, 14, 0);
        stageHdr.addView(sportShortcutBtn, spBtnLp);

        updateReadyPill = new TextView(getContext());
        updateReadyPill.setTextColor(0xFFFDE68A);
        updateReadyPill.setTypeface(null, Typeface.BOLD);
        updateReadyPill.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        updateReadyPill.setSingleLine(true);
        updateReadyPill.setGravity(Gravity.CENTER);
        updateReadyPill.setPadding(16, 7, 16, 7);
        updateReadyPill.setFocusable(true);
        updateReadyPill.setVisibility(View.GONE);
        updateReadyPill.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                section = 5;
                openMenu();
            }
        });
        LinearLayout.LayoutParams upLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        upLp.setMargins(0, 0, 14, 0);
        stageHdr.addView(updateReadyPill, upLp);

        pageNavRow = new LinearLayout(getContext());
        pageNavRow.setOrientation(LinearLayout.HORIZONTAL);
        pageNavRow.setGravity(Gravity.CENTER_VERTICAL);
        pageNavRow.setVisibility(View.GONE);

        pagePrevBtn = new TextView(getContext());
        pagePrevBtn.setText("\u2039");
        pagePrevBtn.setTextColor(Color.WHITE);
        pagePrevBtn.setTypeface(null, Typeface.BOLD);
        pagePrevBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f);
        pagePrevBtn.setGravity(Gravity.CENTER);
        pagePrevBtn.setPadding(16, 4, 16, 6);
        pagePrevBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { goToStagePage(currentStagePage - 1); }
        });
        pageNavRow.addView(pagePrevBtn);

        pageDotsRow = new LinearLayout(getContext());
        pageDotsRow.setOrientation(LinearLayout.HORIZONTAL);
        pageDotsRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams pdLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pdLp.setMargins(12, 0, 12, 0);
        pageNavRow.addView(pageDotsRow, pdLp);

        pageNextBtn = new TextView(getContext());
        pageNextBtn.setText("\u203A");
        pageNextBtn.setTextColor(Color.WHITE);
        pageNextBtn.setTypeface(null, Typeface.BOLD);
        pageNextBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f);
        pageNextBtn.setGravity(Gravity.CENTER);
        pageNextBtn.setPadding(16, 4, 16, 6);
        pageNextBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { goToStagePage(currentStagePage + 1); }
        });
        pageNavRow.addView(pageNextBtn);

        stageHdr.addView(pageNavRow);

        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shLp.setMargins(8, 0, 8, 22);
        rightStage.addView(stageHdr, shLp);

        cardsScroll = new HorizontalScrollView(getContext());
        cardsScroll.setHorizontalScrollBarEnabled(false);
        cardsScroll.setFillViewport(true);
        cardsContainer = new LinearLayout(getContext());
        cardsContainer.setOrientation(LinearLayout.HORIZONTAL);
        cardsContainer.setGravity(Gravity.CENTER_VERTICAL);
        cardsScroll.addView(cardsContainer);
        rightStage.addView(cardsScroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Layer 2: Native In-Car Cockpit Menu Overlay (Hidden by default)
        dimmer = new View(getContext());
        addView(dimmer, new FrameLayout.LayoutParams(-1,-1));
        buildInCarMenuOverlay();
        buildSafetyDisclaimerOverlay();
        showWhatsNewAfterUpdate();
        showCoachTourAfterStartup();
    }

    private FrameLayout newsOverlay;
    private android.widget.ScrollView newsPanelScroll;
    private CoachTourOverlayView coachOverlay;
    private QuickActionsOverlayView quickActionsOverlay;

    private int installedVersion() {
        try {
            return CockpitLogic.mirrorVersion(getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0).versionName);
        } catch (Exception e) { return 0; }
    }

    /** Auto-shows once after a successful update, ONLY while parked (never interrupts driving). */
    private void showWhatsNewAfterUpdate() {
        int now = installedVersion();
        boolean moving = listener != null && listener.isVehicleMoving();
        if (!CarNews.shouldAutoShow(now, prefs.getInt("news_seen", 0), prefs.getBoolean(KEY_SAFETY_ACCEPTED, false), moving)) return;
        openWhatsNew();
    }

    private void closeWhatsNew() {
        if (newsOverlay == null) return;
        removeView(newsOverlay);
        newsOverlay = null;
        newsPanelScroll = null;
        prefs.edit().putInt("news_seen", installedVersion()).apply();
    }

    private void openWhatsNew() {
        if (newsOverlay != null) return;
        newsOverlay = new FrameLayout(getContext());
        newsOverlay.setBackgroundColor(0xE804060B);
        newsOverlay.setClickable(true);

        final LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(36, 26, 36, 26);
        card.setBackground(makeRounded(0xFC0C111C, 26f, withAlpha(theme.accent, 0x88), 2));

        final float ns = Math.min(1.16f, menuTextScale());
        final int ver = installedVersion();

        // Top Header: Title + Tabs (Highlights | Technical Changelog) + Got it
        LinearLayout hdr = new LinearLayout(getContext());
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = newsText("What\u2019s New" + (ver > 0 ? "  \u00B7  mirror" + ver : ""), 28f * ns, Color.WHITE, true);
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView tabHighlights = newsTabPill("Highlights", ns);
        final TextView tabChangelog = newsTabPill("Technical Changelog", ns);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tcLp.setMargins(12, 0, 0, 0);
        hdr.addView(tabHighlights);
        hdr.addView(tabChangelog, tcLp);

        TextView tourBtn = newsText("Show me (Tour)", 18f * ns, 0xFFFDE68A, true);
        tourBtn.setGravity(Gravity.CENTER);
        tourBtn.setPadding(22, 12, 22, 12);
        tourBtn.setBackground(makeRounded(0x28F59E0B, 14f, 0x99F59E0B, 1));
        tourBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                closeWhatsNew();
                post(new Runnable() {
                    @Override public void run() {
                        if (!disposed) openCoachTour(null, false);
                    }
                });
            }
        });
        LinearLayout.LayoutParams tourLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tourLp.setMargins(14, 0, 0, 0);
        hdr.addView(tourBtn, tourLp);

        TextView okBtn = newsText("Got it", 20f * ns, Color.WHITE, true);
        okBtn.setGravity(Gravity.CENTER);
        okBtn.setPadding(28, 12, 28, 12);
        okBtn.setBackground(makeRounded(withAlpha(theme.accent, 0x44), 14f, withAlpha(theme.accent, 0xEE), 2));
        okBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeWhatsNew(); } });
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        okLp.setMargins(18, 0, 0, 0);
        hdr.addView(okBtn, okLp);

        LinearLayout.LayoutParams hdrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hdrLp.setMargins(0, 0, 0, 18);
        card.addView(hdr, hdrLp);

        // Scrollable content body
        final android.widget.ScrollView scroller = new android.widget.ScrollView(getContext());
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setFillViewport(true);
        newsPanelScroll = scroller;
        final LinearLayout body = new LinearLayout(getContext());
        body.setOrientation(LinearLayout.VERTICAL);
        scroller.addView(body);
        card.addView(scroller, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final int[] tab = {0}; // 0 = Feature Discovery Highlights, 1 = Full Technical Changelog
        final Runnable renderTab = new Runnable() {
            @Override public void run() {
                body.removeAllViews();
                scroller.scrollTo(0, 0);
                boolean hi = (tab[0] == 0);
                tabHighlights.setBackground(makeRounded(hi ? withAlpha(theme.accent, 0x38) : 0x14FFFFFF, 14f,
                    hi ? withAlpha(theme.accent, 0xDD) : 0x22FFFFFF, hi ? 2 : 1));
                tabHighlights.setTextColor(hi ? Color.WHITE : 0xFF94A3B8);
                tabChangelog.setBackground(makeRounded(!hi ? withAlpha(theme.accent, 0x38) : 0x14FFFFFF, 14f,
                    !hi ? withAlpha(theme.accent, 0xDD) : 0x22FFFFFF, !hi ? 2 : 1));
                tabChangelog.setTextColor(!hi ? Color.WHITE : 0xFF94A3B8);

                if (hi) {
                    List<CarNews.Highlight> cards = CarNews.highlightsForVehicle(ver);
                    for (int i = 0; i < cards.size(); i += 2) {
                        LinearLayout row = new LinearLayout(getContext());
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        View leftCard = buildNewsFeatureCard(cards.get(i), ns);
                        leftCard.setMinimumHeight(178);
                        row.addView(leftCard,
                            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                        View spacer = new View(getContext());
                        row.addView(spacer, new LinearLayout.LayoutParams(16, 1));
                        if (i + 1 < cards.size()) {
                            View rightCard = buildNewsFeatureCard(cards.get(i + 1), ns);
                            rightCard.setMinimumHeight(178);
                            row.addView(rightCard,
                                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                        } else {
                            row.addView(new View(getContext()), new LinearLayout.LayoutParams(0, 1, 1f));
                        }
                        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        rLp.setMargins(0, 0, 0, 14);
                        body.addView(row, rLp);
                    }
                    List<CarNews.MinorFix> fixes = CarNews.minorFixesForVehicle(ver);
                    if (!fixes.isEmpty()) {
                        LinearLayout fixBox = new LinearLayout(getContext());
                        fixBox.setOrientation(LinearLayout.VERTICAL);
                        fixBox.setPadding(22, 16, 22, 16);
                        fixBox.setBackground(makeRounded(0xFF101622, 16f, 0x20FFFFFF, 1));
                        TextView fHdr = newsText("MINOR IMPROVEMENTS & FIXES", 14f * ns, blendColor(theme.accent, Color.WHITE, 0.45f), true);
                        fHdr.setLetterSpacing(0.12f);
                        fixBox.addView(fHdr);
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < fixes.size(); i++) {
                            if (i > 0) sb.append('\n');
                            sb.append("\u2022  ").append(fixes.get(i).text);
                        }
                        TextView fBody = newsText(sb.toString(), 17f * ns, 0xFFCBD5E1, false);
                        fBody.setLineSpacing(5f, 1f);
                        LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        fbLp.setMargins(0, 8, 0, 0);
                        fixBox.addView(fBody, fbLp);
                        body.addView(fixBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    }
                } else {
                    for (int p = 0; p < CarNews.PAGES.length; p++) {
                        LinearLayout sec = new LinearLayout(getContext());
                        sec.setOrientation(LinearLayout.VERTICAL);
                        sec.setPadding(24, 18, 24, 18);
                        sec.setBackground(makeRounded(0xFF101622, 16f, 0x22FFFFFF, 1));
                        sec.addView(newsText(CarNews.title(p, ver), 20f * ns, Color.WHITE, true));
                        TextView tb = newsText(CarNews.body(p), 17.5f * ns, 0xFFCBD5E1, false);
                        tb.setLineSpacing(6f, 1f);
                        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        tbLp.setMargins(0, 10, 0, 0);
                        sec.addView(tb, tbLp);
                        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        sLp.setMargins(0, 0, 0, 14);
                        body.addView(sec, sLp);
                    }
                }
            }
        };

        tabHighlights.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { tab[0] = 0; renderTab.run(); } });
        tabChangelog.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { tab[0] = 1; renderTab.run(); } });
        renderTab.run();

        newsOverlay.addView(card, new FrameLayout.LayoutParams(1640, 624, Gravity.CENTER));
        addView(newsOverlay, new FrameLayout.LayoutParams(-1, -1));
    }

    private void showCoachTourAfterStartup() {
        int now = installedVersion();
        boolean moving = listener != null && listener.isVehicleMoving();
        String seen = prefs.getString("coach_tour_seen", "");
        if (!CoachTourLogic.shouldAutoShow(now, seen, prefs.getBoolean(KEY_SAFETY_ACCEPTED, false), moving, newsOverlay != null)) return;
        postDelayed(new Runnable() {
            @Override public void run() {
                if (disposed || coachOverlay != null || newsOverlay != null || isMenuOpen()) return;
                if (listener != null && listener.isVehicleMoving()) return;
                openCoachTour(null, false);
            }
        }, 650L);
    }

    /** Safe public dismissal helper so Hardware Home/Back/error recovery can always tear down an active tour. */
    public boolean dismissTourIfOpen() {
        if (coachOverlay == null) return false;
        closeCoachTour();
        return true;
    }

    private void closeCoachTour() {
        if (coachOverlay == null) return;
        CoachTourOverlayView v = coachOverlay;
        coachOverlay = null;
        try { removeView(v); } catch (Throwable ignored) { }
    }

    private void openCoachTour(String categoryFilter, boolean includeSeen) {
        try {
            if (coachOverlay != null) closeCoachTour();
            int now = installedVersion();
            String seen = prefs.getString("coach_tour_seen", "");
            CoachTourLogic.Session session = CoachTourLogic.startSession(now, categoryFilter, seen, includeSeen);
            if (!session.isActive() && !includeSeen) {
                // If every tip was already seen and user clicked "Show me (Tour)", replay all tips cleanly.
                session = CoachTourLogic.startSession(now, categoryFilter, seen, true);
            }
            if (!session.isActive()) return;
            coachOverlay = new CoachTourOverlayView(
                getContext(), session, theme.accent, menuTextScale(),
                new CoachTourOverlayView.AnchorResolver() {
                    @Override public RectF resolveAnchor(String anchorId, int pw, int ph) {
                        return resolveTourAnchorRect(anchorId, pw, ph);
                    }
                },
                new CoachTourOverlayView.Callbacks() {
                    @Override public void onPersistSeen(String seenCsv) {
                        prefs.edit().putString("coach_tour_seen", seenCsv).apply();
                    }
                    @Override public void onFinished(String seenCsv) {
                        prefs.edit().putString("coach_tour_seen", seenCsv).apply();
                        closeCoachTour();
                    }
                });
            addView(coachOverlay, new FrameLayout.LayoutParams(-1, -1));
            coachOverlay.bringToFront();
        } catch (Throwable t) {
            android.util.Log.e("RDX.LAUNCHER", "OPEN_COACH_TOUR_FAILED cat=" + categoryFilter, t);
            closeCoachTour();
        }
    }

    private void closeQuickActions() {
        if (quickActionsOverlay == null) return;
        removeView(quickActionsOverlay);
        quickActionsOverlay = null;
    }

    private void openQuickActions() {
        if (quickActionsOverlay != null) { closeQuickActions(); return; }
        final String hiddenCsv = prefs.getString(key("qa_hidden"), "");
        quickActionsOverlay = new QuickActionsOverlayView(
            getContext(), theme.accent, menuTextScale(), hiddenCsv,
            new QuickActionsOverlayView.Host() {
                @Override public String subtitleFor(String id) {
                    if (QuickActionsLogic.ACT_CONNECT.equals(id)) {
                        return phoneConnected ? "Connected \u00B7 Tap to refresh" : "Standby \u00B7 Tap to reconnect";
                    }
                    if (QuickActionsLogic.ACT_PRESET.equals(id)) {
                        return CockpitLogic.presetSpec(activeLayoutPreset()).label + " \u00B7 Tap to cycle";
                    }
                    if (QuickActionsLogic.ACT_SWITCHER.equals(id)) {
                        return "Alt+Tab active screens";
                    }
                    if (QuickActionsLogic.ACT_BRIGHTNESS.equals(id)) {
                        return QuickActionsLogic.dimLabel(setting("dim", 2));
                    }
                    if (QuickActionsLogic.ACT_SMART_RESUME.equals(id)) {
                        return smartResumeEnabled() ? "ON \u00B7 Last screen" : "OFF \u00B7 Manual start";
                    }
                    if (QuickActionsLogic.ACT_DRIVER.equals(id)) {
                        return driverSlotLabel(driver) + " \u00B7 Tap to switch";
                    }
                    if (QuickActionsLogic.ACT_UPDATES.equals(id)) {
                        int latest = prefs.getInt("vehicle_latest", 0);
                        int cur = installedVersion();
                        return (latest > cur && cur > 0) ? ("Update mirror" + latest + " ready") : ("mirror" + cur + " \u00B7 Up to date");
                    }
                    return "";
                }
                @Override public boolean isHighlighted(String id) {
                    if (QuickActionsLogic.ACT_CONNECT.equals(id)) return phoneConnected;
                    if (QuickActionsLogic.ACT_SMART_RESUME.equals(id)) return smartResumeEnabled();
                    if (QuickActionsLogic.ACT_UPDATES.equals(id)) {
                        int latest = prefs.getInt("vehicle_latest", 0);
                        return latest > installedVersion() && installedVersion() > 0;
                    }
                    return false;
                }
                @Override public void onExecute(String id) {
                    if (QuickActionsLogic.ACT_CONNECT.equals(id)) {
                        if (listener != null) connectionNote = listener.onRetryCast();
                    } else if (QuickActionsLogic.ACT_PRESET.equals(id)) {
                        applyLayoutPreset(CockpitLogic.nextBuiltInPreset(activeLayoutPreset()));
                    } else if (QuickActionsLogic.ACT_SWITCHER.equals(id)) {
                        closeQuickActions();
                        if (listener != null) listener.onOpenQuickSwitcher();
                        return;
                    } else if (QuickActionsLogic.ACT_SLEEP.equals(id)) {
                        sleepScreen();
                        return;
                    } else if (QuickActionsLogic.ACT_BRIGHTNESS.equals(id)) {
                        int next = QuickActionsLogic.nextDimLevel(setting("dim", 2));
                        prefs.edit().putInt(key("dim"), next).apply();
                        applyThemeAndApps();
                    } else if (QuickActionsLogic.ACT_SMART_RESUME.equals(id)) {
                        prefs.edit().putInt(key("smart_resume"), smartResumeEnabled() ? 0 : 1).apply();
                    } else if (QuickActionsLogic.ACT_DRIVER.equals(id)) {
                        switchDriverProfile((driver + 1) % 3);
                    } else if (QuickActionsLogic.ACT_UPDATES.equals(id)) {
                        closeQuickActions();
                        section = 5;
                        openMenu();
                        return;
                    }
                    if (quickActionsOverlay != null) {
                        quickActionsOverlay.rebuildTiles(prefs.getString(key("qa_hidden"), ""));
                    }
                }
                @Override public void onCustomize() {
                    closeQuickActions();
                    section = 4;
                    openMenu();
                }
                @Override public void onClose() {
                    closeQuickActions();
                }
            });
        addView(quickActionsOverlay, new FrameLayout.LayoutParams(-1, -1));
        quickActionsOverlay.bringToFront();
    }

    private RectF resolveTourAnchorRect(String anchorId, int pw, int ph) {
        if (CoachTourLogic.ANCHOR_SIDE_PANEL.equals(anchorId)) {
            return new RectF(pw - 138f, ph * 0.14f, pw - 16f, ph * 0.86f);
        }
        View target = null;
        if (CoachTourLogic.ANCHOR_CARDS.equals(anchorId)) target = cardsScroll;
        else if (CoachTourLogic.ANCHOR_MENU.equals(anchorId)) target = menuBtn;
        else if (CoachTourLogic.ANCHOR_DRIVER.equals(anchorId)) {
            target = (qdDriverPill != null && qdDriverPill.getVisibility() == View.VISIBLE) ? qdDriverPill
                : (phonePill != null && phonePill.getVisibility() == View.VISIBLE ? phonePill : greetingView);
        }
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) return null;
        int[] rootLoc = new int[2];
        int[] tgtLoc = new int[2];
        getLocationOnScreen(rootLoc);
        target.getLocationOnScreen(tgtLoc);
        float l = tgtLoc[0] - rootLoc[0];
        float t = tgtLoc[1] - rootLoc[1];
        return new RectF(l, t, l + target.getWidth(), t + target.getHeight());
    }

    private TextView newsTabPill(String label, float ns) {
        TextView t = newsText(label, 18f * ns, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(22, 11, 22, 11);
        t.setClickable(true);
        t.setFocusable(true);
        return t;
    }

    private View buildNewsFeatureCard(CarNews.Highlight h, float ns) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(22, 18, 22, 18);
        int border = h.controlChange ? withAlpha(theme.accent, 0xAA) : 0x26FFFFFF;
        box.setBackground(makeRounded(h.controlChange ? withAlpha(theme.accent, 0x16) : 0xFF111724, 18f, border, h.controlChange ? 2 : 1));

        LinearLayout top = new LinearLayout(getContext());
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView icon = newsText(newsIconGlyph(h.icon), 18f, Color.WHITE, true);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(makeRounded(withAlpha(theme.accent, 0x38), 10f, withAlpha(theme.accent, 0xAA), 1));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(40, 40);
        iLp.setMargins(0, 0, 12, 0);
        top.addView(icon, iLp);

        TextView name = newsText(h.title, 21f * ns, Color.WHITE, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = newsText(h.controlChange ? "CONTROL  \u00B7  " + h.scopeBadge() : h.scopeBadge(),
            12f * ns, h.controlChange ? Color.WHITE : 0xFFCBD5E1, true);
        badge.setPadding(10, 4, 10, 4);
        badge.setBackground(makeRounded(h.controlChange ? withAlpha(theme.accent, 0x55) : 0x18FFFFFF, 8f, 0, 0));
        top.addView(badge, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(top);

        TextView sum = newsText(h.summary, 17f * ns, 0xFFE2E8F0, false);
        sum.setLineSpacing(3f, 1f);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.setMargins(0, 10, 0, 6);
        box.addView(sum, sumLp);

        TextView how = newsText("How to use: " + h.howTo, 15.5f * ns, 0xFF94A3B8, false);
        how.setLineSpacing(3f, 1f);
        LinearLayout.LayoutParams howLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        howLp.setMargins(0, 0, 0, 10);
        box.addView(how, howLp);

        if (h.settingsPath != null && !h.settingsPath.isEmpty()) {
            TextView path = newsText(h.settingsPath.replace("->", "\u2192"), 14.5f * ns, blendColor(theme.accent, Color.WHITE, 0.55f), true);
            path.setPadding(12, 6, 12, 6);
            path.setBackground(makeRounded(0x16FFFFFF, 10f, 0x22FFFFFF, 1));
            box.addView(path, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return box;
    }

    private static String newsIconGlyph(String icon) {
        if ("switcher".equals(icon)) return "\u21C4";
        if ("grid".equals(icon)) return "\u25A6";
        if ("ota".equals(icon)) return "\u2193";
        if ("gauge".equals(icon)) return "\u25CE";
        if ("touchpad".equals(icon)) return "\u25C9";
        if ("split".equals(icon)) return "\u25EB";
        return "\u2605";
    }

    private TextView newsButton(LinearLayout row, String label) {
        TextView b = newsText(label, 22f * menuTextScale(), Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(28, 20, 28, 20);
        b.setBackground(makeRounded(0xFF1F2937, 18f, withAlpha(theme.accent, 0x88), 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(row.getChildCount() == 0 ? 0 : 16, 0, 0, 0);
        row.addView(b, lp);
        return b;
    }

    private TextView newsText(String text, float px, int color, boolean strong) {
        TextView v = new TextView(getContext());
        v.setText(text);
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        if (strong) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return v;
    }

    private void buildSafetyDisclaimerOverlay() {
        safetyOverlay = new FrameLayout(getContext());
        safetyOverlay.setBackgroundColor(0xE004060B);
        safetyOverlay.setClickable(true);

        safetyCard = new LinearLayout(getContext());
        safetyCard.setOrientation(LinearLayout.VERTICAL);
        safetyCard.setPadding(48, 38, 48, 36);
        safetyCard.setBackground(makeRounded(0xFC0C111C, 28f, withAlpha(theme.accent, 0x88), 2));

        TextView kicker = new TextView(getContext());
        kicker.setText("SAFETY & OPERATOR RESPONSIBILITY NOTICE");
        kicker.setTextColor(theme.accent);
        kicker.setTypeface(null, Typeface.BOLD);
        kicker.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f);
        kicker.setLetterSpacing(0.16f);
        safetyCard.addView(kicker);

        TextView heading = new TextView(getContext());
        heading.setText("For Parked & Passenger Use Only");
        heading.setTextColor(Color.WHITE);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        heading.setTextSize(TypedValue.COMPLEX_UNIT_PX, 32f);
        LinearLayout.LayoutParams hdLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hdLp.setMargins(0, 8, 0, 18);
        safetyCard.addView(heading, hdLp);

        TextView body = new TextView(getContext());
        body.setText(
            "Hackura Precision Launcher and its streaming companion are designed for parked use and passenger entertainment only. "
            + "Never watch video or interact with distracting screens while driving, and always obey all local traffic laws.\n\n"
            + "By selecting 'I Agree - Remember My Choice', you confirm that you are the vehicle owner or authorized operator and "
            + "accept 100% sole responsibility for how this software is used in this vehicle — including by any family member, guest, "
            + "or other driver who operates it.\n\n"
            + "This open-source software is provided 'AS IS' without warranty of any kind. The developers assume zero liability for "
            + "any accident, injury, citation, or damage arising from its use.");
        body.setTextColor(0xFFCBD5E1);
        body.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f);
        body.setLineSpacing(6f, 1.0f);
        LinearLayout.LayoutParams bdLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bdLp.setMargins(0, 0, 0, 28);
        safetyCard.addView(body, bdLp);

        TextView acceptBtn = new TextView(getContext());
        acceptBtn.setText("I Agree   \u00B7   Remember My Choice");
        acceptBtn.setTextColor(Color.WHITE);
        acceptBtn.setTypeface(null, Typeface.BOLD);
        acceptBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f);
        acceptBtn.setGravity(Gravity.CENTER);
        acceptBtn.setPadding(28, 20, 28, 20);
        acceptBtn.setBackground(makeRounded(0xFF16A34A, 18f, 0x8886EFAC, 2));
        acceptBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                prefs.edit()
                    .putBoolean(KEY_SAFETY_ACCEPTED, true)
                    .putLong("safety_disclaimer_v1_ts", System.currentTimeMillis())
                    .apply();
                safetyOverlay.setVisibility(View.GONE);
                showWhatsNewAfterUpdate();
                showCoachTourAfterStartup();
            }
        });
        safetyCard.addView(acceptBtn, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        safetyOverlay.addView(safetyCard, new FrameLayout.LayoutParams(1240, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        safetyOverlay.setVisibility(prefs.getBoolean(KEY_SAFETY_ACCEPTED, false) ? View.GONE : View.VISIBLE);
        addView(safetyOverlay, new FrameLayout.LayoutParams(-1, -1));
    }

    private final String[] sections = {"Appearance", "Home & Layout", "Cluster & Sport",
        "Apps & Media", "Controls", "System"};
    private final SharedPreferences prefs = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    /** Active driver profile slot (0..2); switches automatically per phone or manually in Home & Layout. */
    private int driver = Math.max(0, Math.min(2, prefs.getInt("driver", 0)));
    private int section, appPage;
    private int confirmResetSection = -1;
    private CockpitDial dial;
    private LinearLayout timeRow;
    private View dimmer;
    private String connectionNote = "";
    private String photoNote="";
    private final Runnable photoTimeout=new Runnable(){ public void run(){
        photoNote="";
        if(isMenuOpen() && section==0) refreshMenuContent();
    }};
    void photoSaved(int profile) {
        prefs.edit().putInt(CockpitLogic.key(profile,"wall"),4).apply();
        if(driver!=profile) return;
        clockHandler.removeCallbacks(photoTimeout);
        photoNote="Photo saved. Close to view the wallpaper.";
        wallpaperView.style=-1;
        applyThemeAndApps();
        if(isMenuOpen() && section==0) refreshMenuContent();
    }
    private String updateNote = "";
    private VehicleOtaManager.ValidationResult stagedOta;

    public void onOtaStaged(VehicleOtaManager.ValidationResult vr) {
        stagedOta = (vr != null && vr.ok) ? vr : null;
        if (stagedOta != null) {
            updateNote = "Verified update ready: " + stagedOta.versionName + " (tap Install Update while parked).";
        }
        if (isMenuOpen() && section == 5) refreshMenuContent();
    }

    private String key(String name) { return CockpitLogic.key(driver, name); }
    private int setting(String name, int fallback) { return prefs.getInt(key(name), fallback); }
    float pad(float value) { return CockpitLogic.map(value, setting("response", 1)); }
    int padResponse() { return setting("response", 1); }
    boolean trackpadMode() { return setting("pointer_mode", 0) == 1; }
    int textSizeMode() { return CockpitLogic.normalizeTextSize(setting("text_size", 0)); }
    int volumeHudStyle() { return CockpitLogic.normalizeVolumeHudStyle(setting("vol_hud_style", 0)); }
    int clusterMode() {
        int m = setting("cluster_mid", 1);
        if (m == NowPlayingMidLogic.MID_NOW_PLAYING) return m;
        if (m >= SportCockpitMidRenderer.MID_SPORT_G_SPEED && m <= SportCockpitMidRenderer.MID_IDS_PERF_BAR) return m;
        return CockpitLogic.normalizeClusterMode(m);
    }
    int nowPlayingMidStyle() {
        return NowPlayingMidLogic.normalizeStyle(setting("cluster_np_style", NowPlayingMidLogic.STYLE_MEDIA_ONLY));
    }
    int clusterTopMode() { return CockpitLogic.normalizeClusterTop(setting("cluster_top", 0)); }
    float textScale() { return CockpitLogic.textScale(textSizeMode()); }
    float menuTextScale() { return CockpitLogic.menuTextScale(textSizeMode()); }
    int cursorDelay() { return CockpitLogic.cursorDelay(setting("cursor",1)); }
    float castGain() { return setting("gain",4) / 4f; }

    private java.util.Set<String> ids(String name) {
        String k = key(name);
        try {
            java.util.Set<String> s = prefs.getStringSet(k, null);
            return s == null ? new java.util.HashSet<String>() : new java.util.HashSet<String>(s);
        } catch (ClassCastException corrupted) {
            // Self-heal from mirror38 preset bug where "hidden" was written as a CSV String.
            java.util.Set<String> migrated = new java.util.HashSet<String>();
            try {
                String csv = prefs.getString(k, "");
                if (csv != null && !csv.trim().isEmpty()) {
                    String[] parts = csv.split(",");
                    for (int i = 0; i < parts.length; i++) {
                        String id = parts[i].trim();
                        if (!id.isEmpty()) migrated.add(id);
                    }
                }
            } catch (Throwable ignored) { }
            prefs.edit().remove(k).putStringSet(k, new java.util.HashSet<String>(migrated)).apply();
            Log.w(TAG, "REPAIRED_PREF_SET key=" + k + " count=" + migrated.size());
            return migrated;
        }
    }
    private List<String> orderedIds() {
        List<String> all = new ArrayList<String>(), saved = new ArrayList<String>();
        for (AppItem item : apps) all.add(item.id);
        try {
            JSONArray order = new JSONArray(prefs.getString(key("order"), "[]"));
            for (int i=0; i<order.length(); i++) saved.add(order.getString(i));
        } catch (org.json.JSONException ignored) { }
        return CockpitLogic.arrange(all, saved, ids("favorites"));
    }
    private List<AppItem> arranged(boolean includeHidden) {
        List<AppItem> result = new ArrayList<AppItem>();
        java.util.Set<String> hidden = ids("hidden");
        java.util.Map<String, AppItem> byId = new java.util.HashMap<String, AppItem>();
        for (AppItem item : apps) byId.put(item.id,item);
        for (String id : orderedIds()) {
            AppItem item=byId.get(id);
            if (item!=null && (includeHidden || !hidden.contains(id))) {
                result.add(item);
            }
        }
        return result;
    }

    private void buildInCarMenuOverlay() {
        menuOverlay = new FrameLayout(getContext());
        menuOverlay.setBackgroundColor(0xFF070A10);
        menuOverlay.setVisibility(View.GONE);
        menuOverlay.setClickable(true);
        menuSheet = new LinearLayout(getContext());
        menuSheet.setClickable(true);
        menuSheet.setPadding(28, 20, 28, 20);
        menuOverlay.addView(menuSheet, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addView(menuOverlay, new FrameLayout.LayoutParams(-1, -1));

        settingsOverlay = new FrameLayout(getContext());
        settingsOverlay.setBackgroundColor(0xFF070A10);
        settingsOverlay.setVisibility(View.GONE);
        settingsOverlay.setClickable(true);
        addView(settingsOverlay, new FrameLayout.LayoutParams(-1, -1));

        sportOverlay = new FrameLayout(getContext());
        sportOverlay.setBackgroundColor(0xFF070A10);
        sportOverlay.setVisibility(View.GONE);
        sportOverlay.setClickable(true);
        addView(sportOverlay, new FrameLayout.LayoutParams(-1, -1));
    }

    private void openFullscreenHackuraSettings() {
        if (settingsOverlay == null) {
            if (listener != null) listener.onOpenSettings();
            return;
        }
        if (settingsView == null) {
            settingsView = new HackuraSettingsView(getContext(), true, false, new Runnable() {
                @Override public void run() {
                    if (settingsOverlay != null) settingsOverlay.setVisibility(View.GONE);
                }
            });
            settingsOverlay.addView(settingsView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            settingsView.refresh();
        }
        settingsOverlay.setVisibility(View.VISIBLE);
        settingsOverlay.bringToFront();
    }

    private LinearLayout row(LinearLayout parent, int height) {
        LinearLayout line = new LinearLayout(getContext());
        line.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(line,new LinearLayout.LayoutParams(-1,height));
        return line;
    }
    private TextView cell(LinearLayout line, String title, int size, int color, float weight, final String action, boolean selected) {
        TextView t = new TextView(getContext());
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(44f, size * menuTextScale()));
        t.setTextColor(selected ? theme.accent : color);
        t.setGravity(Gravity.CENTER_VERTICAL | (action==null ? Gravity.START : Gravity.CENTER_HORIZONTAL));
        t.setPadding(14,0,14,0);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setMaxLines(2);
        if (action!=null) {
            t.setSingleLine(true);
            t.setFocusable(true);
            t.setClickable(true);
            boolean rail = action.startsWith("section:");
            t.setTextColor(selected ? Color.WHITE : 0xFFC7CED9);
            t.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            t.setBackground(makeRounded(selected ? withAlpha(theme.accent, 0x3C) : rail ? 0x00000000 : 0x16FFFFFF,
                14, selected ? withAlpha(theme.accent, 0xDD) : (rail ? 0 : 0x22FFFFFF), selected ? 2 : (rail ? 0 : 1)));
            if (rail) {
                t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                t.setPadding(20, 0, 16, 0);
            }
            t.setOnClickListener(new OnClickListener(){public void onClick(View view){ performOption(action); }});
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,-1,weight);
        lp.setMargins(0,5,12,5);
        line.addView(t,lp);
        return t;
    }
    private void subHeader(LinearLayout panel, String label) {
        LinearLayout r = row(panel, 34);
        TextView t = new TextView(getContext());
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(22f, 16f * menuTextScale()));
        t.setTextColor(blendColor(theme.accent, Color.WHITE, 0.45f));
        t.setTypeface(null, Typeface.BOLD);
        t.setLetterSpacing(0.14f);
        t.setSingleLine(true);
        t.setPadding(4, 4, 14, 0);
        r.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View div = new View(getContext());
        div.setBackgroundColor(0x28FFFFFF);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, 1, 1f);
        dlp.setMargins(0, 4, 12, 0);
        r.addView(div, dlp);
    }
    private TextView mutedPill(LinearLayout line, String label, float weight) {
        TextView t = new TextView(getContext());
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(28f, 20f * menuTextScale()));
        t.setTextColor(0xFF64748B);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(12, 0, 12, 0);
        t.setBackground(makeRounded(0x0AFFFFFF, 14, 0x14FFFFFF, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, weight);
        lp.setMargins(0, 5, 12, 5);
        line.addView(t, lp);
        return t;
    }
    private void choice(LinearLayout line,String label,String action,boolean active) {
        cell(line,label,22,Color.WHITE,1f,action,active);
    }
    private void note(LinearLayout panel,String text) {
        cell(row(panel,48),text,19,0xFFB9C7DA,1f,null,false);
    }
    private void options(LinearLayout panel,String title,String name,int current,String... labels) {
        optionsH(panel,64,title,name,current,labels);
    }
    private void optionsH(LinearLayout panel,int height,String title,String name,int current,String... labels) {
        LinearLayout line=row(panel,Math.max(height, 60));
        cell(line,title,22,Color.WHITE,labels.length>=5 ? 1.15f : 1.25f,null,false);
        int textSz = labels.length >= 6 ? 19 : (labels.length >= 5 ? 20 : 22);
        for(int i=0;i<labels.length;i++) cell(line,labels[i],textSz,Color.WHITE,1f,name+":"+i,current==i);
    }

    private void refreshMenuContent() {
        if (menuSheet == null) return;
        section = Math.max(0, Math.min(sections.length - 1, section));
        final int savedScrollY = (menuPanelScroll != null && lastMenuSection == section) ? menuPanelScroll.getScrollY() : 0;
        lastMenuSection = section;
        menuSheet.removeAllViews();
        menuSheet.setBackgroundColor(0xFF0A0E16);

        boolean rightRail = panelSide() == 1;
        LinearLayout rail = new LinearLayout(getContext());
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setBackground(makeRounded(0xFF0E1420, 18, 0x22FFFFFF, 1));
        rail.setPadding(12, 12, 12, 12);
        cell(row(rail, 64), "COCKPIT MENU", 20, 0xFFC7CED9, 1, null, false).setLetterSpacing(0.14f);
        for (int i = 0; i < sections.length; i++) {
            boolean active = (section == i);
            TextView rt = cell(row(rail, 88), "", 22, Color.WHITE, 1f, "section:" + i, active);
            rt.setText(MenuCatIcon.label(i, sections[i], active ? Color.WHITE : 0xFF94A3B8));
        }

        LinearLayout panelOuter = new LinearLayout(getContext());
        panelOuter.setOrientation(LinearLayout.VERTICAL);
        panelOuter.setPadding(rightRail ? 0 : 32, 0, rightRail ? 32 : 0, 0);

        if (rightRail) {
            menuSheet.addView(panelOuter, new LinearLayout.LayoutParams(0, -1, 1f));
            menuSheet.addView(rail, new LinearLayout.LayoutParams(356, -1));
        } else {
            menuSheet.addView(rail, new LinearLayout.LayoutParams(356, -1));
            menuSheet.addView(panelOuter, new LinearLayout.LayoutParams(0, -1, 1f));
        }

        LinearLayout title = row(panelOuter, 66);
        cell(title, sections[section] + (ownerName().isEmpty() ? "" : "  \u00B7  " + ownerName()), 30, Color.WHITE, 4.4f, null, false);
        if (CockpitLogic.categoryResetKeys(section).length > 0) {
            cell(title, "Reset", 20, 0xFFCBD5E1, 0.9f, "reset_ask", confirmResetSection == section);
        }
        choice(title, "Close", "close", false);

        if (confirmResetSection == section) {
            LinearLayout conf = row(panelOuter, 60);
            conf.setBackground(makeRounded(0x28F59E0B, 14, 0x88F59E0B, 1));
            cell(conf, "Reset " + sections[section] + " to default? Keeps profiles, wallpapers & pairings.", 19, 0xFFFDE68A, 3.3f, null, false);
            cell(conf, "Confirm Reset", 19, Color.WHITE, 1.15f, "reset_confirm", true);
            cell(conf, "Cancel", 19, Color.WHITE, 0.85f, "reset_cancel", false);
        }

        android.widget.ScrollView panelScroll = new android.widget.ScrollView(getContext());
        panelScroll.setFillViewport(true);
        panelScroll.setVerticalScrollBarEnabled(false);
        menuPanelScroll = panelScroll;
        LinearLayout panel = new LinearLayout(getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        panelScroll.addView(panel);
        panelOuter.addView(panelScroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final View[] appPanelsAnchor = new View[1];
        boolean exp = SportCockpitService.EXPERIMENTAL_FEATURES;
        switch(section) {
        case 0: // 1. Appearance (Theme & Display, Wallpaper, Animations)
            subHeader(panel, "THEME COLOR");
            note(panel, "Pick one color for Hackura.");
            menuThemeRow = row(panel, 94);
            buildSwatches();
            if (exp) {
                LinearLayout smartThemeRow = row(panel, 60);
                cell(smartThemeRow, "Match Drive Mode", 21, Color.WHITE, 1.35f, null, false);
                choice(smartThemeRow, "Off", "ids_theme_sync:0", setting("ids_theme_sync", 1) == 0);
                choice(smartThemeRow, "Sport View", "ids_theme_sync:1", setting("ids_theme_sync", 1) == 1);
                choice(smartThemeRow, "Everywhere", "ids_theme_sync:2", setting("ids_theme_sync", 1) == 2);
                cell(smartThemeRow, "Sport Colors", 21, Color.WHITE, 1.15f, null, false);
                choice(smartThemeRow, "Night", "auto_day_night:0", setting("auto_day_night", 1) == 0);
                choice(smartThemeRow, "Auto", "auto_day_night:1", setting("auto_day_night", 1) == 1);
                note(panel, setting("ids_theme_sync", 1) == 2
                    ? "Snow, Comfort, Sport and Sport+ change the color of Hackura and its cluster gauges. Turn the dial once to start."
                    : setting("ids_theme_sync", 1) == 1
                    ? "Snow, Comfort, Sport and Sport+ replace your color only in Sport View and Sport gauges."
                    : "Sport View and Sport gauges always use your color.");
            }
            subHeader(panel, "DISPLAY");
            optionsH(panel, 60, "Brightness", "dim", setting("dim", 2), "60%", "80%", "100%");
            optionsH(panel, 60, "Text Size", "text_size", textSizeMode(), "Standard", "Large", "Extra Large");
            optionsH(panel, 60, "Volume Popup", "vol_hud_style", volumeHudStyle(), "Precision Pill", "Compact Slim", "Bottom Bar");
            if (!AppSettings.volumeDisplay(getContext())) note(panel, "Volume Popup is off in Hackura Settings > General, so this style is not used.");
            subHeader(panel, "WALLPAPER");
            LinearLayout wallRow = row(panel, 62);
            cell(wallRow, "Wallpaper", 21, Color.WHITE, 1.1f, null, false);
            String[] walls = {"Sport", "Aurora", "Minimal", "File", "Phone"};
            int curWall = setting("wall", 0);
            for (int i = 0; i < walls.length; i++) cell(wallRow, walls[i], 19, Color.WHITE, 0.88f, "wall:" + i, curWall == i);
            cell(wallRow, "Receive Photo", 19, Color.WHITE, 1.25f, "receive", false);
            if (photoNote.length() > 0 || curWall >= 3) {
                cell(row(panel, 36), photoNote.length() > 0 ? photoNote : wallpaperView.photoStatus, 18, 0xFFB9C7DA, 1f, null, false);
            }
            subHeader(panel, "ANIMATIONS");
            optionsH(panel, 62, "Entrance", "entrance", entranceMode(), "Instant", "Fade", "Glide", "Zoom", "Cascade", "Horizon");
            optionsH(panel, 60, "Welcome", "welcome_mode", welcomeMode(), "Off", "Precision", "Sport");
            break;

        case 1: // 2. Home & Layout (Clock, Layout, Driver)
            subHeader(panel, "CLOCK");
            LinearLayout clkRow1 = row(panel, 60);
            cell(clkRow1, "Clock Style", 21, Color.WHITE, 1.2f, null, false);
            cell(clkRow1, "Minimal", 21, Color.WHITE, 1f, "clock_style:0", clockStyle() == 0);
            cell(clkRow1, "Chrono", 21, Color.WHITE, 1f, "clock_style:1", clockStyle() == 1);
            cell(clkRow1, "Sport", 21, Color.WHITE, 1f, "clock_style:2", clockStyle() == 2);
            cell(clkRow1, "Stacked", 21, Color.WHITE, 1f, "clock_style:3", clockStyle() == 3);
            LinearLayout clkRow2 = row(panel, 60);
            cell(clkRow2, "", 21, Color.WHITE, 1.2f, null, false);
            cell(clkRow2, "Classic", 21, Color.WHITE, 1f, "clock_style:4", clockStyle() == 4);
            cell(clkRow2, "GT Digital", 21, Color.WHITE, 1f, "clock_style:5", clockStyle() == 5);
            cell(clkRow2, "Tacho", 21, Color.WHITE, 1f, "clock_style:6", clockStyle() == 6);
            cell(clkRow2, "", 21, Color.WHITE, 1f, null, false);
            LinearLayout fmtDate = row(panel, 60);
            cell(fmtDate, "Time Format", 21, Color.WHITE, 1.15f, null, false);
            choice(fmtDate, "12h", "hours:0", setting("hours", 0) == 0);
            choice(fmtDate, "24h", "hours:1", setting("hours", 0) == 1);
            cell(fmtDate, "Show Date", 21, Color.WHITE, 1.05f, null, false);
            choice(fmtDate, "Hidden", "date:0", setting("date", 1) == 0);
            choice(fmtDate, "Visible", "date:1", setting("date", 1) == 1);

            subHeader(panel, "POSITION & STARTUP");
            LinearLayout layRow = row(panel, 62);
            cell(layRow, "Panel Position", 21, Color.WHITE, 1.15f, null, false);
            choice(layRow, "Left", "side:0", panelSide() == 0);
            choice(layRow, "Right", "side:1", panelSide() == 1);
            cell(layRow, "Startup", 21, Color.WHITE, 0.85f, null, false);
            choice(layRow, "Launcher", "boot:1", startInLauncher);
            choice(layRow, "Android Auto", "boot:0", !startInLauncher);

            subHeader(panel, "LAYOUT PRESET");
            note(panel, "A preset sets the widget, layout mode and visible apps together. Change any of them and it becomes Custom.");
            int curPreset = activeLayoutPreset();
            LinearLayout preRow = row(panel, 62);
            cell(preRow, "Preset", 21, Color.WHITE, 1.0f, null, false);
            choice(preRow, "Minimal", "preset:0", curPreset == CockpitLogic.PRESET_MINIMAL);
            choice(preRow, "Standard", "preset:1", curPreset == CockpitLogic.PRESET_STANDARD);
            choice(preRow, "Full", "preset:2", curPreset == CockpitLogic.PRESET_FULL);
            cell(preRow, curPreset == CockpitLogic.PRESET_CUSTOM ? "\u25CF Custom" : "Custom",
                19, curPreset == CockpitLogic.PRESET_CUSTOM ? 0xFFFDE68A : 0xFF64748B, 0.9f, null, false);
            optionsH(panel, 62, "Idle Widget", "widget", widgetMode(), "Quick", "Trip", "Status", "Clean", "Speed");

            subHeader(panel, "APP PANELS");
            appPanelsAnchor[0] = panel.getChildAt(panel.getChildCount() - 1);
            int curLayoutMode = layoutMode();
            LinearLayout modeRow = row(panel, 62);
            cell(modeRow, "Layout Mode", 21, Color.WHITE, 1.15f, null, false);
            choice(modeRow, "Fixed", "layout_mode:0", curLayoutMode == CockpitLogic.LAYOUT_FIXED);
            choice(modeRow, "Adaptive", "layout_mode:1", curLayoutMode == CockpitLogic.LAYOUT_ADAPTIVE);
            cell(modeRow, "Restore Default", 20, 0xFFCBD5E1, 1.2f, "app_panels_reset", false);

            List<AppItem> allPanelApps = arranged(true);
            List<AppItem> visiblePanelApps = arranged(false);
            java.util.Set<String> hiddenPanelApps = ids("hidden");

            AppPanelPreviewView livePreview = new AppPanelPreviewView(
                getContext(), theme, curLayoutMode, panelSide() == 1, visiblePanelApps);
            LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 188);
            pvLp.setMargins(0, 6, 12, 10);
            panel.addView(livePreview, pvLp);

            note(panel, visiblePanelApps.size() + " of " + allPanelApps.size()
                + " apps visible  \u00B7  Hidden apps stay installed and keep all settings.");

            for (int i = 0; i < allPanelApps.size(); i += 2) {
                LinearLayout visRow = row(panel, 58);
                AppItem leftApp = allPanelApps.get(i);
                boolean leftOn = !hiddenPanelApps.contains(leftApp.id);
                cell(visRow, leftApp.name, 20, leftOn ? Color.WHITE : 0xFF64748B, 1.55f, null, false);
                choice(visRow, leftOn ? "ON" : "OFF", "toggle_vis:" + i, leftOn);

                if (i + 1 < allPanelApps.size()) {
                    AppItem rightApp = allPanelApps.get(i + 1);
                    boolean rightOn = !hiddenPanelApps.contains(rightApp.id);
                    cell(visRow, rightApp.name, 20, rightOn ? Color.WHITE : 0xFF64748B, 1.55f, null, false);
                    choice(visRow, rightOn ? "ON" : "OFF", "toggle_vis:" + (i + 1), rightOn);
                } else {
                    cell(visRow, "", 20, Color.WHITE, 2.55f, null, false);
                }
            }

            subHeader(panel, "DRIVER");
            LinearLayout drvProfRow = row(panel, 60);
            cell(drvProfRow, "Driver Profile", 21, Color.WHITE, 1.15f, null, false);
            choice(drvProfRow, driverSlotLabel(0), "driver:0", driver == 0);
            choice(drvProfRow, driverSlotLabel(1), "driver:1", driver == 1);
            choice(drvProfRow, driverSlotLabel(2), "driver:2", driver == 2);
            LinearLayout drvRow = row(panel, 50);
            cell(drvRow, "Active Name", 20, Color.WHITE, 1.15f, null, false);
            cell(drvRow, ownerName().isEmpty() ? "Set in Hackura Phone Settings (auto-assigns per phone)" : ownerName(),
                20, ownerName().isEmpty() ? 0xFF94A3B8 : Color.WHITE, 3.85f, null, false);
            break;

        case 2: // 3. Cluster & Sport (Instrument Cluster, Navigation, Sport Cockpit)
            int cMode = clusterMode();
            boolean npActive = cMode == NowPlayingMidLogic.MID_NOW_PLAYING;
            int npStyle = nowPlayingMidStyle();
            subHeader(panel, "WITHOUT A ROUTE");
            note(panel, "Pick one. It stays on the cluster until a route starts.");
            LinearLayout showRow = row(panel, 62);
            choice(showRow, "Off", "cluster_mid:0", cMode == 0);
            choice(showRow, "Digital", "cluster_mid:1", cMode == 1);
            choice(showRow, "Sport Arc", "cluster_mid:2", cMode == 2);
            choice(showRow, "Speed + Clock", "cluster_mid:4", cMode == 4);
            choice(showRow, "Now Playing", "cluster_np_pick:" + npStyle, npActive);
            LinearLayout showRow2 = row(panel, 62);
            choice(showRow2, setting("speed_kmh", 0) == 1 ? "0-100" : "0-60", "cluster_mid:3", cMode == 3);
            if (exp) {
                choice(showRow2, "G + Speed", "cluster_mid:5", cMode == 5);
                choice(showRow2, "G-Radar", "cluster_mid:6", cMode == 6);
                choice(showRow2, "IDS Bar", "cluster_mid:7", cMode == 7);
                cell(showRow2, "", 22, Color.WHITE, 1f, null, false);
            }
            // Settings of the selected view only: the rest would do nothing right now.
            if (npActive) {
                LinearLayout npRow = row(panel, 62);
                cell(npRow, "Now Playing", 21, Color.WHITE, 1.15f, null, false);
                choice(npRow, "Media Only", "cluster_np_pick:0", npStyle == NowPlayingMidLogic.STYLE_MEDIA_ONLY);
                choice(npRow, "Media + Speed", "cluster_np_pick:1", npStyle == NowPlayingMidLogic.STYLE_MEDIA_SPEED);
                choice(npRow, "Media + Road Info", "cluster_np_pick:2", npStyle == NowPlayingMidLogic.STYLE_MEDIA_ROAD);
                if (!AppSettings.feature(getContext(), AppSettings.TRACK_INFO)) note(panel, "Android Auto songs do not show: Track Info is off in Hackura Settings > General.");
            } else if (cMode != 0) {
                optionsH(panel, 62, "Top Line", "cluster_top", clusterTopMode(), "Auto", "Time", "Max Spd", "Altitude", "Compass");
            }
            if (cMode != 0) optionsH(panel, 62, "Gauge Position", "cluster_gauge_shift", setting("cluster_gauge_shift", 0), "Standard", "Right", "More Right");
            // Sport Cockpit has a G-meter too, whatever the cluster shows.
            if (exp) optionsH(panel, 62, "G-Force Axes", "g_axes", setting("g_axes", 0), "Standard", "90°", "180°", "270°");

            subHeader(panel, "DURING A ROUTE");
            if (!AppSettings.feature(getContext(), AppSettings.TURN_BY_TURN)) note(panel, "Not in use: Turn-by-Turn is off in Hackura Settings > General.");
            LinearLayout navRow = row(panel, 62);
            cell(navRow, "Show", 21, Color.WHITE, 0.8f, null, false);
            choice(navRow, "Turn Arrow", "cluster_nav_view:0", setting("cluster_nav_view", 0) == 0);
            choice(navRow, "Mini Map", "cluster_nav_view:1", setting("cluster_nav_view", 0) == 1);
            cell(navRow, "Speed", 21, Color.WHITE, 0.8f, null, false);
            choice(navRow, "Off", "cluster_nav_speed:0", setting("cluster_nav_speed", 1) == 0);
            choice(navRow, "On", "cluster_nav_speed:1", setting("cluster_nav_speed", 1) == 1);
            if (setting("cluster_nav_view", 0) == 1) {
                LinearLayout mapRow = row(panel, 62);
                cell(mapRow, "Map View", 21, Color.WHITE, 0.9f, null, false);
                choice(mapRow, "Standard", "cluster_map_shift:0", setting("cluster_map_shift", 0) == 0);
                choice(mapRow, "Left", "cluster_map_shift:1", setting("cluster_map_shift", 0) == 1);
                choice(mapRow, "More Left", "cluster_map_shift:2", setting("cluster_map_shift", 0) == 2);
                cell(mapRow, "Zoom", 21, Color.WHITE, 0.7f, null, false);
                choice(mapRow, "Standard", "cluster_map_zoom:0", setting("cluster_map_zoom", 0) == 0);
                choice(mapRow, "Close", "cluster_map_zoom:1", setting("cluster_map_zoom", 0) == 1);
            }
            note(panel, setting("cluster_nav_view", 0) == 1
                ? "Keep the map on the large side of Android Auto. If your car sits on the left of the Mini Map, choose Left or More Left. The HUD shows the same picture."
                : "The HUD shows the same picture as the cluster.");

            subHeader(panel, "UNITS");
            LinearLayout spdRow = row(panel, 62);
            cell(spdRow, "Speed Units", 21, Color.WHITE, 1.2f, null, false);
            choice(spdRow, "MPH", "speed_kmh:0", setting("speed_kmh", 0) == 0);
            choice(spdRow, "KM/H", "speed_kmh:1", setting("speed_kmh", 0) == 1);
            cell(spdRow, "Cluster Trip", 21, Color.WHITE, 1.0f, null, false);
            choice(spdRow, "Off", "cluster_trip:0", setting("cluster_trip", 0) == 0);
            choice(spdRow, setting("speed_kmh", 0) == 1 ? "Trip km" : "Trip mi", "cluster_trip:1", setting("cluster_trip", 0) == 1);
            if (exp) {
                subHeader(panel, "SPORT VIEW");
                LinearLayout svRow = row(panel, 62);
                cell(svRow, "Full-screen G-meter, speed and timers", 21, Color.WHITE, 2.6f, null, false);
                choice(svRow, "Open Sport View", "sport_ui", false);
            }
            break;

        case 3: // 4. Apps & Media (App Manager, Playback)
            subHeader(panel, "APP ORDER & FAVORITES");
            note(panel, "Favorites go first. To show or hide apps, use Home & Layout > App Panels.");
            List<AppItem> items = arranged(true);
            java.util.Set<String> stars = ids("favorites"), hidden = ids("hidden");
            int perPage = 4;
            int totalPages = Math.max(1, (items.size() + perPage - 1) / perPage);
            appPage = Math.min(appPage, totalPages - 1);
            for (int i = appPage * perPage; i < Math.min(items.size(), appPage * perPage + perPage); i++) {
                AppItem item = items.get(i);
                LinearLayout line = row(panel, 62);
                boolean appHidden = hidden.contains(item.id);
                cell(line, appHidden ? item.name + "  (hidden)" : item.name, 22, appHidden ? 0xFF64748B : Color.WHITE, 2.6f, null, false);
                choice(line, "Favorite", "star:" + i, stars.contains(item.id));
                for (int dir = -1; dir <= 1; dir += 2) {
                    int to = i + dir;
                    boolean can = to >= 0 && to < items.size() && stars.contains(item.id) == stars.contains(items.get(to).id);
                    if (can) cell(line, dir < 0 ? "Up" : "Down", 20, Color.WHITE, 0.85f, (dir < 0 ? "up:" : "down:") + i, false);
                    else mutedPill(line, dir < 0 ? "Up" : "Down", 0.85f);
                }
            }
            LinearLayout pages = row(panel, 58);
            cell(pages, "Page " + (appPage + 1) + " / " + totalPages, 20, 0xFFB9C7DA, 1.3f, null, false);
            if (appPage > 0) choice(pages, "Prev", "prev", false);
            else mutedPill(pages, "Prev", 1f);
            if ((appPage + 1) * perPage < items.size()) choice(pages, "Next", "next", false);
            else mutedPill(pages, "Next", 1f);
            choice(pages, "Phone Order", "order", false);
            optionsH(panel, 60, "Icon Style", "icons", setting("icons", 0), "Sport", "Brand Colors");

            subHeader(panel, "PLAYBACK");
            optionsH(panel, 60, "Split Screen Size", "split_small", setting("split_small", 0), "Large", "Small");
            optionsH(panel, 60, "Stream Audio", "gain", setting("gain", 4), "Mute", "25%", "50%", "75%", "100%");
            break;

        case 4: // 5. Controls (Touchpad + Side Panel Button / Quick Switcher)
            subHeader(panel, "SIDE PANEL BUTTON");
            int curBtnMode = sidePanelButtonMode();
            LinearLayout sbRow = row(panel, 64);
            cell(sbRow, "Button Mode", 21, Color.WHITE, 1.15f, null, false);
            choice(sbRow, "Direct Cycle", "side_btn_mode:0", curBtnMode == QuickSwitcherLogic.MODE_DIRECT);
            choice(sbRow, "Quick Switcher", "side_btn_mode:1", curBtnMode == QuickSwitcherLogic.MODE_QUICK_SWITCHER);
            choice(sbRow, "Hybrid", "side_btn_mode:2", curBtnMode == QuickSwitcherLogic.MODE_HYBRID);
            cell(sbRow, "Restore Defaults", 19, 0xFFCBD5E1, 1.15f, "switcher_reset", false);

            note(panel, curBtnMode == QuickSwitcherLogic.MODE_DIRECT
                ? "Direct Cycle: short press cycles screens immediately; hold opens Hackura Settings."
                : (curBtnMode == QuickSwitcherLogic.MODE_QUICK_SWITCHER
                    ? "Quick Switcher: short press opens the switcher; press again to advance; Back closes."
                    : "Hybrid: short press cycles screens; hold (~0.7s) opens Quick Switcher. Previews are parked-only."));
            if (AppSettings.feature(getContext(), AppSettings.SIDE_ASSISTANT)) {
                note(panel, "Not in use: a short press opens Gemini. Turn off Side Panel > Gemini in Hackura Settings > Buttons.");
            }
            if (curBtnMode != QuickSwitcherLogic.MODE_DIRECT) {
            subHeader(panel, "QUICK SWITCHER");
            optionsH(panel, 60, "Overlay Timeout", "switcher_timeout",
                QuickSwitcherLogic.normalizeTimeoutChoice(setting("switcher_timeout", QuickSwitcherLogic.TIMEOUT_8S)),
                "Off", "5 s", "8 s", "12 s", "20 s");

            LinearLayout swOptRow = row(panel, 60);
            cell(swOptRow, "Previews (Parked)", 20, Color.WHITE, 1.2f, null, false);
            choice(swOptRow, "Off", "switcher_thumbs:0", !quickSwitcherThumbsEnabled());
            choice(swOptRow, "On", "switcher_thumbs:1", quickSwitcherThumbsEnabled());
            cell(swOptRow, "App Order", 20, Color.WHITE, 0.95f, null, false);
            choice(swOptRow, "Recent", "switcher_order:0", quickSwitcherOrderMode() == QuickSwitcherLogic.ORDER_RECENT);
            choice(swOptRow, "Fixed", "switcher_order:1", quickSwitcherOrderMode() == QuickSwitcherLogic.ORDER_FIXED);

            QuickSwitcherPreviewView qsPreview = new QuickSwitcherPreviewView(
                getContext(), theme, curBtnMode, quickSwitcherThumbsEnabled(),
                quickSwitcherOrderMode(), setting("switcher_timeout", QuickSwitcherLogic.TIMEOUT_8S));
            LinearLayout.LayoutParams qsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 168);
            qsLp.setMargins(0, 6, 12, 10);
            panel.addView(qsPreview, qsLp);
            }


            subHeader(panel, "SMART RESUME");
            LinearLayout srRow = row(panel, 60);
            cell(srRow, "Smart Resume", 21, Color.WHITE, 1.35f, null, false);
            choice(srRow, "Off", "smart_resume:0", !smartResumeEnabled());
            choice(srRow, "On", "smart_resume:1", smartResumeEnabled());
            note(panel, "Smart Resume returns to Android Auto or the launcher after the phone reconnects. Apps never open by themselves; when you open one, it continues where you left it.");
            subHeader(panel, "QUICK ACTIONS BUTTONS");
            LinearLayout qaHead = row(panel, 56);
            cell(qaHead, "Turn on as many as you want.", 19, 0xFFB9C7DA, 3.2f, null, false);
            cell(qaHead, "Restore Defaults", 19, 0xFFCBD5E1, 1.2f, "qa_reset", false);
            java.util.Set<String> qaHidden = QuickActionsLogic.decodeHidden(prefs.getString(key("qa_hidden"), ""));
            for (int qi = 0; qi < QuickActionsLogic.ALL_ACTIONS.length; qi += 2) {
                LinearLayout qaRow = row(panel, 56);
                QuickActionsLogic.ActionSpec a1 = QuickActionsLogic.ALL_ACTIONS[qi];
                boolean on1 = !qaHidden.contains(a1.id);
                cell(qaRow, a1.title, 19, on1 ? Color.WHITE : 0xFF64748B, 1.55f, null, false);
                choice(qaRow, on1 ? "ON" : "OFF", "qa_toggle:" + a1.id, on1);
                if (qi + 1 < QuickActionsLogic.ALL_ACTIONS.length) {
                    QuickActionsLogic.ActionSpec a2 = QuickActionsLogic.ALL_ACTIONS[qi + 1];
                    boolean on2 = !qaHidden.contains(a2.id);
                    cell(qaRow, a2.title, 19, on2 ? Color.WHITE : 0xFF64748B, 1.55f, null, false);
                    choice(qaRow, on2 ? "ON" : "OFF", "qa_toggle:" + a2.id, on2);
                } else {
                    cell(qaRow, "", 19, Color.WHITE, 2.55f, null, false);
                }
            }

            subHeader(panel, "TOUCHPAD");
            optionsH(panel, 64, "Pointer Mode", "pointer_mode", setting("pointer_mode", 0), "Direct", "Trackpad");
            optionsH(panel, 64, "Pad Response", "response", setting("response", 1), "Precise", "Normal", "Fast");
            optionsH(panel, 64, "Auto-hide Cursor", "cursor", setting("cursor", 1), "1.8 s", "3.5 s", "6 s");
            note(panel, trackpadMode()
                ? "Trackpad: slide anywhere on the pad to move; press anywhere to click."
                : "Direct: each point on the pad maps 1:1 to the display.");
            break;

        case 5: // 6. System (Connectivity, Updates, About)
            subHeader(panel, "CONNECTIVITY");
            LinearLayout connRow = row(panel, 50);
            cell(connRow, phoneConnected ? "\u25CF  Phone Connected" : "\u25CB  Phone Standby",
                21, phoneConnected ? 0xFF22C55E : 0xFF94A3B8, 1.6f, null, false);
            String ips = MirrorReceiver.getAllLocalIpsSummary();
            cell(connRow, ips.isEmpty() ? "IP: Not detected" : ("IP: " + ips), 20, 0xFFCBD5E1, 2.4f, null, false);
            LinearLayout connBtns = row(panel, 62);
            choice(connBtns, "Refresh", "refresh", false);
            choice(connBtns, phoneConnected ? "Reconnect" : "Check Receiver", "retry", false);

            subHeader(panel, "UPDATES");
            String version = "Unavailable";
            try { version = getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0).versionName; }
            catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
            int latest = prefs.getInt("vehicle_latest", 0);
            boolean hasNewer = latest > installedVersion() && installedVersion() > 0;
            LinearLayout verRow = row(panel, 50);
            cell(verRow, "Vehicle Version:  " + version, 21, Color.WHITE, 2.4f, null, false);
            cell(verRow, hasNewer ? ("Update Available: mirror" + latest) : "Android " + android.os.Build.VERSION.RELEASE,
                20, hasNewer ? 0xFFF59E0B : 0xFF94A3B8, 1.8f, null, false);
            LinearLayout updBtns = row(panel, 62);
            choice(updBtns, "Check for Updates", "check_updates", false);
            choice(updBtns, "Check Local Update", "update", false);
            if (stagedOta != null && stagedOta.ok) {
                choice(updBtns, "Install " + stagedOta.versionName, "install_ota", true);
            }
            boolean wirelessOn = AppSettings.feature(getContext(), AppSettings.WIRELESS_AA);
            boolean wirelessPaused = AppSettings.wirelessPausedForOta(getContext());
            if (wirelessOn || wirelessPaused) {
                LinearLayout wRow = row(panel, 58);
                cell(wRow, wirelessPaused
                    ? "Wireless AA paused for update (auto-restores after install)"
                    : "Wireless AA is ON (auto-pauses on Install, or pause now for Wi-Fi OTA)",
                    18, wirelessPaused ? 0xFF22C55E : 0xFFF59E0B, 2.7f, null, false);
                choice(wRow, wirelessPaused ? "Resume Wireless AA" : "Pause Wireless AA",
                    wirelessPaused ? "ota_resume_wireless" : "ota_pause_wireless", wirelessPaused);
            }
            String sysMsg = updateNote.length() > 0 ? updateNote : connectionNote;
            if (sysMsg.length() > 0) cell(row(panel, 44), sysMsg, 19, 0xFFB9C7DA, 1f, null, false);

            subHeader(panel, "ABOUT");
            LinearLayout aboutBtns = row(panel, 64);
            choice(aboutBtns, "Hackura Settings", "settings", false);
            choice(aboutBtns, "What\u2019s New", "news", false);
            choice(aboutBtns, "Safety Notice", "safety", false);

            subHeader(panel, "INTERACTIVE FEATURE TOUR");
            LinearLayout tourBtns = row(panel, 62);
            choice(tourBtns, "Full Tour", "tour:all", false);
            choice(tourBtns, "Controls", "tour:controls", false);
            choice(tourBtns, "Layout & Profiles", "tour:layout", false);
            choice(tourBtns, "Updates", "tour:updates", false);
            break;
        }

        final android.widget.ScrollView targetScroll = panelScroll;
        final boolean jumpToAppPanels = scrollToAppPanelsOnOpen && section == 1 && appPanelsAnchor[0] != null;
        scrollToAppPanelsOnOpen = false;
        if (jumpToAppPanels) {
            final View anchor = appPanelsAnchor[0];
            targetScroll.post(new Runnable() {
                @Override public void run() {
                    if (!disposed) targetScroll.scrollTo(0, Math.max(0, anchor.getTop() - 8));
                }
            });
        } else if (savedScrollY > 0) {
            targetScroll.post(new Runnable() {
                @Override public void run() {
                    if (!disposed) targetScroll.scrollTo(0, savedScrollY);
                }
            });
        }
    }
    private void performOption(String command) {
        try {
            performOptionInternal(command);
        } catch (Throwable t) {
            android.util.Log.e("RDX.LAUNCHER", "PERFORM_OPTION_FAILED cmd=" + command, t);
            closeCoachTour();
        }
    }

    private void performOptionInternal(String command) {
        CockpitLogic.OptionCommand cmd = CockpitLogic.parseOptionCommand(command);
        String action = cmd.action;
        int value = cmd.intValue;
        String arg = cmd.arg;
        if ("close".equals(action)) { confirmResetSection = -1; closeMenu(); return; }
        if ("cluster_np_pick".equals(action)) {
            confirmResetSection = -1;
            int st = NowPlayingMidLogic.normalizeStyle(value);
            prefs.edit()
                .putInt(key("cluster_mid"), NowPlayingMidLogic.MID_NOW_PLAYING)
                .putInt(key("cluster_np_style"), st)
                .apply();
            applyThemeAndApps();
            refreshMenuContent();
            return;
        }
        if ("cluster_np_off".equals(action)) {
            confirmResetSection = -1;
            if (clusterMode() == NowPlayingMidLogic.MID_NOW_PLAYING) {
                prefs.edit().putInt(key("cluster_mid"), 0).apply();
                applyThemeAndApps();
            }
            refreshMenuContent();
            return;
        }
        if ("ota_pause_wireless".equals(action)) {
            confirmResetSection = -1;
            AppSettings.pauseWirelessForOta(getContext().getApplicationContext(), false);
            updateNote = "Wireless AA paused for Wi-Fi update. Car Wi-Fi can now connect to your hotspot (auto-restores after install).";
            refreshMenuContent();
            return;
        }
        if ("ota_resume_wireless".equals(action)) {
            confirmResetSection = -1;
            AppSettings.restoreWirelessAfterOta(getContext().getApplicationContext());
            updateNote = "Wireless AA resumed.";
            refreshMenuContent();
            return;
        }
        if ("sport_ui".equals(action)) {
            confirmResetSection = -1;
            closeMenu();
            openSportCockpitOverlay();
            return;
        }
        if ("reset_ask".equals(action)) {
            confirmResetSection = (confirmResetSection == section) ? -1 : section;
            refreshMenuContent();
            return;
        }
        if ("reset_cancel".equals(action)) {
            confirmResetSection = -1;
            refreshMenuContent();
            return;
        }
        if ("reset_confirm".equals(action)) {
            resetCategoryToDefaults(section);
            confirmResetSection = -1;
            refreshMenuContent();
            return;
        }
        if ("check_updates".equals(action)) {
            int latest = prefs.getInt("vehicle_latest", 0);
            int cur = installedVersion();
            if (latest > cur && cur > 0) {
                updateNote = "Update available: mirror" + latest + " (installed: mirror" + cur + ").";
            } else if (phoneConnected) {
                updateNote = "Vehicle app is up to date" + (cur > 0 ? (" (mirror" + cur + ").") : ".");
            } else {
                updateNote = "Connect Hackura on your phone to check for updates.";
            }
            refreshMenuContent();
            return;
        }
        if ("settings".equals(action)) { confirmResetSection = -1; openFullscreenHackuraSettings(); return; }
        if ("news".equals(action)) { confirmResetSection = -1; closeMenuImmediate(); openWhatsNew(); return; }
        if ("preset".equals(action)) {
            applyLayoutPreset(value);
            refreshMenuContent();
            return;
        }
        if ("qa_toggle".equals(action) && cmd.hasArg && !arg.isEmpty()) {
            String nextCsv = QuickActionsLogic.toggleHidden(prefs.getString(key("qa_hidden"), ""), arg);
            prefs.edit().putString(key("qa_hidden"), nextCsv).apply();
            refreshMenuContent();
            return;
        }
        if ("qa_reset".equals(action)) {
            prefs.edit().remove(key("qa_hidden")).apply();
            refreshMenuContent();
            return;
        }
        if ("tour".equals(action)) {
            confirmResetSection = -1;
            closeMenuImmediate();
            final String cat = (cmd.hasArg && !arg.isEmpty() && !"all".equals(arg)) ? arg : null;
            // Defer overlay mount by one frame so the Cockpit Menu click/dismiss completes cleanly on API 22
            post(new Runnable() {
                @Override public void run() {
                    if (!disposed) openCoachTour(cat, true);
                }
            });
            return;
        }
        if ("safety".equals(action)) {
            confirmResetSection = -1;
            closeMenuImmediate();
            if (safetyOverlay != null) {
                if (safetyCard != null) safetyCard.setBackground(makeRounded(0xFC0C111C, 28f, withAlpha(theme.accent, 0x88), 2));
                safetyOverlay.setVisibility(View.VISIBLE);
                safetyOverlay.bringToFront();
            }
            return;
        }
        if ("boot".equals(action)) {
            if (cmd.hasIntValue) setBootInLauncherLocally(value == 1);
            else toggleBootInLauncherLocally();
            return;
        }
        SharedPreferences.Editor edit=prefs.edit();
        boolean repaint=false;
        if ("receive".equals(action)) {
            clockHandler.removeCallbacks(photoTimeout);
            photoNote=listener.receivePhoto(driver) ? "Ready for two minutes. On the phone, choose a wallpaper and tap Send photo." :
                "Connect Hackura Launcher in Standby first.";
            clockHandler.postDelayed(photoTimeout,120000);
        } else if ("section".equals(action)) { section = value; confirmResetSection = -1; }
        else if ("driver".equals(action)) { switchDriverProfile(value); return; }
        else if ("refresh".equals(action)) { connectionNote = ""; updateNote = ""; }
        else if ("retry".equals(action)) {
            connectionNote=listener.onRetryCast();
        } else if ("update".equals(action)) {
            checkPackage();
        } else if ("install_ota".equals(action)) {
            triggerStagedInstall();
        } else if ("next".equals(action)) appPage++;
        else if ("prev".equals(action)) appPage=Math.max(0,appPage-1);
        else if ("order".equals(action)) {
            edit.remove(key("order")).remove(key("favorites")).apply();
            repaint=true;
        } else if ("app_panels_reset".equals(action)) {
            edit.remove(key("layout_mode")).remove(key("hidden")).remove(key("order")).remove(key("favorites")).apply();
            currentStagePage = 0;
            repaint=true;
        } else if ("switcher_reset".equals(action)) {
            edit.remove(key("side_btn_mode")).remove(key("switcher_timeout"))
                .remove(key("switcher_thumbs")).remove(key("switcher_order")).apply();
            repaint=true;
        } else if ("star".equals(action) || "hide".equals(action) || "toggle_vis".equals(action) || "up".equals(action) || "down".equals(action)) {
            List<String> order=orderedIds();
            if (value>=order.size()) return;
            String id=order.get(value);
            if ("star".equals(action) || "hide".equals(action) || "toggle_vis".equals(action)) {
                String name="star".equals(action)?"favorites":"hidden";
                java.util.Set<String> set=ids(name);
                if(!set.remove(id)) set.add(id);
                edit.putStringSet(key(name),set).apply();
            } else {
                int step="up".equals(action)?-1:1;
                if(CockpitLogic.move(order,value,step,ids("favorites"))) {
                    edit.putString(key("order"),new JSONArray(order).toString()).apply();
                    appPage=(value+step)/4;
                }
            }
            repaint=true;
        } else {
            if("wall".equals(action)) {
                photoNote="";
                if(value==4 && !WallpaperStore.file(getContext(),driver).isFile()) {
                    photoNote="No saved phone wallpaper yet. Tap Receive photo first.";
                    refreshMenuContent();
                    return;
                }
                if(value>=3) wallpaperView.style=-1;
            }
            edit.putInt(key(action),value).apply();
            repaint=true;
        }
        if (repaint) {
            applyThemeAndApps();
            listener.onCastGain(castGain());
            listener.onSplitChanged();
        }
        refreshMenuContent();
    }

    private boolean disposed;
    private volatile boolean transientQuiet;

    /** Temporarily pauses non-essential 1Hz clock/progress redraws while OEM Dynamic Mode video animates. */
    void setTransientQuiet(boolean quiet) {
        transientQuiet = quiet;
    }
    private void checkPackage() {
        updateNote = "Checking staged update package\u2026";
        stagedOta = null;
        refreshMenuContent();
        final Context context = getContext().getApplicationContext();
        new Thread(new Runnable() { public void run() {
            String status = "No staged update found. Send one from Hackura Launcher on your phone.";
            VehicleOtaManager.ValidationResult found = null;
            try {
                java.io.File file = VehicleOtaManager.findStagedApk(context);
                if (file != null) {
                    VehicleOtaManager.ValidationResult vr = VehicleOtaManager.validateApk(context, file, "", false);
                    if (vr.ok) {
                        found = vr;
                        status = "Verified update ready: " + vr.versionName + " (tap Install while parked).";
                    } else if ("ERR_DOWNGRADE".equals(vr.code)) {
                        status = "Staged package (" + vr.versionName + ") is not newer than installed version.";
                    } else {
                        status = "Update rejected (" + vr.code + "): " + vr.detail;
                    }
                }
            } catch (Exception ignored) {
                status = "Cannot read local update package.";
            }
            final String message = status;
            final VehicleOtaManager.ValidationResult finalFound = found;
            clockHandler.post(new Runnable() { public void run() {
                if (disposed) return;
                stagedOta = finalFound;
                updateNote = message;
                if (isMenuOpen() && section == 5) refreshMenuContent();
            }});
        }}, "Cockpit-update-info").start();
    }

    private void triggerStagedInstall() {
        if (listener != null && listener.isVehicleMoving()) {
            updateNote = "Park the vehicle before installing an update.";
            refreshMenuContent();
            return;
        }
        final Context context = getContext().getApplicationContext();
        final java.io.File staged = VehicleOtaManager.findStagedApk(context);
        if (staged == null) {
            stagedOta = null;
            updateNote = "Staged APK no longer present. Send it again from your phone.";
            refreshMenuContent();
            return;
        }
        if (!VehicleOtaManager.isUnknownSourcesEnabled(context)) {
            updateNote = "Verified package ready, but Unknown Sources is OFF on this unit (use laptop installer or enable once).";
            refreshMenuContent();
            return;
        }
        final String expectedSha = stagedOta != null ? stagedOta.sha256 : "";
        VehicleOtaManager.ValidationResult precheck = VehicleOtaManager.validateApk(context, staged, expectedSha, false);
        if (!precheck.ok) {
            stagedOta = null;
            updateNote = "Install aborted (" + precheck.code + "): " + precheck.detail;
            refreshMenuContent();
            return;
        }
        // Automatically pause Hackura Wireless AA & tear down overlays BEFORE launching Android's
        // PackageInstaller so Wireless AA never re-attaches or obscures the Install button.
        boolean pausedWireless = AppSettings.pauseWirelessForOta(context, true);
        updateNote = pausedWireless
            ? "Paused Wireless AA for update (will auto-restore). Confirm 'Install' on Android's prompt."
            : "Confirm 'Install' with the touchpad on Android's installer prompt.";
        closeMenu();
        AaOverlayService.releaseOverlayForInstall(context);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                VehicleOtaManager.launchInstallPrompt(context, staged, expectedSha, false);
            }
        }, 350L);
    }

    private void openSportCockpitOverlay() {
        if (!SportCockpitService.EXPERIMENTAL_FEATURES) return;
        // Start telemetry service in background so real G-Force/IDS/Solar streams stay active.
        try {
            android.content.Intent si = new android.content.Intent(getContext(), SportCockpitService.class);
            si.setAction(SportCockpitService.ACT_START);
            getContext().startService(si);
        } catch (Throwable ignored) { }
        if (sportOverlay == null) return;
        if (sportView == null) {
            sportView = new SportCockpitView(getContext(), TelemetryBus.get(), new SportCockpitView.Listener() {
                @Override public void onSelectMidMode(int midMode) {
                    prefs.edit().putInt(key("cluster_mid"), midMode).apply();
                    syncClusterGauge();
                    if (sportView != null) {
                        sportView.setConfig(setting("speed_kmh", 0) == 1, theme.accent,
                            HondaNavProviderService.liveLcdNight, midMode, HondaNavProviderService.liveAllowSimulated);
                    }
                }
                @Override public void onToggleSimObd(boolean enabled) {
                    try {
                        android.content.Intent si = new android.content.Intent(getContext(), SportCockpitService.class);
                        si.setAction(enabled ? SportCockpitService.ACT_SIM_OBD_ON : SportCockpitService.ACT_SIM_OBD_OFF);
                        getContext().startService(si);
                    } catch (Throwable ignored) { }
                    if (sportView != null) {
                        sportView.setConfig(setting("speed_kmh", 0) == 1, theme.accent,
                            HondaNavProviderService.liveLcdNight, clusterMode(), enabled);
                    }
                }
                @Override public void onClose() {
                    if (sportOverlay != null) sportOverlay.setVisibility(View.GONE);
                }
            });
            sportOverlay.addView(sportView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        sportView.setConfig(setting("speed_kmh", 0) == 1, theme.accent,
            HondaNavProviderService.liveLcdNight, clusterMode(), HondaNavProviderService.liveAllowSimulated);
        sportOverlay.setVisibility(View.VISIBLE);
        sportOverlay.bringToFront();
    }

    private void setBootInLauncherLocally(boolean launcher) {
        startInLauncher = launcher;
        try {
            getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(key(KEY_LOCAL_BOOT_LAUNCHER), startInLauncher).apply();
        } catch (Exception ignored) { }
        refreshMenuContent();
        Log.i(TAG, "LAUNCHER_LOCAL_BOOT=" + startInLauncher);
    }

    /** Resets ONLY the keys belonging to the given Cockpit Menu category; never deletes profiles, wallpapers, or pairings. */
    private void resetCategoryToDefaults(int category) {
        String[] resetKeys = CockpitLogic.categoryResetKeys(category);
        if (resetKeys.length == 0) return;
        SharedPreferences.Editor ed = prefs.edit();
        for (int i = 0; i < resetKeys.length; i++) ed.remove(key(resetKeys[i]));
        ed.apply();
        if (category == 0) {
            pickedTheme = themeForId("acura_precision");
            photoNote = "";
        } else if (category == 1) {
            startInLauncher = true;
        } else if (category == 2) {
            NativeOemTelemetryProvider.clearGZero(getContext(), TelemetryBus.get());
        }
        applyThemeAndApps();
        listener.onCastGain(castGain());
        listener.onSplitChanged();
        Log.i(TAG, "COCKPIT_RESET_CATEGORY=" + category);
    }

    private void buildSwatches() {
        menuThemeRow.removeAllViews();
        for (int i = 0; i < THEME_ORDER.length; i++) {
            final ThemeSpec ts = themeForId(THEME_ORDER[i]);
            boolean active = ts.id.equals(pickedTheme.id);

            LinearLayout swatchCard = new LinearLayout(getContext());
            swatchCard.setOrientation(LinearLayout.VERTICAL);
            swatchCard.setGravity(Gravity.CENTER_HORIZONTAL);
            swatchCard.setPadding(10, 8, 10, 6);
            swatchCard.setBackground(makeRounded(
                active ? withAlpha(ts.accent, 0x30) : 0x80131926,
                16f,
                active ? ts.accent : 0x33FFFFFF,
                active ? 3 : 1));

            // Mini ambient preview bar
            View preview = new View(getContext());
            GradientDrawable pg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] { ts.bgBase, ts.glowPrimary, ts.accent });
            pg.setCornerRadius(10f);
            pg.setStroke(1, 0x44FFFFFF);
            LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 30);
            pvLp.setMargins(0, 0, 0, 5);
            preview.setBackground(pg);
            swatchCard.addView(preview, pvLp);

            TextView lbl = new TextView(getContext());
            lbl.setText(ts.label);
            lbl.setTextColor(active ? Color.WHITE : 0xFFCBD5E1);
            lbl.setTypeface(null, Typeface.BOLD);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(18f, 14f * menuTextScale()));
            lbl.setSingleLine(true);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            swatchCard.addView(lbl);

            swatchCard.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) { selectThemeLocally(ts.id); }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(i == 0 ? 0 : 12, 0, 0, 0);
            menuThemeRow.addView(swatchCard, lp);
        }

    }

    private MediaControlView makeMediaBtn(int kind, final int keyCode) {
        MediaControlView b = new MediaControlView(getContext(), kind);
        b.setClickable(true);
        b.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (listener != null) listener.onMediaKey(keyCode);
            }
        });
        return b;
    }

    private final SimpleDateFormat dayFmt = new SimpleDateFormat("EEEE", Locale.US);
    private final SimpleDateFormat monthDayFmt = new SimpleDateFormat("MMM d", Locale.US);

    private void updateClockAndNetwork() {
        if (transientQuiet) return;
        Date now = new Date();
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int hour24 = cal.get(java.util.Calendar.HOUR_OF_DAY);
        int minute = cal.get(java.util.Calendar.MINUTE);
        int cStyle = clockStyle();
        boolean fullDay = setting("hours", 0) == 1;

        dial.setStyle(cStyle == 4 ? CockpitDial.STYLE_CLASSIC
            : (cStyle == 6 ? CockpitDial.STYLE_TACHO : CockpitDial.STYLE_CHRONO));
        dial.setTime(hour24, minute, theme.accent);
        updateNowPlayingProgressBar();
        if (greetingView != null) greetingView.setText(CockpitLogic.greeting(hour24, ownerName()));

        String formattedTime = timeFmt.format(now);
        String formattedAmPm = amPmFmt.format(now);
        String dayUpper = dayFmt.format(now).toUpperCase(Locale.US);
        String monthDayUpper = monthDayFmt.format(now).toUpperCase(Locale.US);

        if (clockView != null) {
            if (cStyle == 2) { // Sport: tinted colon
                int colon = formattedTime.indexOf(':');
                if (colon > 0) {
                    android.text.SpannableString ss = new android.text.SpannableString(formattedTime);
                    ss.setSpan(new android.text.style.ForegroundColorSpan(theme.accent), colon, colon + 1, 0);
                    clockView.setText(ss);
                } else {
                    clockView.setText(formattedTime);
                }
            } else {
                clockView.setText(formattedTime);
            }
        }
        if (amPmView != null) amPmView.setText(formattedAmPm);
        if (dateView != null) dateView.setText(dateFmt.format(now).toUpperCase(Locale.US));

        int hDisp = fullDay ? hour24 : (hour24 % 12 == 0 ? 12 : hour24 % 12);
        String hStr = (fullDay || cStyle == 5) && hDisp < 10 ? ("0" + hDisp) : String.valueOf(hDisp);
        String mStr = minute < 10 ? ("0" + minute) : String.valueOf(minute);

        if (stackedHourView != null && stackedMinView != null) {
            stackedHourView.setText(fullDay && hDisp < 10 ? ("0" + hDisp) : String.valueOf(hDisp));
            stackedMinView.setText(mStr);
            stackedMinView.setTextColor(blendColor(theme.accent, Color.WHITE, 0.32f));
            if (stackedAmPmView != null) stackedAmPmView.setText(fullDay ? "24H" : formattedAmPm);
            if (stackedDayView != null) stackedDayView.setText(dayUpper);
            if (stackedDateView != null) stackedDateView.setText(monthDayUpper);
        }

        if (gtHourPod != null && gtMinPod != null) {
            gtHourPod.setText(hStr);
            gtMinPod.setText(mStr);
            if (gtColonView != null) gtColonView.setTextColor(theme.accent);
            if (gtAmPmView != null) {
                gtAmPmView.setVisibility(fullDay ? GONE : VISIBLE);
                gtAmPmView.setText(formattedAmPm);
                gtAmPmView.setTextColor(theme.accent);
            }
        }

        if (analogMiniTimeView != null) {
            analogMiniTimeView.setText(fullDay ? formattedTime : (formattedTime + " " + formattedAmPm));
        }
        if (analogDayView != null) analogDayView.setText(dayUpper);
        if (analogDateView != null) analogDateView.setText(monthDayUpper);
        updateStatusCard();
    }

    private void updateStatusCard() {
        updateNowPlayingAndStatus();
    }

    private void updateNowPlayingProgressBar() {
        if (npProgressTrack == null || npProgressFill == null) return;
        if (nowPlayingCard == null || nowPlayingCard.getVisibility() != View.VISIBLE) {
            npProgressTrack.setVisibility(View.GONE);
            return;
        }
        NowPlayingMidLogic.TrackInfo track = NowPlayingMidRenderer.currentTrack();
        float frac = track != null ? track.progressFraction(android.os.SystemClock.elapsedRealtime()) : -1f;
        if (frac < 0f) {
            npProgressTrack.setVisibility(View.GONE);
            return;
        }
        npProgressTrack.setVisibility(View.VISIBLE);
        npProgressTrack.setBackground(makeRounded(0x28FFFFFF, 3f, 0, 0));
        npProgressFill.setBackground(makeRounded(theme.accent, 3f, 0, 0));
        int trackW = npProgressTrack.getWidth();
        if (trackW <= 0) trackW = Math.max(0, nowPlayingCard.getWidth() - 40);
        if (trackW > 0) {
            int fillW = Math.max(6, Math.round(trackW * Math.max(0f, Math.min(1f, frac))));
            ViewGroup.LayoutParams lp = npProgressFill.getLayoutParams();
            if (lp != null && lp.width != fillW) {
                lp.width = fillW;
                npProgressFill.setLayoutParams(lp);
            }
        }
    }

    private void updateNowPlayingAndStatus() {
        if (phonePill != null) {
            android.text.SpannableString state = new android.text.SpannableString(phoneConnected ? "\u25CF  Connected" : "\u25CF  Standby");
            state.setSpan(new android.text.style.ForegroundColorSpan(phoneConnected ? 0xFF22C55E : 0xFFF59E0B), 0, 1, 0);
            phonePill.setText(state);
        }
        if (statusCard == null) return;
        boolean hasTrack = hasActiveMediaTrack();
        boolean isPlaying = npState == com.google.android.projection.protocol.MediaPlaybackStatus.PLAYING;

        if (nowPlayingCard != null && hasTrack) {
            statusCard.setVisibility(View.GONE);
            if (quickDriveCard != null) quickDriveCard.setVisibility(View.GONE);
            if (tripTimerCard != null) tripTimerCard.setVisibility(View.GONE);
            if (speedCard != null) speedCard.setVisibility(View.GONE);
            nowPlayingCard.setVisibility(View.VISIBLE);
            setMusicExpanded(true);
            npBackdrop.setArt(npArt, theme.cardGlass);
            if (nowPlayingCard.getBackground() != npBackdrop) nowPlayingCard.setBackground(npBackdrop);
            npKickerView.setText(isPlaying ? "NOW PLAYING" : "PAUSED");
            npKickerView.setTextColor(0xFFC7CED9);
            npTitleView.setText(npSong);
            String sub = !npArtist.isEmpty() && !npAlbum.isEmpty()
                ? (npArtist + "  \u00B7  " + npAlbum)
                : (!npArtist.isEmpty() ? npArtist : (!npAlbum.isEmpty() ? npAlbum : "Android Auto"));
            npArtistView.setText(sub);
            npArtView.setArt(npArt, theme.accent, theme.glowPrimary);
            npPlayPauseBtn.setKind(isPlaying ? MediaControlView.KIND_PAUSE : MediaControlView.KIND_PLAY);
            npPrevBtn.setBackground(makeRounded(0x1CFFFFFF, 16f, 0, 0));
            npPlayPauseBtn.setBackground(makeRounded(blendColor(theme.accent, 0xFF000000, 0.14f), 16f, 0, 0));
            npNextBtn.setBackground(makeRounded(0x1CFFFFFF, 16f, 0, 0));
            updateNowPlayingProgressBar();
            return;
        }

        if (nowPlayingCard != null) nowPlayingCard.setVisibility(View.GONE);
        if (npProgressTrack != null) npProgressTrack.setVisibility(View.GONE);
        setMusicExpanded(false);
        int wMode = widgetMode();
        if (wMode == 3) { // Clean: hide all idle cards for open ambient wallpaper
            statusCard.setVisibility(View.GONE);
            if (quickDriveCard != null) quickDriveCard.setVisibility(View.GONE);
            if (tripTimerCard != null) tripTimerCard.setVisibility(View.GONE);
            if (speedCard != null) speedCard.setVisibility(View.GONE);
            return;
        }
        if (wMode == 4 && speedCard != null) { // Digital Speedometer
            statusCard.setVisibility(View.GONE);
            if (quickDriveCard != null) quickDriveCard.setVisibility(View.GONE);
            if (tripTimerCard != null) tripTimerCard.setVisibility(View.GONE);
            speedCard.setVisibility(View.VISIBLE);
            speedCard.setBackground(makeRounded(theme.cardGlass, 20f, 0x24FFFFFF, 1));
            speedKickerView.setTextColor(theme.accent);
            boolean kmh = setting("speed_kmh", 0) == 1;
            int val = CockpitLogic.speedDisplay(speedMps, kmh);
            speedValueView.setText(String.valueOf(val));
            speedValueView.setShadowLayer(10f, 0f, 2f, withAlpha(theme.accent, 0x50));
            speedUnitBtn.setText(kmh ? "KM/H" : "MPH");
            speedUnitBtn.setBackground(makeRounded(withAlpha(theme.accent, 0x28), 11f, withAlpha(theme.accent, 0x80), 1));
            String meta = !speedHasFix ? "GPS  \u00B7  WAITING"
                : (val == 0 ? "GPS  \u00B7  PARKED"
                    : "GPS  \u00B7  " + CockpitLogic.compassHeading(speedBearing));
            speedMetaView.setText(meta);
            return;
        }
        if (wMode == 0 && quickDriveCard != null) { // Quick Drive
            statusCard.setVisibility(View.GONE);
            if (tripTimerCard != null) tripTimerCard.setVisibility(View.GONE);
            if (speedCard != null) speedCard.setVisibility(View.GONE);
            quickDriveCard.setVisibility(View.VISIBLE);
            quickDriveCard.setBackground(makeRounded(theme.cardGlass, 20f, 0x24FFFFFF, 1));
            qdDotView.setTextColor(phoneConnected ? 0xFF22C55E : 0xFFF59E0B);
            qdStatusView.setText(phoneConnected ? "Phone Ready" : "Phone Standby");
            qdDriverPill.setText(ownerName().toUpperCase(Locale.US));
            qdDriverPill.setVisibility(ownerName().isEmpty() ? View.GONE : View.VISIBLE);
            qdDriverPill.setTextColor(0xFFC7CED9);
            qdDriverPill.setBackground(makeRounded(0x1CFFFFFF, 10f, 0, 0));
            qdAaBtn.setBackground(makeRounded(blendColor(theme.accent, 0xFF000000, 0.14f), 14f, 0, 0));
            qdAaBtn.setTextColor("stealth_mono".equals(theme.id) ? 0xFF111827 : Color.WHITE);
            return;
        }
        if (wMode == 1 && tripTimerCard != null) { // Trip Timer
            statusCard.setVisibility(View.GONE);
            if (quickDriveCard != null) quickDriveCard.setVisibility(View.GONE);
            if (speedCard != null) speedCard.setVisibility(View.GONE);
            tripTimerCard.setVisibility(View.VISIBLE);
            tripTimerCard.setBackground(makeRounded(theme.cardGlass, 20f, 0x24FFFFFF, 1));
            tripKickerView.setTextColor(theme.accent);
            long elapsed = Math.max(0L, android.os.SystemClock.elapsedRealtime() - tripStartMs);
            tripTimeView.setText(CockpitLogic.formatDriveTime(elapsed));
            tripDotView.setTextColor(phoneConnected ? 0xFF22C55E : 0xFFF59E0B);
            tripStatusView.setText(phoneConnected ? "Phone Connected  \u00B7  Hands-Free" : "Phone Standby");
            tripResetBtn.setBackground(makeRounded(0x20FFFFFF, 11f, 0x36FFFFFF, 1));
            return;
        }

        // wMode == 2: Classic Status Card
        if (quickDriveCard != null) quickDriveCard.setVisibility(View.GONE);
        if (tripTimerCard != null) tripTimerCard.setVisibility(View.GONE);
        if (speedCard != null) speedCard.setVisibility(View.GONE);
        statusCard.setVisibility(View.VISIBLE);
        statusCard.setBackground(makeRounded(theme.cardGlass, 20f, 0x24FFFFFF, 1));
        if (phoneConnected) {
            statusDotView.setTextColor(0xFF22C55E);
            statusMainView.setText("Phone Connected");
        } else {
            statusDotView.setTextColor(0xFFF59E0B);
            statusMainView.setText("Phone Standby");
        }
        ipInfoView.setText(phoneConnected ? "Hackura Launcher" : "Connection details in Cockpit Menu");
        ipInfoView.setTextColor(0xFF94A3B8);
    }

    private void rebuildPageIndicators() {
        if (pageNavRow == null || pageDotsRow == null) return;
        if (totalStagePages <= 1) {
            pageNavRow.setVisibility(View.GONE);
            return;
        }
        pageNavRow.setVisibility(View.VISIBLE);
        pagePrevBtn.setBackground(makeRounded(0x88131926, 12f, currentStagePage > 0 ? 0x44FFFFFF : 0x1AFFFFFF, 1));
        pagePrevBtn.setAlpha(currentStagePage > 0 ? 1f : 0.4f);
        pageNextBtn.setBackground(makeRounded(0x88131926, 12f, currentStagePage < totalStagePages - 1 ? 0x44FFFFFF : 0x1AFFFFFF, 1));
        pageNextBtn.setAlpha(currentStagePage < totalStagePages - 1 ? 1f : 0.4f);

        pageDotsRow.removeAllViews();
        for (int i = 0; i < totalStagePages; i++) {
            final int pIdx = i;
            boolean active = (i == currentStagePage);
            View dot = new View(getContext());
            dot.setBackground(makeRounded(active ? theme.accent : 0x44FFFFFF, 6f, 0, 0));
            dot.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) { goToStagePage(pIdx); }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(active ? 28 : 9, 9);
            dlp.setMargins(i == 0 ? 0 : 8, 0, 0, 0);
            pageDotsRow.addView(dot, dlp);
        }
    }

    /** Accent of the theme in use (per driver); the touchpad cursor and overlays use it live. */
    int accentColor() { return theme.accent; }

    /** Active theme spec (per driver / IDS drive mode) for theme-synced floating HUDs. */
    ThemeSpec activeTheme() { return theme; }

    /** Applies the chosen Text size (Standard / Large / Extra Large) across the launcher panel & header. */
    private void applyTextScale() {
        int mode = textSizeMode();
        float s = CockpitLogic.textScale(mode);
        float ms = CockpitLogic.menuTextScale(mode);
        if (brandTitle != null) brandTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f * ms);
        if (phonePill != null) phonePill.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * ms);
        if (greetingView != null) greetingView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * s);
        if (amPmView != null) amPmView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f * ms);
        if (stackedAmPmView != null) stackedAmPmView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f * ms);
        if (stackedDayView != null) stackedDayView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * s);
        if (stackedDateView != null) stackedDateView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * s);
        if (gtAmPmView != null) gtAmPmView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * ms);
        if (analogMiniTimeView != null) analogMiniTimeView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 36f * ms);
        if (analogDayView != null) analogDayView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * s);
        if (analogDateView != null) analogDateView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * s);
        if (dateView != null) dateView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * s);
        if (npKickerView != null) npKickerView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * s);
        if (npTitleView != null) npTitleView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 27f * ms);
        if (npArtistView != null) npArtistView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * ms);
        if (npArtView != null && npArtView.getLayoutParams() != null) {
            int artPx = mode == 2 ? 120 : (mode == 1 ? 136 : 152);
            ViewGroup.LayoutParams lp = npArtView.getLayoutParams();
            if (lp.width != artPx || lp.height != artPx) {
                lp.width = artPx;
                lp.height = artPx;
                npArtView.setLayoutParams(lp);
            }
        }
        if (qdDotView != null) qdDotView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * s);
        if (qdStatusView != null) qdStatusView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * s);
        if (qdDriverPill != null) qdDriverPill.setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * ms);
        if (qdAaBtn != null) qdAaBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * s);
        if (tripKickerView != null) tripKickerView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * s);
        if (tripTimeView != null) tripTimeView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30f * ms);
        if (tripResetBtn != null) tripResetBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * s);
        if (tripDotView != null) tripDotView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 10f * s);
        if (tripStatusView != null) tripStatusView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * s);
        if (statusDotView != null) statusDotView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * s);
        if (statusMainView != null) statusMainView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f * s);
        if (ipInfoView != null) ipInfoView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * s);
        if (speedKickerView != null) speedKickerView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * s);
        if (speedUnitBtn != null) speedUnitBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * ms);
        if (speedMetaView != null) speedMetaView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * s);
        if (menuBtn != null) menuBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * ms);
        if (quickThemeBtn != null) quickThemeBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * ms);
        if (quickActionsBtn != null) quickActionsBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(20f, 15f * ms));
        if (sportShortcutBtn != null) sportShortcutBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(20f, 15f * ms));
        if (stageHeaderLabel != null) stageHeaderLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * s);
        if (pagePrevBtn != null) pagePrevBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * ms);
        if (pageNextBtn != null) pageNextBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * ms);
    }

    private void syncClusterGauge() {
        TelemetryBus.get().setHondaAxes(setting("g_axes", 0));
        HondaNavProviderService.liveGaugeShift = setting("cluster_gauge_shift", 0);
        SportCockpitTheme.idsThemeSyncEnabled = setting("ids_theme_sync", 1) >= 1;
        SportCockpitTheme.autoDayNightEnabled = setting("auto_day_night", 1) == 1;
        int cm = clusterMode();
        if (cm == NowPlayingMidLogic.MID_NOW_PLAYING
                || (SportCockpitService.EXPERIMENTAL_FEATURES
                    && cm >= SportCockpitMidRenderer.MID_SPORT_G_SPEED
                    && cm <= SportCockpitMidRenderer.MID_IDS_PERF_BAR)) {
            try {
                android.content.Intent si = new android.content.Intent(getContext(), SportCockpitService.class);
                si.setAction(SportCockpitService.ACT_START);
                getContext().startService(si);
            } catch (Throwable ignored) { }
        }
        HondaNavProviderService.liveNavView = setting("cluster_nav_view", 0);
        HondaNavProviderService.liveNavMapShift = setting("cluster_map_shift", 0);
        HondaNavProviderService.liveNavMapZoom = setting("cluster_map_zoom", 0);
        HondaNavBridge.configureClusterGauge(getContext(), cm, clusterTopMode(),
            setting("speed_kmh", 0) == 1, setting("cluster_trip", 0) == 1,
            setting("cluster_nav_speed", 1) == 1, setting("hours", 0) == 1, theme.accent,
            nowPlayingMidStyle());
    }

    private ThemeSpec shownTheme() {
        if (setting("ids_theme_sync", 1) != 2) return pickedTheme;
        long now = android.os.SystemClock.elapsedRealtime();
        TelemetrySample ids = TelemetryBus.get().resolveReal(TelemetrySample.CH_IDS_MODE, now);
        String id = SportCockpitTheme.launcherThemeForIdsMode(ids.isUsable(now) ? (int) Math.round(ids.value) : TelemetrySample.IDS_UNKNOWN);
        return id == null ? pickedTheme : themeForId(id);
    }

    private void applyThemeAndApps() {
        theme = shownTheme();
        applyPanelSide();
        applyTextScale();
        syncSpeedGps();
        syncClusterGauge();
        int cStyle = clockStyle();
        boolean isAnalog = (cStyle == 1 || cStyle == 4 || cStyle == 6);
        boolean isStacked = (cStyle == 3);
        boolean isGt = (cStyle == 5);
        boolean isSport = (cStyle == 2);
        boolean fullDay = setting("hours", 0) == 1;
        boolean showDate = setting("date", 1) == 1;

        timeRow.setVisibility(!isAnalog && !isStacked && !isGt ? VISIBLE : GONE);
        if (analogRow != null) analogRow.setVisibility(isAnalog ? VISIBLE : GONE);
        if (stackedClockRow != null) stackedClockRow.setVisibility(isStacked ? VISIBLE : GONE);
        if (gtClockRow != null) {
            gtClockRow.setVisibility(isGt ? VISIBLE : GONE);
            if (gtHourPod != null) gtHourPod.setBackground(makeRounded(0xC80D1320, 18f, withAlpha(theme.accent, 0x58), 2));
            if (gtMinPod != null) gtMinPod.setBackground(makeRounded(0xC80D1320, 18f, withAlpha(theme.accent, 0x58), 2));
            if (gtAmPmView != null) gtAmPmView.setBackground(makeRounded(withAlpha(theme.accent, 0x20), 12f, withAlpha(theme.accent, 0x55), 1));
        }

        if (sportAccentBar != null) {
            sportAccentBar.setVisibility(isSport ? VISIBLE : GONE);
            sportAccentBar.setBackground(makeRounded(theme.accent, 3f, 0, 0));
        }
        if (clockView != null) {
            if (isSport) {
                clockView.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
                clockView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 96f);
                clockView.setLetterSpacing(-0.03f);
                clockView.setShadowLayer(12f, 0f, 2f, withAlpha(theme.accent, 0x55));
                amPmView.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
                amPmView.setTextColor(blendColor(theme.accent, Color.WHITE, 0.35f));
            } else {
                clockView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                clockView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 90f);
                clockView.setLetterSpacing(-0.02f);
                clockView.setShadowLayer(0f, 0f, 0f, 0);
                amPmView.setTypeface(null, Typeface.BOLD);
                amPmView.setTextColor(0xCCFFFFFF);
            }
        }

        amPmView.setVisibility(fullDay ? GONE : VISIBLE);
        timeFmt.applyPattern(fullDay ? "HH:mm" : "h:mm");
        dateView.setVisibility(!isAnalog && !isStacked && showDate ? VISIBLE : GONE);
        if (analogDayView != null) analogDayView.setVisibility(showDate ? VISIBLE : GONE);
        if (analogDateView != null) analogDateView.setVisibility(showDate ? VISIBLE : GONE);
        if (stackedDayView != null) stackedDayView.setVisibility(showDate ? VISIBLE : GONE);
        if (stackedDateView != null) stackedDateView.setVisibility(showDate ? VISIBLE : GONE);

        dimmer.setBackgroundColor((2-setting("dim",2))*51 << 24);
        wallpaperView.setTheme(theme,setting("wall",0),driver);
        clockHandler.removeCallbacks(clockTick);
        if (!clockPaused) clockHandler.post(clockTick);

        // Frosted left cockpit sidebar tint
        GradientDrawable leftBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xB8080B12, 0xD406080E });
        leftPanel.setBackground(leftBg);

        // Vertical hairline divider glowing subtly with theme accent
        GradientDrawable div = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0x00FFFFFF, withAlpha(theme.accent, 0x66), 0x26FFFFFF, 0x00FFFFFF });
        leftDivider.setBackground(div);

        // Glowing horizon accent bar under clock
        GradientDrawable hbar = new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            new int[] { theme.accent, withAlpha(theme.glowPrimary, 0xBB), 0x00000000 });
        hbar.setCornerRadius(4f);
        horizonBar.setBackground(hbar);


        if (greetingDot != null) greetingDot.setBackground(makeRounded(theme.accent, 4f, 0, 0));
        if (greetingView != null) greetingView.setTextColor(0xFFC7CED9);

        menuBtn.setBackground(makeRounded(0x1CFFFFFF, 16f, 0x24FFFFFF, 1));
        quickThemeBtn.setBackground(makeRounded(0x0EFFFFFF, 16f, 0x1CFFFFFF, 1));
        if (quickActionsBtn != null) {
            quickActionsBtn.setBackground(makeRounded(0x16FFFFFF, 14f, withAlpha(theme.accent, 0x88), 1));
        }
        if (sportShortcutBtn != null) {
            sportShortcutBtn.setBackground(makeRounded(withAlpha(theme.accent, 0x28), 14f, withAlpha(theme.accent, 0x99), 1));
        }
        if (updateReadyPill != null) {
            int latestVeh = prefs.getInt("vehicle_latest", 0);
            int curVeh = installedVersion();
            if (curVeh > 0 && latestVeh > curVeh) {
                updateReadyPill.setText("Update mirror" + latestVeh + " ready");
                updateReadyPill.setBackground(makeRounded(0x38F59E0B, 14f, 0xAAF59E0B, 1));
                updateReadyPill.setVisibility(View.VISIBLE);
            } else {
                updateReadyPill.setVisibility(View.GONE);
            }
        }

        updateClockAndNetwork();

        // Build frosted glass app panels (Fixed 4x2 default, or Adaptive 1..6 per page with dynamic sizing)
        cardsContainer.removeAllViews();
        renderedCards.clear();
        hoveredCard = null;

        List<AppItem> visibleApps = arranged(false);
        int count = visibleApps.size();
        int mode = layoutMode();
        totalStagePages = CockpitLogic.pageCount(count, mode);
        currentStagePage = CockpitLogic.clampPage(currentStagePage, totalStagePages);
        rebuildPageIndicators();

        if (count == 0) {
            cardsContainer.addView(buildEmptyAppsPanel(), new LinearLayout.LayoutParams(
                CockpitLogic.STAGE_WIDTH, CockpitLogic.STAGE_HEIGHT));
        } else if (mode == CockpitLogic.LAYOUT_ADAPTIVE) {
            for (int p = 0; p < totalStagePages; p++) {
                int start = p * CockpitLogic.ADAPTIVE_PER_PAGE;
                int onPage = CockpitLogic.pageAppCount(count, p, mode);
                CockpitLogic.PanelSlot[] slots = CockpitLogic.adaptiveSlots(
                    onPage, CockpitLogic.STAGE_WIDTH, CockpitLogic.STAGE_HEIGHT, CockpitLogic.STAGE_GAP);
                FrameLayout pageBox = new FrameLayout(getContext());
                for (int i = 0; i < slots.length; i++) {
                    CockpitLogic.PanelSlot slot = slots[i];
                    GlassCardView card = buildAppCard(visibleApps.get(start + i), slot.width, slot.height);
                    FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(slot.width, slot.height);
                    flp.leftMargin = slot.x;
                    flp.topMargin = slot.y;
                    pageBox.addView(card, flp);
                    renderedCards.add(card);
                }
                LinearLayout.LayoutParams pageLp = new LinearLayout.LayoutParams(
                    CockpitLogic.STAGE_WIDTH, CockpitLogic.STAGE_HEIGHT);
                pageLp.setMargins(p == 0 ? 0 : CockpitLogic.STAGE_GAP, 0, 0, 0);
                cardsContainer.addView(pageBox, pageLp);
            }
        } else {
            int cols = (count + 1) / 2;
            for (int c = 0; c < cols; c++) {
                LinearLayout col = new LinearLayout(getContext());
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_VERTICAL);
                int idxTop = c * 2;
                int idxBot = idxTop + 1;
                if (idxTop < count) {
                    GlassCardView card = buildAppCard(visibleApps.get(idxTop), 324, 268);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(324, 268);
                    lp.setMargins(0, 0, 0, 22);
                    col.addView(card, lp);
                    renderedCards.add(card);
                }
                if (idxBot < count) {
                    GlassCardView card = buildAppCard(visibleApps.get(idxBot), 324, 268);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(324, 268);
                    col.addView(card, lp);
                    renderedCards.add(card);
                } else {
                    col.addView(new View(getContext()), new LinearLayout.LayoutParams(324, 268));
                }
                LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                colLp.setMargins(c == 0 ? 0 : 22, 0, 0, 0);
                cardsContainer.addView(col, colLp);
            }
        }
        if (cardsScroll != null) {
            final int snapX = currentStagePage * STAGE_PAGE_STEP;
            cardsScroll.post(new Runnable() {
                @Override public void run() {
                    if (!disposed && cardsScroll != null) cardsScroll.scrollTo(snapX, 0);
                }
            });
        }
    }

    private View buildEmptyAppsPanel() {
        LinearLayout empty = new LinearLayout(getContext());
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(64, 48, 64, 48);
        empty.setBackground(makeRounded(withAlpha(theme.cardGlass, 0xCC), 24f, 0x26FFFFFF, 1));

        float ts = Math.min(textScale(), 1.28f);
        TextView title = new TextView(getContext());
        title.setText("No App Panels Visible");
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 32f * ts);
        title.setGravity(Gravity.CENTER);
        empty.addView(title);

        TextView sub = new TextView(getContext());
        sub.setText("All apps are hidden from the launcher stage. Hidden apps remain installed and keep their settings.");
        sub.setTextColor(theme.subtitle);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f * ts);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(920, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.setMargins(0, 14, 0, 32);
        empty.addView(sub, subLp);

        LinearLayout actions = new LinearLayout(getContext());
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);

        TextView manageBtn = new TextView(getContext());
        manageBtn.setText("Manage Apps");
        manageBtn.setTextColor(Color.WHITE);
        manageBtn.setTypeface(null, Typeface.BOLD);
        manageBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 21f * ts);
        manageBtn.setGravity(Gravity.CENTER);
        manageBtn.setPadding(36, 16, 36, 16);
        manageBtn.setFocusable(true);
        manageBtn.setClickable(true);
        manageBtn.setBackground(makeRounded(withAlpha(theme.accent, 0x44), 16f, withAlpha(theme.accent, 0xEE), 2));
        manageBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { openAppPanelsMenu(); }
        });
        actions.addView(manageBtn, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView restoreBtn = new TextView(getContext());
        restoreBtn.setText("Restore Default Layout");
        restoreBtn.setTextColor(0xFFE2E8F0);
        restoreBtn.setTypeface(null, Typeface.BOLD);
        restoreBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * ts);
        restoreBtn.setGravity(Gravity.CENTER);
        restoreBtn.setPadding(30, 16, 30, 16);
        restoreBtn.setFocusable(true);
        restoreBtn.setClickable(true);
        restoreBtn.setBackground(makeRounded(0x16FFFFFF, 16f, 0x28FFFFFF, 1));
        restoreBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { performOption("app_panels_reset"); }
        });
        LinearLayout.LayoutParams restLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        restLp.setMargins(20, 0, 0, 0);
        actions.addView(restoreBtn, restLp);

        empty.addView(actions);
        return empty;
    }

    private GlassCardView buildAppCard(final AppItem app) {
        return buildAppCard(app, 324, 268);
    }

    private GlassCardView buildAppCard(final AppItem app, int cardW, int cardH) {
        GlassCardView card = new GlassCardView(getContext(), app, theme, setting("icons", 0) == 0, textScale(), cardW, cardH);
        card.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (listener == null) return;
                if (ACTION_ANDROID_AUTO.equals(app.url)) listener.onSelectAndroidAuto();
                else listener.onSelectApp(app);
            }
        });
        return card;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int blendColor(int base, int overlay, float ratio) {
        int r = (int) (Color.red(base) * (1f - ratio) + Color.red(overlay) * ratio);
        int g = (int) (Color.green(base) * (1f - ratio) + Color.green(overlay) * ratio);
        int b = (int) (Color.blue(base) * (1f - ratio) + Color.blue(overlay) * ratio);
        return Color.rgb(r, g, b);
    }

    private static GradientDrawable makeRounded(int fill, float radius, int stroke, int strokeW) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeW > 0) d.setStroke(strokeW, stroke);
        return d;
    }

    public static ThemeSpec themeForId(String id) {
        if ("midnight_blue".equals(id)) {
            return new ThemeSpec(id, "Midnight Blue",
                0xFF030712, 0xFF08142B, 0xFF0EA5E9, 0xFF6366F1,
                0xB40C1830, 0xFF38BDF8, 0x3838BDF8, 0xFF94A3B8);
        }
        if ("emerald_carbon".equals(id)) {
            return new ThemeSpec(id, "Emerald Carbon",
                0xFF030B08, 0xFF081C15, 0xFF10B981, 0xFF0D9488,
                0xB40A1B16, 0xFF34D399, 0x3834D399, 0xFF94A3B8);
        }
        if ("amber_sport".equals(id)) {
            return new ThemeSpec(id, "Amber GT",
                0xFF0B0704, 0xFF1C1208, 0xFFF59E0B, 0xFFEA580C,
                0xB41A130D, 0xFFFBBF24, 0x38FBBF24, 0xFFA8A29E);
        }
        if ("stealth_mono".equals(id)) {
            return new ThemeSpec(id, "Stealth Mono",
                0xFF050608, 0xFF11141B, 0xFFCBD5E1, 0xFF64748B,
                0xB811151E, 0xFFF1F5F9, 0x38E2E8F0, 0xFF94A3B8);
        }
        // Default: obsidian black + Hackura racing red (#FF0033)
        return new ThemeSpec("acura_precision", "Racing Red",
            0xFF060608, 0xFF111217, 0xFFE0002D, 0xFF5C0014,
            0xE615171C, 0xFFFF0033, 0x38FF0033, 0xFF9AA3B0);
    }

    /**
     * Procedural BMW iDrive / Mercedes MBUX ambient cockpit wallpaper rendered once per theme
     * into an offscreen RGB_565 Bitmap for crisp, zero-lag 60fps composition on Android 5.1.
     */
    private static final class CockpitWallpaperView extends View {
        private ThemeSpec spec = themeForId("acura_precision");
        private Bitmap cached;
        private int cachedW = 0;
        private int cachedH = 0;
        private String cachedThemeId = "";
        private final Paint blitPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

        CockpitWallpaperView(Context ctx) {
            super(ctx);
        }

        private int style=-1, driverId=-1, generation;
        private Bitmap photo;
        private String photoStatus="Custom image: wallpaper-1.jpg";
        void setTheme(ThemeSpec next,int mode,int driver) {
            if(style!=mode || driverId!=driver) {
                style=mode;
                driverId=driver;
                cachedThemeId="";
                photo=null;
                generation++;
                if(mode>=3) loadPhoto(generation,driver);
            }
            if (next == null) return;
            this.spec = next;
            invalidate();
        }

        private void loadPhoto(final int token,int driver) {
            final String name="wallpaper-"+(driver+1)+".jpg";
            final java.io.File dir=style==4 ? getContext().getFilesDir() : getContext().getExternalFilesDir(null);
            if(dir==null) { photoStatus="App storage unavailable"; return; }
            final java.io.File file=style==4 ? WallpaperStore.file(getContext(),driver) : new java.io.File(dir,name);
            photoStatus=style==4 ? "Photo from Hackura Launcher" : file.isFile()?"Custom photo: "+name:"Add "+file.getAbsolutePath()+" and select File again.";
            new Thread(new Runnable(){public void run(){
                try {
                    android.graphics.BitmapFactory.Options opt=new android.graphics.BitmapFactory.Options();
                    opt.inJustDecodeBounds=true;
                    android.graphics.BitmapFactory.decodeFile(file.getPath(),opt);
                    if(opt.outWidth<=0 || opt.outHeight<=0) return;
                    opt.inSampleSize=1;
                    while(opt.outWidth/opt.inSampleSize>2560 || opt.outHeight/opt.inSampleSize>1440) opt.inSampleSize*=2;
                    opt.inJustDecodeBounds=false;
                    opt.inPreferredConfig=Bitmap.Config.RGB_565;
                    final Bitmap loaded=android.graphics.BitmapFactory.decodeFile(file.getPath(),opt);
                    // Not View.post(): before the view is attached, Android 5.1 drops what a worker thread posts,
                    // so after a car restart the saved photo decoded fine but never showed up.
                    if(loaded!=null) new Handler(android.os.Looper.getMainLooper()).post(new Runnable(){public void run(){
                        if(generation==token) { photo=loaded; invalidate(); }
                    }});
                }catch(RuntimeException ignored){Log.w(TAG,"Custom wallpaper unavailable");}
            }},"Cockpit-wallpaper").start();
        }

        void release() {
            // Android may still reference this bitmap in a hardware display list.
            cached = null;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            if(style>=3 && photo!=null) {
                float scale=Math.max(w/(float)photo.getWidth(),h/(float)photo.getHeight());
                float dx=(w-photo.getWidth()*scale)/2f,dy=(h-photo.getHeight()*scale)/2f;
                canvas.drawBitmap(photo,null,new RectF(dx,dy,w-dx,h-dy),blitPaint);
                canvas.drawColor(0x66000000);
                return;
            }
            if(style==2) {canvas.drawColor(spec.bgBase); return;}
            if (cached == null || cachedW != w || cachedH != h || !spec.id.equals(cachedThemeId)) {
                rebuildBitmap(w, h);
            }
            if (cached != null && !cached.isRecycled()) {
                canvas.drawBitmap(cached, 0, 0, blitPaint);
            }
        }

        private void rebuildBitmap(int w, int h) {
            release();
            try {
                // Half-res render (960x360) upscaled smoothly with bilinear filter: ultra-fast & low RAM!
                int bw = Math.max(480, w / 2);
                int bh = Math.max(180, h / 2);
                Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888); // 565 shows rings in dark gradients
                Canvas c = new Canvas(bmp);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

                // 1. Deep diagonal luxury cockpit base gradient
                p.setShader(new LinearGradient(0, 0, bw, bh,
                    new int[] { spec.bgBase, spec.bgMid, spec.bgBase },
                    new float[] { 0f, 0.52f, 1f }, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, bw, bh, p);

                // 2. Sculpted upper-right MBUX primary ambient dome glow
                p.setShader(new RadialGradient(bw * 0.78f, bh * 0.14f, bw * 0.56f,
                    new int[] { withAlpha(spec.glowPrimary, 0x1C), withAlpha(spec.glowPrimary, 0x08), 0x00000000 },
                    new float[] { 0f, 0.48f, 1f }, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, bw, bh, p);

                // 3. Secondary lower-left ambient mood wash behind the clock
                p.setShader(new RadialGradient(bw * 0.16f, bh * 0.88f, bw * 0.44f,
                    new int[] { withAlpha(spec.glowSecondary, 0x34), withAlpha(spec.glowPrimary, 0x0C), 0x00000000 },
                    new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, bw, bh, p);

                p.setShader(null);
                if(style!=1) {
                    // 4. Two slanted body-line facets, barely lighter than the base
                    Path facet = new Path();
                    float slant = bh * 0.42f;
                    float[][] bands = { { 0.36f, 0.30f }, { 0.74f, 0.16f } };
                    for (int i = 0; i < bands.length; i++) {
                        float x0 = bw * bands[i][0], x1 = x0 + bw * bands[i][1];
                        facet.reset();
                        facet.moveTo(x0 + slant, 0); facet.lineTo(x1 + slant, 0);
                        facet.lineTo(x1, bh); facet.lineTo(x0, bh); facet.close();
                        p.setShader(new LinearGradient(x0, 0, x1 + slant, 0, 0x0BFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                        c.drawPath(facet, p);
                    }
                }
                // 5. LED strip along the bottom edge
                p.setShader(new LinearGradient(0, bh, 0, bh * 0.80f,
                    withAlpha(spec.accent, 0x26), 0x00000000, Shader.TileMode.CLAMP));
                c.drawRect(0, bh * 0.80f, bw, bh, p);
                p.setShader(new LinearGradient(0, 0, bw, 0,
                    new int[] { 0x00000000, spec.accent, withAlpha(spec.accent, 0x66), 0x00000000 },
                    new float[] { 0.10f, 0.45f, 0.75f, 1f }, Shader.TileMode.CLAMP));
                c.drawRect(0, bh - 1.5f, bw, bh, p);

                // Scale cleanly into cached target rect on draw using Canvas matrix
                cached = Bitmap.createScaledBitmap(bmp, w, h, true);
                if(cached!=bmp) bmp.recycle();
                cachedW = w;
                cachedH = h;
                cachedThemeId = spec.id;
            } catch (Throwable t) {
                Log.w(TAG, "WALLPAPER_ERR " + t.getMessage());
            }
        }
    }

    /**
     * Frosted-glass MBUX / BMW iDrive app tile with specular top bevel, subtle per-app ambient aura,
     * crisp vector icon, and live touchpad hover focus illumination.
     */
    private static final class GlassCardView extends FrameLayout {
        private final AppItem app;
        private final ThemeSpec theme;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cardRect = new RectF();
        private final boolean tinted; // Brand colors: the card takes the color of its app
        private final float cornerRad;
        private boolean focusedHover = false;
        private float cachedW = -1f, cachedH = -1f;
        private boolean cachedFocus = false;
        private Shader bgShader, specShader;

        GlassCardView(Context ctx, AppItem app, ThemeSpec theme, boolean monoIcons, float textScale, int cardW, int cardH) {
            super(ctx);
            this.app = app;
            this.theme = theme;
            this.tinted = !monoIcons;
            boolean fullHeight = cardH >= 450;
            boolean wideBanner = !fullHeight && cardW >= 800;
            boolean largeTile = !fullHeight && !wideBanner && cardW >= 550;
            this.cornerRad = fullHeight ? 24f : 20f;
            setWillNotDraw(false);
            setClickable(true);
            setFocusable(true);

            if (wideBanner) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(40, 28, 36, 28);

                int iconPx = textScale > 1.3f ? 96 : (textScale > 1.1f ? 106 : 114);
                AppIconView iconView = new AppIconView(ctx, app, monoIcons);
                LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(iconPx, iconPx);
                iLp.setMargins(0, 0, 32, 0);
                row.addView(iconView, iLp);

                LinearLayout textCol = new LinearLayout(ctx);
                textCol.setOrientation(LinearLayout.VERTICAL);
                textCol.setGravity(Gravity.CENTER_VERTICAL);

                TextView title = new TextView(ctx);
                title.setText(app.name);
                title.setTextColor(Color.WHITE);
                title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 34f * Math.min(textScale, 1.30f));
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                textCol.addView(title);

                TextView sub = new TextView(ctx);
                sub.setText(app.subtitle != null && !app.subtitle.isEmpty() ? app.subtitle : "Web App");
                sub.setTextColor(theme.subtitle);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * Math.min(textScale, 1.26f));
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                sLp.setMargins(0, 7, 0, 0);
                textCol.addView(sub, sLp);

                row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                addView(row, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            } else {
                LinearLayout content = new LinearLayout(ctx);
                content.setOrientation(LinearLayout.VERTICAL);
                content.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                if (fullHeight) {
                    content.setPadding(44, 42, 42, 38);
                } else if (largeTile) {
                    content.setPadding(34, 28, 28, 24);
                } else {
                    content.setPadding(28, 26, 24, 22);
                }

                int iconPx;
                float titlePx;
                float subPx;
                if (fullHeight) {
                    boolean singleHero = cardW >= 1000;
                    iconPx = singleHero
                        ? (textScale > 1.3f ? 128 : (textScale > 1.1f ? 140 : 152))
                        : (textScale > 1.3f ? 112 : (textScale > 1.1f ? 122 : 132));
                    titlePx = (singleHero ? 44f : 38f) * Math.min(textScale, 1.26f);
                    subPx = (singleHero ? 24f : 22f) * Math.min(textScale, 1.24f);
                } else if (largeTile) {
                    iconPx = textScale > 1.3f ? 86 : (textScale > 1.1f ? 95 : 104);
                    titlePx = 31f * Math.min(textScale, 1.34f);
                    subPx = 19f * Math.min(textScale, 1.30f);
                } else {
                    iconPx = textScale > 1.3f ? 78 : (textScale > 1.1f ? 86 : 92);
                    titlePx = 27f * textScale;
                    subPx = 17f * textScale;
                }

                AppIconView iconView = new AppIconView(ctx, app, monoIcons);
                content.addView(iconView, new LinearLayout.LayoutParams(iconPx, iconPx));
                content.addView(new View(ctx), new LinearLayout.LayoutParams(1, 0, 1f));

                TextView title = new TextView(ctx);
                title.setText(app.name);
                title.setTextColor(Color.WHITE);
                title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                title.setTextSize(TypedValue.COMPLEX_UNIT_PX, titlePx);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                content.addView(title);

                TextView sub = new TextView(ctx);
                sub.setText(app.subtitle != null && !app.subtitle.isEmpty() ? app.subtitle : "Web App");
                sub.setTextColor(theme.subtitle);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_PX, subPx);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                sLp.setMargins(0, fullHeight ? 8 : 5, 0, 0);
                content.addView(sub, sLp);

                addView(content, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
        }

        void setFocusedHover(boolean focused, boolean smooth) {
            if (this.focusedHover == focused) return;
            this.focusedHover = focused;
            invalidate();
            animate().cancel();
            float scale = 1f; // the rim and tint show focus; growing the card got clipped by the scroll view
            float ty = 0f;
            if (smooth) {
                animate().alpha(1f).scaleX(scale).scaleY(scale).translationY(ty)
                    .setDuration(120L).setInterpolator(new DecelerateInterpolator()).start();
            } else {
                setAlpha(1f);
                setScaleX(scale);
                setScaleY(scale);
                setTranslationY(ty);
            }
        }

        private void ensureShaders(float w, float h) {
            if (bgShader != null && cachedW == w && cachedH == h && cachedFocus == focusedHover) return;
            cachedW = w;
            cachedH = h;
            cachedFocus = focusedHover;
            int glow = tinted ? app.color : focusedHover ? theme.accent : Color.WHITE;
            int baseTop = blendColor(theme.cardGlass, glow, tinted ? (focusedHover ? 0.52f : 0.38f) : focusedHover ? 0.14f : 0.05f);
            int baseBot = blendColor(blendColor(theme.cardGlass, glow, tinted ? 0.08f : 0f), 0xFF000000, 0.38f);
            bgShader = new LinearGradient(0, 0, tinted ? w * 0.6f : 0, h, withAlpha(baseTop, 0xEE), withAlpha(baseBot, 0xEE), Shader.TileMode.CLAMP);
            specShader = new LinearGradient(0, 2f, w, 2f,
                new int[] { 0x08FFFFFF, focusedHover ? 0x55FFFFFF : 0x2EFFFFFF, 0x08FFFFFF },
                new float[] { 0.05f, 0.5f, 0.95f }, Shader.TileMode.CLAMP);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float rad = cornerRad;
            cardRect.set(2f, 2f, w - 2f, h - 2f);
            ensureShaders(w, h);

            // 1. Frosted dark glass base gradient (cached shader)
            p.setStyle(Paint.Style.FILL);
            p.setShader(bgShader);
            c.drawRoundRect(cardRect, rad, rad, p);

            // 2. Top-edge curved glass specular highlight (cached shader)
            p.setShader(specShader);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2f);
            c.drawLine(rad, 3f, w - rad, 3f, p);

            // 3. Outer rim: accent on touchpad hover, otherwise a hairline
            p.setShader(null);
            p.setColor(focusedHover ? theme.accent : 0x1CFFFFFF);
            p.setStrokeWidth(focusedHover ? 3f : 1.2f);
            c.drawRoundRect(cardRect, rad, rad, p);
            super.onDraw(c);
        }
    }

    /**
     * Live miniature 1920x720 cockpit preview shown inside Cockpit Menu -> Home & Layout -> App Panels.
     * Renders the exact CockpitLogic Fixed or Adaptive slot geometry for the currently visible apps.
     */
    private static final class AppPanelPreviewView extends View {
        private static final Typeface PREVIEW_BOLD = Typeface.create("sans-serif-medium", Typeface.BOLD);
        private final ThemeSpec theme;
        private final int layoutMode;
        private final boolean heroRight;
        private final List<AppItem> visibleApps;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        AppPanelPreviewView(Context ctx, ThemeSpec theme, int layoutMode, boolean heroRight, List<AppItem> visibleApps) {
            super(ctx);
            this.theme = theme;
            this.layoutMode = CockpitLogic.normalizeLayoutMode(layoutMode);
            this.heroRight = heroRight;
            this.visibleApps = visibleApps != null ? visibleApps : new ArrayList<AppItem>();
            stroke.setStyle(Paint.Style.STROKE);
            txt.setTypeface(PREVIEW_BOLD);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            // Outer container card
            fill.setColor(0xFF0E1420);
            rf.set(1f, 1f, w - 1f, h - 1f);
            c.drawRoundRect(rf, 16f, 16f, fill);
            stroke.setColor(withAlpha(theme.accent, 0x55));
            stroke.setStrokeWidth(1.5f);
            c.drawRoundRect(rf, 16f, 16f, stroke);

            // Header bar inside preview
            int total = visibleApps.size();
            int pages = CockpitLogic.pageCount(total, layoutMode);
            int onPage0 = CockpitLogic.pageAppCount(total, 0, layoutMode);
            String modeLabel = layoutMode == CockpitLogic.LAYOUT_ADAPTIVE ? "ADAPTIVE" : "FIXED 4\u00D72";
            String summary;
            if (total == 0) {
                summary = modeLabel + "  \u00B7  0 APPS  \u00B7  EMPTY STATE";
            } else if (pages > 1) {
                summary = modeLabel + "  \u00B7  " + total + " APPS  \u00B7  PAGE 1/" + pages
                    + " (" + onPage0 + " ON PAGE 1)";
            } else {
                summary = modeLabel + "  \u00B7  " + total + (total == 1 ? " APP" : " APPS");
            }
            txt.setColor(blendColor(theme.accent, Color.WHITE, 0.50f));
            txt.setTextSize(14f);
            txt.setTextAlign(Paint.Align.LEFT);
            c.drawText("LIVE PREVIEW  \u00B7  " + summary, 18f, 24f, txt);

            // Miniature 1920x720 cockpit frame centered below header
            float padX = 18f, topY = 36f, botPad = 14f;
            float availH = Math.max(40f, h - topY - botPad);
            float availW = Math.max(120f, w - padX * 2f);
            float frameW = Math.min(availW, availH * (1920f / 720f));
            float frameH = frameW * (720f / 1920f);
            float fx = (w - frameW) * 0.5f;
            float fy = topY + (availH - frameH) * 0.5f;

            fill.setColor(0xFF070A10);
            rf.set(fx, fy, fx + frameW, fy + frameH);
            c.drawRoundRect(rf, 10f, 10f, fill);
            stroke.setColor(0x30FFFFFF);
            stroke.setStrokeWidth(1f);
            c.drawRoundRect(rf, 10f, 10f, stroke);

            float heroW = frameW * (468f / 1920f);
            float divW = 1.5f;
            float heroX = heroRight ? (fx + frameW - heroW) : fx;
            float stageBoxX = heroRight ? fx : (fx + heroW + divW);
            float stageBoxW = frameW - heroW - divW;

            // Miniature Hero Panel (Clock + Now Playing silhouette)
            fill.setColor(0x16FFFFFF);
            rf.set(heroX + 6f, fy + 8f, heroX + heroW - 6f, fy + frameH - 8f);
            c.drawRoundRect(rf, 6f, 6f, fill);
            fill.setColor(0x55FFFFFF);
            rf.set(heroX + 14f, fy + 20f, heroX + heroW * 0.68f, fy + 34f);
            c.drawRoundRect(rf, 4f, 4f, fill);
            fill.setColor(withAlpha(theme.accent, 0x88));
            rf.set(heroX + 14f, fy + 42f, heroX + heroW * 0.45f, fy + 48f);
            c.drawRoundRect(rf, 3f, 3f, fill);
            fill.setColor(0x28FFFFFF);
            rf.set(heroX + 12f, fy + frameH - 36f, heroX + heroW - 12f, fy + frameH - 14f);
            c.drawRoundRect(rf, 5f, 5f, fill);

            // Stage panel area inside frame
            float sPad = 10f;
            int sx = Math.round(stageBoxX + sPad);
            int sy = Math.round(fy + 10f);
            int sw = Math.max(40, Math.round(stageBoxW - sPad * 2f));
            int sh = Math.max(30, Math.round(frameH - 20f));
            int sGap = 5;

            if (total == 0) {
                fill.setColor(0x14FFFFFF);
                rf.set(sx, sy, sx + sw, sy + sh);
                c.drawRoundRect(rf, 8f, 8f, fill);
                stroke.setColor(0x30FFFFFF);
                c.drawRoundRect(rf, 8f, 8f, stroke);
                txt.setColor(0xFF94A3B8);
                txt.setTextSize(13f);
                txt.setTextAlign(Paint.Align.CENTER);
                c.drawText("Empty State  \u00B7  Manage Apps", sx + sw * 0.5f, sy + sh * 0.5f + 5f, txt);
                return;
            }

            CockpitLogic.PanelSlot[] slots = (layoutMode == CockpitLogic.LAYOUT_ADAPTIVE)
                ? CockpitLogic.adaptiveSlots(onPage0, sw, sh, sGap)
                : CockpitLogic.fixedSlots(onPage0, sw, sh, sGap);

            txt.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < slots.length; i++) {
                CockpitLogic.PanelSlot s = slots[i];
                rf.set(sx + s.x, sy + s.y, sx + s.x + s.width, sy + s.y + s.height);
                fill.setColor(s.expanded ? withAlpha(theme.accent, 0x3A) : withAlpha(theme.accent, 0x22));
                c.drawRoundRect(rf, 6f, 6f, fill);
                stroke.setColor(s.expanded ? withAlpha(theme.accent, 0xDD) : 0x44FFFFFF);
                stroke.setStrokeWidth(s.expanded ? 1.5f : 1f);
                c.drawRoundRect(rf, 6f, 6f, stroke);

                String label = visibleApps.get(i).name;
                if (label.length() > 12 && s.width < 88) label = label.substring(0, 10) + "\u2026";
                txt.setColor(Color.WHITE);
                txt.setTextSize(s.height > 70 ? 13f : 11f);
                c.drawText(label, rf.centerX(), rf.centerY() + 4f, txt);
            }
        }
    }

    /**
     * Live miniature Quick Switcher preview inside Cockpit Menu -> Controls -> Side Panel Button.
     */
    private static final class QuickSwitcherPreviewView extends View {
        private static final Typeface PREVIEW_BOLD = Typeface.create("sans-serif-medium", Typeface.BOLD);
        private final ThemeSpec theme;
        private final int mode;
        private final boolean thumbsOn;
        private final int orderMode;
        private final int timeoutChoice;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        QuickSwitcherPreviewView(Context ctx, ThemeSpec theme, int mode, boolean thumbsOn, int orderMode, int timeoutChoice) {
            super(ctx);
            this.theme = theme;
            this.mode = QuickSwitcherLogic.normalizeMode(mode);
            this.thumbsOn = thumbsOn;
            this.orderMode = QuickSwitcherLogic.normalizeOrder(orderMode);
            this.timeoutChoice = QuickSwitcherLogic.normalizeTimeoutChoice(timeoutChoice);
            stroke.setStyle(Paint.Style.STROKE);
            txt.setTypeface(PREVIEW_BOLD);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            fill.setColor(0xFF0E1420);
            rf.set(1f, 1f, w - 1f, h - 1f);
            c.drawRoundRect(rf, 16f, 16f, fill);
            stroke.setColor(withAlpha(theme.accent, 0x55));
            stroke.setStrokeWidth(1.5f);
            c.drawRoundRect(rf, 16f, 16f, stroke);

            String modeTxt = mode == QuickSwitcherLogic.MODE_DIRECT ? "DIRECT CYCLE"
                : (mode == QuickSwitcherLogic.MODE_QUICK_SWITCHER ? "QUICK SWITCHER (SHORT PRESS)" : "HYBRID (HOLD TO OPEN)");
            long toMs = QuickSwitcherLogic.timeoutMs(timeoutChoice);
            String toTxt = toMs == 0L ? "MANUAL CLOSE" : (toMs / 1000L) + "S AUTO-HIDE";
            String ordTxt = orderMode == QuickSwitcherLogic.ORDER_RECENT ? "RECENT" : "FIXED";

            txt.setTextAlign(Paint.Align.LEFT);
            txt.setTextSize(13.5f);
            txt.setColor(blendColor(theme.accent, Color.WHITE, 0.50f));
            c.drawText("LIVE PREVIEW  \u00B7  " + modeTxt + "  \u00B7  " + ordTxt + "  \u00B7  " + toTxt, 18f, 24f, txt);

            // Overlay bar preview centered below header
            float barW = Math.min(w - 44f, 820f);
            float barH = h - 48f;
            float bx = (w - barW) * 0.5f;
            float by = 34f;
            fill.setColor(0xFF070A10);
            rf.set(bx, by, bx + barW, by + barH);
            c.drawRoundRect(rf, 14f, 14f, fill);
            stroke.setColor(mode == QuickSwitcherLogic.MODE_DIRECT ? 0x26FFFFFF : withAlpha(theme.accent, 0x99));
            stroke.setStrokeWidth(1.5f);
            c.drawRoundRect(rf, 14f, 14f, stroke);

            String[] cards = orderMode == QuickSwitcherLogic.ORDER_RECENT
                ? new String[] { "Android Auto", "YouTube", "Precision", "Spotify" }
                : new String[] { "Android Auto", "Precision", "Split Screen", "YouTube" };
            int[] cols = orderMode == QuickSwitcherLogic.ORDER_RECENT
                ? new int[] { 0xFF38BDF8, 0xFFEF4444, theme.accent, 0xFF22C55E }
                : new int[] { 0xFF38BDF8, theme.accent, 0xFF22C55E, 0xFFEF4444 };
            String[] tags = orderMode == QuickSwitcherLogic.ORDER_RECENT
                ? new String[] { "ACTIVE", "WARM", "HOME", "WARM" }
                : new String[] { "FULLSCREEN", "HOME", "AA + APP", "WARM" };

            float gap = 12f;
            float cPad = 14f;
            float cw = (barW - cPad * 2f - gap * 3f) / 4f;
            float ch = barH - 22f;
            float cy = by + 11f;
            int selIdx = 1; // Alt+Tab pre-selects previous item

            for (int i = 0; i < 4; i++) {
                float cx = bx + cPad + i * (cw + gap);
                boolean sel = (i == selIdx) && (mode != QuickSwitcherLogic.MODE_DIRECT);
                rf.set(cx, cy, cx + cw, cy + ch);
                fill.setColor(sel ? withAlpha(theme.accent, 0x34) : 0xFF131926);
                c.drawRoundRect(rf, 10f, 10f, fill);
                stroke.setColor(sel ? theme.accent : 0x24FFFFFF);
                stroke.setStrokeWidth(sel ? 2.2f : 1f);
                c.drawRoundRect(rf, 10f, 10f, stroke);

                if (thumbsOn) {
                    fill.setColor(withAlpha(cols[i], 0x44));
                    rf.set(cx + 8f, cy + 8f, cx + cw - 8f, cy + ch * 0.56f);
                    c.drawRoundRect(rf, 6f, 6f, fill);
                } else {
                    fill.setColor(withAlpha(cols[i], 0xCC));
                    rf.set(cx + 10f, cy + 10f, cx + 34f, cy + 34f);
                    c.drawRoundRect(rf, 6f, 6f, fill);
                }
                txt.setTextAlign(Paint.Align.LEFT);
                txt.setTextSize(10f);
                txt.setColor(sel ? theme.accent : 0xFF94A3B8);
                c.drawText(tags[i], cx + 10f, cy + ch - 24f, txt);
                txt.setTextSize(13f);
                txt.setColor(Color.WHITE);
                c.drawText(cards[i], cx + 10f, cy + ch - 9f, txt);
            }
        }
    }

    /**
     * Crisp Canvas-drawn vector icons for 30+ popular streaming, music, navigation & web apps.
     * Matches phone-app AppIconView 1:1 with zero missing glyphs on Android 5.1.
     */
    private static final class AppIconView extends View {
        private final String key;
        private final String fallback;
        private final int color;
        private final boolean mono; // one graphite family with white glyphs, or each brand's colors
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        AppIconView(Context ctx, AppItem item, boolean mono) {
            super(ctx);
            this.mono = mono;
            this.key = resolveKey(item);
            this.fallback = item.icon != null ? item.icon : "A";
            this.color = item.color;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
        }

        private static String resolveKey(AppItem item) {
            String id = item.id != null ? item.id.toLowerCase(Locale.US) : "";
            String url = item.url != null ? item.url.toLowerCase(Locale.US) : "";
            String name = item.name != null ? item.name.toLowerCase(Locale.US) : "";
            if (ACTION_ANDROID_AUTO.equals(url) || id.contains("android_auto")) return "aa";
            if (id.equals("yt_music") || url.contains("music.youtube")) return "yt_music";
            if (id.equals("youtube") || url.contains("youtube.com") || url.contains("youtu.be")) return "youtube";
            if (id.equals("plex") || url.contains("plex.tv")) return "plex";
            if (id.equals("spotify") || url.contains("spotify.com")) return "spotify";
            if (id.equals("netflix") || url.contains("netflix.com")) return "netflix";
            if (id.equals("crunchyroll") || url.contains("crunchyroll.com")) return "crunchyroll";
            if (id.equals("apple_music") || url.contains("music.apple.com")) return "apple_music";
            if (id.equals("apple_tv") || url.contains("tv.apple.com")) return "apple_tv";
            if (id.equals("twitch") || url.contains("twitch.tv")) return "twitch";
            if (id.equals("max") || url.contains("max.com") || url.contains("hbomax")) return "max";
            if (id.equals("hulu") || url.contains("hulu.com")) return "hulu";
            if (id.equals("paramount") || url.contains("paramountplus")) return "paramount";
            if (id.equals("peacock") || url.contains("peacocktv")) return "peacock";
            if (id.equals("tidal") || url.contains("tidal.com")) return "tidal";
            if (id.equals("deezer") || url.contains("deezer.com")) return "deezer";
            if (id.equals("tunein") || url.contains("tunein.com")) return "tunein";
            if (id.equals("audible") || url.contains("audible.com")) return "audible";
            if (id.equals("jellyfin") || url.contains("jellyfin") || name.contains("jellyfin")) return "jellyfin";
            if (id.equals("emby") || url.contains("emby") || name.contains("emby")) return "emby";
            if (id.equals("pluto") || url.contains("pluto.tv")) return "pluto";
            if (id.equals("tubi") || url.contains("tubitv.com")) return "tubi";
            if (id.equals("prime") || url.contains("primevideo")) return "prime";
            if (id.equals("disney") || url.contains("disneyplus")) return "disney";
            if (id.equals("soundcloud") || url.contains("soundcloud")) return "soundcloud";
            if (id.equals("radio_garden") || url.contains("radio.garden")) return "radio";
            if (id.equals("windy") || url.contains("windy.com") || name.contains("weather")) return "windy";
            if (id.equals("maps") || url.contains("maps.google")) return "maps";
            if (id.equals("waze") || url.contains("waze.com")) return "waze";
            if (id.equals("tiktok") || url.contains("tiktok.com")) return "tiktok";
            if (id.equals("instagram") || url.contains("instagram.com")) return "instagram";
            if (id.equals("reddit") || url.contains("reddit.com")) return "reddit";
            if (id.equals("x_twitter") || url.contains("x.com") || url.contains("twitter.com")) return "x_twitter";
            if (id.equals("chatgpt") || url.contains("chatgpt.com") || url.contains("openai.com")) return "chatgpt";
            if (id.equals("kick") || url.contains("kick.com")) return "kick";
            if (id.equals("browser") || url.contains("google.com")) return "browser";
            return "generic";
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float r = Math.min(w, h) * 0.28f;

            int topBg = color;
            int botBg = blendColor(color, 0xFF000000, 0.26f);
            if ("netflix".equals(key) || "tidal".equals(key) || "apple_tv".equals(key) || "tiktok".equals(key) || "x_twitter".equals(key)) {
                topBg = 0xFF171A21;
                botBg = 0xFF090A0E;
            } else if ("plex".equals(key)) {
                topBg = 0xFF23252E;
                botBg = 0xFF13151B;
            } else if ("spotify".equals(key)) {
                topBg = 0xFF1ED760;
                botBg = 0xFF159A43;
            } else if ("crunchyroll".equals(key)) {
                topBg = 0xFFFF6D1F;
                botBg = 0xFFD94A00;
            } else if ("hulu".equals(key)) {
                topBg = 0xFF1CE783;
                botBg = 0xFF0EA65B;
            } else if ("max".equals(key)) {
                topBg = 0xFF002BE7;
                botBg = 0xFF001489;
            } else if ("twitch".equals(key)) {
                topBg = 0xFF9146FF;
                botBg = 0xFF6424CC;
            } else if ("apple_music".equals(key)) {
                topBg = 0xFFFA2D48;
                botBg = 0xFFD81B60;
            } else if ("kick".equals(key)) {
                topBg = 0xFF14181F;
                botBg = 0xFF0A0D12;
            }

            if (mono) { topBg = 0xFF2A2D35; botBg = 0xFF17191E; }

            rect.set(0, 0, w, h);
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, 0, h, topBg, botBg, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, r, r, p);
            p.setShader(null);

            // Subtle upper gloss & inner rim for premium app-icon depth
            stroke.setColor(0x36FFFFFF);
            stroke.setStrokeWidth(Math.max(1.5f, w * 0.022f));
            rect.set(1.5f, 1.5f, w - 1.5f, h - 1.5f);
            c.drawRoundRect(rect, r - 1f, r - 1f, stroke);

            if ("aa".equals(key)) {
                p.setColor(Color.WHITE);
                path.reset();
                path.moveTo(cx, h * 0.18f);
                path.lineTo(w * 0.78f, h * 0.77f);
                path.lineTo(cx, h * 0.62f);
                path.lineTo(w * 0.22f, h * 0.77f);
                path.close();
                c.drawPath(path, p);
            } else if ("youtube".equals(key)) {
                p.setColor(Color.WHITE);
                path.reset();
                path.moveTo(w * 0.37f, h * 0.28f);
                path.lineTo(w * 0.72f, cy);
                path.lineTo(w * 0.37f, h * 0.72f);
                path.close();
                c.drawPath(path, p);
            } else if ("yt_music".equals(key)) {
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.075f);
                c.drawCircle(cx, cy, w * 0.31f, stroke);
                p.setColor(Color.WHITE);
                path.reset();
                path.moveTo(w * 0.42f, h * 0.36f);
                path.lineTo(w * 0.66f, cy);
                path.lineTo(w * 0.42f, h * 0.64f);
                path.close();
                c.drawPath(path, p);
            } else if ("spotify".equals(key)) {
                stroke.setColor(ink(0xFF0A140D));
                stroke.setStrokeWidth(w * 0.088f);
                rect.set(w * 0.20f, h * 0.27f, w * 0.80f, h * 0.56f);
                c.drawArc(rect, 212f, 116f, false, stroke);
                stroke.setStrokeWidth(w * 0.074f);
                rect.set(w * 0.25f, h * 0.43f, w * 0.75f, h * 0.68f);
                c.drawArc(rect, 214f, 112f, false, stroke);
                stroke.setStrokeWidth(w * 0.062f);
                rect.set(w * 0.31f, h * 0.57f, w * 0.69f, h * 0.79f);
                c.drawArc(rect, 216f, 108f, false, stroke);
            } else if ("plex".equals(key)) {
                p.setColor(ink(0xFFE5A00D));
                path.reset();
                path.moveTo(w * 0.34f, h * 0.20f);
                path.lineTo(w * 0.52f, h * 0.20f);
                path.lineTo(w * 0.72f, cy);
                path.lineTo(w * 0.52f, h * 0.80f);
                path.lineTo(w * 0.34f, h * 0.80f);
                path.lineTo(w * 0.54f, cy);
                path.close();
                c.drawPath(path, p);
            } else if ("netflix".equals(key)) {
                float bw = w * 0.145f;
                float left = w * 0.28f;
                float right = w * 0.72f;
                float top = h * 0.18f;
                float bot = h * 0.82f;
                p.setColor(mono ? 0xFFAAB1BC : 0xFFB20710);
                c.drawRect(left, top, left + bw, bot, p);
                c.drawRect(right - bw, top, right, bot, p);
                p.setColor(ink(0xFFE50914));
                path.reset();
                path.moveTo(left, top);
                path.lineTo(left + bw, top);
                path.lineTo(right, bot);
                path.lineTo(right - bw, bot);
                path.close();
                c.drawPath(path, p);
            } else if ("crunchyroll".equals(key)) {
                p.setColor(Color.WHITE);
                c.drawCircle(cx, cy, w * 0.31f, p);
                p.setColor(cut(0xFFF47521));
                c.drawCircle(cx + w * 0.07f, cy + h * 0.02f, w * 0.21f, p);
                p.setColor(Color.WHITE);
                c.drawCircle(cx + w * 0.14f, cy - h * 0.05f, w * 0.075f, p);
            } else if ("apple_music".equals(key)) {
                p.setColor(Color.WHITE);
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.07f);
                c.drawLine(w * 0.38f, h * 0.68f, w * 0.38f, h * 0.30f, stroke);
                c.drawLine(w * 0.68f, h * 0.62f, w * 0.68f, h * 0.24f, stroke);
                path.reset();
                path.moveTo(w * 0.35f, h * 0.30f);
                path.lineTo(w * 0.71f, h * 0.22f);
                path.lineTo(w * 0.71f, h * 0.34f);
                path.lineTo(w * 0.35f, h * 0.42f);
                path.close();
                c.drawPath(path, p);
                c.drawCircle(w * 0.32f, h * 0.70f, w * 0.095f, p);
                c.drawCircle(w * 0.62f, h * 0.64f, w * 0.095f, p);
            } else if ("twitch".equals(key)) {
                p.setColor(Color.WHITE);
                path.reset();
                path.moveTo(w * 0.24f, h * 0.22f);
                path.lineTo(w * 0.78f, h * 0.22f);
                path.lineTo(w * 0.78f, h * 0.58f);
                path.lineTo(w * 0.64f, h * 0.72f);
                path.lineTo(w * 0.48f, h * 0.72f);
                path.lineTo(w * 0.36f, h * 0.82f);
                path.lineTo(w * 0.36f, h * 0.72f);
                path.lineTo(w * 0.24f, h * 0.72f);
                path.close();
                c.drawPath(path, p);
                p.setColor(cut(0xFF7C3AED));
                c.drawRect(w * 0.44f, h * 0.35f, w * 0.51f, h * 0.52f, p);
                c.drawRect(w * 0.60f, h * 0.35f, w * 0.67f, h * 0.52f, p);
            } else if ("max".equals(key)) {
                drawWordmark(c, "max", w, h, 0.35f, Color.WHITE);
            } else if ("hulu".equals(key)) {
                drawWordmark(c, "hulu", w, h, 0.32f, ink(0xFF04140B));
            } else if ("apple_tv".equals(key)) {
                drawWordmark(c, "tv+", w, h, 0.34f, Color.WHITE);
            } else if ("kick".equals(key)) {
                drawWordmark(c, "K", w, h, 0.56f, ink(0xFF53FC18));
            } else if ("paramount".equals(key)) {
                p.setColor(Color.WHITE);
                path.reset();
                path.moveTo(w * 0.20f, h * 0.76f);
                path.lineTo(cx, h * 0.36f);
                path.lineTo(w * 0.80f, h * 0.76f);
                path.close();
                c.drawPath(path, p);
                // Arc of stars
                float[] sx = { 0.24f, 0.34f, 0.50f, 0.66f, 0.76f };
                float[] sy = { 0.46f, 0.30f, 0.22f, 0.30f, 0.46f };
                for (int i = 0; i < sx.length; i++) {
                    c.drawCircle(w * sx[i], h * sy[i], w * 0.036f, p);
                }
            } else if ("peacock".equals(key)) {
                int[] cols = { 0xFFFACC15, 0xFFF97316, 0xFFEF4444, 0xFFA855F7, 0xFF3B82F6, 0xFF22C55E };
                for (int i = 0; i < 6; i++) {
                    p.setColor(cols[i]);
                    float px = (i < 3) ? w * 0.34f : w * 0.66f;
                    float py = h * (0.28f + (i % 3) * 0.22f);
                    c.drawCircle(px, py, w * 0.11f, p);
                }
            } else if ("tidal".equals(key)) {
                p.setColor(Color.WHITE);
                float d = w * 0.125f;
                drawDiamond(c, cx - d * 2f, h * 0.40f, d);
                drawDiamond(c, cx, h * 0.40f, d);
                drawDiamond(c, cx + d * 2f, h * 0.40f, d);
                drawDiamond(c, cx, h * 0.40f + d * 2f, d);
            } else if ("deezer".equals(key)) {
                p.setColor(Color.WHITE);
                float bw = w * 0.11f;
                float gap = w * 0.05f;
                float startX = w * 0.21f;
                float[] heights = { 0.22f, 0.38f, 0.54f, 0.32f };
                for (int i = 0; i < 4; i++) {
                    float x0 = startX + i * (bw + gap);
                    rect.set(x0, h * (0.76f - heights[i]), x0 + bw, h * 0.76f);
                    c.drawRoundRect(rect, bw * 0.4f, bw * 0.4f, p);
                }
            } else if ("tunein".equals(key) || "radio".equals(key)) {
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.068f);
                c.drawCircle(cx, cy, w * 0.08f, p);
                p.setColor(Color.WHITE);
                c.drawCircle(cx, cy, w * 0.09f, p);
                rect.set(cx - w * 0.21f, cy - h * 0.21f, cx + w * 0.21f, cy + h * 0.21f);
                c.drawArc(rect, -45f, 90f, false, stroke);
                c.drawArc(rect, 135f, 90f, false, stroke);
                rect.set(cx - w * 0.33f, cy - h * 0.33f, cx + w * 0.33f, cy + h * 0.33f);
                c.drawArc(rect, -45f, 90f, false, stroke);
                c.drawArc(rect, 135f, 90f, false, stroke);
            } else if ("audible".equals(key)) {
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.075f);
                path.reset();
                path.moveTo(w * 0.22f, h * 0.62f);
                path.lineTo(cx, h * 0.78f);
                path.lineTo(w * 0.78f, h * 0.62f);
                c.drawPath(path, stroke);
                rect.set(w * 0.30f, h * 0.32f, w * 0.70f, h * 0.68f);
                c.drawArc(rect, 210f, 120f, false, stroke);
                rect.set(w * 0.20f, h * 0.20f, w * 0.80f, h * 0.74f);
                c.drawArc(rect, 212f, 116f, false, stroke);
            } else if ("jellyfin".equals(key)) {
                p.setColor(Color.WHITE);
                path.reset();
                path.moveTo(cx, h * 0.18f);
                path.lineTo(w * 0.80f, h * 0.76f);
                path.lineTo(w * 0.20f, h * 0.76f);
                path.close();
                c.drawPath(path, p);
                p.setColor(cut(color));
                path.reset();
                path.moveTo(cx, h * 0.38f);
                path.lineTo(w * 0.64f, h * 0.68f);
                path.lineTo(w * 0.36f, h * 0.68f);
                path.close();
                c.drawPath(path, p);
            } else if ("emby".equals(key)) {
                p.setColor(Color.WHITE);
                drawDiamond(c, cx, cy, w * 0.32f);
                p.setColor(cut(color));
                path.reset();
                path.moveTo(w * 0.43f, h * 0.36f);
                path.lineTo(w * 0.64f, cy);
                path.lineTo(w * 0.43f, h * 0.64f);
                path.close();
                c.drawPath(path, p);
            } else if ("browser".equals(key)) {
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.065f);
                float gr = w * 0.30f;
                c.drawCircle(cx, cy, gr, stroke);
                c.drawLine(cx - gr, cy, cx + gr, cy, stroke);
                rect.set(cx - gr * 0.50f, cy - gr, cx + gr * 0.50f, cy + gr);
                c.drawOval(rect, stroke);
            } else if ("pluto".equals(key)) {
                p.setColor(Color.WHITE);
                c.drawCircle(cx, cy, w * 0.24f, p);
                p.setColor(0xFFFACC15);
                c.drawCircle(w * 0.72f, h * 0.28f, w * 0.09f, p);
            } else if ("prime".equals(key)) {
                p.setColor(Color.WHITE);
                path.reset();
                path.moveTo(w * 0.39f, h * 0.25f);
                path.lineTo(w * 0.67f, h * 0.44f);
                path.lineTo(w * 0.39f, h * 0.63f);
                path.close();
                c.drawPath(path, p);
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.072f);
                rect.set(w * 0.22f, h * 0.46f, w * 0.78f, h * 0.80f);
                c.drawArc(rect, 22f, 136f, false, stroke);
            } else if ("disney".equals(key)) {
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.062f);
                rect.set(w * 0.16f, h * 0.22f, w * 0.84f, h * 0.68f);
                c.drawArc(rect, 195f, 150f, false, stroke);
                drawWordmark(c, "D+", w, h * 1.12f, 0.36f, Color.WHITE);
            } else if ("soundcloud".equals(key)) {
                p.setColor(Color.WHITE);
                c.drawCircle(w * 0.58f, h * 0.50f, w * 0.19f, p);
                c.drawCircle(w * 0.38f, h * 0.58f, w * 0.14f, p);
                rect.set(w * 0.24f, h * 0.54f, w * 0.77f, h * 0.70f);
                c.drawRoundRect(rect, w * 0.08f, w * 0.08f, p);
            } else if ("windy".equals(key)) {
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.072f);
                c.drawLine(w * 0.22f, h * 0.38f, w * 0.64f, h * 0.38f, stroke);
                c.drawLine(w * 0.18f, h * 0.54f, w * 0.78f, h * 0.54f, stroke);
                c.drawLine(w * 0.28f, h * 0.70f, w * 0.62f, h * 0.70f, stroke);
            } else if ("maps".equals(key)) {
                p.setColor(Color.WHITE);
                c.drawCircle(cx, h * 0.40f, w * 0.21f, p);
                path.reset();
                path.moveTo(cx - w * 0.17f, h * 0.48f);
                path.lineTo(cx, h * 0.80f);
                path.lineTo(cx + w * 0.17f, h * 0.48f);
                path.close();
                c.drawPath(path, p);
                p.setColor(cut(color));
                c.drawCircle(cx, h * 0.40f, w * 0.09f, p);
            } else if ("waze".equals(key)) {
                p.setColor(Color.WHITE);
                rect.set(w * 0.22f, h * 0.26f, w * 0.78f, h * 0.70f);
                c.drawOval(rect, p);
                c.drawCircle(w * 0.36f, h * 0.72f, w * 0.075f, p);
                c.drawCircle(w * 0.64f, h * 0.72f, w * 0.075f, p);
                p.setColor(cut(0xFF0F172A));
                c.drawCircle(w * 0.44f, h * 0.44f, w * 0.045f, p);
                c.drawCircle(w * 0.60f, h * 0.44f, w * 0.045f, p);
            } else if ("tiktok".equals(key)) {
                stroke.setStrokeWidth(w * 0.095f);
                stroke.setColor(0xFF25F4EE);
                c.drawLine(cx - 2f, h * 0.24f, cx - 2f, h * 0.66f, stroke);
                stroke.setColor(0xFFFE2C55);
                c.drawLine(cx + 3f, h * 0.24f, cx + 3f, h * 0.66f, stroke);
                stroke.setColor(Color.WHITE);
                c.drawLine(cx, h * 0.24f, cx, h * 0.66f, stroke);
                rect.set(cx, h * 0.20f, w * 0.74f, h * 0.44f);
                c.drawArc(rect, 90f, 90f, false, stroke);
                c.drawCircle(w * 0.38f, h * 0.66f, w * 0.11f, stroke);
            } else if ("instagram".equals(key)) {
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.07f);
                rect.set(w * 0.22f, h * 0.22f, w * 0.78f, h * 0.78f);
                c.drawRoundRect(rect, w * 0.16f, w * 0.16f, stroke);
                c.drawCircle(cx, cy, w * 0.14f, stroke);
                p.setColor(Color.WHITE);
                c.drawCircle(w * 0.67f, h * 0.33f, w * 0.045f, p);
            } else if ("reddit".equals(key)) {
                p.setColor(Color.WHITE);
                rect.set(w * 0.22f, h * 0.38f, w * 0.78f, h * 0.76f);
                c.drawOval(rect, p);
                c.drawCircle(w * 0.24f, h * 0.50f, w * 0.075f, p);
                c.drawCircle(w * 0.76f, h * 0.50f, w * 0.075f, p);
                p.setColor(cut(color));
                c.drawCircle(w * 0.40f, h * 0.55f, w * 0.055f, p);
                c.drawCircle(w * 0.60f, h * 0.55f, w * 0.055f, p);
            } else if ("x_twitter".equals(key)) {
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.095f);
                c.drawLine(w * 0.26f, h * 0.24f, w * 0.74f, h * 0.76f, stroke);
                c.drawLine(w * 0.74f, h * 0.24f, w * 0.26f, h * 0.76f, stroke);
            } else if ("chatgpt".equals(key)) {
                stroke.setColor(Color.WHITE);
                stroke.setStrokeWidth(w * 0.068f);
                for (int i = 0; i < 6; i++) {
                    double ang = Math.toRadians(i * 60);
                    float px = cx + (float) Math.cos(ang) * w * 0.14f;
                    float py = cy + (float) Math.sin(ang) * h * 0.14f;
                    c.drawCircle(px, py, w * 0.15f, stroke);
                }
            } else {
                String txt = fallback.length() > 3 ? fallback.substring(0, 3) : fallback;
                drawWordmark(c, txt, w, h, txt.length() > 2 ? 0.32f : 0.42f, Color.WHITE);
            }
        }

        private int ink(int brand) { return mono ? Color.WHITE : brand; }
        private int cut(int brand) { return mono ? 0xFF1F2127 : brand; }

        private void drawDiamond(Canvas c, float cx, float cy, float r) {
            path.reset();
            path.moveTo(cx, cy - r);
            path.lineTo(cx + r, cy);
            path.lineTo(cx, cy + r);
            path.lineTo(cx - r, cy);
            path.close();
            c.drawPath(path, p);
        }

        private void drawWordmark(Canvas c, String txt, float w, float h, float scale, int textColor) {
            p.setColor(textColor);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            p.setTextSize(w * scale);
            Paint.FontMetrics fm = p.getFontMetrics();
            float ty = h * 0.5f - (fm.ascent + fm.descent) * 0.5f;
            c.drawText(txt, w * 0.5f, ty, p);
        }
    }

    /** Music card background: the album art, blurred and darkened (plain graphite when there is no art). */
    private static final class ArtBackdrop extends android.graphics.drawable.Drawable {
        private static final int N = 32;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF r = new RectF();
        private final android.graphics.Matrix m = new android.graphics.Matrix();
        private Bitmap source, small;
        private int base = 0xFF15171C;

        void setArt(Bitmap art, int glass) {
            if (art != null && art.isRecycled()) art = null;
            if (art == source && base == (glass | 0xFF000000)) return;
            base = glass | 0xFF000000;
            source = art;
            small = art == null ? null : blur(art);
            invalidateSelf();
        }

        private static Bitmap blur(Bitmap art) {
            int[] a = new int[N * N], b = new int[N * N];
            Bitmap s = Bitmap.createScaledBitmap(art, N, N, true);
            s.getPixels(a, 0, N, 0, 0, N, N);
            for (int pass = 0; pass < 6; pass++) { // three horizontal + three vertical box passes
                int step = pass % 2 == 0 ? 1 : N, other = pass % 2 == 0 ? N : 1;
                for (int line = 0; line < N; line++) for (int i = 0; i < N; i++) {
                    int red = 0, green = 0, blue = 0;
                    for (int k = -3; k <= 3; k++) {
                        int c = a[line * other + Math.max(0, Math.min(N - 1, i + k)) * step];
                        red += Color.red(c); green += Color.green(c); blue += Color.blue(c);
                    }
                    b[line * other + i * step] = Color.rgb(red / 7, green / 7, blue / 7);
                }
                int[] t = a; a = b; b = t;
            }
            return Bitmap.createBitmap(a, N, N, Bitmap.Config.ARGB_8888);
        }

        @Override public void draw(Canvas c) {
            r.set(getBounds());
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.setColor(base);
            c.drawRoundRect(r, 20f, 20f, p);
            if (small != null) {
                android.graphics.BitmapShader s = new android.graphics.BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                m.setScale(r.width() / N, r.height() / N);
                m.postTranslate(r.left, r.top);
                s.setLocalMatrix(m);
                p.setShader(s);
                p.setAlpha(0xFF);
                c.drawRoundRect(r, 20f, 20f, p);
                p.setShader(new LinearGradient(0, r.top, 0, r.bottom, 0x9908090C, 0xE608090C, Shader.TileMode.CLAMP));
                c.drawRoundRect(r, 20f, 20f, p);
                p.setShader(null);
            }
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.2f);
            p.setColor(0x24FFFFFF);
            r.inset(1f, 1f);
            c.drawRoundRect(r, 20f, 20f, p);
        }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** Dock icons drawn by hand: no font glyphs, so nothing can come out as an empty box. */
    private static final class DockIcon extends android.graphics.drawable.Drawable {
        private final boolean menu;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        DockIcon(boolean menu) { this.menu = menu; setBounds(0, 0, 34, 20); }
        static CharSequence label(boolean menu, String text) {
            android.text.SpannableString s = new android.text.SpannableString("i" + text);
            s.setSpan(new android.text.style.ImageSpan(new DockIcon(menu), android.text.style.ImageSpan.ALIGN_BASELINE), 0, 1, 0);
            return s;
        }
        @Override public void draw(Canvas c) {
            p.setColor(Color.WHITE);
            p.setStrokeWidth(2.4f);
            p.setStrokeCap(Paint.Cap.ROUND);
            if (menu) {
                p.setStyle(Paint.Style.FILL);
                for (int i = 0; i < 3; i++) c.drawLine(2f, 7f + i * 6f, i == 1 ? 15f : 20f, 7f + i * 6f, p);
            } else {
                p.setStyle(Paint.Style.STROKE);
                c.drawCircle(11f, 13f, 8f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawArc(new RectF(3f, 5f, 19f, 21f), 90f, 180f, true, p);
            }
        }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** Consistent hand-drawn vector icons for the 6 Cockpit Menu categories (Android 5.1 font-independent). */
    private static final class MenuCatIcon extends android.graphics.drawable.Drawable {
        private final int cat;
        private final int color;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        MenuCatIcon(int cat, int color) { this.cat = cat; this.color = color; setBounds(0, 0, 32, 22); }
        static CharSequence label(int cat, String text, int color) {
            android.text.SpannableString s = new android.text.SpannableString("i  " + text);
            s.setSpan(new android.text.style.ImageSpan(new MenuCatIcon(cat, color), android.text.style.ImageSpan.ALIGN_BASELINE), 0, 1, 0);
            return s;
        }
        @Override public void draw(Canvas c) {
            p.setColor(color);
            p.setStrokeWidth(2.1f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            if (cat == 0) { // Appearance: contrast/palette circle
                p.setStyle(Paint.Style.STROKE);
                c.drawCircle(11f, 12f, 8f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawArc(new RectF(3f, 4f, 19f, 20f), 90f, 180f, true, p);
            } else if (cat == 1) { // Home & Layout: split layout frame
                p.setStyle(Paint.Style.STROKE);
                c.drawRoundRect(new RectF(2.5f, 4.5f, 19.5f, 19.5f), 3f, 3f, p);
                c.drawLine(8.5f, 4.5f, 8.5f, 19.5f, p);
            } else if (cat == 2) { // Cluster & Sport: speedometer arc + needle
                p.setStyle(Paint.Style.STROKE);
                c.drawArc(new RectF(2.5f, 4.5f, 19.5f, 21.5f), 180f, 180f, false, p);
                c.drawLine(11f, 14f, 16.5f, 8.5f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(11f, 14f, 2f, p);
            } else if (cat == 3) { // Apps & Media: 2x2 grid
                p.setStyle(Paint.Style.FILL);
                c.drawRoundRect(new RectF(3f, 4.5f, 9.5f, 11f), 2f, 2f, p);
                c.drawRoundRect(new RectF(12.5f, 4.5f, 19f, 11f), 2f, 2f, p);
                c.drawRoundRect(new RectF(3f, 13.5f, 9.5f, 20f), 2f, 2f, p);
                c.drawRoundRect(new RectF(12.5f, 13.5f, 19f, 20f), 2f, 2f, p);
            } else if (cat == 4) { // Controls: touchpad surface + cursor dot
                p.setStyle(Paint.Style.STROKE);
                c.drawRoundRect(new RectF(2.5f, 4.5f, 19.5f, 19.5f), 3f, 3f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(11f, 12f, 2.5f, p);
            } else if (cat == 6) { // Quick Actions: crisp monochrome precision bolt
                p.setStyle(Paint.Style.STROKE);
                Path bolt = new Path();
                bolt.moveTo(13.2f, 3.5f);
                bolt.lineTo(6.2f, 12.2f);
                bolt.lineTo(11.4f, 12.2f);
                bolt.lineTo(8.8f, 20.0f);
                bolt.lineTo(16.2f, 10.8f);
                bolt.lineTo(11.0f, 10.8f);
                bolt.close();
                c.drawPath(bolt, p);
            } else { // System: 3 precision sliders
                p.setStyle(Paint.Style.STROKE);
                c.drawLine(3f, 7f, 19f, 7f, p);
                c.drawLine(3f, 12f, 19f, 12f, p);
                c.drawLine(3f, 17f, 19f, 17f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(8f, 7f, 2.2f, p);
                c.drawCircle(14.5f, 12f, 2.2f, p);
                c.drawCircle(9.5f, 17f, 2.2f, p);
            }
        }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** Compact rounded-square album art tile for Now Playing (or themed music emblem when no art). */
    private static final class RoundedArtView extends View {
        private Bitmap art;
        private int accent = 0xFFFB7185;
        private int glow = 0xFFE11D48;
        private float cachedW = -1f, cachedH = -1f;
        private int cachedAccent = 0, cachedGlow = 0;
        private Shader fallbackShader;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF bounds = new RectF();
        private final Rect src = new Rect();

        RoundedArtView(Context ctx) {
            super(ctx);
            border.setStyle(Paint.Style.STROKE);
            border.setColor(0x38FFFFFF);
            border.setStrokeWidth(1.5f);
        }

        void setArt(Bitmap bmp, int accentColor, int glowColor) {
            this.art = bmp;
            this.accent = accentColor;
            this.glow = glowColor;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float rad = 14f;
            bounds.set(0, 0, w, h);
            clip.reset();
            clip.addRoundRect(bounds, rad, rad, Path.Direction.CW);

            int save = c.save();
            c.clipPath(clip);
            if (art != null && !art.isRecycled()) {
                int bw = art.getWidth();
                int bh = art.getHeight();
                int side = Math.min(bw, bh);
                int ox = (bw - side) / 2;
                int oy = (bh - side) / 2;
                src.set(ox, oy, ox + side, oy + side);
                paint.setShader(null);
                c.drawBitmap(art, src, bounds, paint);
            } else {
                if (fallbackShader == null || cachedW != w || cachedH != h || cachedAccent != accent || cachedGlow != glow) {
                    cachedW = w; cachedH = h; cachedAccent = accent; cachedGlow = glow;
                    fallbackShader = new LinearGradient(0, 0, w, h, glow, blendColor(accent, 0xFF0B0F1A, 0.55f), Shader.TileMode.CLAMP);
                }
                paint.setShader(fallbackShader);
                c.drawRect(bounds, paint);
                paint.setShader(null);
                paint.setColor(0xE6FFFFFF);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
                paint.setTextSize(w * 0.46f);
                Paint.FontMetrics fm = paint.getFontMetrics();
                c.drawText("\u266B", w * 0.5f, h * 0.5f - (fm.ascent + fm.descent) * 0.5f, paint);
            }
            c.restoreToCount(save);

            bounds.set(1f, 1f, w - 1f, h - 1f);
            c.drawRoundRect(bounds, rad, rad, border);
        }
    }

    /** Crisp Canvas-drawn vector media buttons (Prev, Play, Pause, Next) — zero missing Android 5.1 glyphs! */
    private static final class MediaControlView extends View {
        static final int KIND_PREV = 0;
        static final int KIND_PLAY = 1;
        static final int KIND_PAUSE = 2;
        static final int KIND_NEXT = 3;

        private int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF bar = new RectF();

        MediaControlView(Context ctx, int kind) {
            super(ctx);
            this.kind = kind;
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
        }

        void setKind(int nextKind) {
            if (this.kind == nextKind) return;
            this.kind = nextKind;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float s = Math.min(w, h) * 0.24f; // crisp icon radius

            if (kind == KIND_PLAY) {
                path.reset();
                path.moveTo(cx - s * 0.72f, cy - s);
                path.lineTo(cx + s * 1.05f, cy);
                path.lineTo(cx - s * 0.72f, cy + s);
                path.close();
                c.drawPath(path, p);
            } else if (kind == KIND_PAUSE) {
                float bw = s * 0.52f;
                float gap = s * 0.36f;
                bar.set(cx - gap - bw, cy - s * 0.95f, cx - gap, cy + s * 0.95f);
                c.drawRoundRect(bar, 2.5f, 2.5f, p);
                bar.set(cx + gap, cy - s * 0.95f, cx + gap + bw, cy + s * 0.95f);
                c.drawRoundRect(bar, 2.5f, 2.5f, p);
            } else if (kind == KIND_PREV) {
                float bw = s * 0.34f;
                bar.set(cx - s * 1.05f, cy - s * 0.90f, cx - s * 1.05f + bw, cy + s * 0.90f);
                c.drawRoundRect(bar, 2f, 2f, p);
                path.reset();
                path.moveTo(cx + s * 0.95f, cy - s * 0.90f);
                path.lineTo(cx - s * 0.52f, cy);
                path.lineTo(cx + s * 0.95f, cy + s * 0.90f);
                path.close();
                c.drawPath(path, p);
            } else if (kind == KIND_NEXT) {
                float bw = s * 0.34f;
                path.reset();
                path.moveTo(cx - s * 0.95f, cy - s * 0.90f);
                path.lineTo(cx + s * 0.52f, cy);
                path.lineTo(cx - s * 0.95f, cy + s * 0.90f);
                path.close();
                c.drawPath(path, p);
                bar.set(cx + s * 1.05f - bw, cy - s * 0.90f, cx + s * 1.05f, cy + s * 0.90f);
                c.drawRoundRect(bar, 2f, 2f, p);
            }
        }
    }
}
