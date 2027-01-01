package com.rdx.fullscreen.usbhelper;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/**
 * Recordings that leave the car for people who accepted it. Only segments written under that
 * phone's permission carry its code in the name, and only lines on the allow list go out: a line
 * nobody thought about stays in the car. The full local file is never touched.
 */
final class DiagShare {
    static final Pattern NAME = Pattern.compile("sess-(\\d{8}-\\d{6}-s\\d{3,4})-share-([0-9A-F]{6})\\.log");
    private static final String SENT = "shared.txt";
    private static final int MAX_TEXT = 900 * 1024;

    private static final Pattern OWN = Pattern.compile("^(?:\\[PRE\\] )?\\d{2}:\\d{2}:\\d{2}\\.\\d{3} \\[(?:SYS_HB|CPU_TOP|CPU_OWN|SESSION_START|SESSION_END"
        + "|EVENT|AUDIO_FOCUS|VIDEO_FREEZE|INCIDENT_START)\\] .*");
    private static final Pattern LOGCAT = Pattern.compile("^(?:\\[PRE\\] )?\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3} [IWEF]/([\\w.]+) *\\( *\\d+\\): (.*)$");
    private static final Pattern EVENTS = Pattern.compile("^(?:\\d+ )?(?:T2[0-9]{2}_|T350_|P[34]_(?!DEVICE)|AUDIO_|MIRROR_(?!TOUCH|KEY)|OTA_|WIRELESS_|FEATURE_SWITCHES|RECONNECT_"
        + "|SESSION_|SPLIT |NAV_MAP_PACE|WARMUP_MASK|STILL_SCREEN|STUCK_SCREEN|FIRST FRAME|VIDEO_FPS|VIDEO SELECTED|Video (?:queue|focus)|Decoder |Transport (?:read|write)"
        + "|Surface ready|SETTINGS_(?:VIDEO_FPS|DPI|WIRELESS|STUTTER|CONTINUOUS|FEATURE)|MEDIA_SOURCE_|TALK_|PERSIST_|=== Service started|\\*\\*\\* USB_DEVICE_|MAP_|OVERLAY_).*");

    private static final Pattern THROWN = Pattern.compile("([\\w.$]*(?:Exception|Error|Throwable))\\s*:.*");
    private static final Pattern QUOTED = Pattern.compile("\"[^\"]*\"|'[^']*'");
    private static final Pattern TEXT = Pattern.compile("(?i)\\b(title|street|road|song|artist|album|name|text|host|dest\\w*|query|label|driver|user|url|uri|extras|serial)\\s*[=:].*");
    private static final Pattern URL = Pattern.compile("(?i)\\b[a-z][a-z0-9+.-]*://\\S+");
    private static final Pattern IPV4 = Pattern.compile("/?\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b(?::\\d+)?");
    private static final Pattern IPV6 = Pattern.compile("(?i)/?\\b[0-9a-f]{1,4}(?:::?[0-9a-f]{1,4}){3,}\\b(?:%\\w+)?");
    private static final Pattern PATH = Pattern.compile("(?<![\\w/])/[\\w.-]+(?:/[\\w.@-]+)+");
    private static final Pattern DOTTED = Pattern.compile("(?<![\\w.])[a-z]\\w*(?:\\.[\\w$]+)+");
    private static final Pattern KNOWN = Pattern.compile("(?:com\\.rdx|com\\.honda|com\\.mitsubishi|com\\.ti|android|java|javax|dalvik|libcore|system"
        + "|com\\.android\\.(?:systemui|phone|bluetooth|server|settings|internal|nfc|defcontainer))(?:\\..*)?");

    private DiagShare() { }

