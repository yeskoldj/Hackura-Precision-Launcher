package com.ysk.hackuracast;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Full-screen phone sign-in browser inside com.ysk.hackuracast so it shares 100% of the same
 * WebView CookieManager & DOM storage as CarBrowserPresentation on the vehicle display.
 * Shows live Signed-In detection, allows signing out, and keeps all labels in clean English.
 */
public final class PhoneLoginActivity extends Activity {
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_DESKTOP = "desktop";

    private static final String UA_MOBILE =
        "Mozilla/5.0 (Linux; Android 15; SM-F966U) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String UA_DESKTOP =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private WebView webView;
    private TextView urlBar;
    private TextView sessionPill;
    private Button signOutBtn;
    private String appTitle = "App Sign In";
    private String rootUrl = "https://m.youtube.com";
    private boolean detectedSignedIn = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window win = getWindow();
        if (win != null) {
            win.setStatusBarColor(0xFF0A0E17);
            win.setNavigationBarColor(0xFF0A0E17);
        }

        String t = getIntent().getStringExtra(EXTRA_TITLE);
        String u = getIntent().getStringExtra(EXTRA_URL);
        boolean desktop = getIntent().getBooleanExtra(EXTRA_DESKTOP, false);
        if (t != null && !t.trim().isEmpty()) appTitle = t.trim();
        if (u != null && !u.trim().isEmpty()) rootUrl = u.trim();
        detectedSignedIn = SessionAuth.isSignedIn(this, rootUrl);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A0E17);

        // Top bar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xFF131A27);
        int pad = dp(12);
        top.setPadding(pad, dp(40), pad, dp(10));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(appTitle);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nameRow.addView(tvTitle);

        sessionPill = new TextView(this);
        sessionPill.setTypeface(null, Typeface.BOLD);
        sessionPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sessionPill.setPadding(dp(8), dp(2), dp(8), dp(2));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.setMargins(dp(8), 0, 0, 0);
        nameRow.addView(sessionPill, spLp);
        titleCol.addView(nameRow);

        urlBar = new TextView(this);
        urlBar.setText(rootUrl);
        urlBar.setTextColor(0xFF94A3B8);
        urlBar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        urlBar.setSingleLine(true);
        titleCol.addView(urlBar);
        top.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        signOutBtn = new Button(this);
        signOutBtn.setText("Sign out");
        signOutBtn.setAllCaps(false);
        signOutBtn.setTextColor(0xFFFCA5A5);
        signOutBtn.setTypeface(null, Typeface.BOLD);
        signOutBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        signOutBtn.setBackground(makeRounded(0xFF3B151A, dp(8), 0x66EF4444, 1));
        signOutBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        signOutBtn.setMinWidth(0);
        signOutBtn.setMinimumWidth(0);
        signOutBtn.setMinHeight(0);
        signOutBtn.setMinimumHeight(0);
        signOutBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmSignOut(); }
        });
        LinearLayout.LayoutParams soLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        soLp.setMargins(dp(6), 0, dp(6), 0);
        top.addView(signOutBtn, soLp);

        Button doneBtn = new Button(this);
        doneBtn.setText("Done");
        doneBtn.setAllCaps(false);
        doneBtn.setTextColor(Color.WHITE);
        doneBtn.setTypeface(null, Typeface.BOLD);
        doneBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        doneBtn.setBackground(makeRounded(0xFF16A34A, dp(8), 0x6686EFAC, 1));
        doneBtn.setPadding(dp(14), dp(7), dp(14), dp(7));
        doneBtn.setMinWidth(0);
        doneBtn.setMinimumWidth(0);
        doneBtn.setMinHeight(0);
        doneBtn.setMinimumHeight(0);
        doneBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onDoneClicked(); }
        });
        top.addView(doneBtn);
        root.addView(top);

        refreshSessionBadge();

        webView = new WebView(this);
        webView.setBackgroundColor(Color.BLACK);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        ws.setUserAgentString(desktop ? UA_DESKTOP : UA_MOBILE);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return false;
                String s = uri.getScheme();
                return !("http".equalsIgnoreCase(s) || "https".equalsIgnoreCase(s));
            }
            @Override public void onPageFinished(WebView view, String loadedUrl) {
                if (urlBar != null && loadedUrl != null) urlBar.setText(loadedUrl);
                flushCookies();
                detectSessionState(view);
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) {
                if (request == null) return;
                String[] reqs = request.getResources();
                java.util.ArrayList<String> ok = new java.util.ArrayList<String>();
                if (reqs != null) {
                    for (String r : reqs) {
                        if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(r)) ok.add(r);
                    }
                }
                if (!ok.isEmpty()) request.grant(ok.toArray(new String[0]));
                else request.deny();
            }
        });

        root.addView(webView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        webView.loadUrl(rootUrl);
    }

    private void detectSessionState(WebView view) {
        if (SessionAuth.hasAuthCookie(rootUrl)) {
            detectedSignedIn = true;
            SessionAuth.markSignedIn(this, rootUrl, true);
            refreshSessionBadge();
            return;
        }
        // Check localStorage auth tokens for SPA web apps (Plex, Jellyfin, Emby, Disney+, etc.)
        if (view != null) {
            try {
                view.evaluateJavascript(
                    "(function(){try{"
                        + "var keys=['myPlexAccessToken','plex_tv_auth','jellyfin_credentials','spotify_access_token'];"
                        + "for(var i=0;i<keys.length;i++){var v=localStorage.getItem(keys[i]);if(v&&v.length>6)return '1';}"
                        + "}catch(e){}return '0';})()",
                    new ValueCallback<String>() {
                        @Override public void onReceiveValue(String val) {
                            if (val != null && val.contains("1")) {
                                detectedSignedIn = true;
                                SessionAuth.markSignedIn(PhoneLoginActivity.this, rootUrl, true);
                                refreshSessionBadge();
                            }
                        }
                    });
            } catch (Exception ignored) { }
        }
    }

    private void refreshSessionBadge() {
        if (sessionPill == null) return;
        if (detectedSignedIn) {
            sessionPill.setText("\u2713 Signed in");
            sessionPill.setTextColor(0xFF4ADE80);
            sessionPill.setBackground(makeRounded(0xFF0B2A1A, dp(10), 0x6622C55E, 1));
            if (signOutBtn != null) signOutBtn.setVisibility(View.VISIBLE);
        } else {
            sessionPill.setText("Not signed in");
            sessionPill.setTextColor(0xFF94A3B8);
            sessionPill.setBackground(makeRounded(0xFF1E293B, dp(10), 0x33FFFFFF, 1));
            if (signOutBtn != null) signOutBtn.setVisibility(View.GONE);
        }
    }

    private void confirmSignOut() {
        new AlertDialog.Builder(this)
            .setTitle("Sign out of " + appTitle + "?")
            .setMessage("This clears the saved login session for " + appTitle + " on both phone and car.")
            .setPositiveButton("Sign out", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    if (webView != null) {
                        try {
                            webView.evaluateJavascript(
                                "(function(){try{localStorage.clear();sessionStorage.clear();}catch(e){}})()", null);
                        } catch (Exception ignored) { }
                    }
                    SessionAuth.clearAppSession(PhoneLoginActivity.this, rootUrl);
                    detectedSignedIn = false;
                    refreshSessionBadge();
                    Toast.makeText(PhoneLoginActivity.this, "Signed out of " + appTitle, Toast.LENGTH_SHORT).show();
                    if (webView != null) webView.loadUrl(rootUrl);
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void onDoneClicked() {
        flushCookies();
        if (detectedSignedIn || SessionAuth.hasAuthCookie(rootUrl)) {
            SessionAuth.markSignedIn(this, rootUrl, true);
            Toast.makeText(this, appTitle + " signed in — ready for car", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle("Save " + appTitle + " session?")
            .setMessage("Did you finish signing in to " + appTitle + "?")
            .setPositiveButton("Yes, Signed in", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    SessionAuth.markSignedIn(PhoneLoginActivity.this, rootUrl, true);
                    Toast.makeText(PhoneLoginActivity.this, appTitle + " marked as signed in", Toast.LENGTH_SHORT).show();
                    finish();
                }
            })
            .setNegativeButton("Not yet", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    finish();
                }
            })
            .show();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            flushCookies();
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        flushCookies();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        flushCookies();
        if (webView != null) {
            try { webView.destroy(); } catch (Exception ignored) { }
            webView = null;
        }
        super.onDestroy();
    }

    private void flushCookies() {
        try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
    }

    private GradientDrawable makeRounded(int fill, int radius, int stroke, int strokeW) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeW > 0) d.setStroke(strokeW, stroke);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
