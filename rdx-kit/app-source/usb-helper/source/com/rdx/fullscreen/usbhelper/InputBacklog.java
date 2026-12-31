package com.rdx.fullscreen.usbhelper;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;

/**
 * Bounded hand-off of touch and key events from the UI thread to the sending thread. The UI thread
 * never blocks. When it is full a queued MOVE goes first. If only presses and releases are left, the
 * backlog is discarded as a whole: everything the phone has already seen pressed is released, and the
 * rest of a discarded gesture is ignored until its next press. A key or finger can never stay stuck.
 */
final class InputBacklog {
    static final int KEY = 0, TOUCHPAD = 1, TOUCHSCREEN = 2, KEYLONG = 3;
    private static final int DOWN = 0, UP = 1, MOVE = 2; // MotionEvent action codes

    static final class Msg {
        int type; int code; boolean down; int action; int x; int y; long time;
        boolean isMove() { return (type == TOUCHPAD || type == TOUCHSCREEN) && action == MOVE; }
        boolean isPress() { return type == KEY ? down : type != KEYLONG && action == DOWN; }
        boolean isRelease() { return type == KEY ? !down : type != KEYLONG && action == UP; }
        /** Identifies the key or touch surface; -1 for an event with no press/release pair. */
        int control() { return type == KEY ? 16 + code : type == KEYLONG ? -1 : type; }
        Msg release(long at) {
            Msg m = new Msg();
            m.type = type; m.code = code; m.down = false; m.action = UP; m.x = x; m.y = y; m.time = at;
            return m;
        }
    }

    private final int capacity;
    private final ArrayDeque<Msg> queue = new ArrayDeque<Msg>();
    /** Pressed as the user sees it. */
    private final HashSet<Integer> held = new HashSet<Integer>();
    /** Pressed as the phone sees it, with the last position sent. */
    private final LinkedHashMap<Integer, Msg> sent = new LinkedHashMap<Integer, Msg>();
    /** Held when a backlog was discarded: ignored until pressed again. */
    private final HashSet<Integer> ignored = new HashSet<Integer>();
    private int droppedMoves, resets;

    InputBacklog(int capacity) { this.capacity = capacity; }

    /** Never blocks. False when the event was not queued. */
    synchronized boolean offer(Msg m) {
        Integer control = m.control();
        if (m.isPress()) { held.add(control); ignored.remove(control); }
        else if (ignored.contains(control)) {
            if (m.isRelease()) { held.remove(control); ignored.remove(control); }
            return false;
        } else if (m.isRelease()) held.remove(control);

        if (queue.size() >= capacity && !dropOldestMove()) {
            if (m.isMove()) { droppedMoves++; return false; }
            discard(m.time);
            ignored.addAll(held);
            if (m.isPress()) ignored.remove(control);
            else if (m.isRelease()) { notifyAll(); return false; } // discard() already released it
        }
        queue.add(m);
        notifyAll();
        return true;
    }

    private boolean dropOldestMove() {
        for (Iterator<Msg> it = queue.iterator(); it.hasNext(); )
            if (it.next().isMove()) { it.remove(); droppedMoves++; return true; }
        return false;
    }

    private void discard(long at) {
        resets++;
        queue.clear();
        for (Msg last : sent.values()) queue.add(last.release(at));
    }

    /** Waits up to timeoutMs; null when nothing arrived. */
    synchronized Msg poll(long timeoutMs) throws InterruptedException {
        long end = System.nanoTime() + timeoutMs * 1000000L;
        while (queue.isEmpty()) {
            long left = (end - System.nanoTime()) / 1000000L;
            if (left <= 0) return null;
            wait(left);
        }
        Msg m = queue.poll();
        Integer control = m.control();
        if (m.isPress() || (m.isMove() && sent.containsKey(control))) sent.put(control, m);
        else if (m.isRelease()) sent.remove(control);
        return m;
    }

    synchronized void clear() {
        queue.clear(); held.clear(); sent.clear(); ignored.clear();
        droppedMoves = 0; resets = 0;
    }

    synchronized String summary() { return "moves dropped=" + droppedMoves + " backlog resets=" + resets; }
}