    /** What may leave the car, or null to keep the line in the car. */
    static String clean(String raw) {
        String line = DiagRecorderLogic.sanitizeLine(raw);
        if (line == null) return null;
        Matcher m = LOGCAT.matcher(line);
        if (m.matches()) {
            String tag = m.group(1), msg = m.group(2);
            if (tag.equals("AndroidRuntime")) {
                String t = msg.trim();
                if (!t.matches("(?:FATAL EXCEPTION|Process|Caused by|at |\\.\\.\\. \\d+ more|[\\w.$]+(?:Exception|Error)\\b).*")) return null;
            } else if (tag.startsWith("RDX.")) {
                if (!EVENTS.matcher(msg).matches()) return null;
            } else if (!tag.equals("MediaCodec") && !tag.equals("AudioFlinger") && !tag.equals("AudioTrack")) return null;
        } else if (!OWN.matcher(line).matches() && !line.startsWith("[RECOVERED_AFTER")) return null;
        line = THROWN.matcher(line).replaceAll("$1");
        line = URL.matcher(line).replaceAll("<url>");
        line = QUOTED.matcher(line).replaceAll("<text>");
        line = TEXT.matcher(line).replaceAll("$1=<text>");
        line = IPV4.matcher(line).replaceAll("<ip>");
        // A clock time never has four groups, so hours stay readable.
        line = IPV6.matcher(line).replaceAll("<ip>");
        line = line.replaceAll("(?<![\\w/])/(?:system|vendor)/bin/([\\w-]+)", "$1").replace("creen.usbhelper=", "hackura="); // the car's own programs
        line = PATH.matcher(line).replaceAll("<path>");
        Matcher d = DOTTED.matcher(line);
        StringBuffer out = new StringBuffer();
        while (d.find()) d.appendReplacement(out, Matcher.quoteReplacement(KNOWN.matcher(d.group()).matches() ? d.group() : "<app>"));
        line = d.appendTail(out).toString().replaceAll("[^\\x20-\\x7e]", "?");
        return line.length() > 500 ? line.substring(0, 500) : line;
    }

    private static Set<String> sent(File dir) {
        Set<String> out = new LinkedHashSet<String>();
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(dir, SENT)), "UTF-8"));
            String l;
            while ((l = r.readLine()) != null) if (new File(dir, l).isFile()) out.add(l);
        } catch (IOException none) {
        } finally { if (r != null) try { r.close(); } catch (IOException ignored) { } }
        return out;
    }

    /** Oldest finished recording made for this phone and not delivered yet, or "". */
    static synchronized String next(File dir, String code) {
        String[] names = dir == null ? null : dir.list();
        if (names == null) return "";
        Arrays.sort(names);
        Set<String> done = sent(dir);
        for (String n : names) {
            Matcher m = NAME.matcher(n);
            if (m.matches() && m.group(2).equals(code) && !done.contains(n)) return n;
        }
        return "";
    }

    static synchronized void delivered(File dir, String name, String code) {
        Matcher m = NAME.matcher(name == null ? "" : name);
        if (dir == null || !m.matches() || !m.group(2).equals(code) || !new File(dir, name).isFile()) return;
        Set<String> all = sent(dir);
        all.add(name);
        FileOutputStream o = null;
        try {
            o = new FileOutputStream(new File(dir, SENT));
            for (String s : all) o.write((s + "\n").getBytes("UTF-8"));
        } catch (IOException tryAgainLater) {
        } finally { if (o != null) try { o.close(); } catch (IOException ignored) { } }
    }

    /** Filtered and compressed. Slow on purpose: the car's processor is often near its limit. */
    static byte[] pack(File dir, String name, String code, String header, long restMs) throws IOException, InterruptedException {
        Matcher m = NAME.matcher(name == null ? "" : name);
        if (dir == null || !m.matches() || !m.group(2).equals(code)) return null;
        File f = new File(dir, name);
        if (!f.isFile()) return null;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(65536);
        GZIPOutputStream zip = new GZIPOutputStream(bytes);
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"), 16384);
        try {
            zip.write((header + "\n").getBytes("UTF-8"));
            int total = 0, count = 0;
            String l;
            while (total < MAX_TEXT && (l = r.readLine()) != null) {
                if (restMs > 0 && ++count % 40 == 0) Thread.sleep(restMs);
                String c = clean(l);
                if (c == null) continue;
                byte[] b = (c + "\n").getBytes("UTF-8");
                zip.write(b);
                total += b.length;
            }
        } finally { r.close(); }
        zip.close();
        return bytes.toByteArray();
    }
}
