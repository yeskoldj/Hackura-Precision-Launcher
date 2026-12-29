package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.media.MediaPlayer;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Independent cinematic welcome overlay mounted directly on AaOverlayService's container.
 * - When no vehicle model/color has been selected yet (or before a selected 3D pack finishes caching),
 *   renders a premium, vehicle-neutral "Hackura Precision" cinematic intro (zero extra media bloat,
 *   instant 0ms startup, 60fps hardware-safe Canvas animation).
 * - Once the driver selects their vehicle & color in Hackura Launcher, plays their locally cached
 *   personalized 3D vehicle pack from WelcomeStore with zero phone required.
 *
 * Android Auto and Hands-Free Standby initialize silently underneath. Any manual skip, reverse
 * camera / OEM priority event, or screen-off ends this layer cleanly.
 */
class WelcomeLayer extends FrameLayout implements TextureView.SurfaceTextureListener {
    private static final String TAG = "HackuraWelcome";
    /** Longest wait for the first frame of a video pack before gracefully exiting. */
    private static final long START_LIMIT_MS = 8000L;
    private static final int CENTER_X = 1470, TEXT_WIDTH = 840, TEXT_TOP = 470;

    private final int style;
    /** Cached personalized vehicle pack; null plays the vehicle-neutral Hackura Precision intro. */
    private final WelcomePack pack;
    private final int accentColor;
    private final TextView greeting;
    private final View line;
    private NeutralPrecisionStage neutralStage;
    private MediaPlayer player;
    private Surface surface;
    private boolean started, finished;

    private final Runnable late = new Runnable() { public void run() { if (!started) finish("late"); } };
    private final Runnable showGreeting = new Runnable() { public void run() {
        greeting.animate().alpha(1f).translationY(0f).setDuration(320L).start();
        line.animate().alpha(0.95f).scaleX(1f).setDuration(320L).start();
    } };
    private final Runnable leave = new Runnable() { public void run() {
        animate().alpha(0f).setDuration(340L).withEndAction(new Runnable() { public void run() { finish("done"); } }).start();
    } };

    WelcomeLayer(Context context, int style, WelcomePack pack, String name, int accent) {
        super(context);
        this.style = style;
        this.pack = pack;
        this.accentColor = accent;
        setClickable(true);
        setFocusable(false);
        setFocusableInTouchMode(false);

        String owner = CockpitLogic.ownerName(name);
        boolean neutral = (pack == null);

        if (neutral) {
            setBackgroundColor(0xFF04060B);
            neutralStage = new NeutralPrecisionStage(context, style == CockpitLogic.WELCOME_SPORT, accentColor);
            addView(neutralStage, new LayoutParams(-1, -1));
        } else {
            TextureView video = new TextureView(context);
            video.setOpaque(false); // underlying UI stays clean until the first decoded frame arrives
            video.setSurfaceTextureListener(this);
            addView(video, new LayoutParams(-1, -1));
        }

        int center = neutral ? 960 : pack.centerX;
        int room = neutral ? 1080 : pack.textWidth;
        int top = neutral ? 462 : pack.textTop;

        greeting = new TextView(context);
        greeting.setText(owner.isEmpty() ? "WELCOME" : "WELCOME, " + owner.toUpperCase(java.util.Locale.US));
        greeting.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        greeting.setTextColor(0xFFF5F7FF);
        greeting.setSingleLine(true);
        greeting.setGravity(Gravity.CENTER);
        greeting.setLetterSpacing(0.18f);
        float size = neutral ? 40f : 46f;
        greeting.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        float wide = greeting.getPaint().measureText(greeting.getText().toString());
        if (wide > room) {
            greeting.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * room / wide);
            wide = room;
        }
        LayoutParams text = new LayoutParams(room + 40, 88);
        text.leftMargin = center - (room + 40) / 2;
        text.topMargin = top;
        greeting.setAlpha(0f);
        greeting.setTranslationY(10f);
        addView(greeting, text);

        line = new View(context);
        line.setBackgroundColor(accentColor);
        line.setAlpha(0f);
        line.setScaleX(0f);
        int ruleW = Math.max(180, Math.round(wide));
        LayoutParams rule = new LayoutParams(ruleW, 3);
        rule.leftMargin = center - ruleW / 2;
        rule.topMargin = top + 86;
        addView(line, rule);

