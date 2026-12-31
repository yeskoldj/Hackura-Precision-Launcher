#!/usr/bin/env python3
"""Runs the real vehicle and phone classes on the host for the v5.6.29 stability review:
F-01 bounded waits off the main thread, F-02 only a full handshake replaces the phone in use, F-03 no black layer after a failed mirror start,
F-04 keys and touches never stay stuck, F-05 stream size checks, F-06 diagnostic download checks,
F-07 one export at a time, F-08 unknown-sources setting restored."""
import os
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JDK = ROOT / 'rdx-kit/prereqs/jdk17/bin'
ANDROID = ROOT / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'
APP = ROOT / 'rdx-kit/app-source'
VEH = APP / 'usb-helper/source/com/rdx/fullscreen/usbhelper'
PHONE = ROOT / 'phone-app/src/com/ysk/hackuracast'
PWSH = ROOT / 'rdx-kit/prereqs/pwsh/pwsh'

# android.jar only has stubs that throw; these two are enough to run the mirror connection for real.
SHIMS = {
    'android/util/Log.java': """package android.util;
public final class Log {
    public static int i(String t, String m) { return 0; }
    public static int w(String t, String m) { return 0; }
    public static int e(String t, String m) { return 0; }
    public static int d(String t, String m) { return 0; }
}""",
    'android/os/SystemClock.java': """package android.os;
public final class SystemClock {
    public static long elapsedRealtime() { return System.nanoTime() / 1000000L; }
    public static long uptimeMillis() { return elapsedRealtime(); }
    public static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { } }
}""",
}

