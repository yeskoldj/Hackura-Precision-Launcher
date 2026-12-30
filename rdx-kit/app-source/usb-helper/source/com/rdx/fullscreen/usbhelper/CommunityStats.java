package com.rdx.fullscreen.usbhelper;

/** In-memory window. No log lines, coordinates, names, network addresses or timestamps. */
final class CommunityStats {
    static final String[] EVENTS={"CRASH","VIDEO_FREEZE","WIFI_STALL","AUDIO_UNDERRUN",
        "CPU_RAM_PRESSURE","RECONNECT_LOOP","START","END","USB","TIMEOUT"};
    private static final String[] NAMES={"crash","freeze","stall","audio","pressure","loops","starts","ends","usb","timeout"};
    private final int[] counts=new int[EVENTS.length];
    private int cpu=-1, available, total, heap, drops, retrans;
    private long firstStart;
    private int recent;
    synchronized void event(String type) {
        for (int i=0;i<EVENTS.length;i++) if (EVENTS[i].equals(type)) {
            if (counts[i]<65535) counts[i]++;
            return;
        }
    }
    synchronized boolean start(long now) {
        event("START");
        if (recent==0 || now-firstStart>90000L) { firstStart=now; recent=0; }
        if (++recent<3) return false;
        recent=0;
        return true;
    }
    synchronized void sample(int pct,long avail,long ram,long used,long lost,long retries) {
        if (pct<0 || pct>100 || ram<=0 || avail<0 || avail>ram || used>ram) return;
        cpu=Math.max(cpu,pct);
        available=total==0 ? (int)avail : Math.min(available,(int)avail);
        total=(int)ram;
        heap=Math.max(heap,(int)used);
        drops=(int)Math.min(65535,drops+Math.max(0L,lost));
        retrans=(int)Math.min(65535,retrans+Math.max(0L,retries));
    }
    synchronized String take(int mirror) {
        if (cpu<0) return "";
        StringBuilder s=new StringBuilder("{\"v\":1,\"mirror\":").append(mirror);
        s.append(",\"cpu\":").append(cpu).append(",\"available\":").append(available)
         .append(",\"total\":").append(total).append(",\"heap\":").append(heap)
         .append(",\"drops\":").append(drops).append(",\"retrans\":").append(retrans);
        for (int i=0;i<counts.length;i++) {
            s.append(",\"").append(NAMES[i]).append("\":").append(counts[i]);
            counts[i]=0;
        }
        cpu=-1; total=heap=drops=retrans=0;
        return s.append('}').toString();
    }
}
