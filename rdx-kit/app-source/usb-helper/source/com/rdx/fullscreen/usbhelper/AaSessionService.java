package com.rdx.fullscreen.usbhelper;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import com.google.android.projection.protocol.AudioSink;
import com.google.android.projection.protocol.AudioSource;
import com.google.android.projection.protocol.GalReceiver;
import com.google.android.projection.protocol.InputSource;
import com.google.android.projection.protocol.SensorSource;
import com.google.android.projection.protocol.VideoSink;
import com.google.android.projection.common.BufferPool;
import com.rdx.fullscreen.projection.VideoDecoder;
import com.rdx.fullscreen.projection.UsbBulkTransport;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AA session coordinator. Wires:
 *   UsbHelperService (USB permission) → AaOverlayService (Surface + touch)
 *   → GalReceiver + VideoSink + InputSource + VideoDecoder + UsbBulkTransport
 *
 * Lifecycle: phone plugs in → USB permission → overlay → Surface ready →
 *   protocol init → transport threads → video plays → phone unplugs → cleanup
 */
public final class AaSessionService extends Service
        implements GalReceiver.Listener, VideoSink.Listener, VideoDecoder.Listener,
                   AaOverlayService.SurfaceReadyListener, AaOverlayService.TouchListener {

    private static final String TAG = "RDX.SESSION";
    private static final int DPI = 229;

    private Handler handler;
    private UsbManager usbManager;

    // Protocol stack
    private GalReceiver receiver;
    private VideoSink videoSink;
    private InputSource inputSource;
    private AudioSink audioSinkMedia, audioSinkGuidance;
    private AudioSource audioSource;
    private SensorSource sensorSource;
    private NightModeWatcher nightModeWatcher;
    private GpsForwarder gpsForwarder;
    private VideoDecoder decoder;
    private Pipe transport;

    /** T200: the byte pipe the AA protocol runs over: USB (normal) or TCP (Wi-Fi, phone head-unit server). */
    interface Pipe {
        void readFully(byte[] b, int off, int len) throws IOException;
        void write(byte[] b, int len) throws IOException;
        void close();
    }
    private static Pipe usbPipe(final UsbBulkTransport t) {
        return new Pipe() {
            public void readFully(byte[] b, int off, int len) throws IOException { t.readFully(b, off, len); }
            public void write(byte[] b, int len) throws IOException { t.write(b, len); }
            public void close() { t.close(); }
        };
    }
    private static Pipe tcpPipe(final java.net.Socket s) throws IOException {
        // T350 Wi-Fi disconnect protection: a dropped phone (walked away / out of range) leaves this TCP read
        // blocked forever with no error, so AA shows a frozen picture. A socket read timeout makes the reader throw
        // instead, so the normal end-of-session teardown runs and Honda's screen returns. The timeout applies to each
        // underlying read(): any read that returns data starts a fresh window, so a slow-but-alive link that keeps
        // delivering bytes never trips (the car pings ~1/s). Only a single read with no data for the whole window
        // trips it. The worst recovered stall in the car logs was a ~10.9 s whole-body read, so 20 s clears it with
        // margin — see InputEvents.LINK_DEAD_MS.
        s.setSoTimeout((int) InputEvents.LINK_DEAD_MS);
        final java.io.InputStream in = s.getInputStream();
        final java.io.OutputStream out = s.getOutputStream();
        return new Pipe() {
            public void readFully(byte[] b, int off, int len) throws IOException {
                int got = 0;
                while (got < len) { int r = in.read(b, off + got, len - got); if (r < 0) throw new IOException("TCP closed"); got += r; }
            }
            public void write(byte[] b, int len) throws IOException { synchronized (out) { out.write(b, 0, len); out.flush(); } }
            public void close() { try { s.close(); } catch (IOException ignored) { } }
        };
    }

    // --- T200: AA over Wi-Fi to the phone's "head unit server" (AA developer settings, port 5277) ---
    static final String ACTION_START_TCP = "aa.session.START_TCP";
    static final int PHONE_SERVER_PORT = 5277;
    /** Short status for the Settings screen. */
    static volatile String tcpStatus = "not tried";
    private volatile java.net.Socket pendingSocket;
    private volatile java.net.Socket connectingSocket; // T200: closed by STOP/shutdown/destroy, so a stop always cancels a connect
    private volatile boolean tcpMode;                  // a Wi-Fi session is connecting or running
    private android.net.wifi.WifiManager.WifiLock tcpWifiLock;

    private void acquireTcpWifiLock() {
        try {
            if (tcpWifiLock == null) {
                android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) {
                    tcpWifiLock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Hackura:AaTcpSession");
                    tcpWifiLock.setReferenceCounted(false);
                }
            }
            if (tcpWifiLock != null && !tcpWifiLock.isHeld()) {
                tcpWifiLock.acquire();
                log("TCP_WIFILOCK_ACQUIRED mode=FULL_HIGH_PERF");
            }
        } catch (RuntimeException e) {
            log("TCP_WIFILOCK_FAILED " + e.getClass().getSimpleName());
        }
    }

    private void releaseTcpWifiLock() {
        try {
            if (tcpWifiLock != null && tcpWifiLock.isHeld()) {
                tcpWifiLock.release();
                log("TCP_WIFILOCK_RELEASED");
            }
        } catch (RuntimeException ignored) { }
    }
    private String tcpOwner; // T240: owner captured at admission, never the currently selected Settings row
    static final String ACTION_POLICY_CHANGED = "aa.session.POLICY_CHANGED";
    static void policyChanged(android.content.Context c) {
        try { c.startService(new Intent(c, AaSessionService.class).setAction(ACTION_POLICY_CHANGED)); }
        catch (RuntimeException e) { Log.w(TAG, "T240_SESSION_NOTIFY_FAILED " + e.getClass().getSimpleName()); }
    }
    private int tcpToken;                              // bumped by every stop: a late connect result is dropped
    private volatile boolean destroyed;
    /** Cancels a Wi-Fi connect that has not started the protocol yet. True if there was one. */
    private boolean cancelTcpConnect(String why) {
        java.net.Socket c = connectingSocket;
        if (c == null) return false;
        tcpToken++;
        connectingSocket = null;
        try { c.close(); } catch (IOException ignored) { }
        tcpMode = false; sessionActive = false;
        tcpStatus = "cancelled";
        log("T200_TCP_CANCELLED why=" + why);
        return true;
    }
    // --- T200: the phone's own wireless hand-off. The phone joins our Wi-Fi Direct group and connects to port 5288;
    // WirelessProbeService hands that socket here and the normal AA session runs over it (the head unit speaks first).
    static final String ACTION_ACCEPT_TCP = "aa.session.ACCEPT_TCP";
    private static volatile java.net.Socket handoffSocket;
    private static String handoffOwner;
    /** False if a session (USB or Wi-Fi) already owns the receiver; then the caller closes the socket. */
    static synchronized boolean acceptPhoneSocket(android.content.Context c, java.net.Socket s, String owner) {
        if (sessionActiveNow() || handoffSocket != null || !WirelessProbeService.ownerAllowed(c, owner)) return false;
        handoffOwner = owner;
        handoffSocket = s;
        try { c.startService(new Intent(c, AaSessionService.class).setAction(ACTION_ACCEPT_TCP)); }
        catch (RuntimeException e) { handoffSocket = null; handoffOwner = null; Log.w(TAG, "T200_HANDOFF_START_FAILED " + e.getClass().getSimpleName()); return false; }
        return true;
    }
    /** True while a Wi-Fi (TCP) AA session is connecting or running. */
    static boolean tcpSessionNow() { AaSessionService s = current; return s != null && s.tcpMode && s.sessionActive; }
    /** Ends a Wi-Fi session (the wireless test was switched off). */
    static void stopTcpSession(android.content.Context c) {
        if (!tcpSessionNow()) return;
        try { c.startService(new Intent(c, AaSessionService.class).setAction("aa.session.STOP")); }
        catch (RuntimeException e) { Log.w(TAG, "T200_STOP_FAILED " + e.getClass().getSimpleName()); } // the caller's cleanup always continues
    }
    /** Starts the AA session on an already-connected socket (both the phone's hand-off and the head-unit-server test). */
    private void beginTcpSession(java.net.Socket s, String how) {
        log("T200_TCP_SESSION_START via=" + how);
        acquireTcpWifiLock();
        try { s.setTcpNoDelay(true); s.setKeepAlive(true); s.setSendBufferSize(256 * 1024); s.setTrafficClass(0x10); } catch (IOException | RuntimeException ignored) { }
        sessionPeerPort = s.getPort(); // T290 (CODEX-T290): the freeze recorder reads this socket's queues, not another one
        tcpStatus = "connected - starting AA";
        pendingSocket = s;
        generation = 0;
        operatorStop = false;
        features = AppSettings.snapshot(this);
        log("FEATURE_SWITCHES " + features.describe() + " transport=tcp");
        clearMediaSourceOverride();
        startOverlay();
    }

    static void startTcp(android.content.Context c, String host) {
        c.startService(new Intent(c, AaSessionService.class).setAction(ACTION_START_TCP).putExtra("host", host));
    }

    // Threads
    private Thread readerThread, writerThread, pingThread, inputThread;
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private volatile boolean running;
    private boolean selected, firstFrame;
    /** T394 warm-up mask: Hackura logo + muted audio over the first seconds of a wireless session, to hide the Wi-Fi-association stutter. */
    private boolean warmupMaskActive;
    static final long WARMUP_MASK_SETTLE_MS = 3500;  // keep the logo this long after the first frame renders (video is flowing)
    static final long WARMUP_MASK_CAP_MS = 12000;    // hard cap from session start: the logo can never stay up (e.g. first frame never comes)
    private final Runnable warmupMaskCap = new Runnable() { public void run() { endWarmupMask("cap"); } };
    private final Runnable warmupMaskSettle = new Runnable() { public void run() { endWarmupMask("settled"); } };

    // Input is forwarded to the phone on a dedicated thread so a stalled or glitchy
    // connection can never block the UI thread's touch/key dispatch. A blocked native
    // send on the UI thread backs up the overlay's input channel, which times out as
    // "Input dispatching timed out" and reboots the head unit (observed 2026-11-17).
    private final InputBacklog inputQueue = new InputBacklog(256);

    // State
    private UsbDevice pendingDevice;
    private boolean protocolInitialized;
    private boolean sessionActive;
    /** Helper-issued session number, echoed back on SESSION_ENDED so stale reports are ignored. */
    private int generation;
    private boolean operatorStop;
    static final String ACTION_SESSION_ENDED = "com.rdx.fullscreen.usbhelper.SESSION_ENDED";

    /** Same-process truth the helper reconciles against; the broadcast is only a prompt. */
    static final class End {
        final int generation; final boolean clean; final boolean operatorStop;
        End(int generation, boolean clean, boolean operatorStop) { this.generation = generation; this.clean = clean; this.operatorStop = operatorStop; }
    }
    static volatile int liveGeneration;
    static volatile End lastEnd;
    /** elapsedRealtime of the last end report (-1 = none yet). */
    static volatile long lastEndAt = -1;

    /** Feature switches for the current connection; defaults (all off) when no session has started. */
    private static volatile AppSettings.Snapshot features = AppSettings.Snapshot.DEFAULTS;
    static AppSettings.Snapshot flags() { return features; }

    @Override
    public void onCreate() {
        super.onCreate();
        usbManager = (UsbManager) getSystemService(USB_SERVICE);
        handler = new Handler();
        current = this;
        log("AaSessionService created");
    }

    /** T39: the running session, for the Honda media-source service (same process). */
    private static volatile AaSessionService current;

    static boolean isRunning() { AaSessionService s = current; return s != null && s.running; }

    /**
     * T50 wrote an explicit DISABLED state for the media-source service; it survives app updates and
     * would keep Honda from ever indexing it. Return it to the manifest default (enabled) once.
     */
    private void clearMediaSourceOverride() {
        try {
            android.content.ComponentName c = new android.content.ComponentName(this, AaMediaSourceService.class);
            android.content.pm.PackageManager pm = getPackageManager();
            int state = pm.getComponentEnabledSetting(c);
            if (state != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                pm.setComponentEnabledSetting(c, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    android.content.pm.PackageManager.DONT_KILL_APP);
                log("MEDIA_SOURCE_OVERRIDE_CLEARED previous=" + state);
            }
        } catch (RuntimeException e) { log("MEDIA_SOURCE_OVERRIDE_FAILED " + e.getClass().getSimpleName()); }
    }

    private volatile boolean nativeFocus;
    /** T110: the car's day/night (null until read) and the sink it goes to; the operator override wins. */
    private volatile Boolean carNight;
    private volatile SensorSource nightSink;

    private synchronized boolean reportNight(String why) {
        SensorSource sink = nightSink;
        Boolean night = AppSettings.effectiveNight(AppSettings.nightOverride(this), carNight);
        if (sink == null || night == null) return false;
        boolean ok = sink.reportNightMode(night);
        log("NIGHT_REPORT night=" + night + " override=" + AppSettings.NIGHT_NAMES[AppSettings.nightOverride(this)] + " via=" + why + " ok=" + ok);
        return ok;
    }

    /** Settings or the Day/Night icon changed the override: tell the phone now. */
    static void nightOverrideChanged() {
        final AaSessionService s = current;
        if (s == null || !s.running || s.handler == null) return;
        s.handler.post(new Runnable() { public void run() { s.reportNight("override"); } });
    }
    private final InputEvents.SkipGate skipGate = new InputEvents.SkipGate();

    /** A START was accepted and the session has not shut down yet (includes the protocol start-up window). */
    static boolean sessionActiveNow() { AaSessionService s = current; return closing != null || (s != null && s.sessionActive); }

    /** Sends one media key press (down, then up 100 ms later, like stock) to the phone. */
    static boolean sendMediaKey(final int code) {
        final AaSessionService s = current;
        if (s == null || !s.running || s.handler == null) return false;
        s.handler.post(new Runnable() { public void run() { s.onAaKey(code, true, SystemClock.uptimeMillis()); } });
        s.handler.postDelayed(new Runnable() { public void run() { s.onAaKey(code, false, SystemClock.uptimeMillis()); } }, 100);
        return true;
    }

    /**
     * T105: the steering-wheel talk button never reaches us (its broadcasts are closed to other apps), but Honda's voice
     * provider is exported with no permission and reports its state to listeners (IVrProvider, raw Binder: the Honda
     * library is not on our classpath). When Honda's voice starts we take audio focus, which makes it abort itself
     * (AbstractSpeechRecognizerService.onAudioFocusChange -> sendSilentAbort), then open the phone assistant.
     * dismissVrSession is refused for us (car, Nov 7: SecurityException inside Honda). Only
     * during an AA session, so Acura voice is untouched without a phone. Any Honda voice start counts, not just the
     * button: that is the point of the switch. Honda denies voice focus during calls, and we also stand down.
     */
    private final class TalkBridge implements android.content.ServiceConnection {
        /** Honda's voice (takeover) or Honda's Siri handler (T120 watcher: the talk-button hold goes there). */
        private final String pkg;
        private final boolean takeover, honda;
        /** honda: Honda's own voice (press takeover when takeover is set; always feeds the hold rule). */
        TalkBridge(String pkg, boolean honda, boolean takeover) { this.pkg = pkg; this.honda = honda; this.takeover = takeover; }
        private String tag() { return honda ? "TALK" : "TALK_SIRI"; }
        private volatile long connectedMs = Long.MAX_VALUE;
        private static final String PROVIDER = "com.honda.auto.voicerecognition.IVrProvider",
            LISTENER = "com.honda.auto.voicerecognition.IVrStateListener";
        private static final int REGISTER = 6, UNREGISTER = 7;
        private final InputEvents.TalkGate gate = new InputEvents.TalkGate();
        private android.os.IBinder provider;
        private boolean bound;
        private volatile boolean closed;
        private final android.os.Binder listener = new android.os.Binder() {
            { attachInterface(null, LISTENER); }
            @Override protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws android.os.RemoteException {
                if (code < 1 || code > 7) return super.onTransact(code, data, reply, flags);
                data.enforceInterface(LISTENER);
                if (code == 7) { String state = data.readInt() != 0 ? data.readString() : null; onState(state); }
                reply.writeNoException();
                if (code == 5) reply.writeString(getPackageName());
                if (code == 6) reply.writeInt(9105);
                return true;
            }
        };

        void start() {
            try {
                bound = bindService(new Intent("com.honda.auto.voicerecognition.VrProvider").setPackage(pkg), this, BIND_AUTO_CREATE);
                log(tag() + "_BRIDGE bind=" + bound + " pkg=" + pkg);
            } catch (RuntimeException e) { log(tag() + "_BRIDGE_FAILED " + e.getClass().getSimpleName()); }
        }

        void stop() {
            closed = true;
            takeoverActive = false;
            releaseGrab(); // shutdown removes the delayed release, so release here
            if (provider != null) call(UNREGISTER, true);
            provider = null;
            if (bound) { bound = false; try { unbindService(this); } catch (RuntimeException ignored) { } }
        }

        @Override public void onServiceConnected(android.content.ComponentName name, android.os.IBinder service) {
            provider = service;
            connectedMs = SystemClock.uptimeMillis();
            log(tag() + "_BRIDGE connected registered=" + call(REGISTER, true));
        }

        @Override public void onServiceDisconnected(android.content.ComponentName name) { provider = null; log(tag() + "_BRIDGE disconnected"); }

        private boolean call(int code, boolean withListener) { // register / unregister only
            android.os.IBinder p = provider;
            if (p == null) return false;
            android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
            try {
                data.writeInterfaceToken(PROVIDER);
                if (withListener) { data.writeString(getPackageName()); data.writeStrongBinder(listener); }
                p.transact(code, data, reply, 0);
                reply.readException();
                return true;
            } catch (android.os.RemoteException | RuntimeException e) { log(tag() + "_BRIDGE call " + code + " failed " + e.getClass().getSimpleName()); return false; }
            finally { data.recycle(); reply.recycle(); }
        }

        /** A Binder thread; Honda waits for this return, so the work goes to the handler. */
        private void onState(final String state) {
            log(tag() + "_VR_STATE " + state);
            long now = SystemClock.uptimeMillis();
            if (honda) lastHondaVoiceMs = now;
            if (honda && !takeover) return; // hold-only: Honda's states just feed the hold rule
            if (!honda) { // Siri watcher: the hold lands here when stock AA is not connected
                // T130 (car, Nov 8): on a hold Siri reports only NOT_ACTIVE, 18 ms after Honda hands it the press. It
                // also reports NOT_ACTIVE after every short press, but only right after Honda's own voice ran.
                // Codex T130: Siri also reports NOT_ACTIVE when a call ends, so calls (and the first seconds after we
                // connect) are excluded; the check and the fire time are one atomic step.
                if (closed || !running || now - connectedMs < SIRI_SETTLE_MS) return;
                if (inCall()) { lastCallMs = now; log("TALK_SIRI skipped: in a call"); return; }
                if (!"NOT_ACTIVE".equals(state) || !claimHold(now)) return;
                log("TALK_SIRI_ASSISTANT via=hold sent=" + sendAssistantLongPress());
                return;
            }
            // Every state gets a number on arrival: a stop only ends a takeover started by an earlier state, so a stale
            // NOT_ACTIVE from the previous session can never end the new one (Codex T120 recheck).
            final int seq = stateSeq.incrementAndGet();
            if ("NOT_ACTIVE".equals(state)) {
                // Queued behind any pending startTakeover on the same handler, so an early stop is never lost.
                handler.post(new Runnable() { public void run() { finishTakeover(true, seq); } });
            }
            if (closed || !running || !gate.onState(state, SystemClock.uptimeMillis())) return;
            if (inCall()) { log("TALK_TAKEOVER skipped: in a call"); return; }
            handler.post(new Runnable() { public void run() { startTakeover(seq); } });
        }

        /**
         * T120: take Honda's audio and keep taking it back until Honda reports NOT_ACTIVE (car, Nov 7: a grab made
         * before Honda's own request was simply taken back 58 ms later). Only then open the phone assistant.
         */
        private volatile boolean takeoverActive;
        private int regrabs, takeoverSeq;
        private long takeoverStartMs;
        /** Honda's real abort after our grab took about 2 s on the car (Nov 7); a stop sooner than this is a leftover. */
        private static final long MIN_STOP_MS = 250;
        private final java.util.concurrent.atomic.AtomicInteger stateSeq = new java.util.concurrent.atomic.AtomicInteger();
        private final Runnable regrab = new Runnable() { public void run() {
            if (!takeoverActive || closed) return;
            if (inCall()) { log("TALK_TAKEOVER stopped: call started"); finishTakeover(false, Integer.MAX_VALUE); return; }
            grabNow();
        }};
        private final Runnable takeoverTimeout = new Runnable() { public void run() { finishTakeover(false, Integer.MAX_VALUE); } };

        private void startTakeover(int seq) {
            if (closed || !running || takeoverActive) return;
            if (inCall()) { log("TALK_TAKEOVER skipped: in a call"); return; }
            takeoverActive = true;
            takeoverSeq = seq;
            takeoverStartMs = SystemClock.uptimeMillis();
            regrabs = 0;
            grabNow();
            handler.postDelayed(takeoverTimeout, TAKEOVER_MAX_MS);
        }

        private void grabNow() {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            // Honda's voice holds focus on stream 9 (TTS): grab that one.
            int r = am.requestAudioFocus(grab, HONDA_VR_STREAM, android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
            grabbed = true; // any request may leave an entry in the focus stack: always abandon at the end
            log("TALK_TAKEOVER focus=" + r + " regrabs=" + regrabs);
        }

        private void finishTakeover(boolean hondaStopped, int seq) {
            if (!takeoverActive) return;
            if (seq <= takeoverSeq) { log("TALK_TAKEOVER stale stop ignored"); return; }
            if (hondaStopped && SystemClock.uptimeMillis() - takeoverStartMs < MIN_STOP_MS) { log("TALK_TAKEOVER too-early stop ignored"); return; }
            takeoverActive = false;
            handler.removeCallbacks(regrab);
            handler.removeCallbacks(takeoverTimeout);
            releaseGrab();
            log("TALK_TAKEOVER done hondaStopped=" + hondaStopped + " regrabs=" + regrabs);
            if (!hondaStopped || closed || !running) return; // Honda still talking: no second assistant on top
            handler.postDelayed(new Runnable() { public void run() {
                if (closed || !running) return;
                if (inCall()) { log("TALK_ASSISTANT skipped: in a call"); return; }
                lastSiriFireMs = SystemClock.uptimeMillis(); // a Siri NOT_ACTIVE right after this is not a hold
                log("TALK_ASSISTANT sent=" + sendAssistantLongPress());
            }}, ASSISTANT_DELAY_MS);
        }

        private static final int HONDA_VR_STREAM = 9;
        private volatile boolean grabbed;
        private void releaseGrab() {
            if (!grabbed) return;
            grabbed = false;
            try { ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).abandonAudioFocus(grab); log("TALK_FOCUS released"); }
            catch (RuntimeException e) { log("TALK_FOCUS_RELEASE_FAILED " + e.getClass().getSimpleName()); }
        }

        /** Held until Honda stops; when Honda takes it back, take it again (up to MAX_REGRABS). */
        private final android.media.AudioManager.OnAudioFocusChangeListener grab = new android.media.AudioManager.OnAudioFocusChangeListener() {
            public void onAudioFocusChange(int change) {
                log("TALK_FOCUS change=" + change);
                if (change < 0 && takeoverActive && !closed && regrabs < MAX_REGRABS) {
                    regrabs++;
                    handler.removeCallbacks(regrab);
                    handler.postDelayed(regrab, REGRAB_DELAY_MS);
                }
            }
        };
    }

    private boolean inCall() {
        try {
            int mode = ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).getMode();
            return mode == android.media.AudioManager.MODE_IN_CALL || mode == android.media.AudioManager.MODE_IN_COMMUNICATION
                || mode == android.media.AudioManager.MODE_RINGTONE;
        } catch (RuntimeException e) { return true; }
    }

    /** Media key pressed on the video on screen; its release must not reach Android Auto. */
    private int videoKeyDown;
    private static final long ASSISTANT_DELAY_MS = 300, TAKEOVER_MAX_MS = 3000, REGRAB_DELAY_MS = 50;
    private static final int MAX_REGRABS = 10;
    private TalkBridge talkBridge, siriBridge;
    /** T130: when Honda's own voice last reported anything, and when the Siri watcher last opened Gemini. */
    private volatile long lastHondaVoiceMs = -100000, lastSiriFireMs = -100000, lastCallMs = -100000;
    private static final long SIRI_SETTLE_MS = 5000, CALL_POLL_MS = 1000;

    private synchronized boolean claimHold(long now) {
        if (!InputEvents.isTalkHold(now, lastHondaVoiceMs, lastSiriFireMs, lastCallMs)) return false;
        lastSiriFireMs = now;
        return true;
    }

    /** While the hold switch is on: note calls once a second (Siri's NOT_ACTIVE after a call must not open Gemini). */
    private final Runnable callWatch = new Runnable() { public void run() {
        if (!running || siriBridge == null) return;
        try {
            int mode = ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).getMode();
            if (mode == android.media.AudioManager.MODE_IN_CALL || mode == android.media.AudioManager.MODE_IN_COMMUNICATION
                || mode == android.media.AudioManager.MODE_RINGTONE) lastCallMs = SystemClock.uptimeMillis();
        } catch (RuntimeException ignored) { }
        handler.postDelayed(this, CALL_POLL_MS);
    }};

    /** T103: open the phone assistant the way stock does for a talk-button hold (key 84 long press). */
    static boolean sendAssistantLongPress() {
        final AaSessionService s = current;
        if (s == null || !s.running || s.inputSource == null) return false;
        if (AaOverlayService.sendVideoVoice()) return true; // a car app is on screen: voice search inside it
        // T391 (review finding D1): hand the long-press to inputThread instead of the main/handler thread,
        // so a stalled native send can never block the UI thread (the class of failure T390 addressed).
        InputBacklog.Msg m = new InputBacklog.Msg();
        m.type = InputBacklog.KEYLONG; m.code = 84;
        s.inputQueue.offer(m);
        return true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        log("onStartCommand action=" + action);
        if (closing != null && deferUntilClosed(intent, action)) return START_NOT_STICKY;
        if (closeReported && intent != null) { // delivered to a finished instance on its way out: a new one takes it
            if (!"aa.session.STOP".equals(action) && !ACTION_POLICY_CHANGED.equals(action)) getApplicationContext().startService(new Intent(intent));
            return START_NOT_STICKY;
        }

        if ("aa.session.START".equals(action)) {
            if (sessionActive && tcpMode) {
                // T200: a Wi-Fi session owns the receiver. Tell the USB helper its START ended, so it never waits on it.
                int g = intent.getIntExtra("generation", 0);
                log("T200_USB_START_REFUSED Wi-Fi session active generation=" + g);
                notifyEnded(g, true);
                return START_NOT_STICKY;
            }
            if (sessionActive) {
                log("Ignoring duplicate START — session already active");
                return START_NOT_STICKY;
            }
            UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (device == null) {
                log("ERROR: START without UsbDevice extra");
                notifyEnded(intent.getIntExtra("generation", 0), true);
                stopSelf();
                return START_NOT_STICKY;
            }
            if (!usbManager.hasPermission(device)) {
                log("ERROR: No USB permission for " + device.getDeviceName());
                notifyEnded(intent.getIntExtra("generation", 0), true);
                stopSelf();
                return START_NOT_STICKY;
            }
            sessionActive = true;
            pendingDevice = device;
            generation = intent.getIntExtra("generation", 0);
            operatorStop = false;
            if (lastEnd != null && lastEnd.generation == generation) lastEnd = null;
            liveGeneration = generation;
            features = AppSettings.snapshot(this);
            log("FEATURE_SWITCHES " + features.describe() + " generation=" + generation);
            clearMediaSourceOverride();
            log("USB device ready: " + device.getDeviceName()
                + " vid=" + Integer.toHexString(device.getVendorId())
                + " pid=" + Integer.toHexString(device.getProductId()));
            startOverlay();
            return START_NOT_STICKY;
        }

        if (ACTION_ACCEPT_TCP.equals(action)) {
            java.net.Socket s;
            String owner;
            synchronized (AaSessionService.class) { s = handoffSocket; owner = handoffOwner; handoffSocket = null; handoffOwner = null; }
            if (s == null) return START_NOT_STICKY;
            if (!WirelessProbeService.ownerAllowed(this, owner)) {
                log("T240_HANDOFF_POLICY_REFUSED"); try { s.close(); } catch (IOException ignored) { } return START_NOT_STICKY;
            }
            if (sessionActive || destroyed) { log("T200_HANDOFF_REFUSED a session is already active"); try { s.close(); } catch (IOException ignored) { } return START_NOT_STICKY; }
            tcpOwner = owner;
            sessionActive = true;
            tcpMode = true;
            tcpToken++;
            beginTcpSession(s, "phone-wireless");
            return START_NOT_STICKY;
        }

        if (ACTION_START_TCP.equals(action)) {
            final String host = intent.getStringExtra("host");
            if (sessionActive) { log("T200_TCP_IGNORED a session is already active"); tcpStatus = "busy: unplug the phone first"; return START_NOT_STICKY; }
            if (host == null) { tcpStatus = "no phone address"; return START_NOT_STICKY; }
            tcpOwner = getSharedPreferences(WirelessProbeService.POLICY_PREFS, MODE_PRIVATE).getString("phoneSerial", null);
            if (!WirelessProbeService.ownerAllowed(this, tcpOwner)) { log("T240_OUTBOUND_POLICY_REFUSED"); return START_NOT_STICKY; }
            sessionActive = true;
            tcpMode = true;
            final int token = ++tcpToken;
            tcpStatus = "connecting...";
            log("T200_TCP_CONNECT port=" + PHONE_SERVER_PORT);
            final java.net.Socket s = new java.net.Socket();
            connectingSocket = s;
            new Thread(new Runnable() { public void run() {
                try {
                    s.connect(new java.net.InetSocketAddress(host, PHONE_SERVER_PORT), 5000);
                    s.setTcpNoDelay(true);
                    s.setKeepAlive(true);
                } catch (IOException | RuntimeException e) {
                    try { s.close(); } catch (IOException ignored) { }
                    log("T200_TCP_FAILED " + e.getClass().getSimpleName());
                    handler.post(new Runnable() { public void run() {
                        if (token != tcpToken) return; // stopped meanwhile: the stop already reset the state
                        tcpStatus = "no answer (is Start head unit server on?)";
                        connectingSocket = null; tcpMode = false; sessionActive = false;
                    }});
                    return;
                }
                handler.post(new Runnable() { public void run() {
                    if (token != tcpToken || destroyed || pendingDevice != null || pendingSocket != null || protocolInitialized) {
                        log("T200_TCP_DROPPED (stopped or replaced while connecting)");
                        try { s.close(); } catch (IOException ignored) { }
                        return;
                    }
                    if (!WirelessProbeService.ownerAllowed(AaSessionService.this, tcpOwner)) {
                        cancelTcpConnect("policy-before-start"); return;
                    }
                    connectingSocket = null;
                    log("T200_TCP_CONNECTED (AA over Wi-Fi starting)");
                    beginTcpSession(s, "head-unit-server");
                }});
            }}, "rdx-t200-connect").start();
            return START_NOT_STICKY;
        }

        if (ACTION_POLICY_CHANGED.equals(action)) {
            String off = getSharedPreferences(WirelessProbeService.POLICY_PREFS, MODE_PRIVATE).getString(WirelessProbeService.WIRELESS_OFF, "");
            if (HondaPhonePolicy.Wireless.stop(tcpMode, sessionActive, tcpOwner, off)) {
                log("T240_SESSION_POLICY_STOP (current wireless owner disabled)");
                if (!cancelTcpConnect("device-policy")) { operatorStop = true; shutdown(); }
            } else log("T240_SESSION_POLICY_KEEP tcp=" + tcpMode + " active=" + sessionActive);
            if (!sessionActive) stopSelf(startId);
            return START_NOT_STICKY;
        }
        if ("aa.session.STOP".equals(action)) {
            if (cancelTcpConnect("stop")) return START_NOT_STICKY;
            operatorStop = true;
            shutdown();
            return START_NOT_STICKY;
        }

        if ("aa.session.DIAG".equals(action)) {
            runDiagnostics();
            return START_NOT_STICKY;
        }

        return START_NOT_STICKY;
    }

    private static final long SURFACE_TIMEOUT_MS = 10000;
    private Runnable surfaceTimeoutRunnable;
    private int overlayRequestEpoch;

    private void startOverlay() {
        final int expectedEpoch = ++overlayRequestEpoch;
        log("Starting AaOverlayService (VIDEO mode) epoch=" + expectedEpoch + "...");
        Intent overlayIntent = new Intent(this, AaOverlayService.class);
        overlayIntent.setAction("aa.overlay.VIDEO");
        overlayIntent.putExtra("epoch", expectedEpoch);
        startService(overlayIntent);

        handler.postDelayed(new Runnable() {
            int attempts = 0;
            @Override
            public void run() {
                if (stopping.get() || destroyed || !sessionActive || expectedEpoch != overlayRequestEpoch) return;
                AaOverlayService overlay = AaOverlayService.getInstance();
                if (overlay != null && overlay.videoEpoch() == expectedEpoch) {
                    log("Overlay instance acquired epoch=" + expectedEpoch);
                    startWarmupMask(); // T394: show the logo now for a wireless session, before the stuttery first seconds
                    overlay.setSurfaceReadyListener(AaSessionService.this);
                    overlay.setTouchListener(AaSessionService.this);
                    if (overlay.isSurfaceReady()) {
                        onSurfaceReady(overlay.getVideoSurface(), 1920, 720);
                    } else {
                        surfaceTimeoutRunnable = new Runnable() {
                            @Override public void run() {
                                if (!protocolInitialized && !stopping.get()) {
                                    log("ERROR: Surface not ready after " + SURFACE_TIMEOUT_MS + "ms");
                                    shutdown();
                                }
                            }
                        };
                        handler.postDelayed(surfaceTimeoutRunnable, SURFACE_TIMEOUT_MS);
                    }
                } else if (++attempts < 30) {
                    handler.postDelayed(this, 100);
                } else {
                    log("ERROR: Overlay instance not available after 3s epoch=" + expectedEpoch);
                    shutdown();
                }
            }
        }, 100);
    }

    // --- SurfaceReadyListener ---

    @Override
    public void onSurfaceReady(final Surface surface, int width, int height) {
        log("Surface ready: " + width + "x" + height);
        if (pendingDevice == null && pendingSocket == null) {
            log("ERROR: Surface ready but no pending USB device or Wi-Fi connection");
            return;
        }
        if (protocolInitialized) {
            log("Protocol already initialized, ignoring duplicate Surface callback");
            return;
        }
        handler.post(new Runnable() {
            @Override
            public void run() {
                initializeProtocol(surface);
            }
        });
    }

    @Override
    public void onSurfaceLost() {
        log("Surface lost — stopping protocol");
        shutdown();
    }

    // --- TouchListener ---
    // All three callbacks run on the UI thread. They apply their gates/clamps, then only
    // enqueue; the native send happens on inputThread so the UI thread never blocks on a
    // stalled connection (which would ANR the overlay's input channel and reboot the head unit).
    @Override public void onAaKey(int code, boolean down, long timestampMs) {
        if (code == 84 && !flags().sideAssistant) return; // T103: the assistant key only reaches the phone with the switch on
        if (!skipGate.pass(code, down, SystemClock.uptimeMillis())) { if (down) log("SKIP_DUPLICATE dropped key=" + code); return; }
        if (code == 85 || code == 87 || code == 88 || code == 126 || code == 127) {
            if (down) {
                videoKeyDown = !inCall() && AaOverlayService.sendVideoKey(code) ? code : 0;
                if (videoKeyDown != 0) return;
            } else if (videoKeyDown == code) { videoKeyDown = 0; return; }
        }
        if (running && inputSource != null && InputEvents.key(code)) {
            InputBacklog.Msg m = new InputBacklog.Msg();
            m.type = InputBacklog.KEY; m.code = code; m.down = down; m.time = timestampMs;
            inputQueue.offer(m);
        }
    }

    @Override
    public void onAaTouch(int action, float rawX, float rawY,
                          float aaX, float aaY, long timestampMs) {
        if (inputSource == null || !running) return;

        // Stock InputSource passes MotionEvent action codes directly (0=DOWN, 1=UP, 2=MOVE)
        if (action != android.view.MotionEvent.ACTION_DOWN
                && action != android.view.MotionEvent.ACTION_UP
                && action != android.view.MotionEvent.ACTION_MOVE) return;

        if (features.absoluteTouch) return; // hover only moves our cursor in absolute mode
        InputBacklog.Msg m = new InputBacklog.Msg();
        m.type = InputBacklog.TOUCHPAD;
        m.action = action;
        m.x = Math.max(0, Math.min((int) rawX, 1324));
        m.y = Math.max(0, Math.min((int) rawY, 719));
        m.time = timestampMs;
        inputQueue.offer(m);
    }

    @Override
    public void onAaTouchscreen(int action, int frameX, int frameY, long timestampMs) {
        if (inputSource == null || !running) return;
        InputBacklog.Msg m = new InputBacklog.Msg();
        m.type = InputBacklog.TOUCHSCREEN;
        m.action = action;
        m.x = frameX;
        m.y = frameY;
        m.time = timestampMs;
        inputQueue.offer(m);
    }

    private void inputLoop() {
        try {
            while (running) {
                InputBacklog.Msg m = inputQueue.poll(500);
                if (m == null) continue;
                if (!running) break;
                InputSource in = inputSource;
                if (in == null) continue;
                try {
                    switch (m.type) {
                        case InputBacklog.KEY:         in.sendKey(m.code, m.down, m.time); break;
                        case InputBacklog.TOUCHPAD:    in.sendTouchPad(m.action, m.x, m.y, m.time); break;
                        case InputBacklog.TOUCHSCREEN: in.sendTouch(m.action, m.x, m.y); break;
                        case InputBacklog.KEYLONG:     in.sendKeyLong(m.code); break;
                    }
                } catch (Exception e) {
                    log("Input send failed: " + e);
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        log("Input loop ended; " + inputQueue.summary());
    }

    // --- Diagnostics (no USB device needed) ---

    private void runDiagnostics() {
        log("=== DIAGNOSTICS START ===");

        // Step 1: Native library load (supports both bundled and zero-OEM modular APK)
        try {
            OemAssetLoader.ensureNativeLibraryLoaded(this);
            log("DIAG [1/5] PASS: libautoreceiver_jni.so loaded source=" + OemAssetLoader.nativeSource());
        } catch (UnsatisfiedLinkError e) {
            log("DIAG [1/5] FAIL: native lib load: " + e.getMessage());
            stopSelf();
            return;
        }

        // Step 2: Credentials
        try {
            String[] creds = loadCredentials();
            log("DIAG [2/5] PASS: credentials loaded, " + creds.length + " entries");
        } catch (Exception e) {
            log("DIAG [2/5] FAIL: credentials: " + e);
            stopSelf();
            return;
        }

        // Step 3: GalReceiver construction
        GalReceiver testReceiver = null;
        try {
            testReceiver = new GalReceiver(this);
            log("DIAG [3/5] PASS: GalReceiver created");
        } catch (Throwable e) {
            log("DIAG [3/5] FAIL: GalReceiver: " + e);
            stopSelf();
            return;
        }

        // Step 4: GalReceiver.initialize with credentials
        try {
            testReceiver.initialize(this, loadCredentials());
            log("DIAG [4/5] PASS: GalReceiver initialized, handle=" + testReceiver.handle());
        } catch (Throwable e) {
            log("DIAG [4/5] FAIL: GalReceiver.initialize: " + e);
            stopSelf();
            return;
        }

        // Step 5: InputSource construction + initialize
        try {
            InputSource testInput = new InputSource();
            log("DIAG [5a] PASS: InputSource created");
            testInput.initialize(2, testReceiver.handle());
            log("DIAG [5b] PASS: InputSource.initialize(2, handle)");
            testInput.registerTouchPad(1325, 720, 60, 40, true, true);
            log("DIAG [5c] PASS: InputSource.registerTouchPad");
            testInput.destroy();
            log("DIAG [5/5] PASS: InputSource full lifecycle OK");
        } catch (Throwable e) {
            log("DIAG [5/5] FAIL: InputSource: " + e);
        }

        // Cleanup
        try {
            testReceiver.destroy();
        } catch (Throwable ignored) {}

        log("=== DIAGNOSTICS END ===");
        stopSelf();
    }

    // --- Protocol initialization ---

    private void initializeProtocol(Surface surface) {
        if (protocolInitialized || stopping.get() || destroyed || !sessionActive
                || (pendingDevice == null && pendingSocket == null)
                || surface == null || !surface.isValid()) return;
        protocolInitialized = true;
        log("Initializing AA protocol stack...");

        try {
            // Load native library and credentials (bundled or on-device OEM modular loader)
            receiver = new GalReceiver(this);
            receiver.initialize(this, loadCredentials());

            // Video service (ID 1) — 1920x1080 nominal with 360px margin = 1920x720 active
            videoSink = new VideoSink(this);
            int layoutDpi = features.dpi;
            int videoFps = AppSettings.videoFps(this);
            videoSink.initialize(receiver.handle(), DPI, layoutDpi, videoFps);
            log("SETTINGS_APPLIED layoutDpi=" + layoutDpi);
            receiver.register(videoSink);

            // Input service (ID 2) — touchpad 1325x720, 60x40mm
            inputSource = new InputSource();
            inputSource.initialize(2, receiver.handle());
            if (features.absoluteTouch) inputSource.registerTouchScreen(AbsoluteTouch.FRAME_W, AbsoluteTouch.FRAME_H, 1);
            else inputSource.registerTouchPad(1325, 720, 60, 40, true, false);
            receiver.register(inputSource);

            // Sensor service (ID 3) — Honda defaults: 15 sensor types, RAW_GPS_ONLY
            sensorSource = new SensorSource();
            sensorSource.initialize(3, receiver.handle());
            receiver.register(sensorSource);

            // Audio media sink (ID 4) — 48000/16/2, stream=MEDIA(3), codec=PCM(1)
            AudioSink.mediaMaxUnacked = AppSettings.STUTTER_FRAMES[AppSettings.stutterIndex(this)]; // T290 stutter fix
            audioSinkMedia = new AudioSink();
            audioSinkMedia.context(this);
            audioSinkMedia.focusObserver(new AudioSink.FocusObserver(){
                // Our guidance stream ducking our media stream is internal: telling the phone it lost
                // focus made it stop the prompt, which restarted and ducked again (choppy prompts).
                private boolean ownDuck;
                public void changed(final int change){handler.post(new Runnable(){public void run(){
                    if (change == -3 || change == -2 || change == 1) {
                        AaOverlayService.noteAudioPromptTransition();
                    }
                    DiagRecorder.noteEvent("AUDIO_FOCUS", "change=" + change + " guidanceHolds=" + (audioSinkGuidance != null && audioSinkGuidance.holdsFocus()));
                    if(change==-3 && audioSinkGuidance!=null && audioSinkGuidance.holdsFocus()){ownDuck=true;log("AUDIO_FOCUS_INTERNAL_DUCK not forwarded");return;}
                    if(change==1 && ownDuck){
                        ownDuck=false;
                        // T180: if the phone was told earlier that music lost the car (talk-button takeover, T160 car log
                        // 12:53:39) and never heard it back, it would stay paused: give it back when the assistant ends.
                        if(InputEvents.MediaFocus.restoreOwed(phoneMediaLost)){owedRestore=true;owedSince=SystemClock.uptimeMillis();log("AUDIO_FOCUS_RESTORE owed to the phone (sent when the assistant ends)");handler.removeCallbacks(owedRestoreTimeout);handler.postDelayed(owedRestoreTimeout,InputEvents.MediaFocus.OWED_TIMEOUT_MS);return;}
                        log("AUDIO_FOCUS_INTERNAL_RESTORE not forwarded");return;
                    }
                    ownDuck=false;
                    forwardMediaFocus(com.google.android.projection.protocol.AudioFocusPolicy.change(change),"car");
                }});}
            });
            audioSinkMedia.initialize(4, receiver.handle(), 48000, 16, 2, 3, 1);
            receiver.register(audioSinkMedia);

            // Audio guidance sink (ID 5) — 16000/16/1, stream=GUIDANCE(1), codec=PCM(1)
            audioSinkGuidance = new AudioSink();
            audioSinkGuidance.context(this);
            audioSinkGuidance.promptObserver(new Runnable() { public void run() { AaOverlayService.noteAudioPromptTransition(); } });
            if (features.navVolume) { audioSinkGuidance.streamType(10); log("NAV_VOLUME guidance on STREAM_NAVIGATION(10)"); }
            else log("NAV_VOLUME off by option");
            audioSinkGuidance.initialize(5, receiver.handle(), 16000, 16, 1, 1, 1);
            receiver.register(audioSinkGuidance);
            if (warmupMaskActive) setAudioMasked(true); // T394: the warm-up mask started before the sinks existed; silence them now
            receiver.audioFocusListener(new GalReceiver.AudioFocusListener(){
                public void request(final int request){handler.post(new Runnable(){public void run(){
                    if(running && receiver!=null && audioSinkMedia!=null){
                        int state=audioSinkMedia.requestProtocolFocus(request);
                        receiver.answerAudioFocus(state,false);
                        if(state==1){phoneMediaLost=false;owedRestore=false;handler.removeCallbacks(owedRestoreTimeout);} // T180: the phone took music focus itself
                    }
                }});}
            });

            // Audio source / mic (ID 7) — PCM(1), 16000/16/1
            audioSource = new AudioSource();
            audioSource.initialize(7, receiver.handle(), 1, 16000, 16, 1);
            receiver.register(audioSource);

            // Optional services (switches). A failure here is logged and skipped; the core session goes on.
            if (features.trackInfo) registerTrackInfo();
            else log("TRACK_INFO off by switch");
            if (features.turnByTurn) registerTurnByTurn();
            else log("TURN_BY_TURN off by switch");
            boolean wirelessTest = AppSettings.feature(this, AppSettings.WIRELESS_TEST);
            if (wirelessTest) WirelessProbeService.start(this); // T160 P4: keeps the head unit's Wi-Fi group up
            if (features.wirelessAnnounce || wirelessTest) registerWirelessAnnounce(wirelessTest, false);
            else if (!tcpMode && AppSettings.feature(this, AppSettings.WIRELESS_AA)) registerWirelessAnnounce(false, true); // T320 (Fable review): link this phone's USB identity to its Bluetooth address
            else log("WIRELESS_ANNOUNCE off by switch");

            // Video decoder — outputs to overlay Surface
            decoder = new VideoDecoder(this);
            decoder.surface(surface);

            log("Protocol stack initialized: receiver + video + input + sensors + 2×audio + mic + decoder");
            log("LOCAL_CONFIG index0 enum3 1920x1080 margins0/360 active1920x720 dpi" + features.dpi + " fps" + videoFps);

            if (pendingSocket != null) {
                // T200: AA over Wi-Fi (phone head-unit server); same GAL framing as USB.
                transport = tcpPipe(pendingSocket);
                log("T200_TCP_TRANSPORT opened");
            } else {
            // Open USB transport (force-claims, clears endpoint halts, drains stale data)
            transport = usbPipe(new UsbBulkTransport(usbManager, pendingDevice));
            log("USB transport opened: " + pendingDevice.getDeviceName());

            // Let phone's USB stack settle after we took the interface from Honda
            try { Thread.sleep(500); } catch (InterruptedException ignored) {}
            }
            log("Post-claim settle complete, starting protocol");

            decoder.start();
            receiver.startProtocol();
            running = true;
            AaMediaSourceService.sessionChanged();
            skipGate.reset();
            boolean talkHold = AppSettings.feature(this, AppSettings.TALK_HOLD);
            if (flags().talkVoice || talkHold) {
                talkBridge = new TalkBridge("com.honda.tjba.speechrecognizer", true, flags().talkVoice); talkBridge.start();
            }
            if (talkHold) {
                siriBridge = new TalkBridge("com.honda.siri", false, false); siriBridge.start();
                handler.post(callWatch);
            }
            if (flags().mediaSource) {
                // T80: keep the Honda audio source's media session alive for the whole AA session, so Honda
                // selects it when it plays and does not fall back to its own AA entry after Home and back.
                try { startService(new Intent(this, AaMediaSourceService.class)); log("MEDIA_SOURCE_STARTED"); }
                catch (RuntimeException e) { log("MEDIA_SOURCE_START_FAILED " + e.getClass().getSimpleName()); }
            }
            sensorSource.reportInitialState();
            nightSink = sensorSource;
            carNight = null;
            nightModeWatcher = new NightModeWatcher(new NightModeWatcher.Listener() {
                public boolean onNightMode(boolean night) {
                    carNight = night;
                    HondaNavProviderService.liveLcdNight = night;
                    TelemetryBus.get().publish(TelemetrySample.CH_LCD_STATE, TelemetrySample.SRC_NATIVE_OEM,
                        night ? NightModeWatcher.NIGHT : NightModeWatcher.DAY, 0d,
                        SystemClock.elapsedRealtime(), 0L, true, false);
                    return reportNight("car");
                }
            });
            reportNight("start");
            nightModeWatcher.start();
            final SensorSource gpsSink = sensorSource;
            gpsForwarder = new GpsForwarder(this, new GpsForwarder.Sink() {
                public boolean report(android.location.Location location) { return gpsSink.reportLocation(location); }
            });
            if (features.carGps) handler.post(new Runnable() { public void run() { if (gpsForwarder != null) gpsForwarder.start(); } });
            else log("CAR_GPS off by switch");

            readerThread = new Thread(new Runnable() {
                public void run() { readLoop(); }
            }, "RDX-GAL-read");
            writerThread = new Thread(new Runnable() {
                public void run() { writeLoop(); }
            }, "RDX-GAL-write");
            pingThread = new Thread(new Runnable() {
                public void run() { pingLoop(); }
            }, "RDX-GAL-ping");
            inputQueue.clear();
            inputThread = new Thread(new Runnable() {
                public void run() { inputLoop(); }
            }, "RDX-GAL-input");

            readerThread.start();
            writerThread.start();
            pingThread.start();
            inputThread.start();
            log("Transport threads started — waiting for phone handshake (write timeout=30s, retries=10)");

        } catch (Exception e) {
            log("Protocol initialization failed: " + e);
            shutdown();
        }
    }

    // --- Optional services (T72 track info, P3 wireless announce) ---

    private com.google.android.projection.protocol.MediaPlaybackStatus mediaStatus;
    private com.google.android.projection.protocol.BluetoothEndpoint bluetoothEndpoint;
    private com.google.android.projection.protocol.WifiProjectionEndpoint wifiEndpoint;

    /** Stock service id 10: the phone reports now-playing state and track metadata. */
    private void registerTrackInfo() {
        com.google.android.projection.protocol.MediaPlaybackStatus s = new com.google.android.projection.protocol.MediaPlaybackStatus(
            new com.google.android.projection.protocol.MediaPlaybackStatus.Listener() {
                private int lastState = -1;
                public void onMediaStatus(int state, String source, int seconds, boolean shuffle, boolean repeat, boolean repeatOne) {
                    if (state != lastState) { lastState = state; log("TRACK_INFO_STATUS state=" + state); }
                    AaMediaSourceService.phoneStatus(state, seconds);
                    AaOverlayService.updateMediaState(state, source);
                    NowPlayingMidRenderer.updateAaState(state, seconds, source);
                }
                public void onMediaMetadata(String song, String album, String artist, byte[] art, String playlist, int duration, int rating) {
                    log("TRACK_INFO_METADATA titleLen=" + (song == null ? 0 : song.length()) + " artBytes=" + (art == null ? 0 : art.length) + " durationS=" + duration);
                    AaMediaSourceService.phoneMetadata(song, album, artist, art, duration);
                    AaOverlayService.updateMediaMetadata(song, album, artist, art);
                    NowPlayingMidRenderer.updateAaMetadata(song, album, artist, art, duration);
                }
            });
        try {
            s.initialize(10, receiver.handle());
            receiver.register(s.handle(), "MediaPlaybackStatus");
            mediaStatus = s;
            log("TRACK_INFO_REGISTERED id=10");
        } catch (RuntimeException e) {
            log("TRACK_INFO_REGISTER_FAILED " + e);
            s.destroy();
        }
    }

    private com.google.android.projection.protocol.NavigationStatus navigationStatus;
    private HondaNavBridge navBridge;

    /** T74: stock service id 9 (ENUM cluster, 500 ms); turns go to Honda's navigation framework. */
    private void registerTurnByTurn() {
        final HondaNavBridge bridge = new HondaNavBridge(this);
        com.google.android.projection.protocol.NavigationStatus n = new com.google.android.projection.protocol.NavigationStatus(
            new com.google.android.projection.protocol.NavigationStatus.Listener() {
                public void onStatus(int status) { log("TURN_BY_TURN_STATUS " + status); bridge.status(status); }
                public void onNextTurn(String road, int side, int event, byte[] image, int angle, int number) {
                    log("TURN_BY_TURN_TURN event=" + event + " side=" + side + " number=" + number);
                    bridge.nextTurn(road, side, event, number);
                }
                public void onNextTurnDistance(int meters, int seconds, int displayE3, int unit) { bridge.distance(meters, seconds, displayE3, unit); }
            });
        try {
            n.initialize(9, receiver.handle());
            receiver.register(n.handle(), "NavigationStatus");
            navigationStatus = n;
            navBridge = bridge;
            bridge.start();
            log("TURN_BY_TURN_REGISTERED id=9");
        } catch (RuntimeException e) {
            log("TURN_BY_TURN_REGISTER_FAILED " + e);
            n.destroy();
            bridge.stop();
        }
    }

    /** P3: stock service id 8 (car Bluetooth address + pairing methods) and a Wi-Fi projection service (id 14). */
    private void registerWirelessAnnounce(final boolean wirelessTest, final boolean linkOnly) {
        WirelessProbeService.phoneAddress = null; // T170: only a phone that asks to pair in this session is ever asked or nudged
        String btAddress = null, wifiMac = null;
        final android.bluetooth.BluetoothAdapter adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
        try { if (adapter != null) btAddress = adapter.getAddress(); } catch (RuntimeException e) { log("WIRELESS_ANNOUNCE bt address unavailable " + e.getClass().getSimpleName()); }
        try {
            android.net.wifi.WifiManager wifi = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wifi != null && wifi.getConnectionInfo() != null) wifiMac = wifi.getConnectionInfo().getMacAddress();
        } catch (RuntimeException e) { log("WIRELESS_ANNOUNCE wifi address unavailable " + e.getClass().getSimpleName()); }
        // T160 P4: one snapshot of the head unit's Wi-Fi group, taken now and never waited for. Announced BSSID and the
        // credentials answer both come from it; with the test on but the group not up, no Wi-Fi offer is made at all.
        final WirelessProbeService.Network group = wirelessTest ? WirelessProbeService.credentials(0) : null;
        if (wirelessTest) {
            wifiMac = group != null ? group.bssid : null;
            log("P4_ANNOUNCE groupReady=" + (group != null) + (group == null ? " (no Wi-Fi offer this session; turn the test on, wait for ready, replug)" : ""));
        }
        if (linkOnly) wifiMac = null; // T320: the Bluetooth service only (stock wired AA has it); no Wi-Fi offer over USB
        log("WIRELESS_ANNOUNCE btAddress=" + (btAddress != null) + " wifiAddress=" + (wifiMac != null) + " test=" + wirelessTest + " linkOnly=" + linkOnly);
        if (btAddress != null) {
            com.google.android.projection.protocol.BluetoothEndpoint b = new com.google.android.projection.protocol.BluetoothEndpoint(
                new com.google.android.projection.protocol.BluetoothEndpoint.Listener() {
                    public void onPairingRequest(String phoneAddress, int method) {
                        boolean bonded = false;
                        try {
                            if (adapter != null) for (android.bluetooth.BluetoothDevice d : adapter.getBondedDevices())
                                if (d.getAddress().equalsIgnoreCase(phoneAddress)) bonded = true;
                        } catch (RuntimeException e) { log("P3_BONDED_CHECK_FAILED " + e.getClass().getSimpleName()); }
                        log("P3_PAIRING_REQUEST method=" + method + " alreadyPaired=" + bonded);
                        WirelessProbeService.phoneAddress = phoneAddress; // T170 P5: the phone to ask / nudge after unplug
                        UsbDevice ud = pendingDevice;
                        if (ud != null && !UsbHelperService.isKnownDongle(ud)) { try { WirelessProbeService.linkDevice(AaSessionService.this, ud.getSerialNumber(), phoneAddress); } catch (RuntimeException ignored) { } } // T230 (never let a USB dongle steal the phone's BT MAC)
                        final boolean paired = bonded;
                        handler.post(new Runnable() { public void run() {
                            com.google.android.projection.protocol.BluetoothEndpoint e = bluetoothEndpoint;
                            if (running && e != null) { e.readyForPairing(paired); log("P3_READY_SENT alreadyPaired=" + paired); }
                            else log("P3_READY_NOT_SENT running=" + running + " endpoint=" + (e != null));
                        }});
                    }
                });
            try {
                b.initialize(8, receiver.handle(), btAddress, new int[]{
                    com.google.android.projection.protocol.BluetoothEndpoint.PAIRING_NUMERIC_COMPARISON,
                    com.google.android.projection.protocol.BluetoothEndpoint.PAIRING_PIN});
                receiver.register(b.handle(), "BluetoothEndpoint");
                bluetoothEndpoint = b;
                log("P3_BLUETOOTH_REGISTERED id=8");
            } catch (RuntimeException e) { log("P3_BLUETOOTH_REGISTER_FAILED " + e.getClass().getSimpleName()); b.destroy(); }
        }
        if (wifiMac != null) {
            com.google.android.projection.protocol.WifiProjectionEndpoint w = new com.google.android.projection.protocol.WifiProjectionEndpoint(wifiMac,
                new com.google.android.projection.protocol.CarWifi() {
                    public CarWifiCredentials getCarWifiCredentials() {
                        // T160 P4: answer with the head unit's Wi-Fi group (T70 answered with a blank network).
                        WirelessProbeService.Network n = group;
                        if (n == null) { log("P3_WIFI_CREDENTIALS_REQUESTED (answered with an empty network) test=" + wirelessTest); return new CarWifiCredentials("", "", WPA2_PERSONAL); }
                        log("P4_WIFI_CREDENTIALS_SENT ssidLength=" + n.ssid.length() + " keyLength=" + n.key.length() + " WPA2");
                        return new CarWifiCredentials(n.ssid, n.key, WPA2_PERSONAL);
                    }
                });
            try {
                w.initialize(14, receiver.handle());
                receiver.register(w.handle(), "WifiProjectionEndpoint");
                wifiEndpoint = w;
                log("P3_WIFI_REGISTERED id=14");
            } catch (RuntimeException e) { log("P3_WIFI_REGISTER_FAILED " + e.getClass().getSimpleName()); w.destroy(); }
        }
    }

    private String[] loadCredentials() throws IOException {
        return OemAssetLoader.loadCredentials(this);
    }

    // --- Transport loops (same pattern as ProjectionSession) ---

    /** T280: time the last GAL frame header arrived (freeze recorder). */
    private volatile long lastGalMs;
    private volatile int recorderGen;
    // T392 (review D2 follow-up): don't save a "stall" capture for a read gap that is really the phone leaving the car.
    // A recovered gap becomes a pending stall; the recorder only saves it after it stays recovered for
    // STALL_CONFIRM_MS with the Bluetooth link still present. If the phone disconnects (peerGone) within that window,
    // the gap was a departing phone, not an in-car freeze, so it is dropped (keeps the freeze evidence trustworthy).
    private static final long STALL_CONFIRM_MS = 15000;
    private volatile boolean peerGone;
    private volatile long pendingStallMs, pendingStallSince;
    private volatile boolean pendingStallBody;

    /** T392: remember a recovered read gap; FreezeRecorder confirms (save) or drops it if the phone disconnected. */
    private void noteStall(long ms, boolean body) {
        if (ms > pendingStallMs) { pendingStallMs = ms; pendingStallBody = body; }
        pendingStallSince = SystemClock.uptimeMillis();
    }
    /** T290: what the reader is doing right now: 0 waiting for a header, 1 reading a body, 2 handing a frame to the protocol. */
    private volatile int readPhase;
    private volatile int sessionPeerPort;
    private volatile long readBytes;

    /**
     * T280 freeze recorder (Wi-Fi sessions only). Every second it notes the phone-link interface counters,
     * TCP counters and CPU load (cheap /proc reads) into a short history. When no frame has arrived for
     * 1.5 s it logs that history (what led up to the freeze), then logs every second of the freeze plus the
     * busiest processes, and a summary when frames resume. Answers: did packets still reach the car's radio,
     * was TCP retransmitting, and was something else using the CPU.
     */
    final class FreezeRecorder implements Runnable {
        private final java.util.ArrayDeque<String> history = new java.util.ArrayDeque<String>();
        private long[] lastNet, lastTcp, lastCpu;
        private java.util.HashMap<Integer, Long> procBase;
        private long stallSince, lastScan;
        private int lines, scans;
        private final int gen;
        FreezeRecorder(int gen) { this.gen = gen; }
        public void run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            while (running && tcpMode && gen == recorderGen) {
                try {
                    long now = SystemClock.uptimeMillis();
                    // T392: confirm a pending stall only if the phone is still present; drop it if the phone left.
                    if (pendingStallMs > 0) {
                        if (peerGone) { log("T250_STALL_SUPPRESSED phone disconnected; not an in-car freeze ms=" + pendingStallMs); pendingStallMs = 0; }
                        else if (now - pendingStallSince >= STALL_CONFIRM_MS) {
                            DiagRecorder.markIncident("WIFI_STALL", "confirmed " + (pendingStallBody ? "body " : "") + "stallMs=" + pendingStallMs);
                            SettingsActivity.AutoSave.request(AaSessionService.this, (pendingStallBody ? "stall-body-" : "stall-") + pendingStallMs + "ms");
                            pendingStallMs = 0;
                        }
                    }
                    String line = sample();
                    long quiet = now - lastGalMs;
                    if (lastGalMs > 0 && quiet >= 1500) {
                        if (stallSince == 0) {
                            stallSince = lastGalMs;
                            int ch = AppSettings.wirelessChannel(AaSessionService.this); // T399: which band/channel this freeze happened on
                            log("T280_FREEZE_START quietMs=" + quiet + " hidden=" + AaOverlayService.minimizedNow() + " cfgChan=" + ch + " band=" + wifiBand(ch));
                            DiagRecorder.markIncident("VIDEO_FREEZE", "T280_FREEZE_START quietMs=" + quiet + " ch=" + ch + " band=" + wifiBand(ch));
                            for (String h : history) log("T280_BEFORE " + h);
                            procBase = procTicks(); lastScan = now; lines = 0; scans = 0;
                        }
                        if (lines++ < 30) log("T280_DURING " + line);
                        if (procBase != null && scans < 4 && now - lastScan >= 4000) {
                            java.util.HashMap<Integer, Long> nowTicks = procTicks();
                            log("T280_TOP_CPU overMs=" + (now - lastScan) + " " + topCpu(procBase, nowTicks));
                            procBase = nowTicks; lastScan = now; scans++;
                        }
                    } else if (stallSince != 0) {
                        long freezeMs = lastGalMs - stallSince;
                        log("T280_FREEZE_END ms=" + freezeMs + " " + line);
                        DiagRecorder.noteEvent("VIDEO_FREEZE", "T280_FREEZE_END freezeMs=" + freezeMs);
                        stallSince = 0; procBase = null;
                        // mirror53: immediately ask the phone for a fresh IDR keyframe after >=2.5s Wi-Fi stalls
                        // so the display resumes crisp right away instead of staying smeared until the next GOP.
                        if (freezeMs >= 2500 && !AaOverlayService.minimizedNow() && !nativeFocus) {
                            pictureLost();
                        }
                    }
                    history.addLast(line);
                    while (history.size() > 8) history.removeFirst();
                    Thread.sleep(1000);
                } catch (InterruptedException e) { return; } catch (Throwable t) { log("T280_RECORDER_ERROR " + t); return; }
            }
        }
        private long[] lastLo, lastExt; private long lastSampleMs, lastReadBytes;
        private String sample() {
            long[] net = null, lo = null; String ifc = "?";
            String dev = readProc("/proc/net/dev");
            if (dev != null) for (String l : dev.split(String.valueOf((char) 10))) { String t = l.trim(); if (net == null && t.startsWith("p2p")) { net = parseNetDev(l); ifc = t.split(":")[0]; } else if (t.startsWith("lo:")) lo = parseNetDev(l); }
            long[] tcp = parseSnmpTcp(readProc("/proc/net/snmp"));
            long[] ext = parseProcPairs(readProc("/proc/net/netstat"), "TcpExt:", EXT_KEYS);
            long[] cpu = parseCpu(readProc("/proc/stat"));
            String load = readProc("/proc/loadavg");
            int lp = sessionPeerPort > 0 && sessionPeerPort != WirelessProbeService.PORT ? WirelessProbeService.PORT : -1; // inbound sessions only
            long[] q = lp < 0 ? null : socketQueues(readProc("/proc/net/tcp6"), lp, sessionPeerPort);
            if (q == null && lp > 0) q = socketQueues(readProc("/proc/net/tcp"), lp, sessionPeerPort);
            long nowMs = SystemClock.uptimeMillis(), rb = readBytes;
            StringBuilder b = new StringBuilder();
            b.append("t=").append(new java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(new java.util.Date()));
            if (lastSampleMs > 0) b.append(" dtMs=").append(nowMs - lastSampleMs);
            b.append(" phase=").append(readPhase).append(" readKB+=").append((rb - lastReadBytes) / 1024);
            if (q != null) b.append(" sockRxQ=").append(q[1]).append(" sockTxQ=").append(q[0]); else b.append(" sock=?");
            b.append(' ').append(ifc);
            if (net != null && lastNet != null) b.append(" rxPkts+=").append(net[1] - lastNet[1]).append(" rxKB+=").append((net[0] - lastNet[0]) / 1024).append(" rxErr+=").append(net[2] - lastNet[2]).append(" rxDrop+=").append(net[3] - lastNet[3])
                .append(" txPkts+=").append(net[5] - lastNet[5]).append(" txErr+=").append(net[6] - lastNet[6]).append(" txDrop+=").append(net[7] - lastNet[7]);
            if (lo != null && lastLo != null) b.append(" loPkts+=").append(lo[1] - lastLo[1]);
            if (ext != null && lastExt != null) for (int i = 0; i < EXT_KEYS.length; i++) if (ext[i] >= 0 && lastExt[i] >= 0) b.append(' ').append(EXT_KEYS[i]).append("+=").append(ext[i] - lastExt[i]);
            if (tcp != null && lastTcp != null) b.append(" tcpIn+=").append(tcp[0] - lastTcp[0]).append(" tcpOut+=").append(tcp[1] - lastTcp[1]).append(" retrans+=").append(tcp[2] - lastTcp[2]).append(" inErr+=").append(tcp[3] - lastTcp[3]);
            if (cpu != null && lastCpu != null) { long tot = cpu[0] - lastCpu[0], idle = cpu[1] - lastCpu[1]; if (tot > 0) b.append(" cpuBusy=").append(100 * (tot - idle - (cpu[2] - lastCpu[2])) / tot).append("% ioWait=").append(100 * (cpu[2] - lastCpu[2]) / tot).append("%"); }
            if (load != null) b.append(" load=").append(load.trim().split(" ")[0]);
            int[] wl = parseProcWireless(readProc("/proc/net/wireless"), "p2p"); // T399: phone-link signal on the group-owner interface
            if (wl != null) b.append(" wlLink=").append(wl[0]).append(" wlRssi=").append(wl[1]).append(" wlNoise=").append(wl[2]); else b.append(" wl=?");
            b.append(" aa=").append(AaOverlayService.minimizedNow() ? "hidden" : "shown");
            lastNet = net; lastTcp = tcp; lastCpu = cpu; lastLo = lo; lastExt = ext; lastSampleMs = nowMs; lastReadBytes = rb;
            return b.toString();
        }
    }

    static String readProc(String path) {
        java.io.FileInputStream in = null;
        try { in = new java.io.FileInputStream(path); java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] b = new byte[4096]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); return o.toString("US-ASCII"); }
        catch (Exception e) { return null; } finally { if (in != null) try { in.close(); } catch (IOException ignored) { } }
    }
    /** Pure, host-tested: /proc/net/dev line -> {rxBytes, rxPackets, rxErrs, rxDrop, txBytes, txPackets, txErrs, txDrop}. */
    static long[] parseNetDev(String line) {
        try { String[] f = line.substring(line.indexOf(':') + 1).trim().split("[ \t]+"); return new long[]{Long.parseLong(f[0]), Long.parseLong(f[1]), Long.parseLong(f[2]), Long.parseLong(f[3]), Long.parseLong(f[8]), Long.parseLong(f[9]), Long.parseLong(f[10]), Long.parseLong(f[11])}; } catch (Exception e) { return null; }
    }
    /**
     * T399 (freeze RF evidence): /proc/net/wireless line for the phone-link interface -> {link, level(dBm), noise(dBm)}, or null.
     * On this head unit the car is the Wi-Fi Direct group owner, so the p2p interface's "level" is the RSSI of the joined
     * phone as the driver last saw it. Values print as "54." / "-56." (trailing dot); Double.parseDouble handles those.
     * Pure and host-tested. No exec, no extra permission (same /proc read the recorder already uses).
     */
    static int[] parseProcWireless(String text, String ifcPrefix) {
        if (text == null || ifcPrefix == null) return null;
        for (String l : text.split(String.valueOf((char) 10))) {
            String t = l.trim();
            int c = t.indexOf(':');
            if (c <= 0 || !t.substring(0, c).trim().startsWith(ifcPrefix)) continue;
            String[] f = t.substring(c + 1).trim().split("[ \t]+");
            if (f.length < 4) return null;
            try { return new int[]{(int) Math.round(Double.parseDouble(f[1])), (int) Math.round(Double.parseDouble(f[2])), (int) Math.round(Double.parseDouble(f[3]))}; }
            catch (NumberFormatException e) { return null; }
        }
        return null;
    }
    /** T399: 5 GHz at/above channel 36, else 2.4 GHz — so a freeze log says which band it happened on. */
    static String wifiBand(int channel) { return channel >= 36 ? "5GHz" : "2.4GHz"; }

    /**
     * T290 (CODEX-FREEZE2 rank 1): receive-side loss evidence. DSACKOldSent/OfoSent = the car got duplicates (the phone
     * re-sent data, so packets or ACKs were lost); OFOQueue = data arrived out of order (a gap); Timeouts/LossProbes = the car's own sends.
     */
    static final String[] EXT_KEYS = {"TCPOFOQueue", "TCPDSACKOldSent", "TCPDSACKOfoSent", "TCPTimeouts", "TCPLossProbes", "TCPSpuriousRTOs", "PruneCalled", "TCPRcvCollapsed"};
    /** Pure, host-tested: header/value line pairs (/proc/net/netstat, /proc/net/snmp) -> values for keys, -1 when absent. */
    static long[] parseProcPairs(String text, String prefix, String[] keys) {
        if (text == null) return null;
        String[] head = null;
        for (String l : text.split(String.valueOf((char) 10))) {
            if (!l.startsWith(prefix)) continue;
            String[] f = l.trim().split("[ \t]+");
            if (head == null) { head = f; continue; }
            long[] out = new long[keys.length];
            for (int k = 0; k < keys.length; k++) { out[k] = -1; for (int i = 1; i < f.length && i < head.length; i++) if (keys[k].equals(head[i])) { try { out[k] = Long.parseLong(f[i]); } catch (NumberFormatException ignored) { } } }
            return out;
        }
        return null;
    }
    /** Pure, host-tested: /proc/net/tcp(6) -> {txQueue, rxQueue} bytes of the established socket local port -> remote port, or null. */
    static long[] socketQueues(String text, int port, int remotePort) {
        if (text == null) return null;
        String want = String.format(java.util.Locale.US, ":%04X", port), peer = String.format(java.util.Locale.US, ":%04X", remotePort);
        for (String l : text.split(String.valueOf((char) 10))) {
            String[] f = l.trim().split("[ \t]+");
            if (f.length < 5 || !f[1].toUpperCase(java.util.Locale.US).endsWith(want) || !f[2].toUpperCase(java.util.Locale.US).endsWith(peer) || !"01".equals(f[3])) continue;
            try { String[] q = f[4].split(":"); return new long[]{Long.parseLong(q[0], 16), Long.parseLong(q[1], 16)}; } catch (Exception e) { return null; }
        }
        return null;
    }
    /** Pure, host-tested: /proc/net/snmp -> {InSegs, OutSegs, RetransSegs, InErrs}. */
    static long[] parseSnmpTcp(String snmp) {
        if (snmp == null) return null;
        String[] head = null;
        for (String l : snmp.split(String.valueOf((char) 10))) {
            if (!l.startsWith("Tcp:")) continue;
            String[] f = l.trim().split("[ \t]+");
            if (head == null) { head = f; continue; }
            long in = -1, out = -1, re = -1, err = -1;
            for (int i = 1; i < f.length && i < head.length; i++) {
                long v; try { v = Long.parseLong(f[i]); } catch (NumberFormatException e) { continue; }
                if ("InSegs".equals(head[i])) in = v; else if ("OutSegs".equals(head[i])) out = v; else if ("RetransSegs".equals(head[i])) re = v; else if ("InErrs".equals(head[i])) err = v;
            }
            return new long[]{in, out, re, err};
        }
        return null;
    }
    /** Pure, host-tested: /proc/stat first line -> {total, idle, iowait} jiffies. */
    static long[] parseCpu(String stat) {
        try { String[] f = stat.substring(0, stat.indexOf((char) 10)).trim().split("[ \t]+"); long t = 0; for (int i = 1; i < f.length; i++) t += Long.parseLong(f[i]); return new long[]{t, Long.parseLong(f[4]), Long.parseLong(f[5])}; } catch (Exception e) { return null; }
    }
    /** Pure, host-tested: /proc/PID/stat -> utime+stime ticks, or -1. Process names may contain spaces and parens. */
    static long procStatTicks(String stat) {
        try { String[] f = stat.substring(stat.lastIndexOf(')') + 2).trim().split(" "); return Long.parseLong(f[11]) + Long.parseLong(f[12]); } catch (Exception e) { return -1; }
    }
    static java.util.HashMap<Integer, Long> procTicks() {
        java.util.HashMap<Integer, Long> m = new java.util.HashMap<Integer, Long>();
        java.io.File[] ps = new java.io.File("/proc").listFiles();
        if (ps == null) return m;
        for (java.io.File p : ps) {
            String n = p.getName(); if (n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            long t = procStatTicks(readProc("/proc/" + n + "/stat"));
            if (t >= 0) try { m.put(Integer.valueOf(n), t); } catch (NumberFormatException ignored) { }
        }
        return m;
    }
    /** Busiest five processes between two snapshots: "name(pid)=ticks". */
    static String topCpu(java.util.HashMap<Integer, Long> a, java.util.HashMap<Integer, Long> b) {
        java.util.ArrayList<long[]> d = new java.util.ArrayList<long[]>();
        for (java.util.Map.Entry<Integer, Long> e : b.entrySet()) { Long was = a.get(e.getKey()); long dt = e.getValue() - (was == null ? 0 : was); if (dt > 0) d.add(new long[]{dt, e.getKey()}); }
        java.util.Collections.sort(d, new java.util.Comparator<long[]>() { public int compare(long[] x, long[] y) { return x[0] < y[0] ? 1 : x[0] > y[0] ? -1 : 0; } });
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < d.size() && i < 5; i++) {
            String st = readProc("/proc/" + d.get(i)[1] + "/stat"), name = "?";
            if (st != null && st.indexOf('(') >= 0) name = st.substring(st.indexOf('(') + 1, st.lastIndexOf(')'));
            s.append(name).append('(').append(d.get(i)[1]).append(")=").append(d.get(i)[0]).append(' ');
        }
        return s.toString().trim();
    }

    private void readLoop() {
        // It carries the music as well as the picture: keep it ahead of screens and menus.
        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY); } catch (RuntimeException ignored) { }
        byte[] data = new byte[65544];
        int frameCount = 0;
        lastGalMs = SystemClock.uptimeMillis();
        peerGone = false; pendingStallMs = 0; // T392: fresh per session
        if (tcpMode) new Thread(new FreezeRecorder(++recorderGen), "rdx-freeze-rec").start(); // a newer session retires any older recorder
        final android.content.BroadcastReceiver events = tcpMode ? startEventTimeline() : null;
        try {
            while (running) {
                long waitStart = SystemClock.uptimeMillis();
                readPhase = 0;
                transport.readFully(data, 0, 4);
                readBytes += 4;
                lastGalMs = SystemClock.uptimeMillis();
                long waited = lastGalMs - waitStart;
                if (tcpMode && waited >= READ_GAP_LOG_MS) log("T250_READ_GAP ms=" + waited + " hidden=" + AaOverlayService.minimizedNow()); // Wi-Fi stall evidence
                if (tcpMode && waited >= 3000) noteStall(waited, false); // T392: confirmed by the recorder, not saved if the phone left
                int length = receiver.remaining(data);
                if (length < 0 || length > data.length - 4)
                    throw new IOException("Invalid GAL frame length=" + length);
                long bodyStart = SystemClock.uptimeMillis();
                readPhase = 1;
                transport.readFully(data, 4, length);
                readBytes += length;
                long bodyMs = SystemClock.uptimeMillis() - bodyStart;
                if (tcpMode && bodyMs >= READ_GAP_LOG_MS) log("T270_BODY_GAP ms=" + bodyMs + " len=" + length);
                if (tcpMode && bodyMs >= 3000) noteStall(bodyMs, true); // T392: confirmed by the recorder, not saved if the phone left
                frameCount++;
                if (frameCount <= 20)
                    log("READ frame#" + frameCount + " len=" + (length + 4)
                        + " hdr=" + String.format("%02x%02x%02x%02x", data[0], data[1], data[2], data[3]));
                long inStart = SystemClock.uptimeMillis();
                readPhase = 2;
                receiver.incoming(data, length + 4);
                long inMs = SystemClock.uptimeMillis() - inStart;
                if (tcpMode && inMs >= 200) log("T270_INCOMING_SLOW ms=" + inMs + " len=" + length); // a stuck receiver would stall every channel
            }
        } catch (Exception e) {
            if (running) {
                if (tcpMode && e instanceof java.net.SocketTimeoutException)
                    log("T350_LINK_DEAD no Wi-Fi data for " + InputEvents.LINK_DEAD_MS + " ms after " + frameCount + " frames (phone likely disconnected): ending the frozen session");
                else
                    log("Transport read ended after " + frameCount + " frames: " + e);
                abortIo();
            }
        } finally {
            if (events != null) try { unregisterReceiver(events); } catch (RuntimeException ignored) { }
        }
    }

    /**
     * T290 (CODEX-FREEZE2 rank 2): Bluetooth and Wi-Fi events on the same timeline as the freezes. Every action the app can
     * receive on API 22, including Honda/Broadcom ones seen in car logs; actions that never arrive simply never log.
     * SCAN_RESULTS = the car's own Wi-Fi finished a scan (its radio left the group channel).
     */
    static final String[] TIMELINE_ACTIONS = {
        "android.bluetooth.adapter.action.STATE_CHANGED", "android.bluetooth.device.action.ACL_CONNECTED", "android.bluetooth.device.action.ACL_DISCONNECTED",
        "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED", "android.bluetooth.a2dp-sink.profile.action.PLAYING_STATE_CHANGED",
        "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED", "android.bluetooth.a2dp.profile.action.PLAYING_STATE_CHANGED",
        "android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED", "android.bluetooth.headsetclient.profile.action.AUDIO_STATE_CHANGED",
        "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED", "android.bluetooth.headset.profile.action.AUDIO_STATE_CHANGED",
        "android.bluetooth.pbap.intent.action.PBAP_STATE_CHANGED", "android.bluetooth.pbap.profile.action.CONNECTION_STATE_CHANGED",
        "android.bluetooth.avrcp-controller.profile.action.CONNECTION_STATE_CHANGED",
        "com.broadcom.bt.hfdevice.profile.action.CONNECTION_STATE_CHANGED", "com.broadcom.bt.hfdevice.profile.action.AUDIO_STATE_CHANGED",
        "android.net.wifi.SCAN_RESULTS", "android.net.wifi.STATE_CHANGE", "android.net.wifi.supplicant.STATE_CHANGE",
        "android.net.wifi.p2p.CONNECTION_STATE_CHANGE", "android.net.wifi.p2p.PEERS_CHANGED", "android.net.wifi.p2p.DISCOVERY_STATE_CHANGE",
        "android.intent.action.PHONE_STATE"};
    /** Pure, host-tested: allowlisted state extras only (ints, booleans, supplicant state, call state word). Everything else is dropped. */
    static String safeExtra(String key, Object v) {
        if (key == null || v == null) return null;
        String k = key.substring(key.lastIndexOf('.') + 1);
        boolean stateKey = k.equals("STATE") || k.equals("PREVIOUS_STATE") || k.equals("state") || k.equals("wifi_state") || k.equals("previous_wifi_state")
            || k.equals("newState") || k.equals("supplicantError") || k.equals("resultsUpdated") || k.equals("discoveryState") || k.equals("BOND_STATE") || k.equals("PREVIOUS_BOND_STATE");
        if (!stateKey) return null;
        if (v instanceof Integer || v instanceof Boolean) return String.valueOf(v);
        if (v instanceof android.net.wifi.SupplicantState) return String.valueOf(v);
        if (v instanceof String && ("IDLE".equals(v) || "RINGING".equals(v) || "OFFHOOK".equals(v))) return (String) v;
        return null;
    }
    private android.content.BroadcastReceiver startEventTimeline() {
        android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c, Intent in) {
                String a = in.getAction(); if (a == null) return;
                // T392: track whether the phone is still linked, so the recorder can tell a real freeze from the phone leaving.
                if ("android.bluetooth.device.action.ACL_DISCONNECTED".equals(a)) peerGone = true;
                else if ("android.bluetooth.device.action.ACL_CONNECTED".equals(a)) peerGone = false;
                StringBuilder s = new StringBuilder("T290_EVENT ").append(a.substring(a.lastIndexOf('.', a.lastIndexOf('.') - 1) + 1));
                android.os.Bundle x = in.getExtras();
                if (x != null) for (String k : x.keySet()) {
                    String v = safeExtra(k, x.get(k)); // CODEX-T290 BLOCKER: only known state fields, never names/addresses/numbers
                    if (v != null) s.append(' ').append(k.substring(k.lastIndexOf('.') + 1)).append('=').append(v);
                }
                s.append(" freezeQuietMs=").append(SystemClock.uptimeMillis() - lastGalMs);
                log(s.toString());
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter();
        for (String a : TIMELINE_ACTIONS) f.addAction(a);
        try { registerReceiver(r, f); log("T290_TIMELINE_ON actions=" + TIMELINE_ACTIONS.length); return r; } catch (RuntimeException e) { log("T290_TIMELINE_FAILED " + e); return null; }
    }

    private void writeLoop() {
        byte[] data = new byte[65544];
        int frameCount = 0;
        try {
            while (running) {
                int n = receiver.outgoing(data);
                if (n <= 0) break;
                if (n > data.length)
                    throw new IOException("Native output length invalid");
                frameCount++;
                if (frameCount <= 20)
                    log("WRITE frame#" + frameCount + " len=" + n
                        + " hdr=" + String.format("%02x%02x%02x%02x", data[0], data[1], data[2], data[3]));
                transport.write(data, n);
                if (frameCount <= 20)
                    log("WRITE frame#" + frameCount + " sent OK");
            }
        } catch (Exception e) {
            if (running) {
                log("Transport write ended after " + frameCount + " frames: " + e);
                abortIo();
            }
        }
    }

    private void pingLoop() {
        try {
            while (running) {
                Thread.sleep(1000);
                if (running) receiver.ping(SystemClock.elapsedRealtime());
            }
        } catch (Exception e) {
            if (running) log("Ping stopped: " + e);
        }
    }

    /** T350: the reader, writer, ping thread and byeBye can all hit this at once; let only the first schedule one shutdown. */
    private final AtomicBoolean aborting = new AtomicBoolean(false);
    private void abortIo() {
        running = false;                       // stops the loops re-entering
        if (transport != null) transport.close(); // make the blocked read throw, so the reader exits
        if (!aborting.compareAndSet(false, true)) return; // only the first caller schedules the teardown
        AaMediaSourceService.sessionChanged();
        // Post the teardown BEFORE any native call, so a hang/throw in receiver.prepare() can never strand the
        // session (running=false, transport closed, but no shutdown). shutdown() calls prepare() again; it is a no-op.
        handler.post(new Runnable() {
            @Override public void run() { shutdown(); }
        });
        try { if (receiver != null) receiver.prepare(); } catch (Throwable t) { log("abortIo prepare skipped: " + t); }
    }

    // --- GalReceiver.Listener ---

    @Override
    public void event(String text) {
        log("GAL: " + text);
        if (text.startsWith("GAL ping response")) lastPingMs = SystemClock.uptimeMillis();
        if (text.startsWith("Decoder drop #") || text.startsWith("Dropping frame")) pictureLost();
        if (text.startsWith("Voice session=1")) voiceActive = true;
        if (text.startsWith("Voice session=2")) { voiceActive = false; if (handler != null) handler.post(new Runnable() { public void run() { payOwedRestore("assistant-ended"); } }); }
    }

    // --- T180: music focus owed back to the phone (music stayed paused after Gemini) ---
    private boolean phoneMediaLost, owedRestore;
    private volatile boolean voiceActive; // Gemini/assistant voice session running (GAL voice session 1 .. 2)
    private long owedSince;
    /** Every unsolicited media-focus message to the phone goes through here, so we know whether it still thinks music lost the car. */
    private void forwardMediaFocus(int state, String why) {
        if (!running || receiver == null) return;
        receiver.answerAudioFocus(state, true);
        phoneMediaLost = InputEvents.MediaFocus.isLoss(state);
        // Any newer message to the phone settles the old debt: a gain pays it, a new loss (talk press, call) replaces it.
        owedRestore = false; handler.removeCallbacks(owedRestoreTimeout);
    }
    private void payOwedRestore(String why) {
        if (!owedRestore) return;
        handler.removeCallbacks(owedRestoreTimeout);
        if (!running || receiver == null || !phoneMediaLost) { owedRestore = false; return; }
        String wait = InputEvents.MediaFocus.waitReason(voiceActive,
            audioSinkGuidance != null && audioSinkGuidance.holdsFocus(),
            audioSinkMedia == null || !audioSinkMedia.holdsFocus());
        if (wait != null) {
            // Not yet: keep the debt and look again shortly (never sent over Gemini, a prompt, or while music lacks the car).
            if (SystemClock.uptimeMillis() - owedSince > InputEvents.MediaFocus.OWED_GIVE_UP_MS) { owedRestore = false; log("AUDIO_FOCUS_RESTORE_GAVE_UP last=" + wait); return; }
            handler.postDelayed(owedRestoreTimeout, InputEvents.MediaFocus.RETRY_MS);
            return;
        }
        owedRestore = false;
        forwardMediaFocus(1, why);
        log("AUDIO_FOCUS_RESTORE sent to the phone why=" + why + " afterMs=" + (SystemClock.uptimeMillis() - owedSince));
    }
    /** No assistant followed: give music back anyway. */
    private final Runnable owedRestoreTimeout = new Runnable() { public void run() { payOwedRestore("timeout"); } };

    @Override
    public void discovery() {
        if (!running) return;
        // Defer to handler thread — calling nativeSetVideoFocus from inside
        // nativeQueueIncoming callback may deadlock or silently fail (reentrancy)
        handler.post(new Runnable() {
            public void run() { doRequestVideo("discovery"); }
        });
    }

    private void doRequestVideo(String reason) {
        if (!running) return;
        VideoSink vs = videoSink;
        if (vs != null) {
            log("Requesting video focus (reason=" + reason + ")");
            vs.requestVideo();
            // Retry once if phone doesn't respond in 2 seconds
            if (!selected) {
                handler.postDelayed(new Runnable() {
                    public void run() {
                        if (running && !selected) {
                            doRequestVideo("retry-2s");
                        }
                    }
                }, 2000);
            }
        }
    }

    /** T110: a video frame was lost; ask the phone again so it sends a full picture (at most every 5 s). */
    private long lastPictureAsk;
    /** T360: throttles the "video queue full" recovery log (every frame would spam otherwise). */
    private int videoQueueFullDrops;
    /** T360: uptime (ms) when the decoder input queue first went full with nothing rendering since; 0 = not full.
     *  Set/read on the native frame thread, cleared on the decoder worker thread in rendered(); hence volatile. */
    private volatile long queueFullSince;
    /** T360 (F2): last uptime (ms) a full-queue drop posted pictureLost(), to bound handler posts to ~1/s. */
    private volatile long lastQueueFullAsk;
    /** T360 r2 (F1): uptime (ms) of the last full-queue drop. A >2 s gap restarts the wedge window, so the
     *  backstop needs a CONTINUOUS full episode and a stale stamp across an idle/minimized gap cannot fire it. */
    private volatile long lastQueueFullDrop;
    private void pictureLost() {
        if (!running || handler == null) return;
        handler.post(new Runnable() { public void run() {
            long now = SystemClock.uptimeMillis();
            if (!running || !selected || nativeFocus || AaOverlayService.minimizedNow() || now - lastPictureAsk < 5000) return;
            lastPictureAsk = now;
            VideoSink vs = videoSink;
            if (vs != null) { log("PICTURE_LOST asking the phone for a fresh picture"); vs.requestVideo(); }
        }});
    }

    @Override
    public void byeBye() {
        abortIo();
        log("Phone requested session end");
    }

    // --- VideoSink.Listener ---

    @Override
    public void config(int index, int codecWidth, int codecHeight,
                       int activeWidth, int activeHeight, int dpi) {
        if (!running) return;
        selected = true;
        log("VIDEO SELECTED index=" + index + " codec=" + codecWidth + "x" + codecHeight
            + " active=" + activeWidth + "x" + activeHeight + " dpi=" + dpi);
        VideoDecoder d = decoder;
        if (d != null) d.dimensions(codecWidth, codecHeight);
        AaOverlayService overlay = AaOverlayService.getInstance();
        if (overlay != null) overlay.setVideoGeometry(codecWidth, codecHeight, activeWidth, activeHeight);
    }

    @Override
    public void codecConfig(byte[] data) {
        if (!running) return;
        VideoDecoder d = decoder;
        if (d != null) d.config(data);
        log("Codec configuration received");
    }

    @Override
    public void codecSetup() {
        log("Video codec setup callback");
    }

    @Override
    public void frame(int session, long timestamp, ByteBuffer data) {
        if (!running) { BufferPool.returnBuffer(data); return; }
        try {
            byte[] copy = new byte[data.remaining()];
            data.get(copy);
            final int s = session;
            final VideoSink vs = videoSink;
            final VideoDecoder d = decoder;
            if (d != null && d.frame(copy, new Runnable() {
                public void run() {
                    if (vs != null) vs.ack(s);
                }
            })) {
                queueFullSince = 0; // the decoder accepted a frame: it is draining, not wedged
            } else {
                // T360: the decoder input queue is momentarily full (OMX.TI backpressure) or the decoder is gone
                // during teardown. This is NOT a dead link, so do NOT tear the session down on it. Before T360
                // this called abortIo(): the phone reconnected instantly, filled the queue again within seconds,
                // and aborted again — an endless start-up restart loop (car log 2026-11-14 181617: 3x "Decoder
                // drop", "Video queue full", abort, restart ...). Drop this frame and ask the phone for a fresh
                // picture, exactly like an in-worker decoder drop. The dropped frame is still ACKed so the phone's
                // unacked-frame credit (16) is not leaked — leaking credits would eventually stop the phone
                // sending and freeze for real.
                if (vs != null) vs.ack(s);
                long now = SystemClock.uptimeMillis();
                // Read the start stamp ONCE into a local — never re-read the volatile in the comparison. rendered()
                // may zero queueFullSince on the decoder thread between a two-read check, and `now - 0` would then
                // falsely fire (Codex T360 r2 F1). Also require the full-queue episode to be CONTINUOUS: if >2 s
                // passed since the last full-queue drop, the previous episode ended (decoder caught up, or video
                // paused/minimized), so start a fresh window. That way a stale stamp left over an idle gap can
                // never expire — only an actually-sustained flood of rejects with no render reaches the threshold.
                long started = queueFullSince;
                if (started == 0 || now - lastQueueFullDrop > 2000) { started = now; queueFullSince = now; }
                lastQueueFullDrop = now;
                if (now - started >= InputEvents.DECODER_WEDGE_MS) {
                    // F1 (Codex T360): the queue stayed full with NOTHING rendering for this long — the decoder is
                    // wedged, not just busy (rendered() clears queueFullSince). Over Wi-Fi stuckWatch is off and
                    // the socket stays alive, so "recover only" would freeze forever; tear the session down here so
                    // Honda's screen returns (AA re-enterable from the side panel / tile).
                    log("Decoder wedged: queue full with no rendered frame for " + (now - started) + " ms; ending session so Honda's screen returns");
                    abortIo();
                } else if (now - lastQueueFullAsk >= 1000) {
                    // F2 (Codex T360): pictureLost() allocates and posts a Runnable before its own 5 s throttle, so
                    // a flood of rejected frames could pile the handler up. Gate the post to ~1/s on this thread.
                    lastQueueFullAsk = now;
                    if (videoQueueFullDrops++ % 50 == 0)
                        log("Video queue full: dropped frame, asking for a fresh picture (count=" + videoQueueFullDrops + ")");
                    pictureLost();
                } else {
                    videoQueueFullDrops++;
                }
            }
        } finally {
            BufferPool.returnBuffer(data);
        }
    }

    @Override
    public void focus(int mode, int reason) {
        if (!running) return;
        log("Video focus request=" + mode + " reason=" + reason);
        final int requested = mode, why = reason;
        // Off the native callback, like discovery(): native re-entry may deadlock or silently fail.
        handler.post(new Runnable() { public void run() {
            VideoSink vs = videoSink;
            if (!running || requested < 1 || requested > 3 || vs == null) return;
            vs.answerVideoFocus(requested);
            boolean wasNative = nativeFocus;
            nativeFocus = requested != 1;
            if (wasNative && !nativeFocus) lastFrameMs = SystemClock.uptimeMillis(); // T150: focus back gives the video a fresh window
            // T100: AA's exit-to-car icon (car log: request=2 reason=0). Stock only acts on reason 0 while visible
            // (handleOnVideoFocusRequest); before this the video simply stopped and AA looked frozen.
            if (requested == 2 && why == 0 && selected) AaOverlayService.onObservedExit();
        }});
    }

    /** T100: after the exit icon the phone stops video until asked again. */
    /** T250 (CODEX-FREEZE rank 1): Wi-Fi session hidden behind Honda's screen: the phone stops video until AA shows again. */
    private volatile boolean hiddenNative;
    static final long READ_GAP_LOG_MS = 700;
    static void overlayMinimized() {
        final AaSessionService s = current;
        if (s == null || !s.tcpMode || !s.running || s.handler == null) return;
        s.handler.post(new Runnable() { public void run() {
            if (!s.running || s.videoSink == null || s.hiddenNative || !AaOverlayService.minimizedNow()) return;
            s.hiddenNative = true;
            s.log("T250_VIDEO_FOCUS native (AA hidden)");
            s.videoSink.releaseVideo();
        }});
    }

    static void overlayRestored() {
        final AaSessionService s = current;
        if (s != null) s.hiddenNative = false;
        if (s != null) s.lastFrameMs = SystemClock.uptimeMillis(); // coming back gives the video a fresh window
        if (s != null && s.tcpMode && s.running && s.handler != null && !s.nativeFocus) {
            // T210: over Wi-Fi the phone only re-sends a full picture when asked (T200: ~5-10 s frozen after returning).
            s.handler.post(new Runnable() { public void run() { if (s.running && s.videoSink != null && !AaOverlayService.minimizedNow()) { s.log("Requesting video focus (reason=restore-wifi)"); s.videoSink.requestVideo(); } } });
        }
        if (s == null || !s.running || s.handler == null || !s.nativeFocus) return;
        s.handler.post(new Runnable() { public void run() {
            if (!s.running || !s.nativeFocus) return;
            s.nativeFocus = false;
            s.lastFrameMs = SystemClock.uptimeMillis();
            s.doRequestVideo("restore-after-exit");
        }});
        s.handler.postDelayed(new Runnable() { public void run() {
            if (!s.nativeFocus && !AaOverlayService.minimizedNow()) s.doRequestVideo("restore-after-exit-retry");
        }}, 2000);
    }

    // --- VideoDecoder.Listener ---

    @Override
    public void format(int width, int height) {
        log("Decoder output crop: " + width + "x" + height);
        AaOverlayService overlay = AaOverlayService.getInstance();
        if (overlay != null) overlay.setDecodedVisibleSize(width, height);
    }

    private final FrameRate frameRate = new FrameRate();

    @Override
    public void rendered() {
        lastFrameMs = SystemClock.uptimeMillis();
        queueFullSince = 0; // T360: a frame rendered, so the decoder is not wedged — reset the backstop timer
        double fps = frameRate.frame(SystemClock.elapsedRealtime());
        if (fps >= 0) log("VIDEO_FPS fps=" + fps + " totalFrames=" + frameRate.total());
        if (!firstFrame) {
            firstFrame = true;
            log("FIRST FRAME RENDERED — AA video is live on overlay! selected=" + selected);
            if (handler != null) { handler.removeCallbacks(stuckWatch); handler.postDelayed(stuckWatch, STUCK_CHECK_MS); }
            warmupMaskOnFirstFrame();
        }
    }

    // --- T394 warm-up mask: Hackura logo + muted audio over the first seconds of a wireless session ---
    private boolean warmupMaskWanted() { return tcpMode && AppSettings.feature(this, AppSettings.WARMUP_MASK); }
    /** Overlay is up for a wireless session: show the logo and mute audio until video settles (or a hard cap). */
    private void startWarmupMask() {
        if (warmupMaskActive || handler == null || !warmupMaskWanted()) return;
        warmupMaskActive = true;
        AaOverlayService.showWarmupMask();
        setAudioMasked(true); // sinks may not exist yet; reapplied when they are created
        handler.removeCallbacks(warmupMaskCap);
        handler.postDelayed(warmupMaskCap, WARMUP_MASK_CAP_MS);
        log("WARMUP_MASK_START settleMs=" + WARMUP_MASK_SETTLE_MS + " capMs=" + WARMUP_MASK_CAP_MS);
    }
    /** First frame is flowing: clear the logo after a short settle so the start-up stutter is not seen. */
    private void warmupMaskOnFirstFrame() {
        if (!warmupMaskActive || handler == null) return;
        handler.removeCallbacks(warmupMaskSettle);
        handler.postDelayed(warmupMaskSettle, WARMUP_MASK_SETTLE_MS);
    }
    private void endWarmupMask(String why) {
        if (!warmupMaskActive) return;
        warmupMaskActive = false;
        if (handler != null) { handler.removeCallbacks(warmupMaskCap); handler.removeCallbacks(warmupMaskSettle); }
        AaOverlayService.hideWarmupMask();
        setAudioMasked(false);
        log("WARMUP_MASK_END why=" + why);
    }
    private void setAudioMasked(boolean masked) {
        if (audioSinkMedia != null) audioSinkMedia.maskMuted(masked);
        if (audioSinkGuidance != null) audioSinkGuidance.maskMuted(masked);
    }

    /**
     * T150 stuck-screen protection: if AA is showing but no video frame has arrived for InputEvents.STUCK_MS
     * (phone crash, link stall), show Honda's screen instead of a frozen map, and ask the phone for video again.
     * The side panel or the Hackura tile brings AA back. USB only: a Wi-Fi disconnect is handled by the socket
     * read timeout (see tcpPipe / InputEvents.LINK_DEAD_MS), because over Wi-Fi a still picture is not a freeze.
     */
    private volatile long lastFrameMs, lastPingMs;
    private long lastStillAsk;
    private static final long STUCK_CHECK_MS = 2000;
    private final Runnable stuckWatch = new Runnable() { public void run() {
        if (!running) return;
        long now = SystemClock.uptimeMillis();
        boolean watch = AppSettings.feature(AaSessionService.this, AppSettings.STUCK_PROTECT)
                && !tcpMode; // T210: over Wi-Fi the phone sends a picture only when it changes, so a still screen is not stuck
        // The same is true over USB with a parked car: while the phone still answers, stay and only ask for a picture.
        if (watch && now - lastPingMs < InputEvents.LINK_SILENT_MS && now - lastStillAsk >= 30000L
                && InputEvents.isStillPicture(now, lastFrameMs, AaOverlayService.minimizedNow(), nativeFocus)) {
            lastStillAsk = now;
            log("STILL_SCREEN phone answers, no video for " + (now - lastFrameMs) + " ms: staying");
            VideoSink still = videoSink;
            if (still != null && selected) still.requestVideo();
        }
        if (watch && InputEvents.isStuckScreen(now, lastFrameMs, lastPingMs, AaOverlayService.minimizedNow(), nativeFocus)) {
            log("STUCK_SCREEN no video for " + (now - lastFrameMs) + " ms: showing Honda's screen");
            lastFrameMs = now; // a fresh window after this, so it never repeats every check
            AaOverlayService.onStuckScreen();
            VideoSink vs = videoSink;
            if (vs != null && selected) vs.requestVideo();
        }
        handler.postDelayed(this, STUCK_CHECK_MS);
    }};

    // --- Shutdown ---

    /** The session whose threads and native objects are still being released. A new one waits for it. */
    private static volatile AaSessionService closing;
    /** Start/stop requests that arrived meanwhile, in order. Main thread only. */
    private static final java.util.ArrayList<Intent> deferred = new java.util.ArrayList<Intent>();
    private static final long JOIN_BUDGET_MS = 4000;
    /** Past this the session is reported as not closed cleanly, so a stuck native call cannot block the car forever. */
    private static final long CLOSE_LIMIT_MS = 15000;
    private boolean closeReported;

    private boolean deferUntilClosed(Intent intent, String action) {
        boolean start = "aa.session.START".equals(action) || ACTION_ACCEPT_TCP.equals(action) || ACTION_START_TCP.equals(action);
        boolean stop = "aa.session.STOP".equals(action), policy = ACTION_POLICY_CHANGED.equals(action);
        if (!start && !stop && !policy) { log("SESSION_CLOSING ignored action=" + action); return true; }
        if (stop) { // also cancels whatever was waiting to start
            closing.operatorStop = true;
            for (Intent waiting : deferred) if ("aa.session.START".equals(waiting.getAction())) notifyEnded(waiting.getIntExtra("generation", 0), true);
            deferred.clear();
            synchronized (AaSessionService.class) {
                if (handoffSocket != null) { try { handoffSocket.close(); } catch (IOException ignored) { } handoffSocket = null; handoffOwner = null; }
            }
        } else if (start || !deferred.isEmpty()) deferred.add(new Intent(intent)); // a policy change re-checks a waiting start
        log("SESSION_CLOSING deferred=" + deferred.size() + " action=" + action);
        return true;
    }

    /**
     * Main thread. Only signals; the waiting (decoder, screen, threads, audio, native objects) happens on its
     * own thread. Waiting here froze the whole head unit for up to 8 s and more.
     */
    private void shutdown() {
        if (!stopping.compareAndSet(false, true)) return;
        log("Shutting down AA session...");
        closing = this;
        AaOverlayService.clearMedia();
        if (talkBridge != null) { talkBridge.stop(); talkBridge = null; }
        if (siriBridge != null) { siriBridge.stop(); siriBridge = null; }
        endWarmupMask("shutdown"); // T394: clear the logo / unmute before the overlay and sinks go away

        handler.removeCallbacksAndMessages(null);
        surfaceTimeoutRunnable = null;

        running = false;
        releaseTcpWifiLock();
        AaMediaSourceService.sessionChanged();
        if (transport != null) transport.close();
        if (pendingSocket != null) { try { pendingSocket.close(); } catch (IOException ignored) { } pendingSocket = null; tcpStatus = "ended"; }
        if (inputThread != null) inputThread.interrupt();   // wake it out of poll()
        if (navBridge != null) { navBridge.stop(); navBridge = null; } // hands Honda's guiding focus back
        if (gpsForwarder != null) { gpsForwarder.stop(); gpsForwarder = null; }

        handler.postDelayed(new Runnable() { public void run() {
            log("SESSION_CLOSE_TIMEOUT after " + CLOSE_LIMIT_MS + " ms");
            reportClosed(false); // the helper stops waiting; a new session still waits for the release
        }}, CLOSE_LIMIT_MS);
        new Thread(new Runnable() { public void run() {
            boolean clean = false;
            try { clean = releaseSession(); }
            catch (Throwable t) { log("Session release failed: " + t); }
            final boolean result = clean;
            handler.post(new Runnable() { public void run() { reportClosed(result); startDeferred(); } });
        }}, "RDX-GAL-close").start();
    }

    /** Waits for every thread within one shared budget. False if any is still alive. */
    static boolean joinAll(long budgetMs, Thread... threads) {
        long end = System.nanoTime() + budgetMs * 1000000L;
        boolean stopped = true;
        for (Thread t : threads) {
            if (t == null) continue;
            long left = (end - System.nanoTime()) / 1000000L;
            try { if (left > 0) t.join(left); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            if (t.isAlive()) stopped = false;
        }
        return stopped;
    }

    /** Close thread. Native objects are destroyed only once every thread that could use them has ended. */
    private boolean releaseSession() {
        boolean stopped;
        // The decoder first: once its screen is gone nobody takes its pictures and it could block.
        try { stopped = decoder == null || decoder.stop(); }
        finally { startService(new Intent(this, AaOverlayService.class).setAction("aa.overlay.STOP")); }
        if (receiver != null) receiver.prepare();
        if (!joinAll(JOIN_BUDGET_MS, readerThread, writerThread, pingThread, inputThread)) stopped = false;
        inputQueue.clear();
        if (nightModeWatcher != null && !nightModeWatcher.stop()) stopped = false;

        if (stopped && audioSource != null && !audioSource.destroy()) {
            stopped = false; // capture thread alive: keep receiver and every child object
            log("Mic capture did not stop: native objects retained");
        }
        if (stopped) {
            if (audioSinkMedia != null) audioSinkMedia.destroy();
            if (audioSinkGuidance != null) audioSinkGuidance.destroy();
            // Audio playback workers log and continue if they outlive their join; count that as unclean.
            if (audioSinkMedia != null && !audioSinkMedia.workerStopped()) stopped = false;
            if (audioSinkGuidance != null && !audioSinkGuidance.workerStopped()) stopped = false;
        }
        if (stopped) {
            if (mediaStatus != null) mediaStatus.destroy();
            if (navigationStatus != null) navigationStatus.destroy();
            if (bluetoothEndpoint != null) bluetoothEndpoint.destroy();
            if (wifiEndpoint != null) wifiEndpoint.destroy();
            if (sensorSource != null) sensorSource.destroy();
            if (inputSource != null) inputSource.destroy();
            if (videoSink != null) videoSink.destroy();
            if (receiver != null) receiver.destroy();
            log("Protocol resources released cleanly");
        } else {
            log("Workers not confirmed stopped: native objects retained");
        }
        return stopped;
    }

    /** Main thread, once per session. */
    private void reportClosed(boolean clean) {
        if (closeReported) return;
        closeReported = true;
        handler.removeCallbacksAndMessages(null);
        protocolInitialized = false;
        sessionActive = false;
        pendingDevice = null;
        tcpMode = false; tcpToken++;
        // stopping stays set: a late "surface lost" from the overlay must not close this session twice.
        if (AppSettings.feature(this, AppSettings.WIRELESS_AA) || AppSettings.feature(this, AppSettings.WIRELESS_TEST)) {
            WirelessProbeService.sessionEnded(this); // release btEstablished in both everyday Wireless AA and test mode
        }

        // Tell a still-running helper the session is over. A dynamic, package-scoped broadcast,
        // so a stopped helper is never restarted by it.
        CommunityVehicle.event("END");
        notifyEnded(generation, clean);
        log("AA session shutdown complete");
    }

    /** Main thread, only when nothing of this session is left running. This instance is never reused: a waiting start gets a new one. */
    private void startDeferred() {
        if (!destroyed) stopSelf();
        closing = null;
        java.util.ArrayList<Intent> waiting = new java.util.ArrayList<Intent>(deferred);
        deferred.clear();
        for (Intent next : waiting) getApplicationContext().startService(next);
    }

    private void notifyEnded(int gen, boolean clean) {
        lastEnd = new End(gen, clean, operatorStop);
        lastEndAt = SystemClock.elapsedRealtime();
        if (liveGeneration == gen) liveGeneration = 0;
        Intent ended = new Intent(ACTION_SESSION_ENDED);
        ended.setPackage(getPackageName());
        ended.putExtra("generation", gen);
        ended.putExtra("clean", clean);
        sendBroadcast(ended);
        log("SESSION_ENDED sent generation=" + gen + " clean=" + clean);
    }

    private void log(String msg) {
        Log.i(TAG, SystemClock.elapsedRealtime() + " " + msg);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        destroyed = true;
        cancelTcpConnect("destroy");
        releaseTcpWifiLock();
        if (pendingSocket != null && !running) { try { pendingSocket.close(); } catch (IOException ignored) { } pendingSocket = null; }
        if (current == this) current = null;
        if (running) shutdown();
        else if (closing == this) log("Destroyed while closing: the close thread will report the end");
        else if (sessionActive) {
            // Destroyed before the protocol ran: resources unknown, so report unclean (fail closed).
            sessionActive = false;
            notifyEnded(generation, false);
        }
        log("AaSessionService destroyed");
        super.onDestroy();
    }
}
