package com.rdx.fullscreen.usbhelper;

/** In-memory window. No log lines, coordinates, names, network addresses or timestamps. */
final class CommunityStats {
    static final String[] EVENTS={"CRASH","VIDEO_FREEZE","WIFI_STALL","AUDIO_UNDERRUN",
        "CPU_RAM_PRESSURE","RECONNECT_LOOP","START","END","USB","TIMEOUT"};
    private static final String[] NAMES={"crash","freeze","stall","audio","pressure","loops","starts","ends","usb","timeout"};
    private final int[] counts=new int[EVENTS.length];
    private int cpu=-1, available, total, heap, drops, retrans;
    /** Detail the person agreed to share: how long each part was in use, never which app, song or place. */
    private int samples, cpuSum, ownSum, ownCount, aa, wifi, video, split, map, fps=60;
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
    /** Once per accepted sample: our own share of the CPU and what was running at that moment. */
    synchronized void detail(int pct,int own,boolean aaOn,boolean wifiOn,boolean videoOn,boolean splitOn,boolean mapOn,int videoFps) {
        if (pct<0 || pct>100 || samples>=65535) return;
        samples++; cpuSum+=pct;
        if (own>=0 && own<=100) { ownSum+=own; ownCount++; }
        if (aaOn) aa++;
        if (wifiOn) wifi++;
        if (videoOn) video++;
        if (splitOn) split++;
        if (mapOn) map++;
        fps=videoFps==30 ? 30 : 60;
    }
    synchronized String take(int mirror) { return take(mirror,1); }
    /** Schema 2 only when the phone asked for it: an older phone app refuses fields it does not know. */
    synchronized String take(int mirror,int schema) {
        if (cpu<0) return "";
        StringBuilder s=new StringBuilder("{\"v\":").append(schema>=2 && samples>0 ? 2 : 1).append(",\"mirror\":").append(mirror);
        s.append(",\"cpu\":").append(cpu).append(",\"available\":").append(available)
         .append(",\"total\":").append(total).append(",\"heap\":").append(heap)
         .append(",\"drops\":").append(drops).append(",\"retrans\":").append(retrans);
        for (int i=0;i<counts.length;i++) {
            s.append(",\"").append(NAMES[i]).append("\":").append(counts[i]);
            counts[i]=0;
        }
        if (schema>=2 && samples>0) s.append(",\"samples\":").append(samples).append(",\"cpuavg\":").append(Math.round((float)cpuSum/samples))
            .append(",\"own\":").append(ownCount==0 ? 0 : Math.round((float)ownSum/ownCount)).append(",\"aa\":").append(aa)
            .append(",\"wifi\":").append(wifi).append(",\"video\":").append(video).append(",\"split\":").append(split)
            .append(",\"map\":").append(map).append(",\"fps\":").append(fps);
        cpu=-1; total=heap=drops=retrans=0;
        samples=cpuSum=ownSum=ownCount=aa=wifi=video=split=map=0;
        return s.append('}').toString();
    }
}
