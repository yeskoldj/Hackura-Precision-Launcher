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

/** Opt-in only. Numbers always; recordings already filtered by the car only for people who accepted them. */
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
    /** Late pictures skipped since the last report. A count, nothing about what was playing. */
    private static final java.util.concurrent.atomic.AtomicInteger late=new java.util.concurrent.atomic.AtomicInteger();
    static void videoLate(int n){late.addAndGet(n);}
    /** Accepted the text that lists the usage times. Earlier participants keep the first report until they do. */
    static boolean detailed(Context c){return prefs(c).getBoolean("detailV2",false);}
    static boolean asked(Context c){return prefs(c).getBoolean("filesAsked",false);}
    /** Accepted sending the recordings of the car. Separate from the numbers and off until accepted. */
    static boolean files(Context c){return prefs(c).getBoolean("filesV1",false);}
    private static final java.util.regex.Pattern LOG_NAME=java.util.regex.Pattern.compile("sess-(\\d{8}-\\d{6}-s\\d{3,4})-share-([0-9A-F]{6})\\.log");
    /** Recording the car offers, the one being moved, and the one the service already has. */
    private static String logOffered="", logDone="";
    private static long logWait;
    static String code(Context c){return prefs(c).getString("code","");}
    static String sharedName(Context c){return prefs(c).getString("name","");}
    /** A first name or nickname. Same rule as the service, so no email, phone number or link leaves the phone. */
    static String cleanName(String raw){
        String n=raw==null?"":java.text.Normalizer.normalize(raw,java.text.Normalizer.Form.NFC).trim();
        return n.length()<=18 && n.matches("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} .'’-]*")
            && n.replaceAll("[^\\p{N}]","").length()<5 && !n.matches(".*\\.\\p{L}.*") ? n : "";
    }
    /** What a participant chose. Empty name = no name. */
    static synchronized void choose(Context ctx,boolean detail,boolean files,String name){
        Context c=ctx.getApplicationContext();
        prefs(c).edit().putBoolean("detailV2",detail).putBoolean("filesV1",files).putBoolean("filesAsked",true)
            .putString("name",cleanName(name)).putBoolean("nameSent",false).commit();
        if (!files) logOffered="";
        nextPoll=0;
        IO.execute(()->syncName(c));
    }
    private static void syncName(Context c){
        try {
            if (!enabled(c) || prefs(c).getBoolean("nameSent",true)) return;
            String name=sharedName(c);
            int status=name.isEmpty() ? request("name","DELETE",credentials(c),null)
                : request("name","POST",credentials(c),new JSONObject().put("name",name).toString());
            if ((status==204 || status==400) && name.equals(sharedName(c))) prefs(c).edit().putBoolean("nameSent",true).commit();
        } catch(Exception retryWithNextReport){}
    }
    private static void saveCode(Context c,String token) throws Exception {
        byte[] d=java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes("UTF-8"));
        prefs(c).edit().putString("code",String.format(java.util.Locale.US,"%02X%02X%02X",d[0],d[1],d[2])).commit();
    }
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
        return request(path,method,token,data==null?null:data.getBytes("UTF-8"),null,0);
    }
    private static int request(String path,String method,String token,byte[] bytes,String file,int mirror) throws Exception {
        HttpsURLConnection conn=(HttpsURLConnection)new URL(API+path).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(8000); conn.setReadTimeout(file==null?8000:20000);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Authorization","Bearer "+token);
            if (bytes!=null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type",file==null?"application/json":"application/gzip");
                if (file!=null) { conn.setRequestProperty("X-Hackura-File",file); conn.setRequestProperty("X-Hackura-Mirror",String.valueOf(mirror)); }
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out=conn.getOutputStream()){out.write(bytes);}
            }
            return conn.getResponseCode();
        } finally {conn.disconnect();}
    }
    /** One tap: this phone makes its own random ID, which is all the service ever knows about it. */
    static void enroll(Context ctx,boolean files,String name,Runnable done){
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
                            .putBoolean("fresh",true).putBoolean("stop",false).putBoolean("detailV2",true).putBoolean("filesV1",files).putBoolean("filesAsked",true)
                            .putString("name",cleanName(name)).putBoolean("nameSent",false).putBoolean("consentV1",true).commit()) throw new IllegalStateException();
                    cached=token;
                    pending="";
                    nextUpload=nextPoll=lastAck=0;
                    message="";
                }
                saveCode(c,token);
                syncName(c);
            } catch(Exception e){message="Could not turn on sharing. Check internet and try again.";}
            finally { done.run(); }
        });
    }
    static synchronized void stop(Context ctx,boolean erase,Runnable done){
        Context c=ctx.getApplicationContext();
        if (erasing) return;
        generation++;
        pending=logOffered=logDone="";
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
        if (enabled(c) && files(c)) {
            if (!logDone.isEmpty()) { String n=logDone; logDone=""; return logCommand(n,true); }
            if (!logOffered.isEmpty() && now>=logWait) { String n=logOffered; logOffered=""; logWait=now+300000L; return logCommand(n,false); }
        }
        if (now<nextPoll || (!enabled(c) && !prefs(c).getBoolean("stop",false))) return null;
        nextPoll=now+60000L;
        return !enabled(c) ? "{\"op\":\"community_stop\"}"
            : "{\"op\":\"community_record\",\"fresh\":"+prefs(c).getBoolean("fresh",false)
                +(detailed(c)?",\"schema\":2":"")+(files(c) && !code(c).isEmpty()?",\"logs\":\""+code(c)+"\"":"")+",\"revision\":"+JSONObject.quote(prefs(c).getString("revision",""))+"}";
    }
    private static String logCommand(String name,boolean done) {
        return "{\"op\":\"community_log\",\"name\":\""+name+"\""+(done?",\"done\":true":"")+"}";
    }
    private static boolean myLog(Context c,String name) {
        java.util.regex.Matcher m=LOG_NAME.matcher(name);
        return m.matches() && m.group(2).equals(code(c));
    }
    /** The car keeps the recording until the service has it, so nothing is stored on the phone. */
    private static void sendLog(Context c,String name,int mirror,byte[] gz,int id) {
        int status=0;
        try {
            java.util.regex.Matcher m=LOG_NAME.matcher(name);
            if (m.matches() && enabled(c) && files(c) && id==generation) status=request("log","POST",credentials(c),gz,m.group(1),mirror);
        } catch(Exception ignored){}
        synchronized(CommunityClient.class) {
            if (id!=generation) return;
            long now=SystemClock.elapsedRealtime();
            // Saved, already there, or a file the service will never take: the car can move on to the next one.
            if (status==204 || status==409 || status==400 || status==413) { logDone=name; logWait=0; }
            else logWait=now+(status==507?3600000L:600000L);
        }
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
            if ("community_log".equals(op)) {
                String name=msg.optString("name","");
                byte[] gz=Base64.decode(msg.optString("data",""),Base64.DEFAULT);
                int mirror=msg.optInt("mirror",0), id=generation;
                if (files(c) && myLog(c,name) && gz.length>20 && (gz[0]&0xff)==0x1f && (gz[1]&0xff)==0x8b) IO.execute(()->sendLog(c,name,mirror,gz,id));
                return;
            }
            if (!"community_result".equals(op)) return;
            String offered=msg.optString("log","");
            logOffered=files(c) && myLog(c,offered) ? offered : "";
            String text=msg.getString("text");
            prefs(c).edit().remove("fresh").apply();
            if ("unavailable".equals(text)) {message="Vehicle could not start recording";return;}
            lastAck=SystemClock.elapsedRealtime();
            if ("recording".equals(text)) {message="Recording · Waiting for the first sample";return;}
            String clean=numericOnly(new JSONObject(text),detailed(c));
            if (detailed(c)) clean=withSetup(clean,setup(c));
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
    private static final String[] DETAIL={"samples","cpuavg","own","aa","wifi","video","split","map","fps"};
    private static String numericOnly(JSONObject raw,boolean detail) throws Exception {
        JSONObject out=new JSONObject();
        boolean second=raw.getInt("v")==2;
        if (second && !detail || raw.length()!=KEYS.length+(second?DETAIL.length:0)) throw new IllegalArgumentException();
        java.util.List<String> keys=new java.util.ArrayList<>(java.util.Arrays.asList(KEYS));
        if (second) keys.addAll(java.util.Arrays.asList(DETAIL));
        for (String k:keys) {
            Object x=raw.get(k);
            if (!(x instanceof Integer) || (Integer)x<0 || (Integer)x>65535) throw new IllegalArgumentException();
            out.put(k,x);
        }
        if (second) out.put("late",Math.min(65535,late.getAndSet(0)));
        return out.toString();
    }
    /** Phone side of the detail: welcome car model, how Android Auto and the car reach the phone, Bluetooth sound. Numbers only. */
    private static String withSetup(String clean,int[] s) throws Exception {
        JSONObject o=new JSONObject(clean);
        if (o.getInt("v")!=2) return clean;
        // 1 cable, 2 adapter, 3 built-in wireless. The car sees cable and adapter alike; the phone knows if it is the one plugged in.
        int link=o.getInt("wifi")>0 ? 3 : o.getInt("aa")==0 ? 0 : s[1]==1 ? 1 : 2;
        o.put("model",s[0]); o.put("link",link); o.put("net",s[2]); o.put("bt",s[3]);
        return o.toString();
    }
    private static int[] setup(Context c) {
        int model=0,usb=0,net=0,bt=0;
        try { String car=AppCatalog.load(c).welcomeCar; model=car.startsWith("rdx")?1:car.startsWith("tlx")?2:0; } catch(Exception ignored){}
        try {
            android.content.Intent u=c.registerReceiver(null,new android.content.IntentFilter("android.hardware.usb.action.USB_STATE"));
            if (u!=null && u.getBooleanExtra("connected",false) && u.getBooleanExtra("accessory",false)) usb=1;
        } catch(Exception ignored){}
        try { net=CastService.carNetwork(c); } catch(Exception ignored){}
        try {
            android.media.AudioManager am=(android.media.AudioManager)c.getSystemService(Context.AUDIO_SERVICE);
            for (android.media.AudioDeviceInfo d:am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS))
                if (d.getType()==android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) bt=1;
        } catch(Exception ignored){}
        return new int[]{model,usb,net,bt};
    }
    private static String merge(String old,String fresh) throws Exception {
        if (old.isEmpty()) return fresh;
        JSONObject a=new JSONObject(old), b=new JSONObject(fresh);
        if (a.getInt("mirror")!=b.getInt("mirror") || a.getInt("v")!=b.getInt("v")) return fresh;
        for(int i=2;i<KEYS.length;i++){
            String k=KEYS[i]; int x=a.getInt(k),y=b.getInt(k);
            b.put(k,i==3?Math.min(x,y):i<6?Math.max(x,y):Math.min(65535,x+y));
        }
        if (b.getInt("v")==2) {
            int m=a.getInt("samples"),n=b.getInt("samples");
            for (String k:new String[]{"cpuavg","own"})
                b.put(k,Math.round(((float)a.getInt(k)*m+(float)b.getInt(k)*n)/Math.max(1,m+n)));
            for (String k:new String[]{"samples","aa","wifi","video","split","map","late"})
                b.put(k,Math.min(65535,a.getInt(k)+b.getInt(k)));
        }
        return b.toString();
    }
    private static void upload(Context c,String payload,int id) {
        int status=0;
        try {
            String token=credentials(c);
            if (code(c).isEmpty()) saveCode(c,token);
            syncName(c);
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
