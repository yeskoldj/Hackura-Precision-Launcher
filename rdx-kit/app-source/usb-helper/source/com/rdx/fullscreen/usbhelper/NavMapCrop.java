package com.rdx.fullscreen.usbhelper;

/** Where the car and the road ahead sit in the 1920x720 Android Auto map, measured at one third of that size. */
final class NavMapCrop {
    static final int SHOT_W = 640, SHOT_H = 240;
    /** Square between the directions panel and the edge of the map card, with the car near the bottom centre. */
    static final int LEFT = 272, TOP = 84, SIZE = 132;
    /** Same square when the map uses the whole screen: the car moves to the middle of the wider free area. */
    static final int LEFT_FULL = 377;
    /** Columns where split screen leaves the gap between the map card and the music card (1280-1306 in full size). */
    static final int GAP_X = 425, GAP_W = 13;

    /** Chosen in Cockpit Menu: how far the view moves to the left (Waze and Uber Driver draw the car further left than Google Maps). */
    static final int[] SHIFT = { 0, 27, 46 };
    /** Side of the square for Standard and Close. A smaller square makes the road and the car look bigger. */
    static final int[] ZOOM = { SIZE, 100 };

    private NavMapCrop() { }

    /** x, y and side of the square to copy, always inside the picture. */
    static int[] area(int left, int shift, int zoom) {
        int side = ZOOM[Math.max(0, Math.min(ZOOM.length - 1, zoom))];
        int x = left - SHIFT[Math.max(0, Math.min(SHIFT.length - 1, shift))] + (SIZE - side) / 2;
        return new int[] { Math.max(0, Math.min(SHOT_W - side, x)), TOP + (SIZE - side) / 2, side };
    }

    /**
     * Left edge of the crop for this frame. gap = GAP_W columns from GAP_X, row by row; canvas = one pixel of the outer
     * right margin. The gap is flat from top to bottom: black in dark mode, or the light canvas colour in light mode.
     */
    static int left(int[] gap, int canvas) {
        int hi = Math.max((canvas >> 16) & 255, Math.max((canvas >> 8) & 255, canvas & 255));
        int lo = Math.min((canvas >> 16) & 255, Math.min((canvas >> 8) & 255, canvas & 255));
        boolean light = lo >= 190 && hi - lo <= 20;
        int run = 0;
        for (int x = 0; x < GAP_W; x++) {
            run = column(gap, x, 0, 24) || (light && column(gap, x, canvas, 14)) ? run + 1 : 0;
            if (run == 2) return LEFT;
        }
        return LEFT_FULL;
    }

    private static boolean column(int[] gap, int x, int rgb, int tolerance) {
        int same = 0, seen = 0;
        for (int y = 24; y < gap.length / GAP_W - 24; y++) {
            int p = gap[y * GAP_W + x];
            seen++;
            if (Math.abs(((p >> 16) & 255) - ((rgb >> 16) & 255)) < tolerance
                && Math.abs(((p >> 8) & 255) - ((rgb >> 8) & 255)) < tolerance
                && Math.abs((p & 255) - (rgb & 255)) < tolerance) same++;
        }
        return seen > 0 && same * 20 >= seen * 19;
    }

    /** True when the map moved enough to be worth a new picture on the cluster. */
    static boolean changed(int[] before, int[] now) {
        if (before == null || before.length != now.length) return true;
        int moved = 0, seen = 0;
        for (int i = 0; i < now.length; i += 5) {
            seen++;
            if (Math.abs(((before[i] >> 8) & 255) - ((now[i] >> 8) & 255)) > 20) moved++;
        }
        return moved * 200 > seen;
    }

    /** True when the picture has almost no detail, for example a black frame before the video starts. */
    static boolean blank(int[] px) {
        if (px == null || px.length == 0) return true;
        int min = 255, max = 0;
        for (int i = 0; i < px.length; i += 7) {
            int g = (px[i] >> 8) & 255;
            if (g < min) min = g;
            if (g > max) max = g;
        }
        return max - min < 12;
    }

    /** Spaces the readings so they never use more than 5% of the time of the thread that draws Android Auto. */
    static final class Pace {
        static final long MIN_MS = 350L, MAX_MS = 2000L;
        private double averageMs = -1d;
        synchronized void took(long ms) { averageMs = averageMs < 0d ? ms : averageMs * 0.8d + ms * 0.2d; }
        synchronized long waitMs() { return averageMs < 0d ? 500L : Math.max(MIN_MS, Math.min(MAX_MS, Math.round(averageMs * 20d))); }
        synchronized long averageMs() { return Math.max(0L, Math.round(averageMs)); }
    }
}
