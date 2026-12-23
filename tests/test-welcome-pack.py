"""Host test for WelcomePack: a signed pack is read, a changed or foreign one is refused. Needs the phone signing key."""
import subprocess, tempfile
from pathlib import Path
root = Path(__file__).resolve().parent.parent
src = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'; jdk = root / 'rdx-kit/prereqs/jdk17/bin'
test = '''package com.rdx.fullscreen.usbhelper;
import java.nio.file.*;
public class T { public static void main(String[] a) throws Exception {
  byte[] d = Files.readAllBytes(Paths.get(a[0])); WelcomePack p = WelcomePack.verified(d);
  ok(p.id.equals("tlx") && p.revision == 3 && p.style == 2 && p.leaveAt == 4636 && p.centerX == 1400 && d[p.videoAt + 4] == 'f');
  ok(WelcomePack.header(java.util.Arrays.copyOf(d, 4096)).videoAt == p.videoAt);
  for (int at : new int[] { 40, p.videoAt - 3, d.length - 1 }) { byte[] bad = d.clone(); bad[at] ^= 1; ok(refused(bad)); }
  ok(refused(new byte[0]) && refused(null) && refused(java.util.Arrays.copyOf(d, 200)) && refused(new byte[3 * 1024 * 1024]));
  ok(CockpitLogic.mirrorVersion("0.9-T400-mirror21") == 21 && CockpitLogic.mirrorVersion("x") == 0 && CockpitLogic.mirrorVersion(null) == 0);
  System.out.println("welcome pack: PASS"); }
  static boolean refused(byte[] b) { try { WelcomePack.verified(b); return false; } catch (Exception e) { return true; } }
  static void ok(boolean b) { if (!b) throw new AssertionError(); } }'''
with tempfile.TemporaryDirectory() as t:
    t = Path(t); clips = [str(root / f'rdx-kit/app-source/usb-helper/res/raw/welcome_rdx_{s}.mp4') for s in ('precision', 'sport')]
    subprocess.run(['python3', root / 'tools/pack-welcome.py', 'tlx', 'Acura TLX', '3', *clips, '--center', '1400', '--out', t], check=True)
    (t / 'T.java').write_text(test)
    subprocess.run([jdk / 'javac', '-d', t, t / 'T.java', src / 'WelcomePack.java', src / 'CockpitLogic.java'], check=True)
    subprocess.run([jdk / 'java', '-cp', t, 'com.rdx.fullscreen.usbhelper.T', t / 'tlx-2.hkw'], check=True)
