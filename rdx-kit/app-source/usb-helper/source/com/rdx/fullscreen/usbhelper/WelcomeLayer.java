package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.media.MediaPlayer;
import android.net.Uri;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Welcome animation over the launcher: a silent clip, with the greeting drawn live so it carries the phone's name.
 * Android Auto runs underneath and is never touched. Any input, error or delay removes this layer.
 */
class WelcomeLayer extends FrameLayout implements TextureView.SurfaceTextureListener {
    private static final String TAG = "HackuraWelcome";
    /** Longest wait for the first frame; after that the launcher shows without the animation. */
    private static final long START_LIMIT_MS = 8000L;
    private static final int CENTER_X = 1470, TEXT_WIDTH = 840, TEXT_TOP = 470;

    private final int style;
    /** Sent by the phone; null plays the RDX that ships with the app. */
    private final WelcomePack pack;
    private final TextView greeting;
    private final View line;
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
        int center = pack == null ? CENTER_X : pack.centerX, room = pack == null ? TEXT_WIDTH : pack.textWidth;
        int top = pack == null ? TEXT_TOP : pack.textTop;
        TextureView video = new TextureView(context);
        video.setOpaque(false); // the launcher stays visible until the first frame
        video.setSurfaceTextureListener(this);
        addView(video, new LayoutParams(-1, -1));

        String owner = CockpitLogic.ownerName(name);
        greeting = new TextView(context);
        greeting.setText(owner.isEmpty() ? "WELCOME" : "WELCOME, " + owner.toUpperCase(java.util.Locale.US));
        greeting.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        greeting.setTextColor(0xFFF5F7FF);
        greeting.setSingleLine(true);
        greeting.setGravity(Gravity.CENTER);
        greeting.setLetterSpacing(0.18f);
        float size = 46f;
        greeting.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        float wide = greeting.getPaint().measureText(greeting.getText().toString());
        if (wide > room) {
            greeting.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * room / wide);
            wide = room;
        }
        LayoutParams text = new LayoutParams(room + 40, 92);
        text.leftMargin = center - (room + 40) / 2;
        text.topMargin = top;
        greeting.setAlpha(0f);
        greeting.setTranslationY(10f);
        addView(greeting, text);

        line = new View(context);
        line.setBackgroundColor(accent);
        line.setAlpha(0f);
        line.setScaleX(0f);
        LayoutParams rule = new LayoutParams(Math.round(wide), 3);
        rule.leftMargin = center - Math.round(wide) / 2;
        rule.topMargin = top + 94;
        addView(line, rule);
        postDelayed(late, START_LIMIT_MS);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        if (finished) return;
        try {
            surface = new Surface(texture);
            player = new MediaPlayer();
            if (pack == null) player.setDataSource(getContext(), Uri.parse("android.resource://" + getContext().getPackageName() + "/raw/"
                + CockpitLogic.welcomeClip(style)));
            else {
                java.io.File saved = WelcomeStore.file(getContext(), style);
                java.io.FileInputStream in = new java.io.FileInputStream(saved);
                try { player.setDataSource(in.getFD(), pack.videoAt, saved.length() - pack.videoAt); } finally { in.close(); }
            }
            player.setSurface(surface);
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    if (pack != null && !started) WelcomeStore.file(getContext(), style).delete(); // damaged: the phone sends it again
                    finish("error " + what + "/" + extra); return true; }
            });
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer mp) { if (!finished) mp.start(); }
            });
            player.prepareAsync();
        } catch (Exception e) { finish("no player: " + e); }
    }

    /** First frame on screen: the greeting and the exit are timed from here, not from the request. */
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
        if (started || finished) return;
        started = true;
        setBackgroundColor(0xFF000000);
        removeCallbacks(late);
        onFirstFrame();
        postDelayed(showGreeting, pack == null ? CockpitLogic.welcomeGreetingAt(style) : pack.greetingAt);
        postDelayed(leave, pack == null ? CockpitLogic.welcomeLeaveAt(style) : pack.leaveAt);
        Log.i(TAG, "WELCOME_START style=" + style + " car=" + (pack == null ? "rdx" : pack.id));
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) { finish("surface gone"); return true; }

    boolean active() { return !finished; }
    void onFirstFrame() { }
    void onFailed(String why) { }

    /** Safe to call at any moment and more than once. */
    void finish(String why) {
        if (finished) return;
        finished = true;
        if (!started) onFailed(why);
        removeCallbacks(late); removeCallbacks(showGreeting); removeCallbacks(leave);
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
        post(new Runnable() { public void run() {
            if (getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) getParent()).removeView(WelcomeLayer.this);
        } });
    }
}
