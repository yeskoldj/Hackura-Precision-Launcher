package com.rdx.fullscreen.usbhelper;

/** One photo, one connected client, one driver. All times are monotonic. */
final class WallpaperGrant {
    static final int LIMIT=1536*1024;
    private Object peer;
    private int driver;
    private long until;

    synchronized void allow(Object client,int profile,long now) {
        if(client==null || profile<0 || profile>2) throw new IllegalArgumentException();
        peer=client;
        driver=profile;
        until=now+120000L;
    }
    synchronized int take(Object client,int length,long now) {
        if(client==null || client!=peer) return -1;
        peer=null;
        return now<until && length>0 && length<=LIMIT ? driver : -1;
    }
    synchronized void clear() { peer=null; }
}
