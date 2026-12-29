package com.ysk.hackuracast;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/**
 * Lightweight OLED studio preview banner for the progressive Welcome Car picker.
 * Renders a crisp Acura RDX SUV silhouette, Acura TLX Type S fastback silhouette, or
 * Vehicle-Neutral Precision crest with motivated OEM paint lighting and animation status.
 * Pure Canvas — zero bitmap allocation overhead, scales cleanly at any phone DPI.
 */
final class WelcomeCarPreviewView extends View {

    private String model = PhoneUiPolicy.MODEL_NEUTRAL;
    private String paintName = "Vehicle-Neutral Precision Intro";
    private int bodyColor = 0xFF1E293B;
    private int glowColor = PrecisionUi.ACCENT_CYAN;
    private String animBadge = "Precision \u00B7 3s";

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint carFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint carStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wheelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();
    private final RectF pillRect = new RectF();
    private final Path silhouette = new Path();
    private final Path glass = new Path();

    WelcomeCarPreviewView(Context ctx) {
        super(ctx);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(dp(1));
        carStroke.setStyle(Paint.Style.STROKE);
        carStroke.setStrokeWidth(dp(1.5f));
        titlePaint.setColor(PrecisionUi.TEXT_PRIMARY);
        titlePaint.setTextSize(sp(15.5f));
        titlePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        subPaint.setColor(PrecisionUi.TEXT_SECONDARY);
        subPaint.setTextSize(sp(12f));
        pillText.setColor(Color.WHITE);
        pillText.setTextSize(sp(10.5f));
        pillText.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
    }

    void bind(String carId, int welcomeAnim) {
        this.model = PhoneUiPolicy.modelForCarId(carId);
        PhoneUiPolicy.PaintOption paint = PhoneUiPolicy.findPaint(carId);
        if (paint != null) {
            this.paintName = paint.fullName;
            this.bodyColor = paint.fillColor;
            this.glowColor = paint.glowColor;
        } else {
            this.paintName = "Vehicle-Neutral Intro";
            this.bodyColor = 0xFF142136;
            this.glowColor = PrecisionUi.ACCENT_CYAN;
        }
        if (welcomeAnim == 0) this.animBadge = "Welcome Off";
        else if (welcomeAnim == 2) this.animBadge = "Sport \u00B7 5s";
        else this.animBadge = "Precision \u00B7 3s";
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(w, Math.round(dp(124)));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float r = dp(16);
        cardRect.set(dp(1), dp(1), w - dp(1), h - dp(1));
        bgPaint.setShader(new LinearGradient(0, 0, w, h, 0xFF0C1322, 0xFF070B13, Shader.TileMode.CLAMP));
        c.drawRoundRect(cardRect, r, r, bgPaint);

        // Motivated studio glow behind vehicle silhouette on the right
        float cx = w * 0.76f;
        float cy = h * 0.56f;
        int g1 = (glowColor & 0x00FFFFFF) | 0x42000000;
        int g0 = (glowColor & 0x00FFFFFF);
        glowPaint.setShader(new RadialGradient(cx, cy, Math.max(dp(75), w * 0.28f), g1, g0, Shader.TileMode.CLAMP));
        c.drawRoundRect(cardRect, r, r, glowPaint);

        // Floor reflection line
        accentPaint.setColor((glowColor & 0x00FFFFFF) | 0x55000000);
        accentPaint.setStrokeWidth(dp(1));
        c.drawLine(w * 0.56f, h * 0.80f, w - dp(14), h * 0.80f, accentPaint);

        // Draw model-specific silhouette or Precision crest
        if (PhoneUiPolicy.MODEL_NEUTRAL.equals(model)) {
            drawNeutralCrest(c, w * 0.78f, h * 0.50f, dp(30));
        } else if (PhoneUiPolicy.MODEL_TLX.equals(model)) {
            drawCarSilhouette(c, w * 0.57f, h * 0.80f, w * 0.39f, true);
        } else {
            drawCarSilhouette(c, w * 0.57f, h * 0.80f, w * 0.39f, false);
        }

        // Left text stack (left-aligned per ui-craft-redesign)
        float padL = dp(16);
        String badgeText = PhoneUiPolicy.modelYearBadge(model).toUpperCase(java.util.Locale.US);
        pillBg.setColor((glowColor & 0x00FFFFFF) | 0x2A000000);
        float bw = pillText.measureText(badgeText) + dp(16);
        pillRect.set(padL, dp(14), padL + bw, dp(34));
        c.drawRoundRect(pillRect, dp(8), dp(8), pillBg);
        pillText.setColor(0xFFE2E8F0);
        c.drawText(badgeText, padL + dp(8), dp(27.5f), pillText);

        c.drawText(PhoneUiPolicy.modelDisplayName(model), padL, dp(59), titlePaint);
        c.drawText(paintName, padL, dp(78), subPaint);

        // Bottom animation pill
        float aw = pillText.measureText(animBadge) + dp(16);
        pillRect.set(padL, dp(90), padL + aw, dp(110));
        pillBg.setColor(0x1EFFFFFF);
        c.drawRoundRect(pillRect, dp(8), dp(8), pillBg);
        pillText.setColor(0xFF93C5FD);
        c.drawText(animBadge, padL + dp(8), dp(103.5f), pillText);

        // Subtle outer border tinted by OEM color
        borderPaint.setColor((glowColor & 0x00FFFFFF) | 0x55000000);
        c.drawRoundRect(cardRect, r, r, borderPaint);
    }

