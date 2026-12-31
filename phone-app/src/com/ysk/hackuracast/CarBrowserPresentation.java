package com.ysk.hackuracast;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Mode 1: Independent virtual car display (e.g. 1600x720 or 1920x720) rendered inside
 * a private VirtualDisplay owned by CastService. Keeps the phone screen 100% free while
 * running the phone's modern Chromium WebView (YouTube, web browser) controlled directly
 * by the vehicle touchpad cursor.
 */
public final class CarBrowserPresentation extends Presentation {
    private static final String TAG = "HackuraCarBrowser";
    private static final String SESSION_PREFS = "hackura_car_sessions";
    private static final long SESSION_TTL_MS = 7L * 24L * 60L * 60L * 1000L; // open an app where it was left, for a week
    public static final int MAX_WARM_APPS = 4; // up to 4 apps simultaneously warm in RAM (0ms instant switch)
    private static final String HOME_YOUTUBE = "https://m.youtube.com";
    private static final String HOME_YT_MUSIC = "https://music.youtube.com";
    private static final String HOME_SPOTIFY = "https://open.spotify.com";
    private static final String HOME_GOOGLE = "https://www.google.com";
    private static final String HOME_NETFLIX = "https://www.netflix.com";

    private static final String UA_MOBILE =
        "Mozilla/5.0 (Linux; Android 15; SM-F966U) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String UA_DESKTOP =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    public interface Callbacks {
        void onExitToAa();
        void onUrlChanged(String url);
        void onVoiceRequest();
        void onSplitRequest();
        void onMediaMeta(String json);
    }

    private final int displayW;
    private final int displayH;
    private final String initialUrl;
    private final Callbacks callbacks;

    private FrameLayout root;
    private LinearLayout mainColumn;
    private FrameLayout webContainer;
    private View framePulseView;
    private boolean framePulseToggle = false;
    private LinearLayout toolbar;
    private LinearLayout appsHomePanel;
    private Button menuPill;
    private TextView urlTitle;
    private TextView voiceBanner;
    private WebView webView; // currently active WebView from warmPool
    private String activeAppKey = "";
    private final java.util.LinkedHashMap<String, WebView> warmPool =
        new java.util.LinkedHashMap<String, WebView>(6, 0.75f, true);
    private final java.util.HashMap<String, String> appRootUrls =
        new java.util.HashMap<String, String>();
    private LinearLayout keyboardPanel;
    private TextView kbPreview;
    private final StringBuilder kbBuffer = new StringBuilder();
    private boolean kbShift = false;
    private FrameLayout fullscreenContainer;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private static final long TOOLBAR_AUTO_HIDE_MS = 5000L;
    private final Runnable autoHideToolbar = new Runnable() {
        @Override public void run() { hideToolbar(); }
    };
    private final Runnable framePulseTick = new Runnable() {
        @Override public void run() {
            if (framePulseView != null) {
                framePulseToggle = !framePulseToggle;
                framePulseView.setAlpha(framePulseToggle ? 0.01f : 0.02f);
                framePulseView.invalidate();
            }
            if (webView != null) webView.invalidate();
            if (root != null) root.invalidate();
        }
    };
    private final Runnable pollVideoState = new Runnable() {
        @Override public void run() {
            final WebView wv = webView;
            if (wv == null) return;
            final String curUrl = wv.getUrl();
            if (curUrl != null && (curUrl.startsWith("http://") || curUrl.startsWith("https://"))) {
                try {
                    wv.evaluateJavascript(
                        "(function(){var v=document.querySelector('video');return v&&!isNaN(v.currentTime)?Math.floor(v.currentTime):-1;})()",
                        new android.webkit.ValueCallback<String>() {
                            @Override public void onReceiveValue(String val) {
                                int sec = -1;
                                try { sec = Integer.parseInt(val == null ? "-1" : val.replace("\"", "").trim()); } catch (Exception ignored) { }
                                saveSessionUrl(getContext(), curUrl, sec);
                            }
                        });
                } catch (Exception ignored) { }
            }
            uiHandler.postDelayed(this, 5000L);
        }
    };
    /** A video with sound is running on the car screen: only then does the picture wait for the sound. */
    volatile boolean videoPlaying = false;
    private final Runnable watchPlaying = new Runnable() {
        @Override public void run() {
            final WebView wv = webView;
            if (CastService.videoDelayMs <= 0 || wv == null) videoPlaying = false;
            else try {
                wv.evaluateJavascript("[].some.call(document.querySelectorAll('video'),function(v){return !v.paused&&!v.ended&&!v.muted&&v.volume>0;})",
                    new android.webkit.ValueCallback<String>() {
                        @Override public void onReceiveValue(String val) { videoPlaying = "true".equals(val); }
                    });
            } catch (Exception ignored) { }
            uiHandler.postDelayed(this, 700L);
        }
    };
    private static final String MEDIA_META_JS =
        "(function(){try{"
        + "var ms=navigator.mediaSession&&navigator.mediaSession.metadata;"
        + "var t=(ms&&ms.title)?String(ms.title):'';"
        + "var a=(ms&&ms.artist)?String(ms.artist):'';"
        + "var al=(ms&&ms.album)?String(ms.album):'';"
        + "var msArt='',domArt='',ogArt='';"
        + "if(ms&&ms.artwork&&ms.artwork.length){"
        + "for(var j=0;j<ms.artwork.length;j++){var aw=ms.artwork[j];if(aw&&aw.src){msArt=String(aw.src);if(aw.sizes&&/^(96|120|128|150|160|180|192|200|226|256|300)x/i.test(aw.sizes))break;}}"
        + "}"
        + "var m=null,list=document.querySelectorAll('video,audio');"
        + "for(var i=0;i<list.length;i++){"
        + "if(!list[i].paused&&!list[i].ended&&!list[i].muted&&list[i].volume>0){m=list[i];break;}"
        + "if(!m&&!list[i].muted&&!isNaN(list[i].duration)&&list[i].duration>0)m=list[i];"
        + "}"
        + "var pImg=document.querySelector('ytmusic-player-bar img.image, .middle-controls img.image');"
        + "if(pImg&&pImg.src&&/^https?:/i.test(pImg.src))domArt=String(pImg.src);"
        + "if(!domArt&&m&&m.poster&&/^https?:/i.test(m.poster))domArt=String(m.poster);"
        + "var og=document.querySelector('meta[property=\"og:image\"]');if(og&&og.content)ogArt=String(og.content);"
        + "var playing=!!(m&&!m.paused&&!m.ended);"
        + "var dur=(m&&isFinite(m.duration)&&m.duration>0)?Math.floor(m.duration):0;"
        + "var pos=(m&&isFinite(m.currentTime)&&m.currentTime>=0)?Math.floor(m.currentTime):0;"
        + "if(!t&&(playing||m)){"
        + "t=(document.title||'').replace(/\\s*[\\-\\|\\u2013\\u2014]\\s*(YouTube Music|YouTube|Spotify|Netflix|Plex|Crunchyroll|Twitch|SoundCloud|Tubi|Prime Video).*$/i,'').trim();"
        + "}"
        + "var st=playing?1:(m&&t?2:0);"
        + "return JSON.stringify({t:t.slice(0,120),a:a.slice(0,80),al:al.slice(0,80),msArt:msArt.slice(0,512),domArt:domArt.slice(0,512),ogArt:ogArt.slice(0,512),href:String(location.href||'').slice(0,512),s:st,d:dur,p:pos});"
        + "}catch(e){return '';}})()";
    private String lastMediaSig = "";
    private String lastTrackTitle = "";
    private String lastTrackArtUrl = "";
    private long lastMediaSentMs = 0L;
    private volatile String cachedArtUrl = "";
    private volatile String cachedArtB64 = "";
    private volatile String fetchingArtUrl = "";
    private boolean mediaBgMode = false;
    private int mediaEpoch = 0;

    private void fetchArtworkAsync(final String url) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return;
        if (url.equals(cachedArtUrl) || url.equals(fetchingArtUrl)) return;
        fetchingArtUrl = url;
        new Thread(new Runnable() {
            @Override public void run() {
                java.net.HttpURLConnection conn = null;
                try {
                    conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    conn.setConnectTimeout(4000);
                    conn.setReadTimeout(5000);
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                    if (conn.getResponseCode() != 200) return;
                    java.io.InputStream in = conn.getInputStream();
                    java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n, total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 512 * 1024) return;
                        raw.write(buf, 0, n);
                    }
                    in.close();
                    byte[] bytes = raw.toByteArray();
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                    if (o.outWidth <= 0 || o.outHeight <= 0) return;
                    int sample = 1;
                    while (Math.max(o.outWidth, o.outHeight) / sample > 128) sample *= 2;
                    o = new android.graphics.BitmapFactory.Options();
                    o.inSampleSize = sample;
                    o.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
                    android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                    if (bmp == null) return;
                    android.graphics.Bitmap scaled = bmp;
                    if (Math.max(bmp.getWidth(), bmp.getHeight()) > 128) {
                        float sc = 128f / Math.max(bmp.getWidth(), bmp.getHeight());
                        scaled = android.graphics.Bitmap.createScaledBitmap(bmp,
                            Math.max(1, Math.round(bmp.getWidth() * sc)),
                            Math.max(1, Math.round(bmp.getHeight() * sc)), true);
                        bmp.recycle();
                    }
                    java.io.ByteArrayOutputStream jpg = new java.io.ByteArrayOutputStream();
                    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, jpg);
                    scaled.recycle();
                    byte[] jBytes = jpg.toByteArray();
                    if (jBytes.length > 0 && jBytes.length <= 16384) {
                        cachedArtUrl = url;
                        cachedArtB64 = android.util.Base64.encodeToString(jBytes, android.util.Base64.NO_WRAP);
                        lastMediaSig = ""; // trigger immediate poll to ship freshly fetched artwork
                        uiHandler.post(new Runnable() {
                            @Override public void run() {
                                uiHandler.removeCallbacks(pollMediaMeta);
                                uiHandler.post(pollMediaMeta);
                            }
                        });
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                    if (url.equals(fetchingArtUrl)) fetchingArtUrl = "";
                }
            }
        }, "Hackura-CarArt").start();
    }

    private static String appSourceName(String url) {
        if (url == null) return "Hackura";
        String u = url.toLowerCase(java.util.Locale.US);
        if (u.contains("music.youtube.com")) return "YT Music";
        if (u.contains("youtube.com") || u.contains("youtu.be")) return "YouTube";
        if (u.contains("spotify.com")) return "Spotify";
        if (u.contains("netflix.com")) return "Netflix";
        if (u.contains("plex.tv") || u.contains("plex.")) return "Plex";
        if (u.contains("crunchyroll.com")) return "Crunchyroll";
        if (u.contains("twitch.tv")) return "Twitch";
        if (u.contains("soundcloud.com")) return "SoundCloud";
        if (u.contains("primevideo.com")) return "Prime Video";
        if (u.contains("tubitv.com")) return "Tubi";
        return "Hackura";
    }

    private void emitMediaStopped() {
        if (lastMediaSig.isEmpty() || "0".equals(lastMediaSig)) return;
        lastMediaSig = "0";
        lastMediaSentMs = SystemClock.uptimeMillis();
        if (callbacks != null) callbacks.onMediaMeta("{\"state\":0}");
    }

    private final Runnable pollMediaMeta = new Runnable() {
        @Override public void run() {
            final WebView wv = webView;
            long delay = mediaBgMode ? 3000L : 2000L;
            if (wv == null) {
                emitMediaStopped();
                return;
            }
            if (!mediaBgMode && appsHomePanel != null && appsHomePanel.getVisibility() == View.VISIBLE) {
                emitMediaStopped();
                uiHandler.postDelayed(this, delay);
                return;
            }
            final String curUrl = wv.getUrl();
            final int epoch = mediaEpoch;
            if (curUrl != null && (curUrl.startsWith("http://") || curUrl.startsWith("https://"))) {
                try {
                    wv.evaluateJavascript(MEDIA_META_JS, new android.webkit.ValueCallback<String>() {
                        @Override public void onReceiveValue(String val) {
                            if (epoch != mediaEpoch || webView != wv) return;
                            if (val == null || val.length() < 4 || "null".equals(val)) return;
                            try {
                                Object decoded = new org.json.JSONTokener(val).nextValue();
                                if (!(decoded instanceof String)) return;
                                String raw = (String) decoded;
                                if (raw.isEmpty()) return;
                                org.json.JSONObject js = new org.json.JSONObject(raw);
                                int st = js.optInt("s", 0);
                                String title = js.optString("t", "").trim();
                                String artist = js.optString("a", "").trim();
                                String album = js.optString("al", "").trim();
                                String href = js.optString("href", "").trim();
                                String liveUrl = !href.isEmpty() ? href : curUrl;
                                String artUrl = PhoneUiPolicy.resolveCarMediaArtworkUrl(
                                    liveUrl,
                                    js.optString("msArt", ""),
                                    js.optString("domArt", ""),
                                    js.optString("ogArt", ""),
                                    title,
                                    lastTrackTitle,
                                    lastTrackArtUrl
                                );
                                int dur = js.optInt("d", 0);
                                int pos = js.optInt("p", 0);
                                if (st == 0 || title.isEmpty()) {
                                    emitMediaStopped();
                                    return;
                                }
                                if (artUrl.isEmpty()) {
                                    if (!title.equals(lastTrackTitle)) {
                                        cachedArtUrl = "";
                                        cachedArtB64 = "";
                                    }
                                } else if (!artUrl.equals(cachedArtUrl)) {
                                    cachedArtUrl = "";
                                    cachedArtB64 = "";
                                    fetchArtworkAsync(artUrl);
                                }
                                String artPayload = (!artUrl.isEmpty() && artUrl.equals(cachedArtUrl)) ? cachedArtB64 : "";
                                String src = appSourceName(liveUrl);
                                if (artist.isEmpty()) artist = src;
                                String sig = st + "|" + src + "|" + title + "|" + artist + "|" + album + "|" + dur + "|" + (artPayload.isEmpty() ? "0" : artUrl);
                                long now = SystemClock.uptimeMillis();
                                if (sig.equals(lastMediaSig) && (st != 1 || now - lastMediaSentMs < 15000L)) return;
                                lastMediaSig = sig;
                                lastTrackTitle = title;
                                if (!artUrl.isEmpty()) lastTrackArtUrl = artUrl;
                                lastMediaSentMs = now;
                                org.json.JSONObject out = new org.json.JSONObject();
                                out.put("title", title);
                                out.put("artist", artist);
                                out.put("album", album);
                                out.put("source", src);
                                out.put("state", st);
                                out.put("duration", dur);
                                out.put("position", pos);
                                if (!artPayload.isEmpty()) out.put("art", artPayload);
                                if (callbacks != null) callbacks.onMediaMeta(out.toString());
                            } catch (Exception ignored) { }
                        }
                    });
                } catch (Exception ignored) { }
            } else {
                emitMediaStopped();
            }
            uiHandler.postDelayed(this, delay);
        }
    };

    private long touchDownTime = 0L;
    private float lastTouchPx = -1f, lastTouchPy = -1f;
    private float touchDownPx = -1f, touchDownPy = -1f;
    private boolean touchMovedPastSlop = false;
    private static final float TOUCH_CLICK_SLOP_PX = 20f;

    public CarBrowserPresentation(Context outerContext, Display display, int width, int height,
            String initialUrl, Callbacks callbacks) {
        super(outerContext, display);
        this.displayW = width;
        this.displayH = height;
        this.initialUrl = initialUrl == null ? "" : initialUrl.trim();
        this.callbacks = callbacks;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.requestFeature(Window.FEATURE_NO_TITLE);
            // Keep Presentation's native TYPE_PRIVATE_PRESENTATION (2030) matching its WindowContext on Android 12+.
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }

        root = new FrameLayout(getContext());
        root.setBackgroundColor(Color.BLACK);

        mainColumn = new LinearLayout(getContext());
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        root.addView(mainColumn, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Top car-friendly floating glass HUD dock (auto-hides after 5s for 100% fullscreen)
        toolbar = new LinearLayout(getContext());
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setBackground(makeRoundedBg(0xEE0B0F17, 18f, 0x38FFFFFF, 2));
        toolbar.setPadding(16, 10, 16, 10);

        toolbar.addView(makeBarBtn("\u2190", 0xFF1E2636, 0x33FFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) { showToolbarTemporarily(); handleBack(); }
        }));
        toolbar.addView(wide(makeBarBtn("\u2192", 0xFF1E2636, 0x33FFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) { showToolbarTemporarily(); if (webView != null && webView.canGoForward()) webView.goForward(); }
        })));
        toolbar.addView(wide(makeBarBtn("\u21BB", 0xFF1E2636, 0x33FFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) { showToolbarTemporarily(); if (webView != null) webView.reload(); }
        })));
        toolbar.addView(makeBarBtn("Home", 0xFF0EA5E9, 0x55FFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) {
                showToolbarTemporarily();
                String appHome = appRootUrls.get(activeAppKey);
                if (appHome != null && !appHome.isEmpty()) loadUrlInActive(appHome);
                else if (initialUrl != null && !initialUrl.isEmpty()) loadUrlInActive(initialUrl);
                else loadUrlInActive(HOME_GOOGLE);
            }
        }));
        toolbar.addView(makeBarBtn("Keys", 0xFFD97706, 0x44FFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) { hideAppsHome(); toggleKeyboard(); }
        }));
        toolbar.addView(wide(makeBarBtn("Voice", 0xFF7C3AED, 0x44FFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) {
                showToolbarTemporarily();
                if (callbacks != null) callbacks.onVoiceRequest();
            }
        })));

        if (carHasSplit()) {
            toolbar.addView(makeBarBtn("Map", 0xFF166534, 0x44FFFFFF, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    showToolbarTemporarily();
                    if (callbacks != null) callbacks.onSplitRequest();
                }
            }));
        }

        urlTitle = new TextView(getContext());
        urlTitle.setTextColor(0xFFCBD5E1);
        urlTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f);
        urlTitle.setSingleLine(true);
        urlTitle.setGravity(Gravity.CENTER_VERTICAL);
        urlTitle.setBackground(makeRoundedBg(0xFF131926, 12f, 0x22FFFFFF, 1));
        urlTitle.setPadding(18, 8, 18, 8);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, 48, 1f);
        tp.setMargins(6, 0, 10, 0);
        toolbar.addView(wide(urlTitle), tp);

        toolbar.addView(wide(makeBarBtn("\u2715", 0xFF1E2636, 0x33FFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) { uiHandler.removeCallbacks(autoHideToolbar); hideToolbar(); }
        })));
        toolbar.addView(makeBarBtn("Launcher", 0xFF7F1D1D, 0x66FCA5A5, new View.OnClickListener() {
            @Override public void onClick(View v) { if (callbacks != null) callbacks.onExitToAa(); }
        }));

        // Container hosting up to MAX_WARM_APPS (4) simultaneously warm WebViews (LRU cache)
        webContainer = new FrameLayout(getContext());
        webContainer.setBackgroundColor(Color.BLACK);
        mainColumn.addView(webContainer, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 1x1 imperceptible frame-pulse pixel so SurfaceFlinger always emits a fresh keyframe on resume/switch
        framePulseView = new View(getContext());
        framePulseView.setBackgroundColor(0xFF010101);
        framePulseView.setAlpha(0.01f);
        root.addView(framePulseView, new FrameLayout.LayoutParams(2, 2, Gravity.BOTTOM | Gravity.END));

        // On-screen car QWERTY keyboard (hidden by default; toggle with "Keys" button)
        keyboardPanel = buildKeyboardPanel();
        keyboardPanel.setVisibility(View.GONE);
        mainColumn.addView(keyboardPanel, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Sleek 5-app automotive Home launcher grid (toggle via "Apps" button)
        appsHomePanel = buildAppsHomePanel();
        appsHomePanel.setVisibility(View.GONE);
        root.addView(appsHomePanel, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Floating auto-hiding top glass dock overlaid on top of WebView
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 70, Gravity.TOP);
        barLp.setMargins(20, 10, 20, 0);
        root.addView(toolbar, barLp);

        // Subtle floating Menu pill centered at top (avoids left logo and right Search/Profile icons)
        menuPill = new Button(getContext());
        menuPill.setText("\u2022\u2022\u2022  Menu");
        menuPill.setAllCaps(false);
        menuPill.setTextColor(0xE6F8FAFC);
        menuPill.setTypeface(null, Typeface.BOLD);
        menuPill.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f);
        menuPill.setBackground(makeRoundedBg(0xAA0B0F17, 20f, 0x44FFFFFF, 2));
        menuPill.setPadding(24, 4, 24, 4);
        menuPill.setMinWidth(0);
        menuPill.setMinimumWidth(0);
        menuPill.setMinHeight(0);
        menuPill.setMinimumHeight(0);
        menuPill.setVisibility(View.GONE);
        menuPill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showToolbarTemporarily(); }
        });
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, 36, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        mp.setMargins(0, 6, 0, 0);
        root.addView(menuPill, mp);

        // Live voice transcript banner shown while listening from RDX Voice button
        voiceBanner = new TextView(getContext());
        voiceBanner.setTextColor(Color.WHITE);
        voiceBanner.setTypeface(null, Typeface.BOLD);
        voiceBanner.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f);
        voiceBanner.setBackground(makeRoundedBg(0xEC4C1D95, 16f, 0x66C4B5FD, 2));
        voiceBanner.setPadding(28, 14, 28, 14);
        voiceBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams vbp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        vbp.setMargins(0, 90, 0, 0);
        root.addView(voiceBanner, vbp);

        // Container for HTML5 fullscreen video (YouTube fullscreen button fills entire 1600x720 / 1920x720!)
        fullscreenContainer = new FrameLayout(getContext());
        fullscreenContainer.setBackgroundColor(Color.BLACK);
        fullscreenContainer.setVisibility(View.GONE);
        root.addView(fullscreenContainer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
        // Apply exact full-display bounds AFTER setContentView so Samsung One UI / Android 14+
        // never wraps the Presentation inside a smaller centered Material dialog box.
        Window winAfter = getWindow();
        if (winAfter != null) {
            winAfter.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
            winAfter.setGravity(Gravity.FILL);
            winAfter.setLayout(displayW, displayH);
            WindowManager.LayoutParams lp = winAfter.getAttributes();
            lp.width = displayW;
            lp.height = displayH;
            lp.horizontalMargin = 0f;
            lp.verticalMargin = 0f;
            winAfter.setAttributes(lp);
        }
        if (initialUrl != null && !initialUrl.trim().isEmpty()) {
            openOrSwitchApp(initialUrl.trim(), true);
        } else {
            openOrSwitchApp(HOME_GOOGLE, true);
        }
        showToolbarTemporarily();
        pulseSurfaceFrames();
        uiHandler.postDelayed(pollVideoState, 5000L);
        uiHandler.post(watchPlaying);
        mediaBgMode = false;
        uiHandler.postDelayed(pollMediaMeta, 1500L);
        Log.i(TAG, "CarBrowserPresentation shown " + displayW + "x" + displayH + " url=" + initialUrl);
    }

    private WebView createPooledWebView() {
        final WebView wv = new WebView(getContext()) {
            // The car display goes dark in Standby, but the page must not count as hidden:
            // YouTube stops hidden videos. Real pauses are explicit (pauseMediaIn / onPause).
            @Override protected void onWindowVisibilityChanged(int visibility) {
                super.onWindowVisibilityChanged(View.VISIBLE);
            }
        };
        wv.setBackgroundColor(Color.BLACK);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        ws.setUserAgentString(UA_MOBILE);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, true);

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return false;
                String scheme = uri.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    return false;
                }
                return true;
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                if (view == webView && urlTitle != null && url != null) urlTitle.setText(formatDisplayUrl(url));
                if (url != null) saveSessionUrl(getContext(), url, -1);
                try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view == webView && urlTitle != null) urlTitle.setText(formatDisplayUrl(url));
                if (url != null) saveSessionUrl(getContext(), url, -1);
                try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
                if (view == webView && callbacks != null && url != null) callbacks.onUrlChanged(url);
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                if (request == null) return;
                String[] reqs = request.getResources();
                java.util.ArrayList<String> granted = new java.util.ArrayList<String>();
                if (reqs != null) {
                    for (String r : reqs) {
                        if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(r)) {
                            granted.add(r);
                        }
                    }
                }
                if (!granted.isEmpty()) request.grant(granted.toArray(new String[0]));
                else request.deny();
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                fullscreenContainer.removeAllViews();
                fullscreenContainer.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                fullscreenContainer.setVisibility(View.VISIBLE);
                mainColumn.setVisibility(View.GONE);
                if (toolbar != null) toolbar.setVisibility(View.GONE);
                if (menuPill != null) menuPill.setVisibility(View.GONE);
                uiHandler.removeCallbacks(autoHideToolbar);
            }

            @Override
            public void onHideCustomView() {
                exitCustomFullscreen();
            }
        });
        return wv;
    }

    private void pauseMediaIn(final WebView target) {
        if (target == null) return;
        try {
            final String cur = target.getUrl();
            target.evaluateJavascript(
                "(function(){var sec=-1;var vs=document.querySelectorAll('video,audio');for(var i=0;i<vs.length;i++){if(sec<0&&!isNaN(vs[i].currentTime))sec=Math.floor(vs[i].currentTime);try{vs[i].pause();}catch(e){}}return sec;})()",
                new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String val) {
                        int sec = -1;
                        try { sec = Integer.parseInt(val == null ? "-1" : val.replace("\"", "").trim()); } catch (Exception ignored) { }
                        if (cur != null) saveSessionUrl(getContext(), cur, sec);
                    }
                });
        } catch (Exception ignored) { }
    }

    private void pulseSurfaceFrames() {
        uiHandler.removeCallbacks(framePulseTick);
        uiHandler.post(framePulseTick);
        uiHandler.postDelayed(framePulseTick, 90L);
        uiHandler.postDelayed(framePulseTick, 240L);
    }

    private void loadUrlInActive(String url) {
        if (webView == null || url == null || url.trim().isEmpty()) return;
        hideAppsHome();
        exitCustomFullscreen();
        boolean useDesktop = AppCatalog.needsDesktopUa(getContext(), url);
        webView.getSettings().setUserAgentString(useDesktop ? UA_DESKTOP : UA_MOBILE);
        webView.loadUrl(url);
        if (urlTitle != null) urlTitle.setText(formatDisplayUrl(url));
        showToolbarTemporarily();
        pulseSurfaceFrames();
    }

    private String buildSearchUrlForActiveApp(String query) {
        String enc = Uri.encode(query);
        if ("yt_music".equals(activeAppKey)) return "https://music.youtube.com/search?q=" + enc;
        if ("spotify".equals(activeAppKey)) return "https://open.spotify.com/search/" + enc;
        if ("netflix".equals(activeAppKey)) return "https://www.netflix.com/search?q=" + enc;
        if ("crunchyroll".equals(activeAppKey)) return "https://www.crunchyroll.com/search?q=" + enc;
        if ("browser".equals(activeAppKey)) return "https://www.google.com/search?q=" + enc;
        if ("twitch".equals(activeAppKey)) return "https://www.twitch.tv/search?term=" + enc;
        if ("soundcloud".equals(activeAppKey)) return "https://soundcloud.com/search?q=" + enc;
        if ("prime".equals(activeAppKey)) return "https://www.primevideo.com/search/ref=atv_nb_sr?phrase=" + enc;
        if ("tubi".equals(activeAppKey)) return "https://tubitv.com/search/" + enc;
        if ("youtube".equals(activeAppKey) || activeAppKey == null || activeAppKey.isEmpty()) {
            return "https://m.youtube.com/results?search_query=" + enc;
        }
        return null; // Plex or custom web apps: type & submit directly inside the open page
    }

    /**
     * Multi-App Warm Pool (up to 4 simultaneous apps in RAM):
     * - If the requested app is already warm in warmPool and this is an app-icon launch, switches in ~20ms with ZERO reload!
     * - If warmPool is full (4 apps), evicts the least-recently-used WebView cleanly while preserving its saved resume URL.
     */
    private void openOrSwitchApp(String raw, boolean allowWarmReuse) {
        if (webContainer == null || raw == null) return;
        mediaEpoch++;
        String q = raw.trim();
        if (q.isEmpty()) return;
        String url;
        if (q.startsWith("http://") || q.startsWith("https://")) {
            url = q;
        } else if (q.contains(".") && !q.contains(" ")) {
            url = "https://" + q;
        } else {
            String searchUrl = buildSearchUrlForActiveApp(q);
            if (searchUrl == null && webView != null) {
                hideAppsHome();
                exitCustomFullscreen();
                injectTextIntoPage(q, true);
                showToolbarTemporarily();
                pulseSurfaceFrames();
                return;
            }
            url = (searchUrl != null) ? searchUrl : ("https://m.youtube.com/results?search_query=" + Uri.encode(q));
        }

        String appKey = sessionDomainKey(url);
        if (appKey.isEmpty()) appKey = "browser";
        if (isAppRootUrl(url) || !appRootUrls.containsKey(appKey)) {
            appRootUrls.put(appKey, url);
        }

        hideAppsHome();
        exitCustomFullscreen();

        WebView existing = warmPool.get(appKey);
        boolean switching = (webView != null && webView != existing);
        if (switching) {
            final WebView outgoing = webView;
            pauseMediaIn(outgoing);
            outgoing.setVisibility(View.GONE);
            // Defer onPause slightly so JS video.pause() & timestamp persistence always complete first
            uiHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (outgoing != webView && warmPool.containsValue(outgoing)) {
                        try { outgoing.onPause(); } catch (Exception ignored) { }
                    }
                }
            }, 250L);
        }

        if (existing != null) {
            webView = existing;
            activeAppKey = appKey;
            existing.setVisibility(View.VISIBLE);
            try { existing.onResume(); } catch (Exception ignored) { }
            if (allowWarmReuse && isAppRootUrl(url)) {
                String cur = existing.getUrl();
                if (urlTitle != null && cur != null) urlTitle.setText(formatDisplayUrl(cur));
                try {
                    existing.evaluateJavascript(
                        "(function(){var v=document.querySelector('video');if(v&&v.paused){try{v.play();}catch(e){}}})()",
                        null);
                } catch (Exception ignored) { }
                Log.i(TAG, "WARM_SWITCH instant key=" + appKey + " poolSize=" + warmPool.size());
            } else {
                loadUrlInActive(url);
            }
            showToolbarTemporarily();
            pulseSurfaceFrames();
            return;
        }

        // Evict least-recently-used WebView when pool reaches MAX_WARM_APPS (4)
        while (warmPool.size() >= MAX_WARM_APPS) {
            java.util.Iterator<java.util.Map.Entry<String, WebView>> it = warmPool.entrySet().iterator();
            if (!it.hasNext()) break;
            java.util.Map.Entry<String, WebView> oldest = it.next();
            it.remove();
            WebView victim = oldest.getValue();
            if (victim != null) {
                try {
                    String vu = victim.getUrl();
                    if (vu != null) saveSessionUrl(getContext(), vu, -1);
                    CookieManager.getInstance().flush();
                    webContainer.removeView(victim);
                    victim.loadUrl("about:blank");
                    victim.onPause();
                    victim.destroy();
                } catch (Exception ignored) { }
                Log.i(TAG, "WARM_EVICT lruKey=" + oldest.getKey());
            }
        }

        WebView created = createPooledWebView();
        webContainer.addView(created, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        warmPool.put(appKey, created);
        webView = created;
        activeAppKey = appKey;
        loadUrlInActive(resolveResumeUrl(getContext(), url));
        Log.i(TAG, "WARM_CREATE key=" + appKey + " poolSize=" + warmPool.size());
    }

    private static GradientDrawable makeRoundedBg(int fillColor, float radiusPx, int strokeColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0) d.setStroke(strokePx, strokeColor);
        return d;
    }

    private static String formatDisplayUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            Uri u = Uri.parse(url);
            String host = u.getHost();
            if (host == null || host.isEmpty()) return url;
            if (host.startsWith("www.")) host = host.substring(4);
            if (host.startsWith("m.")) host = host.substring(2);
            String q = u.getQueryParameter("search_query");
            if (q != null && !q.isEmpty()) return host + "  \u2022  " + q;
            return host;
        } catch (Exception e) {
            return url;
        }
    }

    private View wide(View v) { wideOnly.add(v); return v; }

    private Button makeBarBtn(String label, int bgColor, View.OnClickListener listener) {
        return makeBarBtn(label, bgColor, 0x33FFFFFF, listener);
    }

    private Button makeBarBtn(String label, int bgColor, int strokeColor, View.OnClickListener listener) {
        Button b = new Button(getContext());
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f);
        b.setBackground(makeRoundedBg(bgColor, 12f, strokeColor, 1));
        b.setPadding(18, 4, 18, 4);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, 48);
        lp.setMargins(0, 0, 8, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout buildAppsHomePanel() {
        LinearLayout panel = new LinearLayout(getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(48, 92, 48, 30);
        populateAppsHomePanel(panel);
        return panel;
    }

    private void populateAppsHomePanel(LinearLayout panel) {
        if (panel == null) return;
        panel.removeAllViews();
        AppCatalog.State st = AppCatalog.load(getContext());
        AppCatalog.ThemeOption th = AppCatalog.themeById(st.themeId);
        panel.setBackgroundColor(0xF5000000 | (th.bg & 0x00FFFFFF));

        TextView heading = new TextView(getContext());
        heading.setText("HACKURA  //  CAR APPS  (" + th.label + ")");
        heading.setTextColor(0xFFE2E8F0);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f);
        heading.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, 0, 0, 22);
        panel.addView(heading, hlp);

        java.util.List<AppCatalog.AppEntry> allEnabled = new java.util.ArrayList<AppCatalog.AppEntry>();
        for (AppCatalog.AppEntry e : st.entries) {
            if (e.enabled) allEnabled.add(e);
        }
        int total = allEnabled.size();
        int split = total <= 4 ? total : (total + 1) / 2;

        LinearLayout row1 = new LinearLayout(getContext());
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER);
        LinearLayout row2 = new LinearLayout(getContext());
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER);
        for (int i = 0; i < total; i++) {
            AppCatalog.AppEntry e = allEnabled.get(i);
            int accent = AppCatalog.ACTION_ANDROID_AUTO.equals(e.url) ? th.accent : e.color;
            View card = makeAppCard(e.id, e.icon, e.name, e.subtitle, accent, e.url);
            if (i < split) row1.addView(card);
            else row2.addView(card);
        }
        int rowH = row2.getChildCount() > 0 ? 196 : 260;
        LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH);
        r1lp.setMargins(0, 0, 0, row2.getChildCount() > 0 ? 18 : 0);
        panel.addView(row1, r1lp);
        if (row2.getChildCount() > 0) {
            panel.addView(row2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH));
        }
    }

    private LinearLayout makeAppCard(String id, String icon, String name, String subtitle, int accentColor, final String targetUrl) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(makeRoundedBg(0xFF131A27, 22f, accentColor, 3));
        card.setPadding(24, 22, 24, 22);
        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (AppCatalog.ACTION_ANDROID_AUTO.equals(targetUrl)) {
                    if (callbacks != null) callbacks.onExitToAa();
                    return;
                }
                hideAppsHome();
                loadUrlOrSearch(targetUrl);
                showToolbarTemporarily();
            }
        });

        AppIconView badge = new AppIconView(getContext(), id, targetUrl, icon, accentColor);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(76, 76);
        blp.setMargins(0, 0, 0, 14);
        card.addView(badge, blp);

        TextView title = new TextView(getContext());
        title.setText(name);
        title.setTextColor(Color.WHITE);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f);
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        TextView sub = new TextView(getContext());
        sub.setText(subtitle);
        sub.setTextColor(0xFF94A3B8);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f);
        sub.setGravity(Gravity.CENTER);
        card.addView(sub);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        clp.setMargins(14, 0, 14, 0);
        card.setLayoutParams(clp);
        return card;
    }

    private void showAppsHome() {
        if (appsHomePanel == null) return;
        populateAppsHomePanel(appsHomePanel);
        exitCustomFullscreen();
        if (keyboardPanel != null) keyboardPanel.setVisibility(View.GONE);
        appsHomePanel.setVisibility(View.VISIBLE);
        uiHandler.removeCallbacks(autoHideToolbar);
        if (toolbar != null) toolbar.setVisibility(View.VISIBLE);
        if (menuPill != null) menuPill.setVisibility(View.GONE);
        if (urlTitle != null) urlTitle.setText("Car Apps");
    }

    private void hideAppsHome() {
        if (appsHomePanel != null) appsHomePanel.setVisibility(View.GONE);
    }

    private void toggleAppsHome() {
        if (appsHomePanel == null) return;
        if (appsHomePanel.getVisibility() == View.VISIBLE) {
            hideAppsHome();
            showToolbarTemporarily();
        } else {
            showAppsHome();
        }
    }

    public void loadUrlOrSearch(String raw) {
        openOrSwitchApp(raw, false);
    }

    private boolean split;
    /** Toolbar parts that do not fit beside a large Android Auto card. */
    private final java.util.List<View> wideOnly = new java.util.ArrayList<View>();
    /** Beside Android Auto the vehicle shows only the first columns (counted on 720 rows; 0 = all): draw everything there. */
    void setSplit(int columns) {
        boolean on = split = columns > 0;
        if (root == null) return;
        int narrow = on && columns < 900 ? View.GONE : View.VISIBLE;
        for (View v : wideOnly) v.setVisibility(narrow);
        ViewGroup.LayoutParams lp = root.getLayoutParams();
        int width = on ? Math.min(displayW, columns * displayH / 720) : ViewGroup.LayoutParams.MATCH_PARENT;
        if (lp == null || lp.width == width) return;
        lp.width = width;
        root.setLayoutParams(lp);
        pulseSurfaceFrames();
    }

    public void injectTouch(int ctrlType, int normX, int normY) {
        if (root == null) return;
        int w = !split && root.getWidth() > 0 ? root.getWidth() : displayW; // the vehicle sends positions over the whole picture
        int h = root.getHeight() > 0 ? root.getHeight() : displayH;
        float px = (normX / 10000f) * w;
        float py = (normY / 10000f) * h;
        long now = SystemClock.uptimeMillis();
        int action;
        if (ctrlType == CastService.CTRL_TOUCH_DOWN) {
            touchDownTime = now;
            touchDownPx = px;
            touchDownPy = py;
            touchMovedPastSlop = false;
            lastTouchPx = px;
            lastTouchPy = py;
            action = MotionEvent.ACTION_DOWN;
        } else if (ctrlType == CastService.CTRL_TOUCH_MOVE) {
            if (touchDownTime == 0L) return;
            if (!touchMovedPastSlop) {
                float dist = (float) Math.hypot(px - touchDownPx, py - touchDownPy);
                if (dist < TOUCH_CLICK_SLOP_PX) return; // absorb micro-roll jitter so YouTube Play taps never cancel
                touchMovedPastSlop = true;
            }
            lastTouchPx = px;
            lastTouchPy = py;
            action = MotionEvent.ACTION_MOVE;
        } else {
            if (touchDownTime == 0L) return;
            if (!touchMovedPastSlop) {
                px = touchDownPx;
                py = touchDownPy;
            }
            lastTouchPx = px;
            lastTouchPy = py;
            action = MotionEvent.ACTION_UP;
        }
        MotionEvent ev = MotionEvent.obtain(touchDownTime, Math.max(now, touchDownTime), action, px, py, 0);
        try {
            root.dispatchTouchEvent(ev);
        } finally {
            ev.recycle();
        }
        if (action == MotionEvent.ACTION_UP) {
            touchDownTime = 0L;
            touchMovedPastSlop = false;
        }
    }

    public void injectScroll(int dy) {
        if (webView == null || dy == 0) return;
        if (customView != null) return;
        try {
            int w = webView.getWidth() > 0 ? webView.getWidth() : displayW;
            int h = webView.getHeight() > 0 ? webView.getHeight() : displayH;
            float px = lastTouchPx >= 0f ? Math.max(w * 0.15f, Math.min(w * 0.85f, lastTouchPx)) : w * 0.5f;
            float py = lastTouchPy >= 0f ? Math.max(Math.max(100f, h * 0.20f), Math.min(h * 0.85f, lastTouchPy)) : h * 0.5f;
            long now = SystemClock.uptimeMillis();
            MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[] { new MotionEvent.PointerProperties() };
            props[0].id = 0;
            props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
            MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[] { new MotionEvent.PointerCoords() };
            coords[0].x = px;
            coords[0].y = py;
            coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, -dy / 48f);
            MotionEvent wheel = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, props, coords,
                0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_MOUSE, 0);
            boolean handled = false;
            try { handled = webView.dispatchGenericMotionEvent(wheel); } finally { wheel.recycle(); }
            if (!handled) webView.scrollBy(0, dy);
        } catch (Exception e) {
            webView.scrollBy(0, dy);
        }
    }

    private LinearLayout buildKeyboardPanel() {
        LinearLayout panel = new LinearLayout(getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.rgb(14, 17, 24));
        panel.setPadding(16, 10, 16, 12);

        // Full-width preview bar on its own row so typed text is always easy to read
        kbPreview = new TextView(getContext());
        kbPreview.setTextColor(Color.WHITE);
        kbPreview.setBackground(makeRoundedBg(0xFF1A2232, 12f, 0x4460A5FA, 2));
        kbPreview.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f);
        kbPreview.setPadding(20, 12, 20, 12);
        kbPreview.setSingleLine(true);
        kbPreview.setHint("Type with vehicle touchpad...");
        kbPreview.setHintTextColor(Color.rgb(125, 138, 158));
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 58);
        prevLp.setMargins(0, 0, 0, 8);
        panel.addView(kbPreview, prevLp);

        // Action bar below preview
        LinearLayout top = new LinearLayout(getContext());
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        top.addView(makeBarBtn("YT Search", Color.rgb(190, 32, 32), new View.OnClickListener() {
            @Override public void onClick(View v) {
                String txt = kbBuffer.toString().trim();
                if (!txt.isEmpty()) {
                    loadUrlOrSearch("https://m.youtube.com/results?search_query=" + Uri.encode(txt));
                    clearAndHideKeyboard();
                }
            }
        }));
        top.addView(makeBarBtn("URL/Web", Color.rgb(36, 108, 210), new View.OnClickListener() {
            @Override public void onClick(View v) {
                String txt = kbBuffer.toString().trim();
                if (!txt.isEmpty()) {
                    if (txt.startsWith("http://") || txt.startsWith("https://")) loadUrlOrSearch(txt);
                    else if (txt.contains(".") && !txt.contains(" ")) loadUrlOrSearch("https://" + txt);
                    else loadUrlOrSearch("https://www.google.com/search?q=" + Uri.encode(txt));
                    clearAndHideKeyboard();
                }
            }
        }));
        top.addView(makeBarBtn("Type in Page", Color.rgb(28, 132, 84), new View.OnClickListener() {
            @Override public void onClick(View v) {
                injectTextIntoPage(kbBuffer.toString(), true);
                clearAndHideKeyboard();
            }
        }));
        top.addView(makeBarBtn("Hide", Color.rgb(65, 72, 86), new View.OnClickListener() {
            @Override public void onClick(View v) { toggleKeyboard(); }
        }));

        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.setMargins(0, 0, 0, 8);
        panel.addView(top, topLp);

        String[][] rows = new String[][] {
            { "1","2","3","4","5","6","7","8","9","0","-","@" },
            { "q","w","e","r","t","y","u","i","o","p","/" },
            { "a","s","d","f","g","h","j","k","l","." },
            { "SHIFT","z","x","c","v","b","n","m","BKSP" },
            { "CLEAR",".com","SPACE","ENTER" }
        };
        for (int r = 0; r < rows.length; r++) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            for (int c = 0; c < rows[r].length; c++) {
                final String key = rows[r][c];
                Button b = new Button(getContext());
                b.setAllCaps(false);
                b.setTextColor(Color.WHITE);
                b.setTypeface(null, Typeface.BOLD);
                b.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f);
                b.setPadding(4, 2, 4, 2);
                b.setMinWidth(0);
                b.setMinimumWidth(0);
                float weight = 1f;
                int bg = Color.rgb(42, 48, 62);
                if ("SPACE".equals(key)) { b.setText("SPACE"); weight = 4f; bg = Color.rgb(52, 60, 78); }
                else if ("BKSP".equals(key)) { b.setText("DEL"); weight = 1.6f; bg = Color.rgb(125, 48, 48); }
                else if ("SHIFT".equals(key)) { b.setText("Aa"); weight = 1.4f; bg = Color.rgb(60, 72, 95); }
                else if ("CLEAR".equals(key)) { b.setText("CLR"); weight = 1.4f; bg = Color.rgb(95, 50, 50); }
                else if ("ENTER".equals(key)) { b.setText("GO"); weight = 1.8f; bg = Color.rgb(28, 132, 84); }
                else if (".com".equals(key)) { b.setText(".com"); weight = 1.4f; bg = Color.rgb(52, 64, 86); }
                else { b.setText(key); }
                b.setBackground(makeRoundedBg(bg, 10f, 0x22FFFFFF, 1));
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { onKeyPressed(key); }
                });
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, 50, weight);
                klp.setMargins(3, 3, 3, 3);
                row.addView(b, klp);
            }
            panel.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return panel;
    }

    private void onKeyPressed(String key) {
        if ("BKSP".equals(key)) {
            if (kbBuffer.length() > 0) kbBuffer.deleteCharAt(kbBuffer.length() - 1);
        } else if ("CLEAR".equals(key)) {
            kbBuffer.setLength(0);
        } else if ("SHIFT".equals(key)) {
            kbShift = !kbShift;
        } else if ("SPACE".equals(key)) {
            kbBuffer.append(' ');
        } else if ("ENTER".equals(key)) {
            String txt = kbBuffer.toString().trim();
            if (!txt.isEmpty()) {
                loadUrlOrSearch(txt);
                clearAndHideKeyboard();
            }
            return;
        } else if (".com".equals(key)) {
            kbBuffer.append(".com");
        } else {
            kbBuffer.append(kbShift ? key.toUpperCase() : key);
            kbShift = false;
        }
        if (kbPreview != null) kbPreview.setText(kbBuffer.toString());
    }

    private void showToolbarTemporarily() {
        if (toolbar == null || customView != null) return;
        toolbar.setVisibility(View.VISIBLE);
        if (menuPill != null) menuPill.setVisibility(View.GONE);
        uiHandler.removeCallbacks(autoHideToolbar);
        if (keyboardPanel == null || keyboardPanel.getVisibility() != View.VISIBLE) {
            uiHandler.postDelayed(autoHideToolbar, TOOLBAR_AUTO_HIDE_MS);
        }
    }

    private boolean carHasSplit() {
        return getContext().getSharedPreferences("hackura_cast_prefs", Context.MODE_PRIVATE).getInt("car_version", 0) >= 23;
    }

    private void hideToolbar() {
        if (toolbar == null || customView != null) return;
        if (keyboardPanel != null && keyboardPanel.getVisibility() == View.VISIBLE) return;
        if (appsHomePanel != null && appsHomePanel.getVisibility() == View.VISIBLE) return;
        toolbar.setVisibility(View.GONE);
        if (menuPill != null) menuPill.setVisibility(View.VISIBLE);
    }

    private void toggleKeyboard() {
        if (keyboardPanel == null) return;
        boolean show = keyboardPanel.getVisibility() != View.VISIBLE;
        keyboardPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            uiHandler.removeCallbacks(autoHideToolbar);
            if (toolbar != null) toolbar.setVisibility(View.VISIBLE);
            if (menuPill != null) menuPill.setVisibility(View.GONE);
        } else {
            showToolbarTemporarily();
        }
    }

    private void clearAndHideKeyboard() {
        kbBuffer.setLength(0);
        if (kbPreview != null) kbPreview.setText("");
        if (keyboardPanel != null) keyboardPanel.setVisibility(View.GONE);
        showToolbarTemporarily();
    }

    public void setVoiceStatus(String text) {
        if (voiceBanner == null) return;
        if (text == null || text.trim().isEmpty()) {
            voiceBanner.setVisibility(View.GONE);
        } else {
            voiceBanner.setText(text);
            voiceBanner.setVisibility(View.VISIBLE);
        }
    }

    /** next / prev / toggle on the page in front; answers "none" when the page has nothing to control. */
    private static final String MEDIA_JS =
        "(function(k){"
        + "var h=location.hostname,p=location.pathname,d=document,vs=[].slice.call(d.querySelectorAll('video,audio'));"
        + "var v=vs.filter(function(x){return !x.paused&&!x.ended;})[0]||vs.filter(function(x){return x.duration>0;})[0];"
        + "function hit(s){var e=d.querySelector(s);if(e)e.click();return !!e;}"
        + "function has(x){return h===x||h.slice(-x.length-1)==='.'+x;}"
        + "if(has('music.youtube.com')){if(k==='toggle')return hit('#play-pause-button')?'ok':'none';return hit('ytmusic-player-bar .'+(k==='next'?'next':'previous')+'-button')?'ok':'none';}"
        + "if(has('spotify.com')){return hit('[data-testid=control-button-'+(k==='toggle'?'playpause':k==='next'?'skip-forward':'skip-back')+']')?'ok':'none';}"
        + "if(!v)return 'none';"
        + "if(k==='toggle'){if(v.paused)v.play();else v.pause();return 'ok';}"
        + "if(has('youtube.com')){"
        + "if(p.indexOf('/shorts/')===0){var a=k==='next'?'ArrowDown':'ArrowUp';d.dispatchEvent(new KeyboardEvent('keydown',{key:a,code:a,keyCode:k==='next'?40:38,bubbles:true}));return 'ok';}"
        + "var m=d.getElementById('movie_player');"
        + "if(k==='prev'&&v.currentTime>5){v.currentTime=0;return 'ok';}"
        + "if(m&&k==='next'&&m.nextVideo){m.nextVideo();return 'ok';}"
        + "if(m&&k==='prev'&&m.previousVideo){m.previousVideo();return 'ok';}"
        + "return 'none';}"
        + "if(has('netflix.com')){"
        + "var t=d.querySelector('[data-uia=player]')||d.querySelector('.watch-video')||v;"
        + "t.dispatchEvent(new MouseEvent('mousemove',{bubbles:true,clientX:200,clientY:200}));"
        + "setTimeout(function(){if(k==='next'){hit('[data-uia=next-episode-seamless-button]')||hit('[data-uia=control-next]')||hit('[data-uia=control-forward10]');}else hit('[data-uia=control-back10]');},400);"
        + "return 'ok';}"
        + "var b=[].slice.call(d.querySelectorAll('button,[role=button]')).filter(function(e){return (k==='next'?/^(next|siguiente|skip next)\\b/i:/^(previous|anterior)\\b/i).test(e.getAttribute('aria-label')||e.title||'');})[0];"
        + "if(b){b.click();return 'ok';}"
        + "if(isFinite(v.duration))v.currentTime=Math.max(0,Math.min(v.duration-1,v.currentTime+(k==='next'?10:-10)));"
        + "return 'ok';})";

    /** Steering-wheel media key: acts on the video on screen; without one, on the phone's own player. */
    public void handleMediaKey(final int key) {
        String action = key == android.view.KeyEvent.KEYCODE_MEDIA_NEXT ? "next"
            : key == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS ? "prev" : "toggle";
        if (webView == null) { CastService.sendPhoneMediaKey(getContext(), key); return; }
        webView.evaluateJavascript(MEDIA_JS + "('" + action + "')", new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String val) {
                if (val == null || !val.contains("ok")) CastService.sendPhoneMediaKey(getContext(), key);
            }
        });
    }

    private boolean pausedForVoice = false;

    /** The recognizer must hear the driver, not the video. */
    public void pauseForVoice() {
        if (webView == null) return;
        webView.evaluateJavascript("(function(){var r=0;document.querySelectorAll('video').forEach(function(v){if(!v.paused){v.pause();v.hackuraVoice=1;r=1;}});return r;})()", null);
        pausedForVoice = true;
    }

    public void resumeAfterVoice() {
        if (!pausedForVoice || webView == null) return;
        pausedForVoice = false;
        webView.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){if(v.hackuraVoice){v.hackuraVoice=0;v.play();}})", null);
    }

    public void onVoiceTranscript(String text) {
        setVoiceStatus(null);
        if (text == null || text.trim().isEmpty()) { resumeAfterVoice(); return; }
        pausedForVoice = false;
        String host = webView == null || webView.getUrl() == null ? null : Uri.parse(webView.getUrl()).getHost();
        if ((keyboardPanel == null || keyboardPanel.getVisibility() != View.VISIBLE)
                && ("youtube.com".equals(host) || "m.youtube.com".equals(host) || "www.youtube.com".equals(host))) {
            loadUrlOrSearch("https://m.youtube.com/results?search_query=" + Uri.encode(text.trim()));
            return;
        }
        if (keyboardPanel != null && keyboardPanel.getVisibility() == View.VISIBLE) {
            if (kbBuffer.length() > 0) kbBuffer.append(' ');
            kbBuffer.append(text.trim());
            if (kbPreview != null) kbPreview.setText(kbBuffer.toString());
        } else {
            loadUrlOrSearch(text.trim());
        }
    }

    public void typeInPageFromRemote(String text) {
        if (text == null || text.trim().isEmpty()) return;
        injectTextIntoPage(text.trim(), true);
    }

    private void injectTextIntoPage(String text, boolean submit) {
        if (webView == null || text == null) return;
        String escaped = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "");
        String js = "(function(txt,sub){"
            + "var el=document.activeElement;"
            + "if(!el||(el.tagName!=='INPUT'&&el.tagName!=='TEXTAREA'&&!el.isContentEditable)){"
            + "el=document.querySelector('input[type=search],input[name=search_query],input[type=text],input[type=email],input[type=password],input:not([type=hidden])');"
            + "}"
            + "if(!el)return;"
            + "el.focus();"
            + "var proto=el.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;"
            + "var d=Object.getOwnPropertyDescriptor(proto,'value');"
            + "if(d&&d.set)d.set.call(el,txt);else el.value=txt;"
            + "el.dispatchEvent(new Event('input',{bubbles:true}));"
            + "el.dispatchEvent(new Event('change',{bubbles:true}));"
            + "if(sub){if(el.form){try{el.form.requestSubmit?el.form.requestSubmit():el.form.submit();}catch(e){}}else{"
            + "el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));"
            + "el.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));"
            + "}}"
            + "})('" + escaped + "'," + (submit ? "true" : "false") + ");";
        webView.evaluateJavascript(js, null);
    }

    public void handleBack() {
        if (keyboardPanel != null && keyboardPanel.getVisibility() == View.VISIBLE) {
            keyboardPanel.setVisibility(View.GONE);
            showToolbarTemporarily();
            return;
        }
        if (appsHomePanel != null && appsHomePanel.getVisibility() == View.VISIBLE) {
            if (webView != null && webView.getUrl() != null && !webView.getUrl().isEmpty()) {
                hideAppsHome();
                showToolbarTemporarily();
            }
            return;
        }
        if (customView != null) {
            exitCustomFullscreen();
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            // Return directly to the native Precision Launcher on the car (never the legacy in-browser menu)
            if (callbacks != null) callbacks.onExitToAa();
        }
    }

    private void exitCustomFullscreen() {
        if (customView == null) return;
        fullscreenContainer.removeAllViews();
        fullscreenContainer.setVisibility(View.GONE);
        mainColumn.setVisibility(View.VISIBLE);
        customView = null;
        if (customViewCallback != null) {
            try { customViewCallback.onCustomViewHidden(); } catch (Exception ignored) { }
            customViewCallback = null;
        }
        showToolbarTemporarily();
    }

    static String sessionDomainKey(String url) {
        if (url == null) return "";
        try {
            String host = Uri.parse(url).getHost();
            if (host == null) return "";
            host = host.toLowerCase();
            if (host.equals("music.youtube.com")) return "yt_music";
            if (host.contains("youtube.com") || host.contains("youtu.be")) return "youtube";
            if (host.contains("plex.tv")) return "plex";
            if (host.contains("netflix.com")) return "netflix";
            if (host.contains("crunchyroll.com")) return "crunchyroll";
            if (host.contains("spotify.com")) return "spotify";
            if (host.contains("primevideo.com")) return "prime";
            if (host.contains("disneyplus.com")) return "disney";
            if (host.contains("hulu.com")) return "hulu";
            if (host.contains("max.com")) return "max";
            if (host.contains("twitch.tv")) return "twitch";
            if (host.contains("google.com")) return "browser";
            if (host.startsWith("www.")) host = host.substring(4);
            if (host.startsWith("m.")) host = host.substring(2);
            return host;
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isAppRootUrl(String url) {
        if (url == null) return false;
        try {
            Uri u = Uri.parse(url.trim());
            String path = u.getPath();
            String query = u.getQuery();
            return (path == null || path.isEmpty() || "/".equals(path))
                && (query == null || query.isEmpty());
        } catch (Exception e) {
            return false;
        }
    }

    private static String applyYoutubeTimestamp(String url, int seconds) {
        if (url == null || seconds < 3) return url;
        if (!url.contains("youtube.com/watch") && !url.contains("youtu.be/")) return url;
        try {
            Uri u = Uri.parse(url);
            Uri.Builder b = u.buildUpon().clearQuery();
            for (String name : u.getQueryParameterNames()) {
                if ("t".equals(name)) continue;
                String v = u.getQueryParameter(name);
                if (v != null) b.appendQueryParameter(name, v);
            }
            b.appendQueryParameter("t", seconds + "s");
            return b.build().toString();
        } catch (Exception e) {
            return url;
        }
    }

    static void saveSessionUrl(Context ctx, String url, int videoSeconds) {
        if (ctx == null || url == null) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        String lower = url.toLowerCase();
        if (lower.contains("accounts.google.") || lower.contains("/login") || lower.contains("/signin")) return;
        String key = sessionDomainKey(url);
        if (key.isEmpty()) return;
        String toSave = applyYoutubeTimestamp(url, videoSeconds);
        // If we are polling video time (-1 when only navigating), keep existing timestamp if same video URL
        android.content.SharedPreferences sp = ctx.getSharedPreferences(SESSION_PREFS, Context.MODE_PRIVATE);
        if (videoSeconds < 0) {
            String prev = sp.getString("url_" + key, "");
            if (prev.startsWith(url) && prev.contains("t=")) toSave = prev;
        }
        sp.edit()
            .putString("url_" + key, toSave)
            .putLong("ts_" + key, System.currentTimeMillis())
            .apply();
    }

    static String resolveResumeUrl(Context ctx, String requestedUrl) {
        if (ctx == null || requestedUrl == null || !isAppRootUrl(requestedUrl)) return requestedUrl;
        String key = sessionDomainKey(requestedUrl);
        if (key.isEmpty()) return requestedUrl;
        android.content.SharedPreferences sp = ctx.getSharedPreferences(SESSION_PREFS, Context.MODE_PRIVATE);
        String saved = sp.getString("url_" + key, "");
        long ts = sp.getLong("ts_" + key, 0L);
        if (!saved.isEmpty() && (System.currentTimeMillis() - ts) < SESSION_TTL_MS) {
            Log.i(TAG, "Resuming saved session for " + key + " -> " + saved);
            return saved;
        }
        return requestedUrl;
    }

    public String getActiveDomainKey() {
        if (activeAppKey != null && !activeAppKey.isEmpty()) return activeAppKey;
        if (webView == null) return "";
        String u = webView.getUrl();
        if (u == null || u.isEmpty()) u = initialUrl;
        return sessionDomainKey(u);
    }

    /**
     * Leaves the car screen while preserving up to 4 apps in warmPool.
     * keepAudio: the open video or song goes on playing (sound only) until the driver opens another
     * car app, another player takes the sound, or the vehicle disconnects.
     */
    public void suspendForStandby(boolean keepAudio) {
        uiHandler.removeCallbacks(watchPlaying);
        uiHandler.removeCallbacks(pollVideoState);
        uiHandler.removeCallbacks(pollMediaMeta);
        uiHandler.removeCallbacks(autoHideToolbar);
        uiHandler.removeCallbacks(framePulseTick);
        if (webView != null) {
            if (keepAudio) {
                mediaBgMode = true;
                uiHandler.postDelayed(pollVideoState, 5000L); // keeps saving the position
                uiHandler.postDelayed(pollMediaMeta, 2500L); // keeps MID/HUD & launcher Now Playing live
            } else {
                mediaEpoch++;
                mediaBgMode = false;
                pauseMediaIn(webView);
                emitMediaStopped();
            }
            try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
        } else {
            mediaEpoch++;
            emitMediaStopped();
        }
    }

    /** Instant wake from minimized state: resumes active app OR switches instantaneously across the 4-app warm pool! */
    public void resumeFromStandby(String newAppUrl) {
        try {
            if (newAppUrl != null && !newAppUrl.trim().isEmpty()) {
                openOrSwitchApp(newAppUrl.trim(), true);
            } else if (webView != null) {
                webView.setVisibility(View.VISIBLE);
                try { webView.onResume(); } catch (Exception ignored) { }
                webView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');if(v&&v.paused){try{v.play();}catch(e){}}})()",
                    null);
                pulseSurfaceFrames();
            }
            if (root != null) {
                root.invalidate();
                root.requestLayout();
            }
        } catch (Exception ignored) { }
        showToolbarTemporarily();
        uiHandler.removeCallbacks(pollVideoState);
        uiHandler.postDelayed(pollVideoState, 5000L);
        uiHandler.removeCallbacks(watchPlaying);
        uiHandler.post(watchPlaying);
        mediaEpoch++;
        mediaBgMode = false;
        uiHandler.removeCallbacks(pollMediaMeta);
        uiHandler.postDelayed(pollMediaMeta, 1200L);
    }

    public void teardown() {
        mediaEpoch++;
        emitMediaStopped();
        uiHandler.removeCallbacksAndMessages(null);
        exitCustomFullscreen();
        try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
        for (WebView wv : warmPool.values()) {
            if (wv == null) continue;
            try {
                String cur = wv.getUrl();
                if (cur != null) saveSessionUrl(getContext(), cur, -1);
                if (webContainer != null) webContainer.removeView(wv);
                wv.loadUrl("about:blank");
                wv.onPause();
                wv.destroy();
            } catch (Exception ignored) { }
        }
        warmPool.clear();
        webView = null;
        try { dismiss(); } catch (Exception ignored) { }
    }
}
