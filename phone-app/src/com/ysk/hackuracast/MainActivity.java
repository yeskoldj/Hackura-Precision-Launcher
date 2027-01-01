package com.ysk.hackuracast;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.companion.AssociationRequest;
import android.companion.BluetoothDeviceFilter;
import android.companion.CompanionDeviceManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Redesigned Precision 4-Tab Android Companion (Drive / Cockpit / Apps / Settings).
 * Prioritizes one-handed thumb reach, progressive Welcome Car studio, contextual Update hierarchy,
 * progressive disclosure for advanced/network controls, and zero visual clutter.
 * Preserves 100% of existing SharedPreferences, AppCatalog, CastService, OTA, and FCM contracts.
 */
public final class MainActivity extends Activity {
    private static final int REQ_MEDIA_PROJECTION = 101;
    private static final int REQ_PERMISSIONS = 102;
    private static final int REQ_VOICE_SEARCH = 104;
    private static final int REQ_VOICE_TYPE = 105;
    private static final int REQ_COMPANION_BT = 106;
    private static final int REQ_PICK_VEHICLE_OTA = 108; // 107 is WallpaperPicker.REQUEST
    private static final String PREFS = "hackura_cast_prefs";

    private static final int TAB_DRIVE    = 0;
    private static final int TAB_COCKPIT  = 1;
    private static final int TAB_APPS     = 2;
    private static final int TAB_SETTINGS = 3;

    private static final int BG_PAGE       = PrecisionUi.BG_PAGE;
    private static final int BG_CARD       = PrecisionUi.BG_CARD;
    private static final int BG_INPUT      = PrecisionUi.BG_INPUT;
    private static final int BORDER_SUBTLE = PrecisionUi.BORDER_SUBTLE;
    private static final int TEXT_MUTED    = PrecisionUi.TEXT_SECONDARY;

    private AppCatalog.State catalogState;
    private String activeCategory = "ENABLED"; // ENABLED, ALL, Video & Streaming, MUSIC_WEB
    private int activeTab = TAB_DRIVE;

    // Persistent top chrome + bottom nav
    private TextView statusDot;
    private TextView statusView;
    private ScrollView mainScrollView;
    private final LinearLayout[] tabPages = new LinearLayout[4];
    private final LinearLayout[] navTabs = new LinearLayout[4];
    private final PrecisionIcons.IconView[] navIcons = new PrecisionIcons.IconView[4];
    private final TextView[] navLabels = new TextView[4];
    private TextView driveUpdateDot;

    // Drive tab refs
    private Button standbyBtn;
    private Button browserBtn;
    private Button stopBtn;
    private Button btQuickBtn;
    private Button doctorBtnRef;
    private EditText searchInput;

    // Contextual Smart Update Banner (Drive)
    private LinearLayout updateCardRef;
    private TextView updateBadgeView;
    private TextView updateHeadlineView;
    private TextView updateDetailView;
    private TextView updateNoteView;
    private TextView otaStatusLabel;
    private TextView diagStatusLabel;
    private Button diagShareBtn;
    private Button updatePrimaryBtn;
    private Button updateSecondaryBtn;
    private LinearLayout updateCompactRow;
    private TextView updateCompactText;
    private Button updateCompactCheckBtn;

    // Cockpit tab refs (Progressive Welcome Car Studio + Theme + Driver)
    private WelcomeCarPreviewView welcomePreview;
    private final Button[] modelBtns = new Button[3];
    private LinearLayout colorStepSection;
    private LinearLayout colorSwatchRow;
    private LinearLayout extColorHdr;
    private PrecisionIcons.IconView extColorChev;
    private LinearLayout extColorSwatchRow;
    private TextView colorDownloadStatus;
    private boolean extColorsExpanded = false;
    private boolean colorDownloadBusy = false;
    private TextView colorSelectedLabel;
    private final Button[] welcomeAnimBtns = new Button[AppCatalog.WELCOME_LABELS.length];
    private View themeCardRef;
    private LinearLayout themeRow;
    private TextView photoLabel;
    private WallpaperPicker wallpaper;
    private EditText driverNameInput;
    private PrecisionUi.ToggleRow startLauncherCheck;
    private LinearLayout entranceExpandContent;
    private TextView entranceSummaryBadge;
    private PrecisionIcons.IconView entranceChev;
    private boolean entranceExpanded = false;
    private final Button[] entranceAnimBtns = new Button[AppCatalog.ENTRANCE_LABELS.length];

    // Apps tab refs
    private Button phoneLoginBtn;
    private LinearLayout catRow;
    private LinearLayout appsListContainer;

    // Settings tab refs
    private PrecisionUi.ToggleRow autoConnectCheck;
    private PrecisionUi.ToggleRow bgAudioCheck;
    private TextView carBtStatusView;
    private TextView audioSyncBadge;
    private PrecisionIcons.IconView audioSyncChev;
    private LinearLayout audioSyncExpand;
    private boolean audioSyncExpanded = false;
    private TextView networkSummaryView;
    private PrecisionIcons.IconView networkChev;
    private LinearLayout networkExpand;
    private boolean networkExpanded = false;
    private EditText netHostInput;
    private EditText netPortInput;
    private Button netFindBtn;
    private TextView settingsUpdateSummary;
    private PrecisionUi.ToggleRow pushAlertsRow;
    private LinearLayout advancedContent;
    private PrecisionIcons.IconView advancedChevron;
    private boolean advancedExpanded = false;
    private TextView a11yStatusView;
    private final Button[] resBtns = new Button[3];
    private int selectedResIdx = 0;
    private PrecisionUi.ToggleRow fillCheck;
    private PrecisionUi.ToggleRow audioCheck;

    private PhoneCoachOverlay phoneCoachOverlay;
    private boolean whatsNewShownThisLaunch = false;
    private boolean resumed;
    private int pendingAction = 0; // 1 = browser, 2 = mirror, 3 = standby, 4 = bt

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            boolean running = intent.getBooleanExtra(CastService.EXTRA_RUNNING, false);
            int mode = intent.getIntExtra(CastService.EXTRA_MODE, CastService.MODE_NONE);
            String msg = intent.getStringExtra(CastService.EXTRA_MESSAGE);
            updateUi(running, mode, msg == null ? "" : msg);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window win = getWindow();
        if (win != null) {
            win.setStatusBarColor(BG_PAGE);
            win.setNavigationBarColor(0xFF080D17);
        }

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        selectedResIdx = Math.max(0, Math.min(2, prefs.getInt("res_idx", 0)));
        catalogState = AppCatalog.load(this);

        // Root shell: Persistent compact top header + scrollable active tab + 4-tab thumb-zone bottom bar
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(BG_PAGE);

        shell.addView(buildTopHeader());

        ScrollView scroll = new ScrollView(this);
        mainScrollView = scroll;
        scroll.setBackgroundColor(BG_PAGE);
        scroll.setFillViewport(true);

        FrameLayout pageHost = new FrameLayout(this);
        pageHost.setPadding(dp(16), dp(8), dp(16), dp(24));

        tabPages[TAB_DRIVE]    = buildDriveTab();
        tabPages[TAB_COCKPIT]  = buildCockpitTab(prefs);
        tabPages[TAB_APPS]     = buildAppsTab();
        tabPages[TAB_SETTINGS] = buildSettingsTab(prefs);

