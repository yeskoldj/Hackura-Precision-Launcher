package com.rdx.fullscreen.usbhelper;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;

import java.util.Arrays;

/**
 * Native 120x120 ARGB_8888 Instrument Cluster (MID) Renderer for Now Playing mode
 * (suggested by Jono). Reuses the existing AA + Car Browser media pipeline, TelemetryBus
 * OEM Speed Limit / IDS theme sync, and HondaNavProviderService channel 0x0c.
 */
final class NowPlayingMidRenderer {
    static final int MID_NOW_PLAYING = NowPlayingMidLogic.MID_NOW_PLAYING;
    static final int STYLE_MEDIA_ONLY = NowPlayingMidLogic.STYLE_MEDIA_ONLY;
    static final int STYLE_MEDIA_SPEED = NowPlayingMidLogic.STYLE_MEDIA_SPEED;
    static final int STYLE_MEDIA_ROAD = NowPlayingMidLogic.STYLE_MEDIA_ROAD;

    private static final int SIZE = 120;
    private static final int MAX_ART_BYTES = 512 * 1024;
    private static final int MAX_ART_PX = 144;

    private static final NowPlayingMidLogic.MediaStateStore STORE = new NowPlayingMidLogic.MediaStateStore();
    private static final Object ART_LOCK = new Object();
    private static Bitmap aaArtBmp;
    private static Bitmap carArtBmp;
    private static int artSeq = 1;

    private NowPlayingMidRenderer() { }

    static void updateAaState(int aaWireState, int playbackSeconds, String source) {
        int mapped = NowPlayingMidLogic.mapAaPlaybackState(aaWireState);
        STORE.updateAaState(mapped, playbackSeconds, source, SystemClock.elapsedRealtime());
        HondaNavBridge.notifyMediaChanged();
    }

    static void updateAaMetadata(String song, String album, String artist, byte[] artBytes, int durationSeconds) {
        Bitmap decoded = decodeBounded(artBytes);
        int token = 0;
        synchronized (ART_LOCK) {
            aaArtBmp = decoded;
            if (decoded != null) {
                token = (++artSeq) ^ (artBytes != null ? Arrays.hashCode(artBytes) : 0);
                if (token == 0) token = 1;
            }
        }
        STORE.updateAaMetadata(song, album, artist, durationSeconds, token, SystemClock.elapsedRealtime());
        HondaNavBridge.notifyMediaChanged();
    }

    static void clearAa() {
        synchronized (ART_LOCK) { aaArtBmp = null; }
        STORE.clearAa();
        HondaNavBridge.notifyMediaChanged();
    }

    static void updateCarMedia(String song, String album, String artist, String source,
                               int aaWireState, int durationSec, int positionSec, Bitmap artBmp) {
        int mapped = NowPlayingMidLogic.mapAaPlaybackState(aaWireState);
        int token = 0;
        synchronized (ART_LOCK) {
            if (mapped == NowPlayingMidLogic.STATE_STOPPED || song == null || song.trim().isEmpty()) {
                carArtBmp = null;
            } else {
                if (artBmp != null) {
                    carArtBmp = artBmp;
                } else if (song != null && !song.trim().equals(STORE.activeTrack().song)) {
                    carArtBmp = null;
                }
                if (carArtBmp != null) {
                    token = System.identityHashCode(carArtBmp);
                    if (token == 0) token = 1;
                }
            }
        }
        STORE.updateCarMedia(song, album, artist, source, mapped, durationSec, positionSec,
            token, SystemClock.elapsedRealtime());
        HondaNavBridge.notifyMediaChanged();
    }

    static void clearCarMedia() {
        synchronized (ART_LOCK) { carArtBmp = null; }
        STORE.clearCarMedia();
        HondaNavBridge.notifyMediaChanged();
    }

    static NowPlayingMidLogic.TrackInfo currentTrack() {
        return STORE.activeTrack();
    }

    static Bitmap currentArtwork() {
        boolean car = STORE.isCarActive();
        synchronized (ART_LOCK) {
            Bitmap b = car ? carArtBmp : aaArtBmp;
            return (b != null && !b.isRecycled()) ? b : null;
        }
    }

    /** Resolves verified, non-stale, non-simulated OEM speed limit in display units (0 if unavailable). */
    static int resolvedOemSpeedLimit(TelemetryBus bus, long nowMs, boolean kmh) {
        if (bus == null) return 0;
        TelemetrySample lim = bus.resolveReal(TelemetrySample.CH_SPEED_LIMIT, nowMs);
        if (lim == null || lim.simulated || !lim.isUsable(nowMs)) return 0;
        return OemNavInfoTelemetryProvider.convertSpeedLimit(lim.value, lim.value2 >= 0.5d, kmh);
    }

