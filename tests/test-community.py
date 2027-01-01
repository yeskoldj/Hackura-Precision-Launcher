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
 public String optString(String k,String d){return m.containsKey(k)?String.valueOf(m.get(k)):d;} public static String quote(String s){return "\\""+s+"\\"";} public int optInt(String k,int d){return m.containsKey(k)?(Integer)m.get(k):d;} public Object get(String k){return m.get(k);}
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
                    car / 'CommunityVehicle.java', car / 'CommunityStats.java', car / 'DiagShare.java', car / 'DiagRecorderLogic.java'], check=True)
    subprocess.run([jdk / 'java', '-cp', os.pathsep.join(map(str, [out, android])), 'com.rdx.fullscreen.usbhelper.DeviceCheck'], check=True)

# The phone side: only known numbers leave it, detail only after accepting, and two windows join correctly.
client = '''package com.ysk.hackuracast; import java.lang.reflect.*; import org.json.JSONObject;
class CastService { static boolean isRunning; static int activeMode; static final int MODE_NONE=0; static int carNetwork(android.content.Context c){return 0;} }
class AppCatalog { String welcomeCar=""; static AppCatalog load(android.content.Context c){return new AppCatalog();} }
public class ClientCheck {
 static Method m(String n,Class<?>... t) throws Exception { Method x=CommunityClient.class.getDeclaredMethod(n,t); x.setAccessible(true); return x; }
 static String clean(String s,boolean d) throws Exception { return (String)m("numericOnly",JSONObject.class,boolean.class).invoke(null,new JSONObject(s),d); }
 static boolean refused(String s,boolean d) throws Exception { try { clean(s,d); return false; } catch(InvocationTargetException e) { return true; } }
 static void expect(boolean ok) { if(!ok) throw new AssertionError(); }
 public static void main(String[] a) throws Exception {
  String base=",\\"mirror\\":63,\\"cpu\\":98,\\"available\\":2600,\\"total\\":4018,\\"heap\\":37,\\"drops\\":0,\\"retrans\\":1,\\"crash\\":0,\\"freeze\\":0,\\"stall\\":0,\\"audio\\":2,\\"pressure\\":3,\\"loops\\":0,\\"starts\\":0,\\"ends\\":0,\\"usb\\":0,\\"timeout\\":0";
  String v1="{\\"v\\":1"+base+"}";
  String x="{\\"v\\":2"+base+",\\"samples\\":6,\\"cpuavg\\":80,\\"own\\":30,\\"aa\\":6,\\"wifi\\":0,\\"video\\":3,\\"split\\":2,\\"map\\":6,\\"fps\\":30}";
  String y=x.replace("\\"samples\\":6","\\"samples\\":18").replace("\\"cpuavg\\":80","\\"cpuavg\\":40");
  expect(new JSONObject(clean(v1,false)).length()==18 && new JSONObject(clean(v1,true)).length()==18);
  expect(refused(x,false) && refused(v1.replace("}",",\\"song\\":5}"),true) && refused(x.replace("}",",\\"song\\":5}"),true));
  CommunityClient.videoLate(4);
  String one=clean(x,true), two=clean(y,true);
  String all=(String)m("merge",String.class,String.class).invoke(null,one,two);
  JSONObject r=new JSONObject(all);
  expect(r.length()==28 && r.getInt("samples")==24 && r.getInt("cpuavg")==50 && r.getInt("video")==6 && r.getInt("late")==4 && r.getInt("audio")==4 && r.getInt("fps")==30);
  expect(m("merge",String.class,String.class).invoke(null,clean(v1,true),one).equals(one));
  String full=(String)m("withSetup",String.class,int[].class).invoke(null,all,new int[]{1,0,2,1});
  JSONObject f=new JSONObject(full);
  expect(f.length()==32 && f.getInt("model")==1 && f.getInt("link")==2 && f.getInt("net")==2 && f.getInt("bt")==1);
  expect(((String)m("withSetup",String.class,int[].class).invoke(null,all,new int[]{2,1,2,0})).contains("\\"link\\":1"));
  expect(m("withSetup",String.class,int[].class).invoke(null,clean(v1,true),new int[]{1,1,1,1}).equals(clean(v1,true)));
  for (String ok:new String[]{"Alex","José M.","Dj 21"}) expect(CommunityClient.cleanName(" "+ok+" ").equals(ok));
  for (String no:new String[]{null,"","a@b.co","site.com","8095551234","<b>","nineteen characters"}) expect(CommunityClient.cleanName(no).isEmpty());
  System.out.println(full);
 }
}'''
with tempfile.TemporaryDirectory() as work:
    work = Path(work)
    files = []
    for name, text in {'org/json/JSONObject.java': shims['org/json/JSONObject.java'], 'com/ysk/hackuracast/ClientCheck.java': client}.items():
        f = work / 'src' / name
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(text, encoding='utf-8')
        files.append(f)
    (work / 'out').mkdir()
    subprocess.run([jdk / 'javac', '-nowarn', '-cp', android, '-d', work / 'out', *files, root / 'phone-app/src/com/ysk/hackuracast/CommunityClient.java'], check=True)
    sent = subprocess.run([jdk / 'java', '-cp', os.pathsep.join(map(str, [work / 'out', android])), 'com.ysk.hackuracast.ClientCheck'], check=True, capture_output=True, text=True).stdout.strip()

