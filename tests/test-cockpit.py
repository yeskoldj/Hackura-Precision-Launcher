"""Host tests for the production Java logic, independent of Android."""
import subprocess
import tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
# The installer label, versionName, and monotonic versionCode inside the vehicle app must match.
label = __import__('json').loads((root / 'rdx-kit/installer/build-config.json').read_text(encoding='utf-8-sig'))['label']
manifest_txt = (root / 'rdx-kit/app-source/usb-helper/AndroidManifest.xml').read_text(encoding='utf-8')
assert f'versionName="0.9-{label}"' in manifest_txt, label
mirror_num = int(label.split('mirror')[-1])
assert f'android:versionCode="{mirror_num}"' in manifest_txt, f'Expected versionCode="{mirror_num}" for {label}'
src = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
test = """
package com.rdx.fullscreen.usbhelper;
import java.util.*;
public class CheckCockpit {
    static final String ACTION_ANDROID_AUTO="action://android-auto";
    static class AppItem {
        String id,url;
        AppItem(String name){id=name;url=name.equals("aa")?ACTION_ANDROID_AUTO:name;}
    }
    List<AppItem> apps=Arrays.asList(new AppItem("aa"),new AppItem("yt"),new AppItem("plex"));
    Set<String> ids(String key){return new HashSet<String>(Arrays.asList("aa","plex"));}
    List<String> orderedIds(){return Arrays.asList("yt","aa","plex");}
    /* arrange_method */
    static void expect(boolean result) {
        if (!result) throw new AssertionError();
    }
    public static void main(String[] args) {
        CheckCockpit fixture=new CheckCockpit();
        List<AppItem> shown=fixture.arranged(false);
        expect(shown.size()==2 && shown.get(0).id.equals("yt") && shown.get(1).id.equals("aa"));
        expect(fixture.arranged(true).size()==3);
        List<String> catalog = Arrays.asList("aa","yt","plex","spotify","new");
        Set<String> fav = new HashSet<String>(Arrays.asList("spotify","yt"));
        List<String> ordered = CockpitLogic.arrange(catalog,Arrays.asList("gone","yt","yt","plex"),fav);
        expect(ordered.equals(Arrays.asList("yt","spotify","plex","aa","new")));
        expect(!CockpitLogic.move(ordered,0,-1,fav));
        expect(!CockpitLogic.move(ordered,1,1,fav));
        expect(!CockpitLogic.move(ordered,4,1,fav));
        expect(CockpitLogic.move(ordered,1,-1,fav));
        expect(CockpitLogic.move(ordered,4,-1,fav));
        expect(ordered.equals(Arrays.asList("spotify","yt","plex","new","aa")));
        expect(CockpitLogic.arrange(catalog,ordered,fav).equals(ordered));
        expect(CockpitLogic.key(0,"local_theme_override").equals("local_theme_override"));
        expect(CockpitLogic.cursorDelay(3)==3500 && CockpitLogic.cursorDelay(-1)==3500);
        expect(CockpitLogic.cursorDelay(0)==1800 && CockpitLogic.cursorDelay(2)==6000);
        Set<String> keys = new HashSet<String>();
        for(int i=0;i<3;i++) {
            for(String key:Arrays.asList("wall","dim","text_size","cluster_mid","cluster_top","cluster_trip","cluster_nav_speed","entrance","analog","clock_style","widget","speed_kmh","side","icons","hours","date","response","pointer_mode","cursor","gain","order","favorites","hidden","local_theme_override","local_boot_launcher"))
                expect(keys.add(CockpitLogic.key(i,key)));
            float previous=-1;
            for(int j=0;j<=1000;j++){
                float x=j/1000f;
                float y=CockpitLogic.map(x,i);
                expect(y>=0 && y<=1 && y>previous);
                if(i==1 || j%500==0) expect(y==x);
                previous=y;
            }
        }
        expect(CockpitLogic.greeting(8, null).equals("GOOD MORNING"));
        expect(CockpitLogic.greeting(14, "Yeremi").equals("GOOD AFTERNOON  \u00B7  YEREMI"));
        expect(CockpitLogic.greeting(20, "   ").equals("GOOD EVENING"));
        expect(CockpitLogic.greeting(23, "1234567890123456789012").equals("GOOD NIGHT  \u00B7  123456789012345678"));
        expect(CockpitLogic.ownerName("", " Yeremi ", "Ana").equals("Yeremi") && CockpitLogic.ownerName().equals("") && CockpitLogic.ownerName((String[]) null).equals(""));
        expect(CockpitLogic.normalizeEntrance(-1)==2 && CockpitLogic.normalizeEntrance(0)==0 && CockpitLogic.normalizeEntrance(5)==5 && CockpitLogic.normalizeEntrance(9)==2);
        expect(CockpitLogic.welcomeClip(1).equals("welcome_rdx_precision") && CockpitLogic.welcomeClip(2).equals("welcome_rdx_sport") && CockpitLogic.welcomeClip(9).equals("welcome_rdx_precision"));
        expect(CockpitLogic.normalizeWelcome(7)==1 && CockpitLogic.normalizeWelcome(0)==0 && CockpitLogic.normalizeWelcome(2)==2);
        // another boot, a wake-up or a long pause; never off, moving or right after the last one
        expect(CockpitLogic.welcomeDue(1,"b","a",0,0,0,false) && CockpitLogic.welcomeDue(1,"b","b",9000,600000,60000,false) && CockpitLogic.welcomeDue(2,"b","b",9000,0,300000,false) && CockpitLogic.welcomeDue(1,"","",9000,0,300000,false));
        expect(!CockpitLogic.welcomeDue(1,"b","b",9000,0,299999,false) && !CockpitLogic.welcomeDue(0,"b","a",0,0,900000,false) && !CockpitLogic.welcomeDue(1,"b","a",0,0,900000,true) && !CockpitLogic.welcomeDue(1,"","b",9000,0,1000,false));
        expect(CockpitLogic.nextScreen(0,true)==2 && CockpitLogic.nextScreen(2,true)==3 && CockpitLogic.nextScreen(3,true)==1 && CockpitLogic.nextScreen(1,true)==0);
        expect(CockpitLogic.nextScreen(0,false)==1 && CockpitLogic.nextScreen(1,false)==0 && CockpitLogic.nextScreen(2,false)==0 && CockpitLogic.nextScreen(3,false)==0);
        // split screen: the video sits on one Android Auto card and leaves the other one free
        int[] def=CockpitLogic.AA_CARDS, big=CockpitLogic.splitVideo(def,false), little=CockpitLogic.splitVideo(def,true);
        expect(Math.abs(big[0]-def[0])<=8 && Math.abs(big[0]+big[1]-def[1])<=8 && Math.abs(little[0]-def[2])<=8 && little[0]+little[1]<=1920);
        expect(big[1]%16==0 && little[1]%16==0 && big[1]>little[1]);
        int[] flipped=CockpitLogic.splitVideo(new int[]{116,709,722,1908},false);
        expect(Math.abs(flipped[0]-722)<=8);
        for(int w : new int[]{592,1024,1184}) {
            int b=CockpitLogic.splitByte(true,CockpitLogic.splitVideo(new int[]{100,100+w,1700,1704},false)[1]);
            expect((b&1)==1 && b!=0x81 && b<256);
        }
        expect(CockpitLogic.splitByte(false,1184)==0x80);
        int[] shot=new int[1920*72];
        for(int y=0;y<72;y++) for(int x=0;x<1920;x++) shot[y*1920+x]= x<30||x>=80&&x<120||x>=1300&&x<1312||x>=1900 ? 0xFF050505 : 0xFF808080;
        expect(java.util.Arrays.equals(CockpitLogic.aaCards(shot,1920,72),new int[]{120,1300,1312,1900}));
        expect(CockpitLogic.aaSingleCardLeft(shot,1920,72)==-1 && !CockpitLogic.isCieloEdgeToEdge(shot,1920,72));
        for(int y=0;y<72;y++) for(int x=1300;x<1312;x++) shot[y*1920+x]=0xFF808080;
        expect(CockpitLogic.aaCards(shot,1920,72)==null);
        expect(CockpitLogic.aaSingleCardLeft(shot,1920,72)==120 && !CockpitLogic.isCieloEdgeToEdge(shot,1920,72));
        // AA 18+ Light Mode: two cards and single full-width card on a uniform light neutral canvas (#F2F3F5)
        int[] light=new int[1920*72];
        for(int y=0;y<72;y++) for(int x=0;x<1920;x++) light[y*1920+x]= x<30||x>=80&&x<120||x>=1300&&x<1312||x>=1900 ? 0xFFF2F3F5 : 0xFF285870;
        expect(java.util.Arrays.equals(CockpitLogic.aaCards(light,1920,72),new int[]{120,1300,1312,1900}));
        expect(CockpitLogic.aaSingleCardLeft(light,1920,72)==-1 && !CockpitLogic.isCieloEdgeToEdge(light,1920,72));
        for(int y=0;y<72;y++) for(int x=1300;x<1312;x++) light[y*1920+x]=0xFF285870;
        expect(CockpitLogic.aaCards(light,1920,72)==null);
        expect(CockpitLogic.aaSingleCardLeft(light,1920,72)==120 && !CockpitLogic.isCieloEdgeToEdge(light,1920,72));
        // AA 18+ Light Mode with differently tinted left rail (#DCE4EE) vs light card canvas (#F2F3F5)
        int[] lightTintedRail = new int[1920*72];
        for(int y=0;y<72;y++) for(int x=0;x<1920;x++) lightTintedRail[y*1920+x] = x<80 ? 0xFFDCE4EE : (x<120||x>=1300&&x<1312||x>=1900 ? 0xFFF2F3F5 : 0xFF285870);
        expect(java.util.Arrays.equals(CockpitLogic.aaCards(lightTintedRail,1920,72),new int[]{120,1300,1312,1900}));
        // AA 18.3+ "Cielo" edge-to-edge maps (Dark & Light): map reaches x=1919, no auto-dashboard tap, leaves 96dp floating rail free
        int[] cieloDark=new int[1920*72];
        for(int y=0;y<72;y++) for(int x=0;x<1920;x++) cieloDark[y*1920+x]= (x>=12&&x<126&&y>=8&&y<64) ? 0xFF101216 : (y%9==0 ? 0xFF2D4F63 : 0xFF1E3240);
        expect(CockpitLogic.aaCards(cieloDark,1920,72)==null);
        expect(CockpitLogic.aaSingleCardLeft(cieloDark,1920,72)==-1);
        expect(CockpitLogic.isCieloEdgeToEdge(cieloDark,1920,72));
        int[] cieloLight=new int[1920*72];
        for(int y=0;y<72;y++) for(int x=0;x<1920;x++) cieloLight[y*1920+x]= (x>=12&&x<126&&y>=8&&y<64) ? 0xFFF7F8FA : (y%7==0 ? 0xFF9AC5A8 : 0xFFE8E4D8);
        expect(CockpitLogic.aaCards(cieloLight,1920,72)==null);
        expect(CockpitLogic.aaSingleCardLeft(cieloLight,1920,72)==-1);
        expect(CockpitLogic.isCieloEdgeToEdge(cieloLight,1920,72));
        int[] cieloBig=CockpitLogic.splitVideo(CockpitLogic.AA_CIELO_CARDS,false), cieloSmall=CockpitLogic.splitVideo(CockpitLogic.AA_CIELO_CARDS,true);
        expect(cieloBig[0]>=138 && cieloBig[1]%16==0 && cieloSmall[0]>=1300 && cieloSmall[0]+cieloSmall[1]<=1920 && cieloSmall[1]%16==0);
        // Blank/black screen: neither cards, nor single app, nor Cielo
        expect(CockpitLogic.aaCards(new int[1920*72],1920,72)==null);
        expect(CockpitLogic.aaSingleCardLeft(new int[1920*72],1920,72)==-1);
        expect(!CockpitLogic.isCieloEdgeToEdge(new int[1920*72],1920,72));
        // Trackpad (relative) pointer mode: cursor stays where left, click-roll protected, drag works past DRAG_START
        TrackpadPointer tp = new TrackpadPointer();
        tp.bounds(1920f, 720f);
        tp.setPosition(500f, 300f);
        tp.move(100f, 100f, 1); // first touch anchors without jumping
        expect(tp.x() == 500f && tp.y() == 300f);
        tp.move(200f, 150f, 1); // relative move right & down
        float movedX = tp.x(), movedY = tp.y();
        expect(movedX > 650f && movedY > 360f);
        tp.lift(); // lifting finger keeps cursor right where it was left
        expect(tp.x() == movedX && tp.y() == movedY);
        tp.move(900f, 600f, 1); // placing finger on opposite corner does NOT jump cursor
        expect(tp.x() == movedX && tp.y() == movedY);
        tp.pressDown(900f, 600f);
        tp.move(918f, 610f, 1); // small press roll (< 40 raw units) keeps cursor frozen for clean tap
        expect(!tp.isDragging() && tp.x() == movedX && tp.y() == movedY);
        tp.move(960f, 640f, 1); // deliberate drag (> 40 raw units) enters drag and moves cursor
        expect(tp.isDragging() && tp.x() > movedX && tp.y() > movedY);
        tp.pressUp();
        float beforeGlitch = tp.x();
        tp.move(100f, 100f, 1); // > 400 raw jump glitch ignored
        expect(tp.x() == beforeGlitch);
        expect(TrackpadPointer.gainFor(0) < TrackpadPointer.gainFor(1) && TrackpadPointer.gainFor(1) < TrackpadPointer.gainFor(2));

        // Side touchpad ScrollStrip (AA) & ScrollStrip.Wheel (Car Browser): deadzone, smoothing, mid-screen re-grab
        final java.util.List<String> stripEvents = new java.util.ArrayList<String>();
        ScrollStrip ss = new ScrollStrip(new ScrollStrip.Sink() {
            public void touch(int action, float x, float y) { stripEvents.add(action + ":" + Math.round(x) + ":" + Math.round(y)); }
        });
        ss.geometry(1920f, 720f);
        ss.anchor(400f, 360f);
        expect(ScrollStrip.isStrip(1500f) && ScrollStrip.isStrip(1723f) && !ScrollStrip.isStrip(1325f));
        ss.point(300f);
        ss.point(310f); // below threshold: no events sent yet
        expect(stripEvents.isEmpty());
        for (int s = 1; s <= 25; s++) ss.point(300f + s * 16f); // long downward slide hits edge and re-grabs cleanly
        expect(stripEvents.size() >= 4 && stripEvents.get(0).startsWith("0:400:"));
        int upCount = 0;
        for (String e : stripEvents) if (e.startsWith("1:")) upCount++;
        expect(upCount >= 1); // cleanly released and re-grabbed at edge
        ss.leave();
        expect(stripEvents.get(stripEvents.size() - 1).startsWith("1:"));

        // Regression: ScrollStrip re-grab when anchor was in right 1/3 pane (!anchorInPane) must NOT jump to activeH/2 on next sample
        final java.util.List<Integer> regrabYs = new java.util.ArrayList<Integer>();
        ScrollStrip ssRight = new ScrollStrip(new ScrollStrip.Sink() {
            public void touch(int action, float x, float y) { regrabYs.add(action * 10000 + Math.round(y)); }
        });
        ssRight.geometry(1920f, 720f);
        ssRight.anchor(1600f, 360f); // right 1/3 pane (!anchorInPane)
        ssRight.point(100f);
        for (int s = 1; s <= 35; s++) ssRight.point(100f + s * 16f);
        // Verify no single MOVE step after a DOWN/MOVE re-grab jumps more than 80px
        for (int i = 1; i < regrabYs.size(); i++) {
            int prevAct = regrabYs.get(i - 1) / 10000, prevY = regrabYs.get(i - 1) % 10000;
            int curAct = regrabYs.get(i) / 10000, curY = regrabYs.get(i) % 10000;
            if (prevAct == 2 && curAct == 2) expect(Math.abs(curY - prevY) <= 80);
        }
        ssRight.leave();

        ScrollStrip.Wheel wheel = new ScrollStrip.Wheel();
        expect(wheel.move(300f) == 0 && wheel.move(308f) == 0); // entry deadzone
        int totalWheel = 0;
        for (int s = 1; s <= 15; s++) {
            int d = wheel.move(300f + s * 12f);
            expect(Math.abs(d) <= ScrollStrip.Wheel.MAX_STEP);
            totalWheel += d;
        }
        expect(totalWheel > 100);
        expect(wheel.move(10f) == 0); // huge glitch spike dropped
        wheel.reset();
        expect(wheel.move(200f) == 0);

        // KEYCODE_HOME (3) is registered for auto-dashboard, never hijacked from hardware keys
        expect(InputEvents.key(3) && !InputEvents.dispatchKey(3,0,new InputEvents.KeyConsumer(){public void send(int c,boolean d){throw new AssertionError();}}));
        expect(!CockpitLogic.carMoving(2f) && CockpitLogic.carMoving(2.2f) && CockpitLogic.carMoving(2.3f));
        expect(CockpitLogic.normalizeClockStyle(-1)==0 && CockpitLogic.normalizeClockStyle(0)==0 && CockpitLogic.normalizeClockStyle(6)==6 && CockpitLogic.normalizeClockStyle(7)==0);
        expect(CockpitLogic.normalizeWidgetMode(-1)==0 && CockpitLogic.normalizeWidgetMode(0)==0 && CockpitLogic.normalizeWidgetMode(4)==4 && CockpitLogic.normalizeWidgetMode(9)==0);
        expect(CockpitLogic.speedDisplay(0f, false)==0 && CockpitLogic.speedDisplay(0.4f, false)==0 && CockpitLogic.speedDisplay(Float.NaN, true)==0);
        expect(CockpitLogic.speedDisplay(29.0576f, false)==65 && CockpitLogic.speedDisplay(27.7778f, true)==100);
        expect(CockpitLogic.compassHeading(0f).equals("N") && CockpitLogic.compassHeading(45f).equals("NE") && CockpitLogic.compassHeading(180f).equals("S") && CockpitLogic.compassHeading(359f).equals("N") && CockpitLogic.compassHeading(-90f).equals("W") && CockpitLogic.compassHeading(Float.NaN).equals("--"));
        expect(CockpitLogic.normalizeTextSize(-1)==0 && CockpitLogic.normalizeTextSize(0)==0 && CockpitLogic.normalizeTextSize(2)==2 && CockpitLogic.normalizeTextSize(5)==0);
        expect(CockpitLogic.normalizeClusterMode(-1)==0 && CockpitLogic.normalizeClusterMode(0)==0 && CockpitLogic.normalizeClusterMode(4)==4 && CockpitLogic.normalizeClusterMode(7)==0);
        expect(CockpitLogic.normalizeClusterTop(-1)==0 && CockpitLogic.normalizeClusterTop(0)==0 && CockpitLogic.normalizeClusterTop(4)==4 && CockpitLogic.normalizeClusterTop(8)==0);
        expect(CockpitLogic.compassFull(270f).equals("WEST") && CockpitLogic.compassFull(315f).equals("NORTH WEST") && CockpitLogic.compassFull(Float.NaN).equals("MOVING"));
        expect(CockpitLogic.formatSprintTime(0L).equals("--") && CockpitLogic.formatSprintTime(5840L).equals("5.8s") && CockpitLogic.formatSprintTime(6050L).equals("6.1s"));
        expect(CockpitLogic.clusterTopLine(1, 1, 0, 0, false, false, 0f, false, 0d, "1:42", 0L, false, 0L, 0L).equals("GPS WAITING"));
        expect(CockpitLogic.clusterTopLine(1, 1, 0, 0, false, true, 0f, false, 0d, "1:42", 0L, false, 0L, 0L).equals("PARKED 1:42"));
        String tlAuto0 = CockpitLogic.clusterTopLine(0, 2, 65, 74, false, true, 270f, true, 300d, "1:42", 1000L, false, 0L, 0L);
        String tlAuto1 = CockpitLogic.clusterTopLine(0, 2, 65, 74, false, true, 270f, true, 300d, "1:42", 7000L, false, 0L, 0L);
        String tlAuto2 = CockpitLogic.clusterTopLine(0, 2, 65, 74, false, true, 270f, true, 378d, "1:42", 13000L, false, 0L, 0L);
        String tlAuto3 = CockpitLogic.clusterTopLine(0, 2, 65, 74, false, true, 270f, true, 300d, "1:42", 19000L, false, 0L, 0L);
        expect(tlAuto0.equals("W \u00B7 1:42") && tlAuto1.equals("W \u00B7 MAX 74") && tlAuto2.endsWith(" FT") && tlAuto3.equals("W \u00B7 00:19"));
        String tl1 = CockpitLogic.clusterTopLine(1, 2, 65, 74, false, true, 270f, true, 300d, "1:42", 900000L, false, 0L, 0L);
        expect(tl1.equals("W \u00B7 1:42") && tl1.length() <= 14 && !tl1.contains("HACKURA"));
        String tl2 = CockpitLogic.clusterTopLine(2, 2, 65, 78, false, true, 45f, false, 0d, "1:42", 0L, false, 0L, 0L);
        expect(tl2.equals("NE \u00B7 MAX 78") && tl2.length() <= 14);
        String tl3 = CockpitLogic.clusterTopLine(3, 2, 65, 78, false, true, 270f, true, 378d, "1:42", 0L, false, 0L, 0L);
        expect(tl3.startsWith("W \u00B7 ") && tl3.endsWith(" FT") && tl3.length() <= 14);
        expect(CockpitLogic.clusterTopLine(4, 2, 65, 78, false, true, 270f, false, 0d, "1:42", 0L, false, 0L, 0L).equals("WEST"));
        expect(CockpitLogic.clusterTopLine(0, 3, 0, 0, false, true, 0f, false, 0d, "1:42", 0L, false, 0L, 0L).equals("READY 0-60"));
        expect(CockpitLogic.clusterTopLine(0, 3, 35, 35, false, true, 0f, false, 0d, "1:42", 0L, true, 3200L, 0L).equals("0-60 3.2s"));
        expect(CockpitLogic.clusterTopLine(0, 3, 62, 62, false, true, 0f, false, 0d, "1:42", 0L, false, 5800L, 5800L).equals("BEST 5.8s"));
        expect(CockpitLogic.clusterSpeedPercent(0, false, false)==0 && CockpitLogic.clusterSpeedPercent(60, false, false)==50 && CockpitLogic.clusterSpeedPercent(60, false, true)==100 && CockpitLogic.clusterSpeedPercent(50, true, true)==50);
        expect(CockpitLogic.textScale(0)==1.0f && CockpitLogic.textScale(1)>1.15f && CockpitLogic.textScale(2)>CockpitLogic.textScale(1));
        expect(CockpitLogic.menuTextScale(0)==1.0f && CockpitLogic.menuTextScale(1)>1.1f && CockpitLogic.menuTextScale(2)>CockpitLogic.menuTextScale(1) && CockpitLogic.menuTextScale(2)<=CockpitLogic.textScale(2));
        expect(CockpitLogic.formatDriveTime(-5000).equals("00:00") && CockpitLogic.formatDriveTime(65000).equals("01:05") && CockpitLogic.formatDriveTime(3840000).equals("1h 04m"));
        expect(CockpitLogic.pageCount(0)==1 && CockpitLogic.pageCount(8)==1 && CockpitLogic.pageCount(9)==2 && CockpitLogic.pageCount(16)==2 && CockpitLogic.pageCount(17)==3);
        expect(CockpitLogic.clampPage(-1, 2)==0 && CockpitLogic.clampPage(0, 2)==0 && CockpitLogic.clampPage(1, 2)==1 && CockpitLogic.clampPage(5, 2)==1);
        System.out.println("PASS catalog order, boundaries, 63 profile keys, 3003 pad positions, custom names, 6 entrances, 7 clocks, 5 widgets, speed/compass, 3 text sizes & paging");
    }
}
"""
with tempfile.TemporaryDirectory() as work:
    f = Path(work) / 'CheckCockpit.java'
    launcher=(src/'CarLauncherView.java').read_text()
    method=launcher[launcher.index('    private List<AppItem> arranged'):launcher.index('    private void buildInCarMenuOverlay')]
    f.write_text(test.replace('/* arrange_method */',method))
    subprocess.run([jdk/'javac','--release','7','-nowarn','-d',work,src/'CockpitLogic.java',src/'InputEvents.java',src/'TrackpadPointer.java',src/'ScrollStrip.java',f],check=True)
    subprocess.run([jdk/'java','-cp',work,'com.rdx.fullscreen.usbhelper.CheckCockpit'],check=True)
