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
        d.add(1000, 240, 1, false, false, new byte[]{1});
        expect(d.poll(1239) == null && d.waitUs(1235) == 5000);
        d.add(1010, 0, 2, false, false, new byte[]{2}); // turned off: the newer frame still waits its turn
        expect(d.poll(1100) == null);
        expect(d.poll(1240).type == 1 && d.poll(1240).type == 2 && d.poll(9999) == null);
        d.add(0, 0, 3, false, false, null);
        expect(d.waitUs(0) == 0 && d.poll(0).type == 3);
        d.add(0, 99999, 4, false, false, null);
        expect(d.poll(FrameDelay.MAX_MS) != null);
        // On time: nothing is dropped
        FrameDelay v = new FrameDelay();
        v.add(0, 0, 2, true, true, null); v.add(33, 0, 2, true, false, null);
        expect(!v.catchUp(FrameDelay.LATE_MS - 1) && v.poll(100).key && !v.poll(100).key);
        // Late with a complete picture waiting: jumps to it and keeps the decoder setup packet
        v.add(0, 0, 1, false, false, null); v.add(0, 0, 2, true, true, null); v.add(33, 0, 2, true, false, null);
        v.add(66, 0, 2, true, true, new byte[]{9}); v.add(99, 0, 2, true, false, null);
        expect(!v.catchUp(2000) && v.poll(2000).type == 1);
        expect(v.poll(2000).data[0] == 9 && !v.poll(2000).key && v.poll(2000) == null);
        // Late with none: asks once, then waits for a complete picture
        v.add(0, 0, 2, true, false, null);
        expect(v.catchUp(2000) && !v.catchUp(2000) && v.poll(2000) == null);
        v.add(2000, 0, 2, true, false, null); expect(v.poll(2000) == null);
        v.add(2033, 0, 2, true, true, null); v.add(2066, 0, 2, true, false, null);
        expect(v.poll(2066).key && v.poll(2066) != null);
        // Each real skip counts once, however often it is asked; waiting on time counts nothing
        expect(v.jumps == 2 && d.jumps == 0);
        v.add(3000, 0, 2, true, true, null); v.catchUp(5000); v.catchUp(5001); expect(v.jumps == 2);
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
