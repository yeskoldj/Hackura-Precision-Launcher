package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Lightweight Alt+Tab style Quick Switcher overlay for the 1920x720 Acura display.
 * Supports Direct & Trackpad pointer hover/click, subsequent side-panel presses to advance,
 * horizontal scrolling for 5+ cards, optional parked-only preview thumbnails, and Back to dismiss.
 */
final class QuickSwitcherOverlayView extends FrameLayout {
    interface Listener {
        void onConfirm(QuickSwitcherLogic.SwitchItem item);
        void onDismiss();
        void onUserInteraction();
    }

    private static final int CARD_W = 304;
    private static final int CARD_H = 216;
    private static final int CARD_GAP = 18;

    private final CarLauncherView.ThemeSpec theme;
    private final List<QuickSwitcherLogic.SwitchItem> items;
    private final boolean showThumbnails;
    private final boolean vehicleMoving;
    private final Map<String, Bitmap> thumbnails;
    private final float textScale;
    private final Listener listener;

    private final LinearLayout sheet;
    private final HorizontalScrollView cardScroll;
    private final LinearLayout cardRow;
    private final List<SwitcherCardView> cardViews = new ArrayList<SwitcherCardView>();
    private final View cursorOverlay;
    private final int[] tmpLoc = new int[2];

    private int selectedIndex;
    private float cursorX = 960f, cursorY = 360f;
    private boolean cursorVisible = false, cursorPressed = false;

