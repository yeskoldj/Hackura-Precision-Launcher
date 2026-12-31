package com.rdx.fullscreen.usbhelper;

/** Where the car and the road ahead sit in the 1920x720 Android Auto map, measured at one third of that size. */
final class NavMapCrop {
    static final int SHOT_W = 640, SHOT_H = 240;
    /** Square between the directions panel and the edge of the map card, with the car near the bottom centre. */
    static final int LEFT = 272, TOP = 84, SIZE = 132;

    private NavMapCrop() { }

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
}