VEHICLE = r"""package com.rdx.fullscreen.usbhelper;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.util.*;

public final class StabilityCheck {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    // --- F-04 ---
    static InputBacklog.Msg key(int code, boolean down) {
        InputBacklog.Msg m = new InputBacklog.Msg(); m.type = InputBacklog.KEY; m.code = code; m.down = down; return m;
    }
    static InputBacklog.Msg touch(int action, int x) {
        InputBacklog.Msg m = new InputBacklog.Msg(); m.type = InputBacklog.TOUCHPAD; m.action = action; m.x = x; return m;
    }
    /** Applies what the phone would receive; a press must be new and a release or move must have a press. */
    static void receive(InputBacklog.Msg m, Set<Integer> down) {
        if (m.type == InputBacklog.KEYLONG) return;
        if (m.isPress()) check(down.add(m.control()), "press sent twice");
        else if (m.isRelease()) check(down.remove(m.control()), "release without press");
        else check(down.contains(m.control()), "move without press");
    }
    static void drain(InputBacklog b, Set<Integer> down) throws Exception {
        for (InputBacklog.Msg m; (m = b.poll(0)) != null; ) receive(m, down);
    }
    static void input() throws Exception {
        InputBacklog b = new InputBacklog(4);
        Set<Integer> down = new HashSet<Integer>();
        b.offer(touch(0, 5)); receive(b.poll(0), down);
        for (int i = 0; i < 4; i++) b.offer(touch(2, i));
        check(b.offer(touch(1, 9)), "release refused although moves could go");
        drain(b, down);
        check(down.isEmpty(), "finger left down");

        b.offer(key(20, true)); receive(b.poll(0), down);          // the phone sees 20 pressed, then the link stalls
        for (int i = 30; i < 34; i++) b.offer(key(i, true));
        b.offer(key(20, false));                                   // no room: the backlog is discarded
        drain(b, down);
        check(down.isEmpty(), "key left down after overflow");
        for (int i = 30; i < 34; i++) check(!b.offer(key(i, false)), "orphan release queued");
        b.offer(key(30, true)); b.offer(key(30, false));
        InputBacklog.Msg m = b.poll(0); check(m.isPress() && m.code == 30, "key dead after overflow");
        receive(m, down); drain(b, down);

        Random r = new Random(7);
        for (int round = 0; round < 3000; round++) {
            b = new InputBacklog(3 + r.nextInt(6)); down.clear();
            Set<Integer> user = new HashSet<Integer>();
            for (int step = 0; step < 80; step++) {
                int c = r.nextInt(4);
                if (c == 3) {
                    int a = user.contains(1) ? 1 + r.nextInt(2) : 0;
                    if (a == 0) user.add(1); else if (a == 1) user.remove(1);
                    b.offer(touch(a, step));
                } else if (user.add(100 + c)) b.offer(key(c, true));
                else { user.remove(100 + c); b.offer(key(c, false)); }
                if (r.nextInt(6) == 0) { InputBacklog.Msg out = b.poll(0); if (out != null) receive(out, down); }
            }
            if (user.contains(1)) b.offer(touch(1, 0));
            for (int c = 0; c < 3; c++) if (user.contains(100 + c)) b.offer(key(c, false));
            drain(b, down);
            check(down.isEmpty(), "stuck after round " + round);
        }
    }

    // --- F-01 ---
    static void waits() throws Exception {
        Thread[] stuck = new Thread[4];
        for (int i = 0; i < 4; i++) {
            stuck[i] = new Thread(new Runnable() { public void run() { try { Thread.sleep(60000); } catch (InterruptedException e) { } } });
            stuck[i].setDaemon(true); stuck[i].start();
        }
        long t0 = System.nanoTime();
        check(!AaSessionService.joinAll(300, stuck), "stuck threads reported as stopped");
        long ms = (System.nanoTime() - t0) / 1000000L;
        check(ms >= 250 && ms < 900, "budget is not shared: " + ms + " ms");
        for (Thread t : stuck) t.interrupt();
        check(AaSessionService.joinAll(2000, stuck[0], null, stuck[1], stuck[2], stuck[3]), "ended threads reported as stuck");
    }

    // --- F-03, F-05 ---
    static List<String> mirror(final boolean surfaceFails, int w, int h, int flags, byte[] after) throws Exception {
        final List<String> calls = Collections.synchronizedList(new ArrayList<String>());
        MirrorReceiver.Host host = (MirrorReceiver.Host) java.lang.reflect.Proxy.newProxyInstance(StabilityCheck.class.getClassLoader(),
            new Class<?>[] { MirrorReceiver.Host.class }, new InvocationHandler() {
                public Object invoke(Object p, Method m, Object[] a) {
                    calls.add(m.getName());
                    if (m.getName().equals("onMirrorStart")) {
                        if (!surfaceFails) throw new IllegalStateException("layer failed");
                        ((MirrorReceiver.SurfaceCallback) a[3]).onSurfaceReady(null);
                    }
                    return m.getReturnType() == int.class ? (Object) Integer.valueOf(1)
                        : m.getReturnType() == boolean.class ? (Object) Boolean.FALSE : null;
                }
            });
        MirrorReceiver receiver = new MirrorReceiver(host);
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Socket phone = new Socket(server.getInetAddress(), server.getLocalPort());
        Socket car = server.accept();
        DataOutputStream out = new DataOutputStream(phone.getOutputStream());
        out.writeInt(MirrorReceiver.MAGIC); out.writeShort(MirrorReceiver.VERSION);
        out.writeShort(w); out.writeShort(h); out.writeShort(flags);
        if (after != null) { out.writeByte(MirrorReceiver.TYPE_STREAM_START); out.writeInt(after.length); out.write(after); }
        out.flush(); phone.shutdownOutput();
        Method handle = MirrorReceiver.class.getDeclaredMethod("handleClient", Socket.class);
        handle.setAccessible(true); handle.invoke(receiver, car);
        phone.close(); server.close();
        return calls;
    }
    // --- F-02: the phone in use is only replaced by a complete handshake ---
    static Socket[] connect(final MirrorReceiver receiver, byte[] hello) throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Socket phone = new Socket(server.getInetAddress(), server.getLocalPort());
        final Socket car = server.accept();
        server.close();
        phone.getOutputStream().write(hello); phone.getOutputStream().flush();
        final Method handle = MirrorReceiver.class.getDeclaredMethod("handleClient", Socket.class);
        handle.setAccessible(true);
        Thread t = new Thread(new Runnable() { public void run() { try { handle.invoke(receiver, car); } catch (Exception e) { } } });
        t.setDaemon(true); t.start();
        Thread.sleep(200);
        return new Socket[] { phone, car };
    }
    /** A phone replaced while its video was still starting must not touch the screen of the next one. */
    static void replacedWhileStarting() throws Exception {
        final List<String> calls = Collections.synchronizedList(new ArrayList<String>());
        MirrorReceiver receiver = new MirrorReceiver((MirrorReceiver.Host) java.lang.reflect.Proxy.newProxyInstance(
            StabilityCheck.class.getClassLoader(), new Class<?>[] { MirrorReceiver.Host.class }, new InvocationHandler() {
                public Object invoke(Object p, Method m, Object[] a) { // the surface never arrives
                    calls.add(m.getName());
                    return m.getReturnType() == int.class ? (Object) Integer.valueOf(1) : m.getReturnType() == boolean.class ? (Object) Boolean.FALSE : null;
                }
            }));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(MirrorReceiver.MAGIC); out.writeShort(MirrorReceiver.VERSION);
        out.writeShort(1280); out.writeShort(720); out.writeShort(0);
        byte[] hello = bytes.toByteArray();
        connect(receiver, hello);
        check(calls.contains("onMirrorStart"), "first video not requested");
        Socket[] second = connect(receiver, hello);
        Thread.sleep(400);
        check(calls.lastIndexOf("onMirrorStart") > calls.lastIndexOf("onMirrorStop") && calls.contains("onMirrorStop"),
            "the old phone took down the new one: " + calls);
        check(receiver.isPhoneConnected() && !second[1].isClosed(), "second phone lost");
        second[0].close();
    }
    static void replacing() throws Exception {
        MirrorReceiver receiver = new MirrorReceiver((MirrorReceiver.Host) java.lang.reflect.Proxy.newProxyInstance(
            StabilityCheck.class.getClassLoader(), new Class<?>[] { MirrorReceiver.Host.class }, new InvocationHandler() {
                public Object invoke(Object p, Method m, Object[] a) {
                    return m.getReturnType() == int.class ? (Object) Integer.valueOf(1) : m.getReturnType() == boolean.class ? (Object) Boolean.FALSE : null;
                }
            }));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(MirrorReceiver.MAGIC); out.writeShort(MirrorReceiver.VERSION);
        out.writeShort(1280); out.writeShort(720); out.writeShort(MirrorReceiver.FLAG_STANDBY);
        byte[] hello = bytes.toByteArray();
        Socket[] mine = connect(receiver, hello);
        check(receiver.isPhoneConnected(), "phone not accepted");
        Socket[] garbage = connect(receiver, new byte[12]);
        Socket[] silent = connect(receiver, new byte[0]);
        check(garbage[1].isClosed(), "garbage connection kept");
        check(!mine[1].isClosed() && receiver.isPhoneConnected(), "a stray connection disconnected the phone");
        Socket[] again = connect(receiver, hello);
        check(mine[1].isClosed() && !again[1].isClosed() && receiver.isPhoneConnected(), "a reconnect did not take over");
        Thread.sleep(3300);
        check(silent[1].isClosed(), "silent connection kept open");
        check(receiver.isPhoneConnected(), "phone lost");
        again[0].close();
    }
    static byte[] size(int w, int h) { return new byte[] { (byte) (w >> 8), (byte) w, (byte) (h >> 8), (byte) h, 0, 0 }; }

    public static void main(String[] args) throws Exception {
        input();
        waits();
        replacing();
        replacedWhileStarting();
        for (boolean surfaceFails : new boolean[] { true, false }) {
            List<String> c = mirror(surfaceFails, 1280, 720, 0, null);
            check(c.contains("onMirrorStart") && c.indexOf("onMirrorStop") > c.indexOf("onMirrorStart"), "black layer left: " + c);
            c = mirror(surfaceFails, 1280, 720, MirrorReceiver.FLAG_STANDBY, size(1280, 720));
            check(c.indexOf("onMirrorStop") > c.indexOf("onMirrorStart") && c.contains("onMirrorStart"), "black layer left on restart: " + c);
        }
        for (int[] bad : new int[][] { { 0, 0 }, { 65535, 65535 }, { 159, 720 }, { 1280, 1441 } }) {
            check(!mirror(true, bad[0], bad[1], 0, null).contains("onMirrorStart"), "bad first size accepted");
            check(!mirror(true, 1280, 720, MirrorReceiver.FLAG_STANDBY, size(bad[0], bad[1])).contains("onMirrorStart"), "bad restart size accepted");
        }
        System.out.println("vehicle OK");
    }
}
"""

