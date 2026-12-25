"""Host test for the list of changes and the notice for an older vehicle version."""
import re, subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
src = root / 'phone-app/src/com/ysk/hackuracast'
updater = (src / 'AppUpdater.java').read_text()
newer = re.search(r'    static boolean newer\(.*?\n    }\n', updater, re.S).group(0)
version = re.search(r'android:versionName="([\d.]+)"', (root / 'phone-app/AndroidManifest.xml').read_text()).group(1)
test = """
package com.ysk.hackuracast;
public class CheckNews {
    static void has(String text, String part) { if (!text.contains(part)) throw new AssertionError("missing: " + part + " in " + text); }
    static void not(String text, String part) { if (text.contains(part)) throw new AssertionError("unexpected: " + part); }
    static void expect(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] a) {
        String now = a[0];
        String update = WhatsNew.since("5.2", now, 25);
        has(update, "Version " + now); not(update, "Version 5.2"); not(update, "needs vehicle");
        has(WhatsNew.since("5.2", now, 22), "(needs vehicle mirror25)");
        expect(WhatsNew.since(now, now, 25).isEmpty());
        String first = WhatsNew.everything(now, 0);
        for (String v : new String[] {now, "5.2", "4.7", "4.6", "4.5", "4.0"}) has(first, "Version " + v);
        has(first, "Audio sync"); has(first, "phone app only"); has(first, "phone app and vehicle mirror25"); has(first, "phone app and vehicle mirror22");
        has(first, "Split screen");
        has(WhatsNew.features(22), "(needs vehicle mirror25)");
        has(WhatsNew.features(16), "(needs vehicle mirror22)");
        int latest = WhatsNew.LATEST_VEHICLE;
        expect(latest == 25);
        expect(!WhatsNew.vehicleBehind(0, latest) && !WhatsNew.vehicleBehind(latest, latest) && !WhatsNew.vehicleBehind(26, latest) && WhatsNew.vehicleBehind(22, latest) && WhatsNew.vehicleBehind(21, latest));
        String behind22 = WhatsNew.vehicleNotice(22, latest);
        has(behind22, "mirror22"); has(behind22, "mirror25"); has(behind22, "Split screen"); not(behind22, "Side-panel button");
        String old = WhatsNew.vehicleNotice(21, latest);
        has(old, "mirror21"); has(old, "Side-panel button"); has(old, "Split screen"); not(old, "Steering-wheel"); expect(old.indexOf("Side-panel button") == old.lastIndexOf("Side-panel button"));
        has(WhatsNew.vehicleNotice(16, latest), "Steering-wheel");
    }
}
"""
with tempfile.TemporaryDirectory() as work:
    f, stub = Path(work) / 'CheckNews.java', Path(work) / 'AppUpdater.java'
    f.write_text(test)
    stub.write_text('package com.ysk.hackuracast;\nfinal class AppUpdater {\n' + newer + '}\n')
    subprocess.run([jdk / 'javac', '--release', '8', '-encoding', 'UTF-8', '-nowarn', '-Xlint:-options', '-d', work, src / 'WhatsNew.java', stub, f], check=True)
    subprocess.run([jdk / 'java', '-cp', work, 'com.ysk.hackuracast.CheckNews', version], check=True)
print('PASS: what is new')
