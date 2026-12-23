package com.rdx.fullscreen.usbhelper;

import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;
import java.lang.reflect.Method;

/**
 * Reads the head unit's day/night display mode with the same read-only binder call stock
 * HondaLCDManager.getLCDMode() makes ("lcd_service", transaction 6), and reports changes.
 * Never calls a setter.
 *
 * <p>T394: the service may not be registered yet the moment a session comes up (seen on wireless
 * starts, where our session can race ahead of lcd_service). The watcher therefore keeps trying to
 * acquire the binder on the poll interval instead of giving up for the whole session; it also
 * re-acquires if reads keep failing (the service restarted). Before T394 a single failed lookup
 * ended the watcher, which pinned Android Auto to the start-up day-mode default until a reconnect.
 */
final class NightModeWatcher {
    /** Returns true when the value was delivered; false is retried on the next poll. */
    interface Listener { boolean onNightMode(boolean night); }

    static final String SERVICE = "lcd_service";
    static final String DESCRIPTOR = "com.honda.auto.lcd.IHondaLCDManagerService";
    static final int TRANSACTION_GET_LCD_MODE = 6;
    static final int DAY = 0, NIGHT = 1, SCREEN_OFF = 2;
    private static final long POLL_MS = 5000;
    /** After this many reads in a row fail, drop the binder and look the service up again (it may have restarted). */
    static final int REACQUIRE_AFTER_FAILS = 3;
    private static final String TAG = "RDX.NIGHT";

    private final Listener listener;
    private volatile boolean running;
    private Thread thread;
    /** Last reported value: -1 none yet. SCREEN_OFF keeps the previous day/night value. */
    private int reported = -1;

    NightModeWatcher(Listener listener) { this.listener = listener; }

    /** Maps an LCD mode ordinal to the value to report, or -1 to report nothing. */
    static int nightValue(int ordinal, int previous) {
        if (ordinal == DAY) return 0;
        if (ordinal == NIGHT) return 1;
        return previous >= 0 ? previous : -1;
    }

    /**
     * Pure, host-tested: does the watcher need to (re)acquire the lcd_service binder before the next read?
     * True when it has none yet — so a service that was not ready at session start is retried, never given
     * up on — or when this many reads in a row have failed, so a restarted service is picked up again.
     */
    static boolean shouldAcquire(boolean haveBinder, int consecutiveReadFails) {
        return !haveBinder || consecutiveReadFails >= REACQUIRE_AFTER_FAILS;
    }

    synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() { public void run() { loop(); } }, "RDX-night");
        thread.start();
    }

    /** Returns true when the polling thread has ended. Reports after stop are refused by SensorSource. */
    boolean stop() {
        Thread t;
        synchronized (this) { running = false; t = thread; thread = null; }
        if (t != null) {
            t.interrupt();
            try { t.join(1000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            if (t.isAlive()) { Log.w(TAG, "NIGHT_MODE_THREAD_STILL_RUNNING"); return false; }
        }
        return true;
    }

    private void loop() {
        IBinder binder = null;
        int readFails = 0;
        boolean everWatched = false;
        boolean warnedUnavailable = false;
        while (running) {
            if (shouldAcquire(binder != null, readFails)) {
                binder = lookup();
                readFails = 0;
                if (binder == null) {
                    // lcd_service not ready yet (common right at a wireless session start): keep trying, never give up.
                    if (!warnedUnavailable) { Log.w(TAG, "NIGHT_MODE_UNAVAILABLE service=" + SERVICE + " (retrying every " + (POLL_MS / 1000) + " s)"); warnedUnavailable = true; }
                    if (!sleepPoll()) return;
                    continue;
                }
                Log.i(TAG, (everWatched ? "NIGHT_MODE_REWATCHING" : "NIGHT_MODE_WATCHING") + " service=" + SERVICE);
                everWatched = true;
            }
            int ordinal = read(binder);
            if (!running) return; // stop() may have timed out while the binder read was in flight
            if (ordinal < 0) {
                readFails++;
                if (shouldAcquire(true, readFails)) { binder = null; Log.w(TAG, "NIGHT_MODE_REACQUIRE after " + readFails + " read failures"); }
            } else {
                readFails = 0;
                int value = nightValue(ordinal, reported);
                if (value >= 0 && value != reported) {
                    boolean delivered = listener.onNightMode(value == 1);
                    Log.i(TAG, "NIGHT_MODE_REPORT night=" + (value == 1) + " lcdMode=" + ordinal + " delivered=" + delivered);
                    if (delivered) reported = value;
                }
            }
            if (!sleepPoll()) return;
        }
    }

    /** Sleeps one poll interval; returns false if interrupted (stop requested) so the loop ends. */
    private static boolean sleepPoll() {
        try { Thread.sleep(POLL_MS); return true; } catch (InterruptedException e) { return false; }
    }

    private static IBinder lookup() {
        try {
            Method get = Class.forName("android.os.ServiceManager").getMethod("getService", String.class);
            return (IBinder) get.invoke(null, SERVICE);
        } catch (Exception e) {
            Log.w(TAG, "NIGHT_MODE_LOOKUP_FAILED " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static int read(IBinder binder) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            binder.transact(TRANSACTION_GET_LCD_MODE, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } catch (Exception e) {
            Log.w(TAG, "NIGHT_MODE_READ_FAILED " + e.getClass().getSimpleName());
            return -1;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