    private void drawNeutralCrest(Canvas c, float cx, float cy, float rad) {
        carStroke.setColor(PrecisionUi.ACCENT_CYAN);
        carStroke.setStrokeWidth(dp(2));
        c.drawCircle(cx, cy, rad, carStroke);
        carStroke.setColor(0x55E11D48);
        carStroke.setStrokeWidth(dp(1.2f));
        c.drawCircle(cx, cy, rad * 0.72f, carStroke);
        // Clean geometric "A/P" precision chevron
        silhouette.reset();
        silhouette.moveTo(cx, cy - rad * 0.45f);
        silhouette.lineTo(cx + rad * 0.36f, cy + rad * 0.34f);
        silhouette.lineTo(cx, cy + rad * 0.14f);
        silhouette.lineTo(cx - rad * 0.36f, cy + rad * 0.34f);
        silhouette.close();
        carFill.setColor(0xFFE2E8F0);
        c.drawPath(silhouette, carFill);
    }

    private void drawCarSilhouette(Canvas c, float x0, float baseY, float span, boolean sedan) {
        float h = sedan ? span * 0.255f : span * 0.315f;
        silhouette.reset();
        if (sedan) {
            // Sleek TLX Type S fastback sedan profile
            silhouette.moveTo(x0, baseY - h * 0.22f);
            silhouette.lineTo(x0 + span * 0.06f, baseY - h * 0.50f);
            silhouette.lineTo(x0 + span * 0.24f, baseY - h * 0.58f);
            silhouette.lineTo(x0 + span * 0.44f, baseY - h * 0.98f);
            silhouette.lineTo(x0 + span * 0.68f, baseY - h * 0.95f);
            silhouette.lineTo(x0 + span * 0.87f, baseY - h * 0.56f);
            silhouette.lineTo(x0 + span * 0.98f, baseY - h * 0.46f);
            silhouette.lineTo(x0 + span, baseY - h * 0.18f);
            silhouette.lineTo(x0, baseY - h * 0.18f);
            silhouette.close();
        } else {
            // Sporty RDX crossover SUV profile
            silhouette.moveTo(x0, baseY - h * 0.22f);
            silhouette.lineTo(x0 + span * 0.06f, baseY - h * 0.55f);
            silhouette.lineTo(x0 + span * 0.24f, baseY - h * 0.62f);
            silhouette.lineTo(x0 + span * 0.40f, baseY - h * 1.00f);
            silhouette.lineTo(x0 + span * 0.82f, baseY - h * 0.96f);
            silhouette.lineTo(x0 + span * 0.95f, baseY - h * 0.55f);
            silhouette.lineTo(x0 + span, baseY - h * 0.20f);
            silhouette.lineTo(x0, baseY - h * 0.20f);
            silhouette.close();
        }

        carFill.setShader(new LinearGradient(x0, baseY - h, x0 + span, baseY,
            lighten(bodyColor, 0.24f), bodyColor, Shader.TileMode.CLAMP));
        c.drawPath(silhouette, carFill);
        carFill.setShader(null);

        carStroke.setColor(0x88FFFFFF);
        carStroke.setStrokeWidth(dp(1.2f));
        c.drawPath(silhouette, carStroke);

        // Cabin greenhouse glass
        glass.reset();
        glass.moveTo(x0 + span * 0.29f, baseY - h * 0.60f);
        glass.lineTo(x0 + span * 0.44f, baseY - h * 0.90f);
        glass.lineTo(x0 + span * (sedan ? 0.66f : 0.77f), baseY - h * 0.88f);
        glass.lineTo(x0 + span * (sedan ? 0.80f : 0.84f), baseY - h * 0.60f);
        glass.close();
        carFill.setColor(0xCC060A12);
        c.drawPath(glass, carFill);

        // Jewel Eye LED headlight + Chicane crimson taillight accents
        accentPaint.setColor(0xFFF8FAFC);
        c.drawRoundRect(x0 + span * 0.04f, baseY - h * 0.48f, x0 + span * 0.14f, baseY - h * 0.40f, dp(2), dp(2), accentPaint);
        accentPaint.setColor(0xFFE11D48);
        c.drawRoundRect(x0 + span * 0.90f, baseY - h * 0.48f, x0 + span * 0.98f, baseY - h * 0.40f, dp(2), dp(2), accentPaint);

        // Sport wheels + crimson Brembo caliper hint
        float wr = h * 0.26f;
        float w1 = x0 + span * 0.22f;
        float w2 = x0 + span * 0.78f;
        float wy = baseY - wr;
        for (float wx : new float[] { w1, w2 }) {
            wheelPaint.setColor(0xFF06090F);
            c.drawCircle(wx, wy, wr, wheelPaint);
            carStroke.setColor(0xFF94A3B8);
            carStroke.setStrokeWidth(dp(1.5f));
            c.drawCircle(wx, wy, wr * 0.66f, carStroke);
            accentPaint.setColor(0xFFE11D48);
            c.drawCircle(wx + wr * 0.22f, wy, wr * 0.18f, accentPaint);
        }
    }

    private static int lighten(int color, float amount) {
        int r = Math.min(255, Math.round(Color.red(color) + (255 - Color.red(color)) * amount));
        int g = Math.min(255, Math.round(Color.green(color) + (255 - Color.green(color)) * amount));
        int b = Math.min(255, Math.round(Color.blue(color) + (255 - Color.blue(color)) * amount));
        return Color.rgb(r, g, b);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
    private float sp(float v) { return v * getResources().getDisplayMetrics().scaledDensity; }
}
