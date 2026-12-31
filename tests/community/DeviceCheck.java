package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import org.json.JSONObject;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

/** No permissions, storage, network or real credentials. Exercise both codecs and the car responder. */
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
        JSONObject hello=new JSONObject().put("op","community_hello");
        CommunityVehicle.handle(car,new JSONObject().put("op","community_pair"));
        expect(!DiagRecorder.running && !CommunityVehicle.active());
        String nonce=new JSONObject(CommunityVehicle.handle(car,hello)).getString("challenge");
        String key=car.code;
        String command=com.ysk.hackuracast.PhoneCheck.request(key,nonce,"record");
        JSONObject req=new JSONObject().put("op","community_request").put("box",command);
        JSONObject response=new JSONObject(CommunityVehicle.handle(car,req));
        expect(com.ysk.hackuracast.PhoneCheck.read(key,nonce,response.getString("box")).equals("recording"));
        expect(DiagRecorder.running && CommunityVehicle.active());
        expect(new JSONObject(CommunityVehicle.handle(car,req)).getString("op").equals("community_retry"));
        CommunityStats stats=CommunityVehicle.current();
        expect(!stats.start(10) && !stats.start(20000) && stats.start(70000));
        stats.event("RECONNECT_LOOP");
        stats.sample(42,528,3200,90,4,0);
        nonce=new JSONObject(CommunityVehicle.handle(car,hello)).getString("challenge");
        req.put("box",com.ysk.hackuracast.PhoneCheck.request(key,nonce,"record"));
        response=new JSONObject(CommunityVehicle.handle(car,req));
        JSONObject report=new JSONObject(com.ysk.hackuracast.PhoneCheck.read(key,nonce,response.getString("box")));
        expect(report.length()==18 && report.getInt("cpu")==42 && report.getInt("loops")==1);
        expect(stats.take(55).equals(""));
        nonce=new JSONObject(CommunityVehicle.handle(car,hello)).getString("challenge");
        req.put("box",com.ysk.hackuracast.PhoneCheck.request(key,nonce,"stop"));
        response=new JSONObject(CommunityVehicle.handle(car,req));
        expect(com.ysk.hackuracast.PhoneCheck.read(key,nonce,response.getString("box")).equals("stopped"));
        expect(!DiagRecorder.running && !CommunityVehicle.active() && car.memory.isEmpty());
        System.out.println("PASS: Android phone/vehicle sealed messages, consent, replay rejection, metrics and opt-out");
    }
}
class AaOverlayService extends ContextWrapper {
    String code;
    final Map<String,String> memory=new HashMap<>();
    AaOverlayService(){super(null);}
    void displayCommunityCode(String s){code=s;}
    public SharedPreferences getSharedPreferences(String name,int mode) {
        ClassLoader loader=getClass().getClassLoader();
        SharedPreferences.Editor editor=(SharedPreferences.Editor)Proxy.newProxyInstance(loader,
            new Class[]{SharedPreferences.Editor.class},(p,m,a)->{
                if(m.getName().equals("commit")) return true;
                if(m.getName().equals("putString")) memory.put((String)a[0],(String)a[1]);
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
    static boolean running;
    static int vehicleVersion(Context c) { return 55; }
    static boolean isRunning(){return running;}
    static void start(Context c,String reason){running=true;}
    static void stop(String reason){running=false;}
}
