package com.rdx.fullscreen.usbhelper;

/**
 * What changed in every vehicle version and everything the launcher can do, in pages that fit the 1920x720 screen.
 * The pad reports one touch at a time, so pages change with buttons. Update it with every vehicle version.
 */
final class CarNews {
    /** title, then up to seven lines. The first page is the installed version. */
    static final String[][] PAGES = {
        {"What\u2019s new",
            "Optional Trackpad pointer mode: cursor stays where you leave it (Direct is default, Cockpit Menu \u2192 Touchpad).",
            "Side-edge touchpad scroll overhauled for smoother, more predictable scrolling in AA and Car Apps.",
            "Split screen supports Android Auto 18.3+ (Cielo edge-to-edge) and Light Mode alongside Coolwalk.",
            "Car Browser Now Playing shows on the Launcher card and forwards to the Acura speedometer MID / HUD.",
            "Stability fixes for Trackpad drags, scroll re-grab, WebView wheel scrolling, and muted video previews."},
        {"What you can do: video and sound",
            "Car apps: YouTube, Netflix, Spotify, Plex, a browser and the sites you add on the phone.",
            "Side-panel button: moves between Android Auto and what you left open.",
            "Steering wheel: next, previous and pause control the video on this screen.",
            "Talk button: searches inside the open app. The phone\u2019s microphone listens.",
            "Audio sync: if lips and voice do not match, change it in the phone app while a video plays.",
            "Video size and stream volume: Cockpit Menu, Video & Audio."},
        {"What you can do: your cockpit",
            "Seven clocks, five color themes and your own photo as wallpaper: Cockpit Menu, Appearance and Clock.",
            "Panel on the left or right, and icons in black and white or in color.",
            "Order, hide and favorite apps: Cockpit Menu, App Manager.",
            "Welcome animation: choose your car and its length in the phone app.",
            "Your name comes from the connected phone.",
            "The phone connects by itself when you start the car."},
        {"Earlier versions",
            "mirror25: split screen beside Android Auto, updated side-panel cycle, paged What\u2019s new, reliable welcome animation.",
            "mirror22: side-panel button returns to the video you left open. Cleaner message alerts.",
            "mirror21: welcome animation, steering-wheel buttons, voice search and new Sport look.",
            "mirror21: panel side, icon style, and wallpapers that stay after a restart.",
            "mirror16: first Precision Launcher, with themes, clocks, wallpapers and Cockpit Menu."},
    };

    private CarNews() { }

    static int page(int wanted) { return Math.max(0, Math.min(PAGES.length - 1, wanted)); }

    static String title(int page, int version) { return page == 0 ? PAGES[0][0] + " in mirror" + version : PAGES[page][0]; }

    static String body(int page) {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < PAGES[page].length; i++) out.append(i > 1 ? "\n" : "").append("\u2022  ").append(PAGES[page][i]);
        return out.toString();
    }
}
