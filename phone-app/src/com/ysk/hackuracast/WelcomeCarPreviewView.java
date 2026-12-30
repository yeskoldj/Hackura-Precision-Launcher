package com.ysk.hackuracast;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Real 3D Welcome Car Studio viewport for Hackura Precision Launcher.
 * Plays the actual bundled 1920x720 3D Blender HKW1 welcome animation (zero extra APK bytes)
 * inside a rounded OLED studio frame with an instant real-3D hero frame poster (zero black flash),
 * interactive Live 3D play/pause control, and a clean OLED Precision crest for Vehicle-Neutral mode.
 */
final class WelcomeCarPreviewView extends FrameLayout implements TextureView.SurfaceTextureListener {

    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    private static final LruCache<String, Bitmap> FRAME_CACHE = new LruCache<String, Bitmap>(6);

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final NeutralCrestCanvas neutralView;
    private final ImageView posterView;
    private final TextureView videoView;
    private final View scrimTop;
    private final View scrimBottom;
    private final View borderOverlay;
    private final TextView modelBadge;
    private final TextView paintTitle;
    private final TextView animPill;
    private final LinearLayout playTogglePill;
    private final PrecisionIcons.IconView playToggleIcon;
    private final TextView playToggleText;

    private String boundCarId = WelcomeCars.NEUTRAL_ID;
    private int boundAnim = 1;
    private int boundGlow = PrecisionUi.ACCENT_CYAN;
    private int bindSeq = 0;

    private boolean viewportActive = false;
    private boolean userPaused = false;
    private File currentMp4 = null;
    private Surface videoSurface = null;
    private MediaPlayer mediaPlayer = null;
    private int videoW = 1920;
    private int videoH = 720;