PHONE_CHECK = r"""package com.ysk.hackuracast;
import java.io.*;
import java.lang.reflect.Field;
import java.security.MessageDigest;

public final class DownloadCheck {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    static void set(String name, Object value) throws Exception {
        Field f = VehicleDiagClient.class.getDeclaredField(name); f.setAccessible(true); f.set(null, value);
    }
    static Object get(String name) throws Exception {
        Field f = VehicleDiagClient.class.getDeclaredField(name); f.setAccessible(true); return f.get(null);
    }
    public static void main(String[] args) throws Exception {
        String sha = new String(new char[64]).replace('\0', 'a');
        check(VehicleDiagClient.validOffer(1, sha), "good offer refused");
        check(VehicleDiagClient.validOffer(16L << 20, sha), "largest export refused");
        for (long n : new long[] { 0, -1, (16L << 20) + 1 }) check(!VehicleDiagClient.validOffer(n, sha), "bad size " + n);
        for (String s : new String[] { "", null, "abc", sha + "a", sha.replace('a', 'g') }) check(!VehicleDiagClient.validOffer(5, s), "bad checksum");

        File part = File.createTempFile("hackura", ".part");
        set("partFile", part); set("outStream", new BufferedOutputStream(new FileOutputStream(part)));
        set("digest", MessageDigest.getInstance("SHA-256")); set("expectedBytes", 10L); set("receivedBytes", 0L);
        VehicleDiagClient.onChunk(new byte[8]);
        check((Long) get("receivedBytes") == 8L, "chunk not counted");
        VehicleDiagClient.onChunk(new byte[3]);
        check(get("outStream") == null && !part.exists(), "oversized download kept");
        System.out.println("phone OK");
    }
}
"""

