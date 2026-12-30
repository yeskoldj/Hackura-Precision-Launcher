package com.ysk.hackuracast;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Single-family custom automotive vector icon library for Hackura Precision Launcher.
 * Drawn on a normalized 24x24 viewport with crisp rounded stroke joins and active fill accents —
 * zero Unicode glyph inconsistencies across Samsung/Pixel/OEM system fonts.
 */
final class PrecisionIcons {

    static final int ICON_DRIVE         = 0; // Sport tachometer / speedometer dial
    static final int ICON_COCKPIT       = 1; // Front-3/4 Acura vehicle silhouette
    static final int ICON_APPS          = 2; // 2x2 rounded launcher app grid
    static final int ICON_SETTINGS      = 3; // Precision gear
    static final int ICON_PLAY          = 4; // Crisp play triangle
    static final int ICON_PAUSE         = 5; // Crisp pause bars
    static final int ICON_CHEVRON_DOWN  = 6;
    static final int ICON_CHEVRON_UP    = 7;
    static final int ICON_CHEVRON_RIGHT = 8;
    static final int ICON_CHECK         = 9;
    static final int ICON_DOWNLOAD      = 10;

    static final class IconView extends View {
        private int iconType;
        private int color;
        private boolean active;
        private final int sizeDp;
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        IconView(Context ctx, int iconType, int sizeDp, int color) {
            super(ctx);
            this.iconType = iconType;
            this.sizeDp = sizeDp;
            this.color = color;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            fill.setStyle(Paint.Style.FILL);
        }

        void setIcon(int iconType) {
            if (this.iconType != iconType) {
                this.iconType = iconType;
                invalidate();
            }
        }

        void setTint(int color) {
            if (this.color != color) {
                this.color = color;
                invalidate();
            }
        }

