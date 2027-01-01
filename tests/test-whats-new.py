"""Host test for the list of changes and the notice for an older vehicle version."""
import re, subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
src = root / 'phone-app/src/com/ysk/hackuracast'
updater = (src / 'AppUpdater.java').read_text()
newer = re.search(r'    static boolean newer\(.*?\n    }\n', updater, re.S).group(0)
rel_cls = re.search(r'    static final class Release \{.*?\n    }\n', updater, re.S).group(0)
vrel_cls = re.search(r'    static final class VehicleRelease \{.*?\n    }\n', updater, re.S).group(0)
fmt_status = re.search(r'    static String formatCheckStatus\(.*?\n    }\n', updater, re.S).group(0)
version = re.search(r'android:versionName="([\d.]+)"', (root / 'phone-app/AndroidManifest.xml').read_text()).group(1)
test = """
package com.ysk.hackuracast;
public class CheckNews {
    static void has(String text, String part) { if (!text.contains(part)) throw new AssertionError("missing: " + part + " in " + text); }
    static void not(String text, String part) { if (text.contains(part)) throw new AssertionError("unexpected: " + part); }
    static void expect(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] a) {
        String now = a[0];
        String update = WhatsNew.since("5.6.39", now, 65);
        has(update, "Version " + now); not(update, "Version 5.6.39  "); not(update, "needs vehicle");
        has(WhatsNew.since("5.6.38", now, 64), "(needs vehicle mirror65)");
        has(WhatsNew.since("5.6.36", now, 62), "(needs vehicle mirror63)");
        has(WhatsNew.since("5.6.35", now, 61), "(needs vehicle mirror62)");
        has(WhatsNew.since("5.6.34", now, 60), "(needs vehicle mirror61)");
        has(WhatsNew.since("5.6.33", now, 59), "(needs vehicle mirror60)");
        has(WhatsNew.since("5.6.32", now, 58), "(needs vehicle mirror59)");
        has(WhatsNew.since("5.6.31", now, 57), "(needs vehicle mirror58)");
        has(WhatsNew.since("5.6.30", now, 56), "(needs vehicle mirror57)");
        has(WhatsNew.since("5.6.27", now, 53), "(needs vehicle mirror54)");
        has(WhatsNew.since("5.6.25", now, 52), "(needs vehicle mirror53)");
        has(WhatsNew.since("5.6.23", now, 49), "(needs vehicle mirror52)");
        has(WhatsNew.since("5.6.22", now, 48), "(needs vehicle mirror49)");
        has(WhatsNew.since("5.6.21", now, 47), "(needs vehicle mirror48)");
        has(WhatsNew.since("5.6.20", now, 46), "(needs vehicle mirror47)");
        has(WhatsNew.since("5.6.19", now, 45), "(needs vehicle mirror46)");
        has(WhatsNew.since("5.6.18", now, 44), "(needs vehicle mirror45)");
        has(WhatsNew.since("5.6.17", now, 43), "(needs vehicle mirror44)");
        has(WhatsNew.since("5.6.16", now, 42), "(needs vehicle mirror43)");
        has(WhatsNew.since("5.6.15", now, 41), "(needs vehicle mirror42)");
        has(WhatsNew.since("5.6.14", now, 40), "(needs vehicle mirror41)");
        has(WhatsNew.since("5.6.13", now, 39), "(needs vehicle mirror40)");
        has(WhatsNew.since("5.6.11", now, 38), "(needs vehicle mirror39)");
        has(WhatsNew.since("5.6.9", now, 37), "(needs vehicle mirror38)");
        has(WhatsNew.since("5.6.8", now, 36), "(needs vehicle mirror37)");
        has(WhatsNew.since("5.6.7", now, 35), "(needs vehicle mirror36)");
        has(WhatsNew.since("5.6.5", now, 33), "(needs vehicle mirror35)");
        has(WhatsNew.since("5.6.4", now, 32), "(needs vehicle mirror33)");
        has(WhatsNew.since("5.6.3", now, 31), "(needs vehicle mirror32)");
        has(WhatsNew.since("5.6.2", now, 30), "(needs vehicle mirror31)");
        has(WhatsNew.since("5.6.1", now, 29), "(needs vehicle mirror30)");
        has(WhatsNew.since("5.6", now, 28), "(needs vehicle mirror29)");
        has(WhatsNew.since("5.5", now, 27), "(needs vehicle mirror28)");
        has(WhatsNew.since("5.4", now, 26), "(needs vehicle mirror27)");
        has(WhatsNew.since("5.3", now, 25), "(needs vehicle mirror26)");
        has(WhatsNew.since("5.2", now, 22), "(needs vehicle mirror25)");
        expect(WhatsNew.since(now, now, 65).isEmpty());
        String first = WhatsNew.everything(now, 0);
        for (String v : new String[] {now, "5.6.39", "5.6.38", "5.6.37", "5.6.36", "5.6.35", "5.6.34", "5.6.33", "5.6.32", "5.6.31", "5.6.30", "5.6.29", "5.6.28", "5.6.27", "5.6.26", "5.6.25", "5.6.24", "5.6.23", "5.6.22", "5.6.21", "5.6.20", "5.6.19", "5.6.18", "5.6.17", "5.6.16", "5.6.15", "5.6.14", "5.6.13", "5.6.12", "5.6.11", "5.6.10", "5.6.9", "5.6.8", "5.6.7", "5.6.6", "5.6.5", "5.6.4", "5.6.3", "5.6.2", "5.6.1", "5.6", "5.5", "5.4", "5.3", "5.2", "4.7", "4.6", "4.5", "4.0"}) has(first, "Version " + v);
        has(first, "Audio sync"); has(first, "phone app only"); has(first, "phone app and vehicle mirror65"); has(first, "phone app and vehicle mirror64"); has(first, "phone app and vehicle mirror63"); has(first, "phone app and vehicle mirror62"); has(first, "phone app and vehicle mirror61"); has(first, "phone app and vehicle mirror60"); has(first, "phone app and vehicle mirror59"); has(first, "phone app and vehicle mirror58"); has(first, "phone app and vehicle mirror57"); has(first, "phone app and vehicle mirror56"); has(first, "phone app and vehicle mirror55"); has(first, "phone app and vehicle mirror54"); has(first, "phone app and vehicle mirror53"); has(first, "phone app and vehicle mirror52"); has(first, "phone app and vehicle mirror49"); has(first, "phone app and vehicle mirror48"); has(first, "phone app and vehicle mirror47"); has(first, "phone app and vehicle mirror46"); has(first, "phone app and vehicle mirror45"); has(first, "phone app and vehicle mirror44"); has(first, "phone app and vehicle mirror43"); has(first, "phone app and vehicle mirror42"); has(first, "phone app and vehicle mirror41"); has(first, "phone app and vehicle mirror40"); has(first, "phone app and vehicle mirror39"); has(first, "phone app and vehicle mirror38"); has(first, "phone app and vehicle mirror37"); has(first, "phone app and vehicle mirror36"); has(first, "phone app and vehicle mirror35"); has(first, "phone app and vehicle mirror33"); has(first, "phone app and vehicle mirror32"); has(first, "phone app and vehicle mirror31"); has(first, "phone app and vehicle mirror30"); has(first, "phone app and vehicle mirror29"); has(first, "phone app and vehicle mirror28"); has(first, "phone app and vehicle mirror27"); has(first, "phone app and vehicle mirror26"); has(first, "phone app and vehicle mirror25"); has(first, "phone app and vehicle mirror22");
        has(first, "Quick Actions & Layout Presets"); has(first, "Smart Resume"); has(first, "Interactive Feature Tour"); has(first, "Quick Switcher"); has(first, "Adaptive App Layout"); has(first, "Multi-Driver Profiles"); has(first, "Split screen"); has(first, "Trackpad pointer mode"); has(first, "Cluster & HUD Now Playing"); has(first, "Adjustable Launcher Text size"); has(first, "OEM Speedometer MID Gauges"); has(first, "Phone Wi-Fi Vehicle Updates"); has(first, "1-Tap GitHub Vehicle OTA");
        has(WhatsNew.features(37), "(needs vehicle mirror38)");
        has(WhatsNew.features(36), "(needs vehicle mirror37)");
        has(WhatsNew.features(35), "(needs vehicle mirror36)");
        has(WhatsNew.features(33), "(needs vehicle mirror35)");
        has(WhatsNew.features(32), "(needs vehicle mirror33)");
        has(WhatsNew.features(27), "(needs vehicle mirror28)");
        has(WhatsNew.features(26), "(needs vehicle mirror27)");
        has(WhatsNew.features(25), "(needs vehicle mirror26)");
        has(WhatsNew.features(22), "(needs vehicle mirror25)");
        has(WhatsNew.features(16), "(needs vehicle mirror22)");
        int latest = WhatsNew.LATEST_VEHICLE;
        expect(latest == 65);
        expect(!WhatsNew.vehicleBehind(0, latest) && !WhatsNew.vehicleBehind(latest, latest) && !WhatsNew.vehicleBehind(66, latest) && WhatsNew.vehicleBehind(64, latest) && WhatsNew.vehicleBehind(63, latest) && WhatsNew.vehicleBehind(62, latest) && WhatsNew.vehicleBehind(61, latest) && WhatsNew.vehicleBehind(60, latest) && WhatsNew.vehicleBehind(59, latest) && WhatsNew.vehicleBehind(58, latest) && WhatsNew.vehicleBehind(57, latest) && WhatsNew.vehicleBehind(56, latest) && WhatsNew.vehicleBehind(55, latest) && WhatsNew.vehicleBehind(54, latest) && WhatsNew.vehicleBehind(53, latest) && WhatsNew.vehicleBehind(52, latest) && WhatsNew.vehicleBehind(51, latest) && WhatsNew.vehicleBehind(50, latest) && WhatsNew.vehicleBehind(49, latest) && WhatsNew.vehicleBehind(48, latest) && WhatsNew.vehicleBehind(47, latest) && WhatsNew.vehicleBehind(46, latest) && WhatsNew.vehicleBehind(45, latest) && WhatsNew.vehicleBehind(44, latest) && WhatsNew.vehicleBehind(43, latest) && WhatsNew.vehicleBehind(42, latest) && WhatsNew.vehicleBehind(41, latest) && WhatsNew.vehicleBehind(40, latest) && WhatsNew.vehicleBehind(39, latest) && WhatsNew.vehicleBehind(38, latest) && WhatsNew.vehicleBehind(37, latest) && WhatsNew.vehicleBehind(36, latest) && WhatsNew.vehicleBehind(35, latest) && WhatsNew.vehicleBehind(34, latest) && WhatsNew.vehicleBehind(33, latest) && WhatsNew.vehicleBehind(32, latest) && WhatsNew.vehicleBehind(31, latest) && WhatsNew.vehicleBehind(30, latest) && WhatsNew.vehicleBehind(29, latest) && WhatsNew.vehicleBehind(28, latest) && WhatsNew.vehicleBehind(27, latest) && WhatsNew.vehicleBehind(26, latest) && WhatsNew.vehicleBehind(25, latest) && WhatsNew.vehicleBehind(22, latest) && WhatsNew.vehicleBehind(21, latest));
        String behind64 = WhatsNew.vehicleNotice(64, latest);
        has(behind64, "mirror64"); has(behind64, "mirror65"); has(behind64, "Seat Adjustment on Screen"); not(behind64, "Automatic Logs");
        String behind63 = WhatsNew.vehicleNotice(63, latest);
        has(behind63, "mirror63"); has(behind63, "mirror65"); has(behind63, "Automatic Logs"); not(behind63, "Reporter Code");
        String behind62 = WhatsNew.vehicleNotice(62, latest);
        has(behind62, "mirror62"); has(behind62, "mirror65"); has(behind62, "More Helpful Diagnostics"); not(behind62, "Video Catches Up");
        String behind61 = WhatsNew.vehicleNotice(61, latest);
        has(behind61, "mirror61"); has(behind61, "mirror65"); has(behind61, "Video Catches Up"); not(behind61, "Match Drive Mode");
        String behind60 = WhatsNew.vehicleNotice(60, latest);
        has(behind60, "mirror60"); has(behind60, "mirror65"); has(behind60, "Match Drive Mode"); not(behind60, "Map Stays During a Route");
        String behind59 = WhatsNew.vehicleNotice(59, latest);
        has(behind59, "mirror59"); has(behind59, "mirror65"); has(behind59, "Map Stays During a Route"); not(behind59, "Mini Map in Full Screen");
        String behind58 = WhatsNew.vehicleNotice(58, latest);
        has(behind58, "mirror58"); has(behind58, "mirror65"); has(behind58, "Mini Map in Full Screen"); not(behind58, "Simpler Hackura Settings");
        String behind57 = WhatsNew.vehicleNotice(57, latest);
        has(behind57, "mirror57"); has(behind57, "mirror65"); has(behind57, "Simpler Hackura Settings"); not(behind57, "Mini Map on the Cluster");
        String behind56 = WhatsNew.vehicleNotice(56, latest);
        has(behind56, "mirror56"); has(behind56, "mirror65"); has(behind56, "Mini Map on the Cluster"); not(behind56, "New Turn Arrow (Beta)");
        String behind55 = WhatsNew.vehicleNotice(55, latest);
        has(behind55, "mirror55"); has(behind55, "mirror65"); has(behind55, "New Turn Arrow (Beta)");
        String behind54 = WhatsNew.vehicleNotice(54, latest);
        has(behind54, "mirror54"); has(behind54, "mirror65"); has(behind54, "Android Auto Startup Black Screen Fix");
        String behind53 = WhatsNew.vehicleNotice(53, latest);
        has(behind53, "mirror53"); has(behind53, "mirror65"); has(behind53, "Feature Tour & Quick Actions Freeze Fix");
        String behind52 = WhatsNew.vehicleNotice(52, latest);
        has(behind52, "mirror52"); has(behind52, "mirror65"); has(behind52, "Built-in Wireless AA Anti-Freeze Hardening");
        String behind49 = WhatsNew.vehicleNotice(49, latest);
        has(behind49, "mirror49"); has(behind49, "mirror65"); has(behind49, "Startup USB Permission Reliability Fix");
        String behind48 = WhatsNew.vehicleNotice(48, latest);
        has(behind48, "mirror48"); has(behind48, "mirror65"); has(behind48, "OEM IDS Individual Settings");
        String behind47 = WhatsNew.vehicleNotice(47, latest);
        has(behind47, "mirror47"); has(behind47, "mirror65"); has(behind47, "Independent Ignition-Based Cinematic Welcome");
        String behind46 = WhatsNew.vehicleNotice(46, latest);
        has(behind46, "mirror46"); has(behind46, "mirror65"); has(behind46, "Native Sport Performance Timers & Full Tour Freeze Fix");
        String behind45 = WhatsNew.vehicleNotice(45, latest);
        has(behind45, "mirror45"); has(behind45, "mirror65"); has(behind45, "Automatic Wireless AA Pause for Vehicle Updates");
        String behind44 = WhatsNew.vehicleNotice(44, latest);
        has(behind44, "mirror44"); has(behind44, "mirror65"); has(behind44, "Cleaned up in-app Now Playing MID labels");
        String behind43 = WhatsNew.vehicleNotice(43, latest);
        has(behind43, "mirror43"); has(behind43, "mirror65"); has(behind43, "Now Playing MID Clean Song/Artist Alternation");
        String behind42 = WhatsNew.vehicleNotice(42, latest);
        has(behind42, "mirror42"); has(behind42, "mirror65"); has(behind42, "Now Playing MID v2");
        String behind41 = WhatsNew.vehicleNotice(41, latest);
        has(behind41, "mirror41"); has(behind41, "mirror65"); has(behind41, "Now Playing MID");
        String behind40 = WhatsNew.vehicleNotice(40, latest);
        has(behind40, "mirror40"); has(behind40, "mirror65"); has(behind40, "Theme-Synced Precision Volume HUD");
        String behind39 = WhatsNew.vehicleNotice(39, latest);
        has(behind39, "mirror39"); has(behind39, "mirror65"); has(behind39, "1-Tap YouTube Touchpad Stabilization");
        String behind38 = WhatsNew.vehicleNotice(38, latest);
        has(behind38, "mirror38"); has(behind38, "mirror65"); has(behind38, "Quick Actions & Side-Panel Hotfix");
        String behind37 = WhatsNew.vehicleNotice(37, latest);
        has(behind37, "mirror37"); has(behind37, "mirror65"); has(behind37, "Quick Actions & Layout Presets"); has(behind37, "Smart Resume"); not(behind37, "Interactive Feature Tour");
        String behind36 = WhatsNew.vehicleNotice(36, latest);
        has(behind36, "mirror36"); has(behind36, "mirror65"); has(behind36, "Interactive Feature Tour"); not(behind36, "Quick Switcher (Alt+Tab)");
        String behind35 = WhatsNew.vehicleNotice(35, latest);
        has(behind35, "mirror35"); has(behind35, "mirror65"); has(behind35, "Quick Switcher"); has(behind35, "Adaptive App Layout"); not(behind35, "1-Tap GitHub Vehicle OTA");
        String behind33 = WhatsNew.vehicleNotice(33, latest);
        has(behind33, "mirror33"); has(behind33, "mirror65"); has(behind33, "Universal Zero-OEM"); not(behind33, "Phone Wi-Fi Vehicle Updates");
        String behind32 = WhatsNew.vehicleNotice(32, latest);
        has(behind32, "mirror32"); has(behind32, "mirror65"); has(behind32, "Phone Wi-Fi Vehicle Updates"); not(behind32, "Persistent Owner Signing Key");
        String behind31 = WhatsNew.vehicleNotice(31, latest);
        has(behind31, "mirror31"); has(behind31, "mirror65"); has(behind31, "Persistent Owner Signing Key"); not(behind31, "Nav MID Arrow + Speed");
        String behind30 = WhatsNew.vehicleNotice(30, latest);
        has(behind30, "mirror30"); has(behind30, "mirror65"); has(behind30, "Nav MID Arrow + Speed"); not(behind30, "Fixed missing Google Maps / Waze turn-by-turn arrows");
        String behind29 = WhatsNew.vehicleNotice(29, latest);
        has(behind29, "mirror29"); has(behind29, "mirror65"); has(behind29, "Fixed missing Google Maps / Waze turn-by-turn arrows"); not(behind29, "Fixed Cluster MID startup race");
        String behind28 = WhatsNew.vehicleNotice(28, latest);
        has(behind28, "mirror28"); has(behind28, "mirror65"); has(behind28, "Fixed Cluster MID startup race"); not(behind28, "OEM Speedometer MID Gauges");
        String behind27 = WhatsNew.vehicleNotice(27, latest);
        has(behind27, "mirror27"); has(behind27, "mirror65"); has(behind27, "OEM Speedometer MID Gauges"); not(behind27, "Adjustable Launcher Text size");
        expect(behind27.indexOf("OEM Speedometer MID Gauges") == behind27.lastIndexOf("OEM Speedometer MID Gauges"));
        String behind26 = WhatsNew.vehicleNotice(26, latest);
        has(behind26, "mirror26"); has(behind26, "mirror65"); has(behind26, "Adjustable Launcher Text size"); has(behind26, "OEM Speedometer MID Gauges"); not(behind26, "Trackpad pointer mode");
        expect(behind26.indexOf("Adjustable Launcher Text size") == behind26.lastIndexOf("Adjustable Launcher Text size"));
        String behind25 = WhatsNew.vehicleNotice(25, latest);
        has(behind25, "mirror25"); has(behind25, "mirror65"); has(behind25, "Trackpad pointer mode"); has(behind25, "Cluster & HUD Now Playing"); has(behind25, "Adjustable Launcher Text size"); not(behind25, "\u2022  Split screen"); not(behind25, "Side-panel button");
        expect(behind25.indexOf("Trackpad pointer mode") == behind25.lastIndexOf("Trackpad pointer mode"));
        expect(behind25.indexOf("Cluster & HUD Now Playing") == behind25.lastIndexOf("Cluster & HUD Now Playing"));
        String behind22 = WhatsNew.vehicleNotice(22, latest);
        has(behind22, "mirror22"); has(behind22, "mirror65"); has(behind22, "Split screen"); has(behind22, "Trackpad pointer mode"); not(behind22, "Side-panel button");
        String old = WhatsNew.vehicleNotice(21, latest);
        has(old, "mirror21"); has(old, "Side-panel button"); has(old, "Split screen"); not(old, "Steering-wheel"); expect(old.indexOf("Side-panel button") == old.lastIndexOf("Side-panel button"));
        has(WhatsNew.vehicleNotice(16, latest), "Steering-wheel");

        // Update-check status formatting: must report up to date when vehicle already matches GitHub mirror version
        AppUpdater.VehicleRelease m35 = new AppUpdater.VehicleRelease(35, "HackuraVehicle-mirror35.apk", "https://example/m35.apk");
        AppUpdater.Release pNext = new AppUpdater.Release("5.6.8", "https://example/p.apk");
        expect("Phone app and vehicle are up to date.".equals(AppUpdater.formatCheckStatus(null, m35, 35, true)));
        expect("Phone app and vehicle are up to date.".equals(AppUpdater.formatCheckStatus(null, m35, 36, true)));
        expect("Phone app is up to date. Vehicle update mirror35 is available.".equals(AppUpdater.formatCheckStatus(null, m35, 33, true)));
        expect("Phone app is up to date. Connect to vehicle to check for vehicle updates.".equals(AppUpdater.formatCheckStatus(null, m35, 0, true)));
        expect("Version 5.6.8 is available.".equals(AppUpdater.formatCheckStatus(pNext, m35, 35, true)));
        expect("".equals(AppUpdater.formatCheckStatus(null, m35, 35, false)));
    }
}
"""
with tempfile.TemporaryDirectory() as work:
    f, stub = Path(work) / 'CheckNews.java', Path(work) / 'AppUpdater.java'
    f.write_text(test)
    stub.write_text('package com.ysk.hackuracast;\nfinal class AppUpdater {\n' + rel_cls + vrel_cls + newer + fmt_status + '}\n')
    subprocess.run([jdk / 'javac', '--release', '8', '-encoding', 'UTF-8', '-nowarn', '-Xlint:-options', '-d', work, src / 'WhatsNew.java', stub, f], check=True)
    subprocess.run([jdk / 'java', '-cp', work, 'com.ysk.hackuracast.CheckNews', version], check=True)

