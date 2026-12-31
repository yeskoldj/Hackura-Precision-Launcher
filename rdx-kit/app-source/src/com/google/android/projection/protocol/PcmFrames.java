package com.google.android.projection.protocol;
public final class PcmFrames {
    private PcmFrames() {}
    public interface Writer { int write(byte[] data,int offset,int count); }
    public static byte[] copy(byte[] data,int channels) {
        if (data==null || channels<1 || channels>2 || data.length==0 || data.length>65536
                || data.length%(channels*2)!=0) throw new IllegalArgumentException("Invalid PCM16 frame");
        return data.clone();
    }
    public static boolean write(Writer writer,byte[] data) {
        int offset=0;
        while(offset<data.length) {
            int count=writer.write(data,offset,data.length-offset);
            if(count<=0 || count>data.length-offset) return false;
            offset+=count;
        }
        return true;
    }
    /** Shortest silence worth reporting, and the longest gap between two checks that still counts as playing. */
    static final long GAP_MIN_MS = 80L, GAP_WINDOW_MS = 3000L;
    /** Pure, host-tested: milliseconds of silence between two checks of the playback head; 0 when none or not comparable. */
    public static long lostMs(long wallMs, long playedMs) {
        long lost = wallMs - playedMs;
        return wallMs <= 0 || wallMs > GAP_WINDOW_MS || playedMs < 0 || lost < GAP_MIN_MS ? 0 : lost;
    }
}