        void setActive(boolean active) {
            if (this.active != active) {
                this.active = active;
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int px = Math.round(sizeDp * getResources().getDisplayMetrics().density);
            setMeasuredDimension(px, px);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float s = Math.min(w, h) / 24f;
            float ox = (w - 24f * s) * 0.5f;
            float oy = (h - 24f * s) * 0.5f;
            c.save();
            c.translate(ox, oy);
            c.scale(s, s);

            stroke.setColor(color);
            stroke.setStrokeWidth(active ? 2.1f : 1.85f);
            fill.setColor(color);

            switch (iconType) {
                case ICON_DRIVE:
                    drawDriveGauge(c);
                    break;
                case ICON_COCKPIT:
                    drawCockpitCar(c);
                    break;
                case ICON_APPS:
                    drawAppsGrid(c);
                    break;
                case ICON_SETTINGS:
                    drawSettingsGear(c);
                    break;
                case ICON_PLAY:
                    drawPlay(c);
                    break;
                case ICON_PAUSE:
                    drawPause(c);
                    break;
                case ICON_CHEVRON_DOWN:
                    drawChevron(c, 0);
                    break;
                case ICON_CHEVRON_UP:
                    drawChevron(c, 1);
                    break;
                case ICON_CHEVRON_RIGHT:
                    drawChevron(c, 2);
                    break;
                case ICON_CHECK:
                    drawCheck(c);
                    break;
                case ICON_DOWNLOAD:
                    drawDownload(c);
                    break;
                default:
                    break;
            }
            c.restore();
        }

        private void drawDriveGauge(Canvas c) {
            // Subtle active dial fill
            if (active) {
                fill.setColor((color & 0x00FFFFFF) | 0x26000000);
                c.drawCircle(12f, 12.5f, 8.8f, fill);
                fill.setColor(color);
            }
            // 240-degree sport tachometer arc
            rect.set(3.2f, 3.7f, 20.8f, 21.3f);
            c.drawArc(rect, 145f, 250f, false, stroke);

            // Speedometer ticks (top & sides)
            float sw = stroke.getStrokeWidth();
            stroke.setStrokeWidth(1.55f);
            c.drawLine(12f, 5.6f, 12f, 7.2f, stroke);
            c.drawLine(6.5f, 8.5f, 7.7f, 9.4f, stroke);
            c.drawLine(17.5f, 8.5f, 16.3f, 9.4f, stroke);
            stroke.setStrokeWidth(sw);

            // Sport needle sweeping up-right + center hub
            c.drawLine(12f, 13.4f, 16.6f, 8.8f, stroke);
            c.drawCircle(12f, 13.4f, 1.85f, fill);

            // Clean lower horizon baseline
            stroke.setStrokeWidth(1.5f);
            c.drawLine(8.2f, 18.6f, 15.8f, 18.6f, stroke);
        }

        private void drawCockpitCar(Canvas c) {
            // Sleek front-view sports car / crossover silhouette
            path.reset();
            path.moveTo(5.6f, 10.6f);
            path.lineTo(7.4f, 6.2f);
            path.quadTo(8.0f, 5.0f, 9.5f, 5.0f);
            path.lineTo(14.5f, 5.0f);
            path.quadTo(16.0f, 5.0f, 16.6f, 6.2f);
            path.lineTo(18.4f, 10.6f);
            path.quadTo(20.6f, 11.2f, 20.6f, 13.4f);
            path.lineTo(20.6f, 16.8f);
            path.quadTo(20.6f, 17.6f, 19.6f, 17.6f);
            path.lineTo(4.4f, 17.6f);
            path.quadTo(3.4f, 17.6f, 3.4f, 16.8f);
            path.lineTo(3.4f, 13.4f);
            path.quadTo(3.4f, 11.2f, 5.6f, 10.6f);
            path.close();

            if (active) {
                fill.setColor((color & 0x00FFFFFF) | 0x2A000000);
                c.drawPath(path, fill);
                fill.setColor(color);
            }
            c.drawPath(path, stroke);

            // Windshield base divider
            stroke.setStrokeWidth(1.4f);
            c.drawLine(5.8f, 10.8f, 18.2f, 10.8f, stroke);

            // Jewel Eye LED headlights
            c.drawCircle(7.1f, 14.2f, 1.35f, fill);
            c.drawCircle(16.9f, 14.2f, 1.35f, fill);

            // Front tires
            stroke.setStrokeWidth(2.0f);
            c.drawLine(6.2f, 17.8f, 6.2f, 19.8f, stroke);
            c.drawLine(17.8f, 17.8f, 17.8f, 19.8f, stroke);
        }

        private void drawAppsGrid(Canvas c) {
            // Crisp 2x2 rounded-tile automotive app launcher grid
            float r = 2.0f;
            float[][] tiles = {
                { 3.8f, 3.8f, 10.4f, 10.4f },
                { 13.6f, 3.8f, 20.2f, 10.4f },
                { 3.8f, 13.6f, 10.4f, 20.2f },
                { 13.6f, 13.6f, 20.2f, 20.2f }
            };
            for (int i = 0; i < tiles.length; i++) {
                rect.set(tiles[i][0], tiles[i][1], tiles[i][2], tiles[i][3]);
                if (active) {
                    fill.setColor((color & 0x00FFFFFF) | (i == 1 ? 0x66000000 : 0x26000000));
                    c.drawRoundRect(rect, r, r, fill);
                }
                c.drawRoundRect(rect, r, r, stroke);
            }
        }

        private void drawSettingsGear(Canvas c) {
            // Clean 8-tooth precision gear with inner ring
            if (active) {
                fill.setColor((color & 0x00FFFFFF) | 0x26000000);
                c.drawCircle(12f, 12f, 6.2f, fill);
                fill.setColor(color);
            }
            c.drawCircle(12f, 12f, 6.1f, stroke);
            c.drawCircle(12f, 12f, 2.4f, stroke);
            float sw = stroke.getStrokeWidth();
            stroke.setStrokeWidth(2.2f);
            for (int i = 0; i < 8; i++) {
                double rad = Math.toRadians(i * 45.0);
                float x1 = (float) (12.0 + Math.cos(rad) * 6.4);
                float y1 = (float) (12.0 + Math.sin(rad) * 6.4);
                float x2 = (float) (12.0 + Math.cos(rad) * 9.0);
                float y2 = (float) (12.0 + Math.sin(rad) * 9.0);
                c.drawLine(x1, y1, x2, y2, stroke);
            }
            stroke.setStrokeWidth(sw);
        }

        private void drawPlay(Canvas c) {
            path.reset();
            path.moveTo(7.5f, 5.2f);
            path.lineTo(18.8f, 12.0f);
            path.lineTo(7.5f, 18.8f);
            path.close();
            c.drawPath(path, fill);
        }

        private void drawPause(Canvas c) {
            rect.set(6.5f, 5.2f, 10.3f, 18.8f);
            c.drawRoundRect(rect, 1.2f, 1.2f, fill);
            rect.set(13.7f, 5.2f, 17.5f, 18.8f);
            c.drawRoundRect(rect, 1.2f, 1.2f, fill);
        }

        private void drawChevron(Canvas c, int dir) {
            path.reset();
            if (dir == 0) { // Down
                path.moveTo(6.5f, 9.2f);
                path.lineTo(12f, 14.8f);
                path.lineTo(17.5f, 9.2f);
            } else if (dir == 1) { // Up
                path.moveTo(6.5f, 14.8f);
                path.lineTo(12f, 9.2f);
                path.lineTo(17.5f, 14.8f);
            } else { // Right
                path.moveTo(9.2f, 6.5f);
                path.lineTo(14.8f, 12f);
                path.lineTo(9.2f, 17.5f);
            }
            stroke.setStrokeWidth(2.2f);
            c.drawPath(path, stroke);
        }

        private void drawCheck(Canvas c) {
            path.reset();
            path.moveTo(5.2f, 12.4f);
            path.lineTo(9.8f, 17.0f);
            path.lineTo(18.8f, 7.2f);
            stroke.setStrokeWidth(2.6f);
            c.drawPath(path, stroke);
        }

        private void drawDownload(Canvas c) {
            stroke.setStrokeWidth(2.2f);
            c.drawLine(12f, 4.5f, 12f, 14.8f, stroke);
            path.reset();
            path.moveTo(7.8f, 11.2f);
            path.lineTo(12f, 15.6f);
            path.lineTo(16.2f, 11.2f);
            c.drawPath(path, stroke);
            path.reset();
            path.moveTo(5.5f, 18.8f);
            path.lineTo(18.5f, 18.8f);
            c.drawPath(path, stroke);
        }
    }

    private PrecisionIcons() { }
}