main_act = (src / 'MainActivity.java').read_text()
assert 'Send Local Vehicle APK' not in main_act, 'Manual APK sideload button must not sit on the front Updates card'
assert 'confirmDeveloperVehicleApk(' in main_act and 'Manual Vehicle APK Sideload (Testers Only)' in main_act, \
    'Developer manual APK sideload must live inside Settings behind a confirmation dialog'
assert 'showWhatsNewDiscovery(' in main_act and 'Technical Changelog' in main_act, \
    'Phone What\'s New must provide structured feature discovery cards with separate Technical Changelog'

# Verify shared/release-notes.json schema parity across Vehicle (CarNews.java) and Phone (WhatsNew.java)
import json
schema = json.loads((root / 'shared/release-notes.json').read_text(encoding='utf-8'))
assert schema['schemaVersion'] == 1
veh_news_src = (root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/CarNews.java').read_text(encoding='utf-8')
phone_news_src = (src / 'WhatsNew.java').read_text(encoding='utf-8')
for h in schema['highlights']:
    for field in ('id', 'title', 'summary', 'howTo', 'settingsPath'):
        val = h[field]
        assert f'"{val}"' in veh_news_src, f'CarNews.java out of sync with shared/release-notes.json for {h["id"]}.{field}'
        assert f'"{val}"' in phone_news_src, f'WhatsNew.java out of sync with shared/release-notes.json for {h["id"]}.{field}'
for mf in schema['minorFixes']:
    assert f'"{mf["text"]}"' in veh_news_src, f'CarNews.java missing minor fix: {mf["text"]}'
    assert f'"{mf["text"]}"' in phone_news_src, f'WhatsNew.java missing minor fix: {mf["text"]}'

# Verify CarNews parked-only auto-show & version gating (never advertise unavailable mirror36 features on mirror35)
with tempfile.TemporaryDirectory() as work2:
    cn_test = Path(work2) / 'CheckCarNews.java'
    cn_test.write_text("""
package com.rdx.fullscreen.usbhelper;
import java.util.*;
public class CheckCarNews {
    static void expect(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        // Parked-only auto-show once per update
        expect(CarNews.shouldAutoShow(36, 35, true, false));
        expect(!CarNews.shouldAutoShow(36, 35, true, true));  // moving -> NEVER auto-show!
        expect(!CarNews.shouldAutoShow(36, 36, true, false)); // already seen -> never repeat!
        expect(!CarNews.shouldAutoShow(36, 35, false, false)); // safety not accepted yet
        // Version gating: mirror35 must NOT advertise mirror36/37/38 features; mirror38 leads with Quick Actions & Smart Resume
        List<CarNews.Highlight> m35 = CarNews.highlightsForVehicle(35);
        for (CarNews.Highlight h : m35) expect(h.minVehicle <= 35);
        List<CarNews.Highlight> m38 = CarNews.highlightsForVehicle(38);
        expect(m38.size() == m35.size() + 7);
        expect(m38.get(0).id.equals("quick_actions"));
        expect(m38.get(1).id.equals("smart_resume"));
        expect(m38.get(2).id.equals("feature_tour"));
        expect(m38.get(3).id.equals("true3d_welcome"));
        expect(m38.get(4).id.equals("quick_switcher") && m38.get(4).controlChange);
    }
}
""", encoding='utf-8')
    subprocess.run([jdk / 'javac', '--release', '7', '-nowarn', '-d', work2,
                    root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/CarNews.java', cn_test], check=True)
    subprocess.run([jdk / 'java', '-cp', work2, 'com.rdx.fullscreen.usbhelper.CheckCarNews'], check=True)

print('PASS: what is new (phone + vehicle shared schema parity, parked-only auto-show & version gating)')
