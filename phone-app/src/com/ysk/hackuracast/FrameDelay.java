package com.ysk.hackuracast;

import java.util.ArrayDeque;

/**
 * Holds encoded video back a fixed time so the picture lands together with the car's sound,
 * which travels by Bluetooth / Android Auto and arrives later. Keeps the order of the packets.
 * Used by one thread (the encoder pump).
 */
final class FrameDelay {
    static final int MAX_MS = 1500;
    /** Measured in an Acura RDX with a wireless Android Auto adapter; the phone app lets the driver change it. */
    static final int DEFAULT_MS = 180;

    /** Later than this and the picture jumps to the newest moment instead of playing everything it owes. */
    static final int LATE_MS = 400;

    static final class Packet {
        final long due; final int type; final boolean video, key; final byte[] data;
        Packet(long due, int type, boolean video, boolean key, byte[] data) {
            this.due = due; this.type = type; this.video = video; this.key = key; this.data = data;
        }
    }

    private final ArrayDeque<Packet> queue = new ArrayDeque<Packet>();
    private boolean needsKey;
    /** Times late pictures were skipped; the owner reads it and sets it back to 0. */
    int jumps;

    void add(long now, int delayMs, int type, boolean video, boolean key, byte[] data) {
        if (needsKey && video) {
            if (!key) return; // it builds on a picture the car never got
            needsKey = false;
        }
        queue.add(new Packet(now + Math.max(0, Math.min(MAX_MS, delayMs)), type, video, key, data));
    }

    /** Drops overdue pictures up to the newest complete one. True when the encoder must make a complete one now. */
    boolean catchUp(long now) {
        Packet head = queue.peek();
        if (needsKey || head == null || now - head.due < LATE_MS) return false;
        Packet newest = null;
        for (Packet p : queue) if (p.video && p.key) newest = p;
        boolean skipped = false;
        for (java.util.Iterator<Packet> it = queue.iterator(); it.hasNext(); ) {
            Packet p = it.next();
            if (p == newest) break;
            if (p.video) { it.remove(); skipped = true; }
        }
        needsKey = newest == null;
        if (skipped) jumps++;
        return needsKey;
    }

    /** Next packet whose time has come, or null. */
    Packet poll(long now) {
        Packet head = queue.peek();
        return head == null || head.due > now ? null : queue.poll();
    }

    /** How long the encoder may be waited for without sending a held packet late, in microseconds. */
    long waitUs(long now) {
        Packet head = queue.peek();
        return head == null ? 25000L : Math.max(0L, Math.min(25L, head.due - now)) * 1000L;
    }
}