    WelcomeCarPreviewView(Context ctx) {
        super(ctx);
        setBackgroundColor(0xFF04060A);
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
            }
        });

        // 1) Vehicle-Neutral procedural OLED Precision studio canvas
        neutralView = new NeutralCrestCanvas(ctx);
        addView(neutralView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // 2) Real 3D Blender hero frame poster (instant, zero black flash, shown in Off mode too)
        posterView = new ImageView(ctx);
        posterView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        posterView.setBackgroundColor(0xFF030508);
        addView(posterView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // 3) Live 3D H.264 video surface playing the exact bundled .hkw clip
        videoView = new TextureView(ctx);
        videoView.setAlpha(0f);
        videoView.setSurfaceTextureListener(this);
        addView(videoView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // 4) Subtle studio top & bottom scrims so badges stay legible without hiding the car
        scrimTop = new View(ctx);
        GradientDrawable topGrad = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xCC04070E, 0x0004070E });
        scrimTop.setBackground(topGrad);
        addView(scrimTop, new LayoutParams(LayoutParams.MATCH_PARENT, dp(48), Gravity.TOP));

        scrimBottom = new View(ctx);
        GradientDrawable botGrad = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
            new int[] { 0xE604070E, 0x6604070E, 0x0004070E });
        scrimBottom.setBackground(botGrad);
        addView(scrimBottom, new LayoutParams(LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM));

        // 5) Top-left vehicle model badge
        modelBadge = new TextView(ctx);
        modelBadge.setTextSize(10.5f);
        modelBadge.setTextColor(0xFFE2E8F0);
        modelBadge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        modelBadge.setLetterSpacing(0.06f);
        modelBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        LayoutParams badgeLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        badgeLp.setMargins(dp(12), dp(10), dp(12), 0);
        addView(modelBadge, badgeLp);

        // 6) Bottom metadata row (left: OEM paint + animation pill; right: Live 3D play/pause pill)
        LinearLayout bottomRow = new LinearLayout(ctx);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.BOTTOM);
        bottomRow.setPadding(dp(12), 0, dp(12), dp(10));

        LinearLayout leftMeta = new LinearLayout(ctx);
        leftMeta.setOrientation(LinearLayout.VERTICAL);

        paintTitle = new TextView(ctx);
        paintTitle.setTextSize(13.5f);
        paintTitle.setTextColor(PrecisionUi.TEXT_PRIMARY);
        paintTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        paintTitle.setSingleLine(true);
        leftMeta.addView(paintTitle);

        animPill = new TextView(ctx);
        animPill.setTextSize(11f);
        animPill.setTextColor(0xFF93C5FD);
        animPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        animPill.setPadding(0, dp(1), 0, 0);
        leftMeta.addView(animPill);

        bottomRow.addView(leftMeta, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        playTogglePill = new LinearLayout(ctx);
        playTogglePill.setOrientation(LinearLayout.HORIZONTAL);
        playTogglePill.setGravity(Gravity.CENTER_VERTICAL);
        playTogglePill.setPadding(dp(10), dp(6), dp(12), dp(6));
        playTogglePill.setBackground(PrecisionUi.rounded(0xAA0C1526, dp(14), 0x5538BDF8, dp(1)));
        playToggleIcon = new PrecisionIcons.IconView(ctx, PrecisionIcons.ICON_PAUSE, 13, 0xFFE2E8F0);
        playToggleText = new TextView(ctx);
        playToggleText.setTextSize(10.5f);
        playToggleText.setTextColor(0xFFE2E8F0);
        playToggleText.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        playToggleText.setPadding(dp(5), 0, 0, 0);
        playTogglePill.addView(playToggleIcon);
        playTogglePill.addView(playToggleText);
        bottomRow.addView(playTogglePill);

        addView(bottomRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // 7) Subtle tinted OLED rim border over the rounded viewport
        borderOverlay = new View(ctx);
        addView(borderOverlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Tap anywhere on the 3D studio card to toggle live 3D playback
        setClickable(true);
        setOnClickListener(v -> {
            if (PhoneUiPolicy.MODEL_NEUTRAL.equals(PhoneUiPolicy.modelForCarId(boundCarId))) return;
            userPaused = !userPaused;
            if (!userPaused && boundAnim == 0) {
                // Allow explicit preview tap even when welcome animation is set to Off
                startPlaybackIfReady(true);
            } else {
                syncPlaybackState();
            }
            updatePlayToggleUi();
        });
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = Math.max(dp(168), Math.round(w * 0.48f));
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        applyVideoAspectTransform();
    }

    /** Called by MainActivity when Cockpit tab visibility or Activity resume/pause changes. */
    void setViewportActive(boolean active) {
        if (this.viewportActive == active) return;
        this.viewportActive = active;
        if (!active) {
            releasePlayer();
        } else {
            syncPlaybackState();
        }
        updatePlayToggleUi();
    }

    void bind(String carId, int welcomeAnim) {
        String normId = (carId == null) ? WelcomeCars.NEUTRAL_ID : carId.trim();
        boolean clipChanged = !normId.equals(this.boundCarId) || (welcomeAnim != this.boundAnim);
        this.boundCarId = normId;
        this.boundAnim = welcomeAnim;
        if (clipChanged) {
            this.userPaused = (welcomeAnim == 0);
        }

        String model = PhoneUiPolicy.modelForCarId(normId);
        PhoneUiPolicy.PaintOption paint = PhoneUiPolicy.findPaint(normId);
        this.boundGlow = (paint != null) ? paint.glowColor : PrecisionUi.ACCENT_CYAN;

        String badgeLabel = (PhoneUiPolicy.modelDisplayName(model) + " \u00B7 " + PhoneUiPolicy.modelYearBadge(model))
            .toUpperCase(Locale.US);
        modelBadge.setText(badgeLabel);
        modelBadge.setBackground(PrecisionUi.rounded(0xAA0A111F, dp(8), (boundGlow & 0x00FFFFFF) | 0x66000000, dp(1)));
        borderOverlay.setBackground(PrecisionUi.rounded(Color.TRANSPARENT, dp(16), (boundGlow & 0x00FFFFFF) | 0x55000000, dp(1)));

        if (welcomeAnim == 0) animPill.setText("Welcome Off  \u00B7  3D Studio Still");
        else if (welcomeAnim == 2) animPill.setText("Sport 3D Animation  \u00B7  5s");
        else animPill.setText("Precision 3D Animation  \u00B7  3s");

        if (PhoneUiPolicy.MODEL_NEUTRAL.equals(model)) {
            paintTitle.setText("Vehicle-Neutral Precision Intro");
            neutralView.setVisibility(VISIBLE);
            posterView.setVisibility(GONE);
            videoView.setVisibility(GONE);
            playTogglePill.setVisibility(GONE);
            currentMp4 = null;
            releasePlayer();
            return;
        }

        paintTitle.setText(paint != null ? (paint.fullName + " \u00B7 " + paint.oemCode) : "Majestic Black Pearl \u00B7 NH-893P");
        neutralView.setVisibility(GONE);
        posterView.setVisibility(VISIBLE);
        videoView.setVisibility(VISIBLE);
        playTogglePill.setVisibility(VISIBLE);
        updatePlayToggleUi();

        if (!clipChanged && currentMp4 != null && currentMp4.isFile()) {
            syncPlaybackState();
            return;
        }

        final int seq = ++bindSeq;
        final int style = (welcomeAnim == 2) ? 2 : 1;
        final String cacheKey = normId + "-" + style;
        final Context appCtx = getContext().getApplicationContext();

        releasePlayer();
        videoView.setAlpha(0f);

        Bitmap cachedFrame = FRAME_CACHE.get(cacheKey);
        if (cachedFrame != null && !cachedFrame.isRecycled()) {
            posterView.setImageBitmap(cachedFrame);
        }

        LOADER.execute(() -> {
            File mp4 = null;
            Bitmap hero = FRAME_CACHE.get(cacheKey);
            try {
                mp4 = WelcomeCars.extractVideoToCache(appCtx, normId, style);
                if (mp4 != null && (hero == null || hero.isRecycled())) {
                    hero = extractHeroFrame(mp4, style);
                    if (hero != null) FRAME_CACHE.put(cacheKey, hero);
                }
            } catch (Exception ignored) { }
            final File readyMp4 = mp4;
            final Bitmap readyHero = hero;
            mainHandler.post(() -> {
                if (seq != bindSeq) return;
                if (readyHero != null && !readyHero.isRecycled()) {
                    posterView.setImageBitmap(readyHero);
                }
                currentMp4 = readyMp4;
                syncPlaybackState();
                updatePlayToggleUi();
            });
        });
    }

    private static Bitmap extractHeroFrame(File mp4, int style) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(mp4.getAbsolutePath());
            // Precision (3s): ~1.7s shows full 3D car illuminated; Sport (5s): ~3.1s
            long targetUs = (style == 2) ? 3100000L : 1700000L;
            Bitmap raw = mmr.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (raw == null) raw = mmr.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (raw == null) return null;
            // Scale cleanly to max 960px wide to keep RAM tiny on all phones
            int maxW = 960;
            if (raw.getWidth() > maxW) {
                int sh = Math.max(1, Math.round(raw.getHeight() * (maxW / (float) raw.getWidth())));
                Bitmap scaled = Bitmap.createScaledBitmap(raw, maxW, sh, true);
                if (scaled != raw) raw.recycle();
                return scaled;
            }
            return raw;
        } catch (Exception ignored) {
            return null;
        } finally {
            try { mmr.release(); } catch (Exception ignored) { }
        }
    }

    private void syncPlaybackState() {
        boolean shouldPlay = viewportActive && !userPaused && currentMp4 != null && currentMp4.isFile()
            && !PhoneUiPolicy.MODEL_NEUTRAL.equals(PhoneUiPolicy.modelForCarId(boundCarId));
        if (!shouldPlay) {
            if (mediaPlayer != null) {
                try {
                    if (mediaPlayer.isPlaying()) mediaPlayer.pause();
                } catch (Exception ignored) { }
            }
            return;
        }
        startPlaybackIfReady(false);
    }

    private void startPlaybackIfReady(boolean forceRestart) {
        if (!viewportActive || currentMp4 == null || !currentMp4.isFile()) return;
        if (!videoView.isAvailable()) return;
        if (videoSurface == null) {
            SurfaceTexture st = videoView.getSurfaceTexture();
            if (st == null) return;
            videoSurface = new Surface(st);
        }
        if (mediaPlayer != null && !forceRestart) {
            try {
                if (!mediaPlayer.isPlaying()) mediaPlayer.start();
                videoView.setAlpha(1f);
                return;
            } catch (Exception ignored) {
                releasePlayer();
            }
        }
        releasePlayer();
        try {
            final MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(currentMp4.getAbsolutePath());
            mp.setSurface(videoSurface);
            mp.setVolume(0f, 0f);
            mp.setLooping(true);
            mp.setOnVideoSizeChangedListener((player, width, height) -> {
                if (width > 0 && height > 0) {
                    videoW = width;
                    videoH = height;
                    applyVideoAspectTransform();
                }
            });
            mp.setOnInfoListener((player, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    videoView.animate().alpha(1f).setDuration(180).start();
                }
                return false;
            });
            mp.setOnPreparedListener(player -> {
                if (player != mediaPlayer || !viewportActive || userPaused) return;
                applyVideoAspectTransform();
                try { player.start(); } catch (Exception ignored) { }
            });
            mp.setOnErrorListener((player, what, extra) -> {
                videoView.setAlpha(0f);
                return true;
            });
            mediaPlayer = mp;
            mp.prepareAsync();
        } catch (Exception ignored) {
            releasePlayer();
        }
    }

    private void applyVideoAspectTransform() {
        int vw = videoView.getWidth();
        int vh = videoView.getHeight();
        if (vw <= 0 || vh <= 0 || videoW <= 0 || videoH <= 0) return;
        float viewRatio = vw / (float) vh;
        float vidRatio = videoW / (float) videoH;
        float scaleX = 1f;
        float scaleY = 1f;
        if (vidRatio > viewRatio) {
            // Fit full width of 1920x720 3D car cleanly without cropping front/rear
            scaleY = viewRatio / vidRatio;
        } else {
            scaleX = vidRatio / viewRatio;
        }
        Matrix m = new Matrix();
        m.setScale(scaleX, scaleY, vw * 0.5f, vh * 0.5f);
        videoView.setTransform(m);
    }

    private void updatePlayToggleUi() {
        boolean playing = viewportActive && !userPaused && currentMp4 != null;
        playToggleIcon.setIcon(playing ? PrecisionIcons.ICON_PAUSE : PrecisionIcons.ICON_PLAY);
        playToggleIcon.setTint(playing ? 0xFF38BDF8 : 0xFFE2E8F0);
        playToggleText.setText(playing ? "LIVE 3D" : "PLAY 3D");
    }

    void releasePlayer() {
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) { }
            try { mediaPlayer.release(); } catch (Exception ignored) { }
            mediaPlayer = null;
        }
        if (videoView != null) {
            videoView.animate().cancel();
            videoView.setAlpha(0f);
        }
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        if (videoSurface != null) {
            try { videoSurface.release(); } catch (Exception ignored) { }
        }
        videoSurface = new Surface(surface);
        applyVideoAspectTransform();
        syncPlaybackState();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        applyVideoAspectTransform();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        releasePlayer();
        if (videoSurface != null) {
            try { videoSurface.release(); } catch (Exception ignored) { }
            videoSurface = null;
        }
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surface) { }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        releasePlayer();
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    /** Clean OLED studio backdrop for the Vehicle-Neutral first-time Precision crest. */
    private static final class NeutralCrestCanvas extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint chevron = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path crest = new Path();
        private final RectF r = new RectF();

        NeutralCrestCanvas(Context ctx) {
            super(ctx);
            ring.setStyle(Paint.Style.STROKE);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = getResources().getDisplayMetrics().density;
            r.set(0, 0, w, h);
            bg.setShader(new LinearGradient(0, 0, w, h, 0xFF0A111F, 0xFF04070D, Shader.TileMode.CLAMP));
            c.drawRect(r, bg);

            float cx = w * 0.5f;
            float cy = h * 0.46f;
            glow.setShader(new RadialGradient(cx, cy, Math.max(85 * d, w * 0.34f),
                0x3838BDF8, 0x0038BDF8, Shader.TileMode.CLAMP));
            c.drawRect(r, glow);

            float rad = 32f * d;
            ring.setColor(0xAA38BDF8);
            ring.setStrokeWidth(2.2f * d);
            c.drawCircle(cx, cy, rad, ring);

            ring.setColor(0x66E11D48);
            ring.setStrokeWidth(1.3f * d);
            c.drawCircle(cx, cy, rad * 0.74f, ring);

            crest.reset();
            crest.moveTo(cx, cy - rad * 0.46f);
            crest.lineTo(cx + rad * 0.36f, cy + rad * 0.34f);
            crest.lineTo(cx, cy + rad * 0.14f);
            crest.lineTo(cx - rad * 0.36f, cy + rad * 0.34f);
            crest.close();
            chevron.setColor(0xFFE2E8F0);
            c.drawPath(crest, chevron);
        }
    }
}
