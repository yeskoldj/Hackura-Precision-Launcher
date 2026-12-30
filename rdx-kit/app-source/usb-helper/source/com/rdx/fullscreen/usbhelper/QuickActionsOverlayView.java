package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Compact dark-glass Quick Actions shortcut drawer for Precision Launcher (1920x720, API 22 safe).
 * Renders only enabled, non-duplicated cockpit shortcuts in a responsive 2-row grid with
 * live status subtitles and 1-tap Back / scrim dismissal.
 */
final class QuickActionsOverlayView extends FrameLayout {

    interface Host {
        String subtitleFor(String actionId);
        boolean isHighlighted(String actionId);
        void onExecute(String actionId);
        void onCustomize();
        void onClose();
    }

    private final int accentColor;
    private final float textScale;
    private final Host host;
    private final LinearLayout gridHost;

    QuickActionsOverlayView(Context ctx, int accentColor, float textScale, String hiddenCsv, final Host host) {
        super(ctx);
        this.accentColor = accentColor;
        this.textScale = Math.max(0.95f, Math.min(1.14f, textScale));
        this.host = host;

        setBackgroundColor(0xC204060B);
        setClickable(true);
        setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { host.onClose(); }
        });

        LinearLayout sheet = new LinearLayout(ctx);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(30, 22, 30, 24);
        sheet.setBackground(rounded(0xFA0C121E, 24f, withAlpha(accentColor, 0x99), 2));
        sheet.setClickable(true);

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = makeLabel(ctx, "Quick Actions", 26f * this.textScale, Color.WHITE, true);
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView customBtn = pillBtn(ctx, "Customize", 0x18FFFFFF, 0x33FFFFFF, 0xFFCBD5E1);
        customBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { host.onCustomize(); }
        });
        hdr.addView(customBtn);

        TextView closeBtn = pillBtn(ctx, "Close", withAlpha(accentColor, 0x40), withAlpha(accentColor, 0xE0), Color.WHITE);
        closeBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { host.onClose(); }
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.leftMargin = 14;
        hdr.addView(closeBtn, cLp);

        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.bottomMargin = 18;
        sheet.addView(hdr, hLp);

        gridHost = new LinearLayout(ctx);
        gridHost.setOrientation(LinearLayout.VERTICAL);
        sheet.addView(gridHost, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addView(sheet, new FrameLayout.LayoutParams(1320, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        rebuildTiles(hiddenCsv);
    }

    void rebuildTiles(String hiddenCsv) {
        gridHost.removeAllViews();
        Context ctx = getContext();
        List<QuickActionsLogic.ActionSpec> visible = QuickActionsLogic.visibleActions(hiddenCsv);
        int cols = visible.size() <= 4 ? Math.max(1, visible.size()) : 4;
        for (int i = 0; i < visible.size(); i += cols) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                int idx = i + c;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 118, 1f);
                if (c > 0) lp.leftMargin = 14;
                if (idx < visible.size()) {
                    row.addView(buildTile(ctx, visible.get(idx)), lp);
                } else {
                    row.addView(new View(ctx), lp);
                }
            }
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i + cols < visible.size()) rLp.bottomMargin = 14;
            gridHost.addView(row, rLp);
        }
    }

    private View buildTile(Context ctx, final QuickActionsLogic.ActionSpec spec) {
        boolean lit = host.isHighlighted(spec.id);
        LinearLayout tile = new LinearLayout(ctx);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPadding(20, 14, 20, 14);
        tile.setBackground(rounded(
            lit ? withAlpha(accentColor, 0x2E) : 0xFF131B2A,
            18f,
            lit ? withAlpha(accentColor, 0xDD) : 0x26FFFFFF,
            lit ? 2 : 1));
        tile.setFocusable(true);
        tile.setClickable(true);
        tile.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { host.onExecute(spec.id); }
        });

        TextView t = makeLabel(ctx, glyphFor(spec.id) + "  " + spec.title, 19f * textScale, Color.WHITE, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(t);

        String sub = host.subtitleFor(spec.id);
        if (sub == null || sub.isEmpty()) sub = spec.defaultSub;
        TextView s = makeLabel(ctx, sub, 15.5f * textScale, lit ? blendWithWhite(accentColor, 0.62f) : 0xFF94A3B8, false);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = 6;
        tile.addView(s, sLp);

        return tile;
    }

    private static String glyphFor(String id) {
        if (QuickActionsLogic.ACT_CONNECT.equals(id)) return "\u25C9";
        if (QuickActionsLogic.ACT_PRESET.equals(id)) return "\u25A6";
        if (QuickActionsLogic.ACT_SWITCHER.equals(id)) return "\u21C4";
        if (QuickActionsLogic.ACT_BRIGHTNESS.equals(id)) return "\u2600";
        if (QuickActionsLogic.ACT_SMART_RESUME.equals(id)) return "\u21BB";
        if (QuickActionsLogic.ACT_DRIVER.equals(id)) return "\u25C8";
        if (QuickActionsLogic.ACT_SLEEP.equals(id)) return "\u263E";
        if (QuickActionsLogic.ACT_UPDATES.equals(id)) return "\u2193";
        return "\u2605";
    }

    private TextView makeLabel(Context ctx, String text, float px, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private TextView pillBtn(Context ctx, String text, int fill, int stroke, int color) {
        TextView b = makeLabel(ctx, text, 17f * textScale, color, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(22, 10, 22, 10);
        b.setClickable(true);
        b.setBackground(rounded(fill, 14f, stroke, 1));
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

    private static int blendWithWhite(int color, float ratio) {
        int r = Math.min(255, Math.round(Color.red(color) + (255 - Color.red(color)) * ratio));
        int g = Math.min(255, Math.round(Color.green(color) + (255 - Color.green(color)) * ratio));
        int b = Math.min(255, Math.round(Color.blue(color) + (255 - Color.blue(color)) * ratio));
        return Color.rgb(r, g, b);
    }
}
