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
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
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
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private static final int REQ_MEDIA_PROJECTION = 101;
    private static final int REQ_PERMISSIONS = 102;
    private static final int REQ_VOICE_SEARCH = 104;
    private static final int REQ_VOICE_TYPE = 105;
    private static final int REQ_COMPANION_BT = 106;
    private static final int REQ_PICK_VEHICLE_OTA = 108; // 107 is WallpaperPicker.REQUEST
    private static final String PREFS = "hackura_cast_prefs";

    private static final int BG_PAGE = PrecisionUi.BG_PAGE;
    private static final int BG_CARD = PrecisionUi.BG_CARD;
    private static final int BG_INPUT = PrecisionUi.BG_INPUT;
    private static final int BORDER_SUBTLE = PrecisionUi.BORDER_SUBTLE;
    private static final int TEXT_MUTED = PrecisionUi.TEXT_SECONDARY;

    private AppCatalog.State catalogState;
    private String activeCategory = "ENABLED"; // ENABLED, ALL, Video & Streaming, Music & Radio, Web & Utility


    private EditText searchInput;
    private Button[] resBtns = new Button[3];
    private int selectedResIdx = 0;
    private PrecisionUi.ToggleRow fillCheck;
    private PrecisionUi.ToggleRow audioCheck;
    private PrecisionUi.ToggleRow autoConnectCheck;
    private PrecisionUi.ToggleRow startLauncherCheck;
    private PrecisionUi.ToggleRow bgAudioCheck;
    private TextView statusDot;
    private TextView statusView;
    private TextView photoLabel;
    private WallpaperPicker wallpaper;
    private TextView updateLabel, vehicleLabel, otaStatusLabel;
    private Button vehicleBtn, githubVehicleOtaBtn;
    private boolean resumed;
    private Button updateBtn;
    private TextView carBtStatusView;
    private TextView a11yStatusView;
    private Button standbyBtn;
    private Button browserBtn;
    private Button stopBtn;
    private Button phoneLoginBtn;
    private ScrollView mainScrollView;
    private Button doctorBtnRef;
    private View updateCardRef;
    private View themeCardRef;
    private PhoneCoachOverlay phoneCoachOverlay;
    private boolean whatsNewShownThisLaunch = false;
    private LinearLayout themeRow;
    private LinearLayout catRow;
    private LinearLayout appsListContainer;
    private LinearLayout advancedContent;
    private Button advancedToggleBtn;
    private boolean advancedExpanded = false;
    private int pendingAction = 0; // 1 = browser, 2 = mirror, 3 = standby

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
            win.setNavigationBarColor(BG_PAGE);
        }

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        selectedResIdx = Math.max(0, Math.min(2, prefs.getInt("res_idx", 0)));
        catalogState = AppCatalog.load(this);

        ScrollView scroll = new ScrollView(this);
        mainScrollView = scroll;
        scroll.setBackgroundColor(BG_PAGE);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(42), dp(18), dp(28));
        scroll.addView(root);

        // --- Header ---
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView kicker = makeText("ACURA PRECISION COMPANION", 10.5f, PrecisionUi.ACCENT_CRIMSON, true);
        kicker.setLetterSpacing(0.14f);
        titleCol.addView(kicker);
        titleCol.addView(makeText("Hackura Launcher", 26, PrecisionUi.TEXT_PRIMARY, true));
        header.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView verBadge = makeText("v" + versionName(), 12, 0xFFFF8A9B, true);
        verBadge.setBackground(makeRounded(0xFF220C14, dp(12), 0x77E11D48, dp(1)));
        verBadge.setPadding(dp(12), dp(6), dp(12), dp(6));
        header.addView(verBadge);
        root.addView(header, marginBottom(14));

        // --- Live Status Card ---
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.HORIZONTAL);
        statusCard.setGravity(Gravity.CENTER_VERTICAL);
        statusCard.setBackground(makeRounded(BG_CARD, dp(16), BORDER_SUBTLE, dp(1)));
        statusCard.setPadding(dp(14), dp(13), dp(14), dp(13));
        statusDot = makeText("\u25CF", 12, 0xFF64748B, true);
        statusDot.setPadding(0, 0, dp(10), 0);
        statusView = makeText(CastService.lastStatus, 13.5f, 0xFFE2E8F0, true);
        statusCard.addView(statusDot);
        statusCard.addView(statusView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(statusCard, marginBottom(16));

        // --- Hero Hands-Free Connection Card ---
        LinearLayout heroCard = makeCard();
        heroCard.addView(makeSectionLabel("VEHICLE CONNECTION"), marginBottom(12));

        standbyBtn = makePrimaryBtn("\u25B6   Connect Hands-Free Standby", 0xFF15803D, 0x7786EFAC, new View.OnClickListener() {
            @Override public void onClick(View v) { onStartStandby(); }
        });
        heroCard.addView(standbyBtn, marginBottom(10));

        browserBtn = makePrimaryBtn("Open Car Browser on Vehicle", PrecisionUi.BG_SURFACE, 0x5538BDF8, new View.OnClickListener() {
            @Override public void onClick(View v) { onStartBrowser(); }
        });
        heroCard.addView(browserBtn, marginBottom(10));

        stopBtn = makePrimaryBtn("\u25A0   Disconnect from Vehicle", 0xFFB91C1C, 0x77FCA5A5, new View.OnClickListener() {
            @Override public void onClick(View v) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                startService(new Intent(MainActivity.this, CastService.class).setAction(CastService.ACTION_STOP));
                updateUi(false, CastService.MODE_NONE, "Stopping...");
            }
        });
        heroCard.addView(stopBtn, marginBottom(12));

        autoConnectCheck = new PrecisionUi.ToggleRow(this,
            "Auto-connect on Car Bluetooth",
            "Start Standby automatically when your Acura connects",
            prefs.getBoolean("auto_connect", true),
            checked -> savePrefs());
        heroCard.addView(autoConnectCheck, marginBottom(8));

        bgAudioCheck = new PrecisionUi.ToggleRow(this,
            "Keep audio playing in background",
            "Continue streaming sound when switching away from a car app",
            prefs.getBoolean("bg_audio", true),
            checked -> savePrefs());
        heroCard.addView(bgAudioCheck, marginBottom(8));

        startLauncherCheck = new PrecisionUi.ToggleRow(this,
            "Start in Precision Launcher",
            "Open the cockpit launcher first instead of straight to AA",
            catalogState.startInLauncher,
            checked -> {
                catalogState.startInLauncher = checked;
                saveAndSyncCatalog();
            });
        heroCard.addView(startLauncherCheck, marginBottom(12));
        heroCard.addView(makeSyncRow(prefs), marginBottom(12));

        LinearLayout btRow = new LinearLayout(this);
        btRow.setOrientation(LinearLayout.HORIZONTAL);
        btRow.setGravity(Gravity.CENTER_VERTICAL);
        btRow.setBackground(makeRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1)));
        btRow.setPadding(dp(12), dp(8), dp(8), dp(8));
        carBtStatusView = makeText("", 12, TEXT_MUTED, false);
        Button linkBtBtn = makeRowBtn("Link Car BT", PrecisionUi.BG_SURFACE, 0x5538BDF8, new View.OnClickListener() {
            @Override public void onClick(View v) { linkCarBluetooth(); }
        });
        btRow.addView(carBtStatusView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btRow.addView(linkBtBtn);
        heroCard.addView(btRow, marginBottom(10));
        LinearLayout cfgRow = new LinearLayout(this);
        cfgRow.setOrientation(LinearLayout.HORIZONTAL);
        Button settingsBtn = makeRowBtn("\u2699  Settings & Welcome Car", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, v -> connectionSettings());
        Button doctorBtn = makeRowBtn("Connection Doctor", 0xFF0E1E32, 0x6638BDF8, v -> openConnectionDoctor());
        doctorBtnRef = doctorBtn;
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f);
        sLp.setMargins(0, 0, dp(8), 0);
        cfgRow.addView(settingsBtn, sLp);
        cfgRow.addView(doctorBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f));
        heroCard.addView(cfgRow);
        root.addView(heroCard, marginBottom(16));
        updateCardRef = makeUpdateCard();
        root.addView(updateCardRef, marginBottom(16));

        // --- Launcher Theme Picker Card (placed right under Connection so themes are immediately visible!) ---
        LinearLayout themeCard = makeCard();
        themeCardRef = themeCard;
        themeCard.addView(makeSectionLabel("COCKPIT PERSONALIZATION"), marginBottom(10));
        themeRow = new LinearLayout(this);
        themeRow.setOrientation(LinearLayout.VERTICAL);
        themeCard.addView(themeRow, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        rebuildThemeChips();
        photoLabel=makeText(CastService.photoStatus,13,TEXT_MUTED,false);
        wallpaper=new WallpaperPicker(this,photoLabel);
        themeCard.addView(makeRowBtn("Choose Custom Wallpaper", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, v -> wallpaper.choose()), marginBottom(8));
        themeCard.addView(photoLabel);
        root.addView(themeCard, marginBottom(16));

        // --- Send Search / URL / Voice Card (WIDE input!) ---
        LinearLayout remoteCard = makeCard();
        remoteCard.addView(makeSectionLabel("VOICE & QUICK SEARCH TO CAR"), marginBottom(10));

        searchInput = PrecisionUi.styledInput(this, "",
            "Type or dictate a YouTube search, URL, or page text...",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);
        remoteCard.addView(searchInput, marginBottom(12));

        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        actRow.addView(makeRowBtn("Voice", 0xFF4C1D95, 0x66C4B5FD, new View.OnClickListener() {
            @Override public void onClick(View v) { startPhoneVoice(REQ_VOICE_SEARCH); }
        }), rowBtnParams(0, 5));
        actRow.addView(makeRowBtn("Open / Search", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, new View.OnClickListener() {
            @Override public void onClick(View v) { sendUrlToCar(searchInput.getText().toString()); }
        }), rowBtnParams(3, 3));
        actRow.addView(makeRowBtn("Type in Page", 0xFF115E59, 0x665EEAD4, new View.OnClickListener() {
            @Override public void onClick(View v) { typeTextInCarPage(searchInput.getText().toString()); }
        }), rowBtnParams(5, 0));
        remoteCard.addView(actRow);
        root.addView(remoteCard, marginBottom(16));

        // --- Car Launcher Apps Manager Card (Categories + Order + Custom Apps) ---
        LinearLayout appsCard = makeCard();
        LinearLayout appsHdr = new LinearLayout(this);
        appsHdr.setOrientation(LinearLayout.HORIZONTAL);
        appsHdr.setGravity(Gravity.CENTER_VERTICAL);
        appsHdr.addView(makeSectionLabel("CAR LAUNCHER APPS & ORDER"), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button addAppBtn = makeRowBtn("+ Custom App", 0xFF0E293B, 0x6638BDF8, new View.OnClickListener() {
            @Override public void onClick(View v) { showAddCustomAppDialog(); }
        });
        appsHdr.addView(addAppBtn);
        appsCard.addView(appsHdr, marginBottom(10));

        phoneLoginBtn = makeRowBtn("App Accounts \u00B7 Sign in on Phone", PrecisionUi.BG_SURFACE, 0x5538BDF8, new View.OnClickListener() {
            @Override public void onClick(View v) { showPhoneLoginPicker(); }
        });
        appsCard.addView(phoneLoginBtn, marginBottom(12));
        refreshPhoneLoginBtn();

        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catScroll.addView(catRow);
        appsCard.addView(catScroll, marginBottom(12));

        appsListContainer = new LinearLayout(this);
        appsListContainer.setOrientation(LinearLayout.VERTICAL);
        appsCard.addView(appsListContainer);
        rebuildCategoryTabs();
        rebuildAppsList();
        root.addView(appsCard, marginBottom(16));

        // --- Collapsible Advanced & Native App Fallback (Mode 2) ---
        LinearLayout advCard = makeCard();
        advancedToggleBtn = makeRowBtn("Advanced & Screen Mirror Fallback (Mode 2)  \u25BC", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                advancedExpanded = !advancedExpanded;
                advancedContent.setVisibility(advancedExpanded ? View.VISIBLE : View.GONE);
                advancedToggleBtn.setText("Advanced & Screen Mirror Fallback (Mode 2)  " + (advancedExpanded ? "\u25B2" : "\u25BC"));
            }
        });
        advCard.addView(advancedToggleBtn);

        advancedContent = new LinearLayout(this);
        advancedContent.setOrientation(LinearLayout.VERTICAL);
        advancedContent.setPadding(0, dp(14), 0, 0);
        advancedContent.setVisibility(View.GONE);

        advancedContent.addView(makeText(
            "Use Mode 2 only for native-only phone apps without a web version. "
            + "Mode 2 mirrors your phone screen in landscape.",
            12, TEXT_MUTED, false), marginBottom(12));

        Button mirrorBtn = makePrimaryBtn("Start Landscape Screen Mirror (Mode 2)", PrecisionUi.BG_SURFACE, 0x5538BDF8, new View.OnClickListener() {
            @Override public void onClick(View v) { onStartMirror(); }
        });
        advancedContent.addView(mirrorBtn, marginBottom(10));

        LinearLayout a11yRow = new LinearLayout(this);
        a11yRow.setOrientation(LinearLayout.HORIZONTAL);
        a11yRow.setGravity(Gravity.CENTER_VERTICAL);
        a11yRow.setBackground(makeRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1)));
        a11yRow.setPadding(dp(12), dp(8), dp(8), dp(8));
        a11yStatusView = makeText("", 12, TEXT_MUTED, false);
        Button a11yBtn = makeRowBtn("Accessibility", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        });
        a11yRow.addView(a11yStatusView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        a11yRow.addView(a11yBtn);
        advancedContent.addView(a11yRow, marginBottom(14));

        advancedContent.addView(makeText("Stream Resolution", 12, TEXT_MUTED, true), marginBottom(6));
        LinearLayout resRow = new LinearLayout(this);
        resRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] resNames = new String[] { "1600\u00D7720", "1920\u00D7720", "1280\u00D7720" };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            Button rb = PrecisionUi.pillButton(this, resNames[i], BG_INPUT, BORDER_SUBTLE, TEXT_MUTED, 13, 11, 8, 10,
                v -> { selectedResIdx = idx; refreshResButtons(); savePrefs(); });
            resBtns[i] = rb;
            resRow.addView(rb, rowBtnParams(i == 0 ? 0 : 4, i == 2 ? 0 : 4));
        }
        refreshResButtons();
        advancedContent.addView(resRow, marginBottom(12));

        fillCheck = new PrecisionUi.ToggleRow(this,
            "Fill full vehicle screen width",
            "Scale stream across the 1920\u00D7720 display",
            prefs.getBoolean("fill", true),
            checked -> savePrefs());
        advancedContent.addView(fillCheck, marginBottom(8));

        audioCheck = new PrecisionUi.ToggleRow(this,
            "Mode 2 Direct PCM Audio",
            "Leave OFF when using Android Auto or Bluetooth audio",
            prefs.getBoolean("audio", false),
            checked -> savePrefs());
        advancedContent.addView(audioCheck);

        advCard.addView(advancedContent);
        root.addView(advCard);

        setContentView(scroll);
        updateUi(CastService.isRunning, CastService.activeMode, CastService.lastStatus);
        showSafetyDisclaimerIfNeeded(false);
        showWhatsNewAfterUpdate();
        showCoachTourAfterStartup();
    }

    @Override
    public void onBackPressed() {
        if (phoneCoachOverlay != null) {
            phoneCoachOverlay.skipAllAndClose();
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
        android.view.ViewGroup decor = (android.view.ViewGroup) getWindow().getDecorView();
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
                if (PhoneCoachLogic.ANCHOR_STANDBY.equals(anchorId)) return standbyBtn;
                if (PhoneCoachLogic.ANCHOR_DOCTOR.equals(anchorId)) return doctorBtnRef;
                if (PhoneCoachLogic.ANCHOR_UPDATES.equals(anchorId)) return updateCardRef;
                if (PhoneCoachLogic.ANCHOR_THEMES.equals(anchorId)) return themeCardRef;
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
        android.view.ViewGroup decor = (android.view.ViewGroup) getWindow().getDecorView();
        decor.addView(phoneCoachOverlay, new android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void showTourCategoryPicker() {
        java.util.List<PrecisionUi.PickerItem> items = new java.util.ArrayList<>();
        items.add(new PrecisionUi.PickerItem("Full Tour", "Walk through all recent companion & cockpit features", "ALL", PrecisionUi.ACCENT_AMBER, PrecisionUi.ACCENT_AMBER, true));
        items.add(new PrecisionUi.PickerItem("Smart Connectivity", "Standby auto-connect & Connection Doctor", "2 TIPS", PrecisionUi.ACCENT_CYAN, PrecisionUi.ACCENT_CYAN, false));
        items.add(new PrecisionUi.PickerItem("Smart Updates", "Daily background checks & 1-tap Wi-Fi OTA", "1 TIP", PrecisionUi.ACCENT_EMERALD, PrecisionUi.ACCENT_EMERALD, false));
        items.add(new PrecisionUi.PickerItem("Personalization", "Themes, custom wallpaper & driver profiles", "1 TIP", 0xFFC084FC, 0xFFC084FC, false));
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
            head.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView badge = makeText(h.availabilityBadge(car), 10, needVeh ? 0xFFFDE68A : (h.controlChange ? 0xFFFF8A9B : 0xFFCBD5E1), true);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(makeRounded(needVeh ? 0x2DF59E0B : (h.controlChange ? 0x2DE11D48 : 0x16FFFFFF), dp(6), 0, 0));
            head.addView(badge);
            card.addView(head, marginBottom(6));

            card.addView(makeText(h.summary, 13, 0xFFE2E8F0, false), marginBottom(4));
            card.addView(makeText("How to use: " + h.howTo, 12, TEXT_MUTED, false), marginBottom(8));

            if (h.settingsPath != null && !h.settingsPath.isEmpty()) {
                TextView path = makeText(h.settingsPath.replace("->", "\u2192"), 11, 0xFF93C5FD, true);
                path.setPadding(dp(8), dp(4), dp(8), dp(4));
                path.setBackground(makeRounded(0x16FFFFFF, dp(7), 0, 0));
                card.addView(path, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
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
            fixCard.addView(makeText(sb.toString(), 12, 0xFFCBD5E1, false));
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

    /** Once per vehicle version: the phone is up to date but the vehicle is not. */
    private void showVehicleNoticeOnce() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        int car = carVersion(), latest = AppUpdater.latestVehicle(this);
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
            13, 0xFFE2E8F0, false);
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

    private void rebuildThemeChips() {
        themeRow.removeAllViews();
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);

        for (int i = 0; i < AppCatalog.THEMES.length; i++) {
            final AppCatalog.ThemeOption th = AppCatalog.THEMES[i];
            boolean active = th.id.equals(catalogState.themeId);
            int fill = active ? ((th.accent & 0x00FFFFFF) | 0x44000000) : BG_INPUT;
            Button b = PrecisionUi.pillButton(this, (active ? "\u2713 " : "\u25CF ") + th.label,
                fill, active ? th.accent : BORDER_SUBTLE, active ? Color.WHITE : 0xFFE2E8F0,
                12, 11, 8, 11, v -> {
                    catalogState.themeId = th.id;
                    rebuildThemeChips();
                    saveAndSyncCatalog();
                });
            LinearLayout targetRow = (i < 3) ? row1 : row2;
            targetRow.addView(b, rowBtnParams((i == 0 || i == 3) ? 0 : 4, (i == 2 || i == 4) ? 0 : 4));
        }
        themeRow.addView(row1, marginBottom(8));
        themeRow.addView(row2, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void rebuildCategoryTabs() {
        catRow.removeAllViews();
        String[][] tabs = new String[][] {
            { "ENABLED", "Launcher Order" },
            { "ALL", "All Apps" },
            { AppCatalog.CAT_VIDEO, "Video" },
            { AppCatalog.CAT_MUSIC, "Music" },
            { AppCatalog.CAT_WEB, "Web" }
        };
        for (final String[] tab : tabs) {
            boolean active = tab[0].equals(activeCategory);
            Button b = PrecisionUi.pillButton(this, tab[1],
                active ? PrecisionUi.ACCENT_BLUE : BG_INPUT,
                active ? 0x8893C5FD : BORDER_SUBTLE,
                active ? Color.WHITE : TEXT_MUTED,
                12, 11, 13, 8, v -> {
                    activeCategory = tab[0];
                    rebuildCategoryTabs();
                    rebuildAppsList();
                });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, dp(6), 0);
            catRow.addView(b, lp);
        }
    }

    private void rebuildAppsList() {
        appsListContainer.removeAllViews();
        boolean orderMode = "ENABLED".equals(activeCategory);

        for (int i = 0; i < catalogState.entries.size(); i++) {
            final int idx = i;
            final AppCatalog.AppEntry e = catalogState.entries.get(i);
            if (orderMode && !e.enabled) continue;
            if (!orderMode && !"ALL".equals(activeCategory) && !activeCategory.equals(e.category)) continue;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(makeRounded(BG_INPUT, dp(12), e.enabled ? (0x55000000 | (e.color & 0x00FFFFFF)) : BORDER_SUBTLE, 1));
            row.setPadding(dp(10), dp(8), dp(10), dp(8));

            AppIconView badge = new AppIconView(this, e.id, e.url, e.icon, e.color);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(38), dp(38));
            blp.setMargins(0, 0, dp(10), 0);
            row.addView(badge, blp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.addView(makeText(e.name, 14, Color.WHITE, true));
            boolean signedIn = !AppCatalog.ACTION_ANDROID_AUTO.equals(e.url) && SessionAuth.isSignedIn(this, e.url);
            if (signedIn) {
                LinearLayout subRow = new LinearLayout(this);
                subRow.setOrientation(LinearLayout.HORIZONTAL);
                subRow.setGravity(Gravity.CENTER_VERTICAL);
                subRow.addView(makeText(e.subtitle + "  \u2022  ", 11, TEXT_MUTED, false));
                subRow.addView(makeText("\u2713 Signed in", 11, 0xFF4ADE80, true));
                info.addView(subRow);
            } else {
                info.addView(makeText(e.subtitle + "  \u2022  " + e.category, 11, TEXT_MUTED, false));
            }
            row.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            if (orderMode) {
                row.addView(makeMiniBtn("\u25B2", 0xFF1E293B, new View.OnClickListener() {
                    @Override public void onClick(View v) { moveEnabled(idx, -1); }
                }));
                row.addView(makeMiniBtn("\u25BC", 0xFF1E293B, new View.OnClickListener() {
                    @Override public void onClick(View v) { moveEnabled(idx, 1); }
                }));
                if (!AppCatalog.ACTION_ANDROID_AUTO.equals(e.url)) {
                    row.addView(makeMiniBtn("\u2715", 0xFF7F1D1D, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            e.enabled = false;
                            saveAndSyncCatalog();
                            rebuildAppsList();
                        }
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
                    row.addView(makeMiniBtn("\u2715", 0xFF5C151B, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            catalogState.entries.remove(idx);
                            saveAndSyncCatalog();
                            rebuildAppsList();
                        }
                    }));
                }
            }

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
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
                e.name,
                e.subtitle,
                signed ? "\u2713 Signed in" : "Sign in",
                signed ? 0xFF4ADE80 : PrecisionUi.ACCENT_CYAN,
                e.color,
                signed));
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
                        "Open / Switch",
                        false,
                        v -> openPhoneLogin(picked),
                        "Sign out",
                        v -> {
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

        box.addView(makeText("App name", 12, TEXT_MUTED, true), marginBottom(6));
        final EditText nameEt = PrecisionUi.styledInput(this, "", "e.g. Jellyfin, Home Assistant",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, false);
        box.addView(nameEt, marginBottom(12));

        box.addView(makeText("Website URL", 12, TEXT_MUTED, true), marginBottom(6));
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
                    "Pair your phone with Acura HandsFreeLink in Android Bluetooth settings first, then come back and tap Link Car BT.");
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
            final android.os.Handler main = new android.os.Handler(getMainLooper());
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
            "Open App Settings",
            false,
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

        // Optional Android 12+ CompanionDevice association filtered strictly to this MAC for background wake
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
                active ? PrecisionUi.ACCENT_BLUE : BG_INPUT, dp(11),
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
        IntentFilter f = new IntentFilter(CastService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(stateReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(stateReceiver, f);
        refreshPhoneLoginBtn();
        rebuildAppsList();
        updateUi(CastService.isRunning, CastService.activeMode, CastService.lastStatus);
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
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
            updateUi(true, CastService.ACTION_START_STANDBY.equals(action) ? CastService.MODE_STANDBY : CastService.MODE_BROWSER, "Connecting...");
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
        if(requestCode==WallpaperPicker.REQUEST) {
            if(resultCode==RESULT_OK && data!=null && data.getData()!=null) wallpaper.prepare(data.getData());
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
        updateUi(true, CastService.MODE_MIRROR, "Starting Screen Mirror...");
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

    private void connectionSettings() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);

        // --- Section 1: Launcher Experience (Name & Welcome Car) ---
        panel.addView(makeSectionLabel("DRIVER & WELCOME EXPERIENCE"), marginBottom(8));
        panel.addView(makeText("Your name", 13.5f, PrecisionUi.TEXT_PRIMARY, true), marginBottom(4));
        panel.addView(makeText("Shown in the car greeting while connected. Leave blank to hide.", 12, TEXT_MUTED, false), marginBottom(8));
        final EditText nameInput = makeCompactInput(catalogState.driverNames[0], InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        nameInput.setHint("Your name");
        nameInput.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(18) });
        panel.addView(nameInput, marginBottom(14));

        panel.addView(makeText("Welcome animation style", 13.5f, PrecisionUi.TEXT_PRIMARY, true), marginBottom(4));
        panel.addView(makeText("Precision lasts 3s, Sport 5s. Any touch or button skips it.", 12, TEXT_MUTED, false), marginBottom(8));
        final int[] pickedWelcome = new int[] { catalogState.welcomeAnim };
        final Button[] welcomeBtns = new Button[AppCatalog.WELCOME_LABELS.length];
        LinearLayout welcomeRow = new LinearLayout(this);
        final Runnable paintWelcomeBtns = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < welcomeBtns.length; i++) {
                    boolean active = (i == pickedWelcome[0]);
                    welcomeBtns[i].setTextColor(active ? Color.WHITE : TEXT_MUTED);
                    welcomeBtns[i].setBackground(PrecisionUi.rippleRounded(
                        active ? PrecisionUi.ACCENT_BLUE : BG_INPUT, dp(11),
                        active ? 0x8893C5FD : BORDER_SUBTLE, dp(active ? 2 : 1), 0x26FFFFFF));
                }
            }
        };
        for (int i = 0; i < welcomeBtns.length; i++) {
            final int idx = i;
            Button b = makeRowBtn(AppCatalog.WELCOME_LABELS[i], BG_INPUT, BORDER_SUBTLE, v -> { pickedWelcome[0] = idx; paintWelcomeBtns.run(); });
            b.setPadding(dp(8), dp(10), dp(8), dp(10));
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            welcomeBtns[i] = b;
            welcomeRow.addView(b, rowBtnParams(i == 0 ? 0 : 3, i == 2 ? 0 : 3));
        }
        paintWelcomeBtns.run();
        panel.addView(welcomeRow, marginBottom(14));

        // Modern OEM Paint Swatch Welcome Car Picker (starts vehicle-neutral until driver picks their Acura model & color)
        WelcomeCars.Car currentCar = WelcomeCars.find(this, catalogState.welcomeCar);
        final String[] pickedCar = new String[] { currentCar == null ? WelcomeCars.NEUTRAL_ID : currentCar.id };
        final java.util.List<WelcomeCars.Car> cars = new java.util.ArrayList<WelcomeCars.Car>();
        cars.add(new WelcomeCars.Car(WelcomeCars.NEUTRAL_ID, "Hackura Precision (Vehicle-Neutral)", 0));
        cars.addAll(WelcomeCars.list(this));
        if (!cars.isEmpty()) {
            panel.addView(makeText("Welcome car & OEM color", 13.5f, PrecisionUi.TEXT_PRIMARY, true), marginBottom(8));
            final LinearLayout[] carRows = new LinearLayout[cars.size()];
            final TextView[] carChecks = new TextView[cars.size()];
            final Runnable paintCars = new Runnable() {
                @Override public void run() {
                    for (int i = 0; i < cars.size(); i++) {
                        boolean active = cars.get(i).id.equals(pickedCar[0]);
                        carRows[i].setBackground(PrecisionUi.rippleRounded(
                            active ? 0xFF132036 : BG_INPUT, dp(12),
                            active ? 0xAA38BDF8 : BORDER_SUBTLE, dp(active ? 2 : 1), 0x26FFFFFF));
                        carChecks[i].setText(active ? "\u2713" : "");
                        carChecks[i].setTextColor(active ? PrecisionUi.ACCENT_CYAN : TEXT_MUTED);
                    }
                }
            };
            for (int i = 0; i < cars.size(); i++) {
                final WelcomeCars.Car car = cars.get(i);
                LinearLayout crow = new LinearLayout(this);
                crow.setOrientation(LinearLayout.HORIZONTAL);
                crow.setGravity(Gravity.CENTER_VERTICAL);
                crow.setMinimumHeight(dp(46));
                crow.setPadding(dp(12), dp(9), dp(12), dp(9));
                crow.setClickable(true);

                View swatch = new View(this);
                int swatchColor = car.id.isEmpty() ? PrecisionUi.ACCENT_CYAN : PrecisionUi.paintSwatchForCarId(car.id);
                swatch.setBackground(makeRounded(swatchColor, dp(9), 0x66FFFFFF, dp(1)));
                LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(18), dp(18));
                swLp.rightMargin = dp(12);
                crow.addView(swatch, swLp);

                TextView cname = makeText(car.name, 13, PrecisionUi.TEXT_PRIMARY, true);
                crow.addView(cname, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView chk = makeText("", 15, PrecisionUi.ACCENT_CYAN, true);
                crow.addView(chk);

                crow.setOnClickListener(v -> { pickedCar[0] = car.id; paintCars.run(); });
                carRows[i] = crow;
                carChecks[i] = chk;
                panel.addView(crow, marginBottom(6));
            }
            paintCars.run();
            panel.addView(makeText("Starts vehicle-neutral on first install. Pick your Acura model & color to cache its personalized 3D animation locally on the car (mirror" + WelcomeCars.MIN_VEHICLE + "+).", 11.5f, TEXT_MUTED, false), marginBottom(14));
        }

        panel.addView(makeText("Launcher entrance animation", 13.5f, PrecisionUi.TEXT_PRIMARY, true), marginBottom(8));
        final int[] pickedAnim = new int[] { Math.max(0, Math.min(AppCatalog.ENTRANCE_LABELS.length - 1, catalogState.entranceAnim)) };
        final Button[] animBtns = new Button[AppCatalog.ENTRANCE_LABELS.length];
        LinearLayout animRow1 = new LinearLayout(this);
        animRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout animRow2 = new LinearLayout(this);
        animRow2.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < AppCatalog.ENTRANCE_LABELS.length; i++) {
            Button b = makeRowBtn(AppCatalog.ENTRANCE_LABELS[i], BG_INPUT, BORDER_SUBTLE, null);
            b.setPadding(dp(8), dp(10), dp(8), dp(10));
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            animBtns[i] = b;
            LinearLayout targetRow = (i < 3) ? animRow1 : animRow2;
            int col = i % 3;
            targetRow.addView(b, rowBtnParams(col == 0 ? 0 : 3, col == 2 ? 0 : 3));
        }
        final Runnable paintAnimBtns = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < animBtns.length; i++) {
                    boolean active = (i == pickedAnim[0]);
                    animBtns[i].setTextColor(active ? Color.WHITE : TEXT_MUTED);
                    animBtns[i].setBackground(PrecisionUi.rippleRounded(
                        active ? PrecisionUi.ACCENT_BLUE : BG_INPUT, dp(11),
                        active ? 0x8893C5FD : BORDER_SUBTLE, dp(active ? 2 : 1), 0x26FFFFFF));
                }
            }
        };
        for (int i = 0; i < animBtns.length; i++) {
            final int idx = i;
            animBtns[i].setOnClickListener(v -> { pickedAnim[0] = idx; paintAnimBtns.run(); });
        }
        paintAnimBtns.run();
        panel.addView(animRow1, marginBottom(6));
        panel.addView(animRow2, marginBottom(16));

        View sep = new View(this);
        sep.setBackgroundColor(BORDER_SUBTLE);
        panel.addView(sep, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
        panel.addView(new View(this), new LinearLayout.LayoutParams(1, dp(14)));

        // --- Section 2: Vehicle Receiver Connection ---
        panel.addView(makeSectionLabel("VEHICLE RECEIVER NETWORK"), marginBottom(8));
        panel.addView(makeText("Use the car IP from Cockpit Menu. IP changes apply on next connection.", 12, TEXT_MUTED, false), marginBottom(10));
        java.util.Set<String> local = phoneWifiAddresses();
        panel.addView(makeText(local.isEmpty() ? "No phone Wi-Fi IPv4 detected"
            : "Phone Wi-Fi \u00B7 " + android.text.TextUtils.join(", ", local), 12, PrecisionUi.ACCENT_CYAN, true), marginBottom(10));
        panel.addView(makeText("Receiver IPv4", 12, TEXT_MUTED, true), marginBottom(4));
        EditText host = makeCompactInput(receiverHost(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        panel.addView(host, marginBottom(10));
        panel.addView(makeText("TCP port", 12, TEXT_MUTED, true), marginBottom(4));
        EditText port = makeCompactInput(String.valueOf(parsedPort()), InputType.TYPE_CLASS_NUMBER);
        panel.addView(port, marginBottom(12));
        Button find = makeRowBtn("Find Vehicle on Wi-Fi", PrecisionUi.BG_SURFACE, 0x5538BDF8, null);
        panel.addView(find, marginBottom(10));
        panel.addView(makeRowBtn("Safety & Liability Notice", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, v -> showSafetyDisclaimerIfNeeded(true)), marginBottom(14));

        // --- Section 3: Instant Release Push Notifications (Optional FCM + 2h Polling Fallback) ---
        View sepPush = new View(this);
        sepPush.setBackgroundColor(BORDER_SUBTLE);
        panel.addView(sepPush, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
        panel.addView(new View(this), new LinearLayout.LayoutParams(1, dp(12)));
        panel.addView(makeSectionLabel("UPDATES & NOTIFICATIONS"), marginBottom(8));
        final boolean[] pushEnabled = new boolean[] { FcmPushManager.isPushEnabled(this) };
        LinearLayout pushRow = new LinearLayout(this);
        pushRow.setOrientation(LinearLayout.HORIZONTAL);
        pushRow.setGravity(Gravity.CENTER_VERTICAL);
        pushRow.setPadding(dp(12), dp(10), dp(12), dp(10));
        pushRow.setClickable(true);
        LinearLayout pushTextCol = new LinearLayout(this);
        pushTextCol.setOrientation(LinearLayout.VERTICAL);
        pushTextCol.addView(makeText("Instant release push alerts", 13.5f, PrecisionUi.TEXT_PRIMARY, true));
        pushTextCol.addView(makeText(
            FcmPushManager.isConfigured(this)
                ? "Notify immediately when an official release ships (2h background check stays as fallback)."
                : "Using 2h background OTA checks (push not configured in this local build).",
            11.5f, TEXT_MUTED, false));
        pushRow.addView(pushTextCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final TextView pushPill = makeText("", 12, Color.WHITE, true);
        pushPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ppLp.leftMargin = dp(10);
        pushRow.addView(pushPill, ppLp);
        final Runnable paintPushToggle = new Runnable() {
            @Override public void run() {
                boolean on = pushEnabled[0];
                pushRow.setBackground(PrecisionUi.rippleRounded(
                    on ? 0xFF132036 : BG_INPUT, dp(12),
                    on ? 0xAA38BDF8 : BORDER_SUBTLE, dp(1), 0x26FFFFFF));
                pushPill.setText(on ? "ON" : "OFF");
                pushPill.setTextColor(on ? Color.WHITE : TEXT_MUTED);
                pushPill.setBackground(makeRounded(on ? PrecisionUi.ACCENT_BLUE : 0xFF1F2937, dp(10), 0, 0));
            }
        };
        pushRow.setOnClickListener(v -> { pushEnabled[0] = !pushEnabled[0]; paintPushToggle.run(); });
        paintPushToggle.run();
        panel.addView(pushRow, marginBottom(14));

        // --- Section 4: Developer / Tester Tools ---
        View sepDev = new View(this);
        sepDev.setBackgroundColor(BORDER_SUBTLE);
        panel.addView(sepDev, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
        panel.addView(new View(this), new LinearLayout.LayoutParams(1, dp(12)));
        panel.addView(makeSectionLabel("ADVANCED \u00B7 DEVELOPER / TESTER"), marginBottom(8));
        Button devOtaBtn = makeRowBtn("Manual Vehicle APK Sideload (Testers Only)", BG_INPUT, BORDER_SUBTLE, null);
        panel.addView(devOtaBtn, marginBottom(4));

        final Dialog[] dlgHolder = new Dialog[1];
        PrecisionUi.ModalBuilder mb = PrecisionUi.createModal(this, "Hackura Settings",
            "Personalization, welcome car, and vehicle receiver IP.", panel)
            .neutral("Defaults", false, v -> {
                host.setText("192.168.49.1");
                port.setText("5299");
                pickedAnim[0] = 2;
                paintAnimBtns.run();
                pickedWelcome[0] = 1;
                paintWelcomeBtns.run();
                nameInput.setText("");
            })
            .secondary("Cancel", null)
            .primary("Save", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, false, v -> {
                String ip = host.getText().toString().trim().replace(',', '.');
                if (phoneWifiAddresses().contains(ip)) {
                    host.setError("This is your phone. Use the IP shown in the vehicle Cockpit Menu."); return;
                }
                if (!validReceiver(ip)) {
                    host.setError("Enter a valid receiver IPv4 address"); return;
                }
                int n;
                try { n = Integer.parseInt(port.getText().toString()); } catch (NumberFormatException e) { n = 0; }
                if (n < 1 || n > 65535) { port.setError("Enter 1\u201365535"); return; }
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("host", ip).putInt("port", n).apply();
                catalogState.driverNames[0] = nameInput.getText().toString().trim();
                catalogState.driverNames[1] = catalogState.driverNames[2] = "";
                catalogState.entranceAnim = pickedAnim[0];
                catalogState.welcomeAnim = pickedWelcome[0];
                catalogState.welcomeCar = pickedCar[0];
                FcmPushManager.setPushEnabled(this, pushEnabled[0]);
                saveAndSyncCatalog();
                if (dlgHolder[0] != null && dlgHolder[0].isShowing()) dlgHolder[0].dismiss();
                Toast.makeText(this, "Settings saved & synced", Toast.LENGTH_SHORT).show();
            });
        dlgHolder[0] = mb.show();
        devOtaBtn.setOnClickListener(v -> confirmDeveloperVehicleApk(dlgHolder[0]));
        find.setOnClickListener(v -> {
            find.setEnabled(false);
            find.setText("Searching\u2026");
            new Thread(() -> {
                String result;
                try { result = discoverReceiver(); } catch (RuntimeException unavailable) { result = null; }
                final String ip = result;
                runOnUiThread(() -> {
                    if (dlgHolder[0] == null || !dlgHolder[0].isShowing() || isDestroyed()) return;
                    find.setEnabled(true);
                    find.setText(ip == null ? "No vehicle found \u00B7 Retry" : "Found vehicle \u00B7 Verify IP and save");
                    if (ip != null) { host.setText(ip); port.setText("5299"); }
                });
            }, "Hackura-discovery").start();
        });
    }

    /** Interactive Connection Doctor checking BT, Wi-Fi/Hotspot, VPN, vehicle IP/port 5299, battery, and Standby. */
    private void openConnectionDoctor() {
        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final String savedIp = receiverHost();
        final int savedPort = parsedPort();
        final String btMac = sp.getString("car_bt_mac", "");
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

        panel.addView(makeDoctorRow("Car Bluetooth", !btMac.isEmpty() || !btName.isEmpty(),
            (!btMac.isEmpty() || !btName.isEmpty()) ? ("Linked: " + (btName.isEmpty() ? btMac : btName)) : "Not linked yet \u2014 tap Link Car BT for automatic connect"), marginBottom(8));
        panel.addView(makeDoctorRow("Wi-Fi / Hotspot", !wifiIps.isEmpty(),
            !wifiIps.isEmpty() ? ("Local IPv4: " + android.text.TextUtils.join(", ", wifiIps)) : "No active Wi-Fi or Hotspot IPv4 detected"), marginBottom(8));
        panel.addView(makeDoctorRow("VPN Check", !vpnActive,
            vpnActive ? "VPN active \u2014 enable 'Allow Local Network Access' if vehicle is unreachable" : "No VPN interference detected"), marginBottom(8));
        panel.addView(makeDoctorRow("Battery Optimization", batteryUnrestricted,
            batteryUnrestricted ? "Unrestricted (background auto-connect ready)" : "Restricted \u2014 Android may kill auto-connect; tap Fix Battery below"), marginBottom(8));

        final TextView reachTitle = makeText("Vehicle Port " + savedIp + ":" + savedPort + "  \u00B7  Checking\u2026", 13, 0xFF93C5FD, true);
        final TextView reachDetail = makeText("Testing TCP connection to Precision Launcher receiver\u2026", 12, TEXT_MUTED, false);
        LinearLayout reachCard = new LinearLayout(this);
        reachCard.setOrientation(LinearLayout.VERTICAL);
        reachCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        reachCard.setBackground(makeRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1)));
        reachCard.addView(reachTitle);
        reachCard.addView(reachDetail);
        panel.addView(reachCard, marginBottom(10));

        Button autoFindBtn = makeRowBtn("Auto-Find Vehicle on Wi-Fi / Hotspot", 0xFF0B241A, 0x6610B981, null);
        panel.addView(autoFindBtn, marginBottom(8));
        if (!batteryUnrestricted) {
            panel.addView(makeRowBtn("Fix Battery Optimization (Set Unrestricted)", 0xFF33200B, 0x88F59E0B, v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                }
            }), marginBottom(8));
        }

        panel.addView(makeText("Quick checklist: 1) Turn on Mobile Hotspot  2) Connect Acura Wi-Fi to hotspot  3) Disable factory AA for this phone on Acura  4) Tap Connect Standby.", 12, TEXT_MUTED, false));

        final Dialog dlg = PrecisionUi.createModal(this, "Connection Doctor",
            "Live diagnostics for Bluetooth, Hotspot, VPN, and port 5299.", panel)
            .primary("Done", PrecisionUi.ACCENT_BLUE, 0x6693C5FD, true, null)
            .show();

        // Live TCP reachability probe
        new Thread(() -> {
            boolean ok = false;
            String err = "";
            try (java.net.Socket s = new java.net.Socket()) {
                s.connect(new java.net.InetSocketAddress(savedIp, savedPort), 2500);
                ok = true;
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            final boolean reachable = ok;
            final String detail = reachable
                ? "Vehicle receiver responded on " + savedIp + ":" + savedPort + " (ready for Standby & OTA)."
                : "Could not reach " + savedIp + ":" + savedPort + " (" + err + "). Tap Auto-Find if your hotspot IP changed.";
            runOnUiThread(() -> {
                if (!dlg.isShowing() || isDestroyed()) return;
                reachTitle.setText(reachable ? "\u2713  Vehicle Receiver Reachable" : "\u2717  Vehicle Receiver Unreachable");
                reachTitle.setTextColor(reachable ? 0xFF4ADE80 : 0xFFF87171);
                reachDetail.setText(detail);
            });
        }, "Hackura-DoctorProbe").start();

        autoFindBtn.setOnClickListener(v -> {
            autoFindBtn.setEnabled(false);
            autoFindBtn.setText("Scanning Wi-Fi & Hotspot\u2026");
            new Thread(() -> {
                String found = CastService.discoverVehicleIp(this);
                runOnUiThread(() -> {
                    if (!dlg.isShowing() || isDestroyed()) return;
                    autoFindBtn.setEnabled(true);
                    if (found != null) {
                        sp.edit().putString("host", found).putInt("port", 5299).apply();
                        autoFindBtn.setText("Found & Saved: " + found);
                        reachTitle.setText("\u2713  Vehicle Found at " + found);
                        reachTitle.setTextColor(0xFF4ADE80);
                        reachDetail.setText("Saved new IP " + found + ":5299 automatically. Standby will connect to this address.");
                    } else {
                        autoFindBtn.setText("No vehicle found — Retry Scan");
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
        TextView h = makeText((ok ? "\u2713  " : "!  ") + label, 13, ok ? 0xFF4ADE80 : 0xFFFBBF24, true);
        TextView d = makeText(detail, 12, 0xFFCBD5E1, false);
        row.addView(h);
        row.addView(d);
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

    private static boolean receiverReply(String data,int port) {
        String[] parts=data.split("[|]",-1);
        return port==5298 && parts.length==4 && "HKMR_HERE".equals(parts[0])
                && validReceiver(parts[1]) && "5299".equals(parts[2])
                && parts[3].matches("[a-zA-Z0-9 _.-]{1,48}");
    }

    private String discoverReceiver() {
        byte[] query;
        try { query = "HKMR_DISCOVER|2".getBytes("UTF-8"); } catch (Exception e) { return null; }
        // 1. Probe all Android-managed Wi-Fi networks (limited broadcast + directed subnet broadcast)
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
        // 2. Fallback: probe Wi-Fi Direct (p2p*) & Phone Hotspot (swlan*/ap*) interfaces directly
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
                        if (bcast != null) {
                            socket.send(new java.net.DatagramPacket(query, query.length, bcast, 5298));
                        }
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

    /** Delays the picture until it matches the car's sound. Applies while a video plays, without restarting it. */
    /** This app updates itself from GitHub; the vehicle app still needs the laptop. */
    private View makeUpdateCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionLabel("UPDATES & DISCOVERY"), marginBottom(10));
        updateLabel = makeText("", 13, 0xFFCBD5E1, false);
        card.addView(updateLabel, marginBottom(10));
        vehicleLabel = makeText("", 13, 0xFFFBBF24, true);
        card.addView(vehicleLabel, marginBottom(10));
        vehicleBtn = makeRowBtn("What my vehicle is missing", PrecisionUi.BG_SURFACE, 0x66F59E0B,
            v -> showInfoDialog("Update your vehicle", WhatsNew.vehicleNotice(carVersion(), AppUpdater.latestVehicle(this))));
        card.addView(vehicleBtn, marginBottom(8));
        githubVehicleOtaBtn = makeRowBtn("Download & Update Vehicle (GitHub Wi-Fi OTA)", 0xFF0B241A, 0x7710B981, v -> onGithubVehicleOta());
        githubVehicleOtaBtn.setVisibility(View.GONE);
        card.addView(githubVehicleOtaBtn, marginBottom(8));
        otaStatusLabel = makeText("", 12, 0xFF93C5FD, false);
        otaStatusLabel.setVisibility(View.GONE);
        card.addView(otaStatusLabel, marginBottom(8));

        LinearLayout uRow1 = new LinearLayout(this);
        uRow1.setOrientation(LinearLayout.HORIZONTAL);
        updateBtn = makeRowBtn("Check for updates", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, v -> {
            if (AppUpdater.available != null) AppUpdater.install(this); else AppUpdater.check(this, true);
        });
        uRow1.addView(updateBtn, rowBtnParams(0, 4));
        uRow1.addView(makeRowBtn("What\u2019s New", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, v -> showWhatsNewDiscovery("What\u2019s New")), rowBtnParams(4, 0));
        card.addView(uRow1, marginBottom(8));

        LinearLayout uRow2 = new LinearLayout(this);
        uRow2.setOrientation(LinearLayout.HORIZONTAL);
        uRow2.addView(makeRowBtn("Feature Tour", 0xFF1F160A, 0x66F59E0B, v -> showTourCategoryPicker()), rowBtnParams(0, 4));
        uRow2.addView(makeRowBtn("Changelog", BG_INPUT, BORDER_SUBTLE, v -> showEverything()), rowBtnParams(4, 0));
        card.addView(uRow2);
        paintUpdate();
        return card;
    }

    /** Two-step confirmation inside Settings so normal drivers never sideload unreleased vehicle APKs by mistake. */
    private void confirmDeveloperVehicleApk(final Dialog parentSettingsDialog) {
        PrecisionUi.showConfirm(
            this,
            "Developer / Tester Vehicle APK",
            "For normal updates, always use the official GitHub update button on the Updates card.\n\n"
                + "Only use manual APK sideload if a developer sent you a signed pre-release vehicle .apk to test. "
                + "The car will still verify the signing certificate, SHA-256, and version before installing.",
            "Select Signed .apk\u2026",
            false,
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
                    + "Tip: If Hackura Wireless AA is ON in your car, tap 'Pause Wireless AA' under Cockpit Menu \u2192 System \u2192 Updates so your car can connect to your phone's hotspot.");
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
        CastService.otaStatus = "Reading selected APK...";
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
        if (updateLabel == null || isDestroyed()) return;
        int car = carVersion(), latest = AppUpdater.latestVehicle(this);
        boolean behind = WhatsNew.vehicleBehind(car, latest);
        vehicleLabel.setText("Vehicle update available: mirror" + latest + " (Wi-Fi OTA or computer).");
        vehicleLabel.setVisibility(behind ? View.VISIBLE : View.GONE);
        vehicleBtn.setVisibility(behind ? View.VISIBLE : View.GONE);
        showVehicleNoticeOnce();
        String text = "Phone app " + AppUpdater.installed(this) + "  \u00B7  Vehicle " + (car == 0 ? "version not reported yet" : "mirror" + car);
        updateLabel.setText(AppUpdater.status.isEmpty() ? text : text + "\n" + AppUpdater.status);
        updateBtn.setEnabled(!AppUpdater.busy);
        updateBtn.setAlpha(AppUpdater.busy ? 0.65f : 1.0f);
        if (AppUpdater.busy) {
            updateBtn.setText(!AppUpdater.busyLabel.isEmpty() ? AppUpdater.busyLabel : "Working\u2026 please wait");
        } else {
            updateBtn.setText(AppUpdater.available != null ? "Update to " + AppUpdater.available.version : "Check for updates");
        }
        if (githubVehicleOtaBtn != null) {
            AppUpdater.VehicleRelease vRel = AppUpdater.cachedVehicle(this);
            boolean showGh = vRel != null && car > 0 && vRel.mirrorVersion > car;
            githubVehicleOtaBtn.setVisibility(showGh ? View.VISIBLE : View.GONE);
            if (showGh) {
                githubVehicleOtaBtn.setEnabled(!CastService.otaBusy);
                githubVehicleOtaBtn.setText(CastService.otaBusy
                    ? "Updating vehicle over Wi-Fi..."
                    : "Download & Update Vehicle to mirror" + vRel.mirrorVersion + " (Wi-Fi)");
            }
        }
        if (otaStatusLabel != null) {
            boolean showOta = CastService.otaStatus != null && !CastService.otaStatus.isEmpty();
            otaStatusLabel.setText(showOta ? CastService.otaStatus : "");
            otaStatusLabel.setVisibility(showOta ? View.VISIBLE : View.GONE);
        }
    }

    private View makeSyncRow(final SharedPreferences prefs) {
        final int step = 20;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(makeRounded(BG_INPUT, dp(12), BORDER_SUBTLE, dp(1)));
        box.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.addView(makeText("Audio sync", 13.5f, PrecisionUi.TEXT_PRIMARY, true),
            new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final TextView pill = makeText("", 11.5f, PrecisionUi.ACCENT_CYAN, true);
        pill.setPadding(dp(9), dp(3), dp(9), dp(3));
        pill.setBackground(makeRounded(0x2038BDF8, dp(8), 0x5538BDF8, dp(1)));
        hdr.addView(pill);

        final android.widget.SeekBar bar = new android.widget.SeekBar(this);
        bar.setMax(FrameDelay.MAX_MS / step);
        bar.setContentDescription("Audio sync");
        bar.setProgressTintList(ColorStateList.valueOf(PrecisionUi.ACCENT_CYAN));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF1E293B));
        bar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        final Runnable show = () -> pill.setText(bar.getProgress() == 0
            ? "OFF" : (bar.getProgress() * step + " ms"));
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
        Button minusBtn = PrecisionUi.pillButton(this, "\u2212", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, Color.WHITE, 15, 10, 14, 6, v -> bar.setProgress(bar.getProgress() - 1));
        Button plusBtn = PrecisionUi.pillButton(this, "+", PrecisionUi.BG_SURFACE, BORDER_SUBTLE, Color.WHITE, 15, 10, 14, 6, v -> bar.setProgress(bar.getProgress() + 1));
        row.addView(minusBtn);
        row.addView(bar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(plusBtn);
        box.addView(hdr, marginBottom(4));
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
            clean = "Receiver unreachable. Check Wi-Fi and Settings.";
        if(photoLabel!=null) photoLabel.setText(CastService.photoStatus);
        statusView.setText(clean);
        statusDot.setTextColor(running ? 0xFF22C55E : (isErr ? 0xFFEF4444 : 0xFF64748B));
        statusView.setTextColor(running ? 0xFF86EFAC : (isErr ? 0xFFFCA5A5 : 0xFFE2E8F0));
        stopBtn.setVisibility(running ? View.VISIBLE : View.GONE);
        standbyBtn.setVisibility(running && mode == CastService.MODE_STANDBY ? View.GONE : View.VISIBLE);
        browserBtn.setVisibility(running && mode == CastService.MODE_BROWSER ? View.GONE : View.VISIBLE);

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String btName = prefs.getString("car_bt_name", "");
        carBtStatusView.setText(btName.isEmpty()
            ? "Car Bluetooth: not linked (tap Link Car BT once for hands-free wake)"
            : "Linked Car BT: " + btName);
        a11yStatusView.setText("Mode 2 Touch Accessibility: " + (HackuraTouchService.isEnabled() ? "ON" : "OFF"));
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(PrecisionUi.cardSurface(this));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        return card;
    }

    private GradientDrawable makeRounded(int fill, int radius, int stroke, int strokeW) {
        return PrecisionUi.rounded(fill, radius, stroke, strokeW);
    }

    private TextView makeSectionLabel(String text) {
        TextView tv = makeText(text, 11, PrecisionUi.TEXT_TERTIARY, true);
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
        b.setMinHeight(dp(34));
        b.setMinimumHeight(dp(34));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout.LayoutParams rowBtnParams(int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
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
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(dpVal));
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