    QuickSwitcherOverlayView(
            Context ctx,
            CarLauncherView.ThemeSpec theme,
            List<QuickSwitcherLogic.SwitchItem> items,
            int initialIndex,
            boolean showThumbnails,
            boolean vehicleMoving,
            Map<String, Bitmap> thumbnails,
            float textScale,
            Listener listener) {
        super(ctx);
        this.theme = theme != null ? theme : CarLauncherView.themeForId("acura_precision");
        this.items = items != null ? items : new ArrayList<QuickSwitcherLogic.SwitchItem>();
        this.selectedIndex = (initialIndex >= 0 && initialIndex < this.items.size()) ? initialIndex : 0;
        this.showThumbnails = QuickSwitcherLogic.allowThumbnails(showThumbnails, vehicleMoving);
        this.vehicleMoving = vehicleMoving;
        this.thumbnails = thumbnails;
        this.textScale = Math.min(1.24f, Math.max(1.0f, textScale));
        this.listener = listener;

        setBackgroundColor(0xB804060B);
        setClickable(true);
        setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (QuickSwitcherOverlayView.this.listener != null) QuickSwitcherOverlayView.this.listener.onDismiss();
            }
        });

        sheet = new LinearLayout(ctx);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(34, 24, 34, 26);
        sheet.setClickable(true);
        sheet.setBackground(rounded(0xF50A0E16, 26f, withAlpha(this.theme.accent, 0xAA), 2));

        // Header strip
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        TextView kicker = new TextView(ctx);
        kicker.setText("QUICK SWITCHER");
        kicker.setTextColor(Color.WHITE);
        kicker.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        kicker.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * this.textScale);
        kicker.setLetterSpacing(0.16f);
        hdr.addView(kicker, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView hint = new TextView(ctx);
        String safetySuffix = this.vehicleMoving ? "  \u00B7  DRIVE SAFE MODE" : "";
        hint.setText("SIDE PANEL: NEXT  \u00B7  PAD PRESS: OPEN  \u00B7  BACK: CLOSE" + safetySuffix);
        hint.setTextColor(0xFF94A3B8);
        hint.setTypeface(null, Typeface.BOLD);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * this.textScale);
        hint.setLetterSpacing(0.08f);
        hint.setSingleLine(true);
        hint.setEllipsize(TextUtils.TruncateAt.END);
        hint.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hLp.setMargins(24, 0, 18, 0);
        hdr.addView(hint, hLp);

        TextView closeBtn = new TextView(ctx);
        closeBtn.setText("Close");
        closeBtn.setTextColor(0xFFE2E8F0);
        closeBtn.setTypeface(null, Typeface.BOLD);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * this.textScale);
        closeBtn.setPadding(20, 8, 20, 8);
        closeBtn.setBackground(rounded(0x18FFFFFF, 14f, 0x28FFFFFF, 1));
        closeBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (QuickSwitcherOverlayView.this.listener != null) QuickSwitcherOverlayView.this.listener.onDismiss();
            }
        });
        hdr.addView(closeBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams hdrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hdrLp.setMargins(0, 0, 0, 20);
        sheet.addView(hdr, hdrLp);

        // Horizontal card carousel
        cardScroll = new HorizontalScrollView(ctx);
        cardScroll.setHorizontalScrollBarEnabled(false);
        cardScroll.setFillViewport(true);
        cardRow = new LinearLayout(ctx);
        cardRow.setOrientation(LinearLayout.HORIZONTAL);
        cardRow.setGravity(Gravity.CENTER);

        for (int i = 0; i < this.items.size(); i++) {
            final int idx = i;
            QuickSwitcherLogic.SwitchItem it = this.items.get(i);
            Bitmap bmp = (this.showThumbnails && this.thumbnails != null) ? this.thumbnails.get(it.key) : null;
            SwitcherCardView card = new SwitcherCardView(ctx, it, this.theme, this.showThumbnails, bmp, this.textScale);
            card.setSelectedCard(i == selectedIndex);
            card.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    setSelectedIndex(idx);
                    confirmSelected();
                }
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(CARD_W, CARD_H);
            cLp.setMargins(i == 0 ? 0 : CARD_GAP, 4, 0, 4);
            cardRow.addView(card, cLp);
            cardViews.add(card);
        }
        cardScroll.addView(cardRow);
        sheet.addView(cardScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, CARD_H + 8));

        int visibleCards = Math.min(5, Math.max(1, this.items.size()));
        int desiredSheetW = Math.min(1700, Math.max(780, visibleCards * CARD_W + Math.max(0, visibleCards - 1) * CARD_GAP + 68));
        FrameLayout.LayoutParams sLp = new FrameLayout.LayoutParams(desiredSheetW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        addView(sheet, sLp);

        cursorOverlay = new View(ctx) {
            private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                fillPaint.setStyle(Paint.Style.FILL);
                ringPaint.setStyle(Paint.Style.STROKE);
                ringPaint.setStrokeWidth(4f);
            }
            @Override protected void onDraw(Canvas canvas) {
                if (!cursorVisible) return;
                float r = cursorPressed ? 17f : 14f;
                fillPaint.setColor(cursorPressed ? withAlpha(QuickSwitcherOverlayView.this.theme.accent, 0xF0) : 0xF0FFFFFF);
                ringPaint.setColor(0xF00F172A);
                canvas.drawCircle(cursorX, cursorY, r, fillPaint);
                canvas.drawCircle(cursorX, cursorY, r, ringPaint);
            }
        };
        addView(cursorOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Crisp subtle entrance
        sheet.setAlpha(0f);
        sheet.setScaleX(0.96f);
        sheet.setScaleY(0.96f);
        sheet.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150L)
            .setInterpolator(new DecelerateInterpolator()).start();

        post(new Runnable() {
            @Override public void run() { scrollSelectedIntoView(false); }
        });
    }

    int getSelectedIndex() { return selectedIndex; }

    void advanceSelection() {
        int next = QuickSwitcherLogic.advanceSelection(selectedIndex, items.size());
        if (next >= 0) setSelectedIndex(next);
        if (listener != null) listener.onUserInteraction();
    }

    void stepSelection(int delta) {
        if (items.isEmpty()) return;
        int next = (selectedIndex + delta) % items.size();
        if (next < 0) next += items.size();
        setSelectedIndex(next);
        if (listener != null) listener.onUserInteraction();
    }

    void setSelectedIndex(int idx) {
        if (idx < 0 || idx >= cardViews.size()) return;
        if (selectedIndex == idx) return;
        if (selectedIndex >= 0 && selectedIndex < cardViews.size()) {
            cardViews.get(selectedIndex).setSelectedCard(false);
        }
        selectedIndex = idx;
        cardViews.get(selectedIndex).setSelectedCard(true);
        scrollSelectedIntoView(true);
    }

    void confirmSelected() {
        if (selectedIndex >= 0 && selectedIndex < items.size() && listener != null) {
            listener.onConfirm(items.get(selectedIndex));
        }
    }

    void scrollStripBy(int delta) {
        if (cardScroll != null) cardScroll.smoothScrollBy(delta, 0);
        if (listener != null) listener.onUserInteraction();
    }

    void updatePointer(float x, float y, boolean visible, boolean pressed) {
        cursorX = x;
        cursorY = y;
        cursorVisible = visible;
        cursorPressed = pressed;
        if (visible) {
            int hit = cardIndexAt(x, y);
            if (hit >= 0) setSelectedIndex(hit);
        }
        if (cursorOverlay != null) cursorOverlay.invalidate();
    }

    boolean isPointInsideSheet(float x, float y) {
        sheet.getLocationInWindow(tmpLoc);
        return x >= tmpLoc[0] && x <= tmpLoc[0] + sheet.getWidth()
            && y >= tmpLoc[1] && y <= tmpLoc[1] + sheet.getHeight();
    }

    int cardIndexAt(float x, float y) {
        for (int i = 0; i < cardViews.size(); i++) {
            View c = cardViews.get(i);
            c.getLocationInWindow(tmpLoc);
            if (x >= tmpLoc[0] && x <= tmpLoc[0] + c.getWidth()
                    && y >= tmpLoc[1] && y <= tmpLoc[1] + c.getHeight()) {
                return i;
            }
        }
        return -1;
    }

    private void scrollSelectedIntoView(boolean smooth) {
        if (cardScroll == null || selectedIndex < 0 || selectedIndex >= cardViews.size()) return;
        int cardLeft = selectedIndex * (CARD_W + CARD_GAP);
        int viewW = cardScroll.getWidth();
        if (viewW <= 0) return;
        int target = Math.max(0, cardLeft - (viewW - CARD_W) / 2);
        if (smooth) cardScroll.smoothScrollTo(target, 0);
        else cardScroll.scrollTo(target, 0);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static GradientDrawable rounded(int fill, float radius, int stroke, int strokeW) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeW > 0) d.setStroke(strokeW, stroke);
        return d;
    }

    /** Individual frosted-glass switcher card with optional parked-only preview thumbnail. */
    private static final class SwitcherCardView extends View {
        private final QuickSwitcherLogic.SwitchItem item;
        private final CarLauncherView.ThemeSpec theme;
        private final boolean showThumb;
        private final Bitmap thumb;
        private final float textScale;
        private boolean selected;

        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final RectF thumbRect = new RectF();

        SwitcherCardView(Context ctx, QuickSwitcherLogic.SwitchItem item, CarLauncherView.ThemeSpec theme,
                         boolean showThumb, Bitmap thumb, float textScale) {
            super(ctx);
            this.item = item;
            this.theme = theme;
            this.showThumb = showThumb;
            this.thumb = (thumb != null && !thumb.isRecycled()) ? thumb : null;
            this.textScale = textScale;
            setClickable(true);
            setFocusable(true);
            stroke.setStyle(Paint.Style.STROKE);
        }

        void setSelectedCard(boolean sel) {
            if (this.selected == sel) return;
            this.selected = sel;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            rf.set(2f, 2f, w - 2f, h - 2f);
            int topCol = selected ? withAlpha(theme.accent, 0x36) : 0xCC131926;
            int botCol = 0xE60B0F18;
            p.setShader(new LinearGradient(0, 0, 0, h, topCol, botCol, Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            c.drawRoundRect(rf, 18f, 18f, p);
            p.setShader(null);

            // Preview area (top 116px when thumbnails ON & parked; compact icon badge when OFF / moving)
            float pad = 14f;
            if (showThumb) {
                thumbRect.set(pad, pad, w - pad, 122f);
                p.setColor(0xFF0A0F1A);
                c.drawRoundRect(thumbRect, 12f, 12f, p);
                if (thumb != null && !thumb.isRecycled()) {
                    int save = c.save();
                    android.graphics.Path clip = new android.graphics.Path();
                    clip.addRoundRect(thumbRect, 12f, 12f, android.graphics.Path.Direction.CW);
                    c.clipPath(clip);
                    c.drawBitmap(thumb, null, thumbRect, p);
                    c.restoreToCount(save);
                } else {
                    drawSchematicPreview(c, thumbRect);
                }
                stroke.setColor(0x28FFFFFF);
                stroke.setStrokeWidth(1f);
                c.drawRoundRect(thumbRect, 12f, 12f, stroke);
            } else {
                // High-contrast icon-only driving-safe card
                float box = 58f;
                thumbRect.set(pad + 4f, pad + 12f, pad + 4f + box, pad + 12f + box);
                p.setColor(withAlpha(item.accentColor, 0xCC));
                c.drawRoundRect(thumbRect, 14f, 14f, p);
                txt.setColor(Color.WHITE);
                txt.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                txt.setTextSize(26f);
                txt.setTextAlign(Paint.Align.CENTER);
                String monogram = item.title.isEmpty() ? "A" : item.title.substring(0, 1).toUpperCase(java.util.Locale.US);
                c.drawText(monogram, thumbRect.centerX(), thumbRect.centerY() + 9f, txt);
            }

            // Status pill
            txt.setTextAlign(Paint.Align.LEFT);
            txt.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            txt.setTextSize(11.5f * textScale);
            float badgeY = showThumb ? 150f : 114f;
            int badgeColor = item.active ? theme.accent
                : (item.kind == QuickSwitcherLogic.KIND_WARM_APP ? 0xFF38BDF8 : 0xFF94A3B8);
            txt.setColor(badgeColor);
            c.drawText(item.badge, pad + 4f, badgeY, txt);

            // App / Screen Title
            txt.setColor(Color.WHITE);
            txt.setTextSize(22f * Math.min(textScale, 1.18f));
            String title = item.title;
            float maxTextW = w - (pad + 4f) * 2f;
            if (txt.measureText(title) > maxTextW) {
                while (title.length() > 3 && txt.measureText(title + "\u2026") > maxTextW) {
                    title = title.substring(0, title.length() - 1);
                }
                title = title + "\u2026";
            }
            c.drawText(title, pad + 4f, showThumb ? 186f : 162f, txt);

            // Selection accent rim
            stroke.setColor(selected ? theme.accent : 0x22FFFFFF);
            stroke.setStrokeWidth(selected ? 3.5f : 1.2f);
            c.drawRoundRect(rf, 18f, 18f, stroke);
        }

        private void drawSchematicPreview(Canvas c, RectF r) {
            float x = r.left, y = r.top, w = r.width(), h = r.height();
            if (item.kind == QuickSwitcherLogic.KIND_AA) {
                // Coolwalk miniature: left rail + map card + media card
                p.setColor(0xFF101827);
                c.drawRoundRect(r, 12f, 12f, p);
                p.setColor(0xFF1E293B);
                c.drawRoundRect(new RectF(x + 8, y + 8, x + 28, y + h - 8), 5f, 5f, p);
                p.setColor(0xFF1E3A5F);
                c.drawRoundRect(new RectF(x + 36, y + 8, x + w * 0.66f, y + h - 8), 8f, 8f, p);
                p.setColor(0xFF1B2436);
                c.drawRoundRect(new RectF(x + w * 0.69f, y + 8, x + w - 8, y + h - 8), 8f, 8f, p);
                p.setColor(0xFF38BDF8);
                c.drawCircle(x + w * 0.40f, y + h * 0.52f, 10f, p);
            } else if (item.kind == QuickSwitcherLogic.KIND_LAUNCHER) {
                // Precision Launcher miniature: hero clock left + glass tiles right
                p.setColor(0xFF0A0E16);
                c.drawRoundRect(r, 12f, 12f, p);
                p.setColor(withAlpha(theme.accent, 0x30));
                c.drawRoundRect(new RectF(x + 8, y + 8, x + w * 0.30f, y + h - 8), 6f, 6f, p);
                float gx = x + w * 0.34f, gw = (w * 0.62f - 10f) / 3f, gh = (h - 22f) / 2f;
                p.setColor(0x28FFFFFF);
                for (int row = 0; row < 2; row++) {
                    for (int col = 0; col < 3; col++) {
                        float cx = gx + col * (gw + 5f), cy = y + 8f + row * (gh + 6f);
                        c.drawRoundRect(new RectF(cx, cy, cx + gw, cy + gh), 5f, 5f, p);
                    }
                }
            } else if (item.kind == QuickSwitcherLogic.KIND_SPLIT) {
                // Split Screen miniature: AA left + streaming video right
                p.setColor(0xFF0E1726);
                c.drawRoundRect(r, 12f, 12f, p);
                p.setColor(0xFF1E3A5F);
                c.drawRoundRect(new RectF(x + 8, y + 8, x + w * 0.54f, y + h - 8), 7f, 7f, p);
                p.setColor(withAlpha(theme.accent, 0x55));
                c.drawRoundRect(new RectF(x + w * 0.58f, y + 8, x + w - 8, y + h - 8), 7f, 7f, p);
            } else {
                // Branded app preview tile (Car Browser / Warm Standby)
                p.setShader(new LinearGradient(x, y, x + w, y + h,
                    withAlpha(item.accentColor, 0x66), 0xFF0B101B, Shader.TileMode.CLAMP));
                c.drawRoundRect(r, 12f, 12f, p);
                p.setShader(null);
                p.setColor(withAlpha(item.accentColor, 0xEE));
                float sz = 44f;
                RectF badge = new RectF(r.centerX() - sz / 2f, r.centerY() - sz / 2f,
                    r.centerX() + sz / 2f, r.centerY() + sz / 2f);
                c.drawRoundRect(badge, 11f, 11f, p);
                txt.setColor(Color.WHITE);
                txt.setTextAlign(Paint.Align.CENTER);
                txt.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                txt.setTextSize(22f);
                String mono = item.title.isEmpty() ? "A" : item.title.substring(0, 1).toUpperCase(java.util.Locale.US);
                c.drawText(mono, badge.centerX(), badge.centerY() + 8f, txt);
            }
        }
    }
}
