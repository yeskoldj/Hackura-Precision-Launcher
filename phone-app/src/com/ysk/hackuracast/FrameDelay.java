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

    static final class Packet {
        final long due; final int type; final byte[] data;
        Packet(long due, int type, byte[] data) { this.due = due; this.type = type; this.data = data; }
    }

    private final ArrayDeque<Packet> queue = new ArrayDeque<Packet>();

    void add(long now, int delayMs, int type, byte[] data) {
        queue.add(new Packet(now + Math.max(0, Math.min(MAX_MS, delayMs)), type, data));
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