        if (neutral) {
            // Vehicle-neutral Precision intro starts immediately on first layout/render (0ms decoder wait)
            post(new Runnable() {
                @Override public void run() { startNeutralIntro(); }
            });
        } else {
            postDelayed(late, START_LIMIT_MS);
        }
    }

    private void startNeutralIntro() {
        if (started || finished) return;
        started = true;
        onFirstFrame();
        if (neutralStage != null) neutralStage.begin();
        boolean sport = (style == CockpitLogic.WELCOME_SPORT);
        postDelayed(showGreeting, sport ? 950L : 800L);
        postDelayed(leave, sport ? 3200L : 2650L);
        Log.i(TAG, "WELCOME_START mode=neutral style=" + style);
    }

    boolean isNeutral() { return pack == null; }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        if (finished || pack == null) return;
        try {
            surface = new Surface(texture);
            player = new MediaPlayer();
            java.io.File saved = WelcomeStore.file(getContext(), style);
            java.io.FileInputStream in = new java.io.FileInputStream(saved);
            try { player.setDataSource(in.getFD(), pack.videoAt, saved.length() - pack.videoAt); } finally { in.close(); }
            player.setSurface(surface);
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    if (!started) WelcomeStore.file(getContext(), style).delete(); // damaged: phone will re-sync
                    finish("error " + what + "/" + extra); return true; }
            });
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer mp) { if (!finished) mp.start(); }
            });
            player.prepareAsync();
        } catch (Exception e) { finish("no player: " + e); }
    }

    /** First frame on screen: the greeting and exit are timed from here, not from the request. */
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
        if (started || finished || pack == null) return;
        started = true;
        setBackgroundColor(0xFF000000);
        removeCallbacks(late);
        onFirstFrame();
        postDelayed(showGreeting, pack.greetingAt);
        postDelayed(leave, pack.leaveAt);
        Log.i(TAG, "WELCOME_START mode=pack style=" + style + " car=" + pack.id);
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) { finish("surface gone"); return true; }

    boolean active() { return !finished; }
    void onFirstFrame() { }
    void onFailed(String why) { }
    void onDone(String why) { }

    /** Safe to call at any moment and more than once. */
    void finish(String why) {
        if (finished) return;
        finished = true;
        if (!started) onFailed(why);
        removeCallbacks(late); removeCallbacks(showGreeting); removeCallbacks(leave);
        if (neutralStage != null) neutralStage.stop();
        animate().cancel();
        setVisibility(GONE);
        final MediaPlayer old = player; final Surface oldSurface = surface;
        player = null; surface = null;
        // release() can wait on the decoder: keep it off the thread that draws and answers the touchpad
        if (old != null) new Thread(new Runnable() { public void run() {
            try { old.release(); } catch (RuntimeException ignored) { }
            if (oldSurface != null) oldSurface.release();
        } }, "Hackura-welcome-release").start();
        Log.i(TAG, "WELCOME_END " + why);
        onDone(why);
        post(new Runnable() { public void run() {
            if (getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) getParent()).removeView(WelcomeLayer.this);
        } });
    }

    /**
     * Hardware-safe, zero-allocation vehicle-neutral "Hackura Precision" cinematic stage (1920x720).
     * Draws an obsidian studio backdrop, radial theme glow, converging precision horizon beams,
     * geometric Precision crest, and crisp HACKURA / PRECISION EDITION typography.
     */
    private static final class NeutralPrecisionStage extends View {
        private final boolean sport;
        private final int accent;
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint beamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint crestPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private long startMs = 0L;
        private boolean running = false;
        private int lastW = 0, lastH = 0;

        private final Runnable frame = new Runnable() {
            @Override public void run() {
                if (!running) return;
                invalidate();
                postDelayed(this, 16L);
            }
        };

        NeutralPrecisionStage(Context ctx, boolean sport, int accent) {
            super(ctx);
            this.sport = sport;
            this.accent = accent;
            crestPaint.setStyle(Paint.Style.STROKE);
            crestPaint.setStrokeCap(Paint.Cap.ROUND);
            crestPaint.setStrokeJoin(Paint.Join.ROUND);
            tickPaint.setStyle(Paint.Style.STROKE);
            tickPaint.setStrokeWidth(1.5f);
            titlePaint.setTypeface(Typeface.create("sans-serif-light", Typeface.BOLD));
            titlePaint.setTextAlign(Paint.Align.CENTER);
            titlePaint.setTextSize(82f);
            titlePaint.setLetterSpacing(0.28f);
            subPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            subPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setTextSize(22f);
            subPaint.setLetterSpacing(0.42f);
        }

        void begin() {
            startMs = SystemClock.elapsedRealtime();
            running = true;
            removeCallbacks(frame);
            post(frame);
        }

        void stop() {
            running = false;
            removeCallbacks(frame);
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            long elapsed = startMs > 0L ? Math.max(0L, SystemClock.elapsedRealtime() - startMs) : 0L;
            float dur = sport ? 3000f : 2450f;
            float t = Math.min(1f, elapsed / dur);
            float easeOut = 1f - (1f - Math.min(1f, elapsed / 1100f)) * (1f - Math.min(1f, elapsed / 1100f)) * (1f - Math.min(1f, elapsed / 1100f));
            float cx = w * 0.5f;
            float horizonY = h * 0.43f;

            if (w != lastW || h != lastH) {
                lastW = w; lastH = h;
                glowPaint.setShader(new RadialGradient(
                    cx, horizonY, w * 0.46f,
                    new int[] { withAlpha(accent, sport ? 0x52 : 0x3C), withAlpha(accent, 0x10), 0x0004060B },
                    new float[] { 0f, 0.52f, 1f },
                    Shader.TileMode.CLAMP));
                beamPaint.setShader(new LinearGradient(
                    w * 0.10f, horizonY, w * 0.90f, horizonY,
                    new int[] { 0x00FFFFFF, withAlpha(accent, 0xEE), 0xFFFFFFFF, withAlpha(accent, 0xEE), 0x00FFFFFF },
                    new float[] { 0f, 0.25f, 0.5f, 0.75f, 1f },
                    Shader.TileMode.CLAMP));
            }

            // 1. Ambient studio radial glow
            float pulse = sport ? (0.85f + 0.15f * (float) Math.sin(elapsed * 0.006)) : 1f;
            glowPaint.setAlpha(Math.round(255f * Math.min(1f, elapsed / 650f) * pulse));
            c.drawRect(0f, 0f, w, h, glowPaint);

            // 2. Subtle precision horizon scale ticks
            int tickAlpha = Math.round(52f * easeOut);
            tickPaint.setColor(withAlpha(0xFFFFFFFF, tickAlpha));
            float halfSpan = w * 0.36f * easeOut;
            for (int i = -10; i <= 10; i++) {
                float tx = cx + (i / 10f) * halfSpan;
                float th = (i == 0 || Math.abs(i) == 5 || Math.abs(i) == 10) ? 10f : 5f;
                c.drawLine(tx, horizonY - th, tx, horizonY + th, tickPaint);
            }

            // 3. Converging specular horizon light beam
            beamPaint.setStrokeWidth(sport ? 3.5f : 2.5f);
            beamPaint.setAlpha(Math.round(235f * easeOut));
            c.drawLine(cx - halfSpan, horizonY, cx + halfSpan, horizonY, beamPaint);

            // 4. Precision geometric diamond caliper emblem above wordmark
            float crestAlpha = Math.min(1f, Math.max(0f, (elapsed - 120f) / 620f));
            float emblemY = horizonY - 124f;
            float r = 34f * (0.82f + 0.18f * easeOut);
            crestPaint.setStrokeWidth(3f);
            crestPaint.setColor(withAlpha(accent, Math.round(240f * crestAlpha)));
            c.drawLine(cx, emblemY - r, cx + r * 1.35f, emblemY, crestPaint);
            c.drawLine(cx + r * 1.35f, emblemY, cx, emblemY + r, crestPaint);
            c.drawLine(cx, emblemY + r, cx - r * 1.35f, emblemY, crestPaint);
            crestPaint.setColor(withAlpha(Color.WHITE, Math.round(220f * crestAlpha)));
            c.drawLine(cx - r * 1.35f, emblemY, cx, emblemY - r, crestPaint);
            float ir = r * 0.44f;
            crestPaint.setStrokeWidth(2f);
            crestPaint.setColor(withAlpha(Color.WHITE, Math.round(180f * crestAlpha)));
            c.drawLine(cx - ir, emblemY + ir * 0.7f, cx, emblemY - ir, crestPaint);
            c.drawLine(cx, emblemY - ir, cx + ir, emblemY + ir * 0.7f, crestPaint);

            // 5. Crisp HACKURA + PRECISION EDITION wordmark
            float textAlpha = Math.min(1f, Math.max(0f, (elapsed - 240f) / 650f));
            float slide = (1f - textAlpha) * 18f;
            titlePaint.setColor(withAlpha(0xFFF8FAFC, Math.round(255f * textAlpha)));
            c.drawText("HACKURA", cx, horizonY - 18f + slide, titlePaint);

            float subAlpha = Math.min(1f, Math.max(0f, (elapsed - 460f) / 620f));
            subPaint.setColor(withAlpha(sport ? blendWhite(accent, 0.45f) : 0xFF94A3B8, Math.round(240f * subAlpha)));
            c.drawText(sport ? "PRECISION  \u00B7  SPORT EDITION" : "PRECISION EDITION", cx, horizonY + 56f + (1f - subAlpha) * 10f, subPaint);

            // 6. Optional subtle Sport sweep flare
            if (sport && t < 0.85f) {
                float sweepX = w * (0.12f + 0.76f * (t / 0.85f));
                tickPaint.setColor(withAlpha(accent, Math.round(140f * (1f - t))));
                tickPaint.setStrokeWidth(3f);
                c.drawLine(sweepX - 36f, horizonY, sweepX + 36f, horizonY, tickPaint);
                tickPaint.setStrokeWidth(1.5f);
            }
        }

        private static int withAlpha(int c, int a) {
            return (c & 0x00FFFFFF) | ((Math.max(0, Math.min(255, a)) & 0xFF) << 24);
        }

        private static int blendWhite(int c, float ratio) {
            int r = Math.min(255, Math.round(Color.red(c) + (255 - Color.red(c)) * ratio));
            int g = Math.min(255, Math.round(Color.green(c) + (255 - Color.green(c)) * ratio));
            int b = Math.min(255, Math.round(Color.blue(c) + (255 - Color.blue(c)) * ratio));
            return Color.rgb(r, g, b);
        }
    }
}
