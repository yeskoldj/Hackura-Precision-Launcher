package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import org.json.JSONObject;

/** A renewable, process-local recording lease. Never persist the user's manual recording
 * switch as enabled for a community session. Stopping the phone cannot strand recording. */
final class CommunityVehicle {
    private static final long LEASE_MS=150000L;
    private static volatile long until;
    private static Object owner;
    private static volatile CommunityStats stats;
    /** Reporter code of the phone that accepted sending recordings, or "". */
    private static volatile String share="";
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("community_v1",Context.MODE_PRIVATE);
    }
    static boolean active() { return SystemClock.elapsedRealtime()<until; }
    static String shareCode() { return active()?share:""; }
    static CommunityStats current() { return active()?stats:null; }
    static void event(String type) {
        CommunityStats s=current();
        if (s!=null) s.event(type);
    }
    /** Turned off in the car: stays off until the person turns sharing on again from the phone. */
    static synchronized void decline(Context c) {
        end();
        prefs(c).edit().putBoolean("off",true).putString("revision", java.util.UUID.randomUUID().toString()).commit();
    }
    private static void end() { until=0; stats=null; owner=null; share=""; }
    static synchronized void expire(Context c) {
        if (stats!=null && !active()) {
            end();
            if (!AppSettings.feature(c,AppSettings.CONTINUOUS_DIAG_REC)) DiagRecorder.stop("phone-gone");
        }
    }
    private static JSONObject reply(String op) throws Exception {return new JSONObject().put("op",op);}
    static synchronized String handle(final AaOverlayService c,JSONObject request,Object session) throws Exception {
        String op=request.optString("op");
        if ("community_stop".equals(op)) {
            end();
            if (!AppSettings.feature(c,AppSettings.CONTINUOUS_DIAG_REC)) DiagRecorder.stop("community-off");
            return reply("community_stopped").toString();
        }
        if (!"community_record".equals(op)) return reply("community_unknown").toString();
        SharedPreferences state=prefs(c);
        if (state.getBoolean("off",false)) {
            // Only an explicit enable AFTER learning of this particular refusal can supersede it.
            String revision=state.getString("revision","");
            if (revision.isEmpty()) {
                revision=java.util.UUID.randomUUID().toString();
                state.edit().putString("revision",revision).commit();
            }
            if (!request.optBoolean("fresh",false) || !revision.equals(request.optString("revision")))
                return reply("community_declined").put("revision",revision).toString();
            state.edit().putBoolean("off",false).commit();
        }
        expire(c);
        if (stats==null || owner!=session) {
            stats=new CommunityStats();
            owner=session;
        }
        String code=request.optString("logs","");
        share=code.matches("[0-9A-F]{6}")?code:"";
        until=SystemClock.elapsedRealtime()+LEASE_MS;
        String result;
        boolean files=AppSettings.feature(c,AppSettings.CONTINUOUS_DIAG_REC) || !share.isEmpty();
        if (DiagRecorder.isRunning() && DiagRecorder.countsOnly()==files) DiagRecorder.stop("community-mode");
        if (!DiagRecorder.isRunning()) DiagRecorder.start(c,"community");
        if (!DiagRecorder.isRunning() && !share.isEmpty()) { share=""; DiagRecorder.start(c,"community"); } // no storage: numbers only
        if (!DiagRecorder.isRunning()) {
            end(); result="unavailable";
        } else {
            result=stats.take(DiagRecorder.vehicleVersion(c),request.optInt("schema",1));
            if (result.isEmpty()) result="recording";
        }
        JSONObject out=reply("community_result").put("text",result);
        String next=share.isEmpty()?"":DiagShare.next(DiagRecorder.storageDir(c),share);
        if (!next.isEmpty()) out.put("log",next);
        return out.toString();
    }
    /** One finished recording for the phone that accepted it. Runs outside the lock: packing takes a few seconds. */
    static String log(Context c,JSONObject request,Object session) throws Exception {
        String code, name=request.optString("name","");
        synchronized (CommunityVehicle.class) { code=owner==session?shareCode():""; }
        if (code.isEmpty()) return reply("community_unknown").toString();
        java.io.File dir=DiagRecorder.storageDir(c);
        if (request.optBoolean("done",false)) {
            DiagShare.delivered(dir,name,code);
            return reply("community_log_kept").toString();
        }
        int version=DiagRecorder.vehicleVersion(c);
        byte[] gz=DiagShare.pack(dir,name,code,"# mirror"+version,5L);
        if (gz==null) return reply("community_unknown").toString();
        return reply("community_log").put("name",name).put("mirror",version)
            .put("data",android.util.Base64.encodeToString(gz,android.util.Base64.NO_WRAP)).toString();
    }
}
