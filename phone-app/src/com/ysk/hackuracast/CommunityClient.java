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
    private static String challenge="", pending="";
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
        if (!enabled(c)) return message.isEmpty()?"Off · Invite-only beta":message;
        if (!CastService.isRunning || CastService.activeMode==CastService.MODE_NONE) return "Enabled · Waiting for Hands-Free Standby";
        if (lastAck!=0 && SystemClock.elapsedRealtime()-lastAck>150000L) return "Waiting for the paired Acura";
        return message.isEmpty()?"Waiting for the paired Acura":message;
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
        if (!cached.matches("[a-f0-9]{96}")) {cached=null; throw new IllegalStateException();}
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
    static void enroll(Context ctx,String token,String code,Runnable done){
        Context c=ctx.getApplicationContext();
        int id=++generation;
        message="Checking invitation…";
        IO.execute(()->{
            try {
                if (!token.matches("[0-9a-f]{64}") || !code.matches("[0-9a-f]{32}")) {
                    message="Check the invitation and the 32-character vehicle code."; return;
                }
                int status=request("check","POST",token,"{}");
                if (status!=204){message=status==403?"Invitation invalid or expired":"Could not verify invitation. Try again.";return;}
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE,storageKey());
                byte[] box=cipher.doFinal((token+code).getBytes("UTF-8"));
                synchronized(CommunityClient.class) {
                    if (id!=generation || deleting(c)) return;
                    if (!prefs(c).edit().putString("box",Base64.encodeToString(box,Base64.NO_WRAP))
                            .putString("iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP))
                            .putBoolean("stop",false).putBoolean("consentV1",true).commit()) throw new IllegalStateException();
                    cached=token+code;
                    challenge=pending="";
                    nextUpload=nextPoll=lastAck=0;
                    message="Waiting for vehicle confirmation";
                }
            } catch(Exception e){message="Could not join. Check internet and try again.";}
            finally { done.run(); }
        });
    }
    static synchronized void stop(Context ctx,boolean erase,Runnable done){
        Context c=ctx.getApplicationContext();
        if (erasing) return;
        generation++;
        pending=challenge="";
        lastAck=nextPoll=0;
        prefs(c).edit().putBoolean("consentV1",false).putBoolean("delete",erase)
            .putBoolean("stop",true).putLong("stopUntil",System.currentTimeMillis()+180000L).commit();
        message="Sharing off · Automatic recording stops within 3 minutes";
        if (!erase) {done.run();return;}
        erasing=true;
        IO.execute(()->{
            try {
                if (request("report","DELETE",credentials(c).substring(0,64),null)==204) {
                    synchronized(CommunityClient.class) {
                        prefs(c).edit().clear().commit();
                        cached=null;
                        message="Reports deleted · Invitation revoked";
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
        return "{\"op\":\"community_hello\"}";
    }
    static synchronized String receive(Context ctx,JSONObject msg) {
        Context c=ctx.getApplicationContext();
        String op=msg.optString("op");
        if (!enabled(c) && !prefs(c).getBoolean("stop",false)) return null;
        try {
            if ("community_challenge".equals(op)) {
                String nonce=msg.getString("challenge");
                if (!nonce.matches("[a-f0-9]{32}")) return null;
                challenge=nonce;
                String command=enabled(c)?"record":"stop";
                String box=CommunityWire.seal(credentials(c).substring(64),"request/"+nonce,command);
                return new JSONObject().put("op","community_request").put("box",box).toString();
            }
            if ("community_unpaired".equals(op)) {
                if (enabled(c)) message="Pairing failed · Stop sharing, then request a fresh code";
                else prefs(c).edit().remove("stop").apply();
                return null;
            }
            if (!"community_result".equals(op) || challenge.isEmpty()) return null;
            String text=CommunityWire.open(credentials(c).substring(64),"result/"+challenge,msg.getString("box"));
            challenge="";
            if (!enabled(c)) {
                if ("stopped".equals(text) && !deleting(c)) {
                    prefs(c).edit().remove("stop").commit(); cached=null; message="Off";
                }
                return null;
            }
            if ("unavailable".equals(text)) {message="Vehicle could not start recording";return null;}
            lastAck=SystemClock.elapsedRealtime();
            if ("recording".equals(text)) {message="Recording · Waiting for the first sample";return null;}
            String clean=numericOnly(new JSONObject(text));
            pending=merge(pending,clean);
            if (uploading || lastAck<nextUpload) return null;
            final String payload=pending;
            pending="";
            final int id=generation;
            uploading=true;
            IO.execute(()->upload(c,payload,id));
        } catch(Exception e){message="Pairing unavailable · Check your vehicle code";}
        return null;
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
            String token=credentials(c).substring(0,64);
            if (enabled(c) && id==generation) status=request("report","POST",token,payload);
        } catch(Exception ignored){}
        synchronized(CommunityClient.class) {
            uploading=false;
            if (id!=generation || !enabled(c)) return;
            if (status==204) {
                message="Recording · Latest report sent";
                nextUpload=SystemClock.elapsedRealtime()+300000L;
            } else if (status==403 || status==401) {
                stop(c,false,()->{}); message="Off · Invitation expired or revoked";
            } else {
                message="Recording · Waiting to retry";
                try { pending=pending.isEmpty()?payload:merge(payload,pending); }
                catch(Exception ignored){pending=payload;}
            }
        }
    }
}