if shutil.which('node'):
    subprocess.run(['node', '--no-warnings', root / 'community/test.mjs'], check=True)
    # What the phone really builds is what the service really accepts.
    subprocess.run(['node', '--input-type=module', '-e', "const {normalize}=await import(process.argv[1]); if(!normalize(JSON.parse(process.argv[2]))) process.exit(1)",
                    (root / 'community/worker.mjs').as_uri(), sent], check=True)
print('PASS: phone sends only agreed numbers and the service accepts them')

nav = (car / 'HondaNavBridge.java').read_text(encoding='utf-8')
gauge = nav[nav.index('private void pushGaugeFrame('):nav.index('CLUSTER_GAUGE_PUSH_ERR')]
# Run the production route builder against a minimal public shape of the car parcelables.
provider = (car / 'HondaNavProviderService.java').read_text()
radius = provider[provider.index('    private static float sprintRadius'):provider.index('    private static void sprintText')]
conversion = gauge[gauge.index('double tripDisp'):gauge.index('boolean sportMode')]
route = gauge[gauge.index('Class<?> rc = cls("navigationinfo.RouteInfoVolatile")'):gauge.index('currentRouteInfo = ri;')]
layout = provider[provider.index('float stroke',provider.index('private static Bitmap renderSprintBitmap')):provider.index('RectF arcRect',provider.index('private static Bitmap renderSprintBitmap'))]
check = """
class GaugeCheck {
    enum Unit { MILES, KILOMETERS }
    public static class Distance {
        Unit units; double value;
        public void setUnits(Unit u){ units=u; }
        public void setValue(double d){ value=d; }
    }
    public static class Route {
        Distance distance;
        public void setManeuverId(long id){}
        public void setManeuverProgress(int p){}
        public void setDistanceToManeuver(Distance d){ distance=d; }
    }
    static Class<?> cls(String name){return name.endsWith(".Distance") ? Distance.class : Route.class;}
    static Unit enumValue(String type,String name){return Unit.valueOf(name);}
    static Route build(boolean showTrip, boolean kmh, double tripMeters) throws Exception {
        int tripTenths; long maneuverId=1;
""" + conversion + route + """
        return (Route)ri;
    }
""" + radius + """
    public static void main(String[] args) throws Exception {
        for (boolean metric:new boolean[]{false,true}) {
            Distance d=build(true,metric,1609.344).distance;
            if(d.units!=(metric?Unit.KILOMETERS:Unit.MILES) || d.value!=(metric?1.6:1.0))
                throw new AssertionError("wrong distance");
            if(build(false,metric,1609.344).distance!=null || build(false,metric,0).distance!=null)
                throw new AssertionError("trip off must omit distance");
            if(build(true,metric,0).distance.value!=0)throw new AssertionError("trip start");
        }
        for(int w:new int[]{32,96,120,121,160,240,512}) for(int h:new int[]{32,96,120,121,160,240,512}){
""" + layout + """
            double left=cx-radius-stroke/2, right=w-cx-radius-stroke/2;
            double top=cy-radius-stroke/2, bottom=h-cy-radius/Math.sqrt(2)-stroke/2;
            double edge=Math.min(left,top);
            if(Math.abs(left-right)>.001 || Math.abs(top-bottom)>.001 || Math.abs(edge-1)>.001)
                throw new AssertionError(w+"x"+h);
        }
        System.out.println("PASS: miles/km, trip OFF and 49 centered sprint gauge sizes");
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    src=Path(tmp)/'GaugeCheck.java'
    src.write_text(check)
    subprocess.run([jdk/'java',src],check=True,timeout=15)
