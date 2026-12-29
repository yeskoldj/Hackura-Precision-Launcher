package com.ysk.hackuracast;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Lightweight native spotlight coach-mark overlay for Hackura Launcher (phone app).
 * Scrolls the target card/button into view, highlights it with a rounded spotlight cutout,
 * and offers Next/Done, Skip category, and Skip all controls within thumb reach.
 */
final class PhoneCoachOverlay extends FrameLayout {

    interface AnchorLookup {
        View findAnchor(String anchorId);
    }

    interface Callbacks {
        void onPersistSeen(String seenCsv);
        void onFinished(String seenCsv);
    }

    private static final int ACCENT = 0xFFFF0033;

    private final PhoneCoachLogic.Session session;
    private final ScrollView scrollHost;
    private final AnchorLookup lookup;
    private final Callbacks callbacks;

    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path scrimPath = new Path();
    private final RectF spotlightRect = new RectF();
    private boolean hasSpotlight = false;

    private final LinearLayout card;
    private final TextView catBadge;
    private final TextView stepBadge;
    private final TextView titleView;
    private final TextView msgView;
    private final TextView hintView;
    private final TextView nextBtn;
    private final TextView skipCatBtn;
    private final TextView skipAllBtn;

    PhoneCoachOverlay(Activity act, PhoneCoachLogic.Session session, ScrollView scrollHost,
                      AnchorLookup lookup, Callbacks callbacks) {
        super(act);
        this.session = session;
        this.scrollHost = scrollHost;
        this.lookup = lookup;
        this.callbacks = callbacks;

        setWillNotDraw(false);
        setClickable(true);
        setFocusable(true);

        scrimPaint.setColor(0xBC04070D);
        scrimPaint.setStyle(Paint.Style.FILL);

        glowPaint.setColor(0x55FF0033);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(dp(5));

        ringPaint.setColor(0xEEFF0033);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(2));

        card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(rounded(0xF80F1522, dp(16), 0xCCFF0033, dp(1)));

        LinearLayout topRow = new LinearLayout(act);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        catBadge = label(act, "", 11f, 0xFFFDE68A, true);
        catBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        catBadge.setBackground(rounded(0x33FF0033, dp(8), 0x88FF0033, 1));
        topRow.addView(catBadge);

