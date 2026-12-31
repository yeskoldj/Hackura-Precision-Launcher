"""Host test: the phone updater accepts the project's downloads at its current and its next GitHub address, and nothing else."""
import re, subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
src = (root / 'phone-app/src/com/ysk/hackuracast/AppUpdater.java').read_text(encoding='utf-8')
consts = re.search(r'    private static final String API = .*?\n    };\n', src, re.S).group(0)
official = re.search(r'    static boolean official\(.*?\n    }\n', src, re.S).group(0)
cached = re.search(r'    private static String readReleasesJsonCached\(.*?\n    }\n', src, re.S).group(0).replace('SharedPreferences', 'Object')
assert 'startsWith(FILES)' not in src and src.count('official(') >= 5, 'every download must pass official()'

java = """
import java.io.IOException;
public class CheckBridge {
""" + consts + official + cached + """
    static String old, next; static int asked;
    static String readReleasesJson(Object sp, String api) { asked++; return api.equals(API) ? old : api.equals(NEXT_API) ? next : null; }
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    public static void main(String[] a) throws Exception {
        check(official("https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/download/v5.6.30-mirror55/HackuraLauncher-v5.6.30.apk"), "current address");
        check(official("https://github.com/HackuraProject/hackura/releases/download/v5.7-mirror56/HackuraVehicle-mirror56.apk"), "next address");
        check(official("https://github.com/HackuraProject/Hackura/releases/download/v5.7-mirror56/x.apk"), "GitHub ignores case");
        for (String bad : new String[] {null, "", "http://github.com/HackuraProject/hackura/releases/download/x.apk",
                "https://github.com/HackuraProject/hackura-fake/releases/download/x.apk",
                "https://github.com/HackuraProjectX/hackura/releases/download/x.apk",
                "https://github.com.example.org/HackuraProject/hackura/releases/download/x.apk",
                "https://github.com/bad/yeskoldj/Hackura-Precision-Launcher/releases/download/x.apk"}) check(!official(bad), "accepted " + bad);
        old = "A"; next = "B";
        check("A".equals(readReleasesJsonCached(null)) && asked == 1, "the current address comes first");
        old = null;
        check("B".equals(readReleasesJsonCached(null)), "the next address covers a lost redirect");
        next = null;
        try { readReleasesJsonCached(null); check(false, "no release must be an error"); } catch (IOException expected) { }
        System.out.println("PASS: updater accepts both project addresses only");
    }
}
"""
with tempfile.TemporaryDirectory() as work:
    f = Path(work) / 'CheckBridge.java'
    f.write_text(java, encoding='utf-8')
    subprocess.run([jdk / 'javac', '-d', work, f], check=True)
    subprocess.run([jdk / 'java', '-cp', work, 'CheckBridge'], check=True)