    static boolean isOverOemSpeedLimit(TelemetryBus bus, long nowMs, int displaySpeed, boolean kmh) {
        if (bus == null || displaySpeed <= 0) return false;
        TelemetrySample lim = bus.resolveReal(TelemetrySample.CH_SPEED_LIMIT, nowMs);
        return OemNavInfoTelemetryProvider.isSpeedOverLimit(displaySpeed, lim, kmh, nowMs, 2);
    }

    /**
     * Renders a crisp 120x120 ARGB_8888 Now Playing MID bitmap matching the active cockpit theme
     * and IDS Theme Sync.
     */
    static Bitmap render(int style, TelemetryBus bus, long nowMs,
                         int speedVal, boolean kmh, int fallbackAccent, boolean lcdNightFallback) {
        int s = NowPlayingMidLogic.normalizeStyle(style);
        SportCockpitTheme theme = SportCockpitTheme.resolve(bus, nowMs, fallbackAccent, lcdNightFallback, true);
        NowPlayingMidLogic.TrackInfo track = currentTrack();
        Bitmap art = currentArtwork();
        int speedLimit = (s == STYLE_MEDIA_ROAD) ? resolvedOemSpeedLimit(bus, nowMs, kmh) : 0;
        boolean overLimit = (s == STYLE_MEDIA_ROAD && speedLimit > 0)
            && isOverOemSpeedLimit(bus, nowMs, speedVal, kmh);

        Bitmap bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.TRANSPARENT);

        if (!track.active) {
            drawIdleState(c, s, speedVal, kmh, speedLimit, overLimit, theme);
            return bmp;
        }

        if (s == STYLE_MEDIA_SPEED) {
            drawArtworkTile(c, 4f, 5f, 62f, art, track, theme);
            drawSpeedSidePanel(c, 70f, 5f, 46f, 62f, speedVal, kmh, theme);
        } else if (s == STYLE_MEDIA_ROAD && speedLimit > 0) {
            drawArtworkTile(c, 4f, 5f, 62f, art, track, theme);
            drawSpeedLimitSign(c, 71f, 6f, 45f, 60f, speedLimit, overLimit);
        } else {
            // Media Only (or clean Road Info fallback when OEM speed limit is unavailable)
            drawArtworkTile(c, 26f, 4f, 68f, art, track, theme);
        }

        // Crisp condensed Song Title + Artist below artwork
        drawTrackLabels(c, track, theme);

