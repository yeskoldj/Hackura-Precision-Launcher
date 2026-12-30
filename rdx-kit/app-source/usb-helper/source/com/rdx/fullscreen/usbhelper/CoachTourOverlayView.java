package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Lightweight API 22-safe spotlight coach-mark overlay for Precision Launcher (1920x720).
 * Uses 4 axis-aligned scrim rectangles (zero Path.FillType.EVEN_ODD or offscreen alpha-mask
 * allocation, preventing PowerVR SGX544 / hwui stalls while Wireless AA video is decoding)
 * and keeps focus non-stealing so hardware Back / Side-Panel keys always work.
 */
final class CoachTourOverlayView extends FrameLayout {

    interface AnchorResolver {
        RectF resolveAnchor(String anchorId, int parentWidth, int parentHeight);
    }

    interface Callbacks {
        void onPersistSeen(String seenCsv);
        void onFinished(String seenCsv);
    }

    private final CoachTourLogic.Session session;
    private final AnchorResolver resolver;
    private final Callbacks callbacks;
    private final int accentColor;
    private final float textScale;

    private final Paint scrimPaint = new Paint();
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF spotlightRect = new RectF();
    private boolean hasSpotlight = false;
    private int lastCardW = -1, lastCardLeft = -1, lastCardTop = -1;
    private final Runnable positionTask = new Runnable() {
        @Override public void run() { updateSpotlightAndCardPosition(); }
    };

    private final LinearLayout card;
    private final TextView catBadge;
    private final TextView stepBadge;
    private final TextView titleView;
    private final TextView msgView;
    private final TextView pathView;
    private final TextView nextBtn;
    private final TextView skipCatBtn;
    private final TextView skipAllBtn;

