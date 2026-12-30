package com.ysk.hackura.communityprobe;
public final class Probe extends android.app.Instrumentation {
    @Override public void onCreate(android.os.Bundle args){ start(); }
    @Override public void onStart(){
        android.os.Bundle b=new android.os.Bundle();
        try {
            com.rdx.fullscreen.usbhelper.DeviceCheck.main(new String[0]);
            b.putString("result","COMMUNITY_AND_MID_PASS");
            finish(-1,b);
        } catch(Throwable t) {
            b.putString("result",android.util.Log.getStackTraceString(t));
            finish(0,b);
        }
    }
}
