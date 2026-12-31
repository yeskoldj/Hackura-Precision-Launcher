package com.rdx.fullscreen.usbhelper;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

/**
 * T74: the navigation-info provider Honda's navigation framework binds after registerNaviApp
 * (stock: GalNavigationFocusManagerService.onBind returns an AbstractNavigationInfoProvider binder).
 * Implemented as a plain Binder speaking the same AIDL interface, so no Honda class is compiled in:
 * serves live Android Auto turn-by-turn navigation, and when navigation is idle optionally renders
 * custom 120x120 live gauges (Digital Speed, Sport Arc, 0-60 Timer, Speed + Clock) directly onto
 * the OEM Acura speedometer MID via onGetManeuverTypeImage (transaction 0x0c).
 * Only the system uid or Honda's navigation framework may call it.
 */
public final class HondaNavProviderService extends Service {
    private static final String TAG = "RDX.NAV";
    static final String DESCRIPTOR = "com.honda.auto.navigation.providers.INavigationInfoProviderService";
    /** Transaction codes verified from com.honda.auto.navigation.jar (INavigationInfoProviderService$Stub$Proxy). */
    static final int TX_GET_ROUTE_INFO_VOLATILE = 0x07, TX_GET_MANEUVERS = 0x09,
        TX_GET_MANEUVER_TYPE_IMAGE = 0x0c, TX_IS_PROVIDER_ENABLED = 0x24, TX_GET_GUIDANCE_STATUS = 0x26;
    private static final String FRAMEWORK_PKG = "com.honda.navigationframework";

    /** 0 = off, 1..4 = standard Cluster MID gauges, 5..7 = Sport Cockpit v1, 8 = Now Playing MID. */
    static volatile int liveGaugeMode = 0;
    static volatile int liveNowPlayingStyle = NowPlayingMidLogic.STYLE_MEDIA_ONLY;
    static volatile int liveSpeed = 0;
    static volatile boolean liveKmh = false;
    static volatile int liveAccent = 0xFFFF0033;
    static volatile boolean liveLcdNight = true;
    static volatile boolean liveAllowSimulated = false;
    static volatile String liveClock = "";
    /** 0 = waiting/stop to arm, 1 = armed at 0, 2 = running sprint, 3 = finished run. */
    static volatile int liveSprintState = 0;
    /** Active Android Auto turn-by-turn state (used to render theme-colored 120x120 arrows + optional speed on 0x0c). */
    static volatile boolean navActive = false;
    static volatile boolean liveNavSpeed = true;
    /** What the cluster shows while navigating. The HUD receives the same picture. */
    static final int NAV_VIEW_PRECISION = 0, NAV_VIEW_CLASSIC = 1, NAV_VIEW_MAP = 2;
    static final long NAV_MAP_MAX_AGE_MS = 2500L;
    static volatile int liveNavView = NAV_VIEW_PRECISION;
    static volatile Bitmap liveNavMap;
    static volatile long liveNavMapAt;
    static volatile int navEvent = HondaNavBridge.STRAIGHT;
    static volatile int navSide = HondaNavBridge.UNSPECIFIED;
    static volatile int navTurnNumber = 0;
    /** Metres to the turn, -1 while the phone has not sent a valid distance. */
    static volatile int navDistance = -1;
    static volatile long lastBoundAt;
    static volatile long lastEnabledAt;

    /** Reads trailing (int width, int height) from a Binder request parcel safely. */
    private static int[] readTrailingDims(Parcel data) {
        try {
            int sz = data.dataSize();
            if (sz >= 8) {
                data.setDataPosition(sz - 8);
                int w = data.readInt();
                int h = data.readInt();
                return new int[] { w, h };
            }
        } catch (Throwable ignored) { }
        return new int[] { 120, 120 };
    }

    /** Mode 1: Clean Digital Speedometer bitmap for 120x120 OEM speedometer MID. */
    private static Bitmap renderDigitalSpeedBitmap(int reqW, int reqH, int val, boolean kmh, int accent) {
        int w = Math.max(32, Math.min(512, reqW > 0 ? reqW : 120));
        int h = Math.max(32, Math.min(512, reqH > 0 ? reqH : 120));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.TRANSPARENT);

        Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        bar.setColor(accent);
        float bw = w * 0.58f;
        float bh = Math.max(3f, h * 0.038f);
        c.drawRoundRect(new RectF((w - bw) / 2f, h * 0.08f, (w + bw) / 2f, h * 0.08f + bh), bh, bh, bar);
        bar.setAlpha(140);
        c.drawRoundRect(new RectF((w - bw * 0.7f) / 2f, h * 0.89f, (w + bw * 0.7f) / 2f, h * 0.89f + bh), bh, bh, bar);

