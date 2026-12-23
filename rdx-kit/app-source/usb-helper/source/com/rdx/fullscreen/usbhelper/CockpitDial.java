package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Luxury automotive cockpit analog chronometer (Mercedes IWC / Acura Precision inspired).
 * Scales cleanly to any view bounds, zero timers, zero external assets, 60fps Canvas drawing.
 */
public final class CockpitDial extends View {
    public static final int STYLE_CHRONO = 0;
    public static final int STYLE_CLASSIC = 1;
    public static final int STYLE_TACHO = 2;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path handPath = new Path();
    private final RectF arcRect = new RectF();

    private int hour = 10;
    private int minute = 10;
    private int accent = 0xFFFB7185;
    private int style = STYLE_CHRONO;

    private float cachedR = -1f;
    private int cachedAccent = 0;
    private int cachedStyle = -1;
    private Shader haloShader;
    private Shader bezelShader;
    private Shader faceShader;
    private Shader glassShader;

    public CockpitDial(Context context) {
        this(context, null, 0);
    }

    public CockpitDial(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CockpitDial(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setStyle(int dialStyle) {
        int next = (dialStyle == STYLE_CLASSIC) ? STYLE_CLASSIC
            : (dialStyle == STYLE_TACHO ? STYLE_TACHO : STYLE_CHRONO);
        if (this.style == next) return;
        this.style = next;
        invalidate();
    }

    public void setTime(int hour24, int minute, int accentColor) {
        if (this.hour == hour24 && this.minute == minute && this.accent == accentColor) return;
        this.hour = hour24;
        this.minute = minute;
        this.accent = accentColor;
        invalidate();
    }

    private void ensureShaders(float cx, float cy, float r) {
        if (cachedR == r && cachedAccent == accent && cachedStyle == style && bezelShader != null) return;
        cachedR = r;
        cachedAccent = accent;
        cachedStyle = style;
        haloShader = new RadialGradient(cx, cy, r * 1.04f,
            new int[] { (accent & 0x00FFFFFF) | (style == STYLE_CLASSIC ? 0x22000000 : 0x30000000), 0x00000000 },
            new float[] { 0.78f, 1f }, Shader.TileMode.CLAMP);
        if (style == STYLE_CLASSIC) {
            bezelShader = new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                new int[] { 0xFF64748B, 0xFF1E2430, 0xFFCBD5E1, 0xFF141820 },
                new float[] { 0f, 0.45f, 0.76f, 1f }, Shader.TileMode.CLAMP);
            faceShader = new RadialGradient(cx, cy, r * 1.0f,
                new int[] { 0xFF10141D, 0xFF0A0D14, 0xFF05070B },
                new float[] { 0f, 0.70f, 1f }, Shader.TileMode.CLAMP);
        } else if (style == STYLE_TACHO) {
            bezelShader = new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                new int[] { 0xFF282E3B, 0xFF0B0E14, 0xFF333B4C, 0xFF080A0F },
                new float[] { 0f, 0.45f, 0.75f, 1f }, Shader.TileMode.CLAMP);
            faceShader = new RadialGradient(cx, cy, r * 1.0f,
                new int[] { 0xFF161A23, 0xFF0B0E14, 0xFF05070A },
                new float[] { 0f, 0.65f, 1f }, Shader.TileMode.CLAMP);
        } else {
            bezelShader = new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                new int[] { 0xFF3A4252, 0xFF141821, 0xFF4B5568, 0xFF11151E },
                new float[] { 0f, 0.42f, 0.72f, 1f }, Shader.TileMode.CLAMP);
            faceShader = new RadialGradient(cx, cy - r * 0.22f, r * 1.05f,
                new int[] { 0xFF1B202C, 0xFF0D1018, 0xFF07090E },
                new float[] { 0f, 0.62f, 1f }, Shader.TileMode.CLAMP);
        }
        glassShader = new LinearGradient(cx - r * 0.6f, cy - r, cx + r * 0.3f, cy + r * 0.2f,
            new int[] { 0x26FFFFFF, 0x0AFFFFFF, 0x00FFFFFF },
            new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float outerR = Math.min(w, h) * 0.48f;
        float faceR = outerR * (style == STYLE_CLASSIC ? 0.94f : 0.90f);
        ensureShaders(cx, cy, outerR);

        // 1. Subtle ambient theme halo behind bezel (cached shader)
        fill.setShader(haloShader);
        c.drawCircle(cx, cy, outerR * 1.04f, fill);

        // 2. Brushed metallic outer bezel
        fill.setShader(bezelShader);
        c.drawCircle(cx, cy, outerR, fill);

        // 3. Deep obsidian radial dial face
        fill.setShader(faceShader);
        c.drawCircle(cx, cy, faceR, fill);
        fill.setShader(null);

        if (style == STYLE_CLASSIC) {
            // Dress / Bauhaus minimalist ring & ultra-clean indices
            stroke.setColor(0x38FFFFFF);
            stroke.setStrokeWidth(Math.max(1f, outerR * 0.012f));
            c.drawCircle(cx, cy, faceR * 0.92f, stroke);

            for (int hIdx = 0; hIdx < 12; hIdx++) {
                double rad = Math.toRadians(hIdx * 30.0 - 90.0);
                float cos = (float) Math.cos(rad);
                float sin = (float) Math.sin(rad);
                boolean cardinal = (hIdx % 3 == 0);
                if (hIdx == 0) {
                    // Double-baton 12 o'clock luxury marker
                    float px = -sin * outerR * 0.032f;
                    float py = cos * outerR * 0.032f;
                    float rO = faceR * 0.87f;
                    float rI = faceR * 0.67f;
                    stroke.setColor(accent);
                    stroke.setStrokeWidth(outerR * 0.024f);
                    c.drawLine(cx + rI * cos + px, cy + rI * sin + py, cx + rO * cos + px, cy + rO * sin + py, stroke);
                    c.drawLine(cx + rI * cos - px, cy + rI * sin - py, cx + rO * cos - px, cy + rO * sin - py, stroke);
                } else if (cardinal) {
                    float rO = faceR * 0.87f;
                    float rI = faceR * 0.70f;
                    stroke.setColor(0xFFF8FAFC);
                    stroke.setStrokeWidth(outerR * 0.026f);
                    c.drawLine(cx + rI * cos, cy + rI * sin, cx + rO * cos, cy + rO * sin, stroke);
                } else {
                    float rDot = faceR * 0.81f;
                    fill.setColor(0x99CBD5E1);
                    c.drawCircle(cx + rDot * cos, cy + rDot * sin, outerR * 0.022f, fill);
                }
            }

            // Sleek dress needle hands
            float hourDeg = ((hour % 12) + minute / 60f) * 30f - 90f;
            float minDeg = minute * 6f - 90f;
            drawNeedleHand(c, cx, cy, hourDeg, faceR * 0.52f, faceR * 0.12f, outerR * 0.034f, 0xFFE2E8F0);
            drawNeedleHand(c, cx, cy, minDeg, faceR * 0.79f, faceR * 0.16f, outerR * 0.022f, Color.WHITE);

            fill.setColor(Color.WHITE);
            c.drawCircle(cx, cy, outerR * 0.064f, fill);
            fill.setColor(accent);
            c.drawCircle(cx, cy, outerR * 0.036f, fill);
        } else if (style == STYLE_TACHO) {
            // Sport Chrono Motorsport Tachometer Dial
            float arcR = faceR * 0.88f;
            arcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR);

            // Recessed RPM track ring
            stroke.setColor(0x22FFFFFF);
            stroke.setStrokeWidth(outerR * 0.055f);
            c.drawCircle(cx, cy, arcR, stroke);

            // Dynamic glowing minute sweep rev arc
            float sweep = Math.max(6f, minute * 6f);
            stroke.setColor((accent & 0x00FFFFFF) | 0x44000000);
            stroke.setStrokeWidth(outerR * 0.085f);
            c.drawArc(arcRect, -90f, sweep, false, stroke);
            stroke.setColor(accent);
            stroke.setStrokeWidth(outerR * 0.045f);
            c.drawArc(arcRect, -90f, sweep, false, stroke);

            // Inner gauge ticks & bold 12 o'clock TDC motorsport stripe
            for (int i = 0; i < 24; i++) {
                double rad = Math.toRadians(i * 15.0 - 90.0);
                float cos = (float) Math.cos(rad);
                float sin = (float) Math.sin(rad);
                boolean major = (i % 2 == 0);
                boolean cardinal = (i % 6 == 0);
                float rO = faceR * 0.79f;
                float rI = faceR * (cardinal ? 0.60f : (major ? 0.67f : 0.72f));
                stroke.setColor(i == 0 ? accent : (cardinal ? Color.WHITE : (major ? 0xB8CBD5E1 : 0x44CBD5E1)));
                stroke.setStrokeWidth(outerR * (i == 0 ? 0.062f : (cardinal ? 0.036f : 0.018f)));
                c.drawLine(cx + rI * cos, cy + rI * sin, cx + rO * cos, cy + rO * sin, stroke);
            }

            // Aggressive white hour sword + vivid accent racing minute needle
            float hourDeg = ((hour % 12) + minute / 60f) * 30f - 90f;
            float minDeg = minute * 6f - 90f;
            drawSwordHand(c, cx, cy, hourDeg, faceR * 0.50f, faceR * 0.14f, outerR * 0.052f, Color.WHITE);
            drawSwordHand(c, cx, cy, minDeg, faceR * 0.74f, faceR * 0.20f, outerR * 0.034f, accent);

            // Dark anodized center hub with metallic bolt core
            fill.setColor(0xFF0A0D12);
            c.drawCircle(cx, cy, outerR * 0.115f, fill);
            stroke.setColor(0x55FFFFFF);
            stroke.setStrokeWidth(Math.max(1f, outerR * 0.015f));
            c.drawCircle(cx, cy, outerR * 0.115f, stroke);
            fill.setColor(0xFFE2E8F0);
            c.drawCircle(cx, cy, outerR * 0.042f, fill);
        } else {
            // 4. Inner chapter ring hairline
            stroke.setColor(0x28FFFFFF);
            stroke.setStrokeWidth(Math.max(1f, outerR * 0.014f));
            c.drawCircle(cx, cy, faceR * 0.94f, stroke);

            // 5. 60 precision minute ticks + 12 applied metallic baton hour indices
            for (int i = 0; i < 60; i++) {
                double rad = Math.toRadians(i * 6.0 - 90.0);
                float cos = (float) Math.cos(rad);
                float sin = (float) Math.sin(rad);
                boolean isHour = (i % 5 == 0);
                boolean isCardinal = (i % 15 == 0);
                if (isHour) {
                    float rOuter = faceR * 0.89f;
                    float rInner = faceR * (isCardinal ? 0.70f : 0.77f);
                    stroke.setColor(i == 0 ? accent : (isCardinal ? 0xFFF8FAFC : 0xB8CBD5E1));
                    stroke.setStrokeWidth(outerR * (isCardinal ? 0.044f : 0.028f));
                    c.drawLine(cx + rInner * cos, cy + rInner * sin, cx + rOuter * cos, cy + rOuter * sin, stroke);
                } else {
                    float rOuter = faceR * 0.89f;
                    float rInner = faceR * 0.84f;
                    stroke.setColor(0x40CBD5E1);
                    stroke.setStrokeWidth(Math.max(1f, outerR * 0.011f));
                    c.drawLine(cx + rInner * cos, cy + rInner * sin, cx + rOuter * cos, cy + rOuter * sin, stroke);
                }
            }

            // 6. Tapered luminous hour sword hand (with soft drop shadow)
            float hourDeg = ((hour % 12) + minute / 60f) * 30f - 90f;
            drawSwordHand(c, cx, cy, hourDeg, faceR * 0.54f, faceR * 0.14f, outerR * 0.052f, 0xFFE2E8F0);

            // 7. Sleek tapered minute sword hand
            float minDeg = minute * 6f - 90f;
            drawSwordHand(c, cx, cy, minDeg, faceR * 0.78f, faceR * 0.18f, outerR * 0.036f, Color.WHITE);

            // 8. Center chronometer pinion cap with theme jewel core
            fill.setColor(0xFF0B0E14);
            c.drawCircle(cx, cy, outerR * 0.088f, fill);
            fill.setColor(accent);
            c.drawCircle(cx, cy, outerR * 0.056f, fill);
            fill.setColor(0xCCFFFFFF);
            c.drawCircle(cx - outerR * 0.016f, cy - outerR * 0.016f, outerR * 0.018f, fill);
        }