        for (int i = 0; i < 4; i++) {
            tabPages[i].setVisibility(i == TAB_DRIVE ? View.VISIBLE : View.GONE);
            pageHost.addView(tabPages[i], new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        scroll.addView(pageHost);
        shell.addView(scroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        shell.addView(buildBottomNavBar());

        setContentView(shell);
        selectTab(TAB_DRIVE);
        updateUi(CastService.isRunning, CastService.activeMode, CastService.lastStatus);
        showSafetyDisclaimerIfNeeded(false);
        showWhatsNewAfterUpdate();
        showCoachTourAfterStartup();
    }

    // =========================================================================
    // Persistent Compact Top Chrome & Bottom Navigation
    // =========================================================================

    private View buildTopHeader() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(16), dp(36), dp(16), dp(10));
        wrap.setBackgroundColor(BG_PAGE);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView kicker = makeText("ACURA PRECISION", 10f, PrecisionUi.ACCENT_CRIMSON, true);
        kicker.setLetterSpacing(0.14f);
        titleCol.addView(kicker);
        titleCol.addView(makeText("Hackura Launcher", 21f, PrecisionUi.TEXT_PRIMARY, true));
        row.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView verBadge = makeText("v" + versionName(), 11.5f, 0xFFFF8A9B, true);
        verBadge.setBackground(makeRounded(0xFF220C14, dp(10), 0x66E11D48, dp(1)));
        verBadge.setPadding(dp(10), dp(5), dp(10), dp(5));
        row.addView(verBadge);
        wrap.addView(row, marginBottom(10));

        // Tappable live status bar -> opens Connection Doctor on tap
        LinearLayout statusBar = new LinearLayout(this);
        statusBar.setOrientation(LinearLayout.HORIZONTAL);
        statusBar.setGravity(Gravity.CENTER_VERTICAL);
        statusBar.setBackground(PrecisionUi.rippleRounded(BG_CARD, dp(14), BORDER_SUBTLE, dp(1), 0x22FFFFFF));
        statusBar.setPadding(dp(12), dp(10), dp(12), dp(10));
        statusBar.setClickable(true);
        statusBar.setOnClickListener(v -> openConnectionDoctor());

        statusDot = makeText("\u25CF", 11f, 0xFF64748B, true);
        statusDot.setPadding(0, 0, dp(8), 0);
        statusView = makeText(CastService.lastStatus, 13f, 0xFFE2E8F0, true);
        statusView.setSingleLine(true);
        statusView.setEllipsize(TextUtils.TruncateAt.END);
        TextView diagHint = makeText("Diagnostics \u203A", 11.5f, PrecisionUi.ACCENT_CYAN, true);
        diagHint.setPadding(dp(8), 0, 0, 0);

        statusBar.addView(statusDot);
        statusBar.addView(statusView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statusBar.addView(diagHint);
        wrap.addView(statusBar);

        return wrap;
    }

    private View buildBottomNavBar() {
        LinearLayout barWrap = new LinearLayout(this);
        barWrap.setOrientation(LinearLayout.VERTICAL);
        barWrap.setBackgroundColor(0xFF080D17);

        View topHairline = new View(this);
        topHairline.setBackgroundColor(BORDER_SUBTLE);
        barWrap.addView(topHairline, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(8), dp(6), dp(8), dp(10));

        int[] iconIds   = {
            PrecisionIcons.ICON_DRIVE,
            PrecisionIcons.ICON_COCKPIT,
            PrecisionIcons.ICON_APPS,
            PrecisionIcons.ICON_SETTINGS
        };
        String[] labels = { "Drive", "Cockpit", "Apps", "Settings" };

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            tab.setMinimumHeight(dp(54));
            tab.setPadding(dp(6), dp(7), dp(6), dp(6));
            tab.setClickable(true);
            tab.setOnClickListener(v -> selectTab(idx));

            FrameLayout iconBox = new FrameLayout(this);
            PrecisionIcons.IconView ic = new PrecisionIcons.IconView(this, iconIds[i], 21, TEXT_MUTED);
            iconBox.addView(ic, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            if (i == TAB_DRIVE) {
                driveUpdateDot = makeText("\u25CF", 8f, PrecisionUi.ACCENT_AMBER, true);
                FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
                dotLp.setMargins(0, 0, dp(2), 0);
                driveUpdateDot.setVisibility(View.GONE);
                iconBox.addView(driveUpdateDot, dotLp);
            }
            tab.addView(iconBox, new LinearLayout.LayoutParams(dp(36), dp(24)));

            TextView lbl = makeText(labels[i], 11.5f, TEXT_MUTED, false);
            lbl.setSingleLine(true);
            lbl.setGravity(Gravity.CENTER);
            lbl.setPadding(0, dp(3), 0, 0);
            tab.addView(lbl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            navTabs[i] = tab;
            navIcons[i] = ic;
            navLabels[i] = lbl;
            bar.addView(tab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        barWrap.addView(bar);
        return barWrap;
    }

    private void selectTab(int tabIdx) {
        activeTab = Math.max(0, Math.min(3, tabIdx));
        for (int i = 0; i < 4; i++) {
            boolean sel = (i == activeTab);
            if (tabPages[i] != null) tabPages[i].setVisibility(sel ? View.VISIBLE : View.GONE);
            if (navTabs[i] != null) {
                navTabs[i].setBackground(sel
                    ? PrecisionUi.rounded(0x28E11D48, dp(12), 0x66E11D48, dp(1))
                    : null);
                navIcons[i].setTint(sel ? 0xFFFF8A9B : TEXT_MUTED);
                navIcons[i].setActive(sel);
                navLabels[i].setTextColor(sel ? PrecisionUi.TEXT_PRIMARY : TEXT_MUTED);
                navLabels[i].setTypeface(Typeface.create("sans-serif-medium", sel ? Typeface.BOLD : Typeface.NORMAL));
            }
        }
        if (welcomePreview != null) {
            welcomePreview.setViewportActive(resumed && activeTab == TAB_COCKPIT);
        }
        if (mainScrollView != null) mainScrollView.scrollTo(0, 0);
    }

    // =========================================================================
    // TAB 1: DRIVE (Clean Hero Connection + Contextual Update Banner + Quick Send)
    // =========================================================================

    private LinearLayout buildDriveTab() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        // 1) Hero Vehicle Connection Card
        LinearLayout heroCard = makeCard();
        heroCard.addView(makeSectionLabel("VEHICLE CONNECTION"), marginBottom(12));

        standbyBtn = makePrimaryBtn("Connect Hands-Free Standby", 0xFF15803D, 0x7786EFAC, v -> onStartStandby());
        heroCard.addView(standbyBtn, marginBottom(10));

        stopBtn = makePrimaryBtn("Disconnect from Vehicle", 0xFFB91C1C, 0x77FCA5A5, v -> {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            startService(new Intent(MainActivity.this, CastService.class).setAction(CastService.ACTION_STOP));
            updateUi(false, CastService.MODE_NONE, "Stopping\u2026");
        });
        stopBtn.setVisibility(View.GONE);
        heroCard.addView(stopBtn, marginBottom(10));

        browserBtn = makeRowBtn("Open Car Browser on Vehicle", PrecisionUi.BG_SURFACE, 0x5538BDF8, v -> onStartBrowser());
        heroCard.addView(browserBtn, marginBottom(12));

        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        btQuickBtn = makeRowBtn("Link Car BT", BG_INPUT, BORDER_SUBTLE, v -> linkCarBluetooth());
        btQuickBtn.setSingleLine(true);
        btQuickBtn.setEllipsize(TextUtils.TruncateAt.END);
        doctorBtnRef = makeRowBtn("Connection Doctor", 0xFF0E1E32, 0x6638BDF8, v -> openConnectionDoctor());
        doctorBtnRef.setSingleLine(true);
        quickRow.addView(btQuickBtn, rowBtnParams(0, 4));
        quickRow.addView(doctorBtnRef, rowBtnParams(4, 0));
        heroCard.addView(quickRow);
        page.addView(heroCard, marginBottom(14));

        LinearLayout beta=makeCard();
        beta.addView(makeSectionLabel("COMMUNITY DIAGNOSTICS"),marginBottom(6));
        communityStatus=makeText("",13f,PrecisionUi.TEXT_SECONDARY,false);
        beta.addView(communityStatus,marginBottom(10));
        communityButton=makeRowBtn("Share diagnostics",BG_INPUT,BORDER_SUBTLE,v->manageCommunity());
        beta.addView(communityButton);
        page.addView(beta,marginBottom(14));
        refreshCommunity();

        // 2) Contextual Smart Update Banner (compact calm row when current; prioritized CTA when updates exist)
        updateCardRef = buildSmartUpdateCard();
        page.addView(updateCardRef, marginBottom(14));

        // 3) Quick Send to Car (restrained hierarchy: 1 primary + 2 secondary outline actions)
        LinearLayout remoteCard = makeCard();
        remoteCard.addView(makeSectionLabel("SEND TO CAR"), marginBottom(10));

        searchInput = PrecisionUi.styledInput(this, "",
            "Search YouTube, enter a URL, or type text\u2026",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);
        remoteCard.addView(searchInput, marginBottom(10));

        Button openSearchBtn = makePrimaryBtn("Open / Search on Car", PrecisionUi.ACCENT_BLUE, 0x6693C5FD,
            v -> sendUrlToCar(searchInput.getText().toString()));
        remoteCard.addView(openSearchBtn, marginBottom(8));

        LinearLayout secRow = new LinearLayout(this);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        secRow.addView(makeRowBtn("Voice Input", BG_INPUT, BORDER_SUBTLE, v -> startPhoneVoice(REQ_VOICE_SEARCH)), rowBtnParams(0, 4));
        secRow.addView(makeRowBtn("Type in Page", BG_INPUT, BORDER_SUBTLE, v -> typeTextInCarPage(searchInput.getText().toString())), rowBtnParams(4, 0));
        remoteCard.addView(secRow);
        page.addView(remoteCard);

        return page;
    }

    private LinearLayout buildSmartUpdateCard() {
        LinearLayout card = makeCard();

        // Compact single-row calm state (when everything is up to date)
        updateCompactRow = new LinearLayout(this);
        updateCompactRow.setOrientation(LinearLayout.HORIZONTAL);
        updateCompactRow.setGravity(Gravity.CENTER_VERTICAL);
        updateCompactText = makeText("", 13f, 0xFFCBD5E1, false);
        updateCompactRow.addView(updateCompactText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        updateCompactCheckBtn = PrecisionUi.pillButton(this, "Check", PrecisionUi.BG_SURFACE, BORDER_SUBTLE,
            PrecisionUi.TEXT_PRIMARY, 12f, 10, 14, 8, v -> AppUpdater.check(this, true));
        updateCompactRow.addView(updateCompactCheckBtn);
        card.addView(updateCompactRow);

        // Expanded prioritized update view (shown ONLY when phone or vehicle update is available, or OTA is busy)
        LinearLayout expanded = new LinearLayout(this);
        expanded.setOrientation(LinearLayout.VERTICAL);
        expanded.setTag("expanded_update");

        LinearLayout topLine = new LinearLayout(this);
        topLine.setOrientation(LinearLayout.HORIZONTAL);
        topLine.setGravity(Gravity.CENTER_VERTICAL);
        updateBadgeView = makeText("", 10.5f, Color.WHITE, true);
        updateBadgeView.setPadding(dp(8), dp(3), dp(8), dp(3));
        topLine.addView(updateBadgeView);
        topLine.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView whatsNewLink = makeText("What\u2019s New \u203A", 12f, PrecisionUi.ACCENT_CYAN, true);
        whatsNewLink.setPadding(dp(8), dp(4), dp(2), dp(4));
        whatsNewLink.setOnClickListener(v -> showWhatsNewDiscovery("What\u2019s New"));
        topLine.addView(whatsNewLink);
        expanded.addView(topLine, marginBottom(8));

        updateHeadlineView = makeText("", 15.5f, PrecisionUi.TEXT_PRIMARY, true);
        expanded.addView(updateHeadlineView, marginBottom(4));

        updateDetailView = makeText("", 12.5f, TEXT_MUTED, false);
        expanded.addView(updateDetailView, marginBottom(10));

        updatePrimaryBtn = makePrimaryBtn("", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, null);
        expanded.addView(updatePrimaryBtn, marginBottom(8));

        updateSecondaryBtn = makeRowBtn("", BG_INPUT, BORDER_SUBTLE, null);
        updateSecondaryBtn.setVisibility(View.GONE);
        expanded.addView(updateSecondaryBtn, marginBottom(8));

        updateNoteView = makeText("", 12f, TEXT_MUTED, false);
        expanded.addView(updateNoteView);

        otaStatusLabel = makeText("", 12f, 0xFF93C5FD, true);
        otaStatusLabel.setPadding(0, dp(8), 0, 0);
        otaStatusLabel.setVisibility(View.GONE);
        expanded.addView(otaStatusLabel);

        card.addView(expanded);
        return card;
    }

    // =========================================================================
    // TAB 2: COCKPIT (Progressive Welcome Car Studio + Theme + Wallpaper + Driver)
    // =========================================================================

    private LinearLayout buildCockpitTab(SharedPreferences prefs) {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        // 1) Progressive Welcome Car Studio (Model -> ONLY that model's OEM Paint Swatches -> Animation)
        LinearLayout welcomeCard = makeCard();
        welcomeCard.addView(makeSectionLabel("WELCOME CAR STUDIO"), marginBottom(10));

        welcomePreview = new WelcomeCarPreviewView(this);
        welcomeCard.addView(welcomePreview, marginBottom(14));

        welcomeCard.addView(makeText("1. Choose your vehicle", 13f, PrecisionUi.TEXT_PRIMARY, true), marginBottom(8));
        LinearLayout modelRow = new LinearLayout(this);
        modelRow.setOrientation(LinearLayout.HORIZONTAL);
        final String[] modelIds = { PhoneUiPolicy.MODEL_NEUTRAL, PhoneUiPolicy.MODEL_RDX, PhoneUiPolicy.MODEL_TLX };
        final String[] modelLbls = { "Neutral", "Acura RDX", "TLX Type S" };
        for (int i = 0; i < 3; i++) {
            final String mId = modelIds[i];
            Button b = PrecisionUi.pillButton(this, modelLbls[i], BG_INPUT, BORDER_SUBTLE, TEXT_MUTED,
                12.5f, 11, 8, 10, v -> onSelectWelcomeModel(mId));
            b.setSingleLine(true);
            modelBtns[i] = b;
            modelRow.addView(b, rowBtnParams(i == 0 ? 0 : 4, i == 2 ? 0 : 4));
        }
        welcomeCard.addView(modelRow, marginBottom(14));

        // Step 2: Shown ONLY when Acura RDX or TLX Type S is chosen (never mixes RDX & TLX colors)
        colorStepSection = new LinearLayout(this);
        colorStepSection.setOrientation(LinearLayout.VERTICAL);

        LinearLayout colorHdr = new LinearLayout(this);
        colorHdr.setOrientation(LinearLayout.HORIZONTAL);
        colorHdr.setGravity(Gravity.CENTER_VERTICAL);
        colorHdr.addView(makeText("2. OEM paint color", 13f, PrecisionUi.TEXT_PRIMARY, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        colorSelectedLabel = makeText("", 12f, PrecisionUi.ACCENT_CYAN, true);
        colorHdr.addView(colorSelectedLabel);
        colorStepSection.addView(colorHdr, marginBottom(10));

        colorSwatchRow = new LinearLayout(this);
        colorSwatchRow.setOrientation(LinearLayout.VERTICAL);
        colorStepSection.addView(colorSwatchRow, marginBottom(10));

        // Extended OEM Paint Collection (6 additional factory paints, on-demand ~2.5 MB each)
        extColorHdr = new LinearLayout(this);
        extColorHdr.setOrientation(LinearLayout.HORIZONTAL);
        extColorHdr.setGravity(Gravity.CENTER_VERTICAL);
        extColorHdr.setMinimumHeight(dp(44));
        extColorHdr.setPadding(dp(12), dp(8), dp(12), dp(8));
        extColorHdr.setBackground(PrecisionUi.rippleRounded(BG_INPUT, dp(11), BORDER_SUBTLE, dp(1), 0x22FFFFFF));
        extColorHdr.setClickable(true);
        extColorHdr.addView(makeText("More OEM Colors (6 On-Demand)", 12.5f, PrecisionUi.TEXT_PRIMARY, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        extColorChev = new PrecisionIcons.IconView(this, PrecisionIcons.ICON_CHEVRON_DOWN, 16, TEXT_MUTED);
        extColorHdr.addView(extColorChev);
        extColorHdr.setOnClickListener(v -> {
            extColorsExpanded = !extColorsExpanded;
            paintWelcomeStudio();
        });
        colorStepSection.addView(extColorHdr, marginBottom(8));

        extColorSwatchRow = new LinearLayout(this);
        extColorSwatchRow.setOrientation(LinearLayout.VERTICAL);
        extColorSwatchRow.setVisibility(View.GONE);
        colorStepSection.addView(extColorSwatchRow, marginBottom(8));

        colorDownloadStatus = makeText("", 12f, PrecisionUi.ACCENT_CYAN, true);
        colorDownloadStatus.setVisibility(View.GONE);
        colorStepSection.addView(colorDownloadStatus, marginBottom(10));

        welcomeCard.addView(colorStepSection);

        // Step 3: Welcome Animation Style
        welcomeCard.addView(makeText("Welcome animation style", 13f, PrecisionUi.TEXT_PRIMARY, true), marginBottom(8));
        LinearLayout animRow = new LinearLayout(this);
        animRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] wLabels = { "Off", "Precision \u00B7 3s", "Sport \u00B7 5s" };
        for (int i = 0; i < welcomeAnimBtns.length; i++) {
            final int idx = i;
            Button b = PrecisionUi.pillButton(this, wLabels[i], BG_INPUT, BORDER_SUBTLE, TEXT_MUTED,
                12f, 11, 6, 10, v -> {
                    catalogState.welcomeAnim = idx;
                    paintWelcomeStudio();
                    saveAndSyncCatalog();
                });
            b.setSingleLine(true);
            welcomeAnimBtns[i] = b;
            animRow.addView(b, rowBtnParams(i == 0 ? 0 : 4, i == 2 ? 0 : 4));
        }
        welcomeCard.addView(animRow, marginBottom(8));
        welcomeCard.addView(makeText("Cached locally on your Acura for instant startup even before the phone connects.", 11.5f, TEXT_MUTED, false));
        paintWelcomeStudio();
        page.addView(welcomeCard, marginBottom(14));

        // 2) Theme & Custom Wallpaper Card
        LinearLayout themeCard = makeCard();
        themeCardRef = themeCard;
        themeCard.addView(makeSectionLabel("COCKPIT THEME & WALLPAPER"), marginBottom(10));
        themeRow = new LinearLayout(this);
        themeRow.setOrientation(LinearLayout.VERTICAL);
        themeCard.addView(themeRow, marginBottom(10));
        rebuildThemeChips();

        photoLabel = makeText(CastService.photoStatus, 12f, TEXT_MUTED, false);
        wallpaper = new WallpaperPicker(this, photoLabel);
        themeCard.addView(makeRowBtn("Choose Custom Wallpaper", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, v -> wallpaper.choose()), marginBottom(6));
        themeCard.addView(photoLabel);
        page.addView(themeCard, marginBottom(14));

        // 3) Driver Profile & Startup Behavior Card
        LinearLayout driverCard = makeCard();
        driverCard.addView(makeSectionLabel("DRIVER & LAUNCHER STARTUP"), marginBottom(10));

        driverCard.addView(makeText("Driver greeting name", 12.5f, TEXT_MUTED, true), marginBottom(6));
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        driverNameInput = PrecisionUi.styledInput(this, catalogState.driverNames[0], "Optional (leave blank to hide)",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, false);
        driverNameInput.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(18) });
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nLp.rightMargin = dp(8);
        nameRow.addView(driverNameInput, nLp);
        nameRow.addView(PrecisionUi.pillButton(this, "Save", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, Color.WHITE,
            13f, 11, 16, 11, v -> {
                catalogState.driverNames[0] = driverNameInput.getText().toString().trim();
                catalogState.driverNames[1] = catalogState.driverNames[2] = "";
                saveAndSyncCatalog();
                Toast.makeText(this, "Driver name synced", Toast.LENGTH_SHORT).show();
            }));
        driverCard.addView(nameRow, marginBottom(12));

        startLauncherCheck = new PrecisionUi.ToggleRow(this,
            "Start in Precision Launcher",
            "Open cockpit launcher before Android Auto",
            catalogState.startInLauncher,
            checked -> {
                catalogState.startInLauncher = checked;
                saveAndSyncCatalog();
            });
        driverCard.addView(startLauncherCheck, marginBottom(10));

        // Collapsible Launcher Entrance Animation row (progressive disclosure)
        LinearLayout entHdr = new LinearLayout(this);
        entHdr.setOrientation(LinearLayout.HORIZONTAL);
        entHdr.setGravity(Gravity.CENTER_VERTICAL);
        entHdr.setMinimumHeight(dp(48));
        entHdr.setPadding(dp(12), dp(10), dp(12), dp(10));
        entHdr.setBackground(PrecisionUi.rippleRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1), 0x22FFFFFF));
        entHdr.setClickable(true);
        entHdr.addView(makeText("Launcher entrance motion", 13.5f, PrecisionUi.TEXT_PRIMARY, false),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        int curEnt = Math.max(0, Math.min(AppCatalog.ENTRANCE_LABELS.length - 1, catalogState.entranceAnim));
        entranceSummaryBadge = makeText(AppCatalog.ENTRANCE_LABELS[curEnt], 12f, PrecisionUi.ACCENT_CYAN, true);
        entranceSummaryBadge.setPadding(0, 0, dp(6), 0);
        entranceChev = new PrecisionIcons.IconView(this, PrecisionIcons.ICON_CHEVRON_DOWN, 16, TEXT_MUTED);
        entHdr.addView(entranceSummaryBadge);
        entHdr.addView(entranceChev);
        entHdr.setOnClickListener(v -> {
            entranceExpanded = !entranceExpanded;
            entranceExpandContent.setVisibility(entranceExpanded ? View.VISIBLE : View.GONE);
            paintEntranceButtons();
        });
        driverCard.addView(entHdr);

        entranceExpandContent = new LinearLayout(this);
        entranceExpandContent.setOrientation(LinearLayout.VERTICAL);
        entranceExpandContent.setPadding(0, dp(10), 0, 0);
        entranceExpandContent.setVisibility(View.GONE);
        LinearLayout eRow1 = new LinearLayout(this);
        eRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout eRow2 = new LinearLayout(this);
        eRow2.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < AppCatalog.ENTRANCE_LABELS.length; i++) {
            final int idx = i;
            Button b = PrecisionUi.pillButton(this, AppCatalog.ENTRANCE_LABELS[i], BG_INPUT, BORDER_SUBTLE, TEXT_MUTED,
                12f, 10, 6, 9, v -> {
                    catalogState.entranceAnim = idx;
                    paintEntranceButtons();
                    saveAndSyncCatalog();
                });
            b.setSingleLine(true);
            entranceAnimBtns[i] = b;
            int col = i % 3;
            (i < 3 ? eRow1 : eRow2).addView(b, rowBtnParams(col == 0 ? 0 : 4, col == 2 ? 0 : 4));
        }
        entranceExpandContent.addView(eRow1, marginBottom(6));
        entranceExpandContent.addView(eRow2);
        driverCard.addView(entranceExpandContent);
        paintEntranceButtons();

        page.addView(driverCard);
        return page;
    }

    private void onSelectWelcomeModel(String newModel) {
        String curColor = PhoneUiPolicy.colorCodeForCarId(catalogState.welcomeCar);
        String targetId = PhoneUiPolicy.carIdFor(newModel, curColor);
        if (!WelcomeCars.isAvailableLocally(this, targetId)) {
            // Keep instant offline UX when switching models if extended color isn't downloaded for the other model yet
            targetId = PhoneUiPolicy.carIdFor(newModel, "black");
        }
        catalogState.welcomeCar = targetId;
        paintWelcomeStudio();
        saveAndSyncCatalog();
    }

    private void onTapPaintSwatch(final PhoneUiPolicy.PaintOption po) {
        if (colorDownloadBusy) return;
        if (!po.onDemand || WelcomeCars.isAvailableLocally(this, po.packId)) {
            catalogState.welcomeCar = po.packId;
            if (colorDownloadStatus != null) colorDownloadStatus.setVisibility(View.GONE);
            paintWelcomeStudio();
            saveAndSyncCatalog();
            return;
        }
        colorDownloadBusy = true;
        if (colorDownloadStatus != null) {
            colorDownloadStatus.setTextColor(PrecisionUi.ACCENT_CYAN);
            colorDownloadStatus.setText("Downloading " + po.fullName + " 3D pack (1/2)\u2026");
            colorDownloadStatus.setVisibility(View.VISIBLE);
        }
        WelcomeCars.downloadPackAsync(this, po.packId, po.fullName, new WelcomeCars.DownloadCallback() {
            @Override public void onProgress(int step, int totalSteps, String message) {
                runOnUiThread(() -> {
                    if (isDestroyed() || colorDownloadStatus == null) return;
                    colorDownloadStatus.setText(message);
                    colorDownloadStatus.setVisibility(View.VISIBLE);
                });
            }
            @Override public void onComplete(boolean ok, String errorMessage) {
                runOnUiThread(() -> {
                    colorDownloadBusy = false;
                    if (isDestroyed()) return;
                    if (ok) {
                        catalogState.welcomeCar = po.packId;
                        if (colorDownloadStatus != null) {
                            colorDownloadStatus.setTextColor(0xFF4ADE80);
                            colorDownloadStatus.setText(po.fullName + " 3D ready & synced");
                            colorDownloadStatus.setVisibility(View.VISIBLE);
                        }
                        paintWelcomeStudio();
                        saveAndSyncCatalog();
                    } else {
                        if (colorDownloadStatus != null) {
                            colorDownloadStatus.setTextColor(0xFFFCA5A5);
                            colorDownloadStatus.setText(errorMessage != null ? errorMessage : "Download failed");
                            colorDownloadStatus.setVisibility(View.VISIBLE);
                        }
                    }
                });
            }
        });
    }

    private void populateSwatchGrid(LinearLayout container, java.util.List<PhoneUiPolicy.PaintOption> paints, String activeColor) {
        container.removeAllViews();
        LinearLayout curRow = null;
        for (int i = 0; i < paints.size(); i++) {
            if (i % 3 == 0) {
                curRow = new LinearLayout(this);
                curRow.setOrientation(LinearLayout.HORIZONTAL);
                curRow.setGravity(Gravity.CENTER);
                container.addView(curRow, (i + 3 < paints.size()) ? marginBottom(6) : new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            final PhoneUiPolicy.PaintOption po = paints.get(i);
            boolean sel = po.code.equals(activeColor);
            boolean local = !po.onDemand || WelcomeCars.isAvailableLocally(this, po.packId);
            boolean lightPaint = "white".equals(po.code) || "diamond".equals(po.code) || "silver".equals(po.code);

            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(dp(4), dp(7), dp(4), dp(7));
            cell.setBackground(sel
                ? PrecisionUi.rounded(0x2238BDF8, dp(12), 0xAA38BDF8, dp(1))
                : PrecisionUi.rippleRounded(Color.TRANSPARENT, dp(12), 0, 0, 0x22FFFFFF));
            cell.setClickable(true);
            cell.setOnClickListener(v -> onTapPaintSwatch(po));

            FrameLayout swatchBox = new FrameLayout(this);
            View circle = new View(this);
            int ring = sel ? Color.WHITE : 0x55FFFFFF;
            circle.setBackground(makeRounded(po.fillColor, dp(19), ring, dp(sel ? 2 : 1)));
            swatchBox.addView(circle, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
            if (sel) {
                PrecisionIcons.IconView chk = new PrecisionIcons.IconView(this,
                    PrecisionIcons.ICON_CHECK, 16, lightPaint ? 0xFF06090F : Color.WHITE);
                swatchBox.addView(chk, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            } else if (!local) {
                PrecisionIcons.IconView dl = new PrecisionIcons.IconView(this,
                    PrecisionIcons.ICON_DOWNLOAD, 14, lightPaint ? 0xCC06090F : 0xDDFFFFFF);
                swatchBox.addView(dl, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            }
            cell.addView(swatchBox, new LinearLayout.LayoutParams(dp(44), dp(40)));

            TextView lbl = makeText(po.label, 10.5f, sel ? PrecisionUi.TEXT_PRIMARY : TEXT_MUTED, sel);
            lbl.setMaxLines(2);
            lbl.setMinLines(2);
            lbl.setLineSpacing(0f, 1.08f);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            lbl.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            lbl.setPadding(0, dp(4), 0, 0);
            cell.addView(lbl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(i % 3 == 0 ? 0 : dp(3), 0, i % 3 == 2 ? 0 : dp(3), 0);
            curRow.addView(cell, clp);
        }
    }

    private void paintWelcomeStudio() {
        if (welcomePreview == null) return;
        String activeModel = PhoneUiPolicy.modelForCarId(catalogState.welcomeCar);
        String activeColor = PhoneUiPolicy.colorCodeForCarId(catalogState.welcomeCar);
        welcomePreview.bind(catalogState.welcomeCar, catalogState.welcomeAnim);

        String[] modelIds = { PhoneUiPolicy.MODEL_NEUTRAL, PhoneUiPolicy.MODEL_RDX, PhoneUiPolicy.MODEL_TLX };
        for (int i = 0; i < 3; i++) {
            boolean active = modelIds[i].equals(activeModel);
            modelBtns[i].setTextColor(active ? Color.WHITE : TEXT_MUTED);
            modelBtns[i].setBackground(PrecisionUi.rippleRounded(
                active ? PrecisionUi.ACCENT_BLUE : BG_INPUT, dp(11),
                active ? 0x8893C5FD : BORDER_SUBTLE, dp(active ? 2 : 1), 0x26FFFFFF));
        }

        java.util.List<PhoneUiPolicy.PaintOption> corePaints = PhoneUiPolicy.coreColorsForModel(activeModel);
        java.util.List<PhoneUiPolicy.PaintOption> extPaints = PhoneUiPolicy.extendedColorsForModel(activeModel);
        if (corePaints.isEmpty()) {
            colorStepSection.setVisibility(View.GONE);
        } else {
            colorStepSection.setVisibility(View.VISIBLE);
            PhoneUiPolicy.PaintOption chosen = PhoneUiPolicy.findPaint(catalogState.welcomeCar);
            colorSelectedLabel.setText(chosen != null ? (chosen.fullName + " \u00B7 " + chosen.oemCode) : "");
            if (chosen != null && chosen.onDemand) extColorsExpanded = true;

            populateSwatchGrid(colorSwatchRow, corePaints, activeColor);
            if (extColorSwatchRow != null && extColorChev != null) {
                extColorChev.setIcon(extColorsExpanded ? PrecisionIcons.ICON_CHEVRON_UP : PrecisionIcons.ICON_CHEVRON_DOWN);
                extColorSwatchRow.setVisibility(extColorsExpanded ? View.VISIBLE : View.GONE);
                if (extColorsExpanded) {
                    populateSwatchGrid(extColorSwatchRow, extPaints, activeColor);
                }
            }
        }

        for (int i = 0; i < welcomeAnimBtns.length; i++) {
            boolean active = (i == catalogState.welcomeAnim);
            welcomeAnimBtns[i].setTextColor(active ? Color.WHITE : TEXT_MUTED);
            welcomeAnimBtns[i].setBackground(PrecisionUi.rippleRounded(
                active ? PrecisionUi.ACCENT_BLUE : BG_INPUT, dp(11),
                active ? 0x8893C5FD : BORDER_SUBTLE, dp(active ? 2 : 1), 0x26FFFFFF));
        }
    }

    private void paintEntranceButtons() {
        int cur = Math.max(0, Math.min(AppCatalog.ENTRANCE_LABELS.length - 1, catalogState.entranceAnim));
        if (entranceSummaryBadge != null) {
            entranceSummaryBadge.setText(AppCatalog.ENTRANCE_LABELS[cur]);
        }
        if (entranceChev != null) {
            entranceChev.setIcon(entranceExpanded ? PrecisionIcons.ICON_CHEVRON_UP : PrecisionIcons.ICON_CHEVRON_DOWN);
        }
        for (int i = 0; i < entranceAnimBtns.length; i++) {
            if (entranceAnimBtns[i] == null) continue;
            boolean active = (i == cur);
            entranceAnimBtns[i].setTextColor(active ? Color.WHITE : TEXT_MUTED);
            entranceAnimBtns[i].setBackground(PrecisionUi.rippleRounded(
                active ? PrecisionUi.ACCENT_BLUE : BG_INPUT, dp(10),
                active ? 0x8893C5FD : BORDER_SUBTLE, dp(active ? 2 : 1), 0x26FFFFFF));
        }
    }

    // =========================================================================
    // TAB 3: APPS (Full-Height Car Apps & Accounts Manager, Zero Tab Clipping)
    // =========================================================================

    private LinearLayout buildAppsTab() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout appsCard = makeCard();
        LinearLayout appsHdr = new LinearLayout(this);
        appsHdr.setOrientation(LinearLayout.HORIZONTAL);
        appsHdr.setGravity(Gravity.CENTER_VERTICAL);
        appsHdr.addView(makeSectionLabel("CAR LAUNCHER APPS"),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button addAppBtn = PrecisionUi.pillButton(this, "+ Custom App", 0xFF0E293B, 0x6638BDF8,
            PrecisionUi.TEXT_PRIMARY, 12.5f, 10, 12, 8, v -> showAddCustomAppDialog());
        appsHdr.addView(addAppBtn);
        appsCard.addView(appsHdr, marginBottom(10));

        phoneLoginBtn = makeRowBtn("App Accounts \u00B7 Sign in on Phone", PrecisionUi.BG_SURFACE, 0x5538BDF8, v -> showPhoneLoginPicker());
        appsCard.addView(phoneLoginBtn, marginBottom(12));
        refreshPhoneLoginBtn();

        // 4 equal-width pills — zero horizontal overflow or clipping on any screen width!
        catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        appsCard.addView(catRow, marginBottom(12));

        appsListContainer = new LinearLayout(this);
        appsListContainer.setOrientation(LinearLayout.VERTICAL);
        appsCard.addView(appsListContainer);
        rebuildCategoryTabs();
        rebuildAppsList();

        page.addView(appsCard);
        return page;
    }

    // =========================================================================
    // TAB 4: SETTINGS (Grouped Preferences, Network, Updates & Push, Advanced)
    // =========================================================================

    private LinearLayout buildSettingsTab(final SharedPreferences prefs) {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        // 1) Connection & Playback
        LinearLayout connCard = makeCard();
        connCard.addView(makeSectionLabel("CONNECTION & PLAYBACK"), marginBottom(10));

        autoConnectCheck = new PrecisionUi.ToggleRow(this,
            "Auto-connect on Car Bluetooth",
            "Start Standby automatically when Acura connects",
            prefs.getBoolean("auto_connect", true),
            checked -> savePrefs());
        connCard.addView(autoConnectCheck, marginBottom(8));

        bgAudioCheck = new PrecisionUi.ToggleRow(this,
            "Keep audio playing in background",
            "Continue sound when switching away from a car app",
            prefs.getBoolean("bg_audio", true),
            checked -> savePrefs());
        connCard.addView(bgAudioCheck, marginBottom(10));

        LinearLayout btRow = new LinearLayout(this);
        btRow.setOrientation(LinearLayout.HORIZONTAL);
        btRow.setGravity(Gravity.CENTER_VERTICAL);
        btRow.setBackground(makeRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1)));
        btRow.setPadding(dp(12), dp(8), dp(8), dp(8));
        carBtStatusView = makeText("", 12.5f, TEXT_MUTED, false);
        Button linkBtBtn = PrecisionUi.pillButton(this, "Link Car BT", PrecisionUi.BG_SURFACE, 0x5538BDF8,
            PrecisionUi.TEXT_PRIMARY, 12.5f, 10, 12, 8, v -> linkCarBluetooth());
        btRow.addView(carBtStatusView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btRow.addView(linkBtBtn);
        connCard.addView(btRow, marginBottom(10));

        // Expandable Audio Sync Tuning (progressive disclosure — collapsed by default)
        LinearLayout syncHdr = new LinearLayout(this);
        syncHdr.setOrientation(LinearLayout.HORIZONTAL);
        syncHdr.setGravity(Gravity.CENTER_VERTICAL);
        syncHdr.setMinimumHeight(dp(48));
        syncHdr.setPadding(dp(12), dp(10), dp(12), dp(10));
        syncHdr.setBackground(PrecisionUi.rippleRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1), 0x22FFFFFF));
        syncHdr.setClickable(true);
        syncHdr.addView(makeText("Audio sync tuning", 13.5f, PrecisionUi.TEXT_PRIMARY, false),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        int curDelay = prefs.getInt("av_delay", FrameDelay.DEFAULT_MS);
        audioSyncBadge = makeText(curDelay == 0 ? "OFF" : (curDelay + " ms"), 12f, PrecisionUi.ACCENT_CYAN, true);
        audioSyncBadge.setPadding(0, 0, dp(6), 0);
        audioSyncChev = new PrecisionIcons.IconView(this, PrecisionIcons.ICON_CHEVRON_DOWN, 16, TEXT_MUTED);
        syncHdr.addView(audioSyncBadge);
        syncHdr.addView(audioSyncChev);
        syncHdr.setOnClickListener(v -> {
            audioSyncExpanded = !audioSyncExpanded;
            audioSyncExpand.setVisibility(audioSyncExpanded ? View.VISIBLE : View.GONE);
            int d = prefs.getInt("av_delay", FrameDelay.DEFAULT_MS);
            audioSyncBadge.setText(d == 0 ? "OFF" : (d + " ms"));
            audioSyncChev.setIcon(audioSyncExpanded ? PrecisionIcons.ICON_CHEVRON_UP : PrecisionIcons.ICON_CHEVRON_DOWN);
        });
        connCard.addView(syncHdr, marginBottom(10));

        audioSyncExpand = new LinearLayout(this);
        audioSyncExpand.setOrientation(LinearLayout.VERTICAL);
        audioSyncExpand.setVisibility(View.GONE);
        audioSyncExpand.addView(makeSyncRow(prefs));
        connCard.addView(audioSyncExpand, marginBottom(10));

        connCard.addView(makeRowBtn("Open Connection Doctor", 0xFF0E1E32, 0x6638BDF8, v -> openConnectionDoctor()));
        page.addView(connCard, marginBottom(14));

        // 1b) Vehicle Diagnostics (Continuous Recording Wi-Fi Retrieval — No Laptop Needed)
        LinearLayout diagCard = makeCard();
        diagCard.addView(makeSectionLabel("VEHICLE DIAGNOSTICS (WI-FI)"), marginBottom(6));
        diagStatusLabel = makeText(VehicleDiagClient.formatSummaryLine(), 12.5f, PrecisionUi.TEXT_SECONDARY, false);
        diagCard.addView(diagStatusLabel, marginBottom(10));

        LinearLayout diagRow1 = new LinearLayout(this);
        diagRow1.setOrientation(LinearLayout.HORIZONTAL);
        diagRow1.addView(makeRowBtn("Refresh Status", BG_INPUT, BORDER_SUBTLE, v -> sendVehicleDiagCommand("{\"op\":\"status\"}")), rowBtnParams(0, 4));
        diagRow1.addView(makePrimaryBtn("Download ZIP", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, v -> openVehicleDiagDownloadPicker()), rowBtnParams(4, 0));
        diagCard.addView(diagRow1, marginBottom(8));

        LinearLayout diagRow2 = new LinearLayout(this);
        diagRow2.setOrientation(LinearLayout.HORIZONTAL);
        diagShareBtn = makeRowBtn("Share Last ZIP", 0xFF0E1E32, 0x6638BDF8, v -> shareLastVehicleDiagZip());
        diagRow2.addView(diagShareBtn, rowBtnParams(0, 4));
        diagRow2.addView(makeRowBtn("Clear Car Logs", 0xFF2B1218, 0x66EF4444, v -> confirmClearVehicleDiagLogs()), rowBtnParams(4, 0));
        diagCard.addView(diagRow2);
        page.addView(diagCard, marginBottom(14));

        // 2) Vehicle Receiver Network (Expandable summary)
        LinearLayout netCard = makeCard();
        LinearLayout netHdr = new LinearLayout(this);
        netHdr.setOrientation(LinearLayout.HORIZONTAL);
        netHdr.setGravity(Gravity.CENTER_VERTICAL);
        netHdr.setClickable(true);
        LinearLayout netTitleCol = new LinearLayout(this);
        netTitleCol.setOrientation(LinearLayout.VERTICAL);
        netTitleCol.addView(makeSectionLabel("VEHICLE RECEIVER NETWORK"));
        networkSummaryView = makeText(receiverHost() + ":" + parsedPort() + "  \u00B7  Tap to edit", 13f, PrecisionUi.TEXT_PRIMARY, true);
        networkSummaryView.setPadding(0, dp(4), 0, 0);
        netTitleCol.addView(networkSummaryView);
        netHdr.addView(netTitleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        networkChev = new PrecisionIcons.IconView(this, PrecisionIcons.ICON_CHEVRON_DOWN, 18, TEXT_MUTED);
        netHdr.addView(networkChev);
        netHdr.setOnClickListener(v -> {
            networkExpanded = !networkExpanded;
            networkExpand.setVisibility(networkExpanded ? View.VISIBLE : View.GONE);
            networkChev.setIcon(networkExpanded ? PrecisionIcons.ICON_CHEVRON_UP : PrecisionIcons.ICON_CHEVRON_DOWN);
        });
        netCard.addView(netHdr);

        networkExpand = new LinearLayout(this);
        networkExpand.setOrientation(LinearLayout.VERTICAL);
        networkExpand.setPadding(0, dp(12), 0, 0);
        networkExpand.setVisibility(View.GONE);

        java.util.Set<String> localIps = phoneWifiAddresses();
        networkExpand.addView(makeText(localIps.isEmpty() ? "No phone Wi-Fi IPv4 detected"
            : "Phone Wi-Fi \u00B7 " + TextUtils.join(", ", localIps), 12f, PrecisionUi.ACCENT_CYAN, true), marginBottom(10));
        networkExpand.addView(makeText("Receiver IPv4 (from Cockpit Menu)", 12f, TEXT_MUTED, true), marginBottom(4));
        netHostInput = makeCompactInput(receiverHost(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        networkExpand.addView(netHostInput, marginBottom(10));
        networkExpand.addView(makeText("TCP port", 12f, TEXT_MUTED, true), marginBottom(4));
        netPortInput = makeCompactInput(String.valueOf(parsedPort()), InputType.TYPE_CLASS_NUMBER);
        networkExpand.addView(netPortInput, marginBottom(12));

        netFindBtn = makeRowBtn("Find Vehicle on Wi-Fi", PrecisionUi.BG_SURFACE, 0x5538BDF8, v -> runInlineReceiverDiscovery());
        networkExpand.addView(netFindBtn, marginBottom(8));

        LinearLayout netBtns = new LinearLayout(this);
        netBtns.setOrientation(LinearLayout.HORIZONTAL);
        netBtns.addView(makeRowBtn("Defaults", BG_INPUT, BORDER_SUBTLE, v -> {
            netHostInput.setText("192.168.49.1");
            netPortInput.setText("5299");
        }), rowBtnParams(0, 4));
        netBtns.addView(makePrimaryBtn("Save Network", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, v -> saveNetworkSettings()), rowBtnParams(4, 0));
        networkExpand.addView(netBtns);
        netCard.addView(networkExpand);
        page.addView(netCard, marginBottom(14));

        // 3) Updates, Release Alerts & Discovery
        LinearLayout updCard = makeCard();
        updCard.addView(makeSectionLabel("UPDATES & DISCOVERY"), marginBottom(10));

        settingsUpdateSummary = makeText("", 13f, 0xFFCBD5E1, false);
        updCard.addView(settingsUpdateSummary, marginBottom(10));

        // Standard PrecisionUi.ToggleRow (replaces inconsistent raw "ON" pill!)
        pushAlertsRow = new PrecisionUi.ToggleRow(this,
            "Instant release push alerts",
            FcmPushManager.isConfigured(this)
                ? "Notify immediately when an official release ships (2h polling stays active)"
                : "Using 2h background OTA checks (push not configured in local build)",
            FcmPushManager.isPushEnabled(this),
            checked -> {
                FcmPushManager.setPushEnabled(this, checked);
                Toast.makeText(this, checked ? "Instant release alerts enabled" : "Instant release alerts paused", Toast.LENGTH_SHORT).show();
            });
        pushAlertsRow.setActiveColor(PrecisionUi.ACCENT_BLUE);
        updCard.addView(pushAlertsRow, marginBottom(10));

        LinearLayout discRow1 = new LinearLayout(this);
        discRow1.setOrientation(LinearLayout.HORIZONTAL);
        discRow1.addView(makeRowBtn("Check Updates", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, v -> AppUpdater.check(this, true)), rowBtnParams(0, 4));
        discRow1.addView(makeRowBtn("What\u2019s New", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, v -> showWhatsNewDiscovery("What\u2019s New")), rowBtnParams(4, 0));
        updCard.addView(discRow1, marginBottom(8));

        LinearLayout discRow2 = new LinearLayout(this);
        discRow2.setOrientation(LinearLayout.HORIZONTAL);
        discRow2.addView(makeRowBtn("Feature Tour", BG_INPUT, 0x55F59E0B, v -> showTourCategoryPicker()), rowBtnParams(0, 4));
        discRow2.addView(makeRowBtn("Changelog", BG_INPUT, BORDER_SUBTLE, v -> showEverything()), rowBtnParams(4, 0));
        updCard.addView(discRow2);
        page.addView(updCard, marginBottom(14));

        // 4) Collapsible Advanced, Screen Mirror Fallback (Mode 2) & Developer Tools
        LinearLayout advCard = makeCard();
        LinearLayout advHdr = new LinearLayout(this);
        advHdr.setOrientation(LinearLayout.HORIZONTAL);
        advHdr.setGravity(Gravity.CENTER_VERTICAL);
        advHdr.setClickable(true);
        LinearLayout advTitleCol = new LinearLayout(this);
        advTitleCol.setOrientation(LinearLayout.VERTICAL);
        advTitleCol.addView(makeSectionLabel("ADVANCED & DEVELOPER"));
        TextView advSub = makeText("Screen Mirror (Mode 2), Safety Notice & Tester Sideload", 12.5f, TEXT_MUTED, false);
        advSub.setPadding(0, dp(3), 0, 0);
        advTitleCol.addView(advSub);
        advHdr.addView(advTitleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        advancedChevron = new PrecisionIcons.IconView(this, PrecisionIcons.ICON_CHEVRON_DOWN, 18, TEXT_MUTED);
        advHdr.addView(advancedChevron);
        advHdr.setOnClickListener(v -> {
            advancedExpanded = !advancedExpanded;
            advancedContent.setVisibility(advancedExpanded ? View.VISIBLE : View.GONE);
            advancedChevron.setIcon(advancedExpanded ? PrecisionIcons.ICON_CHEVRON_UP : PrecisionIcons.ICON_CHEVRON_DOWN);
        });
        advCard.addView(advHdr);

        advancedContent = new LinearLayout(this);
        advancedContent.setOrientation(LinearLayout.VERTICAL);
        advancedContent.setPadding(0, dp(14), 0, 0);
        advancedContent.setVisibility(View.GONE);

        advancedContent.addView(makeText("Use Mode 2 only for native-only phone apps without a web version.", 12f, TEXT_MUTED, false), marginBottom(10));
        advancedContent.addView(makeRowBtn("Start Landscape Screen Mirror (Mode 2)", PrecisionUi.BG_SURFACE, 0x5538BDF8, v -> onStartMirror()), marginBottom(10));

        LinearLayout a11yRow = new LinearLayout(this);
        a11yRow.setOrientation(LinearLayout.HORIZONTAL);
        a11yRow.setGravity(Gravity.CENTER_VERTICAL);
        a11yRow.setBackground(makeRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1)));
        a11yRow.setPadding(dp(12), dp(8), dp(8), dp(8));
        a11yStatusView = makeText("", 12f, TEXT_MUTED, false);
        Button a11yBtn = PrecisionUi.pillButton(this, "Accessibility", PrecisionUi.BG_SURFACE, BORDER_SUBTLE,
            PrecisionUi.TEXT_PRIMARY, 12f, 10, 12, 8, v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        a11yRow.addView(a11yStatusView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        a11yRow.addView(a11yBtn);
        advancedContent.addView(a11yRow, marginBottom(12));

        advancedContent.addView(makeText("Stream Resolution", 12f, TEXT_MUTED, true), marginBottom(6));
        LinearLayout resRow = new LinearLayout(this);
        resRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] resNames = { "1600\u00D7720", "1920\u00D7720", "1280\u00D7720" };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            Button rb = PrecisionUi.pillButton(this, resNames[i], BG_INPUT, BORDER_SUBTLE, TEXT_MUTED, 12.5f, 10, 8, 9,
                v -> { selectedResIdx = idx; refreshResButtons(); savePrefs(); });
            rb.setSingleLine(true);
            resBtns[i] = rb;
            resRow.addView(rb, rowBtnParams(i == 0 ? 0 : 4, i == 2 ? 0 : 4));
        }
        refreshResButtons();
        advancedContent.addView(resRow, marginBottom(10));

        fillCheck = new PrecisionUi.ToggleRow(this,
            "Fill full vehicle screen width",
            "Scale stream across 1920\u00D7720",
            prefs.getBoolean("fill", true),
            checked -> savePrefs());
        advancedContent.addView(fillCheck, marginBottom(8));

        audioCheck = new PrecisionUi.ToggleRow(this,
            "Mode 2 Direct PCM Audio",
            "Keep OFF when using Android Auto or Bluetooth audio",
            prefs.getBoolean("audio", false),
            checked -> savePrefs());
        advancedContent.addView(audioCheck, marginBottom(12));

        advancedContent.addView(makeRowBtn("Safety & Liability Notice", BG_INPUT, BORDER_SUBTLE, v -> showSafetyDisclaimerIfNeeded(true)), marginBottom(8));
        advancedContent.addView(makeRowBtn("Manual Vehicle APK Sideload (Testers Only)", BG_INPUT, BORDER_SUBTLE, v -> confirmDeveloperVehicleApk(null)));

        advCard.addView(advancedContent);
        page.addView(advCard);

        return page;
    }

    private void saveNetworkSettings() {
        String ip = netHostInput.getText().toString().trim().replace(',', '.');
        if (phoneWifiAddresses().contains(ip)) {
            netHostInput.setError("This is your phone. Use the IP shown in Cockpit Menu.");
            return;
        }
        if (!validReceiver(ip)) {
            netHostInput.setError("Enter a valid receiver IPv4 address");
            return;
        }
        int n;
        try { n = Integer.parseInt(netPortInput.getText().toString().trim()); } catch (NumberFormatException e) { n = 0; }
        if (n < 1 || n > 65535) {
            netPortInput.setError("Enter 1\u201365535");
            return;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("host", ip).putInt("port", n).apply();
        networkSummaryView.setText(ip + ":" + n + "  \u00B7  Saved");
        Toast.makeText(this, "Receiver network saved (" + ip + ":" + n + ")", Toast.LENGTH_SHORT).show();
    }

    private void runInlineReceiverDiscovery() {
        netFindBtn.setEnabled(false);
        netFindBtn.setText("Searching Wi-Fi\u2026");
        new Thread(() -> {
            String result;
            try { result = discoverReceiver(); } catch (RuntimeException unavailable) { result = null; }
            final String ip = result;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                netFindBtn.setEnabled(true);
                if (ip != null) {
                    netHostInput.setText(ip);
                    netPortInput.setText("5299");
                    netFindBtn.setText("Found " + ip + " \u00B7 Tap Save Network");
                } else {
                    netFindBtn.setText("No vehicle found \u00B7 Retry");
                }
            });
        }, "Hackura-discovery").start();
    }

    // =========================================================================
    // Coach Tour, What's New & Safety Disclaimer
    // =========================================================================

    @Override
    public void onBackPressed() {
        if (phoneCoachOverlay != null) {
            phoneCoachOverlay.skipAllAndClose();
            return;
        }
        if (activeTab != TAB_DRIVE) {
            selectTab(TAB_DRIVE);
            return;
        }
        super.onBackPressed();
    }

    private void showCoachTourAfterStartup() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!PhoneCoachLogic.shouldAutoShow(
                sp.getString("phone_coach_seen", ""),
                sp.getBoolean("safety_disclaimer_v1_accepted", false),
                whatsNewShownThisLaunch)) return;
        mainScrollView.postDelayed(() -> {
            if (!isFinishing() && phoneCoachOverlay == null) {
                openPhoneCoachTour(null, false);
            }
        }, 450L);
    }

    private void closePhoneCoachTour() {
        if (phoneCoachOverlay == null) return;
        ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        decor.removeView(phoneCoachOverlay);
        phoneCoachOverlay = null;
    }

    private void openPhoneCoachTour(String categoryFilter, boolean includeSeen) {
        if (phoneCoachOverlay != null) closePhoneCoachTour();
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        String seen = sp.getString("phone_coach_seen", "");
        PhoneCoachLogic.Session session = PhoneCoachLogic.startSession(categoryFilter, seen, includeSeen);
        if (!session.isActive() && !includeSeen) {
            session = PhoneCoachLogic.startSession(categoryFilter, seen, true);
        }
        if (!session.isActive()) return;
        phoneCoachOverlay = new PhoneCoachOverlay(
            this, session, mainScrollView,
            anchorId -> {
                if (PhoneCoachLogic.ANCHOR_THEMES.equals(anchorId)) {
                    selectTab(TAB_COCKPIT);
                    return themeCardRef;
                }
                selectTab(TAB_DRIVE);
                if (PhoneCoachLogic.ANCHOR_STANDBY.equals(anchorId)) return standbyBtn;
                if (PhoneCoachLogic.ANCHOR_DOCTOR.equals(anchorId)) return doctorBtnRef;
                if (PhoneCoachLogic.ANCHOR_UPDATES.equals(anchorId)) return updateCardRef;
                return null;
            },
            new PhoneCoachOverlay.Callbacks() {
                @Override public void onPersistSeen(String seenCsv) {
                    sp.edit().putString("phone_coach_seen", seenCsv).apply();
                }
                @Override public void onFinished(String seenCsv) {
                    sp.edit().putString("phone_coach_seen", seenCsv).apply();
                    closePhoneCoachTour();
                }
            });
        ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        decor.addView(phoneCoachOverlay, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void showTourCategoryPicker() {
        java.util.List<PrecisionUi.PickerItem> items = new java.util.ArrayList<>();
        items.add(new PrecisionUi.PickerItem("Full Tour", "Walk through all companion & cockpit highlights", "ALL", PrecisionUi.ACCENT_AMBER, PrecisionUi.ACCENT_AMBER, true));
        items.add(new PrecisionUi.PickerItem("Smart Connectivity", "Standby auto-connect & Connection Doctor", "2 TIPS", PrecisionUi.ACCENT_CYAN, PrecisionUi.ACCENT_CYAN, false));
        items.add(new PrecisionUi.PickerItem("Smart Updates", "Contextual updates & 1-tap Wi-Fi OTA", "1 TIP", PrecisionUi.ACCENT_EMERALD, PrecisionUi.ACCENT_EMERALD, false));
        items.add(new PrecisionUi.PickerItem("Personalization", "Welcome Car studio, themes & wallpaper", "1 TIP", 0xFFC084FC, 0xFFC084FC, false));
        final String[] cats = new String[] {
            null,
            PhoneCoachLogic.CAT_CONNECTIVITY,
            PhoneCoachLogic.CAT_UPDATES,
            PhoneCoachLogic.CAT_PERSONALIZATION
        };
        PrecisionUi.showPicker(this, "Interactive Feature Tour",
            "Choose a category to highlight step by step.", items,
            which -> openPhoneCoachTour(cats[which], true));
    }

    private void showWhatsNewAfterUpdate() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        String now = AppUpdater.installed(this), seen = sp.getString("whats_new_seen", "");
        if (now.equals(seen)) return;
        sp.edit().putString("whats_new_seen", now).apply();
        if (!sp.getBoolean("safety_disclaimer_v1_accepted", false)) return;
        String notes = WhatsNew.since(seen.isEmpty() ? "4.6" : seen, now, carVersion());
        if (notes.isEmpty()) return;
        whatsNewShownThisLaunch = true;
        showWhatsNewDiscovery("What\u2019s New in v" + now);
    }

    private int carVersion() { return getSharedPreferences(PREFS, MODE_PRIVATE).getInt("car_version", 0); }

    private void showWhatsNewDiscovery(String title) {
        int car = carVersion();
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        java.util.List<WhatsNew.Highlight> highlights = WhatsNew.visibleHighlights(car);
        for (WhatsNew.Highlight h : highlights) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            boolean needVeh = h.needsVehicleUpgrade(car);
            int stroke = needVeh ? 0x99F59E0B : (h.controlChange ? 0x99E11D48 : BORDER_SUBTLE);
            int bg = h.controlChange ? 0xFF190E16 : BG_INPUT;
            card.setBackground(makeRounded(bg, dp(14), stroke, dp(1)));

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);

            TextView name = makeText(h.title, 14.5f, PrecisionUi.TEXT_PRIMARY, true);
            head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView badge = makeText(h.availabilityBadge(car), 10f, needVeh ? 0xFFFDE68A : (h.controlChange ? 0xFFFF8A9B : 0xFFCBD5E1), true);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(makeRounded(needVeh ? 0x2DF59E0B : (h.controlChange ? 0x2DE11D48 : 0x16FFFFFF), dp(6), 0, 0));
            head.addView(badge);
            card.addView(head, marginBottom(6));

            card.addView(makeText(h.summary, 13f, 0xFFE2E8F0, false), marginBottom(4));
            card.addView(makeText("How to use: " + h.howTo, 12f, TEXT_MUTED, false), marginBottom(8));

            if (h.settingsPath != null && !h.settingsPath.isEmpty()) {
                TextView path = makeText(h.settingsPath.replace("->", "\u2192"), 11f, 0xFF93C5FD, true);
                path.setPadding(dp(8), dp(4), dp(8), dp(4));
                path.setBackground(makeRounded(0x16FFFFFF, dp(7), 0, 0));
                card.addView(path, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            body.addView(card, marginBottom(10));
        }

        java.util.List<WhatsNew.MinorFix> fixes = WhatsNew.visibleMinorFixes(car);
        if (!fixes.isEmpty()) {
            LinearLayout fixCard = new LinearLayout(this);
            fixCard.setOrientation(LinearLayout.VERTICAL);
            fixCard.setPadding(dp(12), dp(10), dp(12), dp(10));
            fixCard.setBackground(makeRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1)));
            fixCard.addView(makeText("MINOR IMPROVEMENTS & FIXES", 10.5f, TEXT_MUTED, true), marginBottom(6));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < fixes.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append("\u2022  ").append(fixes.get(i).text);
            }
            fixCard.addView(makeText(sb.toString(), 12f, 0xFFCBD5E1, false));
            body.addView(fixCard, marginBottom(4));
        }

        PrecisionUi.createModal(this, title, "Key features and how to activate them.", body)
            .neutral("Changelog", true, v -> showEverything())
            .secondary("Show me (Tour)", v -> openPhoneCoachTour(null, false))
            .primary("Got it", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, true, null)
            .show();
    }

    private void showEverything() {
        showInfoDialog("Technical Changelog & All Features", WhatsNew.everything(AppUpdater.installed(this), carVersion()));
    }

    /**
     * Only shows the legacy USB migration dialog once for pre-mirror35 vehicles; mirror35+ cars use the
     * non-blocking contextual Wi-Fi OTA banner on Drive instead of a giant startup wall of text.
     */
    private void showVehicleNoticeOnce() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        int car = carVersion(), latest = AppUpdater.latestVehicle(this);
        if (car >= 35) return; // Wi-Fi OTA cars are guided cleanly by the contextual Drive update card
        String key = car + "/" + latest;
        if (!resumed || !WhatsNew.vehicleBehind(car, latest) || key.equals(sp.getString("vehicle_notice", ""))
            || !sp.getBoolean("safety_disclaimer_v1_accepted", false)) return;
        sp.edit().putString("vehicle_notice", key).apply();
        showInfoDialog("Update your vehicle", WhatsNew.vehicleNotice(car, latest));
    }

    private void showSafetyDisclaimerIfNeeded(boolean forceShow) {
        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!forceShow && sp.getBoolean("safety_disclaimer_v1_accepted", false)) return;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView msg = makeText(
            "Hackura Launcher and its Precision Launcher companion are intended for parked use and passenger entertainment only. "
            + "Never watch video or interact with distracting screens while driving, and always obey all local traffic laws.\n\n"
            + "By continuing, you confirm that you are the vehicle owner or authorized operator and accept 100% sole responsibility "
            + "for how this software is used in your vehicle \u2014 including by any family member, friend, or other person who drives it.\n\n"
            + "This open-source software is provided \"AS IS\" without warranty of any kind. The developers assume zero liability "
            + "for any accident, injury, ticket, or damage arising from its use.",
            13f, 0xFFE2E8F0, false);
        msg.setLineSpacing(dp(3), 1f);
        box.addView(msg, marginBottom(14));

        final Button[] okHolder = new Button[1];
        final PrecisionUi.ToggleRow agreeRow = new PrecisionUi.ToggleRow(this,
            "I accept sole responsibility",
            "Confirm for myself and any driver of this vehicle",
            forceShow && sp.getBoolean("safety_disclaimer_v1_accepted", false),
            checked -> {
                if (okHolder[0] != null) {
                    okHolder[0].setEnabled(checked);
                    okHolder[0].setAlpha(checked ? 1f : 0.4f);
                }
            });
        box.addView(agreeRow);

        final Dialog[] dlgHolder = new Dialog[1];
        PrecisionUi.ModalBuilder mb = PrecisionUi.createModal(this, "Safety & Responsibility Notice", null, box)
            .cancelable(forceShow)
            .secondary(forceShow ? "Close" : "Exit App", forceShow ? null : v -> finish())
            .primary("I Agree & Continue", 0xFF15803D, 0x7786EFAC, false, v -> {
                if (!agreeRow.isChecked()) return;
                sp.edit()
                    .putBoolean("safety_disclaimer_v1_accepted", true)
                    .putLong("safety_disclaimer_v1_ts", System.currentTimeMillis())
                    .apply();
                if (dlgHolder[0] != null && dlgHolder[0].isShowing()) dlgHolder[0].dismiss();
                if (!forceShow) openPhoneCoachTour(null, false);
            });
        dlgHolder[0] = mb.show();
        okHolder[0] = mb.primaryButton();
        if (okHolder[0] != null) {
            boolean initOk = agreeRow.isChecked();
            okHolder[0].setEnabled(initOk);
            okHolder[0].setAlpha(initOk ? 1f : 0.4f);
        }
    }

    // =========================================================================
    // Theme Chips (Single-Line Non-Wrapping) & Car Apps List
    // =========================================================================

    private void rebuildThemeChips() {
        themeRow.removeAllViews();
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);

        for (int i = 0; i < AppCatalog.THEMES.length; i++) {
            final AppCatalog.ThemeOption th = AppCatalog.THEMES[i];
            boolean active = th.id.equals(catalogState.themeId);
            // Crisp single-line label ("Emerald" instead of wrapping "Emerald Carbon" to 2 lines)
            String shortLbl = "Emerald Carbon".equals(th.label) ? "Emerald" : th.label;
            int fill = active ? ((th.accent & 0x00FFFFFF) | 0x44000000) : BG_INPUT;
            Button b = PrecisionUi.pillButton(this, (active ? "\u2713 " : "\u25CF ") + shortLbl,
                fill, active ? th.accent : BORDER_SUBTLE, active ? Color.WHITE : 0xFFE2E8F0,
                12f, 11, 8, 10, v -> {
                    catalogState.themeId = th.id;
                    rebuildThemeChips();
                    saveAndSyncCatalog();
                });
            b.setSingleLine(true);
            b.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout targetRow = (i < 3) ? row1 : row2;
            targetRow.addView(b, rowBtnParams((i == 0 || i == 3) ? 0 : 4, (i == 2 || i == 4) ? 0 : 4));
        }
        themeRow.addView(row1, marginBottom(8));
        themeRow.addView(row2, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void rebuildCategoryTabs() {
        catRow.removeAllViews();
        String[][] tabs = new String[][] {
            { "ENABLED", "Active" },
            { "ALL", "All" },
            { AppCatalog.CAT_VIDEO, "Video" },
            { "MUSIC_WEB", "Audio/Web" }
        };
        for (int i = 0; i < tabs.length; i++) {
            final String[] tab = tabs[i];
            boolean active = tab[0].equals(activeCategory);
            Button b = PrecisionUi.pillButton(this, tab[1],
                active ? PrecisionUi.ACCENT_BLUE : BG_INPUT,
                active ? 0x8893C5FD : BORDER_SUBTLE,
                active ? Color.WHITE : TEXT_MUTED,
                12f, 10, 6, 8, v -> {
                    activeCategory = tab[0];
                    rebuildCategoryTabs();
                    rebuildAppsList();
                });
            b.setSingleLine(true);
            catRow.addView(b, rowBtnParams(i == 0 ? 0 : 3, i == tabs.length - 1 ? 0 : 3));
        }
    }

    private void rebuildAppsList() {
        appsListContainer.removeAllViews();
        boolean orderMode = "ENABLED".equals(activeCategory);

        for (int i = 0; i < catalogState.entries.size(); i++) {
            final int idx = i;
            final AppCatalog.AppEntry e = catalogState.entries.get(i);
            if (orderMode && !e.enabled) continue;
            if (!orderMode && !"ALL".equals(activeCategory)) {
                if ("MUSIC_WEB".equals(activeCategory)) {
                    if (!AppCatalog.CAT_MUSIC.equals(e.category) && !AppCatalog.CAT_WEB.equals(e.category)
                            && !AppCatalog.CAT_CUSTOM.equals(e.category)) continue;
                } else if (!activeCategory.equals(e.category)) {
                    continue;
                }
            }

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(makeRounded(BG_INPUT, dp(12), e.enabled ? (0x44000000 | (e.color & 0x00FFFFFF)) : BORDER_SUBTLE, dp(1)));
            row.setPadding(dp(10), dp(8), dp(10), dp(8));

            AppIconView badge = new AppIconView(this, e.id, e.url, e.icon, e.color);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(38), dp(38));
            blp.setMargins(0, 0, dp(10), 0);
            row.addView(badge, blp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.addView(makeText(e.name, 14f, Color.WHITE, true));
            boolean signedIn = !AppCatalog.ACTION_ANDROID_AUTO.equals(e.url) && SessionAuth.isSignedIn(this, e.url);
            if (signedIn) {
                LinearLayout subRow = new LinearLayout(this);
                subRow.setOrientation(LinearLayout.HORIZONTAL);
                subRow.setGravity(Gravity.CENTER_VERTICAL);
                subRow.addView(makeText(e.subtitle + "  \u2022  ", 11.5f, TEXT_MUTED, false));
                subRow.addView(makeText("\u2713 Signed in", 11.5f, 0xFF4ADE80, true));
                info.addView(subRow);
            } else {
                info.addView(makeText(e.subtitle, 11.5f, TEXT_MUTED, false));
            }
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (orderMode) {
                row.addView(makeMiniBtn("\u25B2", 0xFF1E293B, v -> moveEnabled(idx, -1)));
                row.addView(makeMiniBtn("\u25BC", 0xFF1E293B, v -> moveEnabled(idx, 1)));
                if (!AppCatalog.ACTION_ANDROID_AUTO.equals(e.url)) {
                    row.addView(makeMiniBtn("\u2715", 0xFF7F1D1D, v -> {
                        e.enabled = false;
                        saveAndSyncCatalog();
                        rebuildAppsList();
                    }));
                }
            } else {
                PrecisionUi.ToggleSwitch sw = new PrecisionUi.ToggleSwitch(this);
                sw.setChecked(e.enabled, false);
                sw.setEnabled(!AppCatalog.ACTION_ANDROID_AUTO.equals(e.url));
                sw.setOnChangedListener(isChecked -> {
                    e.enabled = isChecked;
                    saveAndSyncCatalog();
                });
                row.addView(sw);
                if (e.custom) {
                    row.addView(makeMiniBtn("\u2715", 0xFF5C151B, v -> {
                        catalogState.entries.remove(idx);
                        saveAndSyncCatalog();
                        rebuildAppsList();
                    }));
                }
            }

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, dp(8));
            appsListContainer.addView(row, rlp);
        }
    }

    private void moveEnabled(int idx, int dir) {
        int target = idx + dir;
        while (target >= 0 && target < catalogState.entries.size() && !catalogState.entries.get(target).enabled) {
            target += dir;
        }
        if (target < 0 || target >= catalogState.entries.size()) return;
        AppCatalog.AppEntry item = catalogState.entries.remove(idx);
        catalogState.entries.add(target, item);
        saveAndSyncCatalog();
        rebuildAppsList();
    }

    private void refreshPhoneLoginBtn() {
        if (phoneLoginBtn == null || catalogState == null) return;
        int signed = SessionAuth.countSignedIn(this, catalogState.entries);
        if (signed > 0) {
            phoneLoginBtn.setText("App Accounts  \u00B7  " + signed + " signed in");
            phoneLoginBtn.setBackground(PrecisionUi.rippleRounded(0xFF0B241A, dp(12), 0x6610B981, dp(1), 0x26FFFFFF));
        } else {
            phoneLoginBtn.setText("App Accounts  \u00B7  Sign in on Phone");
            phoneLoginBtn.setBackground(PrecisionUi.rippleRounded(PrecisionUi.BG_SURFACE, dp(12), 0x5538BDF8, dp(1), 0x26FFFFFF));
        }
    }

    private void showPhoneLoginPicker() {
        final java.util.ArrayList<AppCatalog.AppEntry> webApps = new java.util.ArrayList<AppCatalog.AppEntry>();
        for (AppCatalog.AppEntry e : catalogState.entries) {
            if (e.url != null && !e.url.isEmpty() && !AppCatalog.ACTION_ANDROID_AUTO.equals(e.url)) {
                webApps.add(e);
            }
        }
        if (webApps.isEmpty()) return;
        java.util.List<PrecisionUi.PickerItem> items = new java.util.ArrayList<>();
        final boolean[] signedFlags = new boolean[webApps.size()];
        for (int i = 0; i < webApps.size(); i++) {
            AppCatalog.AppEntry e = webApps.get(i);
            boolean signed = SessionAuth.isSignedIn(this, e.url);
            signedFlags[i] = signed;
            items.add(new PrecisionUi.PickerItem(
                e.name, e.subtitle,
                signed ? "\u2713 Signed in" : "Sign in",
                signed ? 0xFF4ADE80 : PrecisionUi.ACCENT_CYAN,
                e.color, signed));
        }
        PrecisionUi.showPicker(this, "App Accounts",
            "Sessions signed in here are shared automatically with the car browser.", items,
            which -> {
                final AppCatalog.AppEntry picked = webApps.get(which);
                if (signedFlags[which]) {
                    PrecisionUi.showConfirm(
                        MainActivity.this,
                        picked.name + "  \u00B7  Signed in",
                        "Your " + picked.name + " session is active and shared with the car browser.",
                        "Open / Switch", false, v -> openPhoneLogin(picked),
                        "Sign out", v -> {
                            SessionAuth.clearAppSession(MainActivity.this, picked.url);
                            refreshPhoneLoginBtn();
                            rebuildAppsList();
                            Toast.makeText(MainActivity.this, "Signed out of " + picked.name, Toast.LENGTH_SHORT).show();
                        });
                } else {
                    openPhoneLogin(picked);
                }
            });
    }

    private void openPhoneLogin(AppCatalog.AppEntry app) {
        Intent i = new Intent(MainActivity.this, PhoneLoginActivity.class);
        i.putExtra(PhoneLoginActivity.EXTRA_TITLE, app.name);
        i.putExtra(PhoneLoginActivity.EXTRA_URL, app.url);
        i.putExtra(PhoneLoginActivity.EXTRA_DESKTOP, app.desktop);
        startActivity(i);
    }

    private void showAddCustomAppDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        box.addView(makeText("App name", 12f, TEXT_MUTED, true), marginBottom(6));
        final EditText nameEt = PrecisionUi.styledInput(this, "", "e.g. Jellyfin, Home Assistant",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, false);
        box.addView(nameEt, marginBottom(12));

        box.addView(makeText("Website URL", 12f, TEXT_MUTED, true), marginBottom(6));
        final EditText urlEt = PrecisionUi.styledInput(this, "", "https://jellyfin.example.com",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, false);
        box.addView(urlEt, marginBottom(12));

        final PrecisionUi.ToggleRow desktopRow = new PrecisionUi.ToggleRow(this,
            "Desktop Browser mode",
            "Recommended for streaming & video web apps",
            true, null);
        box.addView(desktopRow);

        PrecisionUi.createModal(this, "Add Custom Car App",
            "Add any web app to your Acura Precision Launcher stage.", box)
            .secondary("Cancel", null)
            .primary("Add App", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, true, v -> {
                String name = nameEt.getText().toString().trim();
                String url = urlEt.getText().toString().trim();
                if (name.isEmpty() || url.isEmpty()) return;
                if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://" + url;
                String id = "custom_" + System.currentTimeMillis();
                String icon = name.length() >= 2 ? name.substring(0, 2).toUpperCase() : name.toUpperCase();
                catalogState.entries.add(new AppCatalog.AppEntry(
                    id, AppCatalog.CAT_CUSTOM, name, "Custom Web App", url, icon, 0xFF0EA5E9,
                    desktopRow.isChecked(), true, true));
                saveAndSyncCatalog();
                activeCategory = "ENABLED";
                rebuildCategoryTabs();
                rebuildAppsList();
            })
            .show();
    }

    private void saveAndSyncCatalog() {
        AppCatalog.save(this, catalogState);
        if (CastService.isRunning) {
            startService(new Intent(this, CastService.class).setAction(CastService.ACTION_SYNC_CONFIG));
        }
    }

    // =========================================================================
    // Bluetooth, Connection Doctor & Discovery
    // =========================================================================

    private void linkCarBluetooth() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            pendingAction = 4;
            requestPermissions(new String[] { Manifest.permission.BLUETOOTH_CONNECT }, REQ_PERMISSIONS);
            return;
        }
        showPairedBluetoothPicker();
    }

    private void showPairedBluetoothPicker() {
        try {
            BluetoothAdapter adapter = null;
            BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
            if (bm != null) adapter = bm.getAdapter();
            if (adapter == null) adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                showInfoDialog("Bluetooth Unavailable", "This device does not expose a Bluetooth adapter.");
                return;
            }
            if (!adapter.isEnabled()) {
                showInfoDialog("Turn On Bluetooth", "Enable Bluetooth on your phone first, then tap Link Car BT again.");
                return;
            }
            java.util.Set<BluetoothDevice> bonded;
            try {
                bonded = adapter.getBondedDevices();
            } catch (SecurityException e) {
                showNearbyPermissionDialog();
                return;
            }
            if (bonded == null || bonded.isEmpty()) {
                showInfoDialog("No Paired Devices Found",
                    "Pair your phone with Acura HandsFreeLink in Android Bluetooth settings first, then tap Link Car BT.");
                return;
            }
            final java.util.ArrayList<BluetoothDevice> devs = new java.util.ArrayList<BluetoothDevice>(bonded);
            final java.util.Map<String,String> active = new java.util.HashMap<>();
            android.media.AudioManager audio = getSystemService(android.media.AudioManager.class);
            if (audio != null) for (android.media.AudioDeviceInfo output : audio.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
                int type = output.getType();
                if (type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        || type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                        || type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER)
                    active.put(output.getAddress(), String.valueOf(output.getProductName()));
            }
            final BluetoothAdapter radio = adapter;
            final Handler main = new Handler(getMainLooper());
            class Profiles implements android.bluetooth.BluetoothProfile.ServiceListener, Runnable {
                int pending = 2;
                boolean shown;
                public void onServiceDisconnected(int profile) { }
                public void onServiceConnected(int profile, android.bluetooth.BluetoothProfile proxy) {
                    try {
                        if (!shown) for (BluetoothDevice device : proxy.getConnectedDevices())
                            active.putIfAbsent(device.getAddress(), safeBtName(device));
                    } catch (SecurityException ignored) {
                    } finally {
                        radio.closeProfileProxy(profile, proxy);
                        if (--pending == 0) run();
                    }
                }
                public void run() {
                    if (shown || isFinishing() || isDestroyed()) return;
                    shown = true;
                    main.removeCallbacks(this);
                    try { showDevices(devs, active); }
                    catch (SecurityException denied) { showInfoDialog("Bluetooth", "Allow Nearby devices and try again."); }
                }
            }
            Profiles profiles = new Profiles();
            main.postDelayed(profiles, 1200);
            for (int profile : new int[] { android.bluetooth.BluetoothProfile.HEADSET, android.bluetooth.BluetoothProfile.A2DP })
                if (!radio.getProfileProxy(getApplicationContext(), profiles, profile) && --profiles.pending == 0) profiles.run();
        } catch (Exception t) {
            showInfoDialog("Link Car BT Error", t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void showDevices(java.util.ArrayList<BluetoothDevice> devs, java.util.Map<String,String> active) {
        java.util.Collections.sort(devs, java.util.Comparator
            .comparingInt((BluetoothDevice d) -> (active.containsKey(d.getAddress()) ? 0 : 10) + btPriority(d))
            .thenComparing(this::safeBtName, String.CASE_INSENSITIVE_ORDER));
        java.util.List<PrecisionUi.PickerItem> items = new java.util.ArrayList<>();
        String[] names = new String[devs.size()];
        for (int i = 0; i < devs.size(); i++) {
            BluetoothDevice device = devs.get(i);
            String address = device.getAddress();
            String name = safeBtName(device);
            if (name.equals("Bluetooth Device") && active.containsKey(address)) name = active.get(address);
            names[i] = name;
            boolean isConn = active.containsKey(address);
            items.add(new PrecisionUi.PickerItem(
                name,
                "MAC \u00B7 " + address.substring(Math.max(0, address.length() - 5)),
                isConn ? "Connected" : "Paired",
                isConn ? 0xFF4ADE80 : TEXT_MUTED,
                isConn ? PrecisionUi.ACCENT_EMERALD : 0xFF475569,
                isConn));
        }
        PrecisionUi.showPicker(this, "Link Car Bluetooth",
            "Select your Acura HandsFreeLink device for automatic Standby wake.", items,
            i -> {
                String address = devs.get(i).getAddress();
                saveCarBluetoothAndObserve(names[i], address);
                if (active.containsKey(address) && !CastService.isRunning)
                    launchService(CastService.ACTION_START_STANDBY, "");
            });
    }

    private String safeBtName(BluetoothDevice d) {
        try {
            if (Build.VERSION.SDK_INT >= 30 && d != null) {
                String alias = d.getAlias();
                if (alias != null && !alias.trim().isEmpty() && !BluetoothAdapter.checkBluetoothAddress(alias)) return alias.trim();
            }
            String name = d == null ? null : d.getName();
            if (name != null && !name.trim().isEmpty() && !BluetoothAdapter.checkBluetoothAddress(name.trim())) return name.trim();
        } catch (SecurityException ignored) { }
        return "Bluetooth Device";
    }

    private int btPriority(BluetoothDevice d) {
        String n = safeBtName(d).toLowerCase();
        if (n.contains("smartbox") || n.contains("openbox") || n.contains("handsfree") || n.contains("acura") || n.contains("honda") || n.contains("rdx") || n.contains("tlx")) return 0;
        if (n.contains("car") || n.contains("auto") || n.contains("audio")) return 1;
        return 2;
    }

    private void showInfoDialog(String title, String message) {
        PrecisionUi.showMessage(this, title, message);
    }

    private void showNearbyPermissionDialog() {
        PrecisionUi.showConfirm(
            this,
            "Nearby Devices Permission Needed",
            "Allow 'Nearby devices' permission in App Settings so Hackura Launcher can show your paired car Bluetooth name (e.g. HandsFreeLink).",
            "Open App Settings", false,
            v -> {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null));
                try { startActivity(i); } catch (Exception ignored) { }
            },
            null, null);
    }

    private void saveCarBluetoothAndObserve(final String name, final String addr) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("car_bt_addr", addr)
            .putString("car_bt_name", name)
            .putBoolean("auto_connect", true)
            .apply();
        autoConnectCheck.setChecked(true);
        updateUi(CastService.isRunning, CastService.activeMode, "Linked Car Bluetooth: " + name);
        Toast.makeText(this, "Linked Car BT: " + name, Toast.LENGTH_LONG).show();

        if (Build.VERSION.SDK_INT >= 26 && addr != null && !addr.isEmpty()) {
            try {
                CompanionDeviceManager cdm = (CompanionDeviceManager) getSystemService(Context.COMPANION_DEVICE_SERVICE);
                if (cdm != null) {
                    BluetoothDeviceFilter filter = new BluetoothDeviceFilter.Builder().setAddress(addr).build();
                    AssociationRequest req = new AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build();
                    cdm.associate(req, new CompanionDeviceManager.Callback() {
                        @Override public void onDeviceFound(IntentSender chooserLauncher) {
                            try { startIntentSenderForResult(chooserLauncher, REQ_COMPANION_BT, null, 0, 0, 0); } catch (Throwable ignored) { }
                        }
                        @Override public void onFailure(CharSequence error) { }
                    }, new Handler(Looper.getMainLooper()));
                }
            } catch (Throwable ignored) { }
        }
    }

    private void refreshResButtons() {
        for (int i = 0; i < resBtns.length; i++) {
            boolean active = (i == selectedResIdx);
            resBtns[i].setTextColor(active ? Color.WHITE : TEXT_MUTED);
            resBtns[i].setBackground(PrecisionUi.rippleRounded(
                active ? PrecisionUi.ACCENT_BLUE : BG_INPUT, dp(10),
                active ? 0x8893C5FD : BORDER_SUBTLE, dp(active ? 2 : 1), 0x26FFFFFF));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        AppUpdater.listener = this::paintUpdate;
        paintUpdate();
        AppUpdater.checkOncePerDay(this);
        FcmPushManager.initAndSync(this);
        if (pushAlertsRow != null) pushAlertsRow.setChecked(FcmPushManager.isPushEnabled(this));
        IntentFilter f = new IntentFilter(CastService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(stateReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(stateReceiver, f);
        refreshPhoneLoginBtn();
        rebuildAppsList();
        updateUi(CastService.isRunning, CastService.activeMode, CastService.lastStatus);
        if (welcomePreview != null) welcomePreview.setViewportActive(activeTab == TAB_COCKPIT);
        offerCommunityChoice();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        if (welcomePreview != null) welcomePreview.setViewportActive(false);
        AppUpdater.listener = null;
        try { unregisterReceiver(stateReceiver); } catch (Exception ignored) { }
    }

    private void sendUrlToCar(String q) {
        if (q == null || q.trim().isEmpty()) return;
        if (CastService.isRunning && (CastService.activeMode == CastService.MODE_BROWSER || CastService.activeMode == CastService.MODE_STANDBY)) {
            startService(new Intent(this, CastService.class)
                .setAction(CastService.ACTION_NAVIGATE)
                .putExtra(CastService.EXTRA_URL, q.trim()));
        } else {
            searchInput.setText(q.trim());
            onStartBrowser();
        }
    }

    private void typeTextInCarPage(String q) {
        if (q == null || q.trim().isEmpty()) {
            startPhoneVoice(REQ_VOICE_TYPE);
            return;
        }
        if (CastService.isRunning && CastService.activeMode == CastService.MODE_BROWSER) {
            startService(new Intent(this, CastService.class)
                .setAction(CastService.ACTION_TYPE_IN_PAGE)
                .putExtra(CastService.EXTRA_URL, q.trim()));
        }
    }

    private void startPhoneVoice(int reqCode) {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, reqCode == REQ_VOICE_TYPE
            ? "Speak text to type on car screen"
            : "Speak YouTube search or website");
        try {
            startActivityForResult(i, reqCode);
        } catch (Exception e) {
            updateUi(CastService.isRunning, CastService.activeMode, "Voice recognizer unavailable: " + e.getMessage());
        }
    }

    private void onStartStandby() {
        savePrefs();
        pendingAction = 3;
        if (requestStandardPermissionsIfNeeded()) return;
        launchService(CastService.ACTION_START_STANDBY, "");
    }

    private void onStartBrowser() {
        savePrefs();
        pendingAction = 1;
        if (requestStandardPermissionsIfNeeded()) return;
        launchService(CastService.ACTION_START_BROWSER, searchInput.getText().toString().trim());
    }

    private boolean requestStandardPermissionsIfNeeded() {
        java.util.ArrayList<String> needed = new java.util.ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
            return true;
        }
        return false;
    }

    private void launchService(String action, String url) {
        try {
            int[] wh = selectedResolution();
            Intent svc = new Intent(this, CastService.class);
            svc.setAction(action);
            svc.putExtra(CastService.EXTRA_HOST, receiverHost());
            svc.putExtra(CastService.EXTRA_PORT, parsedPort());
            svc.putExtra(CastService.EXTRA_WIDTH, wh[0]);
            svc.putExtra(CastService.EXTRA_HEIGHT, wh[1]);
            svc.putExtra(CastService.EXTRA_FILL, fillCheck.isChecked());
            svc.putExtra(CastService.EXTRA_URL, url);
            startForegroundService(svc);
            updateUi(true, CastService.ACTION_START_STANDBY.equals(action) ? CastService.MODE_STANDBY : CastService.MODE_BROWSER, "Connecting\u2026");
        } catch (Throwable t) {
            updateUi(false, CastService.MODE_NONE, "Error: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            showInfoDialog("Could Not Start Service", t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void onStartMirror() {
        savePrefs();
        pendingAction = 2;
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        java.util.ArrayList<String> needed = new java.util.ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (audioCheck.isChecked() && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }
        requestProjection();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            int act = pendingAction;
            pendingAction = 0;
            if (act == 3) launchService(CastService.ACTION_START_STANDBY, "");
            else if (act == 1) launchService(CastService.ACTION_START_BROWSER, searchInput.getText().toString().trim());
            else if (act == 2) requestProjection();
            else if (act == 4) {
                if (Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                    showPairedBluetoothPicker();
                } else {
                    showNearbyPermissionDialog();
                }
            }
        }
    }

    private void requestProjection() {
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == WallpaperPicker.REQUEST) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) wallpaper.prepare(data.getData());
            return;
        }
        if (requestCode == REQ_PICK_VEHICLE_OTA) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                stageAndSendVehicleOta(data.getData());
            }
            return;
        }
        if (requestCode == REQ_COMPANION_BT && resultCode == RESULT_OK && data != null) {
            BluetoothDevice dev = data.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE);
            if (dev != null) {
                SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
                String addr = sp.getString("car_bt_addr", "");
                String name = sp.getString("car_bt_name", "Car Bluetooth");
                try { if (dev.getAddress() != null && !dev.getAddress().isEmpty()) addr = dev.getAddress(); } catch (SecurityException ignored) { }
                if (!"Bluetooth Device".equals(safeBtName(dev))) name = safeBtName(dev);
                sp.edit()
                    .putString("car_bt_addr", addr)
                    .putString("car_bt_name", name)
                    .putBoolean("auto_connect", true)
                    .apply();
                if (Build.VERSION.SDK_INT >= 31 && !addr.isEmpty()) {
                    try {
                        CompanionDeviceManager cdm = (CompanionDeviceManager) getSystemService(Context.COMPANION_DEVICE_SERVICE);
                        if (cdm != null) cdm.startObservingDevicePresence(addr);
                    } catch (Exception ignored) { }
                }
                autoConnectCheck.setChecked(true);
                updateUi(CastService.isRunning, CastService.activeMode, "Linked hands-free Bluetooth: " + name);
            }
            return;
        }
        if (requestCode == REQ_VOICE_SEARCH || requestCode == REQ_VOICE_TYPE) {
            if (resultCode == RESULT_OK && data != null) {
                java.util.ArrayList<String> res = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (res != null && !res.isEmpty()) {
                    String spoken = res.get(0).trim();
                    searchInput.setText(spoken);
                    if (requestCode == REQ_VOICE_TYPE) typeTextInCarPage(spoken);
                    else sendUrlToCar(spoken);
                }
            }
            return;
        }
        if (requestCode != REQ_MEDIA_PROJECTION) return;
        if (resultCode != RESULT_OK || data == null) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            updateUi(false, CastService.MODE_NONE, "Screen capture permission denied");
            return;
        }
        int[] wh = selectedResolution();
        Intent svc = new Intent(this, CastService.class);
        svc.setAction(CastService.ACTION_START_MIRROR);
        svc.putExtra(CastService.EXTRA_RESULT_CODE, resultCode);
        svc.putExtra(CastService.EXTRA_RESULT_DATA, data);
        svc.putExtra(CastService.EXTRA_HOST, receiverHost());
        svc.putExtra(CastService.EXTRA_PORT, parsedPort());
        svc.putExtra(CastService.EXTRA_WIDTH, wh[0]);
        svc.putExtra(CastService.EXTRA_HEIGHT, wh[1]);
        svc.putExtra(CastService.EXTRA_AUDIO, audioCheck.isChecked());
        svc.putExtra(CastService.EXTRA_FILL, fillCheck.isChecked());
        startForegroundService(svc);
        updateUi(true, CastService.MODE_MIRROR, "Starting Screen Mirror\u2026");
    }

    private int[] selectedResolution() {
        if (selectedResIdx == 1) return new int[] { 1920, 720 };
        if (selectedResIdx == 2) return new int[] { 1280, 720 };
        return new int[] { 1600, 720 };
    }

    private String receiverHost() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getString("host", "192.168.49.1");
    }

    private int parsedPort() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getInt("port", 5299);
    }

    private java.util.Set<String> phoneWifiAddresses() {
        java.util.Set<String> addresses = new java.util.LinkedHashSet<>();
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        if (cm != null) {
            for (android.net.Network network : cm.getAllNetworks()) {
                android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                android.net.LinkProperties link = cm.getLinkProperties(network);
                if (caps == null || link == null || !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue;
                for (android.net.LinkAddress addr : link.getLinkAddresses())
                    if (addr.getAddress() instanceof java.net.Inet4Address) addresses.add(addr.getAddress().getHostAddress());
            }
        }
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifaces = java.net.NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                java.net.NetworkInterface ni = ifaces.nextElement();
                String n = ni.getName();
                if (!(n.startsWith("wlan") || n.startsWith("p2p") || n.startsWith("swlan") || n.startsWith("ap"))
                        || !ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    if (ia.getAddress() instanceof java.net.Inet4Address) addresses.add(ia.getAddress().getHostAddress());
                }
            }
        } catch (Exception ignored) { }
        return addresses;
    }

    private void addConnectionGuide(LinearLayout panel, ConnectionGuide[] choice) {
        final ConnectionGuide[] modes = ConnectionGuide.values();
        final TextView steps = makeText(ConnectionGuide.AUTO.steps, 13f, TEXT_MUTED, false);
        final Button setup = makeRowBtn("Choose your connection setup", 0xFF112638, 0x664F92CD, null);
        setup.setOnClickListener(v -> {
            java.util.List<PrecisionUi.PickerItem> items = new java.util.ArrayList<>();
            for (int i = 1; i < modes.length; i++) {
                items.add(new PrecisionUi.PickerItem(modes[i].label, "", "", PrecisionUi.ACCENT_CYAN,
                    PrecisionUi.ACCENT_CYAN, false));
            }
            PrecisionUi.showPicker(this, "How do you connect?",
                "Choose a setup for instructions. This won't change your settings.", items, index -> {
                    ConnectionGuide selected = modes[index + 1];
                    choice[0] = selected;
                    setup.setText(selected.label + "  ▾");
                    steps.setText(selected.steps);
                });
        });
        panel.addView(setup, marginBottom(8));
        panel.addView(steps, marginBottom(12));
    }

    // A cached pairing is only configuration. An active audio output is stronger evidence,
    // but absence of a reported output cannot prove that Bluetooth is disconnected.
    private boolean hasCarAudioOutput(String address) {
        if (address.isEmpty()) return false;
        try {
            android.media.AudioManager audio = getSystemService(android.media.AudioManager.class);
            if (audio != null) for (android.media.AudioDeviceInfo out :
                    audio.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
                int type = out.getType();
                if ((type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
                        && address.equalsIgnoreCase(out.getAddress())) return true;
            }
        } catch (SecurityException ignored) { }
        return false;
    }

    private String doctorPhoneInfo(String btAddr, String btName, java.util.Set<String> ips) {
        String name = btName.isEmpty() ? "Car Bluetooth" : btName;
        String bt = hasCarAudioOutput(btAddr) ? name + " · Bluetooth audio detected"
            : !btAddr.isEmpty() || !btName.isEmpty() ? name + " · Saved, connection unconfirmed"
            : "Bluetooth not linked · Optional for manual connection";
        return bt + "\n" + (ips.isEmpty() ? "No phone Wi-Fi address detected"
            : "Phone IP only · " + TextUtils.join(", ", ips));
    }

    private void openConnectionDoctor() {
        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final String savedIp = receiverHost();
        final int savedPort = parsedPort();
        final String btAddr = sp.getString("car_bt_addr", "");
        final String btName = sp.getString("car_bt_name", "");

        java.util.Set<String> wifiIps = phoneWifiAddresses();
        boolean vpnActive = false;
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        if (cm != null) {
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) vpnActive = true;
            }
        }
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        boolean batteryUnrestricted = pm == null || pm.isIgnoringBatteryOptimizations(getPackageName());

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);

        final ConnectionGuide[] choice = { ConnectionGuide.AUTO };
        addConnectionGuide(panel, choice);
        final boolean hasVpn = vpnActive;
        final TextView phoneInfo = makeText(doctorPhoneInfo(btAddr, btName, wifiIps), 13f, TEXT_MUTED, false);
        panel.addView(phoneInfo, marginBottom(10));

        final TextView reachTitle = makeText("Receiver " + savedIp + ":" + savedPort + "  \u00B7  Checking\u2026", 13f, 0xFF93C5FD, true);
        final TextView reachDetail = makeText("Checking the saved address\u2026", 12f, TEXT_MUTED, false);
        LinearLayout reachCard = new LinearLayout(this);
        reachCard.setOrientation(LinearLayout.VERTICAL);
        reachCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        reachCard.setBackground(makeRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1)));
        reachCard.addView(reachTitle);
        reachCard.addView(reachDetail);
        panel.addView(reachCard, marginBottom(10));

        Button autoFindBtn = makeRowBtn("Auto-Find Vehicle on Wi-Fi / Hotspot", 0xFF0B241A, 0x6610B981, null);
        panel.addView(autoFindBtn, marginBottom(8));
        panel.addView(makeDoctorRow("VPN Check", !vpnActive,
            vpnActive ? "VPN active \u2014 enable Allow Local Network Access if unreachable" : "No active VPN detected"), marginBottom(8));
        panel.addView(makeDoctorRow("Battery Optimization", batteryUnrestricted,
            batteryUnrestricted ? "Unrestricted" : "Restricted \u2014 Android may pause auto-connect"), marginBottom(8));

        if (!batteryUnrestricted) {
            panel.addView(makeRowBtn("Set Battery to Unrestricted", 0xFF33200B, 0x88F59E0B, v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                }
            }), marginBottom(8));
        }

        final Dialog dlg = PrecisionUi.createModal(this, "Connection Doctor",
            "Check the link between your phone and the car while parked.", panel)
            .primary("Done", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, true, null)
            .show();

        final int[] scanSeq = { 0 }; // UI thread only, the initial probe is generation zero
        // Never open another receiver connection during Standby or casting. Older vehicle
        // versions can drop the active phone when a second socket opens.
        final boolean serviceRunning = CastService.isRunning;
        new Thread(() -> {
            final boolean discovery = serviceRunning || CastService.isRunning;
            String reply = null;
            boolean portOpen = false;
            try {
                if (discovery) {
                    reply = CastService.discoverVehicleIp(this);
                } else if (validReceiver(savedIp) && !wifiIps.contains(savedIp)) {
                    try (java.net.Socket s = CastService.connectOverLocalWifi(this, savedIp, savedPort)) {
                        portOpen = s.isConnected();
                    }
                }
            } catch (Exception ignored) { }
            final String found = reply;
            final boolean reachable = portOpen;
            runOnUiThread(() -> {
                if (!dlg.isShowing() || isDestroyed() || scanSeq[0] != 0) return;
                if (found != null && validReceiver(found) && !wifiIps.contains(found)) {
                    reachTitle.setText("Hackura replied at " + found);
                    reachTitle.setTextColor(0xFF4ADE80);
                    reachDetail.setText(found.equals(savedIp) && savedPort == 5299
                        ? "The car answered discovery. Your saved address matches."
                        : "Saved address differs. Tap Auto-Find to scan and save.");
                } else if (reachable) {
                    reachTitle.setText("Port open · " + savedIp + ":" + savedPort);
                    reachTitle.setTextColor(0xFF93C5FD);
                    reachDetail.setText("Tap Auto-Find to check for a Hackura reply.");
                } else {
                    reachTitle.setText(discovery ? "No discovery reply" : "Receiver not confirmed");
                    reachTitle.setTextColor(0xFFFBBF24);
                    reachDetail.setText(discovery
                        ? "Discovery may be blocked even if Standby works. Check the car’s IP before changing networks."
                        : choice[0].failure(false, !wifiIps.isEmpty(), hasVpn));
                }
            });
        }, "Hackura-DoctorProbe").start();

        autoFindBtn.setOnClickListener(v -> {
            autoFindBtn.setEnabled(false);
            autoFindBtn.setText("Scanning network\u2026");
            reachTitle.setText("Looking for Hackura…");
            reachTitle.setTextColor(0xFF93C5FD);
            reachDetail.setText("Checking Wi-Fi and hotspot interfaces.");
            final int seq = ++scanSeq[0];
            new Thread(() -> {
                String result;
                try { result = CastService.discoverVehicleIp(this); }
                catch (RuntimeException networkChanged) { result = null; }
                final String found = result;
                runOnUiThread(() -> {
                    if (!dlg.isShowing() || isDestroyed() || seq != scanSeq[0]) return;
                    java.util.Set<String> currentIps = phoneWifiAddresses();
                    phoneInfo.setText(doctorPhoneInfo(btAddr, btName, currentIps));
                    autoFindBtn.setEnabled(true);
                    if (found != null && validReceiver(found) && !currentIps.contains(found)) {
                        sp.edit().putString("host", found).putInt("port", 5299).apply();
                        if (netHostInput != null) netHostInput.setText(found);
                        if (networkSummaryView != null) networkSummaryView.setText(found + ":5299  \u00B7  Auto-saved");
                        autoFindBtn.setText("Found & Saved: " + found);
                        reachTitle.setText("\u2713  Found at " + found + ":5299");
                        reachTitle.setTextColor(0xFF4ADE80);
                        reachDetail.setText("Saved new IP " + found + ":5299 automatically.");
                    } else {
                        autoFindBtn.setText("Nothing found \u2014 Retry Scan");
                        reachTitle.setText("No discovery reply");
                        reachTitle.setTextColor(0xFFFBBF24);
                        reachDetail.setText(choice[0].failure(true, !currentIps.isEmpty(), hasVpn));
                    }
                });
            }, "Hackura-DoctorFind").start();
        });
    }

    private View makeDoctorRow(String label, boolean ok, String detail) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(makeRounded(BG_INPUT, dp(12), ok ? 0x4410B981 : 0x66F59E0B, dp(1)));
        row.addView(makeText((ok ? "\u2713  " : "!  ") + label, 13f, ok ? 0xFF4ADE80 : 0xFFFBBF24, true));
        row.addView(makeText(detail, 12f, 0xFFCBD5E1, false));
        return row;
    }

    private static boolean validReceiver(String ip) {
        String[] parts = ip.split("[.]", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
        }
        int first = Integer.parseInt(parts[0]);
        return first > 0 && first != 127 && first < 224;
    }

    private static boolean receiverReply(String data, int port) {
        String[] parts = data.split("[|]", -1);
        return port == 5298 && parts.length == 4 && "HKMR_HERE".equals(parts[0])
                && validReceiver(parts[1]) && "5299".equals(parts[2])
                && parts[3].matches("[a-zA-Z0-9 _.-]{1,48}");
    }

    private String discoverReceiver() {
        byte[] query;
        try { query = "HKMR_DISCOVER|2".getBytes("UTF-8"); } catch (Exception e) { return null; }
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        if (cm != null) {
            for (android.net.Network network : cm.getAllNetworks()) {
                android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                if (caps == null || !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue;
                try (java.net.DatagramSocket socket = new java.net.DatagramSocket()) {
                    network.bindSocket(socket);
                    socket.setBroadcast(true);
                    socket.setSoTimeout(1200);
                    socket.send(new java.net.DatagramPacket(query, query.length,
                        java.net.InetAddress.getByName("255.255.255.255"), 5298));
                    android.net.LinkProperties lp = cm.getLinkProperties(network);
                    if (lp != null) {
                        for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                            java.net.InetAddress bcast = broadcastFor(la.getAddress(), la.getPrefixLength());
                            if (bcast != null) {
                                try { socket.send(new java.net.DatagramPacket(query, query.length, bcast, 5298)); }
                                catch (Exception ignored) { }
                            }
                        }
                    }
                    java.net.DatagramPacket reply = new java.net.DatagramPacket(new byte[256], 256);
                    socket.receive(reply);
                    String data = new String(reply.getData(), 0, reply.getLength(), "UTF-8");
                    if (receiverReply(data, reply.getPort()) && reply.getAddress() instanceof java.net.Inet4Address)
                        return reply.getAddress().getHostAddress();
                } catch (Exception ignored) { }
            }
        }
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifaces = java.net.NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                java.net.NetworkInterface ni = ifaces.nextElement();
                String n = ni.getName();
                if (!(n.startsWith("wlan") || n.startsWith("p2p") || n.startsWith("swlan") || n.startsWith("ap"))
                        || !ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    if (!(ia.getAddress() instanceof java.net.Inet4Address)) continue;
                    try (java.net.DatagramSocket socket = new java.net.DatagramSocket(new java.net.InetSocketAddress(ia.getAddress(), 0))) {
                        socket.setBroadcast(true);
                        socket.setSoTimeout(900);
                        java.net.InetAddress bcast = ia.getBroadcast();
                        if (bcast != null) socket.send(new java.net.DatagramPacket(query, query.length, bcast, 5298));
                        if (ia.getAddress().getHostAddress().startsWith("192.168.49.")) {
                            socket.send(new java.net.DatagramPacket(query, query.length,
                                java.net.InetAddress.getByName("192.168.49.1"), 5298));
                        }
                        java.net.DatagramPacket reply = new java.net.DatagramPacket(new byte[256], 256);
                        socket.receive(reply);
                        String data = new String(reply.getData(), 0, reply.getLength(), "UTF-8");
                        if (receiverReply(data, reply.getPort()) && reply.getAddress() instanceof java.net.Inet4Address)
                            return reply.getAddress().getHostAddress();
                    } catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static java.net.InetAddress broadcastFor(java.net.InetAddress addr, int prefixLen) {
        if (!(addr instanceof java.net.Inet4Address) || prefixLen < 8 || prefixLen > 30) return null;
        try {
            byte[] ip = addr.getAddress();
            int mask = 0xffffffff << (32 - prefixLen);
            int ipInt = ((ip[0] & 0xff) << 24) | ((ip[1] & 0xff) << 16) | ((ip[2] & 0xff) << 8) | (ip[3] & 0xff);
            int bcast = (ipInt & mask) | (~mask);
            return java.net.InetAddress.getByAddress(new byte[] {
                (byte) ((bcast >>> 24) & 0xff), (byte) ((bcast >>> 16) & 0xff),
                (byte) ((bcast >>> 8) & 0xff), (byte) (bcast & 0xff)
            });
        } catch (Exception e) {
            return null;
        }
    }

    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    // =========================================================================
    // Contextual Smart Updates & Developer Sideload Guard
    // =========================================================================

    /** Two-step confirmation inside Settings -> Advanced so regular drivers never sideload unreleased APKs by mistake. */
    private void confirmDeveloperVehicleApk(final Dialog parentSettingsDialog) {
        PrecisionUi.showConfirm(
            this,
            "Developer / Tester Vehicle APK",
            "For normal updates, always use the official GitHub update button on the Drive tab.\n\n"
                + "Only use manual APK sideload if a developer sent you a signed pre-release vehicle .apk to test. "
                + "The car will still verify the signing certificate, SHA-256, and version before installing.",
            "Select Signed .apk\u2026", false,
            v -> {
                if (parentSettingsDialog != null && parentSettingsDialog.isShowing()) parentSettingsDialog.dismiss();
                pickVehicleOtaApk();
            },
            null, null);
    }

    private void onGithubVehicleOta() {
        if (!CastService.isRunning || CastService.activeMode != CastService.MODE_STANDBY) {
            showInfoDialog("Connect to Vehicle First",
                "Connect Hackura Launcher in Hands-Free Standby over Wi-Fi, then tap Download & Update Vehicle.\n\n"
                    + "Tip: If Hackura Wireless AA is ON in your car, tap 'Pause Wireless AA' under Cockpit Menu \u2192 System \u2192 Updates so your car can connect to your phone\u2019s hotspot.");
            return;
        }
        AppUpdater.VehicleRelease rel = AppUpdater.cachedVehicle(this);
        if (rel == null) {
            AppUpdater.check(this, true);
            return;
        }
        AppUpdater.downloadAndSendVehicle(this, rel);
    }

    private void pickVehicleOtaApk() {
        if (!CastService.isRunning || CastService.activeMode != CastService.MODE_STANDBY) {
            showInfoDialog("Connect to Vehicle First",
                "Connect Hackura Launcher in Hands-Free Standby over Wi-Fi, then select your signed vehicle update .apk.");
            return;
        }
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "application/vnd.android.package-archive", "application/octet-stream" });
        try {
            startActivityForResult(pick, REQ_PICK_VEHICLE_OTA);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open file picker: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void stageAndSendVehicleOta(final Uri uri) {
        CastService.otaStatus = "Reading selected APK\u2026";
        paintUpdate();
        new Thread(() -> {
            java.io.File out = new java.io.File(getCacheDir(), "vehicle-ota.apk");
            try (java.io.InputStream in = getContentResolver().openInputStream(uri);
                 java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                if (in == null) throw new java.io.IOException("Cannot open selected file");
                byte[] buf = new byte[32768];
                long total = 0L;
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > VehicleOtaSender.MAX_APK_BYTES) throw new java.io.IOException("APK exceeds 64 MB limit");
                    fos.write(buf, 0, n);
                }
                Intent svc = new Intent(MainActivity.this, CastService.class)
                    .setAction(CastService.ACTION_SEND_VEHICLE_OTA)
                    .putExtra(CastService.EXTRA_OTA_PATH, out.getAbsolutePath());
                startService(svc);
            } catch (Exception e) {
                CastService.otaStatus = "Could not read APK: " + e.getMessage();
                runOnUiThread(this::paintUpdate);
            }
        }, "Hackura-StageOta").start();
    }

    private void paintUpdate() {
        if (updateCardRef == null || isDestroyed()) return;
        int car = carVersion();
        AppUpdater.VehicleRelease vRel = AppUpdater.cachedVehicle(this);
        int availCar = Math.max(AppUpdater.latestVehicle(this), vRel != null ? vRel.mirrorVersion : 0);
        String availPhone = AppUpdater.available != null ? AppUpdater.available.version : "";
        String instPhone = AppUpdater.installed(this);

        PhoneUiPolicy.UpdatePlan plan = PhoneUiPolicy.evaluateUpdates(
            instPhone, availPhone, car, availCar, vRel != null && car > 0 && vRel.mirrorVersion > car);

        showVehicleNoticeOnce();

        boolean otaHasStatus = CastService.otaStatus != null && !CastService.otaStatus.isEmpty();
        boolean showExpanded = !plan.compact || AppUpdater.busy || CastService.otaBusy || otaHasStatus;

        if (driveUpdateDot != null) {
            driveUpdateDot.setVisibility(!plan.compact ? View.VISIBLE : View.GONE);
        }

        View expandedView = updateCardRef.findViewWithTag("expanded_update");
        if (updateCompactRow != null) updateCompactRow.setVisibility(showExpanded ? View.GONE : View.VISIBLE);
        if (expandedView != null) expandedView.setVisibility(showExpanded ? View.VISIBLE : View.GONE);

        String carText = car == 0 ? "connect to check" : ("mirror" + car);
        if (updateCompactText != null) {
            String compactLine = "\u2713  Up to date  \u00B7  Phone v" + instPhone + "  \u00B7  Car " + carText;
            if (AppUpdater.status != null && !AppUpdater.status.isEmpty() && !AppUpdater.status.contains("up to date")) {
                compactLine = AppUpdater.status;
            }
            updateCompactText.setText(compactLine);
        }
        if (settingsUpdateSummary != null) {
            settingsUpdateSummary.setText("Phone v" + instPhone + "  \u00B7  Vehicle " + carText
                + (AppUpdater.status.isEmpty() ? "" : ("\n" + AppUpdater.status)));
        }

        if (!showExpanded) return;

        // Style badge & primary/secondary CTAs strictly by contextual hierarchy
        int badgeFill = plan.phonePrimary ? 0x2E2563EB : (plan.vehiclePrimary ? 0x2E10B981 : 0x22FFFFFF);
        int badgeTextColor = plan.phonePrimary ? 0xFF93C5FD : (plan.vehiclePrimary ? 0xFF6EE7B7 : 0xFFCBD5E1);
        updateBadgeView.setText(plan.badge);
        updateBadgeView.setTextColor(badgeTextColor);
        updateBadgeView.setBackground(makeRounded(badgeFill, dp(6), 0, 0));

        updateHeadlineView.setText(plan.headline);
        String detailText = plan.detail;
        if (AppUpdater.status != null && !AppUpdater.status.isEmpty()) {
            detailText = detailText + "\n" + AppUpdater.status;
        }
        updateDetailView.setText(detailText);

        if (plan.mode == PhoneUiPolicy.UPDATE_BOTH || plan.mode == PhoneUiPolicy.UPDATE_PHONE_ONLY) {
            // Phone update is ALWAYS the dominant Primary CTA (Step 1)
            updatePrimaryBtn.setVisibility(View.VISIBLE);
            updatePrimaryBtn.setEnabled(!AppUpdater.busy);
            updatePrimaryBtn.setAlpha(AppUpdater.busy ? 0.65f : 1f);
            updatePrimaryBtn.setBackground(PrecisionUi.rippleRounded(PrecisionUi.ACCENT_BLUE, dp(13), 0x6693C5FD, dp(1), 0x30FFFFFF));
            updatePrimaryBtn.setText(AppUpdater.busy
                ? (!AppUpdater.busyLabel.isEmpty() ? AppUpdater.busyLabel : "Preparing update\u2026")
                : plan.primaryAction);
            updatePrimaryBtn.setOnClickListener(v -> AppUpdater.install(this));

            if (plan.mode == PhoneUiPolicy.UPDATE_BOTH && plan.showVehicleOtaBtn) {
                updateSecondaryBtn.setVisibility(View.VISIBLE);
                updateSecondaryBtn.setEnabled(!CastService.otaBusy && !AppUpdater.busy);
                updateSecondaryBtn.setText(CastService.otaBusy
                    ? "Sending Vehicle OTA over Wi-Fi\u2026"
                    : "Step 2: Send Vehicle mirror" + availCar + " (after phone update)");
                updateSecondaryBtn.setOnClickListener(v -> onGithubVehicleOta());
            } else {
                updateSecondaryBtn.setVisibility(View.GONE);
            }
        } else if (plan.mode == PhoneUiPolicy.UPDATE_VEHICLE_ONLY) {
            // Vehicle Wi-Fi OTA is the dominant Primary CTA
            updatePrimaryBtn.setVisibility(View.VISIBLE);
            updatePrimaryBtn.setEnabled(!CastService.otaBusy);
            updatePrimaryBtn.setAlpha(CastService.otaBusy ? 0.65f : 1f);
            updatePrimaryBtn.setBackground(PrecisionUi.rippleRounded(0xFF15803D, dp(13), 0x7786EFAC, dp(1), 0x30FFFFFF));
            updatePrimaryBtn.setText(CastService.otaBusy
                ? "Sending Vehicle mirror" + availCar + " over Wi-Fi\u2026"
                : plan.primaryAction);
            updatePrimaryBtn.setOnClickListener(v -> onGithubVehicleOta());
            updateSecondaryBtn.setVisibility(View.GONE);
        } else {
            // Busy checking or showing OTA transfer feedback
            updatePrimaryBtn.setVisibility(View.VISIBLE);
            updatePrimaryBtn.setEnabled(!AppUpdater.busy);
            updatePrimaryBtn.setAlpha(AppUpdater.busy ? 0.65f : 1f);
            updatePrimaryBtn.setBackground(PrecisionUi.rippleRounded(PrecisionUi.BG_SURFACE, dp(13), BORDER_SUBTLE, dp(1), 0x26FFFFFF));
            updatePrimaryBtn.setText(AppUpdater.busy
                ? (!AppUpdater.busyLabel.isEmpty() ? AppUpdater.busyLabel : "Checking\u2026")
                : "Check for updates");
            updatePrimaryBtn.setOnClickListener(v -> AppUpdater.check(this, true));
            updateSecondaryBtn.setVisibility(View.GONE);
        }

        if (plan.secondaryNote != null && !plan.secondaryNote.isEmpty()) {
            updateNoteView.setText(plan.secondaryNote);
            updateNoteView.setVisibility(View.VISIBLE);
        } else {
            updateNoteView.setVisibility(View.GONE);
        }

        if (otaHasStatus) {
            otaStatusLabel.setText(CastService.otaStatus);
            otaStatusLabel.setVisibility(View.VISIBLE);
        } else {
            otaStatusLabel.setVisibility(View.GONE);
        }
        refreshVehicleDiagUi();
    }

    private Button communityButton;
    private TextView communityStatus;

    private void refreshCommunity() {
        if (communityButton==null) return;
        communityStatus.setText(CommunityClient.summary(this));
        communityButton.setText(CommunityClient.deleting(this)?"Retry deletion":
            CommunityClient.enabled(this)?(CommunityClient.asked(this)?"Manage sharing":"See what's new in reports"):CommunityClient.retained(this)?"Turn on or delete reports":"Share diagnostics");
    }

    private void manageCommunity() {
        Runnable refresh=()->runOnUiThread(()->{
            if (!isFinishing() && !isDestroyed()) {
                refreshCommunity();
                communityButton.setEnabled(true);
            }
        });
        if (CommunityClient.deleting(this)) {
            CommunityClient.stop(this,true,refresh);
            refreshCommunity();
            return;
        }
        if (CommunityClient.enabled(this)) {
            if (CommunityClient.asked(this)) showCommunityManage(refresh); else showCommunityChoice(refresh);
            return;
        }
        if (CommunityClient.retained(this)) {
            new android.app.AlertDialog.Builder(this).setTitle("Sharing is off")
                .setMessage("Delete your previous reports, or turn sharing on again.")
                .setPositiveButton("Turn on",(d,w)->showCommunityConsent(refresh))
                .setNeutralButton("Delete reports",(d,w)->{CommunityClient.stop(this,true,refresh);refreshCommunity();})
                .setNegativeButton("Cancel",null).show();
            return;
        }
        showCommunityConsent(refresh);
    }

    private LinearLayout communityBox(String heading, String text, int accent) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        box.setBackground(PrecisionUi.rounded(PrecisionUi.BG_SURFACE, dp(14), accent, dp(1)));
        box.addView(makeText(heading, 14f, PrecisionUi.TEXT_PRIMARY, true), marginBottom(4));
        TextView body = makeText(text, 12.5f, PrecisionUi.TEXT_SECONDARY, false);
        body.setLineSpacing(dp(2), 1f);
        box.addView(body);
        return box;
    }

    /** Off until the person turns it on. Uses the Driver Name already in the app, if there is one. */
    private PrecisionUi.ToggleRow communityNameRow(boolean on) {
        String name = CommunityClient.cleanName(catalogState.driverNames[0]);
        PrecisionUi.ToggleRow row = new PrecisionUi.ToggleRow(this, "Include my name",
            name.isEmpty() ? "Optional. Add a Driver Name in Cockpit first." : "Optional. Sends “" + name + "” with your reports until you turn it off.",
            on && !name.isEmpty(), null);
        row.toggle.setEnabled(!name.isEmpty());
        return row;
    }

    private String communityName(PrecisionUi.ToggleRow row) { return row.isChecked() ? catalogState.driverNames[0] : ""; }

    private static final String COMMUNITY_BASIC = "Vehicle app version, processor and memory use, and counts of audio cuts, freezes, crashes, USB and network events.";
    private static final String COMMUNITY_MORE = "Acura model (RDX or TLX), how you connect (cable, adapter or wireless, hotspot or Wi-Fi, Bluetooth), and how long Android Auto, phone video, split screen and the Mini Map were in use.";
    private static final String COMMUNITY_FILES = "Technical logs recorded in your car while your phone is connected: times, processor use, connections, audio cuts and errors. Your phone sends them on its own, usually under 1 MB per hour of driving. App names, addresses and text are removed before anything leaves the car.";
    private static final String COMMUNITY_NEVER = "Never shared: which app, song or video you use, VIN, location, messages or contacts. Reports go to Hackura through Cloudflare and are kept up to 30 days. Stop or delete them anytime.";

    /** People who already share choose once: more detail, or exactly what they share today. Closing it changes nothing. */
    private void showCommunityChoice(Runnable refresh) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        boolean more = CommunityClient.detailed(this);
        box.addView(communityBox("You share now", more ? "Numbers about performance, your Acura model and how you connect." : COMMUNITY_BASIC, PrecisionUi.BORDER_SUBTLE), marginBottom(10));
        box.addView(communityBox("New, only if you accept: automatic logs", COMMUNITY_FILES, PrecisionUi.BORDER_FOCUS), marginBottom(10));
        if (!more) box.addView(communityBox("Also new: your setup", COMMUNITY_MORE, PrecisionUi.BORDER_FOCUS), marginBottom(10));
        PrecisionUi.ToggleRow name = communityNameRow(!CommunityClient.sharedName(this).isEmpty());
        box.addView(name, marginBottom(10));
        box.addView(makeText(COMMUNITY_NEVER, 12f, PrecisionUi.TEXT_SECONDARY, false));
        PrecisionUi.createModal(this, "Help us find problems faster", "Accept once and it works on its own. Nothing changes unless you accept.", box)
            .secondary("Keep as is", v -> { CommunityClient.choose(this, more, false, CommunityClient.sharedName(this)); refreshCommunity(); })
            .primary("Share more", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, true, v -> { CommunityClient.choose(this, true, true, communityName(name)); refreshCommunity(); })
            .show();
    }

    /** Once after updating, and never on top of another message. */
    private void offerCommunityChoice() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (whatsNewShownThisLaunch || carVersion() < 55 || !sp.getBoolean("safety_disclaimer_v1_accepted", false) || sp.getBoolean("community_files_shown", false)
            || !CommunityClient.enabled(this) || CommunityClient.asked(this)) return;
        sp.edit().putBoolean("community_files_shown", true).apply();
        manageCommunity();
    }

    private void showCommunityManage(Runnable refresh) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        String code = CommunityClient.code(this);
        box.addView(communityBox("Your reporter code: " + (code.isEmpty() ? "ready after the next report" : code),
            "Give us this code if you want us to look at your reports.", PrecisionUi.BORDER_FOCUS), marginBottom(10));
        PrecisionUi.ToggleRow more = new PrecisionUi.ToggleRow(this, "Share more detail", COMMUNITY_MORE, CommunityClient.detailed(this), null);
        box.addView(more, marginBottom(10));
        PrecisionUi.ToggleRow files = new PrecisionUi.ToggleRow(this, "Send logs automatically", COMMUNITY_FILES, CommunityClient.files(this), null);
        box.addView(files, marginBottom(10));
        PrecisionUi.ToggleRow name = communityNameRow(!CommunityClient.sharedName(this).isEmpty());
        box.addView(name, marginBottom(10));
        box.addView(makeText(COMMUNITY_NEVER, 12f, PrecisionUi.TEXT_SECONDARY, false), marginBottom(10));
        final Dialog[] dlg = new Dialog[1];
        box.addView(makeRowBtn("Stop & delete my reports", BG_INPUT, 0x66EF4444, v -> {
            CommunityClient.stop(this, true, refresh);
            refreshCommunity();
            if (dlg[0] != null) dlg[0].dismiss();
        }));
        dlg[0] = PrecisionUi.createModal(this, "Community Diagnostics", null, box)
            .secondary("Stop sharing", v -> CommunityClient.stop(this, false, refresh))
            .primary("Save", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, true, v -> { CommunityClient.choose(this, more.isChecked(), files.isChecked(), communityName(name)); refreshCommunity(); })
            .show();
    }

    private void showCommunityConsent(Runnable refresh) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(communityBox("What you share", COMMUNITY_BASIC + "\n\n" + COMMUNITY_MORE, PrecisionUi.BORDER_FOCUS), marginBottom(10));
        PrecisionUi.ToggleRow files = new PrecisionUi.ToggleRow(this, "Send logs automatically", COMMUNITY_FILES, true, null);
        box.addView(files, marginBottom(10));
        PrecisionUi.ToggleRow name = communityNameRow(false);
        box.addView(name, marginBottom(10));
        box.addView(makeText(COMMUNITY_NEVER, 12f, PrecisionUi.TEXT_SECONDARY, false));
        PrecisionUi.createModal(this, "Share diagnostics?", "Accept once and it works on its own while connected to your Acura.", box)
            .secondary("Cancel", null)
            .primary("Accept", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, true, v -> {
                communityButton.setEnabled(false);
                CommunityClient.enroll(this, files.isChecked(), communityName(name), refresh);
                refreshCommunity();
            }).show();
    }

    private void refreshVehicleDiagUi() {
        refreshCommunity();
        if (diagStatusLabel != null) {
            String msg = VehicleDiagClient.busy || !VehicleDiagClient.statusKnown
                ? VehicleDiagClient.statusMessage
                : (VehicleDiagClient.statusMessage != null && !VehicleDiagClient.statusMessage.isEmpty()
                    ? VehicleDiagClient.statusMessage : VehicleDiagClient.formatSummaryLine());
            diagStatusLabel.setText(msg);
        }
        if (diagShareBtn != null) {
            boolean hasZip = VehicleDiagClient.lastExportZip != null && VehicleDiagClient.lastExportZip.isFile();
            diagShareBtn.setAlpha(hasZip ? 1.0f : 0.45f);
        }
    }

    private void sendVehicleDiagCommand(String json) {
        if (!CastService.isRunning) {
            Toast.makeText(this, "Connect Hands-Free Standby to the vehicle over Wi-Fi first.", Toast.LENGTH_LONG).show();
            return;
        }
        VehicleDiagClient.busy = true;
        VehicleDiagClient.statusMessage = "Contacting vehicle over Wi-Fi...";
        refreshVehicleDiagUi();
        Intent i = new Intent(this, CastService.class);
        i.setAction(CastService.ACTION_DIAG_CMD);
        i.putExtra(CastService.EXTRA_DIAG_JSON, json);
        startService(i);
    }

    private void openVehicleDiagDownloadPicker() {
        if (!CastService.isRunning) {
            Toast.makeText(this, "Connect Hands-Free Standby to download vehicle logs.", Toast.LENGTH_LONG).show();
            return;
        }
        final java.util.List<String> labels = new java.util.ArrayList<String>();
        final java.util.List<String> payloads = new java.util.ArrayList<String>();
        labels.add("Latest Session (Recommended)");
        payloads.add("{\"op\":\"download\",\"scope\":\"latest\"}");
        labels.add("All Recorded Sessions (Compressed ZIP)");
        payloads.add("{\"op\":\"download\",\"scope\":\"all\"}");
        for (VehicleDiagClient.IncidentEntry inc : VehicleDiagClient.incidents) {
            labels.add("Incident: " + inc.type + " (" + inc.ts + ")");
            payloads.add("{\"op\":\"download\",\"scope\":\"incident\",\"target\":\"" + inc.id.replace("\"", "") + "\"}");
        }
        for (VehicleDiagClient.SessionEntry sess : VehicleDiagClient.sessions) {
            long kb = Math.max(1L, sess.bytes / 1024L);
            labels.add("Session: " + sess.name + " (" + kb + " KB" + (sess.active ? ", live" : "") + ")");
            payloads.add("{\"op\":\"download\",\"scope\":\"session\",\"target\":\"" + sess.name.replace("\"", "") + "\"}");
        }
        new android.app.AlertDialog.Builder(this)
            .setTitle("Download Vehicle Diagnostics (ZIP)")
            .setItems(labels.toArray(new String[0]), (d, which) -> sendVehicleDiagCommand(payloads.get(which)))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void shareLastVehicleDiagZip() {
        java.io.File zip = VehicleDiagClient.lastExportZip;
        if (zip == null || !zip.isFile()) {
            Toast.makeText(this, "Download a diagnostic ZIP from the vehicle first.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            android.net.Uri uri = DiagExportProvider.uriForExport(zip.getName());
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/zip");
            share.putExtra(Intent.EXTRA_SUBJECT, "Hackura Vehicle Diagnostic Report (" + zip.getName() + ")");
            share.putExtra(Intent.EXTRA_TEXT, "Sanitized Hackura continuous diagnostic recording (" + VehicleDiagClient.formatSummaryLine() + ").");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "Share Vehicle Diagnostic ZIP"));
        } catch (Exception e) {
            Toast.makeText(this, "Share failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void confirmClearVehicleDiagLogs() {
        if (!CastService.isRunning) {
            Toast.makeText(this, "Connect Hands-Free Standby to clear vehicle logs.", Toast.LENGTH_LONG).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
            .setTitle("Clear Vehicle Diagnostic Logs?")
            .setMessage("This permanently removes stored continuous recording segments and incident markers on the Acura head unit. Manual Save Diagnostic Logs files are kept.")
            .setPositiveButton("Clear Logs", (d, w) -> sendVehicleDiagCommand("{\"op\":\"clear\"}"))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private View makeSyncRow(final SharedPreferences prefs) {
        final int step = 20;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(makeRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1)));
        box.setPadding(dp(12), dp(10), dp(12), dp(10));

        final android.widget.SeekBar bar = new android.widget.SeekBar(this);
        bar.setMax(FrameDelay.MAX_MS / step);
        bar.setContentDescription("Audio sync");
        bar.setProgressTintList(ColorStateList.valueOf(PrecisionUi.ACCENT_CYAN));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF1E293B));
        bar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        final Runnable show = () -> {
            int ms = bar.getProgress() * step;
            String lbl = ms == 0 ? "OFF" : (ms + " ms");
            if (audioSyncBadge != null) audioSyncBadge.setText(lbl);
        };
        bar.setProgress(prefs.getInt("av_delay", FrameDelay.DEFAULT_MS) / step);
        show.run();
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int value, boolean user) {
                CastService.videoDelayMs = value * step;
                show.run();
                prefs.edit().putInt("av_delay", value * step).apply();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) { }
        });
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Button minusBtn = PrecisionUi.pillButton(this, "\u2212", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, Color.WHITE, 15f, 10, 14, 6, v -> bar.setProgress(bar.getProgress() - 1));
        Button plusBtn = PrecisionUi.pillButton(this, "+", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, Color.WHITE, 15f, 10, 14, 6, v -> bar.setProgress(bar.getProgress() + 1));
        row.addView(minusBtn);
        row.addView(bar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(plusBtn);
        box.addView(makeText("Raise if sound arrives late until lips and voice match.", 11.5f, TEXT_MUTED, false), marginBottom(8));
        box.addView(row);
        return box;
    }

    private void savePrefs() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putInt("res_idx", selectedResIdx)
            .putBoolean("fill", fillCheck.isChecked())
            .putBoolean("audio", audioCheck.isChecked())
            .putBoolean("bg_audio", bgAudioCheck.isChecked())
            .putBoolean("auto_connect", autoConnectCheck.isChecked())
            .apply();
    }

    private void updateUi(boolean running, int mode, String msg) {
        paintUpdate();
        String clean = (msg == null || msg.isEmpty()) ? "Idle" : msg;
        boolean isErr = clean.startsWith("Error");
        if (clean.contains("EHOSTUNREACH") || clean.contains("failed to connect to /"))
            clean = "Receiver unreachable. Tap Diagnostics.";
        if (photoLabel != null) photoLabel.setText(CastService.photoStatus);
        statusView.setText(clean);
        statusDot.setTextColor(running ? 0xFF22C55E : (isErr ? 0xFFEF4444 : 0xFF64748B));
        statusView.setTextColor(running ? 0xFF86EFAC : (isErr ? 0xFFFCA5A5 : 0xFFE2E8F0));
        stopBtn.setVisibility(running ? View.VISIBLE : View.GONE);
        standbyBtn.setVisibility(running && mode == CastService.MODE_STANDBY ? View.GONE : View.VISIBLE);
        browserBtn.setVisibility(running && mode == CastService.MODE_BROWSER ? View.GONE : View.VISIBLE);

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String btName = prefs.getString("car_bt_name", "");
        if (btQuickBtn != null) {
            btQuickBtn.setText(btName.isEmpty() ? "Link Car BT" : ("BT \u00B7 " + btName));
        }
        if (carBtStatusView != null) {
            carBtStatusView.setText(btName.isEmpty()
                ? "Car Bluetooth: not linked"
                : "Linked: " + btName);
        }
        if (a11yStatusView != null) {
            a11yStatusView.setText("Mode 2 Touch Accessibility: " + (HackuraTouchService.isEnabled() ? "ON" : "OFF"));
        }
    }

    // =========================================================================
    // UI Helpers
    // =========================================================================

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(PrecisionUi.cardSurface(this));
        card.setPadding(dp(16), dp(15), dp(16), dp(15));
        return card;
    }

    private GradientDrawable makeRounded(int fill, int radius, int stroke, int strokeW) {
        return PrecisionUi.rounded(fill, radius, stroke, strokeW);
    }

    private TextView makeSectionLabel(String text) {
        TextView tv = makeText(text, 11f, PrecisionUi.TEXT_TERTIARY, true);
        tv.setLetterSpacing(0.11f);
        return tv;
    }

    private Button makePrimaryBtn(String label, int fill, int border, View.OnClickListener l) {
        return PrecisionUi.pillButton(this, label, fill, border, Color.WHITE, 14.5f, 13, 14, 13, l);
    }

    private Button makeRowBtn(String label, int fill, int border, View.OnClickListener l) {
        return PrecisionUi.pillButton(this, label, fill, border, PrecisionUi.TEXT_PRIMARY, 13f, 12, 12, 11, l);
    }

    private Button makeMiniBtn(String label, int fill, View.OnClickListener l) {
        Button b = PrecisionUi.pillButton(this, label, fill, BORDER_SUBTLE, Color.WHITE, 12f, 9, 10, 6, l);
        b.setMinHeight(dp(36));
        b.setMinimumHeight(dp(36));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout.LayoutParams rowBtnParams(int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(leftDp), 0, dp(rightDp), 0);
        return lp;
    }

    private TextView makeText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return tv;
    }

    private EditText makeCompactInput(String value, int inputType) {
        return PrecisionUi.styledInput(this, value, null, inputType, false);
    }

    private LinearLayout.LayoutParams marginBottom(int dpVal) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(dpVal));
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
