"""Host test for the turn distance cue: continuous motion, unknown distances and wiring."""
import subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
src = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
code = r"""
package com.rdx.fullscreen.usbhelper;
public class CheckNavCue {
  static void ok(boolean b, String m) { if (!b) throw new AssertionError(m); }
  static float sum(int m) { float t = 0; for (int i = 0; i < NavCue.BARS; i++) t += NavCue.lit(m, i); return t; }
  public static void main(String[] a) {
    ok(sum(-1) == 0f && NavCue.scale(-1) == 1f && NavCue.step(-1) == -1, "unknown distance draws nothing");
    ok(sum(500) == 5f && sum(9000) == 5f && sum(0) == 0f, "range");
    ok(NavCue.scale(120) == 1f && NavCue.scale(60) == 1.25f && NavCue.scale(0) == 1.25f, "scale ends");
    for (int m = 600; m > 0; m--) {
      ok(sum(m) >= sum(m - 1) && sum(m) - sum(m - 1) < 0.011f, "bars jump at " + m);
      ok(NavCue.scale(m - 1) >= NavCue.scale(m) && NavCue.scale(m - 1) - NavCue.scale(m) < 0.005f, "arrow jumps at " + m);
    }
    ok(NavCue.estimate(-1, 20f, 500) == -1, "never invents a distance");
    ok(NavCue.estimate(200, 10f, 1000) == 190, "moves with the car");
    ok(NavCue.estimate(200, 10f, 60000) == 180, "stops filling in after two seconds");
    ok(NavCue.estimate(5, 30f, 2000) == 0 && NavCue.estimate(200, Float.NaN, 1000) == 200 && NavCue.estimate(200, 0f, 1000) == 200, "bounds");
    ok(NavCue.step(900) == NavCue.step(500) && NavCue.step(300) != NavCue.step(290), "repaint only when needed");
  }
}
"""
with tempfile.TemporaryDirectory() as t:
    f = Path(t) / 'CheckNavCue.java'
    f.write_text(code)
    subprocess.run([jdk / 'javac', '-d', t, f, src / 'NavCue.java'], check=True)
    subprocess.run([jdk / 'java', '-cp', t, 'com.rdx.fullscreen.usbhelper.CheckNavCue'], check=True)
bridge = (src / 'HondaNavBridge.java').read_text()
assert bridge.count('HondaNavProviderService.navDistance = -1;') == 1
assert 'HondaNavProviderService.navDistance = cue;' in bridge
assert 'liveKmh, navDistance)' in (src / 'HondaNavProviderService.java').read_text()
print('PASS nav cue')
