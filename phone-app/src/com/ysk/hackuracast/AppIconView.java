package com.ysk.hackuracast;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Shader;
import android.graphics.LinearGradient;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/**
 * Crisp Canvas-drawn vector icons for every supported streaming/car app
 * (matching the native RDX Precision Launcher icons 1:1).
 */
public final class AppIconView extends View {
    private final String key;
    private final String fallback;
    private final int color;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public AppIconView(Context ctx, String id, String url, String fallbackIcon, int color) {
        super(ctx);
        this.key = resolveKey(id, url);
        this.fallback = fallbackIcon != null ? fallbackIcon : "A";
        this.color = color;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    private static int blendColor(int base, int overlay, float ratio) {
        int r = (int) (Color.red(base) * (1f - ratio) + Color.red(overlay) * ratio);
        int g = (int) (Color.green(base) * (1f - ratio) + Color.green(overlay) * ratio);
        int b = (int) (Color.blue(base) * (1f - ratio) + Color.blue(overlay) * ratio);
        return Color.rgb(r, g, b);
    }

    private static String resolveKey(String rawId, String rawUrl) {
        String id = rawId != null ? rawId.toLowerCase(Locale.US) : "";
        String url = rawUrl != null ? rawUrl.toLowerCase(Locale.US) : "";
        if (AppCatalog.ACTION_ANDROID_AUTO.equals(url) || id.contains("android_auto")) return "aa";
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
        if (id.equals("jellyfin") || url.contains("jellyfin") || id.contains("jellyfin")) return "jellyfin";
        if (id.equals("emby") || url.contains("emby") || id.contains("emby")) return "emby";
        if (id.equals("pluto") || url.contains("pluto.tv")) return "pluto";
        if (id.equals("tubi") || url.contains("tubitv.com")) return "tubi";
        if (id.equals("prime") || url.contains("primevideo")) return "prime";
        if (id.equals("disney") || url.contains("disneyplus")) return "disney";
        if (id.equals("soundcloud") || url.contains("soundcloud")) return "soundcloud";
        if (id.equals("radio_garden") || url.contains("radio.garden")) return "radio";
        if (id.equals("windy") || url.contains("windy.com") || id.contains("weather")) return "windy";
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
            stroke.setColor(0xFF0A140D);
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
            p.setColor(0xFFE5A00D);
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
            p.setColor(0xFFB20710);
            c.drawRect(left, top, left + bw, bot, p);
            c.drawRect(right - bw, top, right, bot, p);
            p.setColor(0xFFE50914);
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
            p.setColor(0xFFF47521);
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
            p.setColor(0xFF7C3AED);
            c.drawRect(w * 0.44f, h * 0.35f, w * 0.51f, h * 0.52f, p);
            c.drawRect(w * 0.60f, h * 0.35f, w * 0.67f, h * 0.52f, p);
        } else if ("max".equals(key)) {
            drawWordmark(c, "max", w, h, 0.35f, Color.WHITE);
        } else if ("hulu".equals(key)) {
            drawWordmark(c, "hulu", w, h, 0.32f, 0xFF04140B);
        } else if ("apple_tv".equals(key)) {
            drawWordmark(c, "tv+", w, h, 0.34f, Color.WHITE);
        } else if ("kick".equals(key)) {
            drawWordmark(c, "K", w, h, 0.56f, 0xFF53FC18);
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
            p.setColor(color);
            path.reset();
            path.moveTo(cx, h * 0.38f);
            path.lineTo(w * 0.64f, h * 0.68f);
            path.lineTo(w * 0.36f, h * 0.68f);
            path.close();
            c.drawPath(path, p);
        } else if ("emby".equals(key)) {
            p.setColor(Color.WHITE);
            drawDiamond(c, cx, cy, w * 0.32f);
            p.setColor(color);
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
            p.setColor(color);
            c.drawCircle(cx, h * 0.40f, w * 0.09f, p);
        } else if ("waze".equals(key)) {
            p.setColor(Color.WHITE);
            rect.set(w * 0.22f, h * 0.26f, w * 0.78f, h * 0.70f);
            c.drawOval(rect, p);
            c.drawCircle(w * 0.36f, h * 0.72f, w * 0.075f, p);
            c.drawCircle(w * 0.64f, h * 0.72f, w * 0.075f, p);
            p.setColor(0xFF0F172A);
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
            p.setColor(color);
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
