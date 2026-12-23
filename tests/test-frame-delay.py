"""Host test for the picture delay used to match the car's sound."""
import subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
test = """
package com.ysk.hackuracast;
public class CheckDelay {
    static void expect(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] a) {
        FrameDelay d = new FrameDelay();
        expect(d.poll(0) == null && d.waitUs(0) == 25000);
        d.add(1000, 240, 1, new byte[]{1});
        expect(d.poll(1239) == null && d.waitUs(1235) == 5000);
        d.add(1010, 0, 2, new byte[]{2}); // turned off: the newer frame still waits its turn
        expect(d.poll(1100) == null);
        expect(d.poll(1240).type == 1 && d.poll(1240).type == 2 && d.poll(9999) == null);
        d.add(0, 0, 3, null);
        expect(d.waitUs(0) == 0 && d.poll(0).type == 3);
        d.add(0, 99999, 4, null);
        expect(d.poll(FrameDelay.MAX_MS) != null);
    }
}
"""
with tempfile.TemporaryDirectory() as work:
    f = Path(work) / 'CheckDelay.java'
    f.write_text(test)
    subprocess.run([jdk / 'javac', '--release', '8', '-nowarn', '-Xlint:-options', '-d', work,
                    root / 'phone-app/src/com/ysk/hackuracast/FrameDelay.java', f], check=True)
    subprocess.run([jdk / 'java', '-cp', work, 'com.ysk.hackuracast.CheckDelay'], check=True)
print('PASS: picture delay')