        // 9. Subtle sapphire crystal top-left glass reflection
        fill.setShader(glassShader);
        c.drawCircle(cx, cy, faceR * 0.96f, fill);
        fill.setShader(null);
    }

    private void drawNeedleHand(Canvas c, float cx, float cy, float deg, float len, float tail, float width, int color) {
        double rad = Math.toRadians(deg);
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);
        float sx = cx - tail * cos;
        float sy = cy - tail * sin;
        float ex = cx + len * cos;
        float ey = cy + len * sin;
        stroke.setColor(0x55000000);
        stroke.setStrokeWidth(width);
        c.drawLine(sx, sy + 2f, ex, ey + 2f, stroke);
        stroke.setColor(color);
        c.drawLine(sx, sy, ex, ey, stroke);
    }

    private void drawSwordHand(Canvas c, float cx, float cy, float deg, float len, float tail, float halfW, int color) {
        double rad = Math.toRadians(deg);
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);
        float px = -sin;
        float py = cos;

        float tipX = cx + len * cos;
        float tipY = cy + len * sin;
        float tailX = cx - tail * cos;
        float tailY = cy - tail * sin;
        float midX = cx + len * 0.18f * cos;
        float midY = cy + len * 0.18f * sin;

        // Soft shadow slightly offset downward
        handPath.reset();
        handPath.moveTo(tailX, tailY + 2.5f);
        handPath.lineTo(midX + px * halfW, midY + py * halfW + 2.5f);
        handPath.lineTo(tipX, tipY + 2.5f);
        handPath.lineTo(midX - px * halfW, midY - py * halfW + 2.5f);
        handPath.close();
        fill.setColor(0x66000000);
        c.drawPath(handPath, fill);

        // Crisp metallic sword hand
        handPath.reset();
        handPath.moveTo(tailX, tailY);
        handPath.lineTo(midX + px * halfW, midY + py * halfW);
        handPath.lineTo(tipX, tipY);
        handPath.lineTo(midX - px * halfW, midY - py * halfW);
        handPath.close();
        fill.setColor(color);
        c.drawPath(handPath, fill);
    }
}
