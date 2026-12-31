package com.ysk.hackuracast;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.OutputStream;
import java.net.URL;
import java.security.KeyStore;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Opt-in only. This path accepts a fixed numeric summary, never a file or a log line. */
final class CommunityClient {
    private static final String API="https://hackura-community.yeskoldj.workers.dev/v1/";
    private static final String ALIAS="hackura.community.v1";
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static volatile String message="";
    private static volatile int generation;
    private static volatile long nextPoll, lastAck;
    private static String pending="";
    private static boolean uploading;
    private static volatile boolean erasing;
    private static long nextUpload;
    private static String cached;
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(ALIAS,0);}
    static boolean enabled(Context c){return prefs(c).getBoolean("consentV1",false);}
    static boolean retained(Context c){return !enabled(c) && prefs(c).contains("box");}
    static boolean deleting(Context c){return prefs(c).getBoolean("delete",false);}
    static String summary(Context c){
        if (erasing) return "Sharing off · Deleting reports…";
        if (deleting(c)) return "Sharing off · Could not delete reports. Tap to retry.";
        if (!enabled(c)) return message.isEmpty()?"Off":message;
        if (!CastService.isRunning || CastService.activeMode==CastService.MODE_NONE) return "Enabled · Waiting for Hands-Free Standby";
        if (lastAck!=0 && SystemClock.elapsedRealtime()-lastAck>150000L) return "Waiting for your Acura (vehicle mirror55 or newer)";
        return message.isEmpty()?"Waiting for your Acura (vehicle mirror55 or newer)":message;
    }
    private static SecretKey storageKey() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey)ks.getKey(ALIAS,null);
        KeyGenerator kg=KeyGenerator.getInstance("AES","AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return kg.generateKey();
    }
    private static synchronized String credentials(Context c) throws Exception {
        if (cached!=null) return cached;
        SharedPreferences p=prefs(c);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,storageKey(),new GCMParameterSpec(128,Base64.decode(p.getString("iv",""),Base64.NO_WRAP)));
        cached=new String(cipher.doFinal(Base64.decode(p.getString("box",""),Base64.NO_WRAP)),"UTF-8");
        if (!cached.matches("[a-f0-9]{64}")) {cached=null; throw new IllegalStateException();}
        return cached;
    }
    private static int request(String path,String method,String token,String data) throws Exception {
        HttpsURLConnection conn=(HttpsURLConnection)new URL(API+path).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(8000); conn.setReadTimeout(8000);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Authorization","Bearer "+token);
            if (data!=null) {
                byte[] bytes=data.getBytes("UTF-8");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type","application/json");
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out=conn.getOutputStream()){out.write(bytes);}
            }
            return conn.getResponseCode();
        } finally {conn.disconnect();}
    }
    /** One tap: this phone makes its own random ID, which is all the service ever knows about it. */
    static void enroll(Context ctx,Runnable done){
        Context c=ctx.getApplicationContext();
        int id=++generation;
        message="Turning on…";
        IO.execute(()->{
            try {
                String token=null;
                try { if (prefs(c).contains("box")) token=credentials(c); } catch(Exception unreadable){}
                if (token==null) {
                    byte[] raw=new byte[32];
                    new java.security.SecureRandom().nextBytes(raw);
                    StringBuilder hex=new StringBuilder();
                    for (byte b:raw) hex.append(String.format(java.util.Locale.US,"%02x",b));
                    token=hex.toString();
                }
                int status=request("join","POST",token,"{}");
                if (status!=204){message=status==429?"Too many people joining right now. Try again later.":"Could not turn on sharing. Try again.";return;}
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE,storageKey());
                byte[] box=cipher.doFinal(token.getBytes("UTF-8"));
                synchronized(CommunityClient.class) {
                    if (id!=generation || deleting(c)) return;
                    if (!prefs(c).edit().putString("box",Base64.encodeToString(box,Base64.NO_WRAP))
                            .putString("iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP))
                            .putBoolean("fresh",true).putBoolean("stop",false).putBoolean("consentV1",true).commit()) throw new IllegalStateException();
                    cached=token;
                    pending="";
                    nextUpload=nextPoll=lastAck=0;
                    message="";
                }
            } catch(Exception e){message="Could not turn on sharing. Check internet and try again.";}
            finally { done.run(); }
        });
    }
    static synchronized void stop(Context ctx,boolean erase,Runnable done){
        Context c=ctx.getApplicationContext();
        if (erasing) return;
        generation++;
        pending="";
        lastAck=nextPoll=0;
        prefs(c).edit().putBoolean("consentV1",false).putBoolean("delete",erase)
            .putBoolean("stop",true).putLong("stopUntil",System.currentTimeMillis()+180000L).commit();
        message="Sharing off · Automatic recording stops within 3 minutes";
        if (!erase) {done.run();return;}
        erasing=true;
        IO.execute(()->{
            try {
                if (request("report","DELETE",credentials(c),null)==204) {
                    synchronized(CommunityClient.class) {
                        prefs(c).edit().clear().putBoolean("stop",true) // the car still has to hear it
                            .putLong("stopUntil",System.currentTimeMillis()+180000L).commit();
                        cached=null;
                        message="Off · Reports deleted";
                    }
                }
            } catch(Exception ignored){}
            finally {erasing=false;done.run();}
        });
    }
    static synchronized String poll(Context c){
        long now=SystemClock.elapsedRealtime();
        if (!enabled(c) && prefs(c).getBoolean("stop",false) &&
                System.currentTimeMillis()>=prefs(c).getLong("stopUntil",0L)) {
            prefs(c).edit().remove("stop").apply();
            cached=null;
        }
        if (now<nextPoll || (!enabled(c) && !prefs(c).getBoolean("stop",false))) return null;
        nextPoll=now+60000L;
        return !enabled(c) ? "{\"op\":\"community_stop\"}"
            : "{\"op\":\"community_record\",\"fresh\":"+prefs(c).getBoolean("fresh",false)
                +",\"revision\":"+JSONObject.quote(prefs(c).getString("revision",""))+"}";
    }
    static synchronized void receive(Context ctx,JSONObject msg) {
        Context c=ctx.getApplicationContext();
        String op=msg.optString("op");
        try {
            if (!enabled(c)) {
                if ("community_stopped".equals(op) && !deleting(c) && prefs(c).getBoolean("stop",false)) {
                    prefs(c).edit().remove("stop").commit(); cached=null;
                    if (message.startsWith("Sharing off")) message="Off";
                }
                return;
            }
            if ("community_declined".equals(op)) {
                String revision=msg.optString("revision","");
                stop(c,false,()->{});
                prefs(c).edit().remove("fresh").putString("revision",revision.length()==36 ? revision : "").commit();
                message="Off · Turned off from the car. Enable again to resume.";
                return;
            }
            if (!"community_result".equals(op)) return;
            String text=msg.getString("text");
            prefs(c).edit().remove("fresh").apply();
            if ("unavailable".equals(text)) {message="Vehicle could not start recording";return;}
            lastAck=SystemClock.elapsedRealtime();
            if ("recording".equals(text)) {message="Recording · Waiting for the first sample";return;}
            String clean=numericOnly(new JSONObject(text));
            pending=merge(pending,clean);
            if (uploading || lastAck<nextUpload) return;
            final String payload=pending;
            pending="";
            final int id=generation;
            uploading=true;
            IO.execute(()->upload(c,payload,id));
        } catch(Exception e){message="Could not read the vehicle summary";}
    }
    private static final String[] KEYS={"v","mirror","cpu","available","total","heap","crash","freeze","stall","audio","pressure","loops","starts","ends","usb","timeout","drops","retrans"};
    private static String numericOnly(JSONObject raw) throws Exception {
        JSONObject out=new JSONObject();
        if (raw.length()!=KEYS.length) throw new IllegalArgumentException();
        for (String k:KEYS) {
            Object x=raw.get(k);
            if (!(x instanceof Integer) || (Integer)x<0 || (Integer)x>65535) throw new IllegalArgumentException();
            out.put(k,x);
        }
        return out.toString();
    }
    private static String merge(String old,String fresh) throws Exception {
        if (old.isEmpty()) return fresh;
        JSONObject a=new JSONObject(old), b=new JSONObject(fresh);
        if (a.getInt("mirror")!=b.getInt("mirror")) return fresh;
        for(int i=2;i<KEYS.length;i++){
            String k=KEYS[i]; int x=a.getInt(k),y=b.getInt(k);
            b.put(k,i==3?Math.min(x,y):i<6?Math.max(x,y):Math.min(65535,x+y));
        }
        return b.toString();
    }
    private static void upload(Context c,String payload,int id) {
        int status=0;
        try {
            String token=credentials(c);
            if (enabled(c) && id==generation) status=request("report","POST",token,payload);
        } catch(Exception ignored){}
        synchronized(CommunityClient.class) {
            uploading=false;
            if (id!=generation || !enabled(c)) return;
            if (status==204) {
                message="Recording · Latest report sent";
                nextUpload=SystemClock.elapsedRealtime()+300000L;
            } else if (status==409) { // this five-minute slot is taken or full: keep the numbers for the next one
                message="Recording · Waiting for the next report";
                nextUpload=SystemClock.elapsedRealtime()+300000L;
                try { pending=pending.isEmpty()?payload:merge(payload,pending); }
                catch(Exception ignored){pending=payload;}
            } else if (status==403 || status==401) {
                stop(c,false,()->{}); message="Off · Sharing expired. Turn it on again to continue.";
            } else {
                message="Recording · Waiting to retry";
                try { pending=pending.isEmpty()?payload:merge(payload,pending); }
                catch(Exception ignored){pending=payload;}
            }
        }
    }
}