        topRow.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));

        stepBadge = label(act, "", 11f, 0xFF94A3B8, true);
        topRow.addView(stepBadge);
        card.addView(topRow, marginBottom(dp(8)));

        titleView = label(act, "", 17f, Color.WHITE, true);
        card.addView(titleView, marginBottom(dp(5)));

        msgView = label(act, "", 13f, 0xFFE2E8F0, false);
        msgView.setLineSpacing(dp(2), 1.0f);
        card.addView(msgView, marginBottom(dp(8)));

        hintView = label(act, "", 11.5f, 0xFF93C5FD, true);
        hintView.setPadding(dp(8), dp(4), dp(8), dp(4));
        hintView.setBackground(rounded(0x18FFFFFF, dp(8), 0x24FFFFFF, 1));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.bottomMargin = dp(12);
        card.addView(hintView, hLp);

        LinearLayout btnRow = new LinearLayout(act);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);

        skipAllBtn = actionBtn(act, "Skip all", 0x16FFFFFF, 0x33FFFFFF, 0xFFCBD5E1, false);
        skipAllBtn.setOnClickListener(v -> {
            session.skipAll();
            finish();
        });
        btnRow.addView(skipAllBtn);

        skipCatBtn = actionBtn(act, "Skip category", 0x1EFFFFFF, 0x44FFFFFF, Color.WHITE, false);
        skipCatBtn.setOnClickListener(v -> {
            boolean more = session.skipCategory();
            callbacks.onPersistSeen(session.serializeSeen());
            if (more) bindCurrent(); else finish();
        });
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.leftMargin = dp(8);
        btnRow.addView(skipCatBtn, scLp);

        btnRow.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));

        nextBtn = actionBtn(act, "Next", 0x4CFF0033, 0xEEFF0033, Color.WHITE, true);
        nextBtn.setOnClickListener(v -> {
            boolean more = session.next();
            callbacks.onPersistSeen(session.serializeSeen());
            if (more) bindCurrent(); else finish();
        });
        btnRow.addView(nextBtn);

        card.addView(btnRow, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addView(card, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        bindCurrent();
    }

    void skipAllAndClose() {
        session.skipAll();
        finish();
    }

    private void finish() {
        callbacks.onFinished(session.serializeSeen());
    }

    private void bindCurrent() {
        PhoneCoachLogic.Tip tip = session.current();
        if (tip == null) {
            finish();
            return;
        }
        catBadge.setText(tip.categoryLabel.toUpperCase()
            + "  \u00B7  " + session.currentStepInCategory() + "/" + session.currentCategoryTotal());
        stepBadge.setText("Tip " + (session.currentIndex() + 1) + " of " + session.size());
        titleView.setText(tip.title);
        msgView.setText(tip.message);
        if (tip.hintPath != null && !tip.hintPath.isEmpty()) {
            hintView.setText(tip.hintPath.replace("->", "\u2192"));
            hintView.setVisibility(View.VISIBLE);
        } else {
            hintView.setVisibility(View.GONE);
        }
        boolean hasNext = session.currentIndex() + 1 < session.size();
        nextBtn.setText(hasNext ? "Next \u2192" : "Done");
        skipCatBtn.setVisibility(session.hasNextCategory() ? View.VISIBLE : View.GONE);

        View anchor = lookup != null ? lookup.findAnchor(tip.anchor) : null;
        if (anchor != null && scrollHost != null) {
            int targetTop = computeTopInsideScroll(anchor);
            int desired = Math.max(0, targetTop - dp(120));
            scrollHost.smoothScrollTo(0, desired);
            postDelayed(this::updateSpotlightAndCardPosition, 220L);
        } else {
            post(this::updateSpotlightAndCardPosition);
        }
    }

    private int computeTopInsideScroll(View target) {
        int top = 0;
        View cur = target;
        while (cur != null && cur != scrollHost) {
            top += cur.getTop();
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return top;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateSpotlightAndCardPosition();
    }

    private void updateSpotlightAndCardPosition() {
        PhoneCoachLogic.Tip tip = session.current();
        int pw = getWidth();
        int ph = getHeight();
        if (tip == null || pw <= 0 || ph <= 0) return;

        View target = lookup != null ? lookup.findAnchor(tip.anchor) : null;
        if (target != null && target.getWidth() > 0 && target.getHeight() > 0) {
            int[] rootLoc = new int[2];
            int[] tgtLoc = new int[2];
            getLocationInWindow(rootLoc);
            target.getLocationInWindow(tgtLoc);
            float l = tgtLoc[0] - rootLoc[0];
            float t = tgtLoc[1] - rootLoc[1];
            float pad = dp(6);
            spotlightRect.set(
                Math.max(dp(8), l - pad),
                Math.max(dp(24), t - pad),
                Math.min(pw - dp(8), l + target.getWidth() + pad),
                Math.min(ph - dp(24), t + target.getHeight() + pad));
            hasSpotlight = spotlightRect.height() > dp(12) && spotlightRect.width() > dp(12);
        } else {
            hasSpotlight = false;
        }

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) card.getLayoutParams();
        lp.leftMargin = dp(16);
        lp.rightMargin = dp(16);
        if (!hasSpotlight) {
            lp.gravity = Gravity.BOTTOM;
            lp.bottomMargin = dp(32);
            lp.topMargin = 0;
        } else if (spotlightRect.centerY() < ph * 0.52f) {
            lp.gravity = Gravity.TOP;
            lp.topMargin = Math.min(ph - dp(240), (int) (spotlightRect.bottom + dp(14)));
            lp.bottomMargin = 0;
        } else {
            lp.gravity = Gravity.TOP;
            lp.topMargin = Math.max(dp(40), (int) (spotlightRect.top - dp(235)));
            lp.bottomMargin = 0;
        }
        card.setLayoutParams(lp);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        scrimPath.reset();
        scrimPath.setFillType(Path.FillType.EVEN_ODD);
        scrimPath.addRect(0f, 0f, w, h, Path.Direction.CW);
        if (hasSpotlight) {
            scrimPath.addRoundRect(spotlightRect, dp(14), dp(14), Path.Direction.CCW);
        }
        canvas.drawPath(scrimPath, scrimPaint);
        if (hasSpotlight) {
            canvas.drawRoundRect(spotlightRect, dp(14), dp(14), glowPaint);
            canvas.drawRoundRect(spotlightRect, dp(14), dp(14), ringPaint);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static LinearLayout.LayoutParams marginBottom(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px;
        return lp;
    }

    private TextView label(Activity act, String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private TextView actionBtn(Activity act, String text, int fill, int stroke, int color, boolean primary) {
        TextView b = label(act, text, primary ? 13.5f : 12f, color, primary);
        b.setGravity(Gravity.CENTER);
        b.setMinimumHeight(dp(44));
        b.setPadding(dp(primary ? 16 : 10), dp(10), dp(primary ? 16 : 10), dp(10));
        b.setBackground(rounded(fill, dp(10), stroke, primary ? dp(1) : 1));
        return b;
    }

    private static GradientDrawable rounded(int fill, float radius, int stroke, int strokeW) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radius);
        if (strokeW > 0 && stroke != 0) gd.setStroke(strokeW, stroke);
        return gd;
    }
}
