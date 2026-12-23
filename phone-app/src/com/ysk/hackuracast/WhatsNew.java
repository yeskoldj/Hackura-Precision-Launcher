package com.ysk.hackuracast;

/** What changed in each version, shown once after an update and on demand from the Updates card. Newest first. */
final class WhatsNew {
    private static final String[][] NOTES = {
        {"5.1",
            "Opening a car app always starts full screen. The side-panel button cycles Android Auto, your open app, split screen (both together), and Launcher.",
            "Split screen keeps the video visible beside Android Auto without covering it, and removes the floating Map button over full-screen videos. Needs vehicle mirror25."},
        {"4.9",
            "Split screen in the car (vehicle mirror24): your video takes one of Android Auto's two cards, large or small, and Android Auto stays whole. The pad reaches both sides.",
            "Turn it on with Map in the video toolbar or in Cockpit Menu \u2192 Video & Audio."},
        {"4.7",
            "Connects by itself when you start the car, also with wireless Android Auto adapters.",
            "Comes back on its own after the car is turned off and on.",
            "Audio sync starts at 180 ms, so picture and sound match from the first video. You can still change it on the main screen.",
            "Side-panel button: goes through Android Auto, the launcher and the video you left open (vehicle mirror22).",
            "This list, after every update."},
        {"4.6", "The app has its own icon."},
        {"4.5",
            "Updates from this app, without a laptop.",
            "Welcome animation in the car, with your name.",
            "Steering-wheel buttons control the video on the car screen.",
            "Audio keeps playing when you leave a car app."},
    };

    private WhatsNew() { }

    /** Notes for every version after "seen", up to "installed". Empty if there is nothing to tell. */
    static String since(String seen, String installed) {
        StringBuilder out = new StringBuilder();
        for (String[] version : NOTES) {
            if (!AppUpdater.newer(version[0], seen) || AppUpdater.newer(version[0], installed)) continue;
            if (out.length() > 0) out.append("\n\n");
            out.append("Version ").append(version[0]);
            for (int i = 1; i < version.length; i++) out.append("\n\u2022  ").append(version[i]);
        }
        return out.toString();
    }
}
