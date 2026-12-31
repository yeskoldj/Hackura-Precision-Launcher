"""Host test for the audio gap counter and the audio thread priority."""
import pathlib, subprocess, tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / 'rdx-kit/app-source/src/com/google/android/projection/protocol'
JDK = pathlib.Path((ROOT / 'rdx-kit/prereqs/jdk17').resolve()) / 'bin'
HARNESS = '''
import com.google.android.projection.protocol.PcmFrames;
public class Gaps {
    static void ok(boolean v, String m) { if (!v) throw new AssertionError(m); }
    public static void main(String[] a) {
        ok(PcmFrames.lostMs(512, 512) == 0, "steady music");
        ok(PcmFrames.lostMs(530, 490) == 0, "normal jitter");
        ok(PcmFrames.lostMs(900, 512) == 388, "a real gap");
        ok(PcmFrames.lostMs(60000, 0) == 0, "a pause is not a gap");
        ok(PcmFrames.lostMs(500, -40) == 0, "the head went back after a flush");
        System.out.println("OK audio gaps");
    }
}'''
with tempfile.TemporaryDirectory() as t:
    t = pathlib.Path(t)
    (t / 'Gaps.java').write_text(HARNESS)
    javac = JDK / 'javac' if (JDK / 'javac').exists() else 'javac'
    java = JDK / 'java' if (JDK / 'java').exists() else 'java'
    subprocess.run([str(javac), '-d', str(t), str(SRC / 'PcmFrames.java'), str(t / 'Gaps.java')], check=True)
    subprocess.run([str(java), '-cp', str(t), 'Gaps'], check=True)

sink = (SRC / 'AudioSink.java').read_text()
assert 'THREAD_PRIORITY_AUDIO' in sink, 'audio playback needs audio priority'
assert '"AUDIO_UNDERRUN id="' in sink, 'gaps must reach the diagnostic counter'
assert 'gapGen=-1;' in sink, 'our own resync must not be reported as a gap'
session = (ROOT / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/AaSessionService.java').read_text()
assert 'THREAD_PRIORITY_DISPLAY' in session
print('OK')
