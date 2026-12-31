"""Host test: community diagnostics without codes (vehicle side), its cloud service, and the empty cluster distance."""
import os, re, shutil, subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
android = root / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'
car = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'
device = (root / 'tests/community/DeviceCheck.java').read_text(encoding='utf-8')
# The part that needs real bitmaps runs only on a phone (tests/community/device-check.sh).
host = re.sub(r'        for \(int mode:new int.*?(?=        AaOverlayService car=)', '', device, flags=re.S)
assert host != device
shims = {
    'org/json/JSONObject.java': '''package org.json; import java.util.*; import java.util.regex.*;
public class JSONObject { private final Map<String,Object> m=new LinkedHashMap<String,Object>();
 public JSONObject(){}
 public JSONObject(String s){ Matcher x=Pattern.compile("\\"(\\\\w+)\\":(?:\\"((?:[^\\"\\\\\\\\]|\\\\\\\\.)*)\\"|(-?\\\\d+)|(true|false))").matcher(s);
  while(x.find()) m.put(x.group(1), x.group(2)!=null ? (Object)x.group(2).replace("\\\\\\"","\\"") : x.group(3)!=null ? (Object)Integer.valueOf(x.group(3)) : (Object)Boolean.valueOf(x.group(4))); }
 public JSONObject put(String k,Object v){m.put(k,v);return this;} public JSONObject put(String k,int v){m.put(k,v);return this;} public JSONObject put(String k,boolean v){m.put(k,v);return this;}
 public String getString(String k){return (String)m.get(k);} public int getInt(String k){return (Integer)m.get(k);} public int length(){return m.size();}
 public String optString(String k){return m.containsKey(k)?String.valueOf(m.get(k)):"";} public boolean optBoolean(String k,boolean d){return m.containsKey(k)?(Boolean)m.get(k):d;}
 public String toString(){StringBuilder b=new StringBuilder("{");for(Map.Entry<String,Object> e:m.entrySet()){if(b.length()>1)b.append(',');b.append('"').append(e.getKey()).append("\\":");
  if(e.getValue() instanceof String)b.append('"').append(((String)e.getValue()).replace("\\"","\\\\\\"")).append('"');else b.append(e.getValue());}return b.append('}').toString();} }''',
    'android/os/SystemClock.java': 'package android.os; public class SystemClock { public static long elapsedRealtime(){return System.nanoTime()/1000000L;} }',
    'android/content/Context.java': 'package android.content; public class Context { public static final int MODE_PRIVATE=0; public SharedPreferences getSharedPreferences(String n,int m){return null;} }',
    'android/content/ContextWrapper.java': 'package android.content; public class ContextWrapper extends Context { public ContextWrapper(Context c){} }',
}
with tempfile.TemporaryDirectory() as work:
    work = Path(work)
    files = []
    for name, text in {**shims, 'com/rdx/fullscreen/usbhelper/DeviceCheck.java': host}.items():
        f = work / 'src' / name
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(text, encoding='utf-8')
        files.append(f)
    out = work / 'out'
    out.mkdir()
    subprocess.run([jdk / 'javac', '-nowarn', '-cp', android, '-d', out, *files,
                    car / 'CommunityVehicle.java', car / 'CommunityStats.java'], check=True)
    subprocess.run([jdk / 'java', '-cp', os.pathsep.join(map(str, [out, android])), 'com.rdx.fullscreen.usbhelper.DeviceCheck'], check=True)

if shutil.which('node'):
    subprocess.run(['node', '--no-warnings', root / 'community/test.mjs'], check=True)

nav = (car / 'HondaNavBridge.java').read_text(encoding='utf-8')
gauge = nav[nav.index('private void pushGaugeFrame('):nav.index('CLUSTER_GAUGE_PUSH_ERR')]
assert '!showTrip ? "INVALID"' in gauge and 'currentRouteInfo = null' not in gauge, 'a gauge without trip must send an empty distance'
print('PASS: community diagnostics without codes and empty cluster distance')
