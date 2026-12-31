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
assert 'worker.postDelayed(guidanceEnd, GUIDANCE_GAP_MS);' in bridge and bridge.count('worker.removeCallbacks(guidanceEnd);') == 2, 'a short gap in guidance must not swap the map for the gauge'
assert bridge.count('aaNavActive = false;') == 1, 'guidance ends in one place'
assert 'liveKmh, navDistance)' in (src / 'HondaNavProviderService.java').read_text()

# Nav views: arrow or Mini Map, default arrow, and the Mini Map never outlives its picture
service = (src / 'HondaNavProviderService.java').read_text()
assert 'NavCue.lit' not in service, 'Honda draws its own distance bar'
view = service[service.index('static Bitmap renderNavView'):service.index('static Bitmap renderMiniMapBitmap')]
assert 'now - liveNavMapAt < NAV_MAP_MAX_AGE_MS' in view and 'renderTurnArrowBitmap' in view
assert 'liveNavView = NAV_VIEW_ARROW' in service
launcher = (src / 'CarLauncherView.java').read_text()
assert '"Turn Arrow", "cluster_nav_view:0"' in launcher and '"Mini Map", "cluster_nav_view:1"' in launcher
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
    int w = NavMapCrop.GAP_W; int[] gap = new int[w * NavMapCrop.SHOT_H];
    for (int start : new int[]{2, 5}) for (int color : new int[]{0xFF000000, 0xFFE8EAED}) {
      for (int i = 0; i < gap.length; i++) gap[i] = i % w >= start && i % w < start + 3 ? color : 0xFF000000 | (90 + (i / w) % 120) * 0x010101;
      if (NavMapCrop.left(gap, color) != NavMapCrop.LEFT) throw new AssertionError("split screen " + start);
    }
    java.util.Arrays.fill(gap, 0xFF1D2C3A);
    if (NavMapCrop.left(gap, 0xFF000000) != NavMapCrop.LEFT_FULL) throw new AssertionError("full screen at night");
    for (int i = 0; i < gap.length; i++) gap[i] = (i / w) % 9 == 0 ? 0xFF9AA0A6 : 0xFFF2EFE9;
    if (NavMapCrop.left(gap, 0xFFF2EFE9) != NavMapCrop.LEFT_FULL) throw new AssertionError("full screen by day");
    if (NavMapCrop.changed(px, px.clone()) || !NavMapCrop.changed(null, px)) throw new AssertionError("same picture");
    int[] moved = px.clone(); for (int i = 0; i < 2000; i++) moved[i] ^= 0x00808080;
    if (!NavMapCrop.changed(px, moved)) throw new AssertionError("moved map");
    NavMapCrop.Pace pace = new NavMapCrop.Pace();
    for (int i = 0; i < 40; i++) pace.took(15);
    if (pace.waitMs() != NavMapCrop.Pace.MIN_MS) throw new AssertionError("fast unit " + pace.waitMs());
    pace.took(200); if (pace.waitMs() < 900) throw new AssertionError("must back off");
    for (int i = 0; i < 40; i++) pace.took(15);
    if (pace.waitMs() != NavMapCrop.Pace.MIN_MS) throw new AssertionError("one slow reading must not last");
    for (int i = 0; i < 40; i++) pace.took(70);
    if (pace.waitMs() < 1300) throw new AssertionError("slow unit must rest");
    int[] std = NavMapCrop.area(NavMapCrop.LEFT, 0, 0);
    if (std[0] != NavMapCrop.LEFT || std[1] != NavMapCrop.TOP || std[2] != NavMapCrop.SIZE) throw new AssertionError("Standard must not change");
    // Marker measured at x 929-936 of 1920 in Waze and Uber Driver with the side panel open.
    for (int z = 0; z < 2; z++) {
      int[] s = NavMapCrop.area(NavMapCrop.LEFT, 1, z);
      if (Math.abs((s[0] + s[2] / 2) * 3 - 932) > 12) throw new AssertionError("Left must center the car, zoom " + z);
      if (s[1] + s[2] > NavMapCrop.TOP + NavMapCrop.SIZE) throw new AssertionError("zoom leaves the map");
    }
    int[] odd = NavMapCrop.area(10, 9, -3);
    if (odd[0] < 0 || odd[2] != NavMapCrop.SIZE) throw new AssertionError("bad settings must stay inside");
    if (NavMapCrop.LEFT_FULL + NavMapCrop.SIZE > 635) throw new AssertionError("full screen crop leaves the map");
  }
}
"""
with tempfile.TemporaryDirectory() as t:
    f = Path(t) / 'CheckCrop.java'
    f.write_text(crop)
    subprocess.run([jdk / 'javac', '-d', t, f, src / 'NavMapCrop.java'], check=True)
    subprocess.run([jdk / 'java', '-cp', t, 'com.rdx.fullscreen.usbhelper.CheckCrop'], check=True)
print('PASS nav cue and views')