        String txt = String.valueOf(Math.max(0, val));
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setColor(Color.WHITE);
        num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        num.setTextAlign(Paint.Align.CENTER);
        num.setTextSize(txt.length() >= 3 ? h * 0.44f : h * 0.54f);
        c.drawText(txt, w / 2f, h * 0.62f, num);

        Paint unit = new Paint(Paint.ANTI_ALIAS_FLAG);
        unit.setColor(accent);
        unit.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        unit.setTextAlign(Paint.Align.CENTER);
        unit.setTextSize(h * 0.17f);
        c.drawText(kmh ? "KM/H" : "MPH", w / 2f, h * 0.83f, unit);
        return bmp;
    }

    /** Mode 2: Type-S-style Sport Arc speedometer bitmap (0..120 MPH / 0..200 KM/H). */
    private static Bitmap renderSportArcBitmap(int reqW, int reqH, int val, boolean kmh, int pct, int accent) {
        int w = Math.max(32, Math.min(512, reqW > 0 ? reqW : 120));
        int h = Math.max(32, Math.min(512, reqH > 0 ? reqH : 120));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.TRANSPARENT);

        float stroke = Math.max(4f, Math.min(w, h) * 0.085f);
        float pad = stroke * 0.72f;
        RectF arcRect = new RectF(pad, pad, w - pad, h - pad);

        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(stroke);
        track.setStrokeCap(Paint.Cap.ROUND);
        track.setColor(0xFF282E3A);
        c.drawArc(arcRect, 135f, 270f, false, track);

        int ringColor = pct >= 70 ? 0xFFFF0033 : accent;
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(stroke);
        fill.setStrokeCap(Paint.Cap.ROUND);
        fill.setColor(ringColor);
        float sweep = 270f * Math.max(0.03f, Math.min(1f, pct / 100f));
        c.drawArc(arcRect, 135f, sweep, false, fill);

        String txt = String.valueOf(Math.max(0, val));
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setColor(Color.WHITE);
        num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        num.setTextAlign(Paint.Align.CENTER);
        num.setTextSize(txt.length() >= 3 ? h * 0.36f : h * 0.44f);
        c.drawText(txt, w / 2f, h * 0.59f, num);

        Paint unit = new Paint(Paint.ANTI_ALIAS_FLAG);
        unit.setColor(pct >= 70 ? 0xFFFF4D6D : accent);
        unit.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        unit.setTextAlign(Paint.Align.CENTER);
        unit.setTextSize(h * 0.16f);
        c.drawText(kmh ? "KM/H" : "MPH", w / 2f, h * 0.80f, unit);
        return bmp;
    }

    // The opening below a 270-degree arc leaves the visible center above the circle center.
    // Center the actual painted span, including round caps, with one pixel for antialiasing.
    private static float sprintRadius(int w, int h, float stroke) {
        return Math.min((w - 2f - stroke) / 2f, (h - 2f - stroke) / 1.70710678f);
    }

    private static void sprintText(Canvas c, String text, Paint paint, float cx, float cy, float maxWidth) {
        android.graphics.Rect bounds = new android.graphics.Rect();
        paint.getTextBounds(text, 0, text.length(), bounds);
        if (bounds.width() > maxWidth) {
            paint.setTextSize(paint.getTextSize() * maxWidth / bounds.width());
            paint.getTextBounds(text, 0, text.length(), bounds);
        }
        c.drawText(text, cx - bounds.exactCenterX(), cy - bounds.exactCenterY(), paint);
    }

    /** Mode 3: 0-60 MPH / 0-100 KM/H Performance Sprint gauge. */
    private static Bitmap renderSprintBitmap(int reqW, int reqH, int val, boolean kmh, int pct, int sprintState, int accent) {
        int w = Math.max(32, Math.min(512, reqW > 0 ? reqW : 120));
        int h = Math.max(32, Math.min(512, reqH > 0 ? reqH : 120));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.TRANSPARENT);

        float stroke = Math.max(4f, Math.min(w, h) * 0.085f);
        float radius = sprintRadius(w, h, stroke);
        float cx = w * 0.5f;
        float cy = h * 0.5f + radius * 0.14644661f;
        RectF arcRect = new RectF(cx - radius, cy - radius, cx + radius, cy + radius);

        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(stroke);
        track.setStrokeCap(Paint.Cap.ROUND);
        track.setColor(0xFF282E3A);
        c.drawArc(arcRect, 135f, 270f, false, track);

        int ringColor = sprintState == 1 ? 0xFF22C55E
            : (sprintState == 2 ? 0xFFFF0033 : (sprintState == 3 ? 0xFFF59E0B : accent));
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(stroke);
        fill.setStrokeCap(Paint.Cap.ROUND);
        fill.setColor(ringColor);
        float sweep = sprintState == 1 ? 270f : 270f * Math.max(0.04f, Math.min(1f, pct / 100f));
        c.drawArc(arcRect, 135f, sweep, false, fill);

        String txt = String.valueOf(Math.max(0, val));
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setColor(Color.WHITE);
        num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        num.setTextSize(radius * (txt.length() >= 3 ? 0.80f : 0.96f));
        sprintText(c, txt, num, cx, cy - radius * 0.13f, radius * 1.44f);

        String badge = sprintState == 1 ? "ARMED" : (sprintState == 2 ? "RUN" : (kmh ? "0-100" : "0-60"));
        Paint tag = new Paint(Paint.ANTI_ALIAS_FLAG);
        tag.setColor(ringColor);
        tag.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tag.setTextSize(radius * 0.34f);
        sprintText(c, badge, tag, cx, cy + radius * 0.55f, radius * 1.10f);
        return bmp;
    }

    /** Mode 4: Hybrid Speed + Digital Clock inside the 120x120 OEM canvas. */
    private static Bitmap renderSpeedClockBitmap(int reqW, int reqH, int val, boolean kmh, String clock, int accent) {
        int w = Math.max(32, Math.min(512, reqW > 0 ? reqW : 120));
        int h = Math.max(32, Math.min(512, reqH > 0 ? reqH : 120));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.TRANSPARENT);

        String txt = String.valueOf(Math.max(0, val));
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setColor(Color.WHITE);
        num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        num.setTextAlign(Paint.Align.CENTER);
        num.setTextSize(txt.length() >= 3 ? h * 0.40f : h * 0.48f);
        c.drawText(txt, w / 2f, h * 0.46f, num);

        Paint unit = new Paint(Paint.ANTI_ALIAS_FLAG);
        unit.setColor(accent);
        unit.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        unit.setTextAlign(Paint.Align.CENTER);
        unit.setTextSize(h * 0.13f);
        c.drawText(kmh ? "KM/H" : "MPH", w / 2f, h * 0.61f, unit);

        Paint div = new Paint(Paint.ANTI_ALIAS_FLAG);
        div.setColor(accent);
        div.setAlpha(150);
        c.drawRect(w * 0.16f, h * 0.68f, w * 0.84f, h * 0.68f + Math.max(2f, h * 0.02f), div);

        Paint clk = new Paint(Paint.ANTI_ALIAS_FLAG);
        clk.setColor(0xFFE2E8F0);
        clk.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        clk.setTextAlign(Paint.Align.CENTER);
        clk.setTextSize(h * 0.21f);
        c.drawText(clock != null && !clock.isEmpty() ? clock : "--:--", w / 2f, h * 0.92f, clk);
        return bmp;
    }

    /** Draws an arrowhead at (tipX, tipY) pointing along angleRad (radians, 0 = right, -PI/2 = up). */
    private static void drawArrowHead(Canvas c, float tipX, float tipY, float angleRad, float size, Paint fill) {
        android.graphics.Path head = new android.graphics.Path();
        float back = size;
        float wing = size * 0.72f;
        float cos = (float) Math.cos(angleRad), sin = (float) Math.sin(angleRad);
        float bx = tipX - cos * back, by = tipY - sin * back;
        head.moveTo(tipX, tipY);
        head.lineTo(bx - sin * wing, by + cos * wing);
        head.lineTo(bx + sin * wing, by - cos * wing);
        head.close();
        c.drawPath(head, fill);
    }

    /** Picks the view chosen in Cockpit Menu. Mini Map falls back to Precision while there is no recent map picture. */
    static Bitmap renderNavView(int reqW, int reqH, long now) {
        Bitmap map = liveNavMap;
        if (liveNavView == NAV_VIEW_MAP && map != null && now - liveNavMapAt < NAV_MAP_MAX_AGE_MS) {
            return renderMiniMapBitmap(reqW, reqH, map, navEvent, navSide, navTurnNumber,
                liveAccent, liveNavSpeed, liveSpeed, liveKmh);
        }
        if (liveNavView == NAV_VIEW_CLASSIC) {
            return renderClassicTurnArrow(reqW, reqH, navEvent, navSide, navTurnNumber,
                liveAccent, liveNavSpeed, liveSpeed, liveKmh);
        }
        return renderTurnArrowBitmap(reqW, reqH, navEvent, navSide, navTurnNumber,
            liveAccent, liveNavSpeed, liveSpeed, liveKmh, navDistance);
    }

    /** Live map cut from the Android Auto picture, with the next turn on a plate and the speed below. */
    static Bitmap renderMiniMapBitmap(int reqW, int reqH, Bitmap map, int event, int side, int turnNumber,
                                      int accent, boolean showSpeed, int speedVal, boolean kmh) {
        int w = Math.max(32, Math.min(512, reqW > 0 ? reqW : 120));
        int h = Math.max(32, Math.min(512, reqH > 0 ? reqH : 120));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawBitmap(map, null, new RectF(0f, 0f, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
        Paint plate = new Paint(Paint.ANTI_ALIAS_FLAG);
        plate.setColor(0xD9000000);
        float r = w * 0.07f, side0 = w * 0.44f;
        c.drawRoundRect(new RectF(0f, 0f, side0, side0), r, r, plate);
        int a = Math.round(side0);
        Bitmap arrow = renderTurnArrowBitmap(a, a, event, side, turnNumber, accent, false, 0, kmh, -1);
        c.drawBitmap(arrow, 0f, 0f, null);
        arrow.recycle();
        if (showSpeed) {
            Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
            t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            t.setTextAlign(Paint.Align.RIGHT);
            t.setColor(Color.WHITE);
            t.setTextSize(h * 0.22f);
            String s = String.valueOf(Math.max(0, speedVal));
            float tw = Math.max(t.measureText(s), t.measureText("00"));
            c.drawRoundRect(new RectF(w - tw - w * 0.08f, h * 0.76f, w, h), r, r, plate);
            c.drawText(s, w - w * 0.04f, h * 0.955f, t);
        }
        return bmp;
    }

    /** Arrow used up to mirror55, kept as the Classic view. */
    private static Bitmap renderClassicTurnArrow(int reqW, int reqH, int event, int side, int turnNumber,
                                                int accent, boolean showSpeed, int speedVal, boolean kmh) {
        int w = Math.max(32, Math.min(512, reqW > 0 ? reqW : 120));
        int h = Math.max(32, Math.min(512, reqH > 0 ? reqH : 120));
        int arrowColor = (accent == 0) ? 0xFFFF0033 : (accent | 0xFF000000);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.TRANSPARENT);

        float arrowH = showSpeed ? (h * 0.64f) : h;
        boolean left = (side == HondaNavBridge.LEFT);
        boolean right = (side == HondaNavBridge.RIGHT);
        float s = Math.min(w, arrowH);
        float cx = w * 0.5f, cy = arrowH * 0.5f;
        float stroke = Math.max(5f, s * (showSpeed ? 0.125f : 0.115f));
        float head = s * (showSpeed ? 0.25f : 0.23f);

        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(stroke);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(arrowColor);

        Paint dim = new Paint(line);
        dim.setColor(0x66FFFFFF);
        dim.setStrokeWidth(stroke * 0.72f);

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(arrowColor);

        if (event == HondaNavBridge.DESTINATION) {
            Paint pin = new Paint(Paint.ANTI_ALIAS_FLAG);
            pin.setColor(arrowColor);
            c.drawCircle(cx, arrowH * 0.36f, s * 0.25f, pin);
            android.graphics.Path tip = new android.graphics.Path();
            tip.moveTo(cx - s * 0.21f, arrowH * 0.44f);
            tip.lineTo(cx + s * 0.21f, arrowH * 0.44f);
            tip.lineTo(cx, arrowH * 0.86f);
            tip.close();
            c.drawPath(tip, pin);
            pin.setColor(Color.WHITE);
            c.drawCircle(cx, arrowH * 0.36f, s * 0.10f, pin);
        } else if (event == HondaNavBridge.U_TURN) {
            float dir = right ? 1f : -1f;
            float xStart = cx - dir * s * 0.17f;
            float xEnd = cx + dir * s * 0.17f;
            float r = s * 0.17f;
            float topY = arrowH * 0.18f;
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(xStart, arrowH * 0.86f);
            p.lineTo(xStart, topY + r);
            p.arcTo(new RectF(cx - r, topY, cx + r, topY + 2f * r), dir > 0 ? 180f : 0f, dir > 0 ? 180f : -180f);
            p.lineTo(xEnd, arrowH * 0.62f);
            c.drawPath(p, line);
            drawArrowHead(c, xEnd, arrowH * 0.78f, (float) (Math.PI / 2.0), head, fill);
        } else if (event == HondaNavBridge.ROUNDABOUT_ENTER || event == HondaNavBridge.ROUNDABOUT_EXIT
                || event == HondaNavBridge.ROUNDABOUT_ENTER_AND_EXIT) {
            float r = s * 0.22f;
            c.drawCircle(cx, cy, r, dim);
            c.drawLine(cx, arrowH * 0.90f, cx, cy + r, line);
            float sweep = (turnNumber >= 1 && turnNumber <= 8)
                ? (turnNumber * 45f * (left ? 1f : -1f)) : (left ? 180f : -180f);
            float exitDeg = 90f + sweep;
            float rad = (float) Math.toRadians(exitDeg);
            float ex0 = cx + (float) Math.cos(rad) * r;
            float ey0 = cy + (float) Math.sin(rad) * r;
            float ex1 = cx + (float) Math.cos(rad) * (s * 0.39f);
            float ey1 = cy + (float) Math.sin(rad) * (s * 0.39f);
            c.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r), 90f, sweep, false, line);
            c.drawLine(ex0, ey0, ex1, ey1, line);
            drawArrowHead(c, cx + (float) Math.cos(rad) * (s * 0.46f), cy + (float) Math.sin(rad) * (s * 0.46f), rad, head * 0.85f, fill);
        } else if ((event == HondaNavBridge.TURN || event == HondaNavBridge.SHARP_TURN) && (left || right)) {
            float dir = right ? 1f : -1f;
            float sx = cx - dir * s * 0.16f;
            float bendY = event == HondaNavBridge.SHARP_TURN ? arrowH * 0.32f : arrowH * 0.38f;
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(sx, arrowH * 0.88f);
            p.lineTo(sx, bendY);
            if (event == HondaNavBridge.SHARP_TURN) {
                float tx = cx + dir * s * 0.24f;
                float ty = arrowH * 0.62f;
                p.lineTo(tx, ty);
                c.drawPath(p, line);
                float ang = (float) Math.atan2(ty - bendY, tx - sx);
                drawArrowHead(c, tx + (float) Math.cos(ang) * head * 0.45f, ty + (float) Math.sin(ang) * head * 0.45f, ang, head, fill);
            } else {
                float tx = cx + dir * s * 0.24f;
                p.lineTo(tx, bendY);
                c.drawPath(p, line);
                drawArrowHead(c, tx + dir * head * 0.45f, bendY, right ? 0f : (float) Math.PI, head, fill);
            }
        } else if ((event == HondaNavBridge.SLIGHT_TURN || event == HondaNavBridge.OFF_RAMP
                || event == HondaNavBridge.ON_RAMP || event == HondaNavBridge.FORK || event == HondaNavBridge.MERGE)
                && (left || right)) {
            float dir = right ? 1f : -1f;
            float sx = cx - dir * s * 0.13f;
            if (event == HondaNavBridge.OFF_RAMP || event == HondaNavBridge.FORK || event == HondaNavBridge.MERGE) {
                c.drawLine(sx, arrowH * 0.88f, sx, arrowH * 0.18f, dim);
            }
            float bendY = arrowH * 0.56f;
            float tx = cx + dir * s * 0.23f;
            float ty = arrowH * 0.24f;
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(sx, arrowH * 0.88f);
            p.lineTo(sx, bendY);
            p.lineTo(tx, ty);
            c.drawPath(p, line);
            float ang = (float) Math.atan2(ty - bendY, tx - sx);
            drawArrowHead(c, tx + (float) Math.cos(ang) * head * 0.45f, ty + (float) Math.sin(ang) * head * 0.45f, ang, head, fill);
        } else {
            // Default: crisp straight-ahead arrow (STRAIGHT / DEPART / NAME_CHANGE / unspecified)
            c.drawLine(cx, arrowH * 0.88f, cx, arrowH * 0.28f, line);
            drawArrowHead(c, cx, arrowH * 0.12f, (float) (-Math.PI / 2.0), head, fill);
        }

        if (showSpeed) {
            Paint div = new Paint(Paint.ANTI_ALIAS_FLAG);
            div.setColor(arrowColor);
            div.setAlpha(150);
            c.drawRect(w * 0.14f, h * 0.675f, w * 0.86f, h * 0.675f + Math.max(2f, h * 0.018f), div);

            String numTxt = String.valueOf(Math.max(0, speedVal));
            String unitTxt = kmh ? "KM/H" : "MPH";

            Paint numP = new Paint(Paint.ANTI_ALIAS_FLAG);
            numP.setColor(Color.WHITE);
            numP.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            numP.setTextAlign(Paint.Align.LEFT);
            numP.setTextSize(numTxt.length() >= 3 ? h * 0.225f : h * 0.26f);

            Paint unitP = new Paint(Paint.ANTI_ALIAS_FLAG);
            unitP.setColor(arrowColor);
            unitP.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            unitP.setTextAlign(Paint.Align.LEFT);
            unitP.setTextSize(kmh ? h * 0.115f : h * 0.128f);

            float gap = w * 0.035f;
            float numW = numP.measureText(numTxt);
            float unitW = unitP.measureText(unitTxt);
            float startX = (w - (numW + gap + unitW)) * 0.5f;
            float baseY = h * 0.945f;
            c.drawText(numTxt, startX, baseY, numP);
            c.drawText(unitTxt, startX + numW + gap, baseY, unitP);
        }
        return bmp;
    }

    /**
     * Renders a crisp, high-contrast theme-colored turn arrow bitmap (120x120) for Google Maps / Waze
     * whenever the Acura CombiMeter queries onGetManeuverTypeImage (0x0c) during active AA guidance.
     * When showSpeed is true (default), renders the turn arrow in the upper ~64% and live digital speed
     * below a subtle accent divider so drivers see turn direction and speed together at a glance.
     */
    private static Bitmap renderTurnArrowBitmap(int reqW, int reqH, int event, int side, int turnNumber,
                                                int accent, boolean showSpeed, int speedVal, boolean kmh, int meters) {
        int w = Math.max(32, Math.min(512, reqW > 0 ? reqW : 120));
        int h = Math.max(32, Math.min(512, reqH > 0 ? reqH : 120));
        int arrowColor = (accent == 0) ? 0xFFFF0033 : (accent | 0xFF000000);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.TRANSPARENT);

        float arrowH = showSpeed ? (h * 0.64f) : h;
        boolean left = (side == HondaNavBridge.LEFT);
        boolean right = (side == HondaNavBridge.RIGHT);
        float s = Math.min(w, arrowH);
        float cx = w * 0.5f, cy = arrowH * 0.5f;
        float stroke = Math.max(5f, s * (showSpeed ? 0.125f : 0.115f));
        float head = s * (showSpeed ? 0.25f : 0.23f);

        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(stroke);
        line.setStrokeCap(Paint.Cap.BUTT);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(arrowColor);

        Paint dim = new Paint(line);
        dim.setColor(0x66FFFFFF);
        dim.setStrokeWidth(stroke * 0.72f);

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(arrowColor);

        // Arrow Only has the whole tile, so everything is centred and larger there.
        float u = Math.min(w / 120f, arrowH / (showSpeed ? 97f : 120f)), left0 = (w - 120f * u) / 2f;
        if (event == HondaNavBridge.DESTINATION) {
            Paint pin = new Paint(Paint.ANTI_ALIAS_FLAG);
            pin.setColor(arrowColor);
            c.drawCircle(cx, arrowH * 0.36f, s * 0.25f, pin);
            android.graphics.Path tip = new android.graphics.Path();
            tip.moveTo(cx - s * 0.21f, arrowH * 0.44f);
            tip.lineTo(cx + s * 0.21f, arrowH * 0.44f);
            tip.lineTo(cx, arrowH * 0.86f);
            tip.close();
            c.drawPath(tip, pin);
            pin.setColor(Color.WHITE);
            c.drawCircle(cx, arrowH * 0.36f, s * 0.10f, pin);
        } else if (event == HondaNavBridge.U_TURN) {
            float dir = right ? 1f : -1f;
            float xStart = cx - dir * s * 0.17f;
            float xEnd = cx + dir * s * 0.17f;
            float r = s * 0.17f;
            float topY = arrowH * 0.18f;
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(xStart, arrowH * 0.86f);
            p.lineTo(xStart, topY + r);
            p.arcTo(new RectF(cx - r, topY, cx + r, topY + 2f * r), dir > 0 ? 180f : 0f, dir > 0 ? 180f : -180f);
            p.lineTo(xEnd, arrowH * 0.62f);
            c.drawPath(p, line);
            drawArrowHead(c, xEnd, arrowH * 0.78f, (float) (Math.PI / 2.0), head, fill);
        } else if (event == HondaNavBridge.ROUNDABOUT_ENTER || event == HondaNavBridge.ROUNDABOUT_EXIT
                || event == HondaNavBridge.ROUNDABOUT_ENTER_AND_EXIT) {
            float r = s * 0.22f;
            c.drawCircle(cx, cy, r, dim);
            float sweep = (turnNumber >= 1 && turnNumber <= 8)
                ? (turnNumber * 45f * (left ? 1f : -1f)) : (left ? 180f : -180f);
            float exitDeg = 90f + sweep;
            float rad = (float) Math.toRadians(exitDeg);
            float ex1 = cx + (float) Math.cos(rad) * (s * 0.39f);
            float ey1 = cy + (float) Math.sin(rad) * (s * 0.39f);
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(cx, arrowH * 0.90f);
            p.lineTo(cx, cy + r);
            p.arcTo(new RectF(cx - r, cy - r, cx + r, cy + r), 90f, sweep);
            p.lineTo(ex1, ey1);
            c.drawPath(p, line);
            drawArrowHead(c, cx + (float) Math.cos(rad) * (s * 0.46f), cy + (float) Math.sin(rad) * (s * 0.46f), rad, head * 0.85f, fill);
        } else if (event == HondaNavBridge.SHARP_TURN && (left || right)) {
            float dir = right ? 1f : -1f;
            float sx = cx - dir * s * 0.16f, bendY = arrowH * 0.32f;
            float tx = cx + dir * s * 0.24f, ty = arrowH * 0.62f;
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(sx, arrowH * 0.88f);
            p.lineTo(sx, bendY);
            p.lineTo(tx, ty);
            c.drawPath(p, line);
            float ang = (float) Math.atan2(ty - bendY, tx - sx);
            drawArrowHead(c, tx + (float) Math.cos(ang) * head * 0.45f, ty + (float) Math.sin(ang) * head * 0.45f, ang, head, fill);
        } else {
            boolean turn = event == HondaNavBridge.TURN && (left || right);
            boolean slight = (event == HondaNavBridge.SLIGHT_TURN || event == HondaNavBridge.OFF_RAMP
                || event == HondaNavBridge.ON_RAMP || event == HondaNavBridge.FORK || event == HondaNavBridge.MERGE)
                && (left || right);
            // One silhouette in a 120-unit box: square stem and a solid head. It grows smoothly near the turn.
            // Honda already draws its own distance bar next to this tile, so the arrow uses all of it.
            float k = NavCue.scale(meters) * (showSpeed ? 1.05f : 1.25f);
            float midX = turn ? 19f : slight ? 24f : 0f, midY = turn ? 3f : slight ? 4f : 0f;
            c.save();
            c.translate(left0, 0f);
            c.scale(u, u);
            c.translate(left ? 60f + midX * k : 60f - midX * k, (showSpeed ? 48.5f : 60f) - midY * k);
            c.scale(left && (turn || slight) ? -k : k, k);
            line.setStrokeWidth(12f);
            android.graphics.Path p = new android.graphics.Path();
            android.graphics.Path tip = new android.graphics.Path();
            tip.moveTo(0f, -23f);
            tip.lineTo(20f, 1f);
            tip.lineTo(-20f, 1f);
            tip.close();
            float tipX = 0f, tipY = -13f, tipDeg = 0f;
            if (turn) {
                p.moveTo(0f, 36f);
                p.lineTo(0f, 2f);
                p.arcTo(new RectF(0f, -10f, 24f, 14f), 180f, 90f);
                p.lineTo(22f, -10f);
                tipX = 21f; tipY = -10f; tipDeg = 90f;
            } else if (slight) {
                if (event == HondaNavBridge.OFF_RAMP || event == HondaNavBridge.FORK || event == HondaNavBridge.MERGE) {
                    dim.setStrokeWidth(7f);
                    c.drawLine(-9f, -28f, 5f, -2f, dim);
                }
                p.moveTo(14f, 36f);
                p.lineTo(14f, 14f);
                p.lineTo(29f, -9f);
                tipX = 28.5f; tipY = -8f; tipDeg = 33f;
            } else {
                p.moveTo(0f, 36f);
                p.lineTo(0f, -13f);
            }
            c.drawPath(p, line);
            c.translate(tipX, tipY);
            c.rotate(tipDeg);
            c.drawPath(tip, fill);
            c.restore();
        }

        if (showSpeed) {
            Paint div = new Paint(Paint.ANTI_ALIAS_FLAG);
            div.setColor(arrowColor);
            div.setAlpha(150);
            c.drawRect(w * 0.14f, h * 0.675f, w * 0.86f, h * 0.675f + Math.max(2f, h * 0.018f), div);

            String numTxt = String.valueOf(Math.max(0, speedVal));
            String unitTxt = kmh ? "KM/H" : "MPH";

            Paint numP = new Paint(Paint.ANTI_ALIAS_FLAG);
            numP.setColor(Color.WHITE);
            numP.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            numP.setTextAlign(Paint.Align.LEFT);
            numP.setTextSize(numTxt.length() >= 3 ? h * 0.225f : h * 0.26f);

            Paint unitP = new Paint(Paint.ANTI_ALIAS_FLAG);
            unitP.setColor(arrowColor);
            unitP.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            unitP.setTextAlign(Paint.Align.LEFT);
            unitP.setTextSize(kmh ? h * 0.115f : h * 0.128f);

            float gap = w * 0.035f;
            float numW = numP.measureText(numTxt);
            float unitW = unitP.measureText(unitTxt);
            float startX = (w - (numW + gap + unitW)) * 0.5f;
            float baseY = h * 0.945f;
            c.drawText(numTxt, startX, baseY, numP);
            c.drawText(unitTxt, startX + numW + gap, baseY, unitP);
        }
        return bmp;
    }

    private final Binder binder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            if (!trustedCaller(Binder.getCallingUid())) { Log.w(TAG, "NAV_PROVIDER_REFUSED uid=" + Binder.getCallingUid()); return false; }
            data.enforceInterface(DESCRIPTOR);
            if (reply == null) return true; // one-way: nothing to answer
            reply.writeNoException();
            switch (code) {
                case TX_IS_PROVIDER_ENABLED:
                    lastEnabledAt = SystemClock.elapsedRealtime();
                    reply.writeInt(1);
                    break;
                case TX_GET_MANEUVERS: {
                    Object m = HondaNavBridge.currentManeuver;
                    if (m == null) reply.writeInt(0);
                    else { reply.writeInt(1); HondaNavBridge.writeParcelable(reply, m); } // typed list of one
                    break;
                }
                case TX_GET_ROUTE_INFO_VOLATILE:
                    HondaNavBridge.writeParcelable(reply, HondaNavBridge.currentRouteInfo);
                    break;
                case TX_GET_GUIDANCE_STATUS:
                    HondaNavBridge.writeParcelable(reply, HondaNavBridge.currentGuidance);
                    break;
                case TX_GET_MANEUVER_TYPE_IMAGE: {
                    int mode = liveGaugeMode;
                    if (navActive) {
                        int[] dims = readTrailingDims(data);
                        Bitmap bmp = renderNavView(dims[0], dims[1], SystemClock.elapsedRealtime());
                        reply.writeInt(1);
                        bmp.writeToParcel(reply, Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
                        bmp.recycle();
                    } else if (mode > 0) {
                        int[] dims = readTrailingDims(data);
                        int val = liveSpeed;
                        boolean kmh = liveKmh;
                        int accent = liveAccent;
                        Bitmap bmp;
                        if (mode == NowPlayingMidLogic.MID_NOW_PLAYING) {
                            bmp = NowPlayingMidRenderer.render(liveNowPlayingStyle, TelemetryBus.get(),
                                SystemClock.elapsedRealtime(), val, kmh, accent, liveLcdNight);
                        } else if (mode >= SportCockpitMidRenderer.MID_SPORT_G_SPEED
                                && mode <= SportCockpitMidRenderer.MID_IDS_PERF_BAR) {
                            bmp = SportCockpitMidRenderer.render(mode, TelemetryBus.get(),
                                SystemClock.elapsedRealtime(), val, kmh, accent,
                                liveLcdNight, false);
                        } else if (mode == 1) {
                            bmp = renderDigitalSpeedBitmap(dims[0], dims[1], val, kmh, accent);
                        } else if (mode == 3) {
                            bmp = renderSprintBitmap(dims[0], dims[1], val, kmh,
                                CockpitLogic.clusterSpeedPercent(val, kmh, true), liveSprintState, accent);
                        } else if (mode == 4) {
                            bmp = renderSpeedClockBitmap(dims[0], dims[1], val, kmh, liveClock, accent);
                        } else {
                            bmp = renderSportArcBitmap(dims[0], dims[1], val, kmh,
                                CockpitLogic.clusterSpeedPercent(val, kmh, false), accent);
                        }
                        reply.writeInt(1);
                        bmp.writeToParcel(reply, Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
                        bmp.recycle();
                    } else {
                        reply.writeInt(0);
                    }
                    break;
                }
                default:
                    reply.writeInt(0); // int result 0, false, null parcelable or empty list
            }
            return true;
        }
    };

    private boolean trustedCaller(int uid) {
        if (uid == Process.SYSTEM_UID || uid == Process.myUid()) return true;
        String[] pkgs = getPackageManager().getPackagesForUid(uid);
        if (pkgs != null) for (String p : pkgs) if (FRAMEWORK_PKG.equals(p)) return true;
        return false;
    }

    @Override
    public IBinder onBind(Intent intent) {
        lastBoundAt = SystemClock.elapsedRealtime();
        Log.i(TAG, "NAV_PROVIDER_BOUND");
        return binder;
    }
}
