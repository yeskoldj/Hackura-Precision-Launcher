package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import org.json.JSONObject;

/** A renewable, process-local recording lease. Never persist the user's manual recording
 * switch as enabled for a community session. Stopping the phone cannot strand recording. */
final class CommunityVehicle {
    private static final long LEASE_MS=150000L;
    private static String pending="", nonce="";
    private static long pairUntil, challengeUntil;
    private static volatile long until;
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
    static synchronized void forget(Context c) {
        pending=nonce="";
        until=pairUntil=challengeUntil=0;
        stats=null;
        prefs(c).edit().clear().commit();
    }
    static synchronized void expire(Context c) {
        if (stats!=null && !active()) {
            stats=null;
            if (!AppSettings.feature(c,AppSettings.CONTINUOUS_DIAG_REC)) DiagRecorder.stop("phone-gone");
        }
    }
    private static JSONObject reply(String op) throws Exception {return new JSONObject().put("op",op);}
    static synchronized String handle(final AaOverlayService c,JSONObject request) throws Exception {
        long now=SystemClock.elapsedRealtime();
        String op=request.getString("op");
        if ("community_pair".equals(op)) {
            if (active()) return reply("community_busy").toString();
            if (now>=pairUntil) {
                pending=CommunityWire.random();
                pairUntil=now+120000L;
                c.displayCommunityCode(pending);
            }
            return reply("community_pairing").toString();
        }
        if ("community_hello".equals(op)) {
            if (now>=challengeUntil || nonce.isEmpty()) {
                nonce=CommunityWire.random();
                challengeUntil=now+30000L;
            }
            return reply("community_challenge").put("challenge",nonce).toString();
        }
        if (!"community_request".equals(op) || nonce.isEmpty() || now>=challengeUntil)
            return reply("community_retry").toString();
        String key=prefs(c).getString("key","");
        String purpose="request/"+nonce;
        String cmd;
        try { cmd=CommunityWire.open(key,purpose,request.getString("box")); }
        catch (Exception bad) {
            if (now>=pairUntil || pending.isEmpty() || active()) return reply("community_unpaired").toString();
            key=pending;
            cmd=CommunityWire.open(key,purpose,request.getString("box"));
            if (!"record".equals(cmd) || !prefs(c).edit().putString("key",key).commit())
                return reply("community_unpaired").toString();
        }
        String id=nonce;
        nonce=pending="";
        pairUntil=0;
        String result;
        if ("stop".equals(cmd)) {
            forget(c);
            if (!AppSettings.feature(c,AppSettings.CONTINUOUS_DIAG_REC)) DiagRecorder.stop("community-off");
            result="stopped";
        } else if ("record".equals(cmd)) {
            expire(c);
            if (stats==null) stats=new CommunityStats();
            until=now+LEASE_MS;
            if (!DiagRecorder.isRunning()) DiagRecorder.start(c,"community");
            if (!DiagRecorder.isRunning()) {
                until=0; stats=null; result="unavailable";
            } else {
                int version=DiagRecorder.vehicleVersion(c);
                result=stats.take(version);
                if (result.isEmpty()) result="recording";
            }
        } else return reply("community_retry").toString();
        return reply("community_result").put("box",CommunityWire.seal(key,"result/"+id,result)).toString();
    }
}
