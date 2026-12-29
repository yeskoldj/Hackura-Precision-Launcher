package com.ysk.hackuracast;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Shared Precision Dark-Glass OLED UI components for the Hackura Android companion app.
 * Replaces dated Android Material gray AlertDialogs, CheckBoxes, RadioButtons, and flat shadows
 * with cohesive obsidian surfaces, crisp 1dp hairlines, ripple pill buttons, custom toggle switches,
 * and modern dark-glass modal sheets. Zero third-party dependencies (Android SDK 29-33).
 */
final class PrecisionUi {

    // OLED Precision Dark-Glass Palette
    static final int BG_PAGE        = 0xFF06090F;
    static final int BG_CARD_TOP    = 0xFF111827;
    static final int BG_CARD_BOT    = 0xFF0B101B;
    static final int BG_CARD        = 0xFF0E1420;
    static final int BG_SURFACE     = 0xFF141D2E;
    static final int BG_INPUT       = 0xFF080C15;
    static final int BG_MODAL       = 0xFF0B101B;

    static final int BORDER_SUBTLE  = 0x1FFFFFFF;
    static final int BORDER_STRONG  = 0x36FFFFFF;
    static final int BORDER_FOCUS   = 0xAA38BDF8;

    static final int TEXT_PRIMARY   = 0xFFF8FAFC;
    static final int TEXT_SECONDARY = 0xFF94A3B8;
    static final int TEXT_TERTIARY  = 0xFF64748B;

    static final int ACCENT_CRIMSON = 0xFFE11D48;
    static final int ACCENT_CYAN    = 0xFF38BDF8;
    static final int ACCENT_BLUE    = 0xFF2563EB;
    static final int ACCENT_EMERALD = 0xFF10B981;
    static final int ACCENT_AMBER   = 0xFFF59E0B;
    static final int ACCENT_DANGER  = 0xFFEF4444;

    private PrecisionUi() { }