RESTORE = r"""
$ErrorActionPreference = 'Stop'
$ast = [System.Management.Automation.Language.Parser]::ParseFile('@PS1@', [ref]$null, [ref]$null)
$fn = $ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq 'Restore-UnknownSources' }, $true)
Invoke-Expression $fn[0].Extent.Text
function Say { }
function Sh([string]$c) { $script:cmd = $c }
foreach ($case in @(@('1', ''), @('0', 'settings put secure install_non_market_apps 0'),
        @('null', 'settings delete secure install_non_market_apps'), @($null, 'settings put secure install_non_market_apps 0'))) {
    $script:before = $case[0]; $script:cmd = ''
    function Get-Settings { [pscustomobject]@{ unknownSourcesBefore = $script:before } }
    Restore-UnknownSources
    if ($script:cmd -ne $case[1]) { throw "before=$($case[0]) ran '$($script:cmd)'" }
}
'installer OK'
"""


def run(cmd):
    r = subprocess.run([str(c) for c in cmd], capture_output=True, text=True)
    assert r.returncode == 0, (r.stdout + r.stderr)[-3000:]
    return r.stdout.strip()


with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    for name, text in SHIMS.items():
        f = tmp / 'shim' / name
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(text)
    run([JDK / 'javac', '-nowarn', '-d', tmp / 'shims', *sorted((tmp / 'shim').rglob('*.java'))])
    helper = sorted((APP / 'usb-helper/source').rglob('*.java'))
    names = {p.name for p in helper}
    shared = [p for p in sorted((APP / 'src').rglob('*.java')) if p.name not in names]
    (tmp / 'StabilityCheck.java').write_text(VEHICLE)
    run([JDK / 'javac', '--release', '8', '-encoding', 'UTF-8', '-nowarn', '-Xlint:-options', '-cp', ANDROID,
         '-d', tmp / 'car', tmp / 'StabilityCheck.java', *helper, *shared])
    print(run([JDK / 'java', '-cp', os.pathsep.join(map(str, [tmp / 'shims', tmp / 'car', ANDROID])),
               'com.rdx.fullscreen.usbhelper.StabilityCheck']))
    (tmp / 'DownloadCheck.java').write_text(PHONE_CHECK)
    run([JDK / 'javac', '--release', '8', '-encoding', 'UTF-8', '-nowarn', '-Xlint:-options', '-cp', ANDROID,
         '-sourcepath', ROOT / 'phone-app/src', '-d', tmp / 'phone', tmp / 'DownloadCheck.java'])
    print(run([JDK / 'java', '-cp', os.pathsep.join(map(str, [tmp / 'phone', ANDROID])), 'com.ysk.hackuracast.DownloadCheck']))
    script = tmp / 'restore.ps1'
    script.write_text(RESTORE.replace('@PS1@', str(ROOT / 'rdx-kit/installer/Hackura-Installer.ps1')))
    print(run([PWSH, '-NoLogo', '-NoProfile', '-File', script]))

session = (VEH / 'AaSessionService.java').read_text()
signal = session[session.index('    private void shutdown() {'):session.index('    static boolean joinAll(')]
assert '.join(' not in signal and 'joinAll' not in signal and 'decoder.stop' not in signal, 'shutdown() waits on the main thread'
release = session[session.index('    private boolean releaseSession() {'):session.index('    private void reportClosed(')]
assert release.index('decoder.stop()') < release.index('aa.overlay.STOP') < release.index('joinAll('), \
    'the decoder must stop before its screen goes, and the screen must not wait for the threads'
timeout = signal[signal.index('SESSION_CLOSE_TIMEOUT'):signal.index('CLOSE_LIMIT_MS);')]
assert 'startDeferred' not in timeout, 'a new session must never start while the old one is being released'
overlay = (VEH / 'AaOverlayService.java').read_text()
export = overlay[overlay.index('"download".equals(op)'):overlay.index('"rdx-diag-wifi"')]
assert 'synchronized (diagExportLock)' in export and 'createTempFile' in export, 'exports must not share a file'
print('ALL OK')