    CoachTourOverlayView(Context ctx, final CoachTourLogic.Session session, int accentColor,
                         float textScale, AnchorResolver resolver, final Callbacks callbacks) {
        super(ctx);
        this.session = session;
        this.accentColor = accentColor;
        this.textScale = Math.max(0.95f, Math.min(1.16f, textScale));
        this.resolver = resolver;
        this.callbacks = callbacks;

        setWillNotDraw(false);
        setLayerType(View.LAYER_TYPE_NONE, null);
        setClickable(true);
        setFocusable(false);
        setFocusableInTouchMode(false);
        // Safe escape hatch: tapping the dimmed area outside the card dismisses cleanly without trapping input
        setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                dismissPreserveProgress();
            }
        });

        scrimPaint.setColor(0xBA04060B);
        scrimPaint.setStyle(Paint.Style.FILL);

        glowPaint.setColor(withAlpha(accentColor, 0x48));
        glowPaint.setStyle(Paint.Style.FILL);

        ringPaint.setColor(withAlpha(accentColor, 0xEE));
        ringPaint.setStyle(Paint.Style.FILL);

        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(28, 22, 28, 22);
        card.setClickable(true);
        card.setBackground(rounded(0xF80C121E, 22f, withAlpha(accentColor, 0xCC), 2));

        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        catBadge = label(ctx, "", 14f * this.textScale, 0xFFFDE68A, true);
        catBadge.setPadding(12, 5, 12, 5);
        catBadge.setBackground(rounded(withAlpha(accentColor, 0x33), 10f, withAlpha(accentColor, 0x99), 1));
        topRow.addView(catBadge);

        View spacer = new View(ctx);
        topRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        stepBadge = label(ctx, "", 15f * this.textScale, 0xFF94A3B8, true);
        topRow.addView(stepBadge);

        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.setMargins(0, 0, 0, 12);
        card.addView(topRow, topLp);

        titleView = label(ctx, "", 25f * this.textScale, Color.WHITE, true);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.setMargins(0, 0, 0, 8);
        card.addView(titleView, tLp);

        msgView = label(ctx, "", 18f * this.textScale, 0xFFE2E8F0, false);
        msgView.setLineSpacing(4f, 1.0f);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.setMargins(0, 0, 0, 12);
        card.addView(msgView, mLp);

        pathView = label(ctx, "", 15f * this.textScale, 0xFF93C5FD, true);
        pathView.setPadding(12, 6, 12, 6);
        pathView.setBackground(rounded(0x18FFFFFF, 10f, 0x26FFFFFF, 1));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.setMargins(0, 0, 0, 18);
        card.addView(pathView, pLp);

        // Action row: Skip all | Skip category | Next / Done
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);

        skipAllBtn = actionBtn(ctx, "Skip all", 0x16FFFFFF, 0x33FFFFFF, 0xFFCBD5E1, false);
        skipAllBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                session.skipAll();
                finish();
            }
        });
        btnRow.addView(skipAllBtn);

        skipCatBtn = actionBtn(ctx, "Skip category", 0x1EFFFFFF, 0x44FFFFFF, Color.WHITE, false);
        skipCatBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                boolean more = session.skipCategory();
                callbacks.onPersistSeen(session.serializeSeen());
                if (more) bindCurrent(); else finish();
            }
        });
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.setMargins(12, 0, 0, 0);
        btnRow.addView(skipCatBtn, scLp);

        View btnSpacer = new View(ctx);
        btnRow.addView(btnSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        nextBtn = actionBtn(ctx, "Next", withAlpha(accentColor, 0x4C), withAlpha(accentColor, 0xF0), Color.WHITE, true);
        nextBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                boolean more = session.next();
                callbacks.onPersistSeen(session.serializeSeen());
                if (more) bindCurrent(); else finish();
            }
        });
        btnRow.addView(nextBtn);

        card.addView(btnRow, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addView(card, new FrameLayout.LayoutParams(680, ViewGroup.LayoutParams.WRAP_CONTENT));
        bindCurrent();
    }

    /** Dismisses gracefully (e.g. Back button) while preserving any progress already saved. */
    void dismissPreserveProgress() {
        callbacks.onFinished(session.serializeSeen());
    }

    /** Marks every tip in the active session as seen and finishes. */
    void skipAllAndClose() {
        session.skipAll();
        finish();
    }

    private void finish() {
        callbacks.onFinished(session.serializeSeen());
    }

    private void bindCurrent() {
        CoachTourLogic.Tip tip = session.current();
        if (tip == null) {
            finish();
            return;
        }
        String catText = tip.categoryLabel.toUpperCase()
            + "  \u00B7  " + session.currentStepInCategory() + "/" + session.currentCategoryTotal();
        catBadge.setText(catText);
        stepBadge.setText("Tip " + (session.currentIndex() + 1) + " of " + session.size());
        titleView.setText(tip.title);
        msgView.setText(tip.message);
        if (tip.settingsPath != null && !tip.settingsPath.isEmpty()) {
            pathView.setText(tip.settingsPath.replace("->", "\u2192"));
            pathView.setVisibility(View.VISIBLE);
        } else {
            pathView.setVisibility(View.GONE);
        }
        boolean hasNext = session.currentIndex() + 1 < session.size();
        nextBtn.setText(hasNext ? "Next  \u2192" : "Done");
        skipCatBtn.setVisibility(session.hasNextCategory() ? View.VISIBLE : View.GONE);

        removeCallbacks(positionTask);
        post(positionTask);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // Never mutate child LayoutParams synchronously during layout pass on API 22
        removeCallbacks(positionTask);
        post(positionTask);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(positionTask);
        super.onDetachedFromWindow();
    }

    private void updateSpotlightAndCardPosition() {
        CoachTourLogic.Tip tip = session.current();
        int pw = getWidth();
        int ph = getHeight();
        if (tip == null || pw <= 0 || ph <= 0) return;

        RectF r = null;
        try {
            r = resolver != null ? resolver.resolveAnchor(tip.anchor, pw, ph) : null;
        } catch (Throwable ignored) {
            r = null;
        }
        if (r != null && r.width() > 8f && r.height() > 8f) {
            spotlightRect.set(
                Math.max(12f, r.left - 10f),
                Math.max(12f, r.top - 10f),
                Math.min(pw - 12f, r.right + 10f),
                Math.min(ph - 12f, r.bottom + 10f));
            hasSpotlight = true;
        } else {
            hasSpotlight = false;
        }

        int cardW = Math.min(700, pw - 96);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) card.getLayoutParams();
        lp.width = cardW;
        lp.gravity = Gravity.TOP | Gravity.LEFT;

        int leftMargin;
        int topMargin;
        if (!hasSpotlight) {
            leftMargin = (pw - cardW) / 2;
            topMargin = Math.max(40, (ph - 340) / 2);
        } else {
            // Place floating card opposite the spotlight horizontally so it never obstructs the target
            float spotCx = spotlightRect.centerX();
            if (spotCx > pw * 0.52f) {
                leftMargin = Math.max(40, (int) Math.min(spotlightRect.left - cardW - 36f, pw * 0.06f));
                if (leftMargin + cardW > spotlightRect.left - 20f) {
                    leftMargin = Math.max(36, (int) (spotlightRect.left - cardW - 24f));
                }
            } else {
                leftMargin = Math.min(pw - cardW - 40, (int) Math.max(spotlightRect.right + 36f, pw * 0.44f));
            }
            leftMargin = Math.max(36, Math.min(pw - cardW - 36, leftMargin));
            topMargin = Math.max(44, Math.min(ph - 380, (int) (spotlightRect.centerY() - 165f)));
        }
        if (cardW != lastCardW || leftMargin != lastCardLeft || topMargin != lastCardTop) {
            lastCardW = cardW;
            lastCardLeft = leftMargin;
            lastCardTop = topMargin;
            lp.width = cardW;
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.leftMargin = leftMargin;
            lp.topMargin = topMargin;
            card.setLayoutParams(lp);
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Hardware-safe 4-rectangle scrim (avoids Android 5.1.1 PowerVR SGX544 EVEN_ODD path mask stalls)
        if (!hasSpotlight) {
            canvas.drawRect(0f, 0f, w, h, scrimPaint);
            return;
        }
        float l = Math.max(0f, Math.min(w, spotlightRect.left));
        float t = Math.max(0f, Math.min(h, spotlightRect.top));
        float r = Math.max(l, Math.min(w, spotlightRect.right));
        float b = Math.max(t, Math.min(h, spotlightRect.bottom));
        if (t > 0f) canvas.drawRect(0f, 0f, w, t, scrimPaint);
        if (b < h) canvas.drawRect(0f, b, w, h, scrimPaint);
        if (l > 0f && b > t) canvas.drawRect(0f, t, l, b, scrimPaint);
        if (r < w && b > t) canvas.drawRect(r, t, w, b, scrimPaint);

        // Pure axis-aligned highlight borders (zero PathCache rounded-rect stroke mask allocation on SGX544/API 22)
        float g = 8f;
        canvas.drawRect(l - g, t - g, r + g, t, glowPaint);
        canvas.drawRect(l - g, b, r + g, b + g, glowPaint);
        canvas.drawRect(l - g, t, l, b, glowPaint);
        canvas.drawRect(r, t, r + g, b, glowPaint);

        float rw = 3f;
        canvas.drawRect(l - rw, t - rw, r + rw, t, ringPaint);
        canvas.drawRect(l - rw, b, r + rw, b + rw, ringPaint);
        canvas.drawRect(l - rw, t, l, b, ringPaint);
        canvas.drawRect(r, t, r + rw, b, ringPaint);
    }

    private TextView label(Context ctx, String text, float px, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private TextView actionBtn(Context ctx, String text, int fill, int stroke, int color, boolean primary) {
        TextView b = label(ctx, text, (primary ? 18f : 16f) * textScale, color, primary);
        b.setGravity(Gravity.CENTER);
        b.setClickable(true);
        b.setMinHeight(58);
        b.setPadding(primary ? 30 : 20, 14, primary ? 30 : 20, 14);
        b.setBackground(rounded(fill, 14f, stroke, primary ? 2 : 1));
        return b;
    }

    private static GradientDrawable rounded(int fill, float radius, int stroke, int strokeW) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radius);
        if (strokeW > 0 && stroke != 0) gd.setStroke(strokeW, stroke);
        return gd;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }
}
