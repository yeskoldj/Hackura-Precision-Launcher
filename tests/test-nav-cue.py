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
  public static void main(String[] a) {
    ok(NavCue.scale(-1) == 1f && NavCue.step(-1) == -1, "unknown distance draws nothing");
    ok(NavCue.scale(120) == 1f && NavCue.scale(60) == 1.25f && NavCue.scale(0) == 1.25f, "scale ends");
    for (int m = 600; m > 0; m--) {
      ok(NavCue.scale(m - 1) >= NavCue.scale(m) && NavCue.scale(m - 1) - NavCue.scale(m) < 0.005f, "arrow jumps at " + m);
    }
    ok(NavCue.estimate(-1, 20f, 500) == -1, "never invents a distance");
    ok(NavCue.estimate(200, 10f, 1000) == 190, "moves with the car");
    ok(NavCue.estimate(200, 10f, 60000) == 180, "stops filling in after two seconds");
    ok(NavCue.estimate(5, 30f, 2000) == 0 && NavCue.estimate(200, Float.NaN, 1000) == 200 && NavCue.estimate(200, 0f, 1000) == 200, "bounds");
    ok(NavCue.step(900) == NavCue.step(120) && NavCue.step(100) != NavCue.step(90) && NavCue.step(60) == NavCue.step(5), "repaint only when needed");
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

# Nav views: three choices, default Precision, and the Mini Map never outlives its picture
service = (src / 'HondaNavProviderService.java').read_text()
assert 'NavCue.lit' not in service, 'Honda draws its own distance bar'
view = service[service.index('static Bitmap renderNavView'):service.index('static Bitmap renderMiniMapBitmap')]
assert 'now - liveNavMapAt < NAV_MAP_MAX_AGE_MS' in view and 'renderClassicTurnArrow' in view and 'renderTurnArrowBitmap' in view
assert 'liveNavView = NAV_VIEW_PRECISION' in service
launcher = (src / 'CarLauncherView.java').read_text()
assert '"cluster_nav_view", setting("cluster_nav_view", 0), "Precision", "Classic", "Mini Map (Beta)"' in launcher
assert launcher.index('HondaNavProviderService.liveNavView = setting(') < launcher.index('HondaNavBridge.configureClusterGauge(')
assert '"cluster_nav_view"' in (src / 'CockpitLogic.java').read_text()
assert 'HondaNavProviderService.liveNavMap = null;' in bridge
assert 'if (!registered || !registeredBitmaps) {' in bridge, 'the chosen view must show with Arrow Only and MID Gauge off'
crop = """package com.rdx.fullscreen.usbhelper;
public class CheckCrop {
  public static void main(String[] a) {
    if (NavMapCrop.LEFT + NavMapCrop.SIZE > NavMapCrop.SHOT_W || NavMapCrop.TOP + NavMapCrop.SIZE > NavMapCrop.SHOT_H) throw new AssertionError("outside");
    int left = NavMapCrop.LEFT * 3, right = (NavMapCrop.LEFT + NavMapCrop.SIZE) * 3;
    if (left < 752 || right > 1280) throw new AssertionError("covers the panel or leaves the map card");
    if (Math.abs((left + right) / 2 - 1014) > 12 || NavMapCrop.TOP * 3 + NavMapCrop.SIZE * 3 < 640) throw new AssertionError("car is not at the bottom centre");
    int[] px = new int[NavMapCrop.SIZE * NavMapCrop.SIZE];
    if (!NavMapCrop.blank(px) || !NavMapCrop.blank(null)) throw new AssertionError("black frame");
    for (int i = 0; i < px.length; i++) px[i] = 0xFF000000 | ((i % 200) * 0x010101);
    if (NavMapCrop.blank(px)) throw new AssertionError("real map");
  }
}
"""
with tempfile.TemporaryDirectory() as t:
    f = Path(t) / 'CheckCrop.java'
    f.write_text(crop)
    subprocess.run([jdk / 'javac', '-d', t, f, src / 'NavMapCrop.java'], check=True)
    subprocess.run([jdk / 'java', '-cp', t, 'com.rdx.fullscreen.usbhelper.CheckCrop'], check=True)
print('PASS nav cue and views')