        // Theme-synced playback progress bar at bottom (real duration only; subtle accent bar if live)
        drawProgressBar(c, track, nowMs, theme);
        return bmp;
    }

    private static void drawIdleState(Canvas c, int style, int speedVal, boolean kmh,
                                      int speedLimit, boolean overLimit, SportCockpitTheme theme) {
        if (style == STYLE_MEDIA_SPEED) {
            drawArtworkFallback(c, 4f, 6f, 60f, "MEDIA", theme);
            drawSpeedSidePanel(c, 68f, 6f, 48f, 60f, speedVal, kmh, theme);
        } else if (style == STYLE_MEDIA_ROAD && speedLimit > 0) {
            drawArtworkFallback(c, 4f, 6f, 60f, "MEDIA", theme);
            drawSpeedLimitSign(c, 70f, 6f, 46f, 60f, speedLimit, overLimit);
        } else {
            drawArtworkFallback(c, 28f, 6f, 64f, "MEDIA", theme);
        }

        Paint title = new Paint(Paint.ANTI_ALIAS_FLAG);
        title.setColor(Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        title.setTextAlign(Paint.Align.CENTER);
        title.setTextSize(14f);
        c.drawText("NOW PLAYING", 60f, 90f, title);

        Paint sub = new Paint(Paint.ANTI_ALIAS_FLAG);
        sub.setColor(0xFF94A3B8);
        sub.setTypeface(Typeface.create("sans-serif-condensed", Typeface.NORMAL));
        sub.setTextAlign(Paint.Align.CENTER);
        sub.setTextSize(12f);
        c.drawText("Waiting for media", 60f, 105f, sub);

        Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        bar.setColor(withAlpha(theme.accent, 0x88));
        c.drawRoundRect(new RectF(24f, 113f, 96f, 117f), 2f, 2f, bar);
    }

    private static void drawArtworkTile(Canvas c, float x, float y, float size, Bitmap art,
                                        NowPlayingMidLogic.TrackInfo track, SportCockpitTheme theme) {
        if (art != null && !art.isRecycled() && art.getWidth() > 0 && art.getHeight() > 0) {
            RectF dst = new RectF(x, y, x + size, y + size);
            int save = c.save();
            Path clip = new Path();
            clip.addRoundRect(dst, 10f, 10f, Path.Direction.CW);
            c.clipPath(clip);

            // Center-crop artwork cleanly into the rounded square
            int bw = art.getWidth(), bh = art.getHeight();
            int side = Math.min(bw, bh);
            int sx = (bw - side) / 2;
            int sy = (bh - side) / 2;
            Rect src = new Rect(sx, sy, sx + side, sy + side);
            Paint img = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(art, src, dst, img);
            c.restoreToCount(save);

            Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(2.2f);
            border.setColor(withAlpha(theme.accent, 0xDD));
            c.drawRoundRect(dst, 10f, 10f, border);
        } else {
            drawArtworkFallback(c, x, y, size, track.shortSourceBadge(), theme);
        }

        // Compact live play / pause status pill in bottom-right corner of artwork
        float bx = x + size - 10f;
        float by = y + size - 10f;
        Paint badgeBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        badgeBg.setColor(0xE6090D16);
        c.drawCircle(bx, by, 8.5f, badgeBg);
        Paint badgeRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        badgeRing.setStyle(Paint.Style.STROKE);
        badgeRing.setStrokeWidth(1.5f);
        badgeRing.setColor(track.isPlaying() ? theme.accent : 0xFF94A3B8);
        c.drawCircle(bx, by, 8.5f, badgeRing);

        Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
        glyph.setColor(Color.WHITE);
        if (track.isPlaying()) {
            Path tri = new Path();
            tri.moveTo(bx - 2.6f, by - 3.8f);
            tri.lineTo(bx + 4.2f, by);
            tri.lineTo(bx - 2.6f, by + 3.8f);
            tri.close();
            c.drawPath(tri, glyph);
        } else {
            c.drawRect(bx - 3.2f, by - 3.6f, bx - 1.0f, by + 3.6f, glyph);
            c.drawRect(bx + 1.0f, by - 3.6f, bx + 3.2f, by + 3.6f, glyph);
        }
    }

    private static void drawArtworkFallback(Canvas c, float x, float y, float size,
                                            String badge, SportCockpitTheme theme) {
        RectF dst = new RectF(x, y, x + size, y + size);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new LinearGradient(x, y, x + size, y + size,
            0xFF141B29, blendDark(theme.accent, 0.25f), Shader.TileMode.CLAMP));
        c.drawRoundRect(dst, 10f, 10f, bg);

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(2.2f);
        border.setColor(withAlpha(theme.accent, 0xCC));
        c.drawRoundRect(dst, 10f, 10f, border);

        // Crisp musical note + subtle vinyl ring
        float cx = x + size * 0.5f;
        float cy = y + size * 0.42f;
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(1.6f);
        ring.setColor(withAlpha(theme.accent, 0x55));
        c.drawCircle(cx, cy, size * 0.28f, ring);

        Paint note = new Paint(Paint.ANTI_ALIAS_FLAG);
        note.setColor(Color.WHITE);
        note.setStrokeWidth(2.4f);
        note.setStrokeCap(Paint.Cap.ROUND);
        c.drawCircle(cx - 4f, cy + 7f, 4.2f, note);
        c.drawLine(cx - 0.5f, cy + 6f, cx - 0.5f, cy - 9f, note);
        c.drawLine(cx - 0.5f, cy - 9f, cx + 8f, cy - 6f, note);

        Paint tag = new Paint(Paint.ANTI_ALIAS_FLAG);
        tag.setColor(withAlpha(theme.accent, 0xFF));
        tag.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        tag.setTextAlign(Paint.Align.CENTER);
        tag.setTextSize(10f);
        c.drawText(badge, cx, y + size - 7f, tag);
    }

    private static void drawSpeedSidePanel(Canvas c, float x, float y, float w, float h,
                                           int speedVal, boolean kmh, SportCockpitTheme theme) {
        float cx = x + w * 0.5f;
        Paint div = new Paint(Paint.ANTI_ALIAS_FLAG);
        div.setColor(withAlpha(theme.accent, 0x66));
        c.drawRect(x - 1f, y + 6f, x + 0.8f, y + h - 6f, div);

        String numTxt = String.valueOf(Math.max(0, speedVal));
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setColor(Color.WHITE);
        num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        num.setTextAlign(Paint.Align.CENTER);
        num.setTextSize(numTxt.length() >= 3 ? 25f : 31f);
        c.drawText(numTxt, cx, y + h * 0.58f, num);

        Paint unit = new Paint(Paint.ANTI_ALIAS_FLAG);
        unit.setColor(theme.accent);
        unit.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        unit.setTextAlign(Paint.Align.CENTER);
        unit.setTextSize(11.5f);
        c.drawText(kmh ? "KM/H" : "MPH", cx, y + h * 0.84f, unit);
    }

    private static void drawSpeedLimitSign(Canvas c, float x, float y, float w, float h,
                                           int limitVal, boolean overLimit) {
        RectF sign = new RectF(x, y, x + w, y + h);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(Color.WHITE);
        c.drawRoundRect(sign, 7f, 7f, bg);

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(overLimit ? 3.5f : 2.5f);
        border.setColor(overLimit ? 0xFFFF0033 : 0xFF111827);
        c.drawRoundRect(new RectF(x + 1.5f, y + 1.5f, x + w - 1.5f, y + h - 1.5f), 6f, 6f, border);

        float cx = x + w * 0.5f;
        Paint hdr = new Paint(Paint.ANTI_ALIAS_FLAG);
        hdr.setColor(overLimit ? 0xFFDC2626 : 0xFF111827);
        hdr.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        hdr.setTextAlign(Paint.Align.CENTER);
        hdr.setTextSize(9.5f);
        c.drawText("LIMIT", cx, y + 16f, hdr);

        String limTxt = String.valueOf(limitVal);
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setColor(overLimit ? 0xFFDC2626 : Color.BLACK);
        num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        num.setTextAlign(Paint.Align.CENTER);
        num.setTextSize(limTxt.length() >= 3 ? 22f : 27f);
        c.drawText(limTxt, cx, y + 48f, num);
    }

    private static void drawTrackLabels(Canvas c, NowPlayingMidLogic.TrackInfo track, SportCockpitTheme theme) {
        TextPaint titleP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        titleP.setColor(Color.WHITE);
        titleP.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        titleP.setTextSize(14f);
        titleP.setTextAlign(Paint.Align.CENTER);
        String titleTxt = TextUtils.ellipsize(track.song, titleP, 112f, TextUtils.TruncateAt.END).toString();
        c.drawText(titleTxt, 60f, 89f, titleP);

        String artistRaw = track.displayArtist();
        if (!artistRaw.isEmpty()) {
            TextPaint artP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            artP.setColor(0xFFCBD5E1);
            artP.setTypeface(Typeface.create("sans-serif-condensed", Typeface.NORMAL));
            artP.setTextSize(11.5f);
            artP.setTextAlign(Paint.Align.CENTER);
            String artistTxt = TextUtils.ellipsize(artistRaw, artP, 112f, TextUtils.TruncateAt.END).toString();
            c.drawText(artistTxt, 60f, 104f, artP);
        }
    }

    private static void drawProgressBar(Canvas c, NowPlayingMidLogic.TrackInfo track,
                                        long nowMs, SportCockpitTheme theme) {
        float frac = track.progressFraction(nowMs);
        float left = 8f, right = 112f, top = 112f, bot = 117f;
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(0xFF283244);
        c.drawRoundRect(new RectF(left, top, right, bot), 2.5f, 2.5f, bg);

        Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (frac >= 0f) {
            fg.setColor(track.isPlaying() ? theme.accent : withAlpha(theme.accent, 0x99));
            float w = Math.max(5f, (right - left) * frac);
            c.drawRoundRect(new RectF(left, top, left + w, bot), 2.5f, 2.5f, fg);
        } else {
            // Live stream / unknown duration: clean subtle accent indicator without fake progress
            fg.setColor(withAlpha(theme.accent, track.isPlaying() ? 0xAA : 0x55));
            c.drawRoundRect(new RectF(left + 26f, top, right - 26f, bot), 2.5f, 2.5f, fg);
        }
    }

    private static Bitmap decodeBounded(byte[] data) {
        if (data == null || data.length == 0 || data.length > MAX_ART_BYTES) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > MAX_ART_PX) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (RuntimeException | OutOfMemoryError ignored) {
            return null;
        }
    }

    private static int withAlpha(int color, int alpha) {
        return ((alpha & 0xFF) << 24) | (color & 0x00FFFFFF);
    }

    private static int blendDark(int color, float weight) {
        int r = Math.round(Color.red(color) * weight + 10 * (1f - weight));
        int g = Math.round(Color.green(color) * weight + 14 * (1f - weight));
        int b = Math.round(Color.blue(color) * weight + 22 * (1f - weight));
        return Color.rgb(r, g, b);
    }
}
