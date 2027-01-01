package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import org.json.JSONObject;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

/** No permissions, storage, network or real credentials. Exercise the car responder. */
public final class DeviceCheck {
    static void expect(boolean condition) { if(!condition) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        for (int mode:new int[]{5,6}) {
            TelemetryBus bus=new TelemetryBus();
            long now=10000;
            String previous="";
            android.graphics.Bitmap last=null;
            for (double g:mode==5 ? new double[]{.5,.08,.09} : new double[]{.5,.04,.049,.051}) {
                now+=2000;
                bus.publish(TelemetrySample.CH_G_FORCE,TelemetrySample.SRC_NATIVE_OEM,g,0,now,5000,true,false);
                String signature=SportCockpitMidRenderer.sportFrameSignature(mode,bus,now,50,false,0xff00ff00,true);
                android.graphics.Bitmap frame=SportCockpitMidRenderer.render(mode,bus,now,50,false,0xff00ff00,true,false);
                if (g==.09 || g==.051) {
                    expect(!previous.equals(signature));
                    expect(!frame.sameAs(last));
                }
                previous=signature;
                last=frame;
            }
        }
        System.out.println("PASS: actual MID signatures and rendered 120x120 bitmaps change at 0.08/0.09 and PK/live threshold");
        AaOverlayService car=new AaOverlayService();
        Object phoneA=new Object(), phoneB=new Object();
        JSONObject record=new JSONObject().put("op","community_record");
        expect(new JSONObject(CommunityVehicle.handle(car,record,phoneA)).getString("text").equals("recording"));
        expect(DiagRecorder.running && CommunityVehicle.active());
        CommunityStats stats=CommunityVehicle.current();
        expect(!stats.start(10) && !stats.start(20000) && stats.start(70000));
        stats.event("RECONNECT_LOOP");
        stats.sample(42,528,3200,90,4,0);
        JSONObject report=new JSONObject(new JSONObject(CommunityVehicle.handle(car,record,phoneA)).getString("text"));
        expect(report.length()==18 && report.getInt("cpu")==42 && report.getInt("loops")==1);
        expect(stats.take(55).equals(""));
        // Detail only for a phone that asks for it; the averages and times start again with every report.
        stats.sample(90,528,3200,90,0,0); stats.detail(90,30,true,false,true,true,true,30);
        stats.sample(70,528,3200,90,0,0); stats.detail(70,-1,true,false,false,false,true,30);
        JSONObject detail=new JSONObject(record.toString()).put("schema",2);
        JSONObject second=new JSONObject(new JSONObject(CommunityVehicle.handle(car,detail,phoneA)).getString("text"));
        expect(second.length()==27 && second.getInt("v")==2 && second.getInt("samples")==2 && second.getInt("cpuavg")==80);
        expect(second.getInt("own")==30 && second.getInt("aa")==2 && second.getInt("wifi")==0 && second.getInt("video")==1);
        expect(second.getInt("split")==1 && second.getInt("map")==2 && second.getInt("fps")==30);
        stats.sample(50,528,3200,90,0,0); stats.detail(50,10,true,false,false,false,false,60);
        JSONObject first=new JSONObject(new JSONObject(CommunityVehicle.handle(car,record,phoneA)).getString("text"));
        expect(first.length()==18 && first.getInt("v")==1);
        // Files only under an accepted code, and never for another phone.
        JSONObject logs=new JSONObject(record.toString()).put("logs","0A9F3C");
        expect(DiagRecorder.counts && CommunityVehicle.shareCode().isEmpty());
        CommunityVehicle.handle(car,logs,phoneA);
        expect(!DiagRecorder.counts && CommunityVehicle.shareCode().equals("0A9F3C"));
        expect(new JSONObject(CommunityVehicle.log(car,new JSONObject().put("name","sess-20270101-151500-s001-share-0A9F3C.log"),phoneB)).getString("op").equals("community_unknown"));
        CommunityVehicle.handle(car,new JSONObject(record.toString()).put("logs","x/../y"),phoneA);
        expect(DiagRecorder.counts && CommunityVehicle.shareCode().isEmpty());
        stats.event("RECONNECT_LOOP");
        stats.sample(42,528,3200,90,4,0);
        JSONObject initial=new JSONObject(record.toString()).put("fresh",true);
        expect(new JSONObject(CommunityVehicle.handle(car,initial,phoneB)).getString("text").equals("recording"));
        expect(CommunityVehicle.current()!=stats);
        // Lost acknowledgement, local refusal, retry on a new connection.
        CommunityVehicle.decline(car);
        JSONObject refusal=new JSONObject(CommunityVehicle.handle(car,initial,phoneA));
        expect(refusal.getString("op").equals("community_declined") && !CommunityVehicle.active());
        initial.put("revision",refusal.getString("revision")).put("fresh",false);
        expect(new JSONObject(CommunityVehicle.handle(car,initial,phoneB)).getString("op").equals("community_declined"));
        initial.put("fresh",true);
        expect(new JSONObject(CommunityVehicle.handle(car,initial,phoneB)).getString("op").equals("community_result"));
        CommunityVehicle.decline(car);
        expect(new JSONObject(CommunityVehicle.handle(car,initial,phoneB)).getString("op").equals("community_declined"));
        expect(!CommunityVehicle.active());
        expect(new JSONObject(CommunityVehicle.handle(car,new JSONObject().put("op","community_stop"),phoneB)).getString("op").equals("community_stopped"));
        expect(!DiagRecorder.running && !CommunityVehicle.active());
        System.out.println("PASS: vehicle lease, metrics, opt-out from the car and stop from the phone");
    }
}
class AaOverlayService extends ContextWrapper {
    final Map<String,Object> memory=new HashMap<>();
    AaOverlayService(){super(null);}
    public SharedPreferences getSharedPreferences(String name,int mode) {
        ClassLoader loader=getClass().getClassLoader();
        SharedPreferences.Editor editor=(SharedPreferences.Editor)Proxy.newProxyInstance(loader,
            new Class[]{SharedPreferences.Editor.class},(p,m,a)->{
                if(m.getName().equals("commit")) return true;
                if(m.getName().startsWith("put")) memory.put((String)a[0],a[1]);
                if(m.getName().equals("clear")) memory.clear();
                return p;
            });
        return (SharedPreferences)Proxy.newProxyInstance(loader,new Class[]{SharedPreferences.class},(p,m,a)->{
            if(m.getName().equals("edit")) return editor;
            return memory.containsKey(a[0]) ? memory.get(a[0]):a[1];
        });
    }
}
class AppSettings {
    static final String CONTINUOUS_DIAG_REC="local";
    static boolean feature(Context c,String k){return false;}
}
class DiagRecorder {
    static boolean running, counts;
    static boolean countsOnly(){return running && counts;}
    static java.io.File storageDir(Context c){return null;}
    static int vehicleVersion(Context c) { return 55; }
    static boolean isRunning(){return running;}
    static void start(Context c,String reason){running=true;counts=CommunityVehicle.shareCode().isEmpty();}
    static void stop(String reason){running=false;}
}