    static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(int fill, int radiusPx, int stroke, int strokeW) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (strokeW > 0 && stroke != 0) d.setStroke(strokeW, stroke);
        return d;
    }

    static GradientDrawable cardSurface(Context ctx) {
        GradientDrawable d = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { BG_CARD_TOP, BG_CARD_BOT });
        d.setCornerRadius(dp(ctx, 20));
        d.setStroke(dp(ctx, 1), BORDER_SUBTLE);
        return d;
    }

    static Drawable rippleRounded(int fill, int radiusPx, int stroke, int strokeW, int rippleColor) {
        GradientDrawable content = rounded(fill, radiusPx, stroke, strokeW);
        GradientDrawable mask = rounded(Color.WHITE, radiusPx, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    static Button pillButton(Context ctx, String label, int fill, int border, int textColor,
                             float sp, int radiusDp, int padH, int padV, View.OnClickListener l) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setBackground(rippleRounded(fill, dp(ctx, radiusDp), border, border != 0 ? dp(ctx, 1) : 0, 0x30FFFFFF));
        b.setPadding(dp(ctx, padH), dp(ctx, padV), dp(ctx, padH), dp(ctx, padV));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(ctx, 44));
        b.setMinimumHeight(dp(ctx, 44));
        b.setStateListAnimator(null);
        b.setElevation(0f);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        return b;
    }

    static EditText styledInput(final Context ctx, String initial, String hint, int inputType, boolean multiLine) {
        final EditText et = new EditText(ctx);
        et.setText(initial != null ? initial : "");
        if (hint != null) et.setHint(hint);
        et.setHintTextColor(TEXT_TERTIARY);
        et.setTextColor(TEXT_PRIMARY);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, multiLine ? 15 : 14);
        et.setInputType(inputType);
        et.setSingleLine(!multiLine);
        if (multiLine) {
            et.setMinLines(2);
            et.setMaxLines(4);
            et.setGravity(Gravity.TOP | Gravity.START);
        }
        et.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        final int r = dp(ctx, 12);
        et.setBackground(rounded(BG_INPUT, r, BORDER_STRONG, dp(ctx, 1)));
        et.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                et.setBackground(rounded(BG_INPUT, r, hasFocus ? BORDER_FOCUS : BORDER_STRONG, dp(ctx, hasFocus ? 2 : 1)));
            }
        });
        return et;
    }

    /** Crisp OLED pill toggle switch replacing dated Android CheckBoxes. */
    static final class ToggleSwitch extends View {
        interface Listener {
            void onChanged(boolean checked);
        }

        private boolean checked;
        private boolean enabledState = true;
        private int activeColor = ACCENT_EMERALD;
        private Listener listener;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        ToggleSwitch(Context ctx) {
            super(ctx);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(ctx, 1));
            setClickable(true);
            setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (!enabledState) return;
                    setChecked(!checked, true);
                }
            });
        }

        void setActiveColor(int color) {
            this.activeColor = color;
            invalidate();
        }

        void setOnChangedListener(Listener l) {
            this.listener = l;
        }

        boolean isChecked() {
            return checked;
        }

        void setChecked(boolean c) {
            setChecked(c, false);
        }

        void setChecked(boolean c, boolean notify) {
            if (this.checked == c) return;
            this.checked = c;
            invalidate();
            if (notify && listener != null) listener.onChanged(c);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            this.enabledState = enabled;
            setAlpha(enabled ? 1f : 0.42f);
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(dp(getContext(), 48), dp(getContext(), 28));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float pad = dp(getContext(), 1);
            float rad = (h - 2f * pad) / 2f;
            rect.set(pad, pad, w - pad, h - pad);

            trackPaint.setColor(checked ? activeColor : 0xFF1C2638);
            canvas.drawRoundRect(rect, rad, rad, trackPaint);

            borderPaint.setColor(checked ? 0x55FFFFFF : 0x2EFFFFFF);
            canvas.drawRoundRect(rect, rad, rad, borderPaint);

            float thumbR = (h - dp(getContext(), 8)) / 2f;
            float cx = checked ? (w - dp(getContext(), 4) - thumbR) : (dp(getContext(), 4) + thumbR);
            float cy = h / 2f;
            thumbPaint.setColor(checked ? Color.WHITE : 0xFFCBD5E1);
            canvas.drawCircle(cx, cy, thumbR, thumbPaint);
        }
    }

    /** Full-width touchable row with title, optional subtitle, and modern ToggleSwitch. */
    static final class ToggleRow extends LinearLayout {
        final ToggleSwitch toggle;
        private final TextView titleView;
        private final TextView subView;

        ToggleRow(Context ctx, String title, String subtitle, boolean initial, final ToggleSwitch.Listener onChange) {
            super(ctx);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(ctx, 48));
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
            setBackground(rippleRounded(BG_INPUT, dp(ctx, 12), BORDER_SUBTLE, dp(ctx, 1), 0x22FFFFFF));
            setClickable(true);

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(VERTICAL);
            titleView = new TextView(ctx);
            titleView.setText(title);
            titleView.setTextColor(TEXT_PRIMARY);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            col.addView(titleView);

            if (subtitle != null && !subtitle.isEmpty()) {
                subView = new TextView(ctx);
                subView.setText(subtitle);
                subView.setTextColor(TEXT_SECONDARY);
                subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                subView.setPadding(0, dp(ctx, 2), 0, 0);
                col.addView(subView);
            } else {
                subView = null;
            }
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cLp.setMargins(0, 0, dp(ctx, 12), 0);
            addView(col, cLp);

            toggle = new ToggleSwitch(ctx);
            toggle.setChecked(initial, false);
            toggle.setOnChangedListener(onChange);
            addView(toggle);

            setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (!toggle.isEnabled()) return;
                    toggle.setChecked(!toggle.isChecked(), true);
                }
            });
        }

        boolean isChecked() { return toggle.isChecked(); }
        void setChecked(boolean c) { toggle.setChecked(c, false); }
        void setActiveColor(int color) { toggle.setActiveColor(color); }
    }

    /** Item model for dark-glass picker dialogs. */
    static final class PickerItem {
        final String title;
        final String subtitle;
        final String badge;
        final int badgeColor;
        final int dotColor;
        final boolean highlighted;

        PickerItem(String title, String subtitle, String badge, int badgeColor, int dotColor, boolean highlighted) {
            this.title = title;
            this.subtitle = subtitle;
            this.badge = badge;
            this.badgeColor = badgeColor;
            this.dotColor = dotColor;
            this.highlighted = highlighted;
        }
    }

    interface PickerCallback {
        void onSelect(int index);
    }

    /** Paint swatch color for Welcome Car packs (RDX & TLX 5-color OEM lineup). */
    static int paintSwatchForCarId(String id) {
        if (id == null) return 0xFF1F2937;
        String s = id.toLowerCase(java.util.Locale.US);
        if (s.contains("red")) return 0xFFC8102E;
        if (s.contains("blue")) return 0xFF0057B8;
        if (s.contains("white")) return 0xFFE2E8F0;
        if (s.contains("carbon")) return 0xFF5B6370;
        return 0xFF1D232E; // Majestic Black Pearl
    }

    /** Fluent dark-glass modal dialog builder (replaces old Material gray AlertDialog). */
    static final class ModalBuilder {
        private final Context ctx;
        private final String title;
        private final String subtitle;
        private final View content;
        private boolean cancelable = true;
        private String primaryLabel;
        private int primaryColor = ACCENT_BLUE;
        private int primaryBorder = 0x6693C5FD;
        private boolean primaryDismisses = true;
        private View.OnClickListener primaryAction;
        private String secondaryLabel;
        private View.OnClickListener secondaryAction;
        private String neutralLabel;
        private View.OnClickListener neutralAction;
        private boolean neutralDismisses = true;
        private Button builtPrimaryBtn;
        private Button builtSecondaryBtn;
        private Button builtNeutralBtn;

        ModalBuilder(Context ctx, String title, String subtitle, View content) {
            this.ctx = ctx;
            this.title = title;
            this.subtitle = subtitle;
            this.content = content;
        }

        ModalBuilder cancelable(boolean c) { this.cancelable = c; return this; }

        ModalBuilder primary(String label, int fill, int border, boolean autoDismiss, View.OnClickListener l) {
            this.primaryLabel = label;
            this.primaryColor = fill;
            this.primaryBorder = border;
            this.primaryDismisses = autoDismiss;
            this.primaryAction = l;
            return this;
        }

        ModalBuilder secondary(String label, View.OnClickListener l) {
            this.secondaryLabel = label;
            this.secondaryAction = l;
            return this;
        }

        ModalBuilder neutral(String label, boolean autoDismiss, View.OnClickListener l) {
            this.neutralLabel = label;
            this.neutralDismisses = autoDismiss;
            this.neutralAction = l;
            return this;
        }

        Button primaryButton() { return builtPrimaryBtn; }
        Button secondaryButton() { return builtSecondaryBtn; }
        Button neutralButton() { return builtNeutralBtn; }

        Dialog show() {
            final Dialog dlg = new Dialog(ctx);
            dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dlg.setCancelable(cancelable);
            dlg.setCanceledOnTouchOutside(cancelable);

            LinearLayout shell = new LinearLayout(ctx);
            shell.setOrientation(LinearLayout.VERTICAL);
            shell.setBackground(rounded(BG_MODAL, dp(ctx, 22), BORDER_STRONG, dp(ctx, 1)));
            shell.setPadding(dp(ctx, 18), dp(ctx, 18), dp(ctx, 18), dp(ctx, 16));

            // Header
            TextView tvTitle = new TextView(ctx);
            tvTitle.setText(title != null ? title : "");
            tvTitle.setTextColor(TEXT_PRIMARY);
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            shell.addView(tvTitle);

            if (subtitle != null && !subtitle.isEmpty()) {
                TextView tvSub = new TextView(ctx);
                tvSub.setText(subtitle);
                tvSub.setTextColor(TEXT_SECONDARY);
                tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                tvSub.setPadding(0, dp(ctx, 4), 0, 0);
                shell.addView(tvSub);
            }

            View divider = new View(ctx);
            divider.setBackgroundColor(BORDER_SUBTLE);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1));
            divLp.setMargins(0, dp(ctx, 12), 0, dp(ctx, 12));
            shell.addView(divider, divLp);

            // Body (auto-bounded scroll so dialogs never clip off-screen)
            if (content != null) {
                View bodyView = content;
                if (!(content instanceof ScrollView)) {
                    ScrollView sv = new ScrollView(ctx);
                    sv.setVerticalScrollBarEnabled(true);
                    sv.addView(content);
                    bodyView = sv;
                }
                int maxH = Math.round(ctx.getResources().getDisplayMetrics().heightPixels * 0.64f);
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bLp.weight = 1f;
                if (bodyView instanceof ScrollView) {
                    // Wrap inside a max-height aware container
                    bodyView.setLayoutParams(bLp);
                }
                shell.addView(bodyView, bLp);
                // Cap overall dialog height via window attributes below
                shell.setMinimumWidth(Math.min(
                    ctx.getResources().getDisplayMetrics().widthPixels - dp(ctx, 32), dp(ctx, 440)));
                // Guard max height using layout listener
                final View scrollTarget = bodyView;
                final int capH = maxH;
                scrollTarget.post(new Runnable() {
                    @Override public void run() {
                        if (scrollTarget.getHeight() > capH) {
                            ViewGroup.LayoutParams lp = scrollTarget.getLayoutParams();
                            lp.height = capH;
                            scrollTarget.setLayoutParams(lp);
                        }
                    }
                });
            }

            // Footer action buttons
            boolean hasActions = primaryLabel != null || secondaryLabel != null || neutralLabel != null;
            if (hasActions) {
                LinearLayout footer = new LinearLayout(ctx);
                footer.setOrientation(LinearLayout.HORIZONTAL);
                footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                fLp.topMargin = dp(ctx, 14);

                if (neutralLabel != null) {
                    builtNeutralBtn = pillButton(ctx, neutralLabel, BG_SURFACE, BORDER_SUBTLE,
                        TEXT_SECONDARY, 12.5f, 11, 12, 10, new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                if (neutralAction != null) neutralAction.onClick(v);
                                if (neutralDismisses && dlg.isShowing()) dlg.dismiss();
                            }
                        });
                    LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    nLp.rightMargin = dp(ctx, 8);
                    footer.addView(builtNeutralBtn, nLp);
                }

                View spacer = new View(ctx);
                footer.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

                if (secondaryLabel != null) {
                    builtSecondaryBtn = pillButton(ctx, secondaryLabel, BG_SURFACE, BORDER_SUBTLE,
                        TEXT_PRIMARY, 13f, 11, 14, 10, new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                if (secondaryAction != null) secondaryAction.onClick(v);
                                if (dlg.isShowing()) dlg.dismiss();
                            }
                        });
                    LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    sLp.rightMargin = primaryLabel != null ? dp(ctx, 8) : 0;
                    footer.addView(builtSecondaryBtn, sLp);
                }

                if (primaryLabel != null) {
                    builtPrimaryBtn = pillButton(ctx, primaryLabel, primaryColor, primaryBorder,
                        Color.WHITE, 13.5f, 11, 18, 10, new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                if (primaryAction != null) primaryAction.onClick(v);
                                if (primaryDismisses && dlg.isShowing()) dlg.dismiss();
                            }
                        });
                    footer.addView(builtPrimaryBtn);
                }

                shell.addView(footer, fLp);
            }

            dlg.setContentView(shell);
            Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.dimAmount = 0.72f;
                lp.width = Math.min(ctx.getResources().getDisplayMetrics().widthPixels - dp(ctx, 28), dp(ctx, 460));
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
                w.setAttributes(lp);
            }
            dlg.show();
            return dlg;
        }
    }

    static ModalBuilder createModal(Context ctx, String title, String subtitle, View content) {
        return new ModalBuilder(ctx, title, subtitle, content);
    }

    static Dialog showMessage(Context ctx, String title, String message) {
        TextView tv = new TextView(ctx);
        tv.setText(message != null ? message : "");
        tv.setTextColor(0xFFE2E8F0);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setLineSpacing(dp(ctx, 3), 1f);
        return createModal(ctx, title, null, tv)
            .primary("OK", ACCENT_BLUE, 0x6693C5FD, true, null)
            .show();
    }

    static Dialog showConfirm(Context ctx, String title, String message,
                              String confirmLabel, boolean destructive, View.OnClickListener onConfirm,
                              String neutralLabel, View.OnClickListener onNeutral) {
        TextView tv = new TextView(ctx);
        tv.setText(message != null ? message : "");
        tv.setTextColor(0xFFE2E8F0);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setLineSpacing(dp(ctx, 3), 1f);
        ModalBuilder mb = createModal(ctx, title, null, tv)
            .secondary("Close", null)
            .primary(confirmLabel,
                destructive ? 0xFFB91C1C : ACCENT_BLUE,
                destructive ? 0x88FCA5A5 : 0x6693C5FD,
                true, onConfirm);
        if (neutralLabel != null) mb.neutral(neutralLabel, true, onNeutral);
        return mb.show();
    }

    static Dialog showPicker(final Context ctx, String title, String subtitle,
                             final java.util.List<PickerItem> items, final PickerCallback onPick) {
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        final Dialog[] holder = new Dialog[1];

        for (int i = 0; i < items.size(); i++) {
            final int idx = i;
            final PickerItem it = items.get(i);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(ctx, 52));
            row.setPadding(dp(ctx, 14), dp(ctx, 11), dp(ctx, 14), dp(ctx, 11));
            row.setBackground(rippleRounded(
                it.highlighted ? 0xFF132036 : BG_INPUT,
                dp(ctx, 13),
                it.highlighted ? 0x6638BDF8 : BORDER_SUBTLE,
                dp(ctx, 1),
                0x26FFFFFF));
            row.setClickable(true);

            if (it.dotColor != 0) {
                View dot = new View(ctx);
                dot.setBackground(rounded(it.dotColor, dp(ctx, 6), 0x44FFFFFF, dp(ctx, 1)));
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11));
                dLp.rightMargin = dp(ctx, 12);
                row.addView(dot, dLp);
            }

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(ctx);
            t.setText(it.title);
            t.setTextColor(TEXT_PRIMARY);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(t);

            if (it.subtitle != null && !it.subtitle.isEmpty()) {
                TextView s = new TextView(ctx);
                s.setText(it.subtitle);
                s.setTextColor(TEXT_SECONDARY);
                s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                s.setPadding(0, dp(ctx, 2), 0, 0);
                col.addView(s);
            }
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (it.badge != null && !it.badge.isEmpty()) {
                TextView b = new TextView(ctx);
                b.setText(it.badge);
                int bc = it.badgeColor != 0 ? it.badgeColor : TEXT_SECONDARY;
                b.setTextColor(bc);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                b.setTypeface(null, Typeface.BOLD);
                b.setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4));
                b.setBackground(rounded((bc & 0x00FFFFFF) | 0x24000000, dp(ctx, 8), (bc & 0x00FFFFFF) | 0x55000000, dp(ctx, 1)));
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bLp.leftMargin = dp(ctx, 10);
                row.addView(b, bLp);
            }

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (holder[0] != null && holder[0].isShowing()) holder[0].dismiss();
                    if (onPick != null) onPick.onSelect(idx);
                }
            });

            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < items.size() - 1) rLp.bottomMargin = dp(ctx, 8);
            list.addView(row, rLp);
        }

        holder[0] = createModal(ctx, title, subtitle, list)
            .secondary("Close", null)
            .show();
        return holder[0];
    }
}
