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
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("community_v1",Context.MODE_PRIVATE);
    }
    static boolean active() { return SystemClock.elapsedRealtime()<until; }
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
    private static void end() { until=0; stats=null; owner=null; }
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
        until=SystemClock.elapsedRealtime()+LEASE_MS;
        String result;
        if (!DiagRecorder.isRunning()) DiagRecorder.start(c,"community");
        if (!DiagRecorder.isRunning()) {
            end(); result="unavailable";
        } else {
            result=stats.take(DiagRecorder.vehicleVersion(c),request.optInt("schema",1));
            if (result.isEmpty()) result="recording";
        }
        return reply("community_result").put("text",result).toString();
    }
}
